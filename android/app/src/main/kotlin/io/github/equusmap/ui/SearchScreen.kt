package io.github.equusmap.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.SearchFor
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.Favorite
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.navigation.metersBetween
import io.github.equusmap.net.point
import io.github.equusmap.ui.theme.Space

@Composable
fun Favorite.title(): String = when (kind) {
    FavoriteKind.HOME -> stringResource(R.string.home)
    FavoriteKind.WORK -> stringResource(R.string.work)
    else -> place.name
}

@DrawableRes
fun FavoriteKind.icon(): Int = when (this) {
    FavoriteKind.HOME -> R.drawable.ic_home
    FavoriteKind.WORK -> R.drawable.ic_work
    FavoriteKind.FRIEND -> R.drawable.ic_person
    FavoriteKind.OTHER -> R.drawable.ic_star
}

@Composable
fun SearchScreen(model: MainViewModel, state: UiState, data: AppData, hasPosition: Boolean) {
    BackHandler { model.closeSearch() }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.search) { focus.requestFocus() }
    val hint = when (state.search) {
        SearchFor.FROM -> R.string.search_from
        SearchFor.TO -> R.string.search_to
        SearchFor.STOP -> R.string.search_stop
        SearchFor.HOME -> R.string.search_home
        SearchFor.WORK -> R.string.search_work
        else -> R.string.search_hint
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding()) {
            TextField(
                state.query, model::type, Modifier.padding(horizontal = Space.l, vertical = Space.s).fillMaxWidth().focusRequester(focus), singleLine = true,
                placeholder = { Text(stringResource(hint)) },
                leadingIcon = { IconAction(R.drawable.ic_back, R.string.back, onClick = model::closeSearch) },
                trailingIcon = { if (state.query.isNotEmpty()) IconAction(R.drawable.ic_close, R.string.clear) { model.type("") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                shape = MaterialTheme.shapes.extraLarge,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            if (state.results == Load.Loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (val results = state.results) {
                is Load.Failed -> ProblemMessage(results.problem) { model.type(state.query) }
                is Load.Ready ->
                    if (results.value.isEmpty()) Message(R.drawable.ic_search, stringResource(R.string.search_empty, state.query), action = stringResource(R.string.pick_on_map), onAction = model::pickOnMap)
                    else LazyColumn {
                        val kind = state.kind
                        items(results.value) { p ->
                            val away = state.near?.let { distanceText(metersBetween(it, p.point)) }
                            Entry(kind?.icon ?: R.drawable.ic_place, p.name, listOfNotNull(away, p.detail.ifEmpty { null }).joinToString(" · "), kind?.tone ?: Tones.red) { model.pick(p) }
                        }
                        item { Entry(R.drawable.ic_world, stringResource(R.string.pick_on_map), stringResource(R.string.pick_on_map_text), Tones.teal, onClick = model::pickOnMap) }
                    }
                else -> Suggestions(model, state, data, hasPosition)
            }
        }
    }
}

@Composable
private fun Suggestions(model: MainViewModel, state: UiState, data: AppData, hasPosition: Boolean) {
    val favorites = data.visibleFavorites.sortedBy { it.kind }
    LazyColumn {
        if (state.search != SearchFor.HOME && state.search != SearchFor.WORK) item { KindRow(PlaceKind.searchable, null, Modifier.padding(vertical = Space.s), model::nearby) }
        if (state.search == SearchFor.FROM || (state.search == SearchFor.TO && hasPosition)) {
            item { Entry(R.drawable.ic_locate, stringResource(R.string.your_position), "", Tones.blue) { model.pick(null) } }
        }
        if (state.search != SearchFor.EXPLORE) item { Entry(R.drawable.ic_world, stringResource(R.string.pick_on_map), "", Tones.teal, onClick = model::pickOnMap) }
        items(favorites, key = { it.id }) { f ->
            Entry(f.kind.icon(), f.title(), f.place.detail.ifEmpty { f.place.name }, f.kind.tone) { model.pick(f.place) }
        }
        if (data.recents.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = Space.l), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.recent_searches), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    TextButton({ model.update { it.copy(recents = emptyList()) } }) { Text(stringResource(R.string.clear)) }
                }
            }
            items(data.recents) { Entry(R.drawable.ic_recent, it.name, it.detail, Tones.grey) { model.pick(it) } }
        }
        if (favorites.isEmpty() && data.recents.isEmpty()) item { Message(R.drawable.ic_search, stringResource(R.string.search_start)) }
    }
}

@Composable
fun Entry(@DrawableRes icon: Int, title: String, detail: String, tone: Color = Tones.teal, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    ListItem(
        supportingContent = detail.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
        leadingContent = {
            Disc(icon, tone)
        },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    ) { Text(title) }
}
