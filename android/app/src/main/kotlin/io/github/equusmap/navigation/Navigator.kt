package io.github.equusmap.navigation

import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.ConnectivityManager
import android.os.SystemClock
import com.stadiamaps.ferrostar.core.CorrectiveAction
import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.RouteDeviationHandler
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import com.stadiamaps.ferrostar.core.location.toAndroidLocation
import io.github.equusmap.AppLanguage
import io.github.equusmap.R
import io.github.equusmap.data.AppStore
import io.github.equusmap.data.Place
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.TravelMode
import io.github.equusmap.data.Trip
import io.github.equusmap.map.Mark
import io.github.equusmap.map.PhoneLocation
import io.github.equusmap.map.STOP
import io.github.equusmap.net.AlongPlace
import io.github.equusmap.net.Point
import io.github.equusmap.net.ServerException
import io.github.equusmap.net.durationSeconds
import io.github.equusmap.net.line
import io.github.equusmap.net.point
import io.github.equusmap.offline.Backend
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.TripState
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.stepAdvanceDistanceEntryAndSnappedExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep

/** Under this distance, the manoeuvre after the next one is announced too. */
private const val SOON_METERS = 400.0

data class Guidance(
    val destination: Place,
    val mode: TravelMode,
    val line: List<Point>,
    val status: RouteStatus = RouteStatus.ON_ROUTE,
    val computing: Boolean = false,
    val instruction: VisualInstruction? = null,
    /** What follows shortly after [instruction]. */
    val next: VisualInstruction? = null,
    val metersToManeuver: Double = 0.0,
    val metersLeft: Double,
    val secondsLeft: Double,
    val location: Location? = null,
    val arrived: Boolean = false,
    /** Places to go through that are still ahead. */
    val stops: List<Place> = emptyList(),
    /** Rest areas along the way, for the map. */
    val rests: List<Place> = emptyList(),
    /** The last change of stops was given up: no route was found through them. */
    val stopsRefused: Boolean = false,
    /** The way already travelled: one line for each route followed, the current one last. */
    val passed: List<List<Point>> = emptyList(),
    /** No position for a while: the distances on screen are old. */
    val gpsLost: Boolean = false,
) {
    /** A turn was missed or the stops changed: the times and the next manoeuvre no longer hold. */
    val recalculating get() = !arrived && !gpsLost && (computing || status == RouteStatus.MAYBE_OFF_ROUTE || status == RouteStatus.OFF_ROUTE)
    val marks get() = rests.map { Mark(it.point, PlaceKind.REST.image) } + stops.map { Mark(it.point, STOP) }
}

/**
 * One navigation at a time. It belongs to the application, not to a screen, so
 * it goes on with the screen off; [NavigationService] keeps the process alive.
 */
class Navigator(private val context: Context, private val store: AppStore, private val backend: Backend, private val rerouting: RerouteConfig = RerouteConfig()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phone = PhoneLocation(context)
    private val guidance = MutableStateFlow<Guidance?>(null)
    val state: StateFlow<Guidance?> = guidance.asStateFlow()
    private val language get() = AppLanguage.wrap(context).getString(R.string.guidance_language)
    var voice: VoiceGuide? = null
        private set
    private var core: FerrostarCore? = null
    private var monitor = RerouteMonitor(rerouting)
    private val catcher = StepCatcher()
    private var lastFix: Any? = null
    @Volatile private var lastHeard = 0L
    private var lastAttemptFailed = false
    private var startedAt = 0L
    private var restJob: Job? = null
    private var routeJob: Job? = null
    private var meters = 0.0
    private var progress = LineProgress(emptyList())

    fun start(route: Route, destination: Place, mode: TravelMode, stops: List<Place> = emptyList()) {
        stop()
        val guide = VoiceGuide(context, language, store.data.value.muted).also { it.start(); voice = it }
        monitor = RerouteMonitor(rerouting)
        catcher.reset()
        val engine = FerrostarCore(
            // The engine opens no connection: rerouting is decided by RerouteMonitor; the engine never asks for a route.
            CustomRouteProvider { _, _ -> throw UnsupportedOperationException() },
            OkHttpClientProvider(OkHttpClient()),
            GpsProvider(phone, ::onFix),
            config(mode),
            null,
        )
        engine.deviationHandler = RouteDeviationHandler { _, _, _ -> CorrectiveAction.DoNothing }
        engine.spokenInstructionObserver = guide
        core = engine
        backend.use(this, true)
        startedAt = System.currentTimeMillis() / 1000
        meters = 0.0
        guidance.value = Guidance(destination, mode, route.line, metersLeft = route.distance, secondsLeft = route.durationSeconds, stops = stops, passed = listOf(emptyList()))
        progress = LineProgress(route.line)
        engine.startNavigation(route, config(mode))
        // Refused when the phone sleeps and only the car is on; the car then keeps the app alive.
        try { context.startForegroundService(Intent(context, NavigationService::class.java)) } catch (_: IllegalStateException) { }
        scope.launch { engine.state.collect { onState(engine, it) } }
        findRests()
        lastHeard = SystemClock.elapsedRealtime()
        scope.launch { watchSignal() }
    }

    private fun onFix() {
        lastHeard = SystemClock.elapsedRealtime()
        guidance.update { it?.copy(gpsLost = false) }
    }

    /** The phone sends a position every second, also when it does not move. */
    private suspend fun watchSignal() {
        while (true) {
            delay(1_000)
            if (SystemClock.elapsedRealtime() - lastHeard > SIGNAL_MILLIS) guidance.update { it?.copy(gpsLost = !it.arrived) }
        }
    }

    /** The map does not hold rest areas: the server looks along the route. Without it, there are none. */
    private fun findRests() {
        val g = guidance.value ?: return
        if (g.mode != TravelMode.CAR || PlaceKind.REST !in store.data.value.kinds(driving = true)) return
        restJob?.cancel()
        restJob = scope.launch {
            val found = try { backend.along(PlaceKind.REST, g.line, g.mode, AppLanguage.forServer(context), MOST_RESTS) } catch (_: ServerException) { return@launch }
            // Those of the other side of the motorway are a long way round.
            guidance.update { it?.copy(rests = found.filter { r -> r.detourSeconds < REST_DETOUR_SECONDS }.map { r -> r.place }) }
        }
    }

    /** Places of one kind on what is left of the route. */
    suspend fun ahead(kind: PlaceKind): List<AlongPlace> {
        val g = guidance.value ?: return emptyList()
        return backend.along(kind, g.location?.let { lineAhead(it.point, g.line) } ?: g.line, g.mode, AppLanguage.forServer(context))
    }

    fun addStop(place: Place) = changeStops { g -> (g.stops + place).distinct().sortedBy { metersAlong(it.point, g.line) } }

    fun removeStop(place: Place) = changeStops { it.stops - place }

    /** The old stops come back when no route goes through the new ones. */
    private fun changeStops(change: (Guidance) -> List<Place>) {
        val engine = core ?: return
        val g = guidance.value?.takeIf { !it.arrived } ?: return
        guidance.update { it?.copy(stops = change(g), stopsRefused = false) }
        val heading = g.location?.takeIf { it.hasBearing() }?.bearing?.toDouble()
        changeRoute(engine, g.location?.point ?: g.line.first(), heading) {
            guidance.update { it?.copy(stops = g.stops, stopsRefused = true) }
            delay(NOTICE_MILLIS)
            guidance.update { it?.copy(stopsRefused = false) }
        }
    }

    /** A new route from [at] through what is still ahead. The old one stays until it is there. */
    private fun changeRoute(engine: FerrostarCore, at: Point, heading: Double?, onFailure: suspend () -> Unit) {
        val current = guidance.value ?: return
        routeJob?.cancel()
        guidance.update { it?.copy(computing = true) }
        routeJob = scope.launch {
            try {
                // Someone on foot can simply turn round.
                val route = backend.routes(listOf(at, *current.ahead()), current.mode, language, alternatives = 0, heading = heading.takeIf { current.mode != TravelMode.WALK }).first()
                engine.replaceRoute(route, config(current.mode))
                monitor.onRouteReplaced()
                catcher.reset()
                lastAttemptFailed = false
                progress = LineProgress(route.line)
                guidance.update { it?.copy(line = route.line, status = RouteStatus.ON_ROUTE, computing = false, passed = it.passed + listOf(emptyList())) }
                findRests()
            } catch (_: ServerException) {
                monitor.onRerouteFailed()
                guidance.update { it?.copy(computing = false) }
                onFailure()
            }
        }
    }

    /** Remembers the trip only when the user asked for a history. */
    private fun record() {
        val g = guidance.value ?: return
        if (!store.data.value.keepHistory || meters < MIN_TRIP_METERS) return
        val trip = Trip(UUID.randomUUID().toString(), startedAt, System.currentTimeMillis() / 1000, g.destination, meters)
        store.update { it.copy(trips = listOf(trip) + it.trips) }
    }

    fun stop() {
        record()
        scope.coroutineContext.cancelChildren()
        core?.stopNavigation()
        backend.use(this, false)
        core = null
        voice?.shutdown()
        voice = null
        lastFix = null
        lastAttemptFailed = false
        guidance.value = null
        context.stopService(Intent(context, NavigationService::class.java))
    }

    fun mute(on: Boolean) {
        voice?.setMuted(on)
        store.update { it.copy(muted = on) }
    }

    private fun onState(engine: FerrostarCore, state: NavigationState) {
        when (val trip = state.tripState) {
            is TripState.Navigating -> {
                meters = maxOf(meters, trip.summary.snappedDistanceTraveled)
                if (guidance.value?.arrived != true) guidance.update {
                    it?.copy(
                        instruction = trip.visualInstruction ?: it.instruction,
                        next = trip.remainingSteps.getOrNull(1)?.takeIf { s -> s.distance < SOON_METERS }?.visualInstructions?.firstOrNull(),
                        metersToManeuver = trip.progress.distanceToNextManeuver,
                        metersLeft = trip.progress.distanceRemaining,
                        secondsLeft = trip.progress.durationRemaining,
                    )
                }
                if (trip.userLocation.timestamp != lastFix) {
                    lastFix = trip.userLocation.timestamp
                    onPosition(engine, trip)
                }
            }
            is TripState.Complete -> guidance.update { it?.copy(arrived = true, metersLeft = 0.0, secondsLeft = 0.0) }
            is TripState.Idle -> Unit
        }
    }

    private fun onPosition(engine: FerrostarCore, trip: TripState.Navigating) {
        val current = guidance.value ?: return
        if (current.arrived) return
        val accuracy = trip.userLocation.horizontalAccuracy
        val at = trip.userLocation.coordinates.point
        if (hasArrived(distanceToLine(at, current.line.takeLast(1)), trip.progress.distanceRemaining, accuracy, current.mode.turnMeters().toDouble())) {
            guidance.update { it?.copy(arrived = true, status = RouteStatus.ON_ROUTE, metersLeft = 0.0, secondsLeft = 0.0, passed = it.passed.dropLast(1) + listOf(it.line)) }
            return
        }
        passStops(at, trip.progress.distanceRemaining)
        checkRoute(engine, trip)
        val steps = trip.remainingSteps.map { step -> step.geometry.map { it.point } }
        repeat(catcher.onPosition(at, accuracy, trip.progress.distanceToNextManeuver, steps)) { engine.advanceToNextStep() }
    }

    /** A stop is done once the phone was there or went past it: a new route must not go back. */
    private fun passStops(at: Point, metersLeft: Double) {
        val g = guidance.value ?: return
        val next = g.stops.firstOrNull()?.point ?: return
        val total = metersAlong(g.line.last(), g.line)
        if (metersBetween(at, next) < STOP_METERS || total - metersLeft > metersAlong(next, g.line) + STOP_METERS) guidance.update { it?.copy(stops = it.stops.drop(1)) }
    }

    private fun checkRoute(engine: FerrostarCore, trip: TripState.Navigating) {
        val current = guidance.value ?: return
        val raw = trip.userLocation
        val at = raw.coordinates.point
        val decision = monitor.onPosition(distanceToLine(at, current.line), raw.horizontalAccuracy, SystemClock.elapsedRealtime(), online() || backend.areas.covering(at, *current.ahead()) != null)
        // Away from the route, the map must show where the phone really is.
        val shown = if (decision.status == RouteStatus.ON_ROUTE) trip.snappedUserLocation else raw
        if (decision.status == RouteStatus.ON_ROUTE) lastAttemptFailed = false
        val status = if (decision.status == RouteStatus.OFF_ROUTE && lastAttemptFailed) RouteStatus.OFF_ROUTE_OFFLINE else decision.status
        // Off the route, the grey part stays where it was left.
        val passed = if (status == RouteStatus.ON_ROUTE) current.passed.dropLast(1) + listOf(progress.until(shown.coordinates.point, trip.progress.distanceRemaining)) else current.passed
        guidance.update { it?.copy(status = status, location = shown.toAndroidLocation(), passed = passed) }
        if (!decision.reroute) return
        changeRoute(engine, at, raw.courseOverGround?.degrees?.toDouble()) {
            lastAttemptFailed = true
            guidance.update { it?.copy(status = RouteStatus.OFF_ROUTE_OFFLINE) }
        }
    }

    /** A home server may be reachable without Internet, so any network counts. */
    private fun online() = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    /** The slower the travel, the closer to the turn before the next instruction shows. */
    private fun config(mode: TravelMode) = NavigationControllerConfig(
        WaypointAdvanceMode.WaypointWithinRange(100.0),
        stepAdvanceDistanceEntryAndSnappedExit(mode.turnMeters(), 5u, 32u),
        stepAdvanceDistanceToEndOfStep(mode.turnMeters(), 32u),
        RouteDeviationTracking.None,
        CourseFiltering.SNAP_TO_ROUTE,
    )

    private fun TravelMode.turnMeters(): UShort = when (this) {
        TravelMode.CAR -> 30u
        TravelMode.BIKE -> 20u
        TravelMode.WALK, TravelMode.TRANSIT -> 12u
    }

    private fun Guidance.ahead() = (stops + destination).map { it.point }.toTypedArray()

    private companion object { const val MIN_TRIP_METERS = 100.0; const val STOP_METERS = 35.0; const val NOTICE_MILLIS = 8_000L; const val SIGNAL_MILLIS = 8_000L; const val MOST_RESTS = 30; const val REST_DETOUR_SECONDS = 300 }
}

private class GpsProvider(private val phone: PhoneLocation, private val onFix: () -> Unit) : NavigationLocationProviding {
    override suspend fun lastLocation(): Location? = phone.last()
    override fun locationUpdates(intervalMillis: Long): Flow<Location> = phone.updates(intervalMillis).onEach { onFix() }
}
