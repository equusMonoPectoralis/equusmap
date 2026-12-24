package io.github.equusmap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.equusmap.ui.theme.Space
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

enum class SheetHeight { SUMMARY, HALF, FULL }

/**
 * Bottom sheet with three heights, or a side panel on wide screens.
 * [header] is the height in pixels of what floats above it.
 * [onCovered] receives the pixels hidden at the bottom and at the start of the map.
 */
@Composable
fun AppSheet(key: Any, wide: Boolean, header: Int, initial: SheetHeight, onCovered: (bottom: Int, start: Int) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    if (wide) {
        LaunchedEffect(key) { onCovered(0, with(density) { 392.dp.roundToPx() }) }
        Surface(
            Modifier.padding(top = with(density) { header.toDp() }).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Bottom)).padding(start = Space.l, top = Space.m, bottom = Space.l).width(360.dp).fillMaxHeight(),
            shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 3.dp,
        ) { Column(Modifier.padding(top = Space.l), content = content) }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val total = constraints.maxHeight.toFloat()
        val state = remember(key) { AnchoredDraggableState(initial) }
        val anchors = remember(total, density, header) {
            DraggableAnchors {
                SheetHeight.FULL at (header + with(density) { Space.s.toPx() }).coerceIn(total * 0.1f, total * 0.5f - 1)
                SheetHeight.HALF at total * 0.5f
                SheetHeight.SUMMARY at (total - with(density) { (232.dp * density.fontScale.coerceAtLeast(1f)).toPx() }).coerceAtLeast(total * 0.5f + 1)
            }
        }
        state.updateAnchors(anchors, state.targetValue)
        LaunchedEffect(state, total) {
            snapshotFlow { state.settledValue }.collect { value ->
                // The map keeps some room even when the sheet is full.
                onCovered((total - anchors.positionOf(value)).coerceAtMost(total * 0.55f).roundToInt(), 0)
            }
        }
        val scope = rememberCoroutineScope()
        fun step(by: Int) { SheetHeight.entries.getOrNull(state.targetValue.ordinal + by)?.let { scope.launch { state.animateTo(it) } } }
        Surface(
            Modifier.layout { measurable, constraints ->
                // As tall as what is visible, so that the end of a list can be reached at any height.
                val top = state.requireOffset().roundToInt()
                val height = (total.roundToInt() - top).coerceAtLeast(0)
                val sheet = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(sheet.width, total.roundToInt()) { sheet.place(0, top) }
            }.fillMaxWidth()
                .anchoredDraggable(state, Orientation.Vertical)
                .semantics { expand { step(1); true }; collapse { step(-1); true } },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 3.dp,
        ) {
            Column(Modifier.navigationBarsPadding()) {
                Box(
                    Modifier.padding(vertical = Space.m).size(32.dp, 4.dp).align(Alignment.CenterHorizontally)
                        .background(MaterialTheme.colorScheme.outlineVariant, CircleShape),
                )
                content()
            }
        }
    }
}
