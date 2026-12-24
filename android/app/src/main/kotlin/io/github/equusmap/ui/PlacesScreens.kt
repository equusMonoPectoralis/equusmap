package io.github.equusmap.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.Panel
import io.github.equusmap.R
import io.github.equusmap.UiState
import io.github.equusmap.data.AppData
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.exportFavorites
import io.github.equusmap.data.importFavorites
import io.github.equusmap.ui.theme.Space
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_FILE_BYTES = 8 * 1024 * 1024

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageFrame(title: Int, onBack: () -> Unit, snackbar: SnackbarHostState? = null, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    // The bar takes a colour when the page scrolls under it.
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    FilledTonalIconButton(onBack, Modifier.padding(start = Space.s).size(48.dp)) { AppIcon(R.drawable.ic_back, description = stringResource(R.string.back)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                scrollBehavior = scroll,
            )
        },
        snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { inner -> Column(Modifier.padding(inner).consumeWindowInsets(inner).fillMaxSize(), content = content) }
}

@Composable
fun FavoritesScreen(model: MainViewModel, data: AppData, onBack: () -> Unit, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val done = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(model.data.value.exportFavorites().encodeToByteArray()) } != null
                } catch (_: IOException) { false }
            }
            snackbar.showSnackbar(resources.getString(if (done) R.string.exported else R.string.export_failed))
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(MAX_FILE_BYTES) }
                } catch (_: IOException) { null }
            }
            val before = model.data.value.visibleFavorites.size
            val usable = text != null && model.data.value.importFavorites(text) != null
            if (usable) model.update { it.importFavorites(text) ?: it }
            val added = model.data.value.visibleFavorites.size - before
            snackbar.showSnackbar(if (usable) resources.getQuantityString(R.plurals.imported, added, added) else resources.getString(R.string.import_failed))
        }
    }
    PageFrame(R.string.saved_places, onBack, snackbar) {
        Row(Modifier.padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            FilledTonalButton({ export.launch("equusmap-places.json") }, enabled = data.visibleFavorites.isNotEmpty()) { Text(stringResource(R.string.export_places)) }
            FilledTonalButton({ import.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) { Text(stringResource(R.string.import_places)) }
        }
        if (data.visibleFavorites.isEmpty()) Message(R.drawable.ic_star, stringResource(R.string.no_favorites))
        LazyColumn {
            val groups = data.visibleFavorites.groupBy { if (it.kind == FavoriteKind.OTHER) it.category else "" to it.kind }
            for ((group, places) in groups.entries.sortedBy { it.value.first().kind.ordinal.toString() + it.value.first().category.lowercase() }) {
                item(key = group.toString()) {
                    Text(
                        places.first().category.ifEmpty { stringResource(places.first().kind.label()) },
                        Modifier.padding(start = Space.l, top = Space.l).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(places.sortedBy { it.place.name.lowercase() }, key = { it.id }) { f ->
                    Entry(f.kind.icon(), f.place.name, f.place.detail) { model.show(Panel.Spot(f.place)); model.follow(false); onPage(Page.MAP) }
                }
            }
        }
    }
}

private fun FavoriteKind.label() = when (this) {
    FavoriteKind.HOME -> R.string.home
    FavoriteKind.WORK -> R.string.work
    FavoriteKind.FRIEND -> R.string.friend
    FavoriteKind.OTHER -> R.string.other
}

/** Null when the file is larger than [max]. */
private fun java.io.InputStream.readNBytesCompat(max: Int): String? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray().decodeToString()
        out.write(buffer, 0, n)
        if (out.size() > max) return null
    }
}

@Composable
fun HistoryScreen(model: MainViewModel, state: UiState, data: AppData, onPage: (Page) -> Unit) {
    val context = LocalContext.current
    PageFrame(R.string.trip_history, { onPage(Page.SETTINGS) }) {
        TextButton(model::eraseHistory, enabled = data.trips.isNotEmpty(), modifier = Modifier.padding(horizontal = Space.s)) { Text(stringResource(R.string.erase_history)) }
        (state.erase as? Load.Failed)?.let { Text(stringResource(it.problem.text()), Modifier.padding(horizontal = Space.l), color = MaterialTheme.colorScheme.error) }
        LazyColumn {
            items(data.trips, key = { it.id }) { t ->
                val day = DateUtils.formatDateTime(context, t.startedAt * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)
                Entry(
                    R.drawable.ic_route, t.destination.name,
                    stringResource(R.string.trip_detail, day, durationText((t.endedAt - t.startedAt).toDouble()), distanceText(t.meters)),
                ) { model.show(Panel.Spot(t.destination)); model.follow(false); onPage(Page.MAP) }
            }
        }
    }
}
