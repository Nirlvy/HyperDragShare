package com.leaf.hyperdragshare.codex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ScanWebLinkTest {
    @Test
    fun allowsHttpAndHttpsWithAnExplicitHost() {
        assertEquals("https://example.org/测试?q=1", scanWebLink(" HTTPS://example.org/测试?q=1 ").toString())
        assertEquals("http://example.org:8080/", scanWebLink("http://example.org:8080/").toString())
    }

    @Test
    fun recognizedTextOffersOneSpecificActionButQrCodesDoNotGetReinterpreted() {
        val phone = "13800138000"
        assertEquals(SuggestedAction.Kind.DIAL, scanAction(ScanMode.OCR, phone, true)?.kind)
        assertNull(scanAction(ScanMode.OCR, phone, false))
        assertNull(scanAction(ScanMode.QR, phone, true))
        assertNull(scanAction(ScanMode.QR, "WIFI:T:WPA;S:demo;;", true))
        assertNull(scanAction(ScanMode.OCR, "普通说明文字", true))
        assertEquals(SuggestedAction.Kind.LINK, scanAction(ScanMode.QR, "https://example.org/", false)?.kind)
        assertNull(scanAction(ScanMode.OCR, "说明 https://example.org/", true))
        assertNull(scanAction(ScanMode.OCR, "https://example.org/", false))
    }

    @Test
    fun rejectsOtherSchemesAndMalformedWebAddresses() {
        val rejected = listOf(
            "intent://example.org/#Intent;scheme=https;end",
            "javascript:alert(1)",
            "mailto:hello@example.org",
            "file:///sdcard/example.txt",
            "https:///missing-host",
            "https://:443",
            "https:example.org",
            "https://name@example.org/path",
            "https://exa mple.org",
            "url: https://example.org",
            "",
        )
        rejected.forEach { value -> assertNull(value, scanWebLink(value)) }
    }
}
