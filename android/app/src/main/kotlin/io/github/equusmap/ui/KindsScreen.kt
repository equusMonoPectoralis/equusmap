package io.github.equusmap.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.equusmap.R
import io.github.equusmap.data.AppData
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.ui.theme.Space

/** Which places the map shows. */
@Composable
fun KindsScreen(data: AppData, update: ((AppData) -> AppData) -> Unit, onBack: () -> Unit) = PageFrame(R.string.map_places, onBack) {
    val options = data.mapOptions
    fun hide(kinds: Set<String>) = update { it.copy(mapOptions = it.mapOptions.copy(places = true, hidden = kinds)) }
    // Switched off as a whole on the map: nothing is shown here either.
    val hidden = if (options.places) options.hidden else PlaceKind.entries.map { it.name }.toSet()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l).padding(bottom = Space.xl)) {
        Text(stringResource(R.string.map_places_help), Modifier.padding(horizontal = Space.s), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(vertical = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            FilledTonalButton({ hide(emptySet()) }) { Text(stringResource(R.string.show_all)) }
            FilledTonalButton({ hide(PlaceKind.entries.map { it.name }.toSet()) }) { Text(stringResource(R.string.show_none)) }
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(vertical = Space.xs)) {
                for (kind in PlaceKind.entries) {
                    val on = kind.name !in hidden
                    ListItem(
                        headlineContent = { Text(stringResource(kind.label)) }, leadingContent = { Disc(kind.icon, kind.tone) }, trailingContent = { Switch(on, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.toggleable(on, role = Role.Switch) { hide(if (it) hidden - kind.name else hidden + kind.name) },
                    )
                }
            }
        }
    }
}

/** Kinds of places to look for, in one line that slides. */
@Composable
fun KindRow(kinds: List<PlaceKind>, chosen: PlaceKind?, modifier: Modifier = Modifier, onKind: (PlaceKind) -> Unit) =
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        for (kind in kinds) {
            val on = kind == chosen
            val colors = MaterialTheme.colorScheme
            Surface(
                selected = on, onClick = { onKind(kind) }, shape = RoundedCornerShape(20.dp), color = if (on) colors.secondaryContainer else colors.surfaceContainerHigh,
                contentColor = if (on) colors.onSecondaryContainer else colors.onSurface,
            ) {
                Row(Modifier.padding(start = Space.xs, end = Space.m).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Disc(kind.icon, kind.tone, 34.dp); Text(stringResource(kind.label), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
