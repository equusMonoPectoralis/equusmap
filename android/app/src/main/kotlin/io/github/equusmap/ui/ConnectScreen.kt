package io.github.equusmap.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.equusmap.Load
import io.github.equusmap.MainViewModel
import io.github.equusmap.R
import io.github.equusmap.UiState
import io.github.equusmap.net.AddressCheck
import io.github.equusmap.net.checkAddress
import io.github.equusmap.net.parsePairLink
import io.github.equusmap.ui.theme.Space
import okhttp3.HttpUrl

@Composable
fun ConnectScreen(model: MainViewModel, state: UiState, lastServer: String?) {
    var scanning by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf(lastServer.orEmpty()) }
    var code by rememberSaveable { mutableStateOf("") }
    var addressError by rememberSaveable { mutableStateOf<Int?>(null) }
    var cameraDenied by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<HttpUrl?>(null) }

    fun submit() {
        addressError = null
        when (val check = checkAddress(address)) {
            is AddressCheck.Secure -> model.connect(check.url, code)
            is AddressCheck.NeedsConfirmation -> confirm = check.url
            AddressCheck.InsecurePublic -> addressError = R.string.address_insecure
            AddressCheck.Invalid -> addressError = R.string.address_invalid
        }
    }

    LaunchedEffect(state.pairLink) {
        state.pairLink?.let { address = it.address; code = it.code; scanning = false; model.pairLinkShown(); submit() }
    }

    val context = LocalContext.current
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scanning = granted
        cameraDenied = !granted
    }

    if (scanning) {
        BackHandler { scanning = false }
        ScannerScreen(onClose = { scanning = false }) { text ->
            parsePairLink(text)?.let { address = it.address; code = it.code; scanning = false; submit() }
        }
        return
    }

    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.l),
            ) {
                Image(
                    painterResource(R.drawable.ic_launcher_foreground), null,
                    Modifier.size(96.dp).clip(CircleShape).background(colorResource(R.color.brand)),
                )
                Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.welcome_text), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.welcome_steps), style = MaterialTheme.typography.bodyMedium)
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                    SelectionContainer {
                        Text(stringResource(R.string.welcome_command), Modifier.fillMaxWidth().padding(Space.m), fontFamily = FontFamily.Monospace)
                    }
                }
                if (cameraDenied) Text(stringResource(R.string.camera_denied))
                (state.connecting as? Load.Failed ?: state.region as? Load.Failed)?.let {
                    Text(
                        stringResource(it.problem.text()), color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
                OutlinedTextField(
                    address, { address = it; addressError = null }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.server_address)) },
                    placeholder = { Text(stringResource(R.string.server_address_hint)) },
                    isError = addressError != null,
                    supportingText = { Text(stringResource(addressError ?: R.string.server_address_help)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
                OutlinedTextField(
                    code, { code = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.pairing_code)) },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                )
                val busy = state.connecting == Load.Loading
                Button(::submit, Modifier.fillMaxWidth(), enabled = !busy && address.isNotBlank() && code.isNotBlank()) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(if (busy) R.string.connecting else R.string.connect), Modifier.padding(start = Space.s))
                }
                val scan = {
                    if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                    else askCamera.launch(Manifest.permission.CAMERA)
                }
                OutlinedButton(scan, Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan)) }
            }
        }
    }

    confirm?.let { url -> HttpDialog(url, { confirm = null }) { confirm = null; model.connect(url, code) } }
}

@Composable
private fun HttpDialog(url: HttpUrl, onCancel: () -> Unit, onAccept: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.http_title)) },
    text = { Text(stringResource(R.string.http_text, url.host)) },
    confirmButton = { TextButton(onAccept) { Text(stringResource(R.string.http_accept)) } },
    dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
)

/** Same server, other address: the phone stays paired. */
@Composable
fun AddressDialog(current: String, onClose: () -> Unit, onAddress: (HttpUrl) -> Unit) {
    var address by rememberSaveable { mutableStateOf(current) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf<HttpUrl?>(null) }
    confirm?.let { url -> HttpDialog(url, onClose) { onAddress(url); onClose() }; return }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.change_address)) },
        text = {
            OutlinedTextField(
                address, { address = it; error = null }, singleLine = true, label = { Text(stringResource(R.string.server_address)) },
                isError = error != null, supportingText = { Text(stringResource(error ?: R.string.change_address_text)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
        },
        confirmButton = {
            TextButton({
                when (val check = checkAddress(address)) {
                    is AddressCheck.Secure -> { onAddress(check.url); onClose() }
                    is AddressCheck.NeedsConfirmation -> confirm = check.url
                    AddressCheck.InsecurePublic -> error = R.string.address_insecure
                    AddressCheck.Invalid -> error = R.string.address_invalid
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
