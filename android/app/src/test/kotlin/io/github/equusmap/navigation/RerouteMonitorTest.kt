package io.github.equusmap.navigation

import io.github.equusmap.navigation.RouteStatus.MAYBE_OFF_ROUTE
import io.github.equusmap.navigation.RouteStatus.OFF_ROUTE
import io.github.equusmap.navigation.RouteStatus.OFF_ROUTE_OFFLINE
import io.github.equusmap.navigation.RouteStatus.ON_ROUTE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RerouteMonitorTest {
    private val monitor = RerouteMonitor()

    private fun at(second: Int, distance: Double, accuracy: Double = 5.0, online: Boolean = true) =
        monitor.onPosition(distance, accuracy, second * 1000L, online)

    /** One position per second; returns the seconds at which a new route was requested. */
    private fun drive(seconds: IntRange, distance: Double, accuracy: Double = 5.0, online: Boolean = true) =
        seconds.filter { at(it, distance, accuracy, online).reroute }

    @Test fun `exactly 40 m is still on the route`() = assertEquals(ON_ROUTE, at(0, 40.0).status)

    @Test fun `a new deviation is only possible, without rerouting`() {
        assertEquals(RerouteDecision(MAYBE_OFF_ROUTE), at(0, 41.0))
        assertEquals(RerouteDecision(MAYBE_OFF_ROUTE), at(7, 41.0))
    }

    @Test fun `a deviation confirmed for 8 s reroutes once`() = assertEquals(listOf(8), drive(0..60, 60.0))

    @Test fun `returning before 8 s cancels and restarts the delay`() {
        assertEquals(emptyList<Int>(), drive(0..7, 60.0))
        assertEquals(ON_ROUTE, at(8, 10.0).status)
        assertEquals(listOf(17), drive(9..20, 60.0))
    }

    @Test fun `too few positions do not confirm`() {
        at(0, 60.0)
        assertEquals(MAYBE_OFF_ROUTE, at(10, 60.0).status)
        assertTrue(at(11, 60.0).reroute)
    }

    @Test fun `inaccurate positions neither confirm nor cancel`() {
        assertEquals(emptyList<Int>(), drive(0..30, 500.0, accuracy = 80.0))
        assertEquals(ON_ROUTE, at(31, 500.0, accuracy = 80.0).status)
        drive(32..36, 60.0)
        assertEquals(MAYBE_OFF_ROUTE, at(37, 0.0, accuracy = 80.0).status)
        assertEquals(listOf(40), drive(38..45, 60.0))
    }

    @Test fun `failed requests are 15 s apart`() {
        val requests = (0..45).filter { s -> at(s, 60.0).reroute.also { if (it) monitor.onRerouteFailed() } }
        assertEquals(listOf(8, 23, 38), requests)
    }

    @Test fun `leaving the new route at once still waits 15 s`() {
        assertEquals(listOf(8), drive(0..8, 60.0))
        monitor.onRouteReplaced()
        assertEquals(ON_ROUTE, at(9, 0.0).status)
        assertEquals(listOf(23), drive(10..30, 60.0))
    }

    @Test fun `offline keeps the route, then reroutes when the network returns`() {
        assertEquals(emptyList<Int>(), drive(0..30, 60.0, online = false))
        assertEquals(OFF_ROUTE_OFFLINE, at(31, 60.0, online = false).status)
        assertEquals(RerouteDecision(OFF_ROUTE, reroute = true), at(32, 60.0))
    }

    @Test fun `back on the old route offline needs no request`() {
        drive(0..20, 60.0, online = false)
        assertEquals(RerouteDecision(ON_ROUTE), at(21, 5.0, online = false))
        assertFalse(at(22, 5.0).reroute)
    }

    @Test fun `thresholds are configurable`() {
        val strict = RerouteMonitor(RerouteConfig(offRouteMeters = 10.0, confirmMillis = 0, minFixes = 1))
        assertTrue(strict.onPosition(11.0, 5.0, 0, true).reroute)
    }
}
