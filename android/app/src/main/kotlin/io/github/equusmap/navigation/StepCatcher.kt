package io.github.equusmap.navigation

import io.github.equusmap.net.Point

/**
 * Finds the steps the engine missed. The engine moves to the next step once it
 * has followed it for a few metres, which never happens when that step is a
 * 3 m crossing, or when the turn was made without GPS in a tunnel. The old
 * instruction would then stay for ever, as the phone is still on the route.
 */
class StepCatcher {
    private var passed = 0
    private var ahead = 0

    /** Number of steps to skip. [steps] are the lines of the current step and of all those after it. */
    fun onPosition(at: Point, accuracyMeters: Double, metersToManeuver: Double, steps: List<List<Point>>): Int {
        if (accuracyMeters > MAX_ACCURACY || steps.size < 2) return 0
        val distances = steps.map { distanceToLine(at, it) }
        val closest = distances.drop(1).min()
        val gain = distances[0] - closest
        passed = if (metersToManeuver <= END_METERS && gain >= PASSED_GAIN) passed + 1 else 0
        // Without the end of the step being seen, be more careful: a later part of the route may run alongside.
        ahead = if (closest <= END_METERS && gain >= AHEAD_GAIN) ahead + 1 else 0
        if (passed < PASSED_FIXES && ahead < AHEAD_FIXES) return 0
        reset()
        return 1 + distances.drop(1).indexOfFirst { it <= closest + SAME_PLACE }
    }

    fun reset() { passed = 0; ahead = 0 }

    private companion object {
        const val MAX_ACCURACY = 25.0
        const val END_METERS = 15.0
        const val PASSED_GAIN = 8.0
        const val PASSED_FIXES = 3
        const val AHEAD_GAIN = 30.0
        const val AHEAD_FIXES = 8
        const val SAME_PLACE = 2.0
    }
}

/**
 * The engine never ends a trip whose last step is only a few metres long. What
 * is left of the way counts too: a route may pass by its destination before the end.
 * On foot, 25 m allow for the error of the GPS and for a door beside the path.
 */
fun hasArrived(metersToEnd: Double, metersLeft: Double, accuracyMeters: Double, reach: Double) =
    accuracyMeters <= 32 && metersToEnd <= maxOf(reach, 25.0) && metersLeft <= 2 * reach
