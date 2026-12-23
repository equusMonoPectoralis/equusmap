package io.github.equusmap

import io.github.equusmap.net.Point
import java.net.URLDecoder

sealed interface GeoLink {
    data class Spot(val point: Point, val label: String?) : GeoLink
    data class Search(val query: String) : GeoLink
}

/** geo:48.85,2.35 · geo:0,0?q=48.85,2.35(Label) · geo:0,0?q=Rue de Rivoli */
fun parseGeo(uri: String): GeoLink? {
    if (!uri.startsWith("geo:", ignoreCase = true)) return null
    val (position, parameters) = uri.drop(4).let { it.substringBefore('?') to it.substringAfter('?', "") }
    val query = parameters.split('&').firstOrNull { it.startsWith("q=") }?.drop(2)
        ?.let { try { URLDecoder.decode(it, "UTF-8") } catch (_: IllegalArgumentException) { null } }?.trim()
    if (!query.isNullOrEmpty()) {
        val point = point(query.substringBefore('('))
        val label = query.substringAfter('(', "").removeSuffix(")").ifBlank { null }
        return if (point != null) GeoLink.Spot(point, label) else GeoLink.Search(query)
    }
    return point(position.substringBefore(';'))?.let { GeoLink.Spot(it, null) }
}

private fun point(text: String): Point? {
    val parts = text.split(',').map { it.trim().toDoubleOrNull() ?: return null }
    if (parts.size !in 2..3 || parts[0] !in -90.0..90.0 || parts[1] !in -180.0..180.0) return null
    return Point(parts[0], parts[1])
}
