package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.os.Bundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class ImageRecognitionTest {
    private fun prefs(vararg keys: String) = DragShareSettings.fromBundle(Bundle().apply {
        putStringArrayList("hidden_targets", ArrayList(keys.toList()))
    })

    @Test
    fun oldSingleAndDoubleExclusionsNeverStartTheHiddenEngine() = runBlocking {
        val cases = listOf(
            prefs(DropTools.OCR) to listOf(ScanMode.QR),
            prefs(DropTools.QR) to listOf(ScanMode.OCR),
            prefs(DropTools.OCR, DropTools.QR) to emptyList(),
            prefs(DropTools.RECOGNIZE) to emptyList(),
            prefs() to listOf(ScanMode.QR, ScanMode.OCR),
        )
        for ((settings, expected) in cases) {
            val restored = DragShareSettings.fromBundle(settings.toBundle())
            assertEquals(expected.isNotEmpty(), restored.isTargetVisible(DropTools.RECOGNIZE))
            assertEquals(ScanMode.OCR in expected, restored.isTargetVisible(DropTools.OCR))
            val reads = mutableListOf<ScanMode>()
            var loads = 0
            recognizeImage(ScanMode.enabled(restored), {
                loads++
                bitmap()
            }, { mode, _ -> reads.add(mode); null }) { _, result -> assertEquals(ScanResult.Empty, result) }
            assertEquals(expected, reads)
            assertEquals(if (expected.isEmpty()) 0 else 1, loads)
        }
        assertTrue(ScanMode.enabled(prefs(DropTools.QR), "qr").isEmpty())
        assertEquals(listOf(ScanMode.OCR), ScanMode.enabled(prefs(), "ocr"))
    }

    @Test
    fun togglingAnotherToolDoesNotChangeLegacyPreferences() {
        val hidden = mutableSetOf(DropTools.QR)
        DropTools.setVisible(hidden, DropTools.SHELF, false)
        DropTools.setVisible(hidden, DropTools.SHELF, true)
        assertEquals(setOf(DropTools.QR), hidden)
        DropTools.setVisible(hidden, DropTools.RECOGNIZE, false)
        assertTrue(ScanMode.enabled(prefs(*hidden.toTypedArray())).isEmpty())
        DropTools.setVisible(hidden, DropTools.RECOGNIZE, true)
        assertEquals(ScanMode.entries, ScanMode.enabled(prefs(*hidden.toTypedArray())))
    }

    @Test
    fun qrIsReadyBeforeOcrAndTheSameBitmapIsFreedAfterBoth() = runBlocking {
        val image = bitmap()
        var loads = 0
        val results = mutableMapOf<ScanMode, ScanResult>()
        recognizeImage(ScanMode.entries, { loads++; image }, { mode, source ->
            assertSame(image, source)
            assertFalse(source.isRecycled)
            if (mode == ScanMode.OCR) assertEquals(ScanResult.Ready("code"), results[ScanMode.QR])
            if (mode == ScanMode.QR) "code" else "body"
        }) { mode, result -> results[mode] = result }
        assertEquals(1, loads)
        assertEquals(ScanResult.Ready("body"), results[ScanMode.OCR])
        assertTrue(image.isRecycled)
    }

    @Test
    fun oneEngineFailingDoesNotHideTheOtherResult() = runBlocking {
        for (failed in ScanMode.entries) {
            val image = bitmap()
            val results = mutableMapOf<ScanMode, ScanResult>()
            recognizeImage(ScanMode.entries, { image }, { mode, _ ->
                if (mode == failed) error("engine unavailable")
                "usable"
            }) { mode, result -> results[mode] = result }
            assertTrue(results.getValue(failed) is ScanResult.Failure)
            assertEquals(1, results.values.count { it is ScanResult.Ready })
            assertTrue(image.isRecycled)
        }
    }

    @Test
    fun dismissalDuringAnEngineCallKeepsTheImageAliveOnlyUntilTheReaderReturns() = runBlocking {
        val reading = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val image = bitmap()
        var calls = 0
        var reports = 0
        val work = launch(Dispatchers.Default) {
            recognizeImage(ScanMode.entries, { image }, { _, input ->
                calls++
                reading.countDown()
                check(finish.await(5, TimeUnit.SECONDS))
                assertFalse(input.isRecycled)
                "late"
            }) { _, _ -> reports++ }
        }
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            work.cancel()
            assertFalse(image.isRecycled)
        } finally {
            finish.countDown()
            work.join()
        }
        assertTrue(image.isRecycled)
        assertEquals(1, calls)
        assertEquals(0, reports)
    }

    @Test
    fun cancellingAfterTheFirstResultReleasesTheImageAndSkipsTheSecondEngine() {
        val image = bitmap()
        var calls = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                recognizeImage(ScanMode.entries, { image }, { _, _ -> calls++; "ok" }) { _, _ ->
                    throw CancellationException("dismissed")
                }
            }
        }
        assertTrue(image.isRecycled)
        assertEquals(1, calls)
    }

    @Test
    fun missingFileReportsBothModesWithoutCallingEitherReader() = runBlocking {
        val failed = mutableListOf<ScanMode>()
        recognizeImage(ScanMode.entries, { throw IOException("expired") }, { _, _ -> error("unexpected") }) { mode, result ->
            assertTrue(result is ScanResult.Failure)
            failed.add(mode)
        }
        assertEquals(ScanMode.entries, failed)
        assertEquals("没有找到二维码或文字", emptyScanMessage(failed))
    }

    private fun bitmap() = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
}
