package io.github.equusmap.car

import android.graphics.Color
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.Trip
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import io.github.equusmap.navigation.Guidance
import io.github.equusmap.navigation.Navigator
import io.github.equusmap.ui.maneuverIcon
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType

/** Tells the car about the trip, for the display behind the wheel and the small card beside other apps. */
class CarTrip(private val car: CarContext, private val navigator: Navigator) {
    private val manager = car.getCarService(NavigationManager::class.java)
    private var started = false
    private var last: Any? = null

    init {
        manager.setNavigationManagerCallback(object : NavigationManagerCallback {
            // Another app starts to guide.
            override fun onStopNavigation() = navigator.stop()
        })
    }

    fun show(g: Guidance?) {
        if (g == null || g.arrived) return end()
        if (!started) { manager.navigationStarted(); started = true }
        val step = carStep(car, g) ?: return
        val shown = listOf(g.instruction, distance(g.metersToManeuver), (g.secondsLeft / 60).toInt(), g.recalculating)
        if (shown == last) return
        last = shown
        val trip = Trip.Builder()
        if (g.recalculating) trip.setLoading(true)
        else trip.addStep(step, estimate(g.metersToManeuver, if (g.metersLeft > 0) g.secondsLeft * g.metersToManeuver / g.metersLeft else 0.0))
            .addDestination(Destination.Builder().setName(g.destination.name).build(), estimate(g.metersLeft, g.secondsLeft))
        manager.updateTrip(trip.build())
    }

    private fun end() {
        if (started) manager.navigationEnded()
        started = false
        last = null
    }

    fun close() { end(); manager.clearNavigationManagerCallback() }
}

/** The car does not colour the icons of its green card, and even ignores a tint: only a white picture stays readable. */
internal fun CarContext.whiteIcon(@DrawableRes id: Int): CarIcon {
    val picture = checkNotNull(getDrawable(id)).mutate().apply { setTint(Color.WHITE) }.toBitmap(ICON_PIXELS, ICON_PIXELS)
    return CarIcon.Builder(IconCompat.createWithBitmap(picture)).build()
}

private const val ICON_PIXELS = 128

internal fun carStep(car: CarContext, g: Guidance): Step? {
    val content = g.instruction?.primaryContent ?: return null
    val maneuver = Maneuver.Builder(maneuver(content.maneuverType, content.maneuverModifier)).setIcon(car.whiteIcon(maneuverIcon(content.maneuverType, content.maneuverModifier))).build()
    return Step.Builder(content.text).setManeuver(maneuver).build()
}

private fun maneuver(type: ManeuverType?, modifier: ManeuverModifier?): Int = when {
    type == ManeuverType.ARRIVE -> Maneuver.TYPE_DESTINATION
    type == ManeuverType.DEPART -> Maneuver.TYPE_DEPART
    type == ManeuverType.ROUNDABOUT || type == ManeuverType.ROTARY -> Maneuver.TYPE_ROUNDABOUT_ENTER_CCW
    else -> when (modifier) {
        ManeuverModifier.LEFT -> Maneuver.TYPE_TURN_NORMAL_LEFT
        ManeuverModifier.RIGHT -> Maneuver.TYPE_TURN_NORMAL_RIGHT
        ManeuverModifier.SLIGHT_LEFT -> Maneuver.TYPE_TURN_SLIGHT_LEFT
        ManeuverModifier.SLIGHT_RIGHT -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
        ManeuverModifier.SHARP_LEFT -> Maneuver.TYPE_TURN_SHARP_LEFT
        ManeuverModifier.SHARP_RIGHT -> Maneuver.TYPE_TURN_SHARP_RIGHT
        ManeuverModifier.U_TURN -> Maneuver.TYPE_U_TURN_LEFT
        else -> Maneuver.TYPE_STRAIGHT
    }
}
