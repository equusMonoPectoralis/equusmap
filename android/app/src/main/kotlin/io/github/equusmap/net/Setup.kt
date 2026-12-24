package io.github.equusmap.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How far the server is with its map. */
@Serializable
data class Setup(
    val state: String,
    val region: String = "",
    val name: String = "",
    /** Set in the server's .env file: the app cannot change it. */
    val fixed: Boolean = false,
    val step: Int = 0,
    val done: Long = 0,
    val total: Long = 0,
    val error: String = "",
    @SerialName("map_ready") val mapReady: Boolean = false,
    @SerialName("can_choose") val canChoose: Boolean = false,
    val free: Long = 0,
) {
    val ready get() = state == "ready"
    val progress: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}

@Serializable
data class MapRegions(val regions: List<MapRegion>)

/** A map the server can prepare. [shape] is a list of rings of longitude and latitude. */
@Serializable
data class MapRegion(
    val id: String, val name: String, val parent: String = "", val codes: List<String> = emptyList(),
    val shape: List<List<List<Double>>>, val download: Long, val storage: Long,
) {
    val rings: List<List<Point>> by lazy { shape.map { ring -> ring.map { (lon, lat) -> Point(lat, lon) } } }

    operator fun contains(p: Point): Boolean = rings.count { inside(p, it) } % 2 == 1

    private fun inside(p: Point, ring: List<Point>): Boolean {
        var odd = false
        var b = ring.last()
        for (a in ring) {
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) odd = !odd
            b = a
        }
        return odd
    }
}

/** The maps that hold [at], the lightest first. */
fun List<MapRegion>.around(at: Point): List<MapRegion> = filter { at in it }.sortedBy { it.storage }
