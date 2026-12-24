package io.github.equusmap.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.equusmap.MainViewModel
import io.github.equusmap.Picking
import io.github.equusmap.R
import io.github.equusmap.SearchFor
import io.github.equusmap.data.AppData
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.ui.theme.Space

@Composable
fun SearchBar(place: String?, alert: Boolean, warning: Boolean, onSearch: () -> Unit, onSettings: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onSearch, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp, color = colors.surface) {
        Row(Modifier.padding(horizontal = Space.s), verticalAlignment = Alignment.CenterVertically) {
            if (place == null) AppIcon(R.drawable.ic_search, Modifier.padding(start = Space.m).size(26.dp)) else Disc(R.drawable.ic_place, Tones.red, 40.dp)
            Text(
                place ?: stringResource(R.string.search_hint), Modifier.weight(1f).padding(horizontal = Space.m),
                color = if (place == null) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
            )
            if (place == null) BadgedBox({
                if (alert) Badge(Modifier.offset((-8).dp, 8.dp).size(12.dp))
                else if (warning) Image(painterResource(R.drawable.ic_warning), null, Modifier.offset((-8).dp, 8.dp).size(18.dp))
            }) { IconAction(R.drawable.ic_settings, R.string.settings, onClick = onSettings) }
            else IconAction(R.drawable.ic_close, R.string.close, onClick = onClose)
        }
    }
}

/** The four things most done, near the thumb. */
@Composable
fun Dock(model: MainViewModel, data: AppData, modifier: Modifier, onFavorites: () -> Unit) {
    Surface(modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
        Row(Modifier.padding(Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            for ((kind, label, missing) in listOf(
                Triple(FavoriteKind.HOME, R.string.home, R.string.set_home), Triple(FavoriteKind.WORK, R.string.work, R.string.set_work),
            )) {
                val saved = data.visibleFavorites.find { it.kind == kind }
                Tile(kind.icon(), kind.tone, label, if (saved == null) missing else label, saved == null, Modifier.weight(1f)) {
                    if (saved != null) model.directions(null, saved.place) else model.openSearch(if (kind == FavoriteKind.HOME) SearchFor.HOME else SearchFor.WORK)
                }
            }
            Tile(R.drawable.ic_star, Tones.purple, R.string.places_short, R.string.saved_places, false, Modifier.weight(1f), onFavorites)
            Tile(R.drawable.ic_route, Tones.green, R.string.directions, R.string.directions, false, Modifier.weight(1f)) { model.directions(null, null) }
        }
    }
}

/** [add] marks a place that is still to be chosen. */
@Composable
private fun Tile(@DrawableRes icon: Int, color: Color, @StringRes label: Int, @StringRes spoken: Int, add: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val description = stringResource(spoken)
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).clearAndSetSemantics { contentDescription = description }.padding(vertical = Space.s),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Box {
            Disc(icon, color, 40.dp)
            if (add) Surface(Modifier.align(Alignment.BottomEnd).offset(4.dp, 2.dp).size(18.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surface, contentColor = color) {
                AppIcon(R.drawable.ic_zoom_in, Modifier.padding(2.dp))
            }
        }
        DiscLabel(stringResource(label), Modifier.padding(horizontal = 2.dp), MaterialTheme.typography.labelMedium)
    }
}

/** What is wrong with one part of the server, while the rest works. */
@Composable
fun ServicesNotice(services: Map<String, String>, onOpen: () -> Unit) {
    val down = SERVICES.filter { services[it.id] == "down" }
    if (down.isEmpty()) return
    val names = down.map { stringResource(it.label) }.joinToString()
    Surface(onOpen, Modifier.widthIn(max = 420.dp), shape = RoundedCornerShape(24.dp), shadowElevation = 4.dp, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(Space.s).padding(end = Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Disc(down.first().icon, Tones.red)
            Column(Modifier.weight(1f, fill = false)) {
                Text(names, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.service_stopped), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The map moves under a pin that stays in the middle. */
@Composable
fun BoxScope.PointPicker(picking: Picking, onCancel: () -> Unit, onUse: () -> Unit) {
    // The tip of the pin is at the centre: 55 of its 58 units are above.
    Image(painterResource(R.drawable.map_pin), null, Modifier.align(Alignment.Center).offset(y = (-26).dp))
    Surface(
        Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = Space.l, vertical = Space.s).widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp,
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, R.string.back, onClick = onCancel)
            Text(picking.name ?: stringResource(R.string.pick_on_map), Modifier.weight(1f).padding(horizontal = Space.s), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Surface(
        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(Space.m).widthIn(max = 480.dp).fillMaxWidth(),
        shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Text(stringResource(R.string.pick_help), style = MaterialTheme.typography.bodyMedium)
            Button(onUse, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(20.dp)) { Text(stringResource(R.string.use_point)) }
            Attribution(Modifier)
        }
    }
}
