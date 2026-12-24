package io.github.equusmap.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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

/** Which places the map shows, around and at the wheel. */
@Composable
fun KindsScreen(data: AppData, update: ((AppData) -> AppData) -> Unit, onBack: () -> Unit) = PageFrame(R.string.map_places, onBack) {
    var driving by rememberSaveable { mutableStateOf(false) }
    val shown = data.kinds(driving)
    val list = if (driving) PlaceKind.entries else PlaceKind.onMap
    fun choose(kinds: Collection<PlaceKind>?) = kinds?.map { it.id }?.toSet().let { ids -> update { if (driving) it.copy(driveKinds = ids) else it.copy(mapKinds = ids) } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l).padding(bottom = Space.xl)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = Space.m)) {
            listOf(false to R.string.kinds_map, true to R.string.kinds_drive).forEachIndexed { i, (choice, label) ->
                SegmentedButton(driving == choice, { driving = choice }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(label)) }
            }
        }
        Text(stringResource(if (driving) R.string.kinds_drive_help else R.string.map_places_help), Modifier.padding(horizontal = Space.s), color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.padding(vertical = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            FilledTonalButton({ choose(list) }) { Text(stringResource(R.string.show_all)) }
            FilledTonalButton({ choose(emptyList()) }) { Text(stringResource(R.string.show_none)) }
            if ((if (driving) data.driveKinds else data.mapKinds) != null) TextButton({ choose(null) }) { Text(stringResource(R.string.kinds_default)) }
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(vertical = Space.xs)) {
                for (kind in list) {
                    val on = kind in shown
                    ListItem(
                        leadingContent = { Disc(kind.icon, kind.tone) }, trailingContent = { Switch(on, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.toggleable(on, role = Role.Switch) { choose(if (it) shown + kind else shown - kind) },
                    ) { Text(stringResource(kind.label)) }
                }
            }
        }
    }
}

/** Kinds of places to look for, in one line that slides. */
@Composable
fun KindRow(kinds: List<PlaceKind>, chosen: PlaceKind?, modifier: Modifier = Modifier, onKind: (PlaceKind) -> Unit) =
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        for (kind in kinds) KindButton(kind, kind == chosen) { onKind(kind) }
    }

/** All of them at once: nothing to slide at the wheel. */
@Composable
fun KindGrid(kinds: List<PlaceKind>, modifier: Modifier = Modifier, onKind: (PlaceKind) -> Unit) =
    FlowRow(modifier.padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        for (kind in kinds) KindButton(kind, false) { onKind(kind) }
    }

@Composable
private fun KindButton(kind: PlaceKind, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = on, onClick = onClick, shape = RoundedCornerShape(20.dp), color = if (on) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (on) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Row(Modifier.padding(start = Space.xs, end = Space.m).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Disc(kind.icon, kind.tone, 34.dp); Text(stringResource(kind.label), style = MaterialTheme.typography.labelLarge)
        }
    }
}
