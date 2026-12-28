package com.canis.hejje

import com.canis.hejje.data.PlaceRepository
import com.canis.hejje.data.SettingsData
import com.canis.hejje.data.SettingsStore
import com.canis.hejje.data.TripRepository
import com.canis.hejje.data.db.HejjeDb
import com.canis.hejje.desktop.Desk
import com.canis.hejje.domain.Garage
import com.canis.hejje.ui.insights.RoadLines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

/** What the Android app's screens ask for, answered from the desktop's own library. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppContainer(val desk: Desk, val scope: CoroutineScope) {
    private val version = desk.state.map { it.version }.distinctUntilChanged()

    /** Read off the main thread, again whenever the library changed, once for all who look. */
    internal fun <T> read(what: () -> T): Flow<T> = version.mapLatest { what() }.distinctUntilChanged().flowOn(Dispatchers.IO).shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    val db = HejjeDb(this)
    val trips = TripRepository(this)
    val places = PlaceRepository(trips)
    val settings = SettingsStore(
        desk,
        combine(desk.prefs, version) { p, _ ->
            SettingsData(
                miles = p.miles, theme = p.theme, routeBySpeed = p.bySpeed, routeByFuel = p.byFuel, showEngine = p.engine,
                vehiclesJson = desk.library.vehicles().takeIf { it.isNotEmpty() }?.let(Garage::encode), obdEnabled = true,
            )
        }.distinctUntilChanged().flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.Eagerly, SettingsData(miles = desk.prefs.value.miles, theme = desk.prefs.value.theme, routeBySpeed = desk.prefs.value.bySpeed, routeByFuel = desk.prefs.value.byFuel, showEngine = desk.prefs.value.engine, obdEnabled = true)),
    )
    val roadLines = RoadLines(this)
}
