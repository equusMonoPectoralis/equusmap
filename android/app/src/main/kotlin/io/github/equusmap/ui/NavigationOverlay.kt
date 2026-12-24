package io.github.equusmap.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.R
import io.github.equusmap.navigation.Guidance
import io.github.equusmap.navigation.Navigator
import io.github.equusmap.navigation.RouteStatus
import io.github.equusmap.navigation.VoiceGuide
import io.github.equusmap.ui.theme.GuidanceColors
import io.github.equusmap.ui.theme.Space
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
    var bottom = 0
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
            side.align(if (landscape) Alignment.BottomStart else Alignment.BottomCenter).onSizeChanged { bottom = if (landscape) 0 else it.height; onCovered(top, bottom) },
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Attribution(Modifier.align(Alignment.Start))
            if (!following && !g.arrived) Button(onRecentre, Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.recentre)) }
            Trip(navigator, g, onOverview)
        }
    }
}

@Composable
private fun Maneuver(g: Guidance) {
    val content = g.instruction?.primaryContent
    Surface(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, shadowElevation = 6.dp,
        color = GuidanceColors.background, contentColor = GuidanceColors.text,
    ) {
        Row(Modifier.padding(Space.l), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
            AppIcon(if (g.arrived) R.drawable.ic_arrive else maneuverIcon(content?.maneuverType, content?.maneuverModifier), Modifier.size(64.dp))
            Column(Modifier.weight(1f)) {
                if (g.arrived) {
                    Text(stringResource(R.string.arrived), fontSize = 32.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp)
                    Text(g.destination.name, fontSize = 22.sp, lineHeight = 28.sp)
                } else {
                    Text(distanceText(g.metersToManeuver), fontSize = 40.sp, fontWeight = FontWeight.Bold, lineHeight = 44.sp)
                    // Announced once per manoeuvre, not at every metre.
                    Text(
                        content?.text.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 24.sp, lineHeight = 30.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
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
        g.arrived -> null
        g.computing -> R.string.rerouting
        g.status == RouteStatus.MAYBE_OFF_ROUTE -> R.string.maybe_off_route
        g.status == RouteStatus.OFF_ROUTE -> R.string.rerouting
        g.status == RouteStatus.OFF_ROUTE_OFFLINE -> R.string.off_route_offline
        voiceNotice && voice == VoiceGuide.State.NO_OFFLINE_VOICE -> R.string.no_voice
        else -> null
    } ?: return
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 3.dp) {
        Column {
            Text(stringResource(text), Modifier.padding(Space.m).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
            if (g.computing) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Trip(navigator: Navigator, g: Guidance, onOverview: () -> Unit) {
    val muted by (navigator.voice?.muteState ?: return).collectAsStateWithLifecycle()
    val arrival = DateFormat.getTimeFormat(LocalContext.current).format(Date(System.currentTimeMillis() + (g.secondsLeft * 1000).toLong()))
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, shadowElevation = 6.dp) {
        Row(Modifier.padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Column(Modifier.weight(1f).padding(start = Space.s)) {
                if (!g.arrived) {
                    Text(arrival, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.route_summary, durationText(g.secondsLeft), distanceText(g.metersLeft)), style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (!g.arrived) {
                FilledTonalIconButton({ navigator.mute(!muted) }, Modifier.size(56.dp)) {
                    AppIcon(if (muted) R.drawable.ic_mute else R.drawable.ic_volume, Modifier.size(28.dp), stringResource(if (muted) R.string.unmute else R.string.mute))
                }
                FilledTonalIconButton(onOverview, Modifier.size(56.dp)) { AppIcon(R.drawable.ic_overview, Modifier.size(28.dp), stringResource(R.string.overview)) }
            }
            Button(
                navigator::stop, Modifier.padding(vertical = Space.xs),
                colors = if (g.arrived) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
            ) {
                Text(stringResource(if (g.arrived) R.string.finish else R.string.stop), Modifier.padding(vertical = Space.m), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
