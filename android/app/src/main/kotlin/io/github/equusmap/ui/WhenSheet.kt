package io.github.equusmap.ui

import android.text.format.DateFormat
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.equusmap.R
import io.github.equusmap.net.TravelTime
import io.github.equusmap.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private const val DAYS = 7
private const val STEP = 5

/** The next multiple of five minutes: the wheels only stop there. */
fun roundUp(at: ZonedDateTime): ZonedDateTime {
    val clean = at.withSecond(0).withNano(0)
    val over = clean.minute % STEP
    return if (over == 0) clean else clean.plusMinutes((STEP - over).toLong())
}

/** Day and time of a journey: days side by side, wheels for the time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhenSheet(time: TravelTime, onClose: () -> Unit, onChoose: (TravelTime) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = remember { LocalDate.now(zone) }
    val shown = remember { roundUp((time.at ?: Instant.now()).atZone(zone)) }
    var arrive by rememberSaveable { mutableStateOf(time.arrive) }
    var day by rememberSaveable { mutableIntStateOf((shown.toLocalDate().toEpochDay() - today.toEpochDay()).toInt().coerceIn(0, DAYS - 1)) }
    var hour by rememberSaveable { mutableIntStateOf(shown.hour) }
    var minute by rememberSaveable { mutableIntStateOf(shown.minute / STEP) }
    var jump by remember { mutableIntStateOf(0) } // draws the wheels again at a time set by a shortcut
    val locale = LocalConfiguration.current.locales[0]
    val hours = remember(locale) { DateTimeFormatter.ofPattern("HH", locale) }
    val full = DateFormat.is24HourFormat(LocalContext.current)
    val halfDay = remember(locale) { DateTimeFormatter.ofPattern("h a", locale) }

    // Turning a wheel must not pull the sheet down.
    ModalBottomSheet(onClose, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)), sheetGesturesEnabled = false) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.l)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                Disc(R.drawable.ic_clock, Tones.purple, 44.dp)
                Text(stringResource(R.string.when_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                IconAction(R.drawable.ic_close, R.string.close, onClick = onClose)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(false to R.string.leave_at, true to R.string.arrive_by).forEachIndexed { i, (value, label) ->
                    SegmentedButton(arrive == value, { arrive = value }, SegmentedButtonDefaults.itemShape(i, 2), Modifier.heightIn(min = 48.dp)) { Text(stringResource(label)) }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for (d in 0 until DAYS) DayCard(today.plusDays(d.toLong()), d, day == d) { day = d }
            }
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)) {
                Box(Modifier.fillMaxWidth().padding(vertical = Space.s), Alignment.Center) {
                    // The line on which the wheels stop.
                    Surface(Modifier.fillMaxWidth().padding(horizontal = Space.m).height(ROW), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {}
                    key(jump) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Wheel(24, hour, stringResource(R.string.hour), { LocalTime.of(it, 0).format(if (full) hours else halfDay) }) { hour = it }
                            Text(":", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Wheel(60 / STEP, minute, stringResource(R.string.minute), { "%02d".format(locale, it * STEP) }) { minute = it }
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for (more in listOf(15, 30, 60, 120)) AssistChip({
                    val at = roundUp(ZonedDateTime.now(zone).plusMinutes(more.toLong()))
                    day = (at.toLocalDate().toEpochDay() - today.toEpochDay()).toInt().coerceIn(0, DAYS - 1); hour = at.hour; minute = at.minute / STEP; jump++
                }, { Text("+ " + durationText(more * 60.0)) }, Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(16.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                FilledTonalButton({ onChoose(TravelTime()) }, Modifier.weight(1f).heightIn(min = 56.dp)) { Text(stringResource(R.string.leave_now)) }
                Button({
                    val at = ZonedDateTime.of(today.plusDays(day.toLong()), LocalTime.of(hour, minute * STEP), zone)
                    onChoose(TravelTime(at.toInstant(), arrive))
                }, Modifier.weight(1f).heightIn(min = 56.dp)) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}

@Composable
private fun DayCard(date: LocalDate, index: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    Surface(
        selected, onClick, Modifier.widthIn(min = 72.dp).semantics { role = Role.RadioButton }, shape = RoundedCornerShape(20.dp),
        color = if (selected) colors.primary else colors.surfaceContainerHighest, contentColor = if (selected) colors.onPrimary else colors.onSurface,
    ) {
        Column(Modifier.padding(horizontal = Space.m, vertical = Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
            val name = when (index) { 0 -> stringResource(R.string.today); 1 -> stringResource(R.string.tomorrow); else -> date.format(DateTimeFormatter.ofPattern("EEE", locale)) }
            Text(name, style = MaterialTheme.typography.labelMedium)
            Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val ROW = 52.dp

/** A wheel that stops on a value. For TalkBack, it is a slider. */
@Composable
private fun Wheel(count: Int, start: Int, name: String, label: (Int) -> String, onChange: (Int) -> Unit) {
    val list = rememberLazyListState(start)
    val row = with(LocalDensity.current) { ROW.toPx() }
    val current by remember { derivedStateOf { (list.firstVisibleItemIndex + (list.firstVisibleItemScrollOffset / row).roundToInt()).coerceIn(0, count - 1) } }
    val change by rememberUpdatedState(onChange)
    val scope = rememberCoroutineScope()
    LaunchedEffect(current) { change(current) }
    LazyColumn(
        Modifier.widthIn(min = 112.dp).height(ROW * 3).clearAndSetSemantics {
            contentDescription = name
            stateDescription = label(current)
            progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), 0f..(count - 1).toFloat(), count - 2)
            setProgress { value -> scope.launch { list.scrollToItem(value.roundToInt().coerceIn(0, count - 1)) }; true }
        },
        list, PaddingValues(vertical = ROW), flingBehavior = rememberSnapFlingBehavior(list), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count) { i ->
            Box(Modifier.height(ROW).widthIn(min = 112.dp).alpha(if (i == current) 1f else 0.45f), Alignment.Center) {
                Text(label(i), style = MaterialTheme.typography.headlineMedium, fontWeight = if (i == current) FontWeight.Bold else null, color = if (i == current) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
