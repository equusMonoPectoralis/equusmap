package io.github.equusmap

import io.github.equusmap.data.Place
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.TravelMode
import io.github.equusmap.navigation.metersBetween
import io.github.equusmap.net.AlongPlace
import io.github.equusmap.net.Journeys
import io.github.equusmap.net.PairLink
import io.github.equusmap.net.Point
import io.github.equusmap.net.Problem
import io.github.equusmap.net.Region
import io.github.equusmap.net.TravelTime
import io.github.equusmap.net.point
import kotlinx.coroutines.flow.map
import uniffi.ferrostar.Route

sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val problem: Problem) : Load<Nothing>
}

inline fun <T, R> Load<T>.map(change: (T) -> R): Load<R> = when (this) {
    is Load.Ready -> Load.Ready(change(value))
    is Load.Failed -> this
    Load.Loading -> Load.Loading
    Load.Idle -> Load.Idle
}

/** Which field a search result fills. */
enum class SearchFor { EXPLORE, FROM, STOP, TO, HOME, WORK }

/** A point being chosen on the map, near [start] if it is known. [name] is what the user typed. */
data class Picking(val target: SearchFor, val start: Point?, val name: String?)

/** Places of one kind looked for close to the route. */
data class Along(val kind: PlaceKind, val places: Load<List<AlongPlace>>)

sealed interface Panel {
    data object None : Panel
    data class Spot(val place: Place) : Panel

    /** [from] is null for the current position. */
    data class Directions(
        val from: Place?,
        val to: Place?,
        val mode: TravelMode,
        val byMode: Map<TravelMode, Load<List<Route>>> = emptyMap(),
        val selected: Int = 0,
        val journeys: Load<Journeys> = Load.Idle,
        val time: TravelTime = TravelTime(),
        /** Places to go through, in order. */
        val stops: List<Place> = emptyList(),
        val along: Along? = null,
    ) : Panel {
        val routes: Load<List<Route>> get() = byMode[mode] ?: Load.Idle
    }

    /** A distance in straight lines between points touched on the map. */
    data class Measure(val points: List<Point> = emptyList()) : Panel {
        val meters get() = points.zipWithNext { a, b -> metersBetween(a, b) }.sum()
    }

    /** What can be reached from a point; [area] is made of polygons with their holes. */
    data class Reach(val from: Point, val mode: TravelMode, val minutes: Int, val area: Load<List<List<List<Point>>>> = Load.Idle) : Panel
}

data class UiState(
    val connecting: Load<Unit> = Load.Idle,
    val pairLink: PairLink? = null,
    val region: Load<Region> = Load.Idle,
    val search: SearchFor? = null,
    val query: String = "",
    val results: Load<List<Place>> = Load.Idle,
    /** What kind of place the results are, and from where they are sorted. */
    val kind: PlaceKind? = null,
    val near: Point? = null,
    val picking: Picking? = null,
    val panel: Panel = Panel.None,
    val following: Boolean = false,
    val waitingForPosition: Boolean = false,
    val sync: Load<Unit> = Load.Idle,
    val erase: Load<Unit> = Load.Idle,
)
