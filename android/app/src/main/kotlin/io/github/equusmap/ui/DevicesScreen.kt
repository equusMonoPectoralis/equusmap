package io.github.equusmap.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.net.Device
import io.github.equusmap.net.ServerClient
import io.github.equusmap.net.ServerException
import kotlinx.coroutines.launch

/** The phones that have access to the server: a lost one can be put out from here. */
@Composable
fun DevicesScreen(model: MainViewModel, onBack: () -> Unit) = PageFrame(R.string.devices, onBack) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<Load<List<Device>>>(Load.Loading) }
    var removing by remember { mutableStateOf<Device?>(null) }
    suspend fun load(before: suspend (ServerClient) -> Unit = {}) {
        val client = model.client ?: return
        devices = Load.Loading
        devices = try { before(client); Load.Ready(client.devices()) } catch (e: ServerException) { Load.Failed(e.problem) }
    }
    LaunchedEffect(Unit) { load() }
    when (val list = devices) {
        is Load.Failed -> ProblemMessage(list.problem) { scope.launch { load() } }
        is Load.Ready -> LazyColumn {
            items(list.value.sortedByDescending { it.current }, key = { it.id }) { d ->
                ListItem(
                    supportingContent = {
                        Text(if (d.current) stringResource(R.string.this_phone) else stringResource(R.string.connected_on, DateUtils.formatDateTime(context, d.createdAt * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)))
                    },
                    leadingContent = { Disc(R.drawable.ic_phone, if (d.current) Tones.green else Tones.blue) },
                    trailingContent = if (d.current) null else { { IconAction(R.drawable.ic_delete, R.string.delete) { removing = d } } },
                ) { Text(d.name) }
            }
        }
        else -> LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    removing?.let { d ->
        AppDialog(
            R.drawable.ic_phone, Tones.red, d.name, { removing = null }, stringResource(R.string.remove_device_text),
            stringResource(R.string.delete), danger = true, onConfirm = { removing = null; scope.launch { load { it.revoke(d) } } },
        )
    }
}
