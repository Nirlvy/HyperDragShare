package com.leaf.hyperdragshare.codex

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedImageStreamTest {
    private val app = RuntimeEnvironment.getApplication()
    private val uri = Uri.parse("content://test.attachment/one")
    private val file = File(app.cacheDir, "source")
    private var reported = AssetFileDescriptor.UNKNOWN_LENGTH
    private var type = "image/png"
    private var reads = 0

    private fun register() {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = type
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
                assertEquals("r", mode)
                reads++
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                return object : AssetFileDescriptor(fd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH) {
                    override fun getLength() = reported
                }
            }
        }
        provider.attachInfo(app, ProviderInfo().apply { authority = "test.attachment" })
        ShadowContentResolver.registerProviderInternal("test.attachment", provider)
    }

    @Test
    fun shelfImportsOnlyTheGrantedSingleImageAndPreservesItsPng() {
        register()
        val store = ShelfWork.store(app)
        val drop = ShelfTransfer.Drop.Image(uri)
        var granted = false
        val host = object : ContextWrapper(app) {
            override fun checkUriPermission(target: Uri, pid: Int, uid: Int, flags: Int): Int =
                if (granted && target == uri && flags == android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        assertThrows(IOException::class.java) { ShelfTransfer.save(host, store, drop) }
        assertEquals(0, reads)
        granted = true
        file.writeText("not image bytes")
        assertThrows(IOException::class.java) { ShelfTransfer.save(host, store, drop) }
        assertTrue(store.list().isEmpty())
        val bitmap = Bitmap.createBitmap(150, 110, Bitmap.Config.ARGB_8888)
        file.outputStream().use { BitmapEncoder.writePng(bitmap, it) }
        bitmap.recycle()
        val item = ShelfTransfer.save(host, store, drop).single()
        assertArrayEquals(file.readBytes(), store.imageFile(item).readBytes())
        assertEquals(2, reads)
    }

    @Test
    fun readsOneGrantedStreamEvenWhenTheSenderDoesNotKnowItsLength() {
        val code = "sample-local-qr"
        val pixels = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 192, 192)
        val bmp = Bitmap.createBitmap(IntArray(192 * 192) { if (pixels[it % 192, it / 192]) -0x1000000 else -1 },
            192, 192, Bitmap.Config.ARGB_8888)
        file.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bmp.recycle()
        register()
        for (size in listOf(AssetFileDescriptor.UNKNOWN_LENGTH, file.length())) {
            reported = size
            val decoded = LocalScanner.loadImage(app.contentResolver, uri)
            assertEquals(code, LocalScanner.decodeQr(decoded))
            decoded.recycle()
        }
        assertEquals(2, reads)
    }

    @Test
    fun rejectsOversizeEmptyOrNonImageFilesWithoutReopening() {
        register()
        file.writeBytes(byteArrayOf())
        type = "text/plain"
        assertThrows(IllegalArgumentException::class.java) { LocalScanner.loadImage(app.contentResolver, uri) }
        assertEquals(0, reads)
        type = "image/png"
        for (size in listOf(0L, ShelfStore.MAX_IMAGE_BYTES + 1, AssetFileDescriptor.UNKNOWN_LENGTH)) {
            reported = size
            assertThrows(IOException::class.java) { LocalScanner.loadImage(app.contentResolver, uri) }
        }
        assertEquals(3, reads)
    }
}
