package io.github.equusmap.navigation

import io.github.equusmap.net.Point
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val METERS_PER_DEGREE = 6_371_008.8 * PI / 180

/** Shortest distance in metres from [at] to a line. Flat approximation: exact enough around the phone. */
fun distanceToLine(at: Point, line: List<Point>): Double {
    val sx = METERS_PER_DEGREE * cos(at.lat * PI / 180)
    fun x(p: Point) = (p.lon - at.lon) * sx
    fun y(p: Point) = (p.lat - at.lat) * METERS_PER_DEGREE
    if (line.size == 1) return hypot(x(line[0]), y(line[0]))
    var best = Double.POSITIVE_INFINITY
    for (i in 1 until line.size) {
        val ax = x(line[i - 1]); val ay = y(line[i - 1])
        val dx = x(line[i]) - ax; val dy = y(line[i]) - ay
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
        best = minOf(best, hypot(ax + t * dx, ay + t * dy))
    }
    return best
}

fun metersBetween(a: Point, b: Point) = distanceToLine(a, listOf(b))

/** How far along [line] the place closest to [at] is, in metres from the start. */
fun metersAlong(at: Point, line: List<Point>): Double {
    var best = Double.POSITIVE_INFINITY
    var along = 0.0
    var before = 0.0
    for (i in 1 until line.size) {
        val away = distanceToLine(at, listOf(line[i - 1], line[i]))
        val length = metersBetween(line[i - 1], line[i])
        if (away < best) {
            best = away
            val straight = metersBetween(line[i - 1], at)
            along = before + sqrt((straight * straight - away * away).coerceAtLeast(0.0)).coerceAtMost(length)
        }
        before += length
    }
    return along
}

/** What is left of [line] from the place closest to [at]. */
fun lineAhead(at: Point, line: List<Point>): List<Point> {
    val done = metersAlong(at, line)
    var length = 0.0
    val next = (1 until line.size).find { i -> length += metersBetween(line[i - 1], line[i]); length > done } ?: return line.takeLast(2)
    return listOf(at) + line.drop(next)
}

/**
 * The part of [line] already travelled. The search stays near the distance told by
 * the engine: a road taken in both directions, or a crossing, must not jump ahead.
 */
class LineProgress(private val line: List<Point>) {
    private val before = DoubleArray(line.size).also { for (i in 1 until line.size) it[i] = it[i - 1] + metersBetween(line[i - 1], line[i]) }

    fun until(at: Point, metersLeft: Double): List<Point> {
        if (line.size < 2) return emptyList()
        val done = (before.last() - metersLeft).coerceIn(0.0, before.last())
        val near = (1 until line.size).filter { before[it] >= done - WINDOW_METERS && before[it - 1] <= done + WINDOW_METERS }
        val end = near.minByOrNull { distanceToLine(at, listOf(line[it - 1], line[it])) } ?: return emptyList()
        return line.subList(0, end) + at
    }

    private companion object { const val WINDOW_METERS = 150.0 }
}

/** The same line with at most [max] points, regularly chosen; the ends stay. */
fun thin(line: List<Point>, max: Int = 2_500): List<Point> {
    if (line.size <= max) return line
    val step = (line.size - 1).toDouble() / (max - 1)
    return List(max) { line[(it * step).roundToInt()] }
}
