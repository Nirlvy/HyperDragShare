package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal enum class ScanMode(val title: String, private val key: String) {
    QR("二维码", DropTools.QR), OCR("文字", DropTools.OCR);

    companion object {
        fun enabled(prefs: DragShareSettings, legacyMode: String? = null): List<ScanMode> =
            entries.filter {
                prefs.isTargetVisible(it.key) && when (legacyMode) {
                    "ocr" -> it == OCR
                    "qr" -> it == QR
                    else -> true
                }
            }
    }
}

internal sealed interface ScanResult {
    data object Working : ScanResult
    data object Empty : ScanResult
    data class Failure(val message: String) : ScanResult
    data class Ready(val text: String) : ScanResult
}

/** Decode once. A slow or failed OCR engine must not hide a usable QR result. */
internal suspend fun recognizeImage(
    modes: List<ScanMode>,
    load: () -> Bitmap,
    read: (ScanMode, Bitmap) -> String? = { mode, bitmap ->
        when (mode) {
            ScanMode.QR -> LocalScanner.decodeQr(bitmap)
            ScanMode.OCR -> LocalScanner.recognize(bitmap)
        }
    },
    report: suspend (ScanMode, ScanResult) -> Unit,
) {
    if (modes.isEmpty()) return
    coroutineContext.ensureActive()
    val bitmap = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val message = if (e is IOException) "图片已失效或无法读取" else "无法读取图片"
        modes.forEach { report(it, ScanResult.Failure(message)) }
        return
    }
    try {
        for (mode in modes) {
            coroutineContext.ensureActive()
            val result = try {
                val text = read(mode, bitmap)
                if (text.isNullOrBlank()) ScanResult.Empty else ScanResult.Ready(text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ScanResult.Failure("${mode.title}识别失败")
            }
            coroutineContext.ensureActive()
            report(mode, result)
        }
    } finally {
        bitmap.recycle()
    }
}

internal fun emptyScanMessage(modes: Collection<ScanMode>): String = when (modes.singleOrNull()) {
    ScanMode.QR -> "没有找到二维码"
    ScanMode.OCR -> "没有找到文字"
    null -> "没有找到二维码或文字"
}
