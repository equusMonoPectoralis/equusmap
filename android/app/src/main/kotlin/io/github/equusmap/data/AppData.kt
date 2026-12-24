package io.github.equusmap.data

import kotlinx.serialization.Serializable

@Serializable
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double) {
    fun isSameSpot(other: Place) = Math.abs(lat - other.lat) < 1e-5 && Math.abs(lon - other.lon) < 1e-5
}

enum class FavoriteKind { HOME, WORK, FRIEND, OTHER }

@Serializable
data class Favorite(
    val id: String,
    val kind: FavoriteKind,
    val place: Place,
    /** Personal category, only for [FavoriteKind.OTHER]. */
    val category: String = "",
    /** Last revision known by the server; 0 when it was never sent. */
    val rev: Long = 0,
    /** Changed on this phone since the last sync. */
    val dirty: Boolean = true,
    val deleted: Boolean = false,
)

/** A finished trip. No trace of the way: only where it went, when and how far. */
@Serializable
data class Trip(val id: String, val startedAt: Long, val endedAt: Long, val destination: Place, val meters: Double, val sent: Boolean = false)

/** What the map shows besides roads and names. */
@Serializable
data class MapOptions(
    val places: Boolean = true, val buildings3d: Boolean = false,
    /** Names of the [PlaceKind]s that the map leaves out. */
    val hidden: Set<String> = emptySet(),
) {
    /** At the wheel, only what a driver may need. */
    fun driving() = copy(hidden = hidden + PlaceKind.entries.filter { it !in PlaceKind.forDrivers }.map { it.name })
}

/** [costing] is the name for the routing engine; empty for public transport, which has its own. */
enum class TravelMode(val costing: String) { CAR("auto"), BIKE("bicycle"), WALK("pedestrian"), TRANSIT("") }

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

/** Everything the app remembers. Private choices are off until the user turns them on. */
@Serializable
data class AppData(
    val server: String? = null,
    /** Device token, encrypted with a key that never leaves the phone's keystore. */
    val sealedToken: String? = null,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val mapOptions: MapOptions = MapOptions(),
    /** Last way of travelling chosen. */
    val travelMode: TravelMode = TravelMode.CAR,
    val keepRecents: Boolean = true,
    val recents: List<Place> = emptyList(),
    val favorites: List<Favorite> = emptyList(),
    val syncFavorites: Boolean = false,
    val syncRev: Long = 0,
    val keepHistory: Boolean = false,
    val sendHistory: Boolean = false,
    val trips: List<Trip> = emptyList(),
    val muted: Boolean = false,
) {
    val visibleFavorites get() = favorites.filter { !it.deleted }

    fun withRecent(place: Place): AppData =
        if (!keepRecents) this
        else copy(recents = (listOf(place) + recents.filterNot { it.isSameSpot(place) }).take(MAX_RECENTS))

    /** Home and work are unique: saving a new one replaces the previous one. */
    fun withFavorite(favorite: Favorite): AppData {
        val single = favorite.kind == FavoriteKind.HOME || favorite.kind == FavoriteKind.WORK
        val previous = favorites.find {
            it.id == favorite.id || (single && !it.deleted && it.kind == favorite.kind)
        }
        val saved = if (previous == null) favorite else favorite.copy(id = previous.id, rev = previous.rev)
        return copy(favorites = favorites.filterNot { it.id == saved.id } + saved.copy(dirty = true, deleted = false))
    }

    /** Keeps a marker when the server knows the favorite, so that the deletion can be synced. */
    fun withoutFavorite(id: String): AppData = copy(
        favorites = favorites.mapNotNull {
            when {
                it.id != id -> it
                it.rev == 0L -> null
                else -> it.copy(deleted = true, dirty = true)
            }
        },
    )

    companion object { const val MAX_RECENTS = 20 }
}
