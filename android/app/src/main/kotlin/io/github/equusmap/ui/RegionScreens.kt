package io.github.equusmap.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.map.MapCanvas
import io.github.equusmap.map.MapContent
import io.github.equusmap.map.MapEvents
import io.github.equusmap.map.worldStyle
import io.github.equusmap.net.MapRegion
import io.github.equusmap.net.Point
import io.github.equusmap.net.Region
import io.github.equusmap.net.Setup
import io.github.equusmap.net.around
import io.github.equusmap.offline.plain
import io.github.equusmap.ui.theme.Space
import java.util.Locale

private val WORLD = Region(west = -110.0, south = -45.0, east = 140.0, north = 68.0)
private val CONTINENTS = mapOf(
    "Africa" to R.string.africa, "Asia" to R.string.asia, "Australia and Oceania" to R.string.oceania, "Central America" to R.string.central_america,
    "Europe" to R.string.europe, "North America" to R.string.north_america, "South America" to R.string.south_america,
)

/** Countries are named in the language of the app; the regions inside them keep their name. */
private fun MapRegion.title(locale: Locale): String =
    if (parent in CONTINENTS && codes.size == 1) Locale.Builder().setRegion(codes[0]).build().getDisplayCountry(locale).ifEmpty { name } else name

/** The name of the map of the server; as the server writes it until the list is there. */
@Composable
fun mapName(model: MainViewModel, setup: Setup): String {
    LaunchedEffect(Unit) { model.loadRegions() }
    val regions by model.regions.collectAsStateWithLifecycle()
    return (regions as? Load.Ready)?.value?.find { it.id == setup.region }?.title(LocalConfiguration.current.locales[0]) ?: setup.name
}

/** The country of a region, or the continent of a country. */
@Composable
private fun MapRegion.place(list: List<MapRegion>, locale: Locale): String =
    CONTINENTS[parent]?.let { stringResource(it) } ?: list.find { it.name == parent }?.title(locale) ?: parent

/** Which part of the world the server keeps: asked once after the first connection, then from the settings. */
@Composable
fun RegionScreen(model: MainViewModel, setup: Setup, dark: Boolean, onBack: (() -> Unit)?) {
    val regions by model.regions.collectAsStateWithLifecycle()
    val position by model.position.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf(setup.region) }
    var byHand by rememberSaveable { mutableStateOf(setup.region.isNotEmpty()) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val list = (regions as? Load.Ready)?.value.orEmpty()
    val at = position?.let { Point(it.latitude, it.longitude) }
    val near = remember(list, at?.lat?.toInt(), at?.lon?.toInt()) { at?.let(list::around).orEmpty() }
    LaunchedEffect(Unit) { model.loadRegions(); model.startLocation() }
    // The first position known by the phone may be an old one: follow it until something is touched.
    LaunchedEffect(near) { if (!byHand && near.isNotEmpty()) chosen = near.first().id }
    val pick = { id: String -> chosen = id; byHand = true }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { model.startLocation() }
    BackHandler(query.isNotEmpty() || onBack != null) { if (query.isNotEmpty()) query = "" else onBack?.invoke() }
    val region = list.find { it.id == chosen }

    World(region, position, dark, onTap = { p ->
        // Tapping again on the same place goes from the region to its country.
        val here = list.around(p)
        if (here.isNotEmpty()) pick(here[(here.indexOfFirst { it.id == chosen } + 1) % here.size].id)
    }, header = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconAction(R.drawable.ic_back, R.string.back, onClick = onBack)
            Text(stringResource(R.string.choose_map), Modifier.padding(horizontal = if (onBack == null) Space.l else Space.xs, vertical = Space.m).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        TextField(
            query, { query = it }, Modifier.padding(horizontal = Space.l).padding(bottom = Space.m).fillMaxWidth(), singleLine = true,
            placeholder = { Text(stringResource(R.string.search_region)) }, leadingIcon = { AppIcon(R.drawable.ic_search) },
            trailingIcon = { if (query.isNotEmpty()) IconAction(R.drawable.ic_close, R.string.clear) { query = "" } },
            shape = MaterialTheme.shapes.extraLarge,
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        )
        if (query.isNotBlank()) {
            val found = remember(query, list) {
                val words = plain(query)
                list.filter { words in plain(it.title(locale)) || words in plain(it.name) }.sortedBy { !plain(it.title(locale)).startsWith(words) }.take(30)
            }
            LazyColumn(Modifier.heightIn(max = 360.dp).imePadding()) {
                items(found, key = { it.id }) { r -> Entry(R.drawable.ic_world, r.title(locale), r.place(list, locale)) { pick(r.id); query = ""; focus.clearFocus() } }
                if (found.isEmpty()) item { Message(R.drawable.ic_search, stringResource(R.string.no_region)) }
            }
        }
    }) {
        when (val r = regions) {
            is Load.Failed -> ProblemMessage(r.problem) { model.loadRegions() }
            is Load.Ready -> Unit
            else -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
        if (region == null) {
            if (list.isNotEmpty()) Text(stringResource(if (setup.fixed) R.string.region_fixed else R.string.choose_map_text), style = MaterialTheme.typography.bodyLarge)
        } else {
            Text(region.title(locale), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.region_size, fileSize(region.download), fileSize(region.storage), fileSize(setup.free)), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val others = near.filter { it.id != chosen }.take(2)
        if (others.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(R.drawable.ic_locate, Modifier.size(20.dp), stringResource(R.string.near_you))
            for (r in others) FilledTonalButton({ pick(r.id) }) { Text(r.title(locale)) }
        }
        if (position == null && !model.phone.allowed) FilledTonalButton({ ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, Modifier.fillMaxWidth()) {
            AppIcon(R.drawable.ic_locate, Modifier.size(18.dp)); Text(stringResource(R.string.use_position), Modifier.padding(start = Space.s))
        }
        if (region != null) {
            val current = region.id == setup.region && setup.state != "failed"
            val fits = region.storage < setup.free
            if (!fits) Problem(R.string.server_full)
            else if (region.storage > HEAVY) Text(stringResource(R.string.heavy_region), style = MaterialTheme.typography.bodyMedium)
            if (!setup.canChoose) Problem(if (setup.fixed) R.string.region_fixed else R.string.region_not_owner)
            Button({ if (setup.mapReady) confirm = true else { model.chooseRegion(region.id); onBack?.invoke() } }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = fits && setup.canChoose && !current) {
                Text(stringResource(if (current) R.string.current_map else R.string.use_map))
            }
        }
    }
    if (confirm && region != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(region.title(locale)) },
        text = { Text(stringResource(R.string.replace_map)) },
        confirmButton = { TextButton({ confirm = false; model.chooseRegion(region.id); onBack?.invoke() }) { Text(stringResource(R.string.use_map)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val HEAVY = 12_000_000_000L

/** The first preparation, until there is something to show. */
@Composable
fun PreparingScreen(model: MainViewModel, setup: Setup, dark: Boolean, onChange: () -> Unit) {
    val regions by model.regions.collectAsStateWithLifecycle()
    val position by model.position.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.loadRegions(); model.startLocation() }
    val region = (regions as? Load.Ready)?.value?.find { it.id == setup.region }
    World(region, position, dark, {}, null) {
        if (setup.state == "choose") Message(R.drawable.ic_wait, stringResource(R.string.region_not_owner))
        else {
            Text(mapName(model, setup), style = MaterialTheme.typography.headlineSmall)
            SetupProgress(setup)
            if (setup.state == "failed") {
                Text(setup.error, style = MaterialTheme.typography.bodySmall)
                if (setup.canChoose) Button({ model.chooseRegion(setup.region) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.retry)) }
            } else Text(stringResource(R.string.preparing_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (setup.canChoose) TextButton(onChange) { Text(stringResource(R.string.choose_other_map)) }
        }
    }
}

/** What the server is doing, in one line and a bar. */
@Composable
fun SetupProgress(setup: Setup) {
    if (setup.state == "failed") return Problem(R.string.preparation_failed)
    val step = when (setup.step) { 0, 1 -> R.string.step_map; 2 -> R.string.step_draw; 3 -> R.string.step_addresses; else -> R.string.step_sort }
    val progress = setup.progress
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(stringResource(step), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall)
        if (progress != null) Text("${(progress * 100).toInt()} %", style = MaterialTheme.typography.titleSmall)
    }
    if (progress != null) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun Problem(text: Int) = Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
    androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_alert), null, tint = MaterialTheme.colorScheme.error)
    Text(stringResource(text), color = MaterialTheme.colorScheme.error)
}

/** Outline of the countries, stored in the app: it shows before the server has any map. */
@Composable
private fun World(region: MapRegion?, position: android.location.Location?, dark: Boolean, onTap: (Point) -> Unit, header: (@Composable ColumnScope.() -> Unit)?, sheet: @Composable ColumnScope.() -> Unit) {
    var top by remember { mutableIntStateOf(0) }
    var bottom by remember { mutableIntStateOf(0) }
    val tap = androidx.compose.runtime.rememberUpdatedState(onTap)
    Box(Modifier.fillMaxSize()) {
        MapCanvas(
            MapContent(worldStyle(dark), dark, WORLD, flat = true, shape = region?.rings.orEmpty(), location = position, top = top, bottom = bottom),
            remember {
                object : MapEvents {
                    override fun onLongPress(at: Point) = tap.value(at)
                    override fun onTap(at: Point) = tap.value(at)
                    override fun onRouteTap(index: Int) = Unit
                    override fun onMoved(centre: Point) = Unit
                    override fun onTrackingLost() = Unit
                }
            },
            stringResource(R.string.world_description), Modifier.fillMaxSize(),
        )
        if (header != null) Surface(Modifier.fillMaxWidth().onSizeChanged { top = it.height }, shadowElevation = 4.dp) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), content = header)
        }
        Sheet({ bottom = it }, sheet)
    }
}

@Composable
private fun BoxScope.Sheet(onHeight: (Int) -> Unit, content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().onSizeChanged { onHeight(it.height) },
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp,
) { Column(Modifier.navigationBarsPadding().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m), content = content) }
