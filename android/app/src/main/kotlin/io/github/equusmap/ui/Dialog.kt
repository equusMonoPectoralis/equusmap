package io.github.equusmap.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.equusmap.R
import io.github.equusmap.ui.theme.Space

/**
 * Every question of the app: a coloured drawing, a title, an explanation, one
 * large button. The button takes the colour of the drawing when it erases something.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDialog(
    @DrawableRes icon: Int, tone: Color, title: String, onClose: () -> Unit, text: String? = null,
    confirm: String? = null, enabled: Boolean = true, danger: Boolean = false, onConfirm: () -> Unit = {},
    dismiss: String? = stringResource(R.string.cancel), onDismiss: () -> Unit = onClose,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) = BasicAlertDialog(onClose) {
    Surface(Modifier.widthIn(max = 420.dp), shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = Space.xl, end = Space.xl, top = Space.xl, bottom = Space.l),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Disc(icon, tone, 64.dp)
            Text(title, Modifier.padding(top = Space.xs).semantics { heading() }, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (content != null) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m), content = content)
            Column(Modifier.fillMaxWidth().padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                if (confirm != null) Button(
                    onConfirm, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, RoundedCornerShape(20.dp),
                    if (danger) ButtonDefaults.buttonColors(tone, Color.White) else ButtonDefaults.buttonColors(),
                ) { Text(confirm, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
                if (dismiss != null) TextButton(onDismiss, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(dismiss, style = MaterialTheme.typography.titleSmall) }
            }
        }
    }
}
