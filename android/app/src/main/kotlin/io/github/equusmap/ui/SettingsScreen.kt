package io.github.equusmap.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.BuildConfig
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.ThemeChoice
import io.github.equusmap.net.Health
import io.github.equusmap.net.ServerException
import io.github.equusmap.ui.theme.Space
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SettingsScreen(model: MainViewModel, state: UiState, data: AppData, onPage: (Page) -> Unit) {
    val onClose = { onPage(Page.MAP) }
    var erasing by rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    var test by remember { mutableStateOf<Load<Health>>(Load.Idle) }
    var changing by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val offline by model.offline.collectAsStateWithLifecycle()
    suspend fun check() {
        test = Load.Loading
        test = try { model.client?.quick?.health()?.let { Load.Ready(it) } ?: Load.Idle } catch (e: ServerException) { Load.Failed(e.problem) }
    }
    // Checked when the screen opens, after a change of address, and when the server is lost or found again.
    LaunchedEffect(data.server, offline) { check() }

    PageFrame(R.string.settings, onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l).padding(bottom = Space.xl)) {
            Group(R.string.section_server) {
                val status = test
                val problem = when (status) {
                    is Load.Ready -> if (status.value.status == "ok") null else stringResource(R.string.problem_preparing)
                    is Load.Failed -> stringResource(status.problem.text())
                    else -> null
                } ?: (state.connecting as? Load.Failed)?.let { stringResource(R.string.address_kept, stringResource(it.problem.text())) }
                Item(
                    R.drawable.ic_server, data.server.orEmpty().toHttpUrlOrNull()?.let { "${it.host}:${it.port}" } ?: data.server.orEmpty(),
                    problem ?: (status as? Load.Ready)?.let { stringResource(R.string.server_version, it.value.version) },
                    trailing = { ServerStatus(status) },
                ) { scope.launch { check() } }
                Item(R.drawable.ic_edit, stringResource(R.string.change_address), trailing = { Chevron() }) { changing = true }
                Item(R.drawable.ic_leave, stringResource(R.string.disconnect), trailing = { Chevron() }) { leaving = true }
            }
            Group(R.string.section_look) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(Space.l)) {
                    val choices = listOf(ThemeChoice.SYSTEM to R.string.theme_system, ThemeChoice.LIGHT to R.string.theme_light, ThemeChoice.DARK to R.string.theme_dark)
                    choices.forEachIndexed { i, (choice, label) ->
                        SegmentedButton(data.theme == choice, { model.update { it.copy(theme = choice) } }, SegmentedButtonDefaults.itemShape(i, choices.size)) { Text(stringResource(label)) }
                    }
                }
            }
            Group(R.string.section_places) {
                Item(R.drawable.ic_download, stringResource(R.string.offline_maps), stringResource(R.string.offline_maps_text), { Chevron() }) { onPage(Page.AREAS) }
                Item(R.drawable.ic_star, stringResource(R.string.saved_places), stringResource(R.string.saved_places_text), { Chevron() }) { onPage(Page.FAVORITES) }
                Option(R.string.sync_favorites, R.string.sync_favorites_text, data.syncFavorites, icon = R.drawable.ic_sync) { on -> model.update { it.copy(syncFavorites = on) } }
            }
            Group(R.string.section_privacy) {
                Option(R.string.keep_recents, R.string.keep_recents_text, data.keepRecents, icon = R.drawable.ic_search) { on ->
                    model.update { it.copy(keepRecents = on, recents = if (on) it.recents else emptyList()) }
                }
                Option(R.string.keep_history, R.string.keep_history_text, data.keepHistory, icon = R.drawable.ic_recent) { on ->
                    model.update { it.copy(keepHistory = on, sendHistory = on && it.sendHistory) }
                }
                Option(R.string.send_history, R.string.send_history_text, data.sendHistory, data.keepHistory, R.drawable.ic_send, model::sendHistory)
                if (data.trips.isNotEmpty()) Item(R.drawable.ic_route, stringResource(R.string.trip_history), trailing = { Chevron() }) { onPage(Page.HISTORY) }
                (state.sync as? Load.Failed ?: state.erase as? Load.Failed)?.let {
                    Text(
                        stringResource(it.problem.text()), Modifier.padding(horizontal = Space.l, vertical = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Group(R.string.section_erase) {
                Item(R.drawable.ic_delete, stringResource(R.string.erase_phone), danger = true) { erasing = R.string.erase_phone }
                Item(R.drawable.ic_delete, stringResource(R.string.erase_server), danger = true) { erasing = R.string.erase_server }
            }
            Text(
                stringResource(R.string.about_text, BuildConfig.VERSION_NAME), Modifier.fillMaxWidth().padding(Space.xl),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
        }
    }
    erasing?.let { what ->
        val phone = what == R.string.erase_phone
        AlertDialog(
            onDismissRequest = { erasing = null },
            title = { Text(stringResource(what)) },
            text = { Text(stringResource(if (phone) R.string.erase_phone_text else R.string.erase_server_text)) },
            confirmButton = {
                TextButton({ erasing = null; if (phone) model.erasePhone() else model.eraseServer() }) {
                    Text(stringResource(R.string.erase), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ erasing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (changing) AddressDialog(data.server.orEmpty(), { changing = false }) { model.changeAddress(it) }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text(stringResource(R.string.disconnect)) },
        text = { Text(stringResource(R.string.disconnect_text)) },
        confirmButton = { TextButton({ leaving = false; model.disconnect(); onClose() }) { Text(stringResource(R.string.disconnect)) } },
        dismissButton = { TextButton({ leaving = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A titled card that holds settings of the same kind. */
@Composable
private fun Group(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Text(
        stringResource(title), Modifier.padding(start = Space.l, top = Space.xl, bottom = Space.s).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    )
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(vertical = Space.xs), content = content)
    }
}

@Composable
private fun Item(
    @DrawableRes icon: Int, title: String, detail: String? = null, trailing: (@Composable () -> Unit)? = null, danger: Boolean = false, onClick: () -> Unit,
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    ListItem(
        headlineContent = { Text(title, color = if (danger) tint else Color.Unspecified) },
        supportingContent = detail?.let { { Text(it) } },
        leadingContent = { Icon(painterResource(icon), null, tint = tint) },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun Chevron() = Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** Green tick when all is well. The drawing changes too, not only the colour. */
@Composable
private fun ServerStatus(test: Load<Health>) {
    val modifier = Modifier.size(28.dp).semantics { liveRegion = LiveRegionMode.Polite }
    val (color, icon, label) = when {
        test is Load.Ready && test.value.status == "ok" -> Triple(Color(0xFF1B7F3B), R.drawable.ic_check, R.string.server_connected)
        test is Load.Ready -> Triple(Color(0xFF9A5B00), R.drawable.ic_recent, R.string.server_preparing)
        test is Load.Failed -> Triple(MaterialTheme.colorScheme.error, R.drawable.ic_offline, R.string.server_not_connected)
        else -> return CircularProgressIndicator(modifier.padding(2.dp), strokeWidth = 2.5.dp)
    }
    Surface(modifier, shape = CircleShape, color = color, contentColor = if (test is Load.Failed) MaterialTheme.colorScheme.onError else Color.White) {
        AppIcon(icon, Modifier.padding(5.dp), stringResource(label))
    }
}

@Composable
fun Option(title: Int, detail: Int, on: Boolean, enabled: Boolean = true, @DrawableRes icon: Int? = null, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(stringResource(title)) },
    supportingContent = { Text(stringResource(detail)) },
    leadingContent = icon?.let { { Icon(painterResource(it), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) } },
    trailingContent = { Switch(on, null, enabled = enabled) },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange),
)
