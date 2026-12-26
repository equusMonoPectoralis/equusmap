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

    @org.junit.Test fun `place along a line`() {
        val line = listOf(Point(49.0, 2.0), Point(49.1, 2.0), Point(49.1, 2.1))
        org.junit.Assert.assertEquals(5_560.0, metersAlong(Point(49.05, 2.001), line), 10.0)
        org.junit.Assert.assertEquals(11_120.0 + 7_280.0, metersAlong(Point(49.1, 2.2), line), 30.0)
    }

    @org.junit.Test fun `a thinner line keeps its ends`() {
        val line = List(10_000) { Point(it / 1e4, 0.0) }
        val thin = thin(line, 100)
        org.junit.Assert.assertEquals(100, thin.size)
        org.junit.Assert.assertEquals(line.first() to line.last(), thin.first() to thin.last())
    }

    @Test fun `what is left of a line`() {
        val line = listOf(Point(49.0, 2.0), Point(49.1, 2.0), Point(49.1, 2.1))
        val at = Point(49.05, 2.0)
        assertEquals(listOf(at) + line.drop(1), lineAhead(at, line))
        assertEquals(line.last(), lineAhead(Point(49.1, 2.2), line).last())
        assertEquals(line, lineAhead(line.first(), line))
    }

    @Test fun `the way travelled does not jump on a road taken twice`() {
        // North for 1112 m, then back on the same road.
        val line = listOf(Point(48.0, 2.0), Point(48.01, 2.0), Point(48.0, 2.0))
        val at = Point(48.003, 2.0)
        val progress = LineProgress(line)
        assertEquals(listOf(line[0], at), progress.until(at, 2224.0 - 333.6))
        assertEquals(listOf(line[0], line[1], at), progress.until(at, 333.6))
        assertEquals(emptyList<Point>(), LineProgress(emptyList()).until(at, 0.0))
    }
}
