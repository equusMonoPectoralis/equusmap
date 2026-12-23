package io.github.equusmap.navigation

/** Every rerouting threshold, in one place. */
data class RerouteConfig(
    val offRouteMeters: Double = 40.0,
    val confirmMillis: Long = 8_000,
    val minIntervalMillis: Long = 15_000,
    /** Positions less accurate than this neither confirm nor cancel a deviation. */
    val maxAccuracyMeters: Double = 25.0,
    /** Accurate positions needed before a deviation can be confirmed. */
    val minFixes: Int = 3,
)

enum class RouteStatus {
    ON_ROUTE,

    /** Away from the route, not confirmed yet: keep guiding, do not reroute. */
    MAYBE_OFF_ROUTE,

    /** Deviation confirmed; a new route is being computed or will be soon. */
    OFF_ROUTE,

    /** Deviation confirmed without network: the old route stays on screen. */
    OFF_ROUTE_OFFLINE,
}

data class RerouteDecision(val status: RouteStatus, val reroute: Boolean = false)

/**
 * Decides when to compute a new route. Pure logic without clock or Android
 * dependency: [nowMillis] must come from a monotonic clock.
 */
class RerouteMonitor(private val config: RerouteConfig = RerouteConfig()) {
    private var deviationStart: Long? = null
    private var fixes = 0
    private var lastRequest: Long? = null
    private var requestRunning = false
    private var status = RouteStatus.ON_ROUTE

    fun onPosition(
        distanceToRouteMeters: Double,
        accuracyMeters: Double,
        nowMillis: Long,
        online: Boolean,
    ): RerouteDecision {
        if (accuracyMeters > config.maxAccuracyMeters) return RerouteDecision(status)
        if (distanceToRouteMeters <= config.offRouteMeters) {
            clearDeviation()
            return RerouteDecision(status)
        }
        val start = deviationStart ?: nowMillis.also { deviationStart = it }
        fixes++
        if (nowMillis - start < config.confirmMillis || fixes < config.minFixes) {
            status = RouteStatus.MAYBE_OFF_ROUTE
            return RerouteDecision(status)
        }
        if (!online) {
            status = RouteStatus.OFF_ROUTE_OFFLINE
            return RerouteDecision(status)
        }
        status = RouteStatus.OFF_ROUTE
        val tooSoon = lastRequest?.let { nowMillis - it < config.minIntervalMillis } ?: false
        if (requestRunning || tooSoon) return RerouteDecision(status)
        lastRequest = nowMillis
        requestRunning = true
        return RerouteDecision(status, reroute = true)
    }

    /** The new route is in use: distances now refer to it. */
    fun onRouteReplaced() {
        requestRunning = false
        clearDeviation()
    }

    /** The old route stays; the next attempt waits for the minimum interval. */
    fun onRerouteFailed() {
        requestRunning = false
    }

    private fun clearDeviation() {
        deviationStart = null
        fixes = 0
        status = RouteStatus.ON_ROUTE
    }
}
