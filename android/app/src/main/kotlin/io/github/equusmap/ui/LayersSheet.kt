package io.github.equusmap.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.equusmap.R
import io.github.equusmap.data.AppData
import io.github.equusmap.data.ThemeChoice
import io.github.equusmap.ui.theme.Space

/** Colours and details of the map. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayersSheet(data: AppData, update: ((AppData) -> AppData) -> Unit, onKinds: () -> Unit, onMeasure: () -> Unit, onReach: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Space.l)) {
            Text(
                stringResource(R.string.layers), Modifier.padding(horizontal = Space.xl).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Row(Modifier.padding(horizontal = Space.xl, vertical = Space.l).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                for ((choice, look) in listOf(
                    ThemeChoice.SYSTEM to (R.string.theme_system to R.drawable.map_look_auto),
                    ThemeChoice.LIGHT to (R.string.theme_light to R.drawable.map_look_light),
                    ThemeChoice.DARK to (R.string.theme_dark to R.drawable.map_look_dark),
                )) {
                    val on = data.theme == choice
                    Column(
                        Modifier.weight(1f).selectable(on, role = Role.RadioButton) { update { it.copy(theme = choice) } },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                            Image(painterResource(look.second), null, Modifier.fillMaxWidth().aspectRatio(1.25f), contentScale = ContentScale.Crop)
                        }
                        Text(
                            stringResource(look.first), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                            fontWeight = if (on) FontWeight.Bold else null, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(Modifier.padding(horizontal = Space.xl).padding(bottom = Space.s).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                Tool(R.drawable.ic_choose, Tones.teal, R.string.map_places, onKinds)
                Tool(R.drawable.ic_measure, Tones.purple, R.string.measure, onMeasure)
                Tool(R.drawable.ic_reach, Tones.blue, R.string.reach, onReach)
            }
            Option(R.string.show_cycling, R.string.show_cycling_text, data.mapOptions.cycling) { on -> update { it.copy(mapOptions = it.mapOptions.copy(cycling = on)) } }
            Option(R.string.show_names, R.string.show_names_text, data.mapOptions.names) { on -> update { it.copy(mapOptions = it.mapOptions.copy(names = on)) } }
            Option(R.string.show_3d, R.string.show_3d_text, data.mapOptions.buildings3d) { on -> update { it.copy(mapOptions = it.mapOptions.copy(buildings3d = on)) } }
        }
    }
}

@Composable
private fun RowScope.Tool(@DrawableRes icon: Int, color: Color, @StringRes label: Int, onClick: () -> Unit) =
    Surface(onClick, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(Space.s), Arrangement.spacedBy(Space.xs), Alignment.CenterHorizontally) {
            Disc(icon, color); Text(stringResource(label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
