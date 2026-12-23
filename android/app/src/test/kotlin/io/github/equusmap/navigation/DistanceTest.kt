package io.github.equusmap.navigation

import io.github.equusmap.net.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DistanceTest {
    private val street = listOf(Point(48.0, 2.0), Point(48.0, 2.01), Point(48.01, 2.01))

    @Test fun `on, beside and beyond the line`() {
        assertEquals(0.0, distanceToLine(Point(48.0, 2.005), street), 0.1)
        assertEquals(111.2, distanceToLine(Point(48.001, 2.005), street), 0.5)
        assertEquals(74.4, distanceToLine(Point(48.0, 1.999), street), 0.5)
    }

    @Test fun `odd lines`() {
        assertEquals(0.0, distanceToLine(street[0], listOf(street[0], street[0])), 0.01)
        assertTrue(distanceToLine(street[0], emptyList()).isInfinite())
    }
}
