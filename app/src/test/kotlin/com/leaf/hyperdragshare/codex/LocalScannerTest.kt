package com.leaf.hyperdragshare.codex

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalScannerTest {
    @Test
    fun decodesALocallyGeneratedQrCode() {
        val text = "离线识别 https://example.org/test"

        assertEquals(text, decodeGeneratedQr(text, dark = BLACK, light = WHITE))
    }

    @Test
    fun decodesAnInvertedQrCode() {
        val text = "https://example.org/inverted"

        assertEquals(text, decodeGeneratedQr(text, dark = WHITE, light = BLACK))
    }

    @Test
    fun decodesAQrCodeWithATransparentBackground() {
        val text = "https://example.org/transparent"

        assertEquals(text, decodeGeneratedQr(text, dark = BLACK, light = TRANSPARENT))
    }

    @Test
    fun returnsNoContentForABlankImage() {
        val pixels = IntArray(SIDE * SIDE) { WHITE }

        assertNull(LocalScanner.decodeQr(SIDE, SIDE, pixels))
    }

    private fun decodeGeneratedQr(text: String, dark: Int, light: Int): String? {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            SIDE,
            SIDE,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"),
        )
        val pixels = IntArray(matrix.width * matrix.height) { offset ->
            if (matrix[offset % matrix.width, offset / matrix.width]) dark else light
        }
        return LocalScanner.decodeQr(matrix.width, matrix.height, pixels)
    }

    private companion object {
        const val SIDE = 224
        const val BLACK = -0x1000000
        const val WHITE = -1
        const val TRANSPARENT = 0
    }
}
