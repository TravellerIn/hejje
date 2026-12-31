package com.canis.hejje.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.canis.hejje.HejjeApp
import com.canis.hejje.R
import com.canis.hejje.data.toPlace
import com.canis.hejje.domain.Insights
import com.canis.hejje.ui.formatter
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

/**
 * Home-screen widget: the Trips tab's week card with Start drive, and the dark drive card with
 * Stop drive while recording. Follows light/dark mode.
 */
open class HejjeWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(WidgetSizes.all)

    @androidx.compose.runtime.Composable
    protected open fun Look(d: WidgetData) = WidgetContent(d)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as HejjeApp).container
        provideContent {
            val trips by container.trips.trips.collectAsState(initial = emptyList())
            val settings by container.settings.data.collectAsState()
            val zones by container.db.zones().observe().collectAsState(initial = emptyList())
            // The drive is read, not followed: the widget is redrawn about every 30 s while recording.
            Look(data(context, container, trips, settings, zones.map { it.toPlace() }))
        }
    }

    companion object {
        /** Draws every one of Hejje's widgets anew, also when one of them cannot be. */
        suspend fun updateAll(context: Context) {
            for (w in Widgets.ALL) runCatching { w.look().updateAll(context) }
        }

        fun refresh(context: Context) {
            val container = (context.applicationContext as HejjeApp).container
            container.scope.launch { updateAll(context) }
        }

        /** Redraws the widget when a drive starts or stops, and about every 30 s during one. */
        suspend fun follow(context: Context, live: kotlinx.coroutines.flow.StateFlow<com.canis.hejje.recording.LiveState?>) {
            var was = false
            var last = 0L
            live.collect { l ->
                val now = System.currentTimeMillis()
                if ((l != null) != was || (l != null && now - last >= 30_000)) {
                    was = l != null
                    last = now
                    updateAll(context)
                }
            }
        }

        internal fun data(
            context: Context,
            container: com.canis.hejje.AppContainer,
            trips: List<com.canis.hejje.data.db.TripWithTags>,
            settings: com.canis.hejje.data.SettingsData,
            places: List<com.canis.hejje.domain.NamedPlace>,
            now: Long = System.currentTimeMillis(),
        ): WidgetData {
            val f = context.formatter(settings.miles)
            val zone = ZoneId.systemDefault()
            val monday = Insights.weekStart(LocalDate.now(zone))
            val week = trips.filter { Insights.dayOf(it.trip.startTime, zone) >= monday }
            val line = if (week.isEmpty()) context.getString(R.string.week_none) else context.getString(
                R.string.week_line, context.resources.getQuantityString(R.plurals.trip_count, week.size, week.size), f.duration(week.sumOf { it.trip.movingMs }),
            )
            val lat = settings.parkedLat
            val lon = settings.parkedLon
            val parked = if (lat != null && lon != null) {
                val ago = f.relative(settings.parkedAt, now, zone)
                val mine = com.canis.hejje.domain.Places.placeAt(lat, lon, places)?.name
                val near = com.canis.hejje.ui.trips.parkedPlace(trips.maxByOrNull { it.trip.endTime }?.trip, settings)
                val fixAt = com.canis.hejje.recording.ParkedFix.of(context, settings.parkedAt)
                when {
                    fixAt != null -> (mine ?: near).let { if (it == null) context.getString(R.string.parked_last_fix, f.time(fixAt, zone)) else context.getString(R.string.parked_last_fix_near, f.time(fixAt, zone), it) }
                    mine != null -> context.getString(R.string.parked_at, mine, ago)
                    near != null -> context.getString(R.string.parked_near, near, ago)
                    else -> context.getString(R.string.parked_only, ago)
                }
            } else null
            val spot = if (lat != null && lon != null) WidgetSpot(
                com.canis.hejje.domain.Places.placeAt(lat, lon, places)?.name ?: com.canis.hejje.ui.trips.parkedPlace(trips.maxByOrNull { it.trip.endTime }?.trip, settings),
                // Where the last position is not where it was parked, that is said.
                com.canis.hejje.recording.ParkedFix.of(context, settings.parkedAt)?.let { context.getString(R.string.parked_last_fix, f.time(it, zone)) }
                    ?: context.getString(R.string.widget_parked_ago, f.relative(settings.parkedAt, now, zone)),
            ) else null
            val live = container.controller.live.value?.let { l ->
                val obd = container.obd.live.value
                val at = container.controller.time()
                WidgetLive(
                    f.distanceValue(l.distanceM), f.distanceUnit,
                    f.duration(l.driveMs(at)) + " · " + f.time(l.startedAt, zone),
                    context.getString(if (l.hasFix) R.string.drive_recording else R.string.notif_waiting_gps),
                    com.canis.hejje.ui.trips.Signal.text(context, l, obd.takeIf { settings.obdEnabled }, at),
                )
            }
            val short = if (week.isEmpty()) "" else context.getString(
                R.string.week_short, context.resources.getQuantityString(R.plurals.trip_count, week.size, week.size), f.duration(week.sumOf { it.trip.movingMs }),
            )
            return WidgetData(f.distanceValue(week.sumOf { it.trip.distanceM }), f.distanceUnit, line, short, parked, live, spot)
        }
    }
}

/** Stop drive on the widget. */
class StopDriveAction : androidx.glance.appwidget.action.ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: androidx.glance.action.ActionParameters) {
        val container = (context.applicationContext as HejjeApp).container
        container.controller.manualStop()
        HejjeWidget.updateAll(context)
    }
}

/** This week alone. */
class WeekWidget : HejjeWidget() {
    override val sizeMode = SizeMode.Single
    @androidx.compose.runtime.Composable override fun Look(d: WidgetData) = WeekContent(d)
}

/** One button: start a drive, or stop it. */
class DriveWidget : HejjeWidget() {
    override val sizeMode = SizeMode.Single
    @androidx.compose.runtime.Composable override fun Look(d: WidgetData) = DriveContent(d)
}

/** Where the car is. */
class ParkedWidget : HejjeWidget() {
    override val sizeMode = SizeMode.Single
    @androidx.compose.runtime.Composable override fun Look(d: WidgetData) = ParkedContent(d)
}

abstract class WidgetReceiver(private val kind: Widgets) : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget get() = kind.look()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefresh.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRefresh.schedule(context)
    }
}

class HejjeWidgetReceiver : WidgetReceiver(Widgets.EVERYTHING)
class WeekWidgetReceiver : WidgetReceiver(Widgets.WEEK)
class DriveWidgetReceiver : WidgetReceiver(Widgets.DRIVE)
class ParkedWidgetReceiver : WidgetReceiver(Widgets.PARKED)

/** Every widget Hejje has, and how one gets onto the home screen from within the app. */
enum class Widgets(val label: Int, val receiver: Class<out WidgetReceiver>, val look: () -> HejjeWidget) {
    WEEK(R.string.widget_week_label, WeekWidgetReceiver::class.java, ::WeekWidget),
    DRIVE(R.string.widget_drive_label, DriveWidgetReceiver::class.java, ::DriveWidget),
    PARKED(R.string.widget_parked_label, ParkedWidgetReceiver::class.java, ::ParkedWidget),
    EVERYTHING(R.string.widget_label, HejjeWidgetReceiver::class.java, ::HejjeWidget);

    companion object {
        val ALL = entries

        /** Whether the home screen in use takes a widget from an app. */
        fun canAdd(context: Context) = runCatching { AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported }.getOrDefault(false)

        /** The home screen asks the person where it goes. */
        fun add(context: Context, widget: Widgets) {
            runCatching { AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, widget.receiver), null, null) }
        }

        fun placed(context: Context): Boolean = AppWidgetManager.getInstance(context).let { m -> entries.any { m.getAppWidgetIds(ComponentName(context, it.receiver)).isNotEmpty() } }

        /** Android asks the person whether the tile is wanted. */
        @androidx.annotation.RequiresApi(33)
        fun addTile(context: Context) {
            runCatching {
                context.getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                    ComponentName(context, com.canis.hejje.recording.RecordTileService::class.java), context.getString(R.string.tile_label),
                    android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_widget_record), context.mainExecutor,
                ) { }
            }
        }
    }
}

/**
 * Redraws the widget every 15 minutes while one is on the home screen, so the parked time keeps
 * counting and the week starts again on Monday even without a new trip.
 */
object WidgetRefresh {
    private const val NAME = "widget-refresh"

    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        val placed = Widgets.placed(context)
        if (placed) {
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WidgetWorker>(15, TimeUnit.MINUTES).build())
        } else {
            wm.cancelUniqueWork(NAME)
        }
    }
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        HejjeWidget.updateAll(applicationContext)
        return Result.success()
    }
}
