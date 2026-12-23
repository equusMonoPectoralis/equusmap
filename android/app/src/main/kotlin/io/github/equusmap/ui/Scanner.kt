package io.github.equusmap.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.equusmap.R
import io.github.equusmap.ui.theme.Space
import java.util.concurrent.Executors

/** Reads QR codes on the phone with ZXing. No picture is stored or sent. */
@Composable
fun ScannerScreen(onClose: () -> Unit, onText: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val found by rememberUpdatedState(onText)
    val view = remember { PreviewView(context) }
    val worker = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { worker.shutdown() } }
    LaunchedEffect(owner) {
        val camera = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analysis.setAnalyzer(worker) { image -> image.use { readQr(it) }?.let { text -> view.post { found(text) } } }
        val lens = if (camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        camera.unbindAll()
        camera.bindToLifecycle(owner, lens, preview, analysis)
        try { kotlinx.coroutines.awaitCancellation() } finally { camera.unbindAll() }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView({ view }, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.l)) {
            Surface(shape = MaterialTheme.shapes.extraLarge) { IconAction(R.drawable.ic_close, R.string.close, onClick = onClose) }
            Surface(Modifier.align(Alignment.BottomCenter), shape = MaterialTheme.shapes.medium) {
                Text(stringResource(R.string.scan_hint), Modifier.padding(Space.l))
            }
        }
    }
}

private fun readQr(image: ImageProxy): String? {
    val plane = image.planes[0]
    val bytes = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
    return readQr(bytes, plane.rowStride, image.width, image.height)
}

/** [bytes] holds one grey level per pixel, in rows of [stride] bytes. The last row may be shorter. */
internal fun readQr(bytes: ByteArray, stride: Int, width: Int, height: Int): String? {
    val rows = minOf(height, bytes.size / stride)
    if (rows == 0) return null
    val source = PlanarYUVLuminanceSource(bytes, stride, rows, 0, 0, width, rows, false)
    val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
    for (candidate in listOf(source, source.invert())) {
        try {
            return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(candidate)), hints).text
        } catch (_: ReaderException) {
            // No code in this picture; the next one comes in a moment.
        }
    }
    return null
}
