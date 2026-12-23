package io.github.equusmap.navigation

import io.github.equusmap.net.Point
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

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
