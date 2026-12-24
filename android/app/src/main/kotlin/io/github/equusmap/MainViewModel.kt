package io.github.equusmap

import android.app.Application
import android.location.Location
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.equusmap.data.AppData
import io.github.equusmap.data.Favorite
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.Place
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.SecretBox
import io.github.equusmap.data.Sync
import io.github.equusmap.data.TravelMode
import io.github.equusmap.data.forNewServer
import io.github.equusmap.map.PhoneLocation
import io.github.equusmap.navigation.metersAlong
import io.github.equusmap.navigation.metersBetween
import io.github.equusmap.net.AlongPlace
import io.github.equusmap.net.Health
import io.github.equusmap.net.Journeys
import io.github.equusmap.net.MapRegion
import io.github.equusmap.net.PairLink
import io.github.equusmap.net.Point
import io.github.equusmap.net.Problem
import io.github.equusmap.net.Region
import io.github.equusmap.net.ServerClient
import io.github.equusmap.net.ServerException
import io.github.equusmap.net.Setup
import io.github.equusmap.net.TravelTime
import io.github.equusmap.net.parsePairLink
import io.github.equusmap.offline.Area
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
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

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = (app as EquusApp).store
    val data: StateFlow<AppData> = store.data
    private val ui = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = ui.asStateFlow()
    val phone = PhoneLocation(app)
    val navigator = (app as EquusApp).navigator
    val backend = (app as EquusApp).backend
    val download = (app as EquusApp).download
    private val here = MutableStateFlow<Location?>(null)
    val position: StateFlow<Location?> = here.asStateFlow()

    var client: ServerClient? = null
        private set
    val offline: StateFlow<Boolean> = backend.offline
    val services: StateFlow<Map<String, String>> = backend.services
    val transit: StateFlow<Boolean> = backend.services.map { it["transit"] == "ok" }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val areas: StateFlow<List<Area>> = backend.areas.list
    private val serverSetup = MutableStateFlow<Setup?>(null)

    /** Null until the server told, or when it is too old to tell. */
    val setup: StateFlow<Setup?> = serverSetup.asStateFlow()
    private val catalogue = MutableStateFlow<Load<List<MapRegion>>>(Load.Idle)
    val regions: StateFlow<Load<List<MapRegion>>> = catalogue.asStateFlow()
    private var searchJob: Job? = null
    private var routeJobs: List<Job> = emptyList()
    private var alongJob: Job? = null
    private var reachJob: Job? = null
    private var locationJob: Job? = null
    private val sync = Sync(store)
    private val language get() = AppLanguage.forServer(getApplication())

    /** Centre of the visible map: results nearby come first. */
    var mapCentre: Point? = null
    var mapZoom = 0.0

    /** What is around the phone comes first, unless the map was moved to look at another town. */
    private fun near(): Point? {
        val me = here.value ?: phone.takeIf { it.allowed }?.last()
        val phoneAt = me?.let { Point(it.latitude, it.longitude) } ?: return mapCentre
        return mapCentre?.takeIf { mapZoom >= TOWN_ZOOM && metersBetween(it, phoneAt) > ELSEWHERE_METERS } ?: phoneAt
    }

    init {
        useSavedServer()
        viewModelScope.launch {
            // Sync at start, then a moment after each change that has to be sent.
            data.map { d -> Triple(d.syncFavorites, d.sendHistory, d.favorites.filter { it.dirty } to d.trips.filter { !it.sent }) }
                .distinctUntilChanged().collectLatest { (favorites, trips, pending) ->
                    delay(SYNC_PAUSE_MILLIS)
                    if (favorites || (trips && pending.second.isNotEmpty())) syncNow().join()
                }
        }
        // What an older or missing server could not tell is asked again once it answers.
        viewModelScope.launch { offline.drop(1).collect { away -> if (!away && client != null) { loadRegion(); retryRoutes() } } }
        // The timetables became known, or went away, while a route was on the screen.
        viewModelScope.launch {
            transit.collect { on ->
                val p = state.value.panel as? Panel.Directions ?: return@collect
                if (on && p.journeys == Load.Idle) computeRoute() else if (!on && p.mode == TravelMode.TRANSIT) showMode(TravelMode.CAR)
            }
        }
        // Open the map where the user is, when that is already allowed.
        if (phone.allowed && phone.enabled) follow(true)
    }

    private fun useSavedServer() {
        client = getApplication<EquusApp>().useSavedServer()
        serverSetup.value = null
        catalogue.value = Load.Idle
        if (client != null) loadRegion()
        else if (data.value.sealedToken != null) store.update { it.copy(sealedToken = null) }
    }

    /** Follows the preparation of the map while a screen shows it. */
    suspend fun watchSetup() {
        while (true) {
            val before = serverSetup.value
            val now = try { client?.quick?.setup() } catch (_: ServerException) { null }
            if (now != null) {
                serverSetup.value = now
                val changed = before != null && (now.mapReady && !before.mapReady || now.ready && !before.ready || now.region != before.region)
                if (now.mapReady && (changed || state.value.region is Load.Failed)) loadRegion()
            }
            delay(if (now?.ready == false) SETUP_MILLIS else SETUP_READY_MILLIS)
        }
    }

    fun loadRegions() { if (catalogue.value !is Load.Ready) run({ catalogue.value = it }) { it.regions() } }

    fun chooseRegion(id: String) = run<Unit>({ load -> if (load is Load.Failed) catalogue.value = load }) { c ->
        c.chooseRegion(id)
        serverSetup.update { it?.copy(state = "preparing", region = id, name = (catalogue.value as? Load.Ready)?.value?.find { r -> r.id == id }?.name ?: id, step = 0, done = 0, total = 0, error = "") }
        delay(SETUP_MILLIS)
    }

    fun loadRegion() = run({ load -> ui.update { it.copy(region = load) } }) { backend.region() }

    private fun <T> run(show: (Load<T>) -> Unit, work: suspend (ServerClient) -> T): Job = viewModelScope.launch {
        val c = client ?: return@launch
        show(Load.Loading)
        try {
            show(Load.Ready(work(c)))
        } catch (e: ServerException) {
            show(Load.Failed(e.problem))
            if (e.problem == Problem.SIGNED_OUT) forgetServer()
        }
    }

    // Connection

    /** A code works once: a second request, from a double tap or a QR code read twice, would report it as already used. */
    fun connect(address: HttpUrl, code: String) = viewModelScope.launch {
        if (state.value.connecting == Load.Loading) return@launch
        ui.update { it.copy(connecting = Load.Loading) }
        try {
            val visitor = ServerClient(address, null)
            visitor.health()
            val token = visitor.pair(code.trim(), "${Build.MANUFACTURER} ${Build.MODEL}".take(100))
            store.update { it.copy(server = address.toString(), sealedToken = SecretBox.seal(token)).forNewServer() }
            ui.value = UiState()
            useSavedServer()
            syncNow()
        } catch (e: ServerException) {
            ui.update { it.copy(connecting = Load.Failed(e.problem)) }
        }
    }

    /** Asks an address whether an equusMap server answers there. Nothing secret is sent. */
    suspend fun test(address: HttpUrl): Load<Health> =
        try { Load.Ready(ServerClient(address, null).quick.health()) } catch (e: ServerException) { Load.Failed(e.problem) }

    /** The new address is kept only if the same server answers there with this phone's token. */
    fun changeAddress(address: HttpUrl) = viewModelScope.launch {
        val token = data.value.sealedToken?.let(SecretBox::open) ?: return@launch
        ui.update { it.copy(connecting = Load.Loading) }
        try {
            ServerClient(address, token).run { health(); region() }
            navigator.stop()
            store.update { it.copy(server = address.toString()) }
            useSavedServer()
            ui.update { it.copy(connecting = Load.Idle) }
        } catch (e: ServerException) {
            ui.update { it.copy(connecting = Load.Failed(e.problem)) }
        }
    }

    fun forgetServer() {
        navigator.stop()
        client = null
        backend.client = null
        HttpRequestUtil.setOkHttpClient { throw IllegalStateException("No server configured") }
        store.update { it.copy(sealedToken = null) }
        ui.update { UiState(connecting = it.region.let { r -> if (r is Load.Failed) r else Load.Idle }) }
    }

    /** Revokes the token on the server when it can be reached, then forgets it. */
    fun disconnect() = viewModelScope.launch {
        val c = client
        forgetServer()
        ui.value = UiState()
        if (c != null) try { c.revokeThisDevice() } catch (_: ServerException) { /* revoke from the server instead */ }
    }

    fun syncNow() = run({ load -> ui.update { it.copy(sync = load) } }) { sync.run(it) }

    /** Turns sending trips on only when the server accepts them. */
    fun sendHistory(on: Boolean) {
        if (!on) { store.update { it.copy(sendHistory = false) }; ui.update { it.copy(sync = Load.Idle) }; return }
        run<Unit>({ load -> ui.update { it.copy(sync = load) } }) { c ->
            if (c.health().features["history"] != true) throw ServerException(Problem.HISTORY_OFF)
            store.update { it.copy(sendHistory = true) }
        }
    }

    fun eraseHistory() {
        val wasSent = data.value.trips.any { it.sent }
        if (!wasSent) { store.update { it.copy(trips = emptyList()) }; return }
        // Nothing disappears from the phone while a copy may remain on the server.
        run<Unit>({ load -> ui.update { it.copy(erase = load) } }) { c ->
            c.deleteTrips()
            store.update { it.copy(trips = emptyList()) }
        }
    }

    /** Erases the server first: if it does not answer, the phone keeps the access needed to try again. */
    fun eraseServer() = run<Unit>({ load -> ui.update { it.copy(erase = load) } }) { c ->
        c.deleteEverything()
        store.update { it.forNewServer().copy(syncFavorites = false, sendHistory = false) }
        forgetServer()
    }

    fun erasePhone() {
        val c = client
        forgetServer()
        ui.value = UiState()
        download.cancel()
        viewModelScope.launch(Dispatchers.IO) { backend.areas.removeAll() }
        // The pieces of the map already seen tell where someone looked.
        OfflineManager.getInstance(getApplication()).resetDatabase(null)
        store.erase()
        AppLanguage.choose(getApplication(), "")
        viewModelScope.launch { try { c?.revokeThisDevice() } catch (_: ServerException) { /* revoke from the server instead */ } }
    }

    fun update(change: (AppData) -> AppData) = store.update(change)

    // Position

    fun startLocation() {
        if (locationJob?.isActive == true || !phone.allowed) return
        here.value = here.value ?: phone.last()
        locationJob = viewModelScope.launch {
            phone.updates().collect { fix ->
                here.value = fix
                if (state.value.waitingForPosition) computeRoute()
            }
        }
    }

    fun stopLocation() { locationJob?.cancel(); locationJob = null }

    fun follow(on: Boolean) = ui.update { it.copy(following = on) }

    // Search

    fun openSearch(target: SearchFor) = ui.update { it.copy(search = target, query = "", results = Load.Idle, kind = null) }

    fun closeSearch() { searchJob?.cancel(); ui.update { it.copy(search = null) } }

    fun type(text: String) {
        ui.update { it.copy(query = text, results = if (text.isBlank()) Load.Idle else it.results, kind = if (text.isBlank()) null else it.kind) }
        searchJob?.cancel()
        if (text.isBlank()) return
        searchJob = viewModelScope.launch {
            delay(TYPING_PAUSE_MILLIS)
            // Keep the previous results on screen while the next ones load.
            val near = near()
            val words = AppLanguage.wrap(getApplication())
            var kind = if (near == null) null else PlaceKind.of(text) { words.getString(it.label) }
            run<List<Place>>({ load -> ui.update { if (load == Load.Loading && it.results is Load.Ready) it else it.copy(results = load, kind = kind, near = near) } }) {
                val around = kind?.let { k -> try { near?.let { backend.nearby(k, it, language) } } catch (_: ServerException) { null } }.orEmpty()
                // Nothing of that kind, or no server to tell: the words may still be a name.
                around.ifEmpty { kind = null; backend.search(text.trim(), near, language) }
            }.join()
        }
    }

    /** The same as typing its name. */
    fun nearby(kind: PlaceKind) = type(AppLanguage.wrap(getApplication()).getString(kind.label))

    /** For an address that nobody has written on the map yet, or without the position of the phone. */
    fun pickOnMap() = ui.update {
        val typed = it.query.trim()
        val first = (it.results as? Load.Ready)?.value?.firstOrNull()?.takeIf { typed.isNotEmpty() }
        searchJob?.cancel()
        it.copy(
            search = null, following = false,
            picking = Picking(it.search ?: SearchFor.EXPLORE, first?.let { p -> Point(p.lat, p.lon) }, typed.takeIf { t -> t.any(Char::isDigit) }),
        )
    }

    fun cancelPicking() = ui.update { it.copy(picking = null) }

    fun usePoint(at: Point) {
        val picking = state.value.picking ?: return
        ui.update { it.copy(picking = null) }
        viewModelScope.launch {
            val near = try { backend.reverse(at, language) } catch (_: ServerException) { null }
            val name = picking.name ?: near?.name ?: AppLanguage.wrap(getApplication()).getString(R.string.dropped_pin)
            pick(Place(name, near?.detail ?: "%.5f, %.5f".format(Locale.ROOT, at.lat, at.lon), at.lat, at.lon), picking.target)
        }
    }

    /** [place] is null for the current position. */
    fun pick(place: Place?, target: SearchFor = state.value.search ?: SearchFor.EXPLORE) {
        searchJob?.cancel()
        if (place != null) store.update { it.withRecent(place) }
        val old = state.value.panel as? Panel.Directions
        ui.update { it.copy(search = null, following = false) }
        when (target) {
            SearchFor.HOME -> if (place != null) save(Favorite(UUID.randomUUID().toString(), FavoriteKind.HOME, place))
            SearchFor.WORK -> if (place != null) save(Favorite(UUID.randomUUID().toString(), FavoriteKind.WORK, place))
            SearchFor.EXPLORE -> if (place != null) show(Panel.Spot(place))
            SearchFor.FROM -> directions(place, old?.to)
            SearchFor.TO -> directions(old?.from, place)
            SearchFor.STOP -> if (place != null) addStop(place)
        }
    }

    fun show(panel: Panel) {
        routeJobs.forEach { it.cancel() }
        alongJob?.cancel()
        reachJob?.cancel()
        ui.update { it.copy(panel = panel, waitingForPosition = false) }
    }

    /** From the place on the screen, the phone, or what the map shows. */
    fun openReach() {
        val spot = (state.value.panel as? Panel.Spot)?.place?.let { Point(it.lat, it.lon) }
        val from = spot ?: here.value?.let { Point(it.latitude, it.longitude) } ?: mapCentre ?: return
        reach(Panel.Reach(from, data.value.travelMode.takeIf { it != TravelMode.TRANSIT } ?: TravelMode.WALK, 15))
    }

    fun reach(panel: Panel.Reach) {
        show(panel)
        follow(false)
        reachJob = run<List<List<List<Point>>>>({ load -> ui.update { s -> (s.panel as? Panel.Reach)?.let { s.copy(panel = it.copy(area = load)) } ?: s } }) { backend.reach(panel.from, panel.mode, panel.minutes) }
    }

    /** A touch on the map, for the tools that wait for one. */
    fun tap(at: Point) = when (val p = state.value.panel) {
        is Panel.Measure -> { follow(false); ui.update { it.copy(panel = Panel.Measure(p.points + at)) } }
        is Panel.Reach -> reach(p.copy(from = at))
        else -> Unit
    }

    fun longPress(at: Point) {
        if (state.value.panel is Panel.Measure || state.value.panel is Panel.Reach) { tap(at); return }
        val pin = Place(AppLanguage.wrap(getApplication()).getString(R.string.dropped_pin), "%.5f, %.5f".format(Locale.ROOT, at.lat, at.lon), at.lat, at.lon)
        show(Panel.Spot(pin))
        viewModelScope.launch {
            val near = try { backend.reverse(at, language) } catch (_: ServerException) { null } ?: return@launch
            // The point stays where the finger was; only its name is completed.
            ui.update {
                if (it.panel == Panel.Spot(pin)) it.copy(panel = Panel.Spot(near.copy(lat = at.lat, lon = at.lon))) else it
            }
        }
    }

    // Areas kept on this phone

    /** Name of the town around a point, for a new area. */
    suspend fun townAt(at: Point): String {
        val place = try { backend.reverse(at, language) } catch (_: ServerException) { null }
        val town = place?.detail?.split(", ")?.firstNotNullOfOrNull { TOWN.matchEntire(it)?.groupValues?.get(1) }
        return town ?: AppLanguage.wrap(getApplication()).getString(R.string.area_number, areas.value.size + 1)
    }

    fun removeArea(area: Area) = viewModelScope.launch(Dispatchers.IO) { backend.areas.remove(area) }

    // Routes

    fun directions(from: Place?, to: Place?) {
        val old = state.value.panel as? Panel.Directions
        val stops = old?.stops.orEmpty()
        show(Panel.Directions(from, to, data.value.travelMode.takeIf { it != TravelMode.TRANSIT || (transit.value && stops.isEmpty()) } ?: TravelMode.CAR, time = old?.time ?: TravelTime(), stops = stops))
        if (to == null) openSearch(SearchFor.TO) else computeRoute()
    }

    fun swap() {
        val p = state.value.panel as? Panel.Directions ?: return
        val start = p.from ?: here.value?.let {
            Place(AppLanguage.wrap(getApplication()).getString(R.string.your_position), "", it.latitude, it.longitude)
        }
        ui.update { it.copy(panel = p.copy(stops = p.stops.reversed())) }
        directions(p.to, start)
    }

    /** Puts the place where the route meets it, between the other stops. */
    fun addStop(place: Place) {
        val p = state.value.panel as? Panel.Directions ?: return
        val line = (p.routes as? Load.Ready)?.value?.getOrNull(p.selected)?.geometry?.map { Point(it.lat, it.lng) }
        val all = p.stops.filterNot { it.isSameSpot(place) } + place
        setStops(if (line == null) all else all.sortedBy { metersAlong(Point(it.lat, it.lon), line) })
    }

    fun removeStop(place: Place) = (state.value.panel as? Panel.Directions)?.let { p -> setStops(p.stops - place) }

    private fun setStops(stops: List<Place>) {
        // Public transport has its own stops.
        ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(stops = stops, along = null, mode = if (it.mode == TravelMode.TRANSIT && stops.isNotEmpty()) TravelMode.CAR else it.mode)) } ?: s }
        computeRoute()
    }

    /** Looks for places close to the chosen route; null puts the route back. */
    fun along(kind: PlaceKind?) {
        alongJob?.cancel()
        fun put(along: Along?) = ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(along = along)) } ?: s }
        val p = state.value.panel as? Panel.Directions ?: return
        val line = (p.routes as? Load.Ready)?.value?.getOrNull(p.selected)?.geometry?.map { Point(it.lat, it.lng) }
        if (kind == null || line == null) { put(null); return }
        alongJob = run<List<AlongPlace>>({ put(Along(kind, it)) }) { backend.along(kind, line, p.mode, language) }
    }

    fun travel(mode: TravelMode) {
        store.update { it.copy(travelMode = mode) }
        showMode(mode)
    }

    private fun showMode(mode: TravelMode) =
        ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(mode = mode, selected = 0, along = null)) } ?: s }

    fun travelAt(time: TravelTime) {
        ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(time = time)) } ?: s }
        computeRoute()
    }

    fun select(index: Int) = ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(selected = index, along = null)) } ?: s }

    fun computeRoute() {
        val p = state.value.panel as? Panel.Directions ?: return
        val to = p.to ?: return
        val from = p.from?.let { Point(it.lat, it.lon) } ?: here.value?.let { Point(it.latitude, it.longitude) }
        routeJobs.forEach { it.cancel() }
        along(null)
        ui.update { it.copy(waitingForPosition = from == null) }
        if (from == null) return
        // All at once, the chosen one first: the times can be compared and changing is immediate.
        routeJobs = TravelMode.entries.filter { it != TravelMode.TRANSIT }.sortedByDescending { it == p.mode }.map { mode ->
            run<List<Route>>({ load ->
                ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(byMode = it.byMode + (mode to load), selected = 0)) } ?: s }
            }) { backend.routes(listOf(from) + (p.stops + to).map { Point(it.lat, it.lon) }, mode, language) }
        } + listOfNotNull(
            if (!transit.value || p.stops.isNotEmpty()) null else run<Journeys>({ load ->
                ui.update { s -> (s.panel as? Panel.Directions)?.let { s.copy(panel = it.copy(journeys = load, selected = 0)) } ?: s }
            }) { backend.journeys(from, Point(to.lat, to.lon), p.time, language) },
        )
    }

    /** The server is back: what it could not answer is asked again. */
    private fun retryRoutes() {
        val p = state.value.panel as? Panel.Directions ?: return
        if ((p.byMode.values + p.journeys).any { it == Load.Failed(Problem.UNREACHABLE) }) computeRoute()
    }

    fun navigate() {
        val p = state.value.panel as? Panel.Directions ?: return
        val route = (p.routes as? Load.Ready)?.value?.getOrNull(p.selected) ?: return
        navigator.start(route, p.to ?: return, p.mode, p.stops)
        show(Panel.None)
        follow(true)
    }

    fun save(favorite: Favorite) = store.update { it.withFavorite(favorite) }

    // Links from other apps

    fun open(uri: Uri) {
        val text = uri.toString()
        parsePairLink(text)?.let { link -> if (client == null) ui.update { it.copy(pairLink = link) }; return }
        when (val link = parseGeo(text)) {
            is GeoLink.Spot -> if (link.label == null) longPress(link.point) else show(Panel.Spot(Place(link.label, "", link.point.lat, link.point.lon)))
            is GeoLink.Search -> { openSearch(SearchFor.EXPLORE); type(link.query) }
            null -> Unit
        }
    }

    fun pairLinkShown() = ui.update { it.copy(pairLink = null) }

    private companion object {
        const val TOWN_ZOOM = 10.0
        const val ELSEWHERE_METERS = 15_000.0

        /** "75004 Paris" */
        val TOWN = Regex("\\d{4,5} (.+)")
        const val TYPING_PAUSE_MILLIS = 250L
        const val SETUP_MILLIS = 2_000L
        const val SETUP_READY_MILLIS = 20_000L
        const val SYNC_PAUSE_MILLIS = 1_500L
    }
}
