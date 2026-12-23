package io.github.equusmap.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScannerTest {
    private val link = "equusmap://pair?url=https%3A%2F%2Fmaps.example.com&code=ABCD-EFGH-JKLM-NPQR"

    private fun picture(stride: Int, inverted: Boolean): ByteArray {
        val code = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 300, 300)
        return ByteArray(stride * 480) { i ->
            val x = i % stride - 100
            val y = i / stride - 90
            val black = x in 0 until 300 && y in 0 until 300 && code[x, y]
            if (black != inverted) 20 else -20
        }
    }

    @Test fun `camera pictures with padded rows`() = assertEquals(link, readQr(picture(704, false), 704, 640, 480))

    @Test fun `light code on a dark terminal`() = assertEquals(link, readQr(picture(640, true), 640, 640, 480))

    @Test fun `nothing to read`() = assertNull(readQr(ByteArray(640 * 480), 640, 640, 480))
}
