package io.github.equusmap.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.Panel
import io.github.equusmap.R
import io.github.equusmap.SearchFor
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.ThemeChoice
import io.github.equusmap.map.MapCanvas
import io.github.equusmap.map.MapContent
import io.github.equusmap.map.MapEvents
import io.github.equusmap.map.Tracking
import io.github.equusmap.net.Point
import io.github.equusmap.net.ServerClient
import io.github.equusmap.ui.theme.Space
import kotlinx.coroutines.launch

enum class Page { MAP, SETTINGS, FAVORITES, HISTORY }

@Composable
fun AppScreen(model: MainViewModel, dark: Boolean) {
    val state by model.state.collectAsStateWithLifecycle()
    val data by model.data.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.MAP) }
    val client = model.client
    when {
        data.sealedToken == null || client == null -> ConnectScreen(model, state, data.server)
        page == Page.SETTINGS -> SettingsScreen(model, state, data) { page = it }
        page == Page.FAVORITES -> FavoritesScreen(model, data) { page = it }
        page == Page.HISTORY -> HistoryScreen(model, state, data) { page = it }
        else -> MapScreen(model, client, state, data, dark) { page = it }
    }
}

@Composable
private fun MapScreen(model: MainViewModel, client: ServerClient, state: UiState, data: AppData, dark: Boolean, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val position by model.position.collectAsStateWithLifecycle()
    var bottom by remember { mutableIntStateOf(0) }
    var start by remember { mutableIntStateOf(0) }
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
    var overview by remember { mutableIntStateOf(0) }

    val panel = state.panel
    val directions = panel as? Panel.Directions
    val routes = (directions?.routes as? Load.Ready)?.value.orEmpty()
    val lines = remember(routes) { routes.map { r -> r.geometry.map { Point(it.lat, it.lng) } } }
    BackHandler(panel != Panel.None) {
        val to = directions?.to
        model.show(if (to != null) Panel.Spot(to) else Panel.None)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp || (maxWidth > maxHeight && maxWidth >= 600.dp)
        val landscape = maxWidth > maxHeight
        guidance?.let { g ->
            var hidden by remember { mutableStateOf(0 to 0) }
            MapCanvas(
                MapContent(
                    styleUrl = client.styleUrl(dark), dark = dark, region = (state.region as? Load.Ready)?.value,
                    pin = Point(g.destination.lat, g.destination.lon), routes = listOf(g.line), location = g.location ?: position,
                    tracking = if (state.following) Tracking.DRIVING else Tracking.NONE, overview = overview,
                    top = WindowTop() + hidden.first, bottom = hidden.second, start = if (landscape) WindowSide(left = true) + with(density) { SidePanel.roundToPx() } else 0, end = WindowSide(left = false),
                ),
                remember(model) {
                    object : MapEvents {
                        override fun onLongPress(at: Point) = Unit
                        override fun onRouteTap(index: Int) = Unit
                        override fun onMoved(centre: Point) = Unit
                        override fun onTrackingLost() = model.follow(false)
                    }
                },
                stringResource(R.string.map_description), Modifier.fillMaxSize(),
            )
            NavigationOverlay(
                model.navigator, g, landscape, state.following, { model.follow(true) },
                { model.follow(false); overview++ }, { t, b -> hidden = t to b },
            )
            return@BoxWithConstraints
        }
        if (panel == Panel.None) { bottom = 0; start = 0 }
        val pin = (panel as? Panel.Spot)?.place ?: directions?.to
        MapCanvas(
            MapContent(
                styleUrl = client.styleUrl(dark), dark = dark, region = (state.region as? Load.Ready)?.value,
                pin = pin?.let { Point(it.lat, it.lon) }, routes = lines, selected = directions?.selected ?: 0,
                location = position, tracking = if (state.following) Tracking.NORTH else Tracking.NONE,
                top = WindowTop() + with(density) { 88.dp.roundToPx() }, bottom = bottom, start = start, end = WindowSide(left = false),
            ),
            remember(model) {
                object : MapEvents {
                    override fun onLongPress(at: Point) = model.longPress(at)
                    override fun onRouteTap(index: Int) = model.select(index)
                    override fun onMoved(centre: Point) { model.mapCentre = centre }
                    override fun onTrackingLost() = model.follow(false)
                }
            },
            stringResource(R.string.map_description),
            Modifier.fillMaxSize(),
        )

        Box(Modifier.fillMaxSize().offset(y = with(density) { -bottom.toDp() }).then(if (bottom == 0) Modifier.safeDrawingPadding() else Modifier)) {
            Attribution(Modifier.align(Alignment.BottomStart).padding(start = with(density) { start.toDp() } + Space.s, end = 88.dp, bottom = Space.xs))
            Column(
                Modifier.align(Alignment.BottomEnd).padding(Space.l),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                SmallFloatingActionButton({ model.update { it.copy(theme = if (dark) ThemeChoice.LIGHT else ThemeChoice.DARK) } }) {
                    AppIcon(R.drawable.ic_layers, description = stringResource(R.string.layers))
                }
                FloatingActionButton(::locate, containerColor = MaterialTheme.colorScheme.surface) {
                    AppIcon(R.drawable.ic_locate, description = stringResource(R.string.locate))
                }
                if (panel == Panel.None) {
                    FloatingActionButton({ model.directions(null, null) }) {
                        AppIcon(R.drawable.ic_route, description = stringResource(R.string.directions))
                    }
                }
            }
        }

        if (panel != Panel.None) {
            val covered = { b: Int, s: Int -> bottom = b; start = s }
            when (panel) {
                is Panel.Spot -> AppSheet("spot", wide, SheetHeight.SUMMARY, covered) { PlaceSheet(model, data, panel.place) }
                is Panel.Directions -> AppSheet("route", wide, SheetHeight.HALF, covered) { RouteSheet(model, state, panel, ::locate, ::startNavigation) }
                Panel.None -> Unit
            }
        }

        Column(Modifier.safeDrawingPadding().padding(horizontal = Space.l, vertical = Space.s).widthIn(max = 560.dp).fillMaxWidth()) {
            Surface(
                { model.openSearch(SearchFor.EXPLORE) }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = MaterialTheme.shapes.extraLarge, shadowElevation = 3.dp, color = MaterialTheme.colorScheme.surface,
            ) {
                Row(Modifier.padding(start = Space.l, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(R.drawable.ic_search)
                    Text(
                        (panel as? Panel.Spot)?.place?.name ?: stringResource(R.string.search_hint),
                        Modifier.weight(1f).padding(horizontal = Space.m), maxLines = 1, style = MaterialTheme.typography.bodyLarge,
                    )
                    if (panel == Panel.None) IconAction(R.drawable.ic_settings, R.string.settings) { onPage(Page.SETTINGS) }
                    else IconAction(R.drawable.ic_close, R.string.close) { model.show(Panel.None) }
                }
            }
            if (panel == Panel.None) Shortcuts(model, data) { onPage(Page.FAVORITES) }
            (state.region as? Load.Failed)?.let {
                Surface(Modifier.padding(top = Space.s), shape = MaterialTheme.shapes.medium, shadowElevation = 3.dp) {
                    ProblemMessage(it.problem) { model.loadRegion() }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
        if (state.search != null) SearchScreen(model, state, data, position != null)
    }

    if (explainLocation) {
        AlertDialog(
            onDismissRequest = { explainLocation = false },
            icon = { AppIcon(R.drawable.ic_locate) },
            title = { Text(stringResource(R.string.location_title)) },
            text = { Text(stringResource(R.string.location_text)) },
            confirmButton = {
                TextButton({
                    explainLocation = false
                    ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text(stringResource(R.string.location_allow)) }
            },
            dismissButton = { TextButton({ explainLocation = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun WindowTop(): Int = androidx.compose.foundation.layout.WindowInsets.safeDrawing.getTop(LocalDensity.current)

@Composable
fun Attribution(modifier: Modifier) = Surface(modifier, shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), contentColor = MaterialTheme.colorScheme.onSurface) {
    Text(stringResource(R.string.attribution), Modifier.padding(horizontal = Space.xs), style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun WindowSide(left: Boolean): Int {
    val insets = androidx.compose.foundation.layout.WindowInsets.safeDrawing
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return if (left) insets.getLeft(density, direction) else insets.getRight(density, direction)
}

@Composable
private fun Shortcuts(model: MainViewModel, data: AppData, onFavorites: () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        for ((kind, icon, labels) in listOf(
            Triple(FavoriteKind.HOME, R.drawable.ic_home, R.string.home to R.string.set_home),
            Triple(FavoriteKind.WORK, R.drawable.ic_work, R.string.work to R.string.set_work),
        )) {
            val saved = data.visibleFavorites.find { it.kind == kind }
            AssistChip(
                { if (saved != null) model.directions(null, saved.place) else model.openSearch(if (kind == FavoriteKind.HOME) SearchFor.HOME else SearchFor.WORK) },
                { Text(stringResource(if (saved != null) labels.first else labels.second)) },
                leadingIcon = { AppIcon(icon, Modifier.heightIn(max = 18.dp)) },
                colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        }
        AssistChip(
            onFavorites, { Text(stringResource(R.string.saved_places)) }, leadingIcon = { AppIcon(R.drawable.ic_star, Modifier.heightIn(max = 18.dp)) },
            colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
        )
    }
}
