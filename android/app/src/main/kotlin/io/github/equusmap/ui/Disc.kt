package io.github.equusmap.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.data.TravelMode

/** Colours of the discs, the same for a same thing on every screen. White is readable on each. */
object Tones {
    val blue = Color(0xFF2F6FDE)
    val amber = Color(0xFFB86E00)
    val green = Color(0xFF2B8A4B)
    val teal = Color(0xFF0E7C86)
    val purple = Color(0xFF7A52C7)
    val red = Color(0xFFC5392F)
    val grey = Color(0xFF6B7470)
}

/** White drawing on a coloured disc: things are found by colour before they are read. */
@Composable
fun Disc(@DrawableRes icon: Int, color: Color, size: Dp = 40.dp, description: String? = null) =
    Surface(Modifier.size(size), shape = CircleShape, color = color, contentColor = Color.White) {
        // A little light from above. White stays readable on it.
        Box(Modifier.background(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.14f), color))), Alignment.Center) { AppIcon(icon, Modifier.padding(size / 4.5f), description) }
    }

/** One line under a disc: it shrinks before it is cut, for long words and large text. */
@Composable
fun DiscLabel(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.labelLarge) = Text(
    text, modifier, autoSize = TextAutoSize.StepBased(9.sp, style.fontSize, 0.5.sp), style = style,
    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

val TravelMode.tone: Color get() = when (this) {
    TravelMode.CAR -> Tones.blue
    TravelMode.TRANSIT -> Tones.purple
    TravelMode.BIKE -> Tones.green
    TravelMode.WALK -> Tones.amber
}

val FavoriteKind.tone: Color get() = when (this) {
    FavoriteKind.HOME -> Tones.blue
    FavoriteKind.WORK -> Tones.amber
    FavoriteKind.FRIEND -> Tones.teal
    FavoriteKind.OTHER -> Tones.purple
}

val PlaceKind.tone: Color get() = Color(color)
