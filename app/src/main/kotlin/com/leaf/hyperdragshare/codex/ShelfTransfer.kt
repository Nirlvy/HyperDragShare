package com.leaf.hyperdragshare.codex

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.PersistableBundle
import android.view.View
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/** System drag-and-drop is restricted to the visible shelf. No global touch listener is involved. */
internal object ShelfTransfer {
    sealed interface Drop {
        data class Text(val value: String) : Drop
        data class Image(val uri: Uri) : Drop
    }

    fun allowed(prefs: DragShareSettings, image: Boolean): Boolean =
        !prefs.isPaused() && prefs.isSharingEnabled(image)

    fun accepts(description: ClipDescription?, localState: Any?, prefs: DragShareSettings): Boolean =
        localState !== this && description != null &&
            ((description.hasMimeType("image/*") && allowed(prefs, true)) ||
                (description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && allowed(prefs, false)))

    /** Never coerce a URI, HTML or embedded intent into plain text or use a filename as image data. */
    fun parse(clip: ClipData?, localState: Any?, prefs: DragShareSettings): Drop? {
        if (clip == null || clip.itemCount != 1 || !accepts(clip.description, localState, prefs)) return null
        val item = clip.getItemAt(0)
        if (item.intent != null) return null
        val uri = item.uri
        if (uri != null) {
            if (!allowed(prefs, true) || !clip.description.hasMimeType("image/*") ||
                !IncomingImage.externalContent(uri) || !item.text.isNullOrEmpty() || item.htmlText != null
            ) return null
            return Drop.Image(uri)
        }
        if (!allowed(prefs, false) || !clip.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            clip.description.hasMimeType("image/*") || item.htmlText != null
        ) return null
        val text = item.text ?: return null
        if (text.length > ShelfStore.MAX_TEXT_BYTES || text.isBlank()) return null
        val plain = text.toString()
        return Drop.Text(plain).takeIf { plain.toByteArray(Charsets.UTF_8).size <= ShelfStore.MAX_TEXT_BYTES }
    }

    /** A drag only exposes a fresh staged URI, never the shelf's persistent file or a public copy. */
    fun outgoing(text: String?, staged: Uri?): ClipData {
        require((text == null) xor (staged == null))
        if (text != null) {
            require(text.isNotBlank())
            return ClipData.newPlainText("暂存文字", text).apply {
                description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
        }
        require(shelfImageSuffix(requireNotNull(staged)) == ShareUriToken.PNG_SUFFIX)
        return ClipData("暂存图片", arrayOf("image/png"), ClipData.Item(staged))
    }

    fun flags(image: Boolean): Int = if (image) {
        View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
    } else View.DRAG_FLAG_GLOBAL

    /** Called on the shelf worker only after a real drop and a verified temporary read grant. */
    fun save(app: Context, store: ShelfStore, drop: Drop): List<ShelfItem> {
        val id = UUID.randomUUID().toString()
        if (drop is Drop.Text) return store.saveText(id, drop.value)
        val uri = (drop as Drop.Image).uri
        if (!IncomingImage.readable(app, uri)) throw IOException("No read grant")
        val bytes = LocalScanner.readSharedBytes(app.contentResolver, uri)
        // Decode before committing to reject a corrupt stream or a provider reporting a false MIME.
        val bitmap = LocalScanner.decodeSharedBytes(bytes)
        try {
            val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, header)
            val suffix = when (header.outMimeType) {
                "image/png" -> ShareUriToken.PNG_SUFFIX
                "image/jpeg" -> ShareUriToken.JPEG_SUFFIX
                else -> null
            }
            if (suffix != null) return store.saveImage(id, suffix) { ByteArrayInputStream(bytes) }
            val file = File.createTempFile("shelf-import-", ".png", app.cacheDir)
            try {
                file.outputStream().use { BitmapEncoder.writePng(bitmap, it) }
                return store.saveImage(id, ShareUriToken.PNG_SUFFIX) { file.inputStream() }
            } finally {
                file.delete()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
