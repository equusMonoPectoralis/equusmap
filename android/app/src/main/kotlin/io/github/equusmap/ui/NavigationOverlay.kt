package io.github.equusmap.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.Along
import io.github.equusmap.Load
import io.github.equusmap.R
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.TravelMode
import io.github.equusmap.navigation.Guidance
import io.github.equusmap.navigation.Navigator
import io.github.equusmap.navigation.RouteStatus
import io.github.equusmap.navigation.VoiceGuide
import io.github.equusmap.net.AlongPlace
import io.github.equusmap.net.ServerException
import io.github.equusmap.ui.theme.GuidanceColors
import io.github.equusmap.ui.theme.Space
import io.github.equusmap.ui.theme.goodColor
import java.util.Date
import kotlinx.coroutines.delay

/** Width of the guidance in landscape. */
val SidePanel = 390.dp

/** Big manoeuvre, few buttons. [onCovered] receives the pixels hidden at the top and bottom of the map. */
@Composable
fun BoxScope.NavigationOverlay(
    navigator: Navigator, g: Guidance, offline: Boolean, landscape: Boolean, following: Boolean,
    onRecentre: () -> Unit, onOverview: () -> Unit, onCovered: (top: Int, bottom: Int) -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    var top = 0
    var bottom by remember { mutableIntStateOf(0) }
    var covered by remember { mutableIntStateOf(0) }
    var looking by rememberSaveable { mutableStateOf(false) }
    var wanted by rememberSaveable { mutableStateOf<PlaceKind?>(null) }
    val look = { kind: PlaceKind? -> wanted = kind; looking = true }
    if (looking && !g.arrived) AheadSheet(navigator, g, wanted) { looking = false }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.m)) {
        val side = if (landscape) Modifier.width(SidePanel) else Modifier.fillMaxWidth()
        Column(
            side.align(Alignment.TopStart).onSizeChanged { top = if (landscape) 0 else it.height; onCovered(top, bottom) },
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Maneuver(g)
            Status(navigator, g)
            if (offline) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shadowElevation = 3.dp) {
                Row(Modifier.padding(horizontal = Space.m, vertical = Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    AppIcon(R.drawable.ic_offline, Modifier.size(20.dp)); Text(stringResource(R.string.offline_short), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Column(
            side.align(if (landscape) Alignment.BottomStart else Alignment.BottomCenter).onSizeChanged { covered = it.height; bottom = if (landscape) 0 else it.height; onCovered(top, bottom) },
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            // Beside the button when nothing else is there, to leave more of the map.
            val beside = following && !g.arrived
            if (!beside) Attribution(Modifier.align(Alignment.Start))
            if (!g.arrived) Box(Modifier.fillMaxWidth()) {
                if (beside) Attribution(Modifier.align(Alignment.BottomStart).padding(end = 58.dp))
                if (!following) Button(onRecentre, Modifier.align(Alignment.Center).heightIn(min = 48.dp)) { Text(stringResource(R.string.recentre)) }
                // Without the server, nobody knows what is along the route.
                if (!offline) Surface({ look(null) }, Modifier.align(Alignment.CenterEnd).size(50.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
                    Box(contentAlignment = Alignment.Center) { AppIcon(R.drawable.ic_search, Modifier.size(25.dp), stringResource(R.string.along_route)) }
                }
            }
            Trip(navigator, g, onOverview)
        }
        // What a driver needs most, in one touch. Lying down, the screen is too low for them.
        if (g.mode == TravelMode.CAR && following && !offline && !g.arrived && !landscape) Column(
            Modifier.align(Alignment.BottomEnd).padding(bottom = with(LocalDensity.current) { covered.toDp() } + Space.s), verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            for (kind in listOf(PlaceKind.CHARGING, PlaceKind.FUEL)) Surface({ look(kind) }, shape = CircleShape, color = Color.Transparent, shadowElevation = 6.dp) {
                Disc(kind.icon, kind.tone, 50.dp, stringResource(kind.label))
            }
        }
    }
}

@Composable
private fun Maneuver(g: Guidance) {
    val content = g.instruction?.primaryContent
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), shadowElevation = 8.dp, color = GuidanceColors.background, contentColor = GuidanceColors.text) {
        Column(Modifier.background(Brush.verticalGradient(listOf(GuidanceColors.top, GuidanceColors.background)))) {
            Row(Modifier.padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                Surface(shape = RoundedCornerShape(20.dp), color = GuidanceColors.text.copy(alpha = 0.14f), contentColor = GuidanceColors.text) {
                    AppIcon(
                        when {
                            g.arrived -> R.drawable.ic_arrive
                            g.gpsLost -> R.drawable.ic_locate
                            g.recalculating -> R.drawable.ic_route
                            else -> maneuverIcon(content?.maneuverType, content?.maneuverModifier)
                        },
                        Modifier.padding(Space.s).size(64.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    if (g.arrived) {
                        Text(stringResource(R.string.arrived), fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
                        Text(g.destination.name, fontSize = 20.sp, lineHeight = 26.sp)
                    } else if (g.recalculating) {
                        Text(stringResource(R.string.rerouting), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
                    } else {
                        if (g.gpsLost) Text(stringResource(R.string.gps_lost), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
                        else Text(distanceText(g.metersToManeuver), fontSize = 40.sp, fontWeight = FontWeight.Black, lineHeight = 44.sp)
                        // Announced once per manoeuvre, not at every metre.
                        Text(
                            content?.text.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            fontSize = 22.sp, fontWeight = FontWeight.Medium, lineHeight = 27.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (g.recalculating) LinearProgressIndicator(Modifier.fillMaxWidth(), color = GuidanceColors.text, trackColor = GuidanceColors.text.copy(alpha = 0.2f))
            val next = g.next?.primaryContent
            if (!g.arrived && !g.recalculating && next != null) Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.18f)).padding(horizontal = Space.l, vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                Text(stringResource(R.string.then), fontSize = 18.sp)
                AppIcon(maneuverIcon(next.maneuverType, next.maneuverModifier), Modifier.size(27.dp))
                Text(next.text, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Status(navigator: Navigator, g: Guidance) {
    val voice by (navigator.voice?.status ?: return).collectAsStateWithLifecycle()
    // The missing voice is said once; it must not hide the map for the whole trip.
    var voiceNotice by rememberSaveable(g.destination.lat, g.destination.lon) { mutableStateOf(true) }
    LaunchedEffect(voice) {
        if (voice == VoiceGuide.State.NO_OFFLINE_VOICE) { delay(10_000); voiceNotice = false }
    }
    val text = when {
        g.arrived || g.recalculating -> null
        g.stopsRefused -> R.string.stops_refused
        g.status == RouteStatus.OFF_ROUTE_OFFLINE -> R.string.off_route_offline
        voiceNotice && voice == VoiceGuide.State.NO_OFFLINE_VOICE -> R.string.no_voice
        else -> null
    } ?: return
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 3.dp) {
        Text(stringResource(text), Modifier.padding(Space.m).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Trip(navigator: Navigator, g: Guidance, onOverview: () -> Unit) {
    val muted by (navigator.voice?.muteState ?: return).collectAsStateWithLifecycle()
    val arrival = DateFormat.getTimeFormat(LocalContext.current).format(Date(System.currentTimeMillis() + (g.secondsLeft * 1000).toLong()))
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), shadowElevation = 8.dp) {
        Row(Modifier.padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            if (g.arrived) {
                Button(navigator::stop, Modifier.weight(1f).heightIn(min = 60.dp), shape = RoundedCornerShape(20.dp)) { Text(stringResource(R.string.finish), style = MaterialTheme.typography.titleMedium) }
                return@Row
            }
            Column(Modifier.weight(1f).padding(start = Space.s)) {
                if (g.recalculating) Text(stringResource(R.string.rerouting), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2)
                else Text(durationText(g.secondsLeft), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = goodColor(), maxLines = 1)
                g.stops.firstOrNull()?.let { Text(stringResource(R.string.via_stop, it.name), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (!g.recalculating) Text(stringResource(R.string.route_summary, arrival, distanceText(g.metersLeft)), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalIconButton({ navigator.mute(!muted) }, Modifier.size(50.dp)) {
                AppIcon(if (muted) R.drawable.ic_mute else R.drawable.ic_volume, Modifier.size(25.dp), stringResource(if (muted) R.string.unmute else R.string.mute))
            }
            FilledTonalIconButton(onOverview, Modifier.size(50.dp)) { AppIcon(R.drawable.ic_overview, Modifier.size(25.dp), stringResource(R.string.overview)) }
            FilledIconButton(navigator::stop, Modifier.size(50.dp), colors = IconButtonDefaults.filledIconButtonColors(Tones.red, Color.White)) {
                AppIcon(R.drawable.ic_close, Modifier.size(27.dp), stringResource(R.string.stop))
            }
        }
    }
}

/** Looks for fuel, food or a rest on what is left of the route: one touch makes it a stop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AheadSheet(navigator: Navigator, g: Guidance, wanted: PlaceKind?, onClose: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf(wanted) }
    var attempt by remember { mutableIntStateOf(0) }
    var places by remember { mutableStateOf<Load<List<AlongPlace>>>(Load.Idle) }
    LaunchedEffect(kind, attempt) {
        val k = kind ?: return@LaunchedEffect
        places = Load.Loading
        places = try { Load.Ready(navigator.ahead(k)) } catch (e: ServerException) { Load.Failed(e.problem) }
    }
    ModalBottomSheet(onClose, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Text(stringResource(R.string.along_route), Modifier.padding(horizontal = Space.xl).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        for (stop in g.stops) Row(Modifier.padding(start = Space.l, end = Space.s, top = Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Disc(R.drawable.ic_place, Tones.amber, 40.dp, stringResource(R.string.stop_on_way))
            Text(stop.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconAction(R.drawable.ic_close, R.string.remove_stop) { navigator.removeStop(stop) }
        }
        val chosen = kind
        if (chosen == null) KindGrid(PlaceKind.onTheWay, Modifier.padding(vertical = Space.l).verticalScroll(rememberScrollState())) { kind = it }
        else KindRow(PlaceKind.onTheWay.sortedByDescending { it == chosen }, chosen, Modifier.padding(vertical = Space.m)) { kind = it }
        chosen?.let { k -> AlongList(Along(k, places), { attempt++ }) { navigator.addStop(it); onClose() } }
    }
}
