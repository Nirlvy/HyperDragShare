package com.leaf.hyperdragshare.codex

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import androidx.core.graphics.scale
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.IOException
import kotlin.math.roundToInt

internal object LocalScanner {
    private const val MAX_IMAGE_SIDE = 2048

    /** Blocks until the bundled model finishes. The caller retains ownership of the bitmap. */
    fun recognize(bitmap: Bitmap): String {
        val size = targetSize(bitmap.width, bitmap.height)
        val input = size?.let { bitmap.scale(it.width, it.height, true) } ?: bitmap
        try {
            val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            try {
                return Tasks.await(recognizer.process(InputImage.fromBitmap(input, 0))).text
            } finally {
                recognizer.close()
            }
        } finally {
            if (input !== bitmap) input.recycle()
        }
    }

    fun loadImage(resolver: ContentResolver, uri: Uri): Bitmap {
        val source = if (ImageStagingClient.isOwnAuthority(uri)) {
            ImageDecoder.createSource(resolver, uri)
        } else {
            ImageDecoder.createSource(readSharedBytes(resolver, uri))
        }
        return decode(source)
    }

    internal fun readSharedBytes(resolver: ContentResolver, uri: Uri): ByteArray {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && resolver.getType(uri)?.startsWith("image/") == true)
        // A shared attachment may arrive via a pipe with no declared length. Use one
        // read grant, cap the actual bytes before decoding.
        val limit = ShelfStore.MAX_IMAGE_BYTES.toInt()
        val file = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("Image unavailable")
        val data = file.use {
            val size = it.length
            if (size == 0L || size > limit) throw IOException("Invalid image size")
            it.createInputStream().use { input -> input.readNBytes(limit + 1) }
        }
        if (data.isEmpty() || data.size > limit) throw IOException("Invalid image size")
        return data
    }

    internal fun decodeSharedBytes(bytes: ByteArray): Bitmap = decode(ImageDecoder.createSource(bytes))

    private fun decode(source: ImageDecoder.Source): Bitmap {
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            targetSize(info.size.width, info.size.height)?.let { size ->
                decoder.setTargetSize(size.width, size.height)
            }
        }
    }

    private fun targetSize(width: Int, height: Int): Size? {
        val imageSide = maxOf(width, height)
        if (imageSide <= MAX_IMAGE_SIDE) return null
        val scale = MAX_IMAGE_SIDE.toDouble() / imageSide
        return Size(
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
        )
    }

    fun decodeQr(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return decodeQr(width, height, pixels)
    }

    /** Consumes temporary ARGB pixels, compositing transparent areas over white. */
    fun decodeQr(width: Int, height: Int, pixels: IntArray): String? {
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = pixel ushr 24
            if (alpha != 255) {
                val red = overWhite((pixel ushr 16) and 255, alpha)
                val green = overWhite((pixel ushr 8) and 255, alpha)
                val blue = overWhite(pixel and 255, alpha)
                pixels[index] = (255 shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        val source = RGBLuminanceSource(width, height, pixels)
        return decodeQr(source) ?: decodeQr(source.invert())
    }

    private fun overWhite(component: Int, alpha: Int): Int =
        255 - ((255 - component) * alpha + 127) / 255

    private fun decodeQr(source: LuminanceSource): String? {
        return try {
            QRCodeReader().decode(
                BinaryBitmap(HybridBinarizer(source)),
                mapOf(DecodeHintType.TRY_HARDER to true),
            ).text
        } catch (_: ReaderException) {
            null
        }
    }
}
