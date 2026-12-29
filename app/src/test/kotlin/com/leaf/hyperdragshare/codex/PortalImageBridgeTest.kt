package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PortalImageBridgeTest {
    private val owner = Any()
    private val now = SystemClock.uptimeMillis()
    private val bounds = Rect(20, 80, 300, 120)
    private val settings = DragShareSettings.defaults()
    private val picture = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
    private val image = Bundle().apply {
        putParcelableArray("touch_points", arrayOf(PointF(50f, 102f), null))
        putParcelable("view_rect", bounds)
        putParcelable("viewBitmap", picture)
    }

    private class Token {
        fun getPkgName() = "source.app"
    }

    private class Result(val image: Bundle?, val text: Bundle? = null) {
        fun getInjectorToken() = Token()
        fun getParams(key: String): Map<String, Bundle>? = when (key) {
            "image_pick" -> image?.let { mapOf("image_pick_mode" to it) }
            "text_pick" -> text?.let { mapOf("pick_mode" to it) }
            else -> null
        }
    }

    private fun open() = PortalImageBridge.begin(
        owner, 1L, "source.app", bounds, PointF(50f, 100f), 10f, now, 2_000L, false,
    ) { true }

    @Test
    fun verifiedAttachmentAcceptsEitherExactRectButNeverTheRestOfTheMessage() {
        val row = Rect(10, 65, 370, 145)
        val data = PortalContentCaptureSource.pick(Result(image), now, true)!!.metadata
        for (hit in listOf(bounds, row)) {
            val mutable = Rect(row)
            PortalImageBridge.begin(
                owner, 1L, "source.app", bounds, PointF(50f, 100f), 10f, now, 2_000L, false, mutable,
            ) { true }
            mutable.set(0, 0, 1080, 470)
            data.putParcelable("bounds", mutable)
            assertNull(PortalImageBridge.request(settings, data))
            data.putParcelable("bounds", hit)
            data.putParcelable("point", PointF(150f, 100f))
            assertNull(PortalImageBridge.request(settings, data))
            data.putParcelable("point", PointF(50f, 100f))
            assertNotNull(PortalImageBridge.request(settings, data))
        }
    }

    @Test
    fun debugDistinguishesSilenceProbeRejectionTextAndMatchedRequestWithoutPixels() {
        val debug = DragShareSettings.fromBundle(settings.toBundle().apply {
            putInt("log_level", DragShareSettings.LOG_LEVEL_DEBUG)
        })
        val data = PortalContentCaptureSource.pick(Result(image), now, true)!!.metadata
        fun result() = PortalImageBridge.finish(owner, 1L)!!.issue
        open()
        assertEquals(HoldLog.Step.PORTAL_NONE, result())
        PortalImageBridge.begin(
            owner, 1L, "source.app", bounds, PointF(50f, 100f), 10f, now, 2_000L, false,
        ) { false }
        assertFalse(PortalImageBridge.waiting(debug))
        assertEquals(HoldLog.Step.PORTAL_REJECTED, result())
        open()
        assertTrue(PortalImageBridge.waiting(debug))
        assertEquals(HoldLog.Step.PORTAL_UNSUPPORTED, result())
        open()
        assertNull(PortalImageBridge.request(debug, Bundle(data).apply { putString("source", "other") }))
        assertEquals(HoldLog.Step.PORTAL_MISMATCH, result())
        open()
        assertNull(PortalImageBridge.request(debug, Bundle(data).apply { putBoolean("image", false) }))
        assertEquals(HoldLog.Step.PORTAL_TEXT, result())
        open()
        assertNotNull(PortalImageBridge.request(debug, data))
        assertEquals(HoldLog.Step.PORTAL_PENDING, result())
    }

    @After
    fun clean() {
        PortalImageBridge.cancel(owner)
        if (!picture.isRecycled) picture.recycle()
    }

    @Test
    fun readsCurrentResultWithoutSendingTheBitmapOrFilenameInTheInitialRequest() {
        val text = Bundle(image).apply {
            remove("viewBitmap")
            putString("viewContent", "file.png")
        }
        val pick = PortalContentCaptureSource.pick(Result(image, text), now, true)!!
        assertSame(picture, pick.bitmap)
        assertEquals(setOf("source", "observed", "point", "bounds", "image"), pick.metadata.keySet())
        open()
        val token = PortalImageBridge.request(settings, pick.metadata)
        assertNotNull(token)
        assertTrue(PortalImageBridge.offer(settings, token, picture))
        assertNull(PortalImageBridge.request(settings, pick.metadata))
        assertFalse(PortalImageBridge.offer(settings, token, picture))
        assertNull(PortalImageBridge.finish(Any(), 1))
        assertSame(picture, PortalImageBridge.finish(owner, 1)?.bitmap)
        assertNull(PortalImageBridge.finish(owner, 1))
    }

    @Test
    fun filenameIsOnlyDiagnosticAndNeitherTextNorUrlIsAnImage() {
        val text = Bundle(image).apply {
            remove("viewBitmap")
            putString("viewContent", "file.png")
        }
        assertNull(PortalContentCaptureSource.pick(Result(null, text), now, false))
        val pick = PortalContentCaptureSource.pick(Result(null, text), now, true)!!
        assertNull(pick.bitmap)
        assertFalse(pick.metadata.getBoolean("image"))
        open()
        assertNull(PortalImageBridge.request(settings, pick.metadata))
        assertNull(PortalImageBridge.finish(owner, 1)?.bitmap)
        text.putString("viewContent", "plain text")
        assertNull(PortalContentCaptureSource.pick(Result(null, text), now, true))
        image.remove("viewBitmap")
        image.putString("imgUrl", "https://example.org/test.png")
        assertNull(PortalContentCaptureSource.pick(Result(image), now, true)?.bitmap)
    }

    @Test
    fun webImageRequiresTheSameUrlAndATangibleResult() {
        val url = "http://example.org/image.png"
        image.remove("viewBitmap")
        image.putString("imgUrl", "//example.org/image.png")
        val result = Result(image)
        assertNull(PortalContentCaptureSource.pick(result, now, false, "http://example.org/another.png", picture))
        assertNull(PortalContentCaptureSource.pick(result, now, false, url, null))
        val pick = PortalContentCaptureSource.pick(result, now, false, url, picture)!!
        assertSame(picture, pick.bitmap)
        assertEquals(now, pick.metadata.getLong("observed"))
        assertEquals(setOf("source", "observed", "point", "bounds", "image"), pick.metadata.keySet())
    }

    @Test
    fun iconsAndPicksWithoutAPreciseHitCannotBecomeAttachments() {
        image.putParcelable("viewBitmap", Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888))
        assertNull(PortalContentCaptureSource.pick(Result(image), now, true)?.bitmap)
        image.putParcelable("viewBitmap", picture)
        image.remove("view_rect")
        assertNull(PortalContentCaptureSource.pick(Result(image), now, true))
        image.putParcelable("view_rect", bounds)
        image.remove("touch_points")
        assertNull(PortalContentCaptureSource.pick(Result(image), now, true))
    }

    @Test
    fun mismatchesStaleCallbacksAndInactiveRulesNeverRequestPixels() {
        val data = PortalContentCaptureSource.pick(Result(image), now, true)!!.metadata
        assertFalse(PortalImageBridge.waiting(settings))
        assertNull(PortalImageBridge.request(settings, data))
        open()
        assertTrue(PortalImageBridge.waiting(settings))
        fun rejected(change: Bundle.() -> Unit) =
            assertNull(PortalImageBridge.request(settings, Bundle(data).apply(change)))
        rejected { putLong("observed", now - 1) }
        rejected { putLong("observed", now + 5) }
        rejected { putString("source", "another.app") }
        rejected { putParcelable("point", PointF(Float.NaN, 100f)) }
        rejected { putParcelable("point", PointF(150f, 100f)) }
        rejected { putParcelable("bounds", Rect(0, 0, 1080, 2400)) }
        rejected { putParcelable("bounds", Rect(20, 120, 300, 160)) }
        val blocked = DragShareSettings.fromBundle(Bundle().apply { putString("app_rules", "source.app=TEXT") })
        assertFalse(PortalImageBridge.waiting(blocked))
        assertNull(PortalImageBridge.request(blocked, data))
        val token = PortalImageBridge.request(settings, data)
        assertNotNull(token)
        assertFalse(PortalImageBridge.offer(blocked, token, picture))
        assertNull(PortalImageBridge.finish(owner, 1)?.bitmap)
    }

    @Test
    fun expiredOrRetiredOwnerCannotAffectANewHoldAtTheSamePoint() {
        val data = PortalContentCaptureSource.pick(Result(image), now, true)!!.metadata
        open()
        val old = PortalImageBridge.request(settings, data)!!
        open()
        PortalImageBridge.cancel(Any())
        assertFalse(PortalImageBridge.offer(settings, old, picture))
        val token = PortalImageBridge.request(settings, data)!!
        SystemClock.sleep(2_100)
        assertFalse(PortalImageBridge.offer(settings, token, picture))
        assertNull(PortalImageBridge.finish(owner, 1)?.bitmap)
    }
}
