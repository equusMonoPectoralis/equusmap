package io.github.equusmap.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.UiState
import io.github.equusmap.map.MapCanvas
import io.github.equusmap.map.MapContent
import io.github.equusmap.map.MapEvents
import io.github.equusmap.net.AreaSize
import io.github.equusmap.net.Point
import io.github.equusmap.net.Region
import io.github.equusmap.net.ServerException
import io.github.equusmap.offline.Area
import io.github.equusmap.offline.AreaRequest
import io.github.equusmap.offline.Download
import io.github.equusmap.offline.Phase
import io.github.equusmap.offline.kilometers
import io.github.equusmap.offline.percent
import io.github.equusmap.ui.theme.Space
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** The areas kept on this phone. */
@Composable
fun AreasScreen(model: MainViewModel, state: UiState, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    val areas by model.areas.collectAsStateWithLifecycle()
    val download by model.download.current.collectAsStateWithLifecycle()
    val offline by model.offline.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<Area?>(null) }
    val scope = rememberCoroutineScope()
    // Only the server knows whether its data changed; an area on the phone cannot tell.
    val current = (state.region as? Load.Ready)?.value?.data?.takeIf { it.isNotEmpty() && !offline }

    PageFrame(R.string.offline_maps, { onPage(Page.SETTINGS) }) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            item { Text(stringResource(R.string.offline_maps_help), Modifier.padding(horizontal = Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            download?.let { d -> item { DownloadCard(d, { model.download.retry() }, { model.download.cancel() }) } }
            items(areas, key = { it.id }) { area ->
                val day = DateUtils.formatDateTime(context, area.savedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
                val outdated = current != null && current != area.data
                Entry(
                    R.drawable.ic_download, area.name,
                    stringResource(if (outdated) R.string.area_outdated else R.string.area_detail, fileSize(area.bytes), day),
                    trailing = { IconAction(R.drawable.ic_close, R.string.delete) { removing = area } },
                ) {
                    if (outdated && download == null) scope.launch {
                        val needed = try { model.client?.areaSize(area.bounds) } catch (_: ServerException) { null } ?: return@launch
                        model.download.start(AreaRequest(area.name, area.bounds, needed.storage, replaces = area.id))
                    }
                }
            }
            if (areas.isEmpty() && download == null) item { Message(R.drawable.ic_download, stringResource(R.string.no_area)) }
            item {
                Button({ onPage(Page.AREA) }, Modifier.padding(Space.l).fillMaxWidth().heightIn(min = 56.dp), enabled = download == null && !offline) {
                    Text(stringResource(R.string.add_area))
                }
            }
        }
    }
    removing?.let { area ->
        AppDialog(
            R.drawable.ic_delete, Tones.red, stringResource(R.string.remove_area, area.name), { removing = null },
            confirm = stringResource(R.string.delete), danger = true, onConfirm = { removing = null; model.removeArea(area) },
        )
    }
}

@Composable
private fun DownloadCard(d: Download, onRetry: () -> Unit, onCancel: () -> Unit) {
    Surface(Modifier.padding(horizontal = Space.l).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(d.request.name, style = MaterialTheme.typography.titleMedium)
            val problem = d.problem
            Text(
                when {
                    problem != null -> stringResource(problem.text())
                    d.phase == Phase.PREPARING -> stringResource(R.string.area_preparing)
                    d.phase == Phase.DOWNLOADING -> stringResource(R.string.area_progress, fileSize(d.done), fileSize(d.total))
                    else -> stringResource(R.string.area_installing)
                },
                // Said once per step, not at every megabyte.
                if (d.phase == Phase.DOWNLOADING && problem == null) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (problem == null) percent(d)?.let { LinearProgressIndicator({ it / 100f }, Modifier.fillMaxWidth()) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (problem != null) FilledTonalButton(onRetry) { Text(stringResource(R.string.resume)) }
                TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

/** The same area, but for less than a hundredth of its size. */
private fun Region.near(o: Region): Boolean {
    val x = (east - west) / 100
    val y = (north - south) / 100
    return abs(west - o.west) < x && abs(east - o.east) < x && abs(south - o.south) < y && abs(north - o.north) < y
}

/** Choice of an area: what the frame shows is what is kept. */
@Composable
fun AreaPicker(model: MainViewModel, state: UiState, dark: Boolean, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val client = model.client ?: return
    val region = (state.region as? Load.Ready)?.value
    var frame by remember { mutableStateOf<Region?>(null) }
    var top by remember { mutableIntStateOf(0) }
    var bottom by remember { mutableIntStateOf(0) }
    // The size of the previous frame stays until the next one is known.
    var framed by remember { mutableStateOf<Load<AreaSize>>(Load.Idle) }
    var measuring by remember { mutableStateOf(true) }
    var whole by remember { mutableStateOf<Load<AreaSize>>(Load.Idle) }
    val scope = rememberCoroutineScope()
    BackHandler { onPage(Page.AREAS) }

    suspend fun measure(b: Region): Load<AreaSize> = try { Load.Ready(client.areaSize(b)) } catch (e: ServerException) { Load.Failed(e.problem) }
    LaunchedEffect(frame) {
        val b = frame ?: return@LaunchedEffect
        measuring = true
        delay(300)
        framed = measure(b)
        measuring = false
    }
    LaunchedEffect(region) { if (region != null) whole = measure(region) }

    val wholeName = stringResource(R.string.whole_region)
    var chosen by remember { mutableStateOf<AreaRequest?>(null) }
    fun begin(request: AreaRequest) { model.download.start(request); onPage(Page.AREAS) }
    // Without the notification the download works just as well.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { chosen?.let(::begin) }
    fun choose(b: Region, size: AreaSize, name: String?) = scope.launch {
        val request = AreaRequest(name ?: model.townAt(Point((b.south + b.north) / 2, (b.west + b.east) / 2)), b, size.storage)
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            chosen = request
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else begin(request)
    }

    Box(Modifier.fillMaxSize()) {
        MapCanvas(
            MapContent(client.styleUrl(dark), dark, region, openAt = model.mapCentre, flat = true, top = top, bottom = bottom),
            remember {
                object : MapEvents {
                    override fun onLongPress(at: Point) = Unit
                    override fun onRouteTap(index: Int) = Unit
                    override fun onMoved(centre: Point, zoom: Double) = Unit
                    override fun onTrackingLost() = Unit
                    override fun onFrame(shown: Region) { if (frame?.near(shown) != true) frame = shown }
                }
            },
            stringResource(R.string.map_description), Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().padding(top = with(density) { top.toDp() }, bottom = with(density) { bottom.toDp() }).padding(MapContent.FRAME.dp)
                .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)),
        )
        Surface(Modifier.fillMaxWidth().onSizeChanged { top = it.height }, shadowElevation = 4.dp) {
            Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_back, R.string.back) { onPage(Page.AREAS) }
                Text(stringResource(R.string.choose_area), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            }
        }
        Surface(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().onSizeChanged { bottom = it.height },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 4.dp,
        ) {
            Column(Modifier.navigationBarsPadding().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                val size = (framed as? Load.Ready)?.value
                val (across, along) = frame?.kilometers() ?: (0.0 to 0.0)
                Text(stringResource(R.string.area_size, across.roundToInt(), along.roundToInt()), style = MaterialTheme.typography.titleMedium)
                Text(
                    when (val f = framed) {
                        is Load.Ready -> stringResource(R.string.area_storage, fileSize(f.value.download), fileSize(f.value.storage))
                        is Load.Failed -> stringResource(f.problem.text())
                        else -> stringResource(R.string.area_measuring)
                    },
                    color = if (framed is Load.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    // Always the same height: this panel decides what the frame holds, and so the size written here.
                    minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.fillMaxWidth().height(4.dp)) { if (measuring) LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) {
                    Text(stringResource(R.string.mobile_data), color = MaterialTheme.colorScheme.error)
                }
                Button({ frame?.let { b -> size?.let { choose(b, it, null) } } }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = size != null && !measuring) {
                    Text(stringResource(R.string.download_area))
                }
                (whole as? Load.Ready)?.value?.let { w ->
                    FilledTonalButton({ region?.let { choose(it.copy(data = ""), w, wholeName) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.download_region, fileSize(w.download)))
                    }
                }
            }
        }
    }
}
