package io.github.equusmap.ui

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.Panel
import io.github.equusmap.R
import io.github.equusmap.net.Journey
import io.github.equusmap.net.Leg
import io.github.equusmap.net.TimetableSource
import io.github.equusmap.net.TravelTime
import io.github.equusmap.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Journeys by public transport: the chosen one is unfolded and drawn on the map. */
@Composable
fun ColumnScope.TransitSheet(model: MainViewModel, panel: Panel.Directions) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    AssistChip(
        { choosing = true }, { Text(timeLabel(panel.time)) }, Modifier.padding(horizontal = Space.l),
        leadingIcon = { AppIcon(R.drawable.ic_clock, Modifier.size(18.dp)) },
    )
    when (val answer = panel.journeys) {
        Load.Idle -> Unit
        Load.Loading -> Row(Modifier.padding(Space.xl), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(24.dp)); Text(stringResource(R.string.computing_journeys), Modifier.padding(start = Space.l))
        }
        is Load.Failed -> ProblemMessage(answer.problem, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { model.computeRoute() }
        is Load.Ready -> if (answer.value.journeys.isEmpty()) {
            Message(R.drawable.ic_subway, stringResource(R.string.no_journey), Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), action = stringResource(R.string.change_time)) { choosing = true }
        } else LazyColumn(Modifier.weight(1f).padding(horizontal = Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            itemsIndexed(answer.value.journeys) { i, journey -> JourneyCard(journey, i == panel.selected) { model.select(i) } }
            item { Sources(answer.value.sources) }
        }
    }
    if (choosing) TimeDialog(panel.time, { choosing = false }) { choosing = false; model.travelAt(it) }
}

/** The networks are always named; their licences unfold. */
@Composable
private fun Sources(sources: List<TimetableSource>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(vertical = Space.s)) {
        Text(stringResource(R.string.planned_times), style = MaterialTheme.typography.bodySmall, color = quiet)
        if (open) for (s in sources) Text(if (s.license.isEmpty()) s.name else "${s.name}\n${s.license}", Modifier.padding(top = Space.s), style = MaterialTheme.typography.bodySmall, color = quiet)
        else {
            val names = sources.take(SHOWN_SOURCES).joinToString { it.name } + if (sources.size > SHOWN_SOURCES) "…" else ""
            Text(stringResource(R.string.timetables_from, names), style = MaterialTheme.typography.bodySmall, color = quiet)
        }
        if (sources.isNotEmpty()) TextButton({ open = !open }) { Text(stringResource(if (open) R.string.close else R.string.licences)) }
    }
}

@Composable
private fun JourneyCard(journey: Journey, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected, onClick, Modifier.fillMaxWidth().semantics { role = Role.RadioButton }, shape = RoundedCornerShape(20.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh, contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.from_to_time, clock(journey.start), clock(journey.end)), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Text(durationText(journey.seconds), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s), itemVerticalAlignment = Alignment.CenterVertically) {
                for (leg in journey.shownLegs) if (leg.onFoot) Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(R.drawable.ic_walk, Modifier.size(18.dp), stringResource(R.string.mode_walk))
                    Text(durationText(leg.seconds), style = MaterialTheme.typography.labelMedium)
                } else LineBadge(leg)
            }
            Text(
                if (journey.transfers == 0) stringResource(R.string.direct) else pluralStringResource(R.plurals.changes, journey.transfers, journey.transfers),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (selected) for (leg in journey.shownLegs) if (leg.onFoot) WalkRow(leg) else RideRow(leg)
        }
    }
}

/** Colour and name of a line, as on the signs of the network. */
@Composable
private fun LineBadge(leg: Leg) {
    val back = leg.lineColor()
    Surface(color = back, contentColor = if (back.luminance() > 0.36f) Color.Black else Color.White, shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.padding(horizontal = Space.s, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(leg.icon(), Modifier.size(18.dp), stringResource(leg.vehicle()))
            if (leg.line.isNotEmpty()) Text(leg.line, Modifier.padding(start = Space.xs).widthIn(max = 160.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun WalkRow(leg: Leg) = Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.width(24.dp), Alignment.Center) { AppIcon(R.drawable.ic_walk, Modifier.size(20.dp)) }
    Text(
        if (leg.distance > 0) stringResource(R.string.walk_for, durationText(leg.seconds), distanceText(leg.distance)) else durationText(leg.seconds),
        Modifier.padding(start = Space.m), style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun RideRow(leg: Leg) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = Space.xs)) {
    Box(Modifier.width(24.dp).fillMaxHeight(), Alignment.Center) { Box(Modifier.width(6.dp).fillMaxHeight().background(leg.lineColor(), CircleShape)) }
    Column(Modifier.padding(start = Space.m).weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        StopRow(leg.start, leg.from.name, leg.from.track)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), itemVerticalAlignment = Alignment.CenterVertically) {
            LineBadge(leg)
            if (leg.headsign.isNotEmpty()) Text(stringResource(R.string.towards, leg.headsign), style = MaterialTheme.typography.bodyMedium)
        }
        val count = leg.stops.size + 1
        Text(listOf(durationText(leg.seconds), pluralStringResource(R.plurals.stops, count, count), leg.agency).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        StopRow(leg.end, leg.to.name, leg.to.track)
    }
}

@Composable
private fun StopRow(at: Instant, name: String, track: String) = Row {
    Text(clock(at), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
    Text(if (track.isEmpty()) name else stringResource(R.string.stop_track, name, track), Modifier.padding(start = Space.m).weight(1f), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Leg.lineColor(): Color = paint?.let { Color(android.graphics.Color.parseColor(it)) } ?: MaterialTheme.colorScheme.primary

@DrawableRes
private fun Leg.icon(): Int = when (mode) {
    "BUS", "COACH" -> R.drawable.ic_bus
    "TRAM" -> R.drawable.ic_tram
    "SUBWAY" -> R.drawable.ic_subway
    "FERRY" -> R.drawable.ic_ferry
    else -> R.drawable.ic_train
}

private fun Leg.vehicle(): Int = when (mode) {
    "BUS", "COACH" -> R.string.vehicle_bus
    "TRAM" -> R.string.vehicle_tram
    "SUBWAY" -> R.string.vehicle_subway
    "FERRY" -> R.string.vehicle_ferry
    "FUNICULAR", "CABLE_CAR", "AERIAL_LIFT" -> R.string.vehicle_cable
    else -> R.string.vehicle_train
}

@Composable
private fun clock(at: Instant): String = LocalTime.ofInstant(at, ZoneId.systemDefault()).format(clockFormat())

@Composable
private fun clockFormat(): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    return remember(locale, pattern) { DateTimeFormatter.ofPattern(pattern, locale) }
}

@Composable
private fun timeLabel(time: TravelTime): String {
    val at = time.at?.atZone(ZoneId.systemDefault()) ?: return stringResource(R.string.leave_now)
    val text = if (at.toLocalDate() == LocalDate.now()) at.format(clockFormat()) else dayName(at.toLocalDate()).lowercase(LocalConfiguration.current.locales[0]) + " " + at.format(clockFormat())
    return stringResource(if (time.arrive) R.string.arrive_by_time else R.string.leave_at_time, text)
}

@Composable
private fun dayName(day: LocalDate): String = when (day) {
    LocalDate.now() -> stringResource(R.string.today)
    LocalDate.now().plusDays(1) -> stringResource(R.string.tomorrow)
    else -> day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(LocalConfiguration.current.locales[0], "EEEd"), LocalConfiguration.current.locales[0]))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(time: TravelTime, onClose: () -> Unit, onChoose: (TravelTime) -> Unit) {
    val shown = remember { (time.at ?: Instant.now()).atZone(ZoneId.systemDefault()) }
    var arrive by rememberSaveable { mutableStateOf(time.arrive) }
    var day by rememberSaveable { mutableIntStateOf((shown.toLocalDate().toEpochDay() - LocalDate.now().toEpochDay()).toInt().coerceIn(0, DAYS - 1)) }
    val clock = rememberTimePickerState(shown.hour, shown.minute, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.when_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    FilterChip(!arrive, { arrive = false }, { Text(stringResource(R.string.leave_at)) }, Modifier.heightIn(min = 48.dp))
                    FilterChip(arrive, { arrive = true }, { Text(stringResource(R.string.arrive_by)) }, Modifier.heightIn(min = 48.dp))
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    for (d in 0 until DAYS) FilterChip(day == d, { day = d }, { Text(dayName(LocalDate.now().plusDays(d.toLong()))) }, Modifier.heightIn(min = 48.dp))
                }
                TimeInput(clock)
            }
        },
        confirmButton = {
            TextButton({
                val at = ZonedDateTime.of(LocalDate.now().plusDays(day.toLong()), LocalTime.of(clock.hour, clock.minute), ZoneId.systemDefault())
                onChoose(TravelTime(at.toInstant(), arrive))
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton({ onChoose(TravelTime()) }) { Text(stringResource(R.string.leave_now)) } },
    )
}

private const val DAYS = 7
private const val SHOWN_SOURCES = 4
