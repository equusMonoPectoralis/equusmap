package io.github.equusmap.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.equusmap.BuildConfig
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.data.AppData
import io.github.equusmap.data.ThemeChoice
import io.github.equusmap.net.Health
import io.github.equusmap.net.ServerException
import io.github.equusmap.ui.theme.Space
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(model: MainViewModel, data: AppData, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val scope = rememberCoroutineScope()
    var test by remember { mutableStateOf<Load<Health>>(Load.Idle) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconAction(R.drawable.ic_back, R.string.back, onClick = onClose)
                Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Section(R.string.section_server)
                ListItem(
                    headlineContent = { Text(data.server.orEmpty()) },
                    supportingContent = {
                        val text = when (val t = test) {
                            is Load.Ready -> if (t.value.status == "ok") stringResource(R.string.server_ok, t.value.version) else stringResource(R.string.problem_preparing)
                            is Load.Failed -> stringResource(t.problem.text())
                            Load.Loading -> stringResource(R.string.connecting)
                            Load.Idle -> null
                        }
                        if (text != null) Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    },
                )
                FlowRow(Modifier.padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    FilledTonalButton({
                        scope.launch {
                            test = Load.Loading
                            test = try { model.client?.health()?.let { Load.Ready(it) } ?: Load.Idle } catch (e: ServerException) { Load.Failed(e.problem) }
                        }
                    }) { Text(stringResource(R.string.test_connection)) }
                    TextButton({ leaving = true }) { Text(stringResource(R.string.disconnect)) }
                }
                Section(R.string.section_look)
                FlowRow(Modifier.padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    for ((choice, label) in listOf(ThemeChoice.SYSTEM to R.string.theme_system, ThemeChoice.LIGHT to R.string.theme_light, ThemeChoice.DARK to R.string.theme_dark)) {
                        FilterChip(data.theme == choice, { model.update { it.copy(theme = choice) } }, { Text(stringResource(label)) })
                    }
                }
                Section(R.string.section_privacy)
                Option(R.string.keep_recents, R.string.keep_recents_text, data.keepRecents) { on ->
                    model.update { it.copy(keepRecents = on, recents = if (on) it.recents else emptyList()) }
                }
                Section(R.string.section_about)
                Text(stringResource(R.string.about_text, BuildConfig.VERSION_NAME), Modifier.padding(horizontal = Space.l, vertical = Space.s))
            }
        }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text(stringResource(R.string.disconnect)) },
        text = { Text(stringResource(R.string.disconnect_text)) },
        confirmButton = { TextButton({ leaving = false; model.disconnect(); onClose() }) { Text(stringResource(R.string.disconnect)) } },
        dismissButton = { TextButton({ leaving = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Section(title: Int) = Text(
    stringResource(title), Modifier.padding(start = Space.l, top = Space.xl, bottom = Space.s).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

@Composable
fun Option(title: Int, detail: Int, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(stringResource(title)) },
    supportingContent = { Text(stringResource(detail)) },
    trailingContent = { Switch(on, null, enabled = enabled) },
    modifier = Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange),
)
