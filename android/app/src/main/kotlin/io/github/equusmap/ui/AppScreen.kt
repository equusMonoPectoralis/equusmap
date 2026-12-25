package io.github.equusmap.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.Panel
import io.github.equusmap.Picking
import io.github.equusmap.R
import io.github.equusmap.SearchFor
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.TravelMode
import io.github.equusmap.map.MapCanvas
import io.github.equusmap.map.MapContent
import io.github.equusmap.map.MapEvents
import io.github.equusmap.map.MapLeg
import io.github.equusmap.map.Mark
import io.github.equusmap.map.STOP
import io.github.equusmap.map.Tracking
import io.github.equusmap.navigation.Guidance
import io.github.equusmap.net.Point
import io.github.equusmap.net.Problem
import io.github.equusmap.net.line
import io.github.equusmap.net.point
import io.github.equusmap.offline.Area
import io.github.equusmap.ui.theme.Space
import io.github.equusmap.ui.theme.goodColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Page { MAP, SETTINGS, FAVORITES, HISTORY, AREAS, AREA, REGION, KINDS, DEVICES }

@Composable
fun AppScreen(model: MainViewModel, dark: Boolean) {
    val state by model.state.collectAsStateWithLifecycle()
    val data by model.data.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.MAP) }
    // Some pages are opened from the map and from the settings, and go back there.
    var origin by rememberSaveable { mutableStateOf(Page.MAP) }
    // The settings stay where they were scrolled while one of their pages is open.
    val pages = rememberSaveableStateHolder()
    val open = { next: Page -> if (next == Page.FAVORITES || next == Page.REGION || next == Page.KINDS) origin = page; if (next == Page.MAP) pages.removeState(Page.SETTINGS); page = next }
    val back = { page = origin }
    val client = model.client
    val setup by model.setup.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(client) { if (client != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.watchSetup() } }
    val server = setup
    when {
        data.sealedToken == null || client == null -> ConnectScreen(model, state, data.server)
        server != null && page == Page.REGION -> RegionScreen(model, server, dark, back)
        server != null && !server.mapReady && server.state == "choose" && server.canChoose -> RegionScreen(model, server, dark, null)
        server != null && !server.mapReady -> PreparingScreen(model, server, dark) { open(Page.REGION) }
        page == Page.SETTINGS -> pages.SaveableStateProvider(Page.SETTINGS) { SettingsScreen(model, state, data, open) }
        page == Page.FAVORITES -> FavoritesScreen(model, data, back, open)
        page == Page.KINDS -> KindsScreen(data, model::update, back)
        page == Page.HISTORY -> HistoryScreen(model, state, data) { page = it }
        page == Page.DEVICES -> DevicesScreen(model) { page = Page.SETTINGS }
        page == Page.AREAS -> AreasScreen(model, state) { page = it }
        page == Page.AREA -> AreaPicker(model, state, dark) { page = it }
        // The map keeps its place while another page is open.
        else -> pages.SaveableStateProvider(Page.MAP) { MapScreen(model, state, data, dark, open) }
    }
}

/** The map that turns with the road, under the instructions. */
@Composable
private fun BoxScope.GuidanceMap(model: MainViewModel, state: UiState, data: AppData, g: Guidance, position: Location?, style: String?, dark: Boolean, offline: Boolean, landscape: Boolean) {
    var hidden by remember { mutableStateOf(0 to 0) }
    val density = LocalDensity.current
    var overview by remember { mutableIntStateOf(0) }
    var northUp by rememberSaveable { mutableStateOf(false) }
    var turned by remember { mutableFloatStateOf(0f) }
    MapCanvas(
        MapContent(
            style = style, dark = dark, options = data.mapOptions, kinds = data.kinds(g.mode == TravelMode.CAR), region = (state.region as? Load.Ready)?.value,
            pin = g.destination.point, marks = g.marks, routes = listOf(g.line), location = g.location ?: position,
            tracking = if (!state.following) Tracking.NONE else if (northUp) Tracking.DRIVING_NORTH else Tracking.DRIVING, overview = overview, guiding = true,
            top = WindowTop() + hidden.first, bottom = hidden.second, start = if (landscape) WindowSide(left = true) + with(density) { SidePanel.roundToPx() } else 0, end = WindowSide(left = false),
        ),
        remember(model) {
            object : MapEvents {
                override fun onTrackingLost() = model.follow(false)
                override fun onTurned(bearing: Double) { turned = bearing.toFloat() }
            }
        },
        stringResource(R.string.map_description), Modifier.fillMaxSize(),
    )
    NavigationOverlay(
        model.navigator, g, offline, landscape, state.following, { model.follow(true) },
        { model.follow(false); overview++ }, { t, b -> hidden = t to b },
    )
    Surface(
        { if (state.following) northUp = !northUp else model.follow(true) },
        Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(Space.m).padding(top = with(density) { hidden.first.toDp() } + Space.s).size(48.dp),
        shape = CircleShape, color = Color.Transparent,
    ) {
        Image(painterResource(R.drawable.map_compass), stringResource(if (northUp) R.string.road_up else R.string.north_up), Modifier.graphicsLayer { rotationZ = -turned })
    }
}

/** The map under a fixed pin, to choose a point. */
@Composable
private fun BoxScope.PickerMap(model: MainViewModel, state: UiState, data: AppData, picking: Picking, position: Location?, style: String?, dark: Boolean) {
    var at by remember { mutableStateOf(model.mapCentre) }
    val density = LocalDensity.current
    MapCanvas(
        MapContent(style = style, dark = dark, options = data.mapOptions, kinds = data.kinds(false), region = (state.region as? Load.Ready)?.value, openAt = model.mapCentre, lookAt = picking.start, location = position, compassTop = WindowTop() + with(density) { 80.dp.roundToPx() }),
        remember(model) {
            object : MapEvents {
                override fun onMoved(centre: Point, zoom: Double) { model.mapCentre = centre; model.mapZoom = zoom; at = centre }
            }
        },
        stringResource(R.string.map_description), Modifier.fillMaxSize(),
    )
    PointPicker(picking, model::cancelPicking) { (at ?: picking.start)?.let(model::usePoint) }
}

@Composable
private fun MapScreen(model: MainViewModel, state: UiState, data: AppData, dark: Boolean, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val position by model.position.collectAsStateWithLifecycle()
    var bottom by remember { mutableIntStateOf(0) }
    var start by remember { mutableIntStateOf(0) }
    var header by remember { mutableIntStateOf(0) }
    var layers by rememberSaveable { mutableStateOf(false) }
    var explainLocation by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val denied = stringResource(R.string.location_denied)
    val gpsOff = stringResource(R.string.gps_off)
    val openSettings = stringResource(R.string.open_settings)

    fun offerSettings(text: String, intent: Intent) = scope.launch {
        if (snackbar.showSnackbar(text, openSettings) == SnackbarResult.ActionPerformed) context.startActivity(intent)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (model.phone.allowed) { model.startLocation(); model.follow(true) }
        else offerSettings(denied, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
    fun locate() = when {
        !model.phone.allowed -> explainLocation = true
        !model.phone.enabled -> { offerSettings(gpsOff, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); Unit }
        else -> { model.startLocation(); model.follow(true) }
    }

    val guidance by model.navigator.state.collectAsStateWithLifecycle()
    val askNotification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.navigate() }
    fun startNavigation() {
        // Guidance works without the notification, so a refusal changes nothing.
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else model.navigate()
    }

    val panel = state.panel
    val directions = panel as? Panel.Directions
    val routes = (directions?.routes as? Load.Ready)?.value.orEmpty()
    val journey = directions?.takeIf { it.mode == TravelMode.TRANSIT }?.let { d -> (d.journeys as? Load.Ready)?.value?.journeys?.getOrNull(d.selected) }
    val rides = remember(journey) { journey?.legs.orEmpty().map { MapLeg(it.points, it.paint, it.onFoot) }.filter { it.points.size > 1 } }
    val lines = remember(routes) { routes.map { r -> r.line } }
    BackHandler(state.picking != null, model::cancelPicking)
    BackHandler(panel != Panel.None && state.picking == null) {
        if (directions?.along != null) { model.along(null); return@BackHandler }
        val to = directions?.to
        model.show(if (to != null) Panel.Spot(to) else Panel.None)
    }

    // Without the server, the map comes from the area being looked at, or driven through.
    val offline by model.offline.collectAsStateWithLifecycle()
    val areas by model.areas.collectAsStateWithLifecycle()
    var centre by remember { mutableStateOf(model.mapCentre) }
    val look = guidance?.location?.point ?: centre
    var area by remember { mutableStateOf<Area?>(null) }
    if (offline) look?.let { model.backend.areas.covering(it) }?.let { if (it != area) area = it }
    val mapVersion by model.backend.mapVersion.collectAsStateWithLifecycle()
    val style = remember(dark, offline, areas, area, mapVersion) { model.backend.mapStyle(dark, offline, look) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp || (maxWidth > maxHeight && maxWidth >= 600.dp)
        val landscape = maxWidth > maxHeight
        val tall = constraints.maxHeight * 0.52f
        guidance?.let { g ->
            GuidanceMap(model, state, data, g, position, style, dark, offline, landscape)
            return@BoxWithConstraints
        }
        state.picking?.let { picking ->
            PickerMap(model, state, data, picking, position, style, dark)
            return@BoxWithConstraints
        }
        if (panel == Panel.None) start = 0
        // The places found come first: their number is the one of the list.
        val marks = remember(directions?.along, directions?.stops) {
            (directions?.along?.places as? Load.Ready)?.value.orEmpty().map { Mark(it.place.point, directions?.along?.kind?.image ?: STOP) } +
                directions?.stops.orEmpty().map { Mark(it.point, STOP) }
        }
        val pin = (panel as? Panel.Spot)?.place ?: directions?.to
        val reach = panel as? Panel.Reach
        val zone = remember(reach?.area) { (reach?.area as? Load.Ready)?.value.orEmpty() }
        MapCanvas(
            MapContent(
                style = style, dark = dark, options = data.mapOptions, kinds = data.kinds(false), region = (state.region as? Load.Ready)?.value,
                pin = pin?.point ?: reach?.from, measure = (panel as? Panel.Measure)?.points.orEmpty(), reach = zone, marks = marks, routes = lines, selected = directions?.selected ?: 0, legs = rides,
                location = position, tracking = if (state.following) Tracking.NORTH else Tracking.NONE,
                top = header, compassTop = header + with(density) { 60.dp.roundToPx() }, bottom = bottom, start = start, end = WindowSide(left = false),
            ),
            remember(model) {
                val onCentre = { p: Point -> centre = p }
                val marked = { i: Int -> ((model.state.value.panel as? Panel.Directions)?.along?.places as? Load.Ready)?.value?.getOrNull(i)?.let { model.addStop(it.place) }; Unit }
                object : MapEvents {
                    override fun onLongPress(at: Point) = model.longPress(at)
                    override fun onTap(at: Point) = model.tap(at)
                    override fun onRouteTap(index: Int) = model.select(index)
                    override fun onMoved(centre: Point, zoom: Double) { model.mapCentre = centre; model.mapZoom = zoom; onCentre(centre) }
                    override fun onMark(index: Int) { marked(index) }
                    override fun onTrackingLost() = model.follow(false)
                }
            },
            stringResource(R.string.map_description),
            Modifier.fillMaxSize(),
        )

        Box(Modifier.fillMaxSize().offset(y = with(density) { -bottom.toDp() }).windowInsetsPadding(WindowInsets.safeDrawing.only(if (bottom == 0) WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal))) {
            Attribution(Modifier.align(Alignment.BottomStart).padding(start = with(density) { start.toDp() } + Space.s, end = 88.dp, bottom = Space.xs))
            Column(
                Modifier.align(Alignment.BottomEnd).padding(horizontal = Space.l).padding(bottom = if (panel == Panel.None) 0.dp else Space.m),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                MapButton(
                    R.drawable.ic_locate, R.string.locate, 50.dp,
                    if (state.following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, ::locate,
                )
            }
        }

        if (panel == Panel.None) Dock(
            model, data,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { bottom = it.height }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(horizontal = Space.m, vertical = Space.s),
        ) { onPage(Page.FAVORITES) }
        if (panel != Panel.None) {
            val covered = { b: Int, s: Int -> bottom = b; start = s }
            when (panel) {
                is Panel.Spot -> AppSheet("spot", wide, header, SheetHeight.SUMMARY, covered) { PlaceSheet(model, data, panel.place) }
                is Panel.Directions -> AppSheet("route", wide, header, SheetHeight.HALF, covered) { RouteSheet(model, state, panel, ::locate, ::startNavigation) }
                is Panel.Measure -> AppSheet("measure", wide, header, SheetHeight.SUMMARY, covered) { MeasureSheet(model, panel) }
                is Panel.Reach -> AppSheet("reach", wide, header, SheetHeight.SUMMARY, covered) { ReachSheet(model, panel) }
                Panel.None -> Unit
            }
        }

        val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.onSizeChanged { header = it.height }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = Space.s)) {
                Box(sides.padding(horizontal = Space.l).widthIn(max = if (wide && panel != Panel.None) 360.dp else 560.dp)) {
                    if (directions != null) RouteFields(model, directions) { model.show(Panel.None) }
                    else {
                        val title = when (panel) {
                            is Panel.Spot -> panel.place.name
                            is Panel.Measure -> stringResource(R.string.measure)
                            is Panel.Reach -> stringResource(R.string.reach)
                            else -> null
                        }
                        val health = overall(model.services.collectAsStateWithLifecycle().value)
                        SearchBar(
                            title, alert = offline || state.region is Load.Failed, warning = health == Overall.DOWN || health == Overall.PARTLY_DOWN,
                            { model.openSearch(SearchFor.EXPLORE) }, { onPage(Page.SETTINGS) },
                        ) { model.show(Panel.None) }
                    }
                }
            }
            Row(sides.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    val failed = (state.region as? Load.Failed)?.takeIf { it.problem != Problem.UNREACHABLE }
                    if (failed == null) ConnectionNotice(offline || state.region is Load.Failed, model.backend.hasNetwork, areas.isNotEmpty(), { onPage(Page.SETTINGS) }) {
                        model.backend.retry()
                        if (state.region is Load.Failed) model.loadRegion()
                    }
                    if (!offline && panel == Panel.None) ServicesNotice(model.services.collectAsStateWithLifecycle().value) { onPage(Page.SETTINGS) }
                    val preparing = model.setup.collectAsStateWithLifecycle().value?.takeIf { !it.ready && it.mapReady && !offline }
                    if (preparing != null) Surface({ onPage(Page.REGION) }, Modifier.widthIn(max = 360.dp), shape = RoundedCornerShape(20.dp), shadowElevation = 4.dp) {
                        Column(Modifier.padding(horizontal = Space.l, vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) { SetupProgress(preparing) }
                    }
                    failed?.let {
                        Surface(Modifier.widthIn(max = 480.dp), shape = MaterialTheme.shapes.medium, shadowElevation = 3.dp) {
                            ProblemMessage(it.problem) { model.loadRegion() }
                        }
                    }
                }
                // Not over an open sheet.
                if (bottom <= tall) MapButton(R.drawable.ic_layers, R.string.layers, 44.dp) { layers = true }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        if (state.search != null) SearchScreen(model, state, data, position != null)
    }

    if (layers) LayersSheet(data, model::update, { layers = false; onPage(Page.KINDS) }, { layers = false; model.show(Panel.Measure()) }, { layers = false; model.openReach() }) { layers = false }
    if (explainLocation) {
        AppDialog(
            R.drawable.ic_locate, Tones.blue, stringResource(R.string.location_title), { explainLocation = false }, stringResource(R.string.location_text),
            stringResource(R.string.location_allow), onConfirm = {
                explainLocation = false
                ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
        )
    }
}

@Composable
private fun WindowTop(): Int = WindowInsets.safeDrawing.getTop(LocalDensity.current)

@Composable
fun Attribution(modifier: Modifier) = Surface(modifier, shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), contentColor = MaterialTheme.colorScheme.onSurface) {
    Text(stringResource(R.string.attribution), Modifier.padding(horizontal = Space.xs), style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun WindowSide(left: Boolean): Int {
    val insets = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return if (left) insets.getLeft(density, direction) else insets.getRight(density, direction)
}

/** The loss of the server cannot be missed; its return is shown for a moment. */
@Composable
private fun ConnectionNotice(lost: Boolean, hasNetwork: Boolean, hasArea: Boolean, onOpen: () -> Unit, onRetry: () -> Unit) {
    var wasLost by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(lost) { if (lost) wasLost = true else if (wasLost) { delay(4_000); wasLost = false } }
    if (!lost && !wasLost) return
    val colors = MaterialTheme.colorScheme
    Surface(
        onOpen, Modifier.widthIn(max = 420.dp), shape = RoundedCornerShape(20.dp), shadowElevation = 4.dp,
        color = if (lost) colors.errorContainer else colors.surface, contentColor = if (lost) colors.onErrorContainer else colors.onSurface,
    ) {
        Row(Modifier.padding(start = Space.m, end = if (lost) Space.xs else Space.l, top = Space.xs, bottom = Space.xs).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Icon(painterResource(if (lost) R.drawable.ic_offline else R.drawable.ic_check), null, tint = if (lost) colors.error else goodColor())
            Column(Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(if (!lost) R.string.server_back else if (hasNetwork) R.string.server_lost else R.string.no_network), style = MaterialTheme.typography.titleSmall)
                if (lost) Text(stringResource(if (hasArea) R.string.offline_with_area else R.string.offline_without_area), style = MaterialTheme.typography.bodySmall)
            }
            if (lost) IconAction(R.drawable.ic_sync, R.string.retry, onClick = onRetry)
        }
    }
}

/** Round button on the map. */
@Composable
private fun MapButton(@DrawableRes icon: Int, @StringRes label: Int, size: Dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, onClick: () -> Unit) {
    Surface(onClick, Modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.surface, contentColor = tint, shadowElevation = 4.dp) {
        Box(contentAlignment = Alignment.Center) { AppIcon(icon, Modifier.size(22.dp), stringResource(label)) }
    }
}
