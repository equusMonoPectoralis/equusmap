package io.github.equusmap.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import io.github.equusmap.data.Place
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.ShownKinds
import io.github.equusmap.data.TravelMode
import io.github.equusmap.navigation.thin
import io.github.equusmap.net.AlongPlace
import io.github.equusmap.net.Journeys
import io.github.equusmap.net.Point
import io.github.equusmap.net.Problem
import io.github.equusmap.net.Region
import io.github.equusmap.net.ServerClient
import io.github.equusmap.net.ServerException
import io.github.equusmap.net.TravelTime
import io.github.equusmap.net.parseRoutes
import io.github.equusmap.net.routeRequest
import io.github.equusmap.net.routes
import io.github.equusmap.net.transitRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.ferrostar.Route

/**
 * Answers from the server when it can be reached, and from the areas stored on
 * this phone otherwise. The screens and the guidance do not see the difference.
 */
class Backend(context: Context, val areas: Areas) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val network = context.getSystemService(ConnectivityManager::class.java)
    private val away = MutableStateFlow(network.activeNetwork == null)

    /** True while the server cannot be reached. */
    val offline: StateFlow<Boolean> = away.asStateFlow()
    private val kept = context.getSharedPreferences("map", Context.MODE_PRIVATE)
    private val version = MutableStateFlow(kept.getString("version", null).orEmpty())

    /**
     * The map the server had when it last answered. Kept between two starts: MapLibre
     * draws the style it remembers first, which would point at a map that is gone.
     */
    val mapVersion: StateFlow<String> = version.asStateFlow()
    private val states = MutableStateFlow(emptyMap<String, String>())

    /** State of each service of the server: ok, preparing, down, off or none. Empty until it told. */
    val services: StateFlow<Map<String, String>> = states.asStateFlow()
    private var probe: Job? = null

    /** Told the places that the server proposes to show. */
    var onKinds: (ShownKinds) -> Unit = {}

    var client: ServerClient? = null
        set(value) {
            field = value
            value?.onFailure = { scope.launch { if (!away.value && checking?.isActive != true) checking = launch { check() } } }
            away.value = network.activeNetwork == null
            states.value = emptyMap()
            value?.mapVersion = version.value
            retry()
        }

    private val users = mutableSetOf<Any>()
    private var checking: Job? = null

    /** The server is only looked for while a screen or the guidance needs it. */
    fun use(by: Any, on: Boolean) {
        if (on) users += by else users -= by
        if (on) watch()
    }

    init {
        network.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { if (away.value) { probe?.cancel(); watch() } } }
            override fun onLost(network: Network) { scope.launch { lost() } }
        })
    }

    private fun lost() { away.value = true; watch() }

    private fun watch() {
        if (probe?.isActive == true) return
        probe = scope.launch {
            // Also while all is well: a map already on the screen would not tell that the server is gone.
            while (users.isNotEmpty()) {
                if (network.activeNetwork != null) check() else away.value = true
                delay(if (away.value) RETRY_MILLIS else PULSE_MILLIS)
            }
        }
    }

    /** Whether the phone has a network at all, for the right message. */
    val hasNetwork get() = network.activeNetwork != null

    fun retry() { probe?.cancel(); watch() }

    /** Asks the server for a sign of life. */
    private suspend fun check() {
        val c = client ?: return
        try {
            val health = c.quick.health()
            states.value = health.services
            onKinds(health.places)
            if (health.mapVersion.isNotEmpty() && health.mapVersion != version.value) {
                kept.edit().putString("version", health.mapVersion).apply()
                c.mapVersion = health.mapVersion
                version.value = health.mapVersion
            }
            away.value = false
        } catch (e: ServerException) {
            if (e.problem == Problem.UNREACHABLE) lost()
        }
    }

    private suspend fun <T> answer(local: (() -> T)?, remote: suspend (ServerClient) -> T): T {
        val c = client ?: throw ServerException(Problem.UNREACHABLE)
        if (local != null && away.value) return withContext(Dispatchers.Default) { local() }
        return try {
            remote(if (local != null) c.quick else c).also { away.value = false }
        } catch (e: ServerException) {
            when (e.problem) {
                Problem.UNREACHABLE -> lost()
                // The server is there without this service: the phone may still know, and the state is worth another look.
                Problem.SERVICE_DOWN, Problem.SERVICE_OFF, Problem.PREPARING -> scope.launch { check() }
                else -> throw e
            }
            withContext(Dispatchers.Default) { (local ?: throw e)() }
        }
    }

    suspend fun region(): Region = answer(areas.list.value.lastOrNull()?.let { { it.bounds } }) { it.region() }

    suspend fun search(query: String, near: Point?, language: String): List<Place> {
        val area = near?.let { areas.covering(it) } ?: areas.list.value.lastOrNull()
        return answer(area?.let { { areas.places(it).search(query, near) } }) { it.search(query, near?.let { p -> p.lat to p.lon }, language) }
    }

    suspend fun reverse(at: Point, language: String): Place? =
        answer(areas.covering(at)?.let { { areas.places(it).nearest(at) } }) { it.reverse(at.lat, at.lon, language) }

    suspend fun nearby(kind: PlaceKind, at: Point, language: String): List<Place> =
        answer(areas.covering(at)?.let { { areas.places(it).nearby(kind.id, at) ?: throw ServerException(Problem.UNREACHABLE) } }) { it.nearby(kind.id, at, language) }

    suspend fun along(kind: PlaceKind, line: List<Point>, mode: TravelMode, language: String, limit: Int = 10): List<AlongPlace> =
        answer(null) { it.along(kind.id, thin(line), mode, language, limit) }

    /** Only from the server: the engine of the phone only computes routes. */
    suspend fun reach(from: Point, mode: TravelMode, minutes: Int) = answer(null) { it.reach(from, mode, minutes) }

    /** [points] are the start, the stops and the end. */
    suspend fun routes(points: List<Point>, mode: TravelMode, language: String, alternatives: Int = 2, heading: Double? = null): List<Route> =
        answer(areas.covering(*points.toTypedArray())?.let { { parseRoutes(areas.router(it).route(routeRequest(points, mode, language, alternatives, heading))) } }) {
            it.routes(points, mode, language, alternatives, heading)
        }

    /** Only from the server: timetables are too large for a phone and change too often. */
    suspend fun journeys(from: Point, to: Point, time: TravelTime, language: String): Journeys =
        answer(null) { it.journeys(transitRequest(from, to, time, language)) }

    /** The map to draw: an address on the server, or the text of a style that only uses local files. */
    fun mapStyle(dark: Boolean, offline: Boolean, near: Point?): String? {
        val area = if (offline) near?.let { areas.covering(it) } ?: areas.list.value.lastOrNull() else null
        return area?.let { areas.style(it, dark) } ?: client?.styleUrl(dark)
    }

    private companion object { const val RETRY_MILLIS = 15_000L; const val PULSE_MILLIS = 30_000L }
}
