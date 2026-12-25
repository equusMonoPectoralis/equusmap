package io.github.equusmap.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.AppLanguage
import io.github.equusmap.BuildConfig
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.ThemeChoice
import io.github.equusmap.net.Health
import io.github.equusmap.net.Problem
import io.github.equusmap.net.ServerException
import io.github.equusmap.net.short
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
    var speaking by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    val setup by model.setup.collectAsStateWithLifecycle()
    val offline by model.offline.collectAsStateWithLifecycle()
    suspend fun check() {
        test = Load.Loading
        test = try { model.client?.quick?.health()?.let { Load.Ready(it) } ?: Load.Idle } catch (e: ServerException) { Load.Failed(e.problem) }
    }
    // Checked when the screen opens, after a change of address, and when the server is lost or found again.
    LaunchedEffect(data.server, offline) { check() }

    PageFrame(R.string.settings, onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l).padding(bottom = Space.xl)) {
            ServerCard(data.server.orEmpty(), test, state.connecting, { scope.launch { check() } }) { changing = true }
            Group {
                Item(R.drawable.ic_theme, Tones.purple, stringResource(R.string.map_colours))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.l, bottom = Space.m)) {
                    val choices = listOf(ThemeChoice.SYSTEM to R.string.theme_system, ThemeChoice.LIGHT to R.string.theme_light, ThemeChoice.DARK to R.string.theme_dark)
                    choices.forEachIndexed { i, (choice, label) ->
                        SegmentedButton(data.theme == choice, { model.update { it.copy(theme = choice) } }, SegmentedButtonDefaults.itemShape(i, choices.size)) { Text(stringResource(label)) }
                    }
                }
                Item(R.drawable.ic_choose, Tones.teal, stringResource(R.string.map_places), stringResource(R.string.map_places_text), { Chevron() }) { onPage(Page.KINDS) }
                Item(R.drawable.ic_language, Tones.blue, stringResource(R.string.language), languageName(AppLanguage.chosen(context)), { Chevron() }) { speaking = true }
            }
            Group {
                setup?.let { s -> Item(R.drawable.ic_world, Tones.green, stringResource(R.string.server_map), if (s.ready) mapName(model, s) else stringResource(R.string.server_preparing), { Chevron() }) { onPage(Page.REGION) } }
                Item(R.drawable.ic_download, Tones.blue, stringResource(R.string.offline_maps), stringResource(R.string.offline_maps_text), { Chevron() }) { onPage(Page.AREAS) }
                Item(R.drawable.ic_star, Tones.amber, stringResource(R.string.saved_places), stringResource(R.string.saved_places_text), { Chevron() }) { onPage(Page.FAVORITES) }
                Option(R.string.sync_favorites, R.string.sync_favorites_text, data.syncFavorites, icon = R.drawable.ic_sync, color = Tones.green) { on -> model.update { it.copy(syncFavorites = on) } }
            }
            Group {
                Option(R.string.keep_recents, R.string.keep_recents_text, data.keepRecents, icon = R.drawable.ic_search, color = Tones.teal) { on ->
                    model.update { it.copy(keepRecents = on, recents = if (on) it.recents else emptyList()) }
                }
                Option(R.string.keep_history, R.string.keep_history_text, data.keepHistory, icon = R.drawable.ic_recent, color = Tones.teal) { on ->
                    model.update { it.copy(keepHistory = on, sendHistory = on && it.sendHistory) }
                }
                Option(R.string.send_history, R.string.send_history_text, data.sendHistory, data.keepHistory, R.drawable.ic_send, Tones.teal, model::sendHistory)
                if (data.trips.isNotEmpty()) Item(R.drawable.ic_route, Tones.blue, stringResource(R.string.trip_history), trailing = { Chevron() }) { onPage(Page.HISTORY) }
                (state.sync as? Load.Failed ?: state.erase as? Load.Failed)?.let {
                    Text(
                        stringResource(it.problem.text()), Modifier.padding(horizontal = Space.l, vertical = Space.s).semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Group {
                Item(R.drawable.ic_phone, Tones.blue, stringResource(R.string.devices), stringResource(R.string.devices_text), { Chevron() }) { onPage(Page.DEVICES) }
                Item(R.drawable.ic_delete, Tones.red, stringResource(R.string.erase_phone), danger = true) { erasing = R.string.erase_phone }
                Item(R.drawable.ic_delete, Tones.red, stringResource(R.string.erase_server), danger = true) { erasing = R.string.erase_server }
                Item(R.drawable.ic_leave, Tones.red, stringResource(R.string.disconnect), danger = true) { leaving = true }
            }
            Text(
                stringResource(R.string.about_text, BuildConfig.VERSION_NAME), Modifier.fillMaxWidth().padding(Space.xl),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
        }
    }
    erasing?.let { what ->
        val phone = what == R.string.erase_phone
        AppDialog(
            R.drawable.ic_delete, Tones.red, stringResource(what), { erasing = null }, stringResource(if (phone) R.string.erase_phone_text else R.string.erase_server_text),
            stringResource(R.string.erase), danger = true, onConfirm = { erasing = null; if (phone) model.erasePhone() else model.eraseServer() },
        )
    }
    if (speaking) LanguageDialog(AppLanguage.chosen(context), { speaking = false }) { tag ->
        speaking = false
        if (AppLanguage.choose(context, tag)) context.findActivity()?.recreate()
    }
    if (changing) AddressDialog(data.server.orEmpty(), model::test, { changing = false }) { model.changeAddress(it) }
    if (leaving) AppDialog(
        R.drawable.ic_leave, Tones.red, stringResource(R.string.disconnect), { leaving = false }, stringResource(R.string.disconnect_text),
        stringResource(R.string.disconnect_short), danger = true, onConfirm = { leaving = false; model.disconnect(); onClose() },
    )
}

@Composable
private fun languageName(tag: String) = AppLanguage.CHOICES.find { it.first == tag }?.second?.ifEmpty { null } ?: stringResource(R.string.language_phone)

@DrawableRes
private fun flag(tag: String): Int? = when (tag) { "en" -> R.drawable.flag_en; "fr" -> R.drawable.flag_fr; "kab" -> R.drawable.flag_kab; else -> null }

@Composable
private fun LanguageDialog(chosen: String, onClose: () -> Unit, onChoose: (String) -> Unit) = AppDialog(R.drawable.ic_language, Tones.blue, stringResource(R.string.language), onClose) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        for ((tag, _) in AppLanguage.CHOICES) {
            val on = tag == chosen
            val colors = MaterialTheme.colorScheme
            Surface(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).selectable(on, role = Role.RadioButton) { onChoose(tag) },
                shape = RoundedCornerShape(20.dp), color = if (on) colors.secondaryContainer else colors.surfaceContainerHigh,
                contentColor = if (on) colors.onSecondaryContainer else colors.onSurface, border = if (on) BorderStroke(2.dp, colors.primary) else null,
            ) {
                Row(Modifier.heightIn(min = 60.dp).padding(horizontal = Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                    val flag = flag(tag)
                    if (flag != null) Image(painterResource(flag), null, Modifier.size(36.dp, 26.dp).clip(RoundedCornerShape(6.dp)))
                    else Box(Modifier.size(36.dp, 26.dp), Alignment.Center) { AppIcon(R.drawable.ic_settings) }
                    Text(languageName(tag), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (on) AppIcon(R.drawable.ic_check)
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.findActivity()

/** A card that holds settings of the same kind. */
@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(top = Space.l), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(vertical = Space.xs), content = content)
    }
}

@Composable
private fun Item(
    @DrawableRes icon: Int, color: Color, title: String, detail: String? = null, trailing: (@Composable () -> Unit)? = null, danger: Boolean = false, onClick: (() -> Unit)? = null,
) = ListItem(
    supportingContent = detail?.let { { Text(it) } },
    leadingContent = { Disc(icon, color) },
    trailingContent = trailing,
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
) { Text(title, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) }

/** The state of the server: a green tick, or the drawing of what is wrong with a sentence. */
@Composable
private fun ServerCard(address: String, test: Load<Health>, change: Load<Unit>, onTest: () -> Unit, onChange: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val problem = (test as? Load.Failed)?.problem ?: if (test is Load.Ready && test.value.status == "preparing") Problem.PREPARING else null
    val waiting = problem == Problem.PREPARING
    val parts = (test as? Load.Ready)?.value?.services?.let(::overall) ?: Overall.OK
    val failed = (problem != null && !waiting) || parts == Overall.DOWN
    val partly = parts == Overall.PARTLY_DOWN
    Surface(
        Modifier.fillMaxWidth().padding(top = Space.s), shape = RoundedCornerShape(28.dp),
        color = if (failed) colors.errorContainer else colors.surfaceContainer, contentColor = if (failed) colors.onErrorContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.l)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Disc(problem?.icon() ?: R.drawable.ic_server, if (failed) Tones.red else if (waiting) Tones.amber else Tones.green, 60.dp)
                    if (partly) Image(painterResource(R.drawable.ic_warning), stringResource(R.string.service_stopped), Modifier.align(Alignment.BottomEnd).offset(4.dp, 2.dp).size(28.dp))
                    else if (test is Load.Ready && problem == null && !failed) Surface(Modifier.align(Alignment.BottomEnd).size(24.dp), shape = CircleShape, color = colors.surfaceContainer) {
                        Surface(Modifier.padding(2.dp), shape = CircleShape, color = Tones.green, contentColor = Color.White) { AppIcon(R.drawable.ic_check, Modifier.padding(2.dp), stringResource(R.string.server_connected)) }
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        address.toHttpUrlOrNull()?.short() ?: address,
                        autoSize = TextAutoSize.StepBased(12.sp, MaterialTheme.typography.titleLarge.fontSize, 0.5.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge,
                    )
                    val text = when {
                        problem != null -> stringResource(problem.text())
                        test is Load.Ready -> stringResource(R.string.server_version, test.value.version)
                        else -> stringResource(R.string.testing)
                    }
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
            (change as? Load.Failed)?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                    Icon(painterResource(it.problem.icon()), null, tint = colors.error)
                    Text(stringResource(R.string.address_kept, stringResource(it.problem.text())), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (test is Load.Ready) ServicesFold(test.value.services)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Button(onTest, Modifier.weight(1f), enabled = test != Load.Loading) {
                    if (test == Load.Loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else AppIcon(R.drawable.ic_bolt, Modifier.size(18.dp))
                    DiscLabel(stringResource(R.string.test), Modifier.padding(start = Space.s))
                }
                FilledTonalButton(onChange, Modifier.weight(1f)) {
                    AppIcon(R.drawable.ic_edit, Modifier.size(18.dp)); DiscLabel(stringResource(R.string.address), Modifier.padding(start = Space.s))
                }
            }
        }
    }
}

@Composable
private fun Chevron() = Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Option(title: Int, detail: Int, on: Boolean, enabled: Boolean = true, @DrawableRes icon: Int? = null, color: Color = Color.Unspecified, onChange: (Boolean) -> Unit) = ListItem(
    supportingContent = { Text(stringResource(detail)) },
    leadingContent = icon?.let { { Disc(it, color) } },
    trailingContent = { Switch(on, null, enabled = enabled) },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange),
) { Text(stringResource(title)) }
