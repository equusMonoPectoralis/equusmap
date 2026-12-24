package io.github.equusmap.navigation

import io.github.equusmap.net.Point
import org.junit.Assert.assertEquals
import org.junit.Test

class StepCatcherTest {
    /** Metres east and north of a point on the equator. */
    private fun p(x: Int, y: Int) = Point(y / 111_195.0, x / 111_195.0)

    // 100 m east, a 3 m crossing north, then 200 m east again.
    private val steps = listOf(listOf(p(0, 0), p(100, 0)), listOf(p(100, 0), p(100, 3)), listOf(p(100, 3), p(300, 3)))
    private val catcher = StepCatcher()

    private fun fixes(n: Int, at: Point, toTurn: Double, accuracy: Double = 5.0, line: List<List<Point>> = steps) =
        List(n) { catcher.onPosition(at, accuracy, toTurn, line) }

    @Test fun `a tiny step is skipped once it is behind`() = assertEquals(listOf(0, 0, 2), fixes(3, p(115, 3), 0.0))

    @Test fun `nothing is skipped along the current step`() = assertEquals(List(20) { 0 }, fixes(20, p(60, 4), 40.0))

    @Test fun `one stray position is not enough`() {
        fixes(2, p(115, 3), 0.0)
        fixes(1, p(99, 0), 1.0)
        assertEquals(listOf(0, 0), fixes(2, p(115, 3), 0.0))
    }

    @Test fun `poor positions do not count`() = assertEquals(List(20) { 0 }, fixes(20, p(115, 3), 0.0, accuracy = 60.0))

    @Test fun `after a tunnel the right step is found, a little later`() = assertEquals(List(7) { 0 } + 2, fixes(8, p(200, 3), 400.0))

    @Test fun `the way back on the other side of the street does not count`() {
        val back = listOf(listOf(p(0, 0), p(300, 0)), listOf(p(300, 0), p(300, 14)), listOf(p(300, 14), p(0, 14)))
        assertEquals(List(20) { 0 }, fixes(20, p(100, 13), 200.0, line = back))
    }

    @Test fun `the last step stays`() = assertEquals(List(20) { 0 }, fixes(20, p(500, 0), 0.0, line = steps.takeLast(1)))

    @Test fun `arrival needs the place and the end of the way`() {
        assertEquals(true, hasArrived(8.0, 5.0, 5.0, 12.0))
        assertEquals(false, hasArrived(8.0, 600.0, 5.0, 12.0))
        assertEquals(false, hasArrived(40.0, 5.0, 5.0, 12.0))
        assertEquals(false, hasArrived(8.0, 5.0, 80.0, 12.0))
    }
}
