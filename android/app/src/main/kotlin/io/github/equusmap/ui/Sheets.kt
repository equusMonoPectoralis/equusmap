package io.github.equusmap.ui

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.Along
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.Panel
import io.github.equusmap.R
import io.github.equusmap.SearchFor
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.Favorite
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.Place
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.TravelMode
import io.github.equusmap.map
import io.github.equusmap.net.durationSeconds
import io.github.equusmap.ui.theme.Space
import java.util.Date
import java.util.UUID
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

@Composable
fun ColumnScope.PlaceSheet(model: MainViewModel, data: AppData, place: Place) {
    val saved = data.visibleFavorites.find { it.place.isSameSpot(place) }
    var saving by rememberSaveable(place.lat, place.lon) { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(place.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        if (place.detail.isNotEmpty()) Text(place.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (saved != null) Text(stringResource(R.string.saved_as, saved.title()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Button({ model.directions(null, place) }) {
                AppIcon(R.drawable.ic_route, Modifier.size(18.dp)); Text(stringResource(R.string.directions), Modifier.padding(start = Space.s))
            }
            if (saved == null) FilledTonalButton({ saving = true }) {
                AppIcon(R.drawable.ic_star, Modifier.size(18.dp)); Text(stringResource(R.string.save), Modifier.padding(start = Space.s))
            } else {
                FilledTonalButton({ saving = true }) { Text(stringResource(R.string.edit)) }
                TextButton({ model.update { it.withoutFavorite(saved.id) } }) { Text(stringResource(R.string.delete)) }
            }
        }
    }
    if (saving) SaveDialog(place, saved, onClose = { saving = false }) { model.save(it); saving = false }
}

@Composable
private fun SaveDialog(place: Place, saved: Favorite?, onClose: () -> Unit, onSave: (Favorite) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(saved?.kind ?: FavoriteKind.OTHER) }
    var name by rememberSaveable { mutableStateOf(saved?.place?.name ?: place.name) }
    var category by rememberSaveable { mutableStateOf(saved?.category.orEmpty()) }
    val named = kind == FavoriteKind.FRIEND || kind == FavoriteKind.OTHER
    AppDialog(
        kind.icon(), kind.tone, stringResource(R.string.save_title), onClose, confirm = stringResource(R.string.save), enabled = name.isNotBlank(),
        onConfirm = {
            val detail = if (saved != null || name == place.name) saved?.place?.detail ?: place.detail else listOf(place.name, place.detail).filter { it.isNotEmpty() }.joinToString(", ")
            onSave(Favorite(saved?.id ?: UUID.randomUUID().toString(), kind, place.copy(name = name.trim(), detail = detail), category.trim()))
        },
    ) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            for ((k, label) in listOf(
                FavoriteKind.HOME to R.string.home, FavoriteKind.WORK to R.string.work, FavoriteKind.FRIEND to R.string.friend, FavoriteKind.OTHER to R.string.other,
            )) {
                val on = kind == k
                Surface(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).selectable(on, role = Role.RadioButton) { kind = k }, shape = RoundedCornerShape(20.dp),
                    color = if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, border = if (on) BorderStroke(2.dp, k.tone) else null,
                ) {
                    Column(Modifier.padding(vertical = Space.s, horizontal = Space.xs), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Disc(k.icon(), k.tone, 40.dp); DiscLabel(stringResource(label))
                    }
                }
            }
        }
        if (named) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.save_name)) }, singleLine = true, shape = RoundedCornerShape(16.dp))
        if (kind == FavoriteKind.OTHER) {
            OutlinedTextField(category, { category = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.save_category)) }, singleLine = true, shape = RoundedCornerShape(16.dp))
        }
    }
}

/** Start and destination: takes the place of the search bar while a route is shown. */
@Composable
fun RouteFields(model: MainViewModel, panel: Panel.Directions, onClose: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_back, R.string.close, Modifier.padding(horizontal = Space.xs), onClose)
            Surface(Modifier.weight(1f), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column {
                    End(R.drawable.ic_locate, Tones.blue, R.string.from, panel.from?.name ?: stringResource(R.string.your_position)) { model.openSearch(SearchFor.FROM) }
                    HorizontalDivider(Modifier.padding(start = 56.dp))
                    for (stop in panel.stops) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).heightIn(min = 48.dp).padding(start = Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                                Disc(R.drawable.ic_place, Tones.amber, 32.dp, stringResource(R.string.stop_on_way))
                                Text(stop.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                            }
                            IconAction(R.drawable.ic_close, R.string.remove_stop) { model.removeStop(stop) }
                        }
                        HorizontalDivider(Modifier.padding(start = 56.dp))
                    }
                    End(R.drawable.ic_arrive, Tones.red, R.string.to, panel.to?.name ?: stringResource(R.string.search_to)) { model.openSearch(SearchFor.TO) }
                }
            }
            IconAction(R.drawable.ic_swap, R.string.swap, Modifier.padding(horizontal = Space.xs), model::swap)
        }
    }
}

@Composable
fun ColumnScope.RouteSheet(model: MainViewModel, state: UiState, panel: Panel.Directions, onLocate: () -> Unit, onStart: () -> Unit) {
    if (state.waitingForPosition) {
        Message(R.drawable.ic_locate, stringResource(R.string.waiting_position), action = stringResource(R.string.locate), onAction = onLocate)
        return
    }
    val transit by model.transit.collectAsStateWithLifecycle()
    panel.along?.let { along ->
        Row(Modifier.padding(start = Space.xl, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.along_route), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            IconAction(R.drawable.ic_close, R.string.close) { model.along(null) }
        }
        KindRow(PlaceKind.onTheWay.sortedByDescending { it == along.kind }, along.kind, Modifier.padding(vertical = Space.s), model::along)
        AlongList(model, along)
        return
    }
    ModeBar(panel, transit && panel.stops.isEmpty(), model::travel)
    if (panel.mode == TravelMode.TRANSIT) { TransitSheet(model, panel); return }
    when (val routes = panel.routes) {
        Load.Idle -> Unit
        Load.Loading -> Row(Modifier.padding(Space.xl), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(24.dp)); Text(stringResource(R.string.computing), Modifier.padding(start = Space.l))
        }
        is Load.Failed -> ProblemMessage(routes.problem, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { model.computeRoute() }
        is Load.Ready -> {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                routes.value.forEachIndexed { i, route -> RouteCard(route, i, i == panel.selected) { model.select(i) } }
            }
            if (panel.from == null) Button(
                { onStart() }, Modifier.padding(horizontal = Space.l, vertical = Space.xs).fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = panel.mode.tone, contentColor = Color.White),
            ) {
                AppIcon(R.drawable.ic_navigate); Text(stringResource(R.string.start), Modifier.padding(start = Space.s), style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.padding(start = Space.l, end = Space.s, top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.along_route), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                TextButton({ model.openSearch(SearchFor.STOP) }) { Text(stringResource(R.string.add_stop)) }
            }
            KindRow(PlaceKind.onTheWay, null, onKind = model::along)
            HorizontalDivider(Modifier.padding(top = Space.m))
            val steps = routes.value.getOrNull(panel.selected)?.steps.orEmpty()
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(steps) { i, step ->
                    ListItem(
                        headlineContent = { Text(step.instruction) },
                        trailingContent = { if (step.distance > 0) Text(distanceText(step.distance), style = MaterialTheme.typography.labelLarge) },
                        leadingContent = {
                            val icon = if (i == 0) R.drawable.ic_turn_straight else steps[i - 1].nextManeuverIcon()
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) { AppIcon(icon, Modifier.padding(Space.s).size(24.dp)) }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
    }
}

/** Places close to the route: touching one makes it a stop. */
@Composable
private fun ColumnScope.AlongList(model: MainViewModel, along: Along) = when (val places = along.places) {
    is Load.Failed -> ProblemMessage(places.problem, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { model.along(along.kind) }
    is Load.Ready ->
        if (places.value.isEmpty()) Message(along.kind.icon, stringResource(R.string.nothing_along))
        else LazyColumn(Modifier.weight(1f)) {
            items(places.value) { p ->
                val far = stringResource(R.string.along_detail, distanceText(p.meters), if (p.detourSeconds < 30) stringResource(R.string.no_detour) else stringResource(R.string.detour, durationText(p.detourSeconds)))
                Entry(along.kind.icon, p.place.name, listOf(far, p.place.detail).filter { it.isNotEmpty() }.joinToString("\n"), along.kind.tone, { AppIcon(R.drawable.ic_zoom_in, description = stringResource(R.string.add_stop)) }) { model.addStop(p.place) }
            }
        }
    else -> Row(Modifier.padding(Space.xl), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp)); Text(stringResource(R.string.searching_along), Modifier.padding(start = Space.l))
    }
}

/** Ways of travelling, each with its time. */
@Composable
private fun ModeBar(panel: Panel.Directions, transit: Boolean, onMode: (TravelMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal = Space.l).fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        for ((mode, icon, label) in MODES) {
            if (mode == TravelMode.TRANSIT && !transit) continue
            val on = mode == panel.mode
            Surface(
                selected = on, onClick = { onMode(mode) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton }, shape = RoundedCornerShape(20.dp),
                color = if (on) mode.tone else colors.surfaceContainerHigh, contentColor = if (on) Color.White else colors.onSurface,
            ) {
                Column(Modifier.padding(horizontal = Space.xs, vertical = Space.s), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(painterResource(icon), stringResource(label), Modifier.size(26.dp), tint = if (on) Color.White else modeTint(mode))
                    val seconds = if (mode == TravelMode.TRANSIT) panel.journeys.map { a -> a.journeys.minOfOrNull { it.seconds } } else panel.byMode[mode]?.map { it.first().durationSeconds }
                    val time = when (seconds) {
                        is Load.Ready -> seconds.value?.let { durationText(it) } ?: "–"
                        is Load.Failed -> "–"
                        else -> "…"
                    }
                    Text(time, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** The colour of a way of travelling, light enough on a dark screen. */
@Composable
private fun modeTint(mode: TravelMode) = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) lerp(mode.tone, Color.White, 0.45f) else mode.tone

private val MODES = listOf(
    Triple(TravelMode.CAR, R.drawable.ic_car, R.string.mode_car),
    Triple(TravelMode.TRANSIT, R.drawable.ic_subway, R.string.mode_transit),
    Triple(TravelMode.BIKE, R.drawable.ic_bike, R.string.mode_bike),
    Triple(TravelMode.WALK, R.drawable.ic_walk, R.string.mode_walk),
)

@Composable
private fun RouteCard(route: Route, index: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected, onClick, Modifier.widthIn(min = 148.dp).semantics { role = Role.RadioButton }, shape = RoundedCornerShape(20.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh, contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.m)) {
            Text(durationText(route.durationSeconds), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.route_summary, distanceText(route.distance), arrivalText(route.durationSeconds)), style = MaterialTheme.typography.bodyMedium)
            Text(if (index == 0) stringResource(R.string.fastest) else stringResource(R.string.alternative, index), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun End(@DrawableRes icon: Int, tone: Color, label: Int, text: String, onClick: () -> Unit) = Row(
    Modifier.clickable(onClickLabel = stringResource(label), onClick = onClick).fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Space.m),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m),
) {
    Disc(icon, tone, 32.dp, stringResource(label))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
}

/** "13:05": when one would arrive by leaving now. */
@Composable
private fun arrivalText(seconds: Double): String =
    DateFormat.getTimeFormat(LocalContext.current).format(Date(System.currentTimeMillis() + (seconds * 1000).toLong()))

/** The visual instruction of a step announces the manoeuvre at its end, so the one that starts the next step. */
private fun RouteStep.nextManeuverIcon(): Int =
    visualInstructions.firstOrNull()?.primaryContent?.let { maneuverIcon(it.maneuverType, it.maneuverModifier) } ?: R.drawable.ic_arrive

@DrawableRes
fun maneuverIcon(type: ManeuverType?, modifier: ManeuverModifier?): Int = when {
    type == ManeuverType.ARRIVE -> R.drawable.ic_arrive
    type == ManeuverType.ROUNDABOUT || type == ManeuverType.ROTARY -> R.drawable.ic_turn_roundabout
    else -> when (modifier) {
        ManeuverModifier.LEFT -> R.drawable.ic_turn_left
        ManeuverModifier.RIGHT -> R.drawable.ic_turn_right
        ManeuverModifier.SLIGHT_LEFT -> R.drawable.ic_turn_slight_left
        ManeuverModifier.SLIGHT_RIGHT -> R.drawable.ic_turn_slight_right
        ManeuverModifier.SHARP_LEFT -> R.drawable.ic_turn_sharp_left
        ManeuverModifier.SHARP_RIGHT -> R.drawable.ic_turn_sharp_right
        ManeuverModifier.U_TURN -> R.drawable.ic_turn_uturn
        else -> R.drawable.ic_turn_straight
    }
}
