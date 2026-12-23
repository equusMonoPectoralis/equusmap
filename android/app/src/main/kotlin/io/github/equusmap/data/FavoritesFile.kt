package io.github.equusmap.data

import io.github.equusmap.net.AppJson
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The file used to move saved places without a server. */
@Serializable
private data class FavoritesFile(val format: String, val version: Int, val favorites: List<Entry>) {
    @Serializable
    data class Entry(val id: String, val kind: FavoriteKind, val place: Place, val category: String = "")
}

private const val FORMAT = "equusmap-favorites"
private val Pretty = Json(AppJson) { prettyPrint = true }

fun AppData.exportFavorites(): String = Pretty.encodeToString(
    FavoritesFile.serializer(),
    FavoritesFile(FORMAT, 1, visibleFavorites.map { FavoritesFile.Entry(it.id, it.kind, it.place, it.category) }),
)

/** Adds the places of a file and never replaces one. Returns null when the file is not usable. */
fun AppData.importFavorites(text: String, newId: () -> String = { UUID.randomUUID().toString() }): AppData? {
    val file = try {
        AppJson.decodeFromString<FavoritesFile>(text)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val valid = file.favorites.all { it.place.lat in -90.0..90.0 && it.place.lon in -180.0..180.0 && it.place.name.isNotBlank() && it.place.name.length <= 500 }
    if (file.format != FORMAT || file.version != 1 || !valid) return null
    var result = this
    for (entry in file.favorites) {
        val known = result.visibleFavorites
        if (known.any { it.place.name == entry.place.name && it.place.isSameSpot(entry.place) }) continue
        val single = entry.kind == FavoriteKind.HOME || entry.kind == FavoriteKind.WORK
        val kind = if (single && known.any { it.kind == entry.kind }) FavoriteKind.OTHER else entry.kind
        result = result.withFavorite(Favorite(newId(), kind, entry.place, entry.category))
    }
    return result
}
