package io.github.equusmap.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
fun LayersSheet(data: AppData, update: ((AppData) -> AppData) -> Unit, onKinds: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
            Option(R.string.show_places, R.string.show_places_text, data.mapOptions.places) { on -> update { it.copy(mapOptions = it.mapOptions.copy(places = on)) } }
            if (data.mapOptions.places) TextButton(onKinds, Modifier.padding(horizontal = Space.s)) {
                AppIcon(R.drawable.ic_choose, Modifier.size(20.dp)); Text(stringResource(R.string.choose_kinds), Modifier.padding(start = Space.s))
            }
            Option(R.string.show_3d, R.string.show_3d_text, data.mapOptions.buildings3d) { on -> update { it.copy(mapOptions = it.mapOptions.copy(buildings3d = on)) } }
        }
    }
}
