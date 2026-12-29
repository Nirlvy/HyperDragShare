package com.leaf.hyperdragshare.codex

import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.provider.CalendarContract
import com.leaf.hyperdragshare.codex.SuggestedAction.Kind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class SmartActionsTest {
    private val today = LocalDate.of(2026, 12, 19)
    private fun actions(text: String) = SmartActions.detect(text, today)

    private fun provide(action: String, scheme: String? = null) {
        val pm = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        val component = ComponentName("test.recipient", "test.recipient.Main")
        pm.addActivityIfNotPresent(component).exported = true
        pm.addIntentFilterForActivity(component, IntentFilter(action).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            if (scheme != null) addDataScheme(scheme)
            if (scheme == "https") addCategory(Intent.CATEGORY_BROWSABLE)
        })
    }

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

    @Test
    fun rejectsInvalidAuthoritiesWithoutOpeningAPartialDomain() {
        for (value in listOf("https://example.org:99999", "https://example.org:abc/a",
            "https://example.org:90@other.org", "https://example.org%40other.org")) {
            assertFalse(value, actions(value).any { it.kind == Kind.LINK || it.kind == Kind.COPY_LINK })
        }
        val valid = actions("详情（HTTPS://example.org/a_(b)），请查看").first().intent()!!
        assertEquals("https://example.org/a_(b)", valid.dataString)
        assertTrue(valid.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test
    fun deliveryQueryUsesOnlyTheTrackingCodeAndDoesNotTruncateLongNumbers() {
        for ((value, code) in listOf("物流单号：13800138000" to "13800138000",
            "包裹 JT123456789012 已签收" to "JT123456789012",
            "国际邮件 EA123456789CN" to "EA123456789CN", "顺丰 123456789012" to "123456789012")) {
            val action = actions(value).single()
            assertEquals(Kind.DELIVERY, action.kind)
            assertEquals("快递查询 " + code, action.intent()?.getStringExtra(SearchManager.QUERY))
        }
        for (value in listOf("快递 abcdefghij", "订单号：123456789012", "运单号：" + "1".repeat(25))) {
            assertFalse(value, actions(value).any { it.kind == Kind.DELIVERY })
        }
    }

    @Test
    fun typicalLandlinesOnlyOfferADialerAndMapQueriesDropUnrelatedLines() {
        for (number in listOf("010-12345678", "0571 87654321", "400-123-4567")) {
            val action = actions("请联系 " + number).single()
            assertEquals(Kind.DIAL, action.kind)
            assertEquals(number.filter(Char::isDigit), action.intent()?.data?.schemeSpecificPart)
        }
        val map = actions("集合地址: 北京市海淀区中关村大街1号\n备注 单独发送").single()
        assertEquals(Kind.MAP, map.kind)
        assertEquals("北京市海淀区中关村大街1号", map.value)
    }

    @Test
    fun distinguishesThisWeekFromNextAndSupportsChineseHours() {
        assertEquals(LocalDateTime.of(2026, 12, 21, 14, 30), actions("下周一下午两点半 例会").single().start)
        assertEquals(LocalDateTime.of(2026, 12, 20, 11, 0), actions("星期天中午十一点").single().start)
        assertEquals(LocalDateTime.of(2026, 12, 27, 19, 0), actions("下星期天 19:00").single().start)
        for (text in listOf("明天 8:001", "2027年2月30日 19:00", "本周二 28点")) {
            assertFalse(text, actions(text).any { it.kind == Kind.CALENDAR })
        }
    }

    @Test
    fun foreignPhrasesStillOfferSearchAndTranslateOnlyTheirOwnText() {
        for (text in listOf("¿Cómo estás?", "こんにちは、世界", "Привет мир", "안녕하세요")) {
            val matches = actions(text)
            assertEquals(listOf(Kind.TRANSLATE, Kind.SEARCH), matches.map { it.kind })
            assertEquals(text, matches.first().intent()?.getStringExtra(Intent.EXTRA_TEXT))
        }
        assertFalse(actions("中文测试").any { it.kind == Kind.TRANSLATE })
    }

    @Test
    fun selectionSuggestionsHonorVisibilityHandlersAndExplicitActivation() {
        val app = RuntimeEnvironment.getApplication()
        val input = "13800138000"
        val dial = actions(input).first()
        val settings = DragShareSettings.defaults()
        assertTrue(QuickMenu.textActions(app, settings, input).isEmpty())
        provide(Intent.ACTION_DIAL, "tel")
        val choice = QuickMenu.textActions(app, settings, input, includeSearch = false).single()
        assertEquals(Kind.DIAL, choice.suggestion?.kind)
        val hidden = DragShareSettings.fromBundle(Bundle().apply {
            putStringArrayList("hidden_targets", arrayListOf(dial.key))
        })
        assertTrue(QuickMenu.textActions(app, hidden, input).isEmpty())
        provide(Intent.ACTION_WEB_SEARCH)
        assertTrue(QuickMenu.textActions(app, settings, "普通文字", includeSearch = false).isEmpty())
        assertEquals(Kind.SEARCH, QuickMenu.textActions(app, settings, "普通文字").single().suggestion?.kind)
        assertNull(shadowOf(app).nextStartedActivity)
        val payload = CapturedContent.text(input, null, null)!!
        assertTrue(PickerTargets.choose(app, payload, null, choice))
        assertEquals("tel:" + input, shadowOf(app).nextStartedActivity.dataString)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun customRulesNeedAnAvailableBrowserButDoNotDependOnTheBuiltInSwitch() {
        val app = RuntimeEnvironment.getApplication()
        val input = "13800138000"
        val rules = (1..3).map {
            CustomActions.Rule(java.util.UUID(0, it.toLong()).toString(), "查询 $it", "138", "https://example.org/?q={text}")
        }
        val encoded = CustomActions.encode(rules)
        val prefs = DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("suggestions", false)
            putString("custom_actions", encoded)
            putStringArrayList("hidden_targets", arrayListOf(rules.first().key))
        })
        provide(Intent.ACTION_DIAL, "tel")
        assertTrue(QuickMenu.textActions(app, prefs, input).isEmpty())
        provide(Intent.ACTION_VIEW, "https")
        val choices = QuickMenu.textActions(app, prefs, input, includeSearch = false)
        assertEquals(rules.drop(1).map { it.key }, choices.map { it.key() })
        assertNull(shadowOf(app).nextStartedActivity)
        prefs.saveLocal(app)
        CustomActions.save(app, rules)
        assertTrue(PickerTargets.choose(app, CapturedContent.text(input, null, null)!!, null, choices.last()))
        assertEquals(input, shadowOf(app).nextStartedActivity.data?.getQueryParameter("q"))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
