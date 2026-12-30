package com.canis.hejje.recording

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.canis.hejje.R
import com.canis.hejje.data.DriveLog
import com.canis.hejje.data.LogKind
import com.canis.hejje.data.RawBuffer
import com.canis.hejje.data.SettingsStore
import com.canis.hejje.data.db.RawDao
import com.canis.hejje.domain.FusedReading
import com.canis.hejje.domain.Garage
import com.canis.hejje.domain.Geo
import com.canis.hejje.domain.MotionState
import com.canis.hejje.domain.Pauses
import com.canis.hejje.domain.RawPoint
import com.canis.hejje.domain.RecordingStateMachine
import com.canis.hejje.domain.RecordingStateMachine.Effect
import com.canis.hejje.domain.StillWatch
import com.canis.hejje.domain.TripProcessor
import com.canis.hejje.domain.Vehicle
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the UI and the notification show while a drive is being recorded. */
data class LiveState(
    val startedAt: Long,
    val manual: Boolean,
    val distanceM: Double = 0.0,
    val hasFix: Boolean = false,
    val lastFixAt: Long = 0,
    /** The latest GPS fix, for the car display. */
    val last: RawPoint? = null,
    /** The fused speed to show (m/s), the forward acceleration when the sensors are trusted (NaN otherwise), and what the car is doing. */
    val speed: Float = 0f,
    val accel: Float = Float.NaN,
    val motion: MotionState = MotionState.UNKNOWN,
    /** One standard deviation of [speed], m/s. */
    val speedSigma: Float = Float.NaN,
    /** GPS has given no speed for too long to estimate one: [speed] is not to be shown. */
    val gap: Boolean = false,
    /** The garage vehicle of this drive, and whether you are a passenger. */
    val vehicleId: Long = Vehicle.FIRST_ID,
    val passenger: Boolean = false,
    /** What is recorded cannot be written (storage full): it is held in memory only. */
    val unwritten: Boolean = false,
    /** Paused by hand since then; 0: not paused. */
    val pausedAt: Long = 0,
    /** Paused before, all together: no part of the drive's time. */
    val pausedMs: Long = 0,
    /** Started by hand, with no vehicle's Bluetooth to tell of a stop: it can be paused. */
    val canPause: Boolean = false,
) {
    val paused: Boolean get() = pausedAt > 0
    /** The time of the drive at [now], without what was paused. */
    fun driveMs(now: Long): Long = max(0L, (if (paused) pausedAt else now) - startedAt - pausedMs)
    /** The time paused so far at [now], which is none of the drive's own. */
    fun parkedMs(now: Long): Long = pausedMs + if (paused) max(0L, now - pausedAt) else 0L
}

/** A drive just ended by standing still while its vehicle's Bluetooth stayed connected: moving on restarts it. */
data class Watch(
    /** Where it stood (NaN: no fix yet, the first one says). */
    val lat: Double,
    val lon: Double,
    val until: Long,
    val vehicleId: Long,
    val passenger: Boolean,
    /** After the first hour: looked at less often. */
    val slow: Boolean = false,
)

/**
 * The single place that reacts to "car connected", "car disconnected", manual start/stop and
 * incoming GPS fixes. Its state is saved on every change, so a recording survives the app being
 * killed or the phone rebooting.
 */
class RecordingController(
    private val app: Context,
    private val settings: SettingsStore,
    private val buffer: RawBuffer,
    private val rawDao: RawDao,
    private val finalizer: TripFinalizer,
    private val scope: CoroutineScope,
    /** Replaceable in tests. */
    private val clock: () -> Long = System::currentTimeMillis,
    graceMs: Long = RecordingStateMachine.DEFAULT_GRACE_MS,
    private val locationPrompt: LocationPrompt = LocationPrompt(app, com.canis.hejje.notify.Notifier(app)),
    private val log: DriveLog? = null,
    /** Set at the start of a drive and let go at its end, when [clock] is its time. */
    private val driveClock: DriveClock? = null,
) {
    private val prefs = app.getSharedPreferences("recording", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val machine = RecordingStateMachine(load(), graceMs)
    private val flushLock = Mutex()
    private val finishingCount = AtomicInteger(0)
    /** What was left from before is read first; only then is a drive saved. */
    @Volatile private var recovery: kotlinx.coroutines.Job? = null
    /** Recordings being saved right now: not left from before. */
    private val saving = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var lastPoint: RawPoint? = null
    private var lastFlush = 0L
    private var autoStartPending = false
    /** Said once per drive that it cannot be written. */
    @Volatile private var toldUnwritten = false
    /** The vehicle's device that connected since the app started and is still there ([address] null: no garage). */
    private var arrived: Arrived? = null
    private class Arrived(val address: String?)

    /** The vehicle and driver of the drive being recorded (kept across restarts). */
    private var currentVehicle: Long
        get() = prefs.getLong(KEY_VEHICLE, Vehicle.FIRST_ID)
        set(value) = prefs.edit(commit = true) { putLong(KEY_VEHICLE, value) }
    private var currentPassenger: Boolean
        get() = prefs.getBoolean(KEY_PASSENGER, false)
        set(value) = prefs.edit(commit = true) { putBoolean(KEY_PASSENGER, value) }

    /** The drive being recorded goes on with the trip saved just before it, whatever the settings say about joining. */
    private var joins: Boolean
        get() = prefs.getBoolean(KEY_JOINS, false)
        set(value) = prefs.edit(commit = true) { putBoolean(KEY_JOINS, value) }
    private var continuing = false

    /** The vehicle the next started drive gets (from the device that started it, or a restart). */
    private var pendingVehicle: Long? = null
    private var pendingPassenger = false
    /** The next stop throws the drive away: it never moved. */
    private var discardNext = false

    /** The device whose drive Android refused to start: tapping the notification starts it. */
    private var refusedDevice: String? = null
    private var refusedAuto = false

    private var still: StillWatch? = null
    private var stillWarningShown = false
    private val notifier by lazy { com.canis.hejje.notify.Notifier(app) }

    private val _watch = MutableStateFlow<Watch?>(null)
    /** Set while watching for moving on after a drive ended by standing still. */
    val watching: StateFlow<Watch?> = _watch.asStateFlow()
    private val watchTimer = Runnable { watchOn() }

    private val _live = MutableStateFlow<LiveState?>(null)
    val live: StateFlow<LiveState?> = _live.asStateFlow()

    /** The line driven so far and the heading, for the live card on the Trips tab. */
    val trace = LiveTrace()

    /** True while the service has work: recording, or saving a drive that just ended. */
    private val _active = MutableStateFlow(machine.state.recording)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _finishing = MutableStateFlow(false)
    val finishing: StateFlow<Boolean> = _finishing.asStateFlow()

    val isRecording: Boolean get() = machine.state.recording
    val startedAt: Long get() = machine.state.startedAt
    /** Runs after a recording ends and before it is saved (the OBD readings are written then). */
    @Volatile var beforeFinalize: (suspend (session: String) -> Unit)? = null

    /** The id the current recording's raw data is stored under, or null when not recording. */
    val currentSession: String? get() = session
    private var session: String?
        get() = prefs.getString(KEY_SESSION, null)
        set(value) = prefs.edit(commit = true) { putString(KEY_SESSION, value) }

    private fun now() = clock()

    /** The time the drive is recorded by; between drives the phone's clock. */
    fun time(): Long = clock()

    private fun load() = RecordingStateMachine.State(
        recording = prefs.getBoolean("recording", false),
        startedAt = prefs.getLong("startedAt", 0),
        manual = prefs.getBoolean("manual", false),
        carConnected = prefs.getBoolean("carConnected", false),
        disconnectAt = prefs.getLong("disconnectAt", 0),
        device = prefs.getString("device", null),
    )

    private fun persist() {
        val s = machine.state
        prefs.edit(commit = true) {
            putBoolean("recording", s.recording).putLong("startedAt", s.startedAt).putBoolean("manual", s.manual)
                .putBoolean("carConnected", s.carConnected).putLong("disconnectAt", s.disconnectAt)
                .putString("device", s.device)
        }
        _active.value = s.recording || finishingCount.get() > 0 || _watch.value != null
        _live.value?.let { if (it.canPause != canPause()) _live.value = it.copy(canPause = canPause()) }
    }

    private fun canPause() = machine.state.recording && machine.state.manual && !machine.state.carConnected

    private var pauses = Pauses()
    /** Driven since the vehicle moved off in a pause, until it is sure that it did. */
    private var movedOffM = 0.0

    /** Parked for a while, on a drive started by hand: this time is no part of the drive's. */
    fun pause() = onMain { if (canPause() && _live.value != null) paused(pauses.pause(now())) }

    fun resumeDrive() = onMain { if (pauses.on) paused(pauses.resume(now())) }

    private fun paused(p: Pauses) {
        val id = session ?: return
        val was = pauses
        pauses = p
        if (p.on == was.on && p.done == was.done) return
        finalizer.pauses(id, p)
        movedOffM = 0.0
        cancelStillWarning()
        // Standing is counted anew from here.
        if (!p.on) { still?.let { it.state = it.state.copy(slowSince = if (it.state.slowSince == 0L) 0 else now(), holdUntil = 0, warned = false) }; persistStill() }
        _live.value = _live.value?.copy(pausedAt = p.since, pausedMs = p.doneMs)
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /**
     * A vehicle's Bluetooth device connected ([address]; null: the vehicle used last, as before
     * the garage). A device no vehicle lists is ignored.
     */
    fun carConnected(source: String = "", address: String? = null) = onMain {
        val s = settings.current
        val vehicle = if (address == null) s.vehicle(s.lastVehicleId) else Garage.forDevice(s.vehicles, address, s.lastVehicleId) ?: return@onMain
        log?.add(LogKind.CAR_CONNECTED, source)
        arrived = Arrived(address)
        val adopting = machine.state.recording && machine.state.device == null && address != null
        if (!machine.state.recording) {
            pendingVehicle = vehicle.id
            pendingPassenger = false
        }
        apply(machine.onCarConnected(now(), s.autoRecord && vehicle.autoStart, address))
        // From here the vehicle itself tells when it stops.
        if (machine.state.recording && machine.state.carConnected && pauses.on) paused(pauses.resume(now()))
        pendingVehicle = null
        // A drive started by hand that the vehicle's own Bluetooth then joins is that vehicle's.
        if (adopting && machine.state.device != null) setTripVehicle(vehicle.id)
    }

    fun carDisconnected(at: Long = now(), source: String = "", address: String? = null) = onMain {
        val s = settings.current
        val vehicle = if (address == null) s.vehicle(currentVehicle) else Garage.forDevice(s.vehicles, address, s.lastVehicleId) ?: return@onMain
        log?.add(LogKind.CAR_DISCONNECTED, source)
        if (address == null || arrived?.address == null || address.equals(arrived?.address, true)) arrived = null
        apply(machine.onCarDisconnected(at, address, vehicle.endOnDisconnect))
        if (!machine.state.carConnected && _watch.value != null) endWatch()
    }

    fun manualStart() = onMain { apply(machine.onManualStart(now())) }

    /**
     * A missed connection: a vehicle's device that is connected right now while nothing records and
     * Android never told us (the app was asleep or killed, or Bluetooth was on before the app was).
     * [afterBoot]: what was known before the phone restarted no longer holds.
     */
    fun catchUp(afterBoot: Boolean = false) = onMain {
        val s = settings.current
        if (!s.autoRecord || machine.state.recording || _watch.value != null) return@onMain
        if (afterBoot && machine.state.carConnected) {
            machine.state = RecordingStateMachine.State()
            persist()
        }
        // Already known to be connected (a drive ended by standing still, engine on): nothing was missed.
        if (machine.state.carConnected) return@onMain
        val addresses = s.vehicles.filter { !it.archived && it.autoStart }.flatMap { v -> v.devices.map { it.address } }
        if (addresses.isEmpty()) return@onMain
        CarBluetooth.connected(app, addresses) { found ->
            if (machine.state.recording || machine.state.carConnected || found.isEmpty()) return@connected
            val device = found.first()
            // Android refused this one a moment ago and you were asked: no new try (and notice) every few minutes.
            if (device.equals(prefs.getString(KEY_REFUSED, null), true) && now() - prefs.getLong(KEY_REFUSED_AT, 0) < REFUSED_QUIET_MS) return@connected
            log?.add(LogKind.CATCH_UP)
            carConnected(DriveLog.SOURCE_CHECK, device)
        }
    }

    /** "Start recording" on the notice shown when Android refused to start a drive by itself (an app screen is open now). */
    fun retryRefusedStart() = onMain {
        if (machine.state.recording) return@onMain
        notifier.cancelStartRefused()
        val device = refusedDevice
        refusedDevice = null
        if (refusedAuto && device != null) {
            machine.state = RecordingStateMachine.State()
            carConnected(DriveLog.SOURCE_RETRY, device)
            if (machine.state.recording) return@onMain
        }
        apply(machine.onManualStart(now()))
    }

    /** The drive being recorded is in [vehicleId] (also the vehicle the next manual start uses). */
    fun setTripVehicle(vehicleId: Long) = onMain {
        currentVehicle = vehicleId
        still?.let { old -> still = newStill(vehicleId, startedAt).also { it.state = old.state } }
        _live.value = _live.value?.copy(vehicleId = vehicleId)
        scope.launch { settings.update { it.copy(lastVehicleId = vehicleId) } }
    }

    fun setTripPassenger(passenger: Boolean) = onMain {
        currentPassenger = passenger
        _live.value = _live.value?.copy(passenger = passenger)
    }

    /** "Keep recording": the drive does not end by standing still for a while. */
    fun keepRecording() = onMain {
        still?.hold(now())
        persistStill()
        cancelStillWarning()
    }

    /** True while a start from outside the app is tried: a refusal is then not reported as a problem. */
    private var quietStartFailure = false

    /**
     * Starts recording from outside the app (the Quick Settings tile), on the main thread.
     * Returns false if Android did not allow it; the caller then opens the app to start there.
     */
    fun tryManualStart(): Boolean {
        quietStartFailure = true
        try {
            apply(machine.onManualStart(now()))
        } finally {
            quietStartFailure = false
        }
        return _live.value != null
    }

    /**
     * Goes on with the drive that was stopped a moment ago: same vehicle, same driver, and what is
     * recorded now is added to the trip that was just saved.
     */
    fun continueDrive() = onMain {
        if (machine.state.recording) return@onMain
        pendingVehicle = currentVehicle
        pendingPassenger = currentPassenger
        continuing = true
        apply(machine.onManualStart(now()))
        pendingVehicle = null
        pendingPassenger = false
        continuing = false
    }

    fun manualStop() = onMain {
        if (!machine.state.recording && _watch.value != null) {
            endWatch()
            return@onMain
        }
        apply(machine.onManualStop(now()))
    }

    private val timer = Runnable { apply(machine.onTimer(now())) }

    private fun apply(given: List<Effect>) {
        val startedAt = _live.value?.startedAt ?: prefs.getLong("startedAt", 0)
        // Stopped in a pause: the drive ended when that began.
        val effects = given.map { if (it is Effect.Stop && pauses.on) Effect.Stop(minOf(it.endAt, pauses.since)) else it }
        // Noted before the state says it is over: killed in between, whose drive it was and when it ended is still known.
        for (e in effects) if (e is Effect.Stop) session?.let { finalizer.note(it, startedAt, max(e.endAt, startedAt + 1), currentVehicle, currentPassenger, joins, discardNext) }
        persist()
        for (e in effects) when (e) {
            is Effect.Start -> start(e)
            is Effect.Stop -> stop(startedAt, e.endAt, discardNext).also { discardNext = false }
            is Effect.Schedule -> {
                main.removeCallbacks(timer)
                main.postDelayed(timer, max(0L, e.at - now()))
            }
            Effect.CancelSchedule -> main.removeCallbacks(timer)
        }
    }

    private fun start(e: Effect.Start) {
        driveClock?.begin(e.at)
        toldUnwritten = false
        session = UUID.randomUUID().toString()
        lastPoint = null
        pauses = Pauses()
        movedOffM = 0.0
        trace.reset()
        autoStartPending = !e.manual
        val s = settings.current
        val active = Garage.active(s.vehicles)
        // A device that is connected already says which vehicle; a drive started by hand without one
        // is "not set" until a device or an adapter answers, or you say: nothing is guessed.
        val byDevice = machine.state.device?.takeIf { machine.state.carConnected }?.let { Garage.forDevice(s.vehicles, it, s.lastVehicleId)?.id }
        val vehicleId = pendingVehicle ?: byDevice
            ?: if (e.manual) Vehicle.UNSET_ID else active.firstOrNull { it.id == s.lastVehicleId }?.id ?: active.firstOrNull()?.id ?: Vehicle.FIRST_ID
        currentVehicle = vehicleId
        currentPassenger = pendingVehicle != null && pendingPassenger
        joins = continuing
        notifier.cancelStartRefused()
        endWatch()
        still = newStill(vehicleId, e.at)
        stillWarningShown = false
        persistStill()
        _live.value = LiveState(e.at, e.manual, vehicleId = vehicleId, passenger = currentPassenger, canPause = canPause())
        log?.add(LogKind.REC_STARTED, if (e.manual) DriveLog.MANUAL else DriveLog.AUTO)
        locationPrompt.onDriveStart(settings.current.locationPrompts)
        if (launchService() && vehicleId == Vehicle.UNSET_ID) detectVehicle()
    }

    /**
     * A drive whose vehicle is not known: which vehicle's Bluetooth is connected right now? Exactly
     * one: the drive is that vehicle's (and its disconnect ends it, as if it had started it). None, or
     * several that could be meant: it stays not set, and you are asked.
     */
    private fun detectVehicle() {
        val s = settings.current
        val started = session
        val addresses = Garage.addresses(s.vehicles)
        CarBluetooth.connected(app, addresses) { found ->
            if (session != started || currentVehicle != Vehicle.UNSET_ID) return@connected
            val vehicles = settings.current.vehicles
            val v = Garage.forConnected(vehicles, found)
            val device = v?.let { found.firstOrNull(it::hasDevice) }
            if (v == null || device == null) {
                log?.add(LogKind.VEHICLE_UNSET)
                return@connected
            }
            log?.add(LogKind.VEHICLE_FOUND, v.name)
            carConnected(DriveLog.SOURCE_CHECK, device)
            if (currentVehicle == Vehicle.UNSET_ID) setTripVehicle(v.id)
        }
    }

    private fun launchService(): Boolean = try {
        ContextCompat.startForegroundService(app, Intent(app, RecordingService::class.java))
        true
    } catch (ex: Exception) {
        // Android refused a background start (missing "Allow all the time" or battery exemption).
        startFailed(app.getString(R.string.problem_background_start))
        false
    }

    /** Called when recording could not begin, or not go on after a restart. */
    fun startFailed(reason: String) = onMain {
        val id = session
        val auto = !machine.state.manual
        val device = machine.state.device
        // What was recorded before a restart keeps its vehicle and driver, and ends at its last fix.
        val last = _live.value?.lastFixAt ?: 0L
        if (id != null && last > 0) finalizer.note(id, startedAt, max(last, startedAt + 1), currentVehicle, currentPassenger, joins, discard = false)
        // A start Android refused by itself is not forgotten: the next chance (the device's next
        // event, the regular check) tries again, and a notice lets you start it with one tap.
        machine.state = if (auto && !quietStartFailure) RecordingStateMachine.State()
        else RecordingStateMachine.State(carConnected = machine.state.carConnected, device = machine.state.device.takeIf { machine.state.carConnected })
        main.removeCallbacks(timer)
        session = null
        _live.value = null
        still = null
        trace.reset()
        persist()
        driveClock?.end()
        locationPrompt.onDriveEnd(enabled = false)
        log?.add(LogKind.START_REFUSED, reason)
        if (!quietStartFailure) reportProblem(reason)
        if (auto && !quietStartFailure && settings.current.autoRecord) {
            refusedDevice = device
            refusedAuto = true
            prefs.edit { putString(KEY_REFUSED, device).putLong(KEY_REFUSED_AT, now()) }
            notifier.startRefused()
            log?.add(LogKind.START_RETRY_ASKED)
        }
        if (id != null) {
            saving += id
            scope.launch { try { attempt { recovery?.join(); flushLock.withLock { buffer.flush() }; finalizer.finalizeOrphan(id) } } finally { saving -= id } }
        }
    }

    fun reportProblem(reason: String) {
        // With the storage full, not even this can be written.
        scope.launch { runCatching { settings.update { it.copy(lastProblem = reason, lastProblemAt = now()) } } }
    }

    private fun stop(startedAt: Long, endAt: Long, discard: Boolean = false) {
        val id = session ?: return
        val vehicleId = currentVehicle
        val passenger = currentPassenger
        val join = joins
        saving += id
        // Killed while saving, the next start still knows whose drive it was and when it ended.
        finalizer.note(id, startedAt, max(endAt, startedAt + 1), vehicleId, passenger, join, discard)
        session = null
        pauses = Pauses()
        driveClock?.end()
        _live.value = null
        still = null
        cancelStillWarning()
        trace.reset()
        finishingCount.incrementAndGet()
        _finishing.value = true
        _active.value = true
        scope.launch {
            try {
                recovery?.join()
                flushLock.withLock { buffer.flush() }
                runCatching { beforeFinalize?.invoke(id) }
                if (discard) finalizer.discard(id) else finalizer.finalize(id, startedAt, max(endAt, startedAt + 1), vehicleId, passenger, join)
                notifier.cancelNotSaved()
            } catch (ex: Exception) {
                reportProblem(app.getString(R.string.problem_save_failed, ex.message ?: ex.javaClass.simpleName))
                notifier.notSaved()
            } finally {
                saving -= id
                onMain {
                    locationPrompt.onDriveEnd(settings.current.locationPrompts)
                    _finishing.value = finishingCount.decrementAndGet() > 0
                    _active.value = machine.state.recording || finishingCount.get() > 0 || _watch.value != null
                }
            }
        }
    }

    /** A new GPS fix from the service (main thread). */
    fun onLocation(p: RawPoint) {
        val live = _live.value ?: return
        val id = session ?: return
        locationPrompt.onFix()
        buffer.append(id, p)
        var distance = live.distanceM
        val fused = !p.fDist.isNaN()
        val stopped = p.fState == MotionState.STOPPED.ordinal
        val shown = if (!p.fSpeed.isNaN()) p.fSpeed else if (p.speed.isNaN() || stopped) 0f else max(0f, p.speed)
        if (fused) distance += p.fDist
        if (p.acc.isNaN() || p.acc <= TripProcessor.MAX_ACCURACY_M) {
            val last = lastPoint
            if (!fused && last != null && p.t > last.t) {
                // No fusion (no sensor worker, or a gap): the straight line, when clearly moving.
                val d = Geo.distance(last.lat, last.lon, p.lat, p.lon)
                val speed = d / ((p.t - last.t) / 1000.0)
                val moving = if (p.speed.isNaN()) speed > 1.0 else p.speed > 1.0f && !stopped
                if (moving && speed < 70) distance += d
            }
            lastPoint = p
            if (!pauses.on) trace.add(p, moving = !stopped)
        }
        if (pauses.on) {
            // What was moved in a pause is only driven once it is sure that the vehicle moved off.
            val speed = if (!p.fSpeed.isNaN()) p.fSpeed else p.speed
            movedOffM = if (!speed.isNaN() && speed * 3.6f < settings.current.vehicle(currentVehicle).kind.movingKmh) 0.0 else movedOffM + distance - live.distanceM
            val driven = movedOffM
            paused(pauses.onFix(p.t, speed, settings.current.vehicle(currentVehicle).kind.movingKmh))
            distance = live.distanceM + if (pauses.on) 0.0 else driven
        }
        when {
            live.lastFixAt == 0L -> log?.add(LogKind.FIRST_FIX, ((p.t - live.startedAt) / 1000).coerceAtLeast(0).toString())
            !live.hasFix -> log?.add(LogKind.GPS_REGAINED, ((p.t - live.lastFixAt) / 1000).toString())
        }
        val gap = p.fState >= 0 && p.fSpeed.isNaN()
        _live.value = (_live.value ?: live).copy(distanceM = distance, hasFix = true, lastFixAt = p.t, last = p, speed = shown, gap = gap)
        val was = still?.state
        still?.onFix(p.t, if (!p.fSpeed.isNaN()) p.fSpeed else p.speed)
        // That it moved must outlive the app: else a drive resumed later is taken for one that never began.
        still?.state?.let { if (it.copy(movingRun = 0) != was?.copy(movingRun = 0)) persistStill() }
        checkStill()
        if (autoStartPending) {
            autoStartPending = false
            scope.launch { runCatching { settings.update { it.copy(lastAutoStart = now()) } } }
        }
        if (buffer.pendingCount >= BATCH_SIZE || p.t - lastFlush >= BATCH_MS) {
            lastFlush = p.t
            // A failed write keeps its fixes for the next flush (see RawBuffer.flush); not a crash.
            scope.launch { write(id) }
        }
    }

    private suspend fun write(id: String) {
        val ok = runCatching { flushLock.withLock { buffer.flush() } }.isSuccess
        onMain {
            if (session != id) return@onMain
            _live.value = _live.value?.copy(unwritten = !ok)
            if (!ok && !toldUnwritten) { toldUnwritten = true; notifier.notWritten() }
            else if (ok && toldUnwritten) notifier.cancelNotSaved()
        }
    }

    /** Drives that could not be saved (storage full) are tried again; asked for every 15 minutes. */
    suspend fun saveAgain() {
        recovery?.join()
        // First what is only in memory: a drive that could not be written at all is known to nobody else.
        var all = runCatching { flushLock.withLock { buffer.flush() } }.isSuccess
        val left = runCatching { rawDao.sessions() }.getOrNull().orEmpty().filter { it != session && it !in saving && !finalizer.tooWeak(it) }
        if (all) for (id in left) if (saving.add(id)) try { finalizer.finalizeOrphan(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { all = false } finally { saving -= id }
        if (all) notifier.cancelNotSaved()
    }

    /** The live fused picture between fixes (about ten times a second), from the sensor worker. */
    fun onFused(r: FusedReading) {
        val live = _live.value ?: return
        _live.value = live.copy(speed = r.speed, accel = r.accel, motion = r.state, speedSigma = r.speedSigma, gap = r.gap)
    }

    /** Called regularly by the service: flags GPS loss (tunnel) for the notification. */
    fun checkFix() {
        checkStill()
        val live = _live.value ?: return
        if (live.hasFix && now() - live.lastFixAt > FIX_LOST_MS) {
            _live.value = live.copy(hasFix = false)
            log?.add(LogKind.GPS_LOST)
        }
    }

    private fun newStill(vehicleId: Long, startedAt: Long): StillWatch {
        val v = settings.current.vehicle(vehicleId)
        // A drive no device started has nothing else to end it: it always ends by standing still.
        val minutes = if (v.stillMin == 0 && vehicleId == Vehicle.UNSET_ID) DEFAULT_STILL_MIN else v.stillMin
        return StillWatch(v.kind.movingKmh, minutes * 60_000L, startedAt)
    }

    private fun persistStill() {
        val st = still?.state ?: return
        prefs.edit {
            putLong("stillSince", st.slowSince).putBoolean("stillMoved", st.everMoved)
                .putLong("stillHold", st.holdUntil).putBoolean("stillWarned", st.warned)
        }
    }

    /** Standing or moving, as the [points] recorded so far tell it; what was asked meanwhile, as noted. */
    private fun restoreStill(vehicleId: Long, startedAt: Long, points: List<RawPoint>) {
        still = newStill(vehicleId, startedAt).also {
            for (p in points) it.onFix(p.t, if (!p.fSpeed.isNaN()) p.fSpeed else p.speed)
            val moved = it.state.everMoved || prefs.getBoolean("stillMoved", false)
            it.state = if (points.isEmpty()) it.state.copy(everMoved = moved, slowSince = prefs.getLong("stillSince", startedAt), holdUntil = prefs.getLong("stillHold", 0), warned = prefs.getBoolean("stillWarned", false))
            else if (it.state.slowSince == 0L) it.state.copy(everMoved = moved)
            else it.state.copy(everMoved = moved, holdUntil = prefs.getLong("stillHold", 0), warned = prefs.getBoolean("stillWarned", false))
        }
        persistStill()
    }

    /** Ends the drive once it has stood still long enough; warns a few minutes before. */
    private fun checkStill() {
        val w = still ?: return
        if (!machine.state.recording) return
        if (pauses.on) {
            // Paused is standing on purpose: only a pause nobody came back from ends the drive.
            if (now() - pauses.since >= Pauses.LONGEST_MS) { log?.add(LogKind.STILL_ENDED); apply(machine.onStill(max(pauses.since, startedAt + 1))) }
            return
        }
        val before = w.state
        when (val a = w.check(now())) {
            StillWatch.Action.Warn -> {
                notifier.stillWarning(w.minutesLeft(now()))
                stillWarningShown = true
            }
            is StillWatch.Action.End -> endStill(a)
            StillWatch.Action.None -> if (w.state.slowSince == 0L) cancelStillWarning()
        }
        if (w.state != before) persistStill()
    }

    private fun cancelStillWarning() {
        if (!stillWarningShown) return
        stillWarningShown = false
        notifier.cancelStillWarning()
    }

    private fun endStill(a: StillWatch.Action.End) {
        val vehicleId = currentVehicle
        val passenger = currentPassenger
        val rest = lastPoint
        log?.add(if (a.neverMoved) LogKind.NEVER_MOVED else LogKind.STILL_ENDED)
        discardNext = a.neverMoved
        apply(machine.onStill(max(a.at, startedAt + 1)))
        discardNext = false
        // Still connected to the vehicle (parked with the engine on, a bike's Bluetooth at home):
        // moving on carries on recording. Watched as long as it stays connected, up to half a day: no
        // new connection would tell of the next drive.
        if (machine.state.carConnected) {
            _watch.value = Watch(rest?.lat ?: Double.NaN, rest?.lon ?: Double.NaN, now() + StillWatch.WATCH_LONG_MS, vehicleId, passenger)
            main.removeCallbacks(watchTimer)
            main.postDelayed(watchTimer, StillWatch.WATCH_MS)
            persist()
        }
    }

    /** The first hour of watching is over: on, less often; or over altogether. */
    private fun watchOn() {
        val w = _watch.value ?: return
        val left = w.until - now()
        if (left <= 0) { endWatch(); return }
        if (!w.slow) _watch.value = w.copy(slow = true)
        main.removeCallbacks(watchTimer)
        main.postDelayed(watchTimer, left)
    }

    /** A low-power fix while watching for moving on; [accuracy] in metres: a rough fix must be further away to count. */
    fun onWatchFix(lat: Double, lon: Double, speed: Float, accuracy: Float = 0f) = onMain {
        val w = _watch.value ?: return@onMain
        if (machine.state.recording) return@onMain
        if (now() >= w.until) { endWatch(); return@onMain }
        if (w.lat.isNaN()) {
            _watch.value = w.copy(lat = lat, lon = lon)
            return@onMain
        }
        val kind = settings.current.vehicle(w.vehicleId).kind
        val moved = Geo.distance(w.lat, w.lon, lat, lon) - accuracy.coerceAtLeast(0f) >= StillWatch.WATCH_MOVED_M || (!speed.isNaN() && speed * 3.6f >= kind.movingKmh * 2)
        if (!moved) return@onMain
        log?.add(LogKind.MOVED_AGAIN)
        pendingVehicle = w.vehicleId
        pendingPassenger = w.passenger
        apply(machine.onMovedAgain(now()))
        pendingVehicle = null
    }

    private fun endWatch() {
        main.removeCallbacks(watchTimer)
        if (_watch.value == null) return
        _watch.value = null
        persist()
    }

    /**
     * Runs once when the app process starts. Saves fixes left over from a crash and, if a drive
     * was in progress, carries on recording it (or closes it when the car is no longer connected).
     */
    fun recover() {
        // What was saved before this process started. The car may connect (or the user tap Start)
        // while recovery runs; such a new recording must be left alone.
        if (!machine.state.recording && session != null) session = null // killed as it ended: it is saved with the others
        val activeId = session
        recovery = scope.launch {
            // Nothing that fails here (storage full, one recording that cannot be read) may keep the drive in progress
            // from going on, nor end the app at every start. What was not done is tried at the next start.
            // Not all of them read: a drive saved now would lack its end.
            if (attempt { buffer.recover(); true } == true) for (orphan in attempt { rawDao.sessions() }.orEmpty()) if (orphan != activeId && orphan != session && orphan !in saving) attempt { finalizer.finalizeOrphan(orphan) }
            attempt { finalizer.purgeObd(setOfNotNull(session, activeId) + saving) }
            val read = activeId?.let { id -> attempt { rawDao.points(id).map(RawBuffer::toRaw) } }
            val points = read.orEmpty()
            // Not readable now: that says nothing of when it was last recording, so it is not closed for being old.
            val lastTime = if (activeId != null && read == null) now() else points.lastOrNull()?.t
            val distance = if (points.isEmpty()) 0.0 else liveDistance(points)
            onMain {
                // The car may have come and gone meanwhile: it is the same recording as long as its id is.
                if (session == activeId && _live.value == null) {
                    trace.load(points.filter { it.acc.isNaN() || it.acc <= TripProcessor.MAX_ACCURACY_M })
                    resume(activeId, lastTime, distance, points)
                }
            }
        }
    }

    /** What fails is said, and the rest goes on. */
    private suspend fun <T> attempt(work: suspend () -> T): T? = try { work() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        reportProblem(app.getString(R.string.problem_save_failed, e.message ?: e.javaClass.simpleName))
        notifier.notSaved()
        null
    }

    private fun resume(activeId: String?, lastTime: Long?, distance: Double, points: List<RawPoint> = emptyList()) {
        val s = machine.state
        if (!s.recording) return
        if (activeId == null) {
            machine.state = RecordingStateMachine.State(carConnected = s.carConnected, device = s.device.takeIf { s.carConnected })
            persist()
            return
        }
        // Interrupted long ago (app killed, phone off): that drive is over. Close it at its last fix
        // instead of carrying on with a huge hole in the middle.
        val lastSeen = lastTime ?: s.startedAt
        if (now() - lastSeen > STALE_MS) {
            log?.add(LogKind.STALE_CLOSED)
            // The drive is over, but whether the car is still connected is not: keep it, so its disconnect still counts.
            machine.state = RecordingStateMachine.State(carConnected = s.carConnected, device = s.device.takeIf { s.carConnected })
            main.removeCallbacks(timer)
            val p = finalizer.pauses(activeId).after(points, settings.current.vehicle(currentVehicle).kind.movingKmh)
            stop(s.startedAt, if (p.on) minOf(lastSeen, p.since) else lastSeen)
            persist()
            // The device that connected meanwhile was taken for the old drive's: it begins a new one.
            val new = arrived
            if (new != null) startAgain(new.address)
            else checkCarStillConnected(lastTime) { startAgain(machine.state.device) }
            return
        }
        log?.add(LogKind.RECOVERED)
        restoreStill(currentVehicle, s.startedAt, points)
        pauses = finalizer.pauses(activeId).after(points, settings.current.vehicle(currentVehicle).kind.movingKmh)
        if (_live.value == null) _live.value = LiveState(s.startedAt, s.manual, distance, lastFixAt = lastTime ?: 0, vehicleId = currentVehicle, passenger = currentPassenger, pausedAt = pauses.since, pausedMs = pauses.doneMs, canPause = canPause())
        driveClock?.resume(lastSeen)
        if (!launchService()) return
        if (s.disconnectAt != 0L) {
            apply(machine.onTimer(now()))
            return
        }
        checkCarStillConnected(lastTime)
    }

    /** We may have missed the disconnect while the app was not running: check the vehicle's device directly. */
    private fun checkCarStillConnected(lastTime: Long?, connectedStill: () -> Unit = {}) {
        val s = settings.current
        val address = machine.state.device ?: s.vehicle(currentVehicle).devices.firstOrNull()?.address
        if (address != null && machine.state.carConnected) {
            CarBluetooth.isConnected(app, address) { connected ->
                if (!connected && machine.state.carConnected && machine.state.disconnectAt == 0L) {
                    carDisconnected(lastTime ?: now(), address = address.takeIf { machine.state.device != null })
                } else if (connected) connectedStill()
            }
        }
    }

    /** The drive before is over and the vehicle is here: the one it is on now begins. */
    private fun startAgain(device: String?) {
        if (machine.state.recording) return
        machine.state = RecordingStateMachine.State()
        carConnected(DriveLog.SOURCE_CHECK, device)
    }

    /** Distance of the fixes so far: the fused metres where known, else the straight line while moving. */
    private fun liveDistance(points: List<RawPoint>): Double {
        var d = 0.0
        val clean = TripProcessor.cleanKeepingDistance(points)
        for (i in 1 until clean.size) {
            val p = clean[i]
            if (!p.fDist.isNaN()) d += p.fDist
            else if (p.speed.isNaN() || p.speed > 1f) d += Geo.distance(clean[i - 1].lat, clean[i - 1].lon, p.lat, p.lon)
        }
        return d
    }

    companion object {
        private const val KEY_SESSION = "session"
        private const val KEY_VEHICLE = "vehicleId"
        private const val KEY_PASSENGER = "passenger"
        private const val KEY_JOINS = "joins"
        private const val DEFAULT_STILL_MIN = 15
        private const val KEY_REFUSED = "refusedDevice"
        private const val KEY_REFUSED_AT = "refusedAt"
        private const val REFUSED_QUIET_MS = 60 * 60_000L
        private const val BATCH_SIZE = 30
        private const val BATCH_MS = 30_000L
        private const val FIX_LOST_MS = 15_000L
        private const val STALE_MS = 30 * 60_000L
    }
}
