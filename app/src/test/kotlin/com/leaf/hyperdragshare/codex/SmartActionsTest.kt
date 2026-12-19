package com.leaf.hyperdragshare.codex

import android.content.Intent
import android.provider.CalendarContract
import com.leaf.hyperdragshare.codex.SuggestedAction.Kind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class SmartActionsTest {
    private val today = LocalDate.of(2026, 12, 19)
    private fun actions(text: String) = SmartActions.detect(text, today)

    @Test
    fun extractsOnlyTheWebLinkAndTrimsChinesePunctuation() {
        val link = "https://example.org/thing?a=1&b=2"
        val result = actions("分享 $link，点这里")
        assertEquals(listOf(Kind.LINK, Kind.COPY_LINK), result.map { it.kind })
        assertEquals(link, result[0].intent()?.dataString)
        assertEquals(link, result[1].value)
        assertNull(result[1].intent())
        assertEquals(1, actions(link).size)
    }

    @Test
    fun neverOpensLocalFilesOrArbitrarySchemes() {
        for (input in listOf("file:///etc/test", "intent://pkg/abc", "javascript:void(0)", "https://a.example@b.example")) {
            assertFalse(actions(input).any { it.kind == Kind.LINK })
        }
        assertTrue(actions("").isEmpty())
        assertTrue(actions("长".repeat(3000)).isEmpty())
    }

    @Test
    fun phoneOpensDialerOrSmsDraftNeverDials() {
        val result = actions("电话 +86 138-0013-8000")
        assertEquals(listOf(Intent.ACTION_DIAL, Intent.ACTION_SENDTO), result.map { it.intent()?.action })
        assertEquals("+8613800138000", result[0].intent()?.data?.schemeSpecificPart)
        assertFalse(actions("12345678901234567").any { it.kind == Kind.DIAL })
    }

    @Test
    fun recognizesShipmentBeforePhoneLikeDigits() {
        val action = actions("单号 SF13800138000").single()
        assertEquals(Kind.DELIVERY, action.kind)
        assertEquals("SF13800138000", action.value)
        assertEquals(Intent.ACTION_WEB_SEARCH, action.intent()?.action)
    }

    @Test
    fun addressIsEncodedAsOneMapQuery() {
        val result = actions("地址：合肥市蜀山区长江西路123号").single()
        assertEquals(Kind.MAP, result.kind)
        assertEquals("geo", result.intent()?.data?.scheme)
        assertEquals("合肥市蜀山区长江西路123号", result.value)
    }

    @Test
    fun eventCreatesAnEditableCalendarDraftWithExactTime() {
        val action = actions("明天下午3点半 组会").single()
        assertEquals(LocalDateTime.of(2026, 12, 20, 15, 30), action.start)
        val intent = action.intent()!!
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals("组会", intent.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(3_600_000L,
            intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0) -
                intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0))
        assertEquals(LocalDateTime.of(2027, 1, 2, 9, 0), actions("1月2日 09:00").single().start)
    }

    @Test
    fun malformedTimesDoNotGenerateCalendarEntries() {
        for (text in listOf("2026-02-30 08:00", "明天25:00", "今天 08:72", "今天下午15点")) {
            assertFalse(actions(text).any { it.kind == Kind.CALENDAR })
        }
    }

    @Test
    fun offersLocalSuggestionsForEnglishProductsAndOrdinaryText() {
        assertEquals(listOf(Kind.TRANSLATE, Kind.SEARCH), actions("system design").map { it.kind })
        assertEquals(listOf(Kind.SHOP, Kind.SEARCH), actions("RTX 5070 显卡").map { it.kind })
        assertEquals(listOf(Kind.SEARCH), actions("论文选题").map { it.kind })
    }
}
