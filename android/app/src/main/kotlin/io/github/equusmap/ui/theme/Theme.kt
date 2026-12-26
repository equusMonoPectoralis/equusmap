package io.github.equusmap.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.equusmap.data.ThemeChoice

/** Design tokens, described in docs/design.md. */
object Space { val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 24.dp; val xxl = 32.dp }

private val Light = lightColorScheme(
    primary = Color(0xFF1F6A52), onPrimary = Color.White, primaryContainer = Color(0xFFA8F2D2), onPrimaryContainer = Color(0xFF002116),
    secondary = Color(0xFF8A5019), onSecondary = Color.White, secondaryContainer = Color(0xFFFFDCC1), onSecondaryContainer = Color(0xFF2E1500),
    surface = Color(0xFFF8FAF6), onSurface = Color(0xFF191C1A), background = Color(0xFFF8FAF6), onBackground = Color(0xFF191C1A),
    surfaceContainerLow = Color(0xFFF2F5F0), surfaceContainer = Color(0xFFECEFEA), surfaceContainerHigh = Color(0xFFE6E9E4),
    error = Color(0xFFBA1A1A),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8CD5B7), onPrimary = Color(0xFF003828), primaryContainer = Color(0xFF00513B), onPrimaryContainer = Color(0xFFA8F2D2),
    secondary = Color(0xFFFFB77C), onSecondary = Color(0xFF4D2700), secondaryContainer = Color(0xFF6D3A02), onSecondaryContainer = Color(0xFFFFDCC1),
    surface = Color(0xFF111412), onSurface = Color(0xFFE1E3DF), background = Color(0xFF111412), onBackground = Color(0xFFE1E3DF),
    surfaceContainerLow = Color(0xFF191C1A), surfaceContainer = Color(0xFF1D201E), surfaceContainerHigh = Color(0xFF282B28),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
)

/** Never dynamic: the next manoeuvre looks the same on every phone, day and night. */
object GuidanceColors { val background = Color(0xFF0F5C45); val top = Color(0xFF17795C); val text = Color.White }

/** "All is well", which Material has no colour for. Always with a tick, never alone. */
@Composable
fun goodColor() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF6DD58C) else Color(0xFF1B7F3B)

object RouteColors {
    fun selected(dark: Boolean) = if (dark) "#7DB7F5" else "#1A73C7"
    fun outline(dark: Boolean) = if (dark) "#0D3B66" else "#0F4C86"
    fun passed(dark: Boolean) = if (dark) "#66717A" else "#9AA5AE"
    fun alternative(dark: Boolean) = if (dark) "#64717B" else "#7D8B96"
}

@Composable
fun isDark(choice: ThemeChoice): Boolean = when (choice) {
    ThemeChoice.SYSTEM -> isSystemInDarkTheme()
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
}

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(
        colorScheme = colors,
        shapes = Shapes(medium = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(28.dp)),
        content = content,
    )
}
