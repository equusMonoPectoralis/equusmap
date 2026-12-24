package io.github.equusmap.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.equusmap.R
import io.github.equusmap.ui.theme.Space

/** Opened in the browser, and only when the user asks for it. */
const val SERVICES_GUIDE = "https://github.com/equusMonoPectoralis/equusmap/blob/main/docs/server.md#services"

class Service(val id: String, @StringRes val label: Int, @DrawableRes val icon: Int, val setting: String?)

val SERVICES = listOf(
    Service("map", R.string.service_map, R.drawable.ic_world, null),
    Service("search", R.string.service_search, R.drawable.ic_search, "SEARCH_ENABLED"),
    Service("routing", R.string.service_routing, R.drawable.ic_route, "ROUTING_ENABLED"),
    Service("transit", R.string.service_transit, R.drawable.ic_subway, "TRANSIT_ENABLED"),
)

private class Look(val tone: Color, @DrawableRes val icon: Int, @StringRes val short: Int, @StringRes val text: Int)

private fun look(state: String?) = when (state) {
    "ok" -> Look(Tones.green, R.drawable.ic_check, R.string.state_ok, R.string.state_ok_text)
    "preparing" -> Look(Tones.amber, R.drawable.ic_wait, R.string.state_preparing, R.string.state_preparing_text)
    "down" -> Look(Tones.red, R.drawable.ic_close, R.string.state_down, R.string.state_down_text)
    "none" -> Look(Tones.grey, R.drawable.ic_alert, R.string.state_none, R.string.state_none_text)
    else -> Look(Tones.grey, R.drawable.ic_lock, R.string.state_off, R.string.state_off_text)
}

/** What one line says of all of them. What is off by choice is not a problem. */
enum class Overall { OK, PREPARING, PARTLY_DOWN, DOWN }

fun overall(services: Map<String, String>): Overall {
    val wanted = SERVICES.mapNotNull { services[it.id] }.filter { it != "off" && it != "none" }
    val down = wanted.count { it == "down" }
    return when {
        wanted.isNotEmpty() && down == wanted.size -> Overall.DOWN
        down > 0 -> Overall.PARTLY_DOWN
        "preparing" in wanted -> Overall.PREPARING
        else -> Overall.OK
    }
}

/** One line; the parts appear when it is opened. */
@Composable
fun ServicesFold(services: Map<String, String>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 270f else 90f, label = "fold")
    val down = SERVICES.filter { services[it.id] == "down" }.map { stringResource(it.label) }
    val text = when (overall(services)) {
        Overall.OK -> stringResource(R.string.services_ok)
        Overall.PREPARING -> stringResource(R.string.server_preparing)
        else -> stringResource(R.string.services_down, down.joinToString())
    }
    val state = stringResource(if (open) R.string.opened else R.string.folded)
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)) {
        Column(Modifier.animateContentSize()) {
            Row(
                Modifier.fillMaxWidth().clickable { open = !open }.semantics { stateDescription = state }.heightIn(min = 52.dp).padding(horizontal = Space.l, vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.services), style = MaterialTheme.typography.titleSmall)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AppIcon(R.drawable.ic_chevron, Modifier.size(20.dp).rotate(turn))
            }
            if (open) Box(Modifier.padding(horizontal = Space.s).padding(bottom = Space.s)) { ServiceRow(services) }
        }
    }
}

/** The parts of the server, each with its state; a tap explains it. */
@Composable
private fun ServiceRow(services: Map<String, String>) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        for (s in SERVICES) {
            val look = look(services[s.id])
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable { open = s.id }.padding(vertical = Space.s),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box {
                    Disc(s.icon, look.tone, 44.dp)
                    Surface(Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(20.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer, contentColor = look.tone) {
                        AppIcon(look.icon, Modifier.padding(2.dp))
                    }
                }
                DiscLabel(stringResource(s.label), Modifier.padding(top = Space.xs))
                DiscLabel(stringResource(look.short), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    val shown = SERVICES.find { it.id == open } ?: return
    val state = services[shown.id]
    val look = look(state)
    val browser = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = { open = null },
        icon = { Disc(shown.icon, look.tone, 56.dp) },
        title = { Text(stringResource(shown.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text(stringResource(look.text))
                if (state == "off" && shown.setting != null) Text(stringResource(R.string.state_off_setting, shown.setting))
            }
        },
        confirmButton = { TextButton({ open = null }) { Text(stringResource(R.string.close)) } },
        dismissButton = if (state == "ok" || state == "preparing") null else ({ TextButton({ open = null; browser.openUri(SERVICES_GUIDE) }) { Text(stringResource(R.string.open_guide)) } }),
    )
}
