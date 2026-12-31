package com.canis.hejje.ui.components

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.canis.hejje.R
import com.canis.hejje.domain.Vehicle
import com.canis.hejje.domain.VehicleKind
import com.canis.hejje.ui.theme.LocalPalette

val VehicleKind.icon: ImageVector
    get() = when (this) {
        VehicleKind.CAR -> HejjeIcons.Car
        VehicleKind.MOTORBIKE -> HejjeIcons.Motorbike
        VehicleKind.SCOOTER -> HejjeIcons.Scooter
        VehicleKind.BICYCLE -> HejjeIcons.Bicycle
    }

@get:StringRes
val VehicleKind.labelRes: Int
    get() = when (this) {
        VehicleKind.CAR -> R.string.vehicle_car
        VehicleKind.MOTORBIKE -> R.string.vehicle_motorbike
        VehicleKind.SCOOTER -> R.string.vehicle_scooter
        VehicleKind.BICYCLE -> R.string.vehicle_bicycle
    }

@get:StringRes
private val VehicleKind.defaultNameRes: Int
    get() = when (this) {
        VehicleKind.CAR -> R.string.vehicle_my_car
        VehicleKind.MOTORBIKE -> R.string.vehicle_my_motorbike
        VehicleKind.SCOOTER -> R.string.vehicle_my_scooter
        VehicleKind.BICYCLE -> R.string.vehicle_my_bicycle
    }

/** The vehicle's name, or "My car" / "My motorbike" … until it has one; "Vehicle not set" for a trip nobody has said yet. */
@Composable
fun Vehicle.label(): String = if (unset) stringResource(R.string.vehicle_not_set) else name.ifBlank { stringResource(kind.defaultNameRes) }

fun Vehicle.label(context: Context): String = if (unset) context.getString(R.string.vehicle_not_set) else name.ifBlank { context.getString(kind.defaultNameRes) }

/** "Swift", "Swift · Passenger", or just "Passenger" when the vehicle was never said. */
@Composable
fun Vehicle.tripLabel(passenger: Boolean): String = when {
    passenger && unset -> stringResource(R.string.passenger)
    passenger -> stringResource(R.string.vehicle_of, label(), stringResource(R.string.passenger))
    else -> label()
}

fun Vehicle.tripLabel(context: Context, passenger: Boolean): String = when {
    passenger && unset -> context.getString(R.string.passenger)
    passenger -> context.getString(R.string.vehicle_of, label(context), context.getString(R.string.passenger))
    else -> label(context)
}

/** The icon for a trip's vehicle: the passenger's, a question mark while not set, else the vehicle's. */
fun Vehicle.tripIcon(passenger: Boolean): ImageVector = when {
    passenger -> HejjeIcons.Passenger
    unset -> HejjeIcons.Unknown
    else -> kind.icon
}

/** The garage, for screens that show a trip's vehicle. */
val LocalGarage = androidx.compose.runtime.staticCompositionLocalOf { listOf(Vehicle.DEFAULT) }

/** The orange icon of a trip's vehicle (or the passenger's), with its name for TalkBack. */
@Composable
fun TripVehicleIcon(vehicleId: Long?, passenger: Boolean, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val v = com.canis.hejje.domain.Garage.of(LocalGarage.current, vehicleId)
    Icon(v.tripIcon(passenger), v.tripLabel(passenger), modifier.size(size), tint = LocalPalette.current.accent)
}

/** The vehicle's orange icon (or the passenger's). */
@Composable
fun VehicleIcon(kind: VehicleKind, modifier: Modifier = Modifier, passenger: Boolean = false, size: Dp = 20.dp, tint: Color = LocalPalette.current.accent) {
    Icon(if (passenger) HejjeIcons.Passenger else kind.icon, null, modifier.size(size), tint = tint)
}

/** The icon in its shape, for lists: orange for a car, teal for what has two wheels. */
@Composable
fun VehicleBadge(kind: VehicleKind, modifier: Modifier = Modifier, passenger: Boolean = false, size: Dp = 40.dp) {
    val colors = MaterialTheme.colorScheme
    val car = kind == VehicleKind.CAR || passenger
    ShapeMark(if (passenger) HejjeIcons.Passenger else kind.icon, modifier, if (car) Blob.GEM else Blob.CLOVER, size, if (car) colors.primaryContainer else colors.secondaryContainer, if (car) colors.onPrimaryContainer else colors.onSecondaryContainer)
}
