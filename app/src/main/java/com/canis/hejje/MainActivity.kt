package com.canis.hejje

import com.canis.hejje.ui.map.MapEngine
import kotlinx.coroutines.delay
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.canis.hejje.notify.Notifier
import com.canis.hejje.ui.HejjeRoot
import com.canis.hejje.ui.UpgradeStopped
import kotlinx.coroutines.launch

private const val MAP_WARM_UP_MS = 1_000L

class MainActivity : ComponentActivity() {
    private var openTripId by mutableStateOf<Long?>(null)
    private val container get() = (application as HejjeApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        (application as HejjeApp).stopped?.let { why -> setContent { UpgradeStopped(why) }; return }
        if (savedInstanceState == null) handle(intent)
        setContent { HejjeRoot(container, openTripId, onTripOpened = { openTripId = null }) }
        // Once the first screen has settled, so it is not slowed down itself.
        lifecycleScope.launch {
            delay(MAP_WARM_UP_MS)
            MapEngine.warmUp(this@MainActivity, container)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if ((application as HejjeApp).stopped != null) return
        val id = intent?.getLongExtra(Notifier.EXTRA_TRIP_ID, -1L) ?: -1L
        if (id > 0) openTripId = id
        // The widget's Parked line.
        if (intent?.getBooleanExtra(EXTRA_OPEN_PARKED, false) == true) { intent.removeExtra(EXTRA_OPEN_PARKED); openTripId = OPEN_PARKED }
        // From the Quick Settings tile, when Android did not let it start the recording itself.
        // Any app can open this page: only the tile knows the key.
        if (intent?.getStringExtra(EXTRA_START_RECORDING) == START_KEY) {
            intent.removeExtra(EXTRA_START_RECORDING)
            val controller = container.controller
            if (controller.live.value == null) controller.manualStart()
        }
    }

    companion object {
        const val EXTRA_START_RECORDING = "start_recording"
        val START_KEY: String = java.util.UUID.randomUUID().toString()
        const val EXTRA_OPEN_PARKED = "open_parked"

        /** Stands for "open the parked car" where a trip id is expected. */
        const val OPEN_PARKED = -2L
    }
}
