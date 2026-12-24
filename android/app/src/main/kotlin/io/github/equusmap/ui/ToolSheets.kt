package io.github.equusmap.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.Panel
import io.github.equusmap.R
import io.github.equusmap.data.TravelMode
import io.github.equusmap.ui.theme.Space

/** The distance between the points touched on the map. */
@Composable
fun ColumnScope.MeasureSheet(model: MainViewModel, panel: Panel.Measure) = Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.s)) {
    Text(distanceText(panel.meters), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.measure_help), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        FilledTonalButton({ model.show(Panel.Measure(panel.points.dropLast(1))) }, enabled = panel.points.isNotEmpty()) { Text(stringResource(R.string.undo)) }
        FilledTonalButton({ model.show(Panel.Measure()) }, enabled = panel.points.isNotEmpty()) { Text(stringResource(R.string.clear)) }
    }
}

private val MINUTES = listOf(5, 10, 15, 20, 30, 45, 60)

/** What can be reached within a time that is chosen here. */
@Composable
fun ColumnScope.ReachSheet(model: MainViewModel, panel: Panel.Reach) = Column(Modifier.verticalScroll(rememberScrollState())) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = Space.l)) {
        val modes = listOf(Triple(TravelMode.CAR, R.drawable.ic_car, R.string.mode_car), Triple(TravelMode.BIKE, R.drawable.ic_bike, R.string.mode_bike), Triple(TravelMode.WALK, R.drawable.ic_walk, R.string.mode_walk))
        modes.forEachIndexed { i, (mode, icon, label) ->
            SegmentedButton(panel.mode == mode, { model.reach(panel.copy(mode = mode)) }, SegmentedButtonDefaults.itemShape(i, modes.size), icon = {}) { AppIcon(icon, description = stringResource(label)) }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        for (minutes in MINUTES) FilterChip(panel.minutes == minutes, { model.reach(panel.copy(minutes = minutes)) }, { Text(durationText(minutes * 60.0)) })
    }
    when (val area = panel.area) {
        is Load.Failed -> ProblemMessage(area.problem) { model.reach(panel) }
        Load.Loading -> Row(Modifier.padding(horizontal = Space.l), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp)) }
        else -> Text(stringResource(R.string.reach_help), Modifier.padding(horizontal = Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
