package com.leaf.hyperdragshare.codex

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PortalTransferTest {
    private class Token { fun getPkgName() = "sample.app" }
    private class Result(val bundle: Bundle) {
        fun getInjectorToken() = Token()
        fun getParams(key: String) = if (key == "image_pick") mapOf("image_pick_mode" to bundle) else null
    }
    @Test fun synchronousLoadAndRelay() {
        val app = RuntimeEnvironment.getApplication()
        val authority = ImageStagingClient.AUTHORITY
        val delegate = ShareImageProvider()
        delegate.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        val done = CountDownLatch(1)
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                               selectionArgs: Array<out String>?, sortOrder: String?): android.database.Cursor? = null
            override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
                requests.add(method)
                if (method == PortalImageBridge.OFFER) {
                    val bitmap = extras!!.getParcelable(PortalImageBridge.BITMAP, Bitmap::class.java)!!
                    // The in-process Robolectric resolver does not parcel the image for us.
                    val receiver = Bundle().apply {
                        putParcelable(PortalImageBridge.BITMAP, bitmap.copy(Bitmap.Config.ARGB_8888, false))
                    }
                    return delegate.call(method, arg, receiver).also { done.countDown() }
                }
                return delegate.call(method, arg, extras)
            }
        }
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val code = "portal-image"
        val pixels = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 192, 192)
        val frame = Bitmap.createBitmap(
            IntArray(192 * 192) { if (pixels[it % 192, it / 192]) -0x1000000 else -1 },
            192, 192, Bitmap.Config.ARGB_8888,
        )
        val url = "https://example.org/fixture.png"
        val now = SystemClock.uptimeMillis()
        val bounds = Rect(50, 180, 270, 220)
        val owner = Any()
        val data = Result(Bundle().apply {
            putString("imgUrl", url)
            putParcelable("view_rect", bounds)
            putParcelableArray("touch_points", arrayOf(PointF(80f, 202f), null))
        })
        PortalImageBridge.begin(owner, 1L, "sample.app", bounds, PointF(80f, 202f), 10f, now, 2000L, false) { true }
        try {
            PortalContentCaptureSource.duringImage(app, data, now) {
                PortalContentCaptureSource.loaded(url, frame)
            }
            PortalContentCaptureSource.duringImage(app, data, now) {
                PortalContentCaptureSource.accepted(app, Result(data.bundle), now)
                PortalContentCaptureSource.loaded(url, frame)
            }
            assertThrows(IllegalArgumentException::class.java) {
                PortalContentCaptureSource.duringImage(app, data, now) {
                    PortalContentCaptureSource.accepted(app, data, now)
                    PortalContentCaptureSource.loaded(url, frame)
                    throw IllegalArgumentException()
                }
            }
            PortalContentCaptureSource.loaded(url, frame)
            assertEquals(7, PortalContentCaptureSource.duringImage(app, data, now) {
                PortalContentCaptureSource.accepted(app, data, now)
                PortalContentCaptureSource.loaded(url, frame)
                7
            })
            val sent = done.await(6, TimeUnit.SECONDS)
            assertTrue("received calls: $requests", sent)
            assertEquals(listOf(PortalImageBridge.PROBE, PortalImageBridge.REQUEST, PortalImageBridge.OFFER), requests)
            val received = requireNotNull(PortalImageBridge.finish(owner, 1L)?.bitmap)
            assertFalse(frame.isRecycled)
            assertEquals(code, LocalScanner.decodeQr(received))
            received.recycle()
        } finally {
            frame.recycle()
            PortalImageBridge.cancel(owner)
        }
    }
}
