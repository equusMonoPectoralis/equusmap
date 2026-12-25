package io.github.equusmap.ui

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRowScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.equusmap.R
import io.github.equusmap.net.Problem
import io.github.equusmap.ui.theme.Space
import kotlin.math.roundToInt

@Composable
fun AppIcon(@DrawableRes icon: Int, modifier: Modifier = Modifier, description: String? = null) =
    Icon(painterResource(icon), description, modifier)

@Composable
fun IconAction(@DrawableRes icon: Int, @StringRes label: Int, modifier: Modifier = Modifier, onClick: () -> Unit) =
    IconButton(onClick, modifier.size(48.dp)) { AppIcon(icon, description = stringResource(label)) }

/** One of a few choices side by side. The room of the tick is always kept: choosing changes no size. */
@Composable
fun SingleChoiceSegmentedButtonRowScope.Choice(@StringRes label: Int, chosen: Boolean, index: Int, count: Int, onChoose: () -> Unit) =
    SegmentedButton(chosen, onChoose, SegmentedButtonDefaults.itemShape(index, count), Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = Space.xs), icon = {}) {
        Box(Modifier.fillMaxWidth(), Alignment.Center) {
            if (chosen) AppIcon(R.drawable.ic_check, Modifier.align(Alignment.CenterStart).size(16.dp))
            DiscLabel(stringResource(label), Modifier.padding(horizontal = 18.dp))
        }
    }

@StringRes
fun Problem.text(): Int = when (this) {
    Problem.UNREACHABLE -> R.string.problem_unreachable
    Problem.CERTIFICATE -> R.string.problem_certificate
    Problem.NOT_EQUUSMAP -> R.string.problem_not_equusmap
    Problem.TOO_OLD -> R.string.problem_too_old
    Problem.WRONG_CODE -> R.string.problem_wrong_code
    Problem.TOO_MANY_ATTEMPTS -> R.string.problem_too_many
    Problem.SIGNED_OUT -> R.string.problem_signed_out
    Problem.PREPARING -> R.string.problem_preparing
    Problem.NO_ROUTE -> R.string.problem_no_route
    Problem.TOO_FAR -> R.string.problem_too_far
    Problem.HISTORY_OFF -> R.string.problem_history_off
    Problem.EMPTY_AREA -> R.string.problem_empty_area
    Problem.AREA_GONE, Problem.INTERRUPTED -> R.string.problem_interrupted
    Problem.NO_SPACE -> R.string.problem_no_space
    Problem.SERVER -> R.string.problem_server
    Problem.SERVICE_DOWN -> R.string.problem_service_down
    Problem.SERVICE_OFF -> R.string.problem_service_off
}

/** Each problem has its own drawing, so that it can be told at a glance. */
@DrawableRes
fun Problem.icon(): Int = when (this) {
    Problem.UNREACHABLE -> R.drawable.ic_offline
    Problem.CERTIFICATE -> R.drawable.ic_lock
    Problem.WRONG_CODE, Problem.SIGNED_OUT -> R.drawable.ic_key
    Problem.PREPARING, Problem.TOO_MANY_ATTEMPTS -> R.drawable.ic_wait
    Problem.TOO_OLD -> R.drawable.ic_update
    Problem.NO_ROUTE, Problem.TOO_FAR -> R.drawable.ic_route
    Problem.EMPTY_AREA -> R.drawable.ic_world
    Problem.AREA_GONE, Problem.INTERRUPTED, Problem.NO_SPACE -> R.drawable.ic_download
    Problem.NOT_EQUUSMAP, Problem.HISTORY_OFF, Problem.SERVER, Problem.SERVICE_DOWN, Problem.SERVICE_OFF -> R.drawable.ic_alert
}

/** One drawing, one sentence, one way out. */
@Composable
fun Message(@DrawableRes icon: Int, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().padding(Space.xl).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Icon(painterResource(icon), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        if (action != null) FilledTonalButton(onAction) { Text(action) }
    }
}

@Composable
fun ProblemMessage(problem: Problem, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    val browser = LocalUriHandler.current
    val off = problem == Problem.SERVICE_OFF // trying again would change nothing
    Message(problem.icon(), stringResource(problem.text()), modifier, stringResource(if (off) R.string.open_guide else R.string.retry)) {
        if (off) browser.openUri(SERVICES_GUIDE) else onRetry()
    }
}

@Composable
fun distanceText(meters: Double): String {
    LocalConfiguration.current // redraw when the language changes
    return plainDistance(LocalResources.current, meters)
}

fun plainDistance(resources: Resources, meters: Double): String = when {
    meters < 950 -> resources.getString(R.string.meters, roundDistance(meters))
    meters < 9_950 -> resources.getString(R.string.kilometers, String.format(resources.configuration.locales[0], "%.1f", meters / 1000))
    else -> resources.getString(R.string.kilometers, (meters / 1000).roundToInt().toString())
}

/** 7 m becomes 10 m, 236 m becomes 250 m: easier to read while driving. */
fun roundDistance(meters: Double): Int {
    val step = if (meters < 100) 10 else 50
    return ((meters / step).roundToInt() * step).coerceAtLeast(if (meters < 5) 0 else step.coerceAtMost(10))
}

@Composable
fun durationText(seconds: Double): String {
    LocalConfiguration.current // redraw when the language changes
    return plainDuration(LocalResources.current, seconds)
}

fun plainDuration(resources: Resources, seconds: Double): String {
    val minutes = (seconds / 60).roundToInt().coerceAtLeast(1)
    return if (minutes < 60) resources.getString(R.string.minutes, minutes) else resources.getString(R.string.hours_minutes, minutes / 60, minutes % 60)
}
