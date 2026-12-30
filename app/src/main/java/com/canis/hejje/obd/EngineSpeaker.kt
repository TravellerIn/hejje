package com.canis.hejje.obd

import android.content.Context
import android.os.SystemClock
import com.canis.hejje.R
import com.canis.hejje.data.SettingsStore
import com.canis.hejje.domain.FaultCodes
import com.canis.hejje.notify.Speaker
import com.canis.hejje.recording.RecordingController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Says aloud what [EngineVoice] finds due, in calm words, while a drive is recorded. Off in Settings › Car data. */
class EngineSpeaker(
    private val app: Context,
    private val settings: SettingsStore,
    private val controller: RecordingController,
    private val live: kotlinx.coroutines.flow.Flow<ObdLive>,
    private val scope: CoroutineScope,
    private val codes: () -> FaultCodes,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val speaker: Voice = Speaker(app),
) {
    /** What speaks; false when it cannot now (a phone call). */
    interface Voice {
        fun say(text: String, failed: () -> Unit = {}): Boolean
        fun release()
    }

    private var drive: String? = null
    private var voice = EngineVoice()

    fun watch() = scope.launch {
        combine(live, controller.live.map { it != null }) { l, on -> l to on }.collect { (l, on) -> heard(l, if (on) controller.currentSession else null) }
    }

    internal fun heard(l: ObdLive, session: String?) {
        if (session != drive) {
            if (session == null) speaker.release()
            drive = session
            voice = EngineVoice()
        }
        if (session == null || !settings.current.engineVoice) return
        val now = clock()
        val what = voice.due(l, now) ?: return
        if (speaker.say(text(what, l))) voice.spoken(what, now)
    }

    internal fun text(what: EngineVoice.Say, l: ObdLive): String = when (what) {
        EngineVoice.Say.HOT -> app.getString(R.string.voice_hot, l.sample!!.coolant.roundToInt())
        EngineVoice.Say.BATTERY -> app.getString(R.string.voice_battery)
        EngineVoice.Say.LAMP -> {
            val code = l.codes.firstOrNull()
            val misfire = code?.let(FaultCodes::misfireOf)
            val meaning = if (misfire != null) app.getString(R.string.voice_misfire, misfire)
            else code?.let { runCatching { codes().of(it)?.short }.getOrNull() }?.let { app.getString(R.string.voice_points, it) }
            listOfNotNull(app.getString(R.string.voice_lamp), meaning, app.getString(R.string.voice_check)).joinToString(" ")
        }
    }

    fun test(failed: () -> Unit) { speaker.say(app.getString(R.string.voice_test), failed) }

    /** Lets the phone's voice go again after a test. */
    fun rest() { if (drive == null) speaker.release() }
}
