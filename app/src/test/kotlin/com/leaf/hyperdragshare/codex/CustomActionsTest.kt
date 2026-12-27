package com.leaf.hyperdragshare.codex

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class CustomActionsTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun rulesAreEmptyByDefaultAndPersistEditsActivationAndRemoval() {
        assertTrue(CustomActions.encoded(context).isEmpty())
        val first = rule(1, "词")
        val second = rule(2, enabled = false)
        CustomActions.save(context, listOf(first, second))
        assertEquals(listOf(first, second), CustomActions.decode(CustomActions.encoded(context)))

        val edited = first.copy(name = "B站搜索", keyword = "产品", enabled = false)
        CustomActions.save(context, listOf(edited))
        assertEquals(listOf(edited), CustomActions.decode(CustomActions.encoded(context)))
        assertTrue(CustomActions.targets(context, CustomActions.encoded(context), "产品链接").isEmpty())
        CustomActions.save(context, emptyList())
        assertTrue(CustomActions.encoded(context).isEmpty())
    }

    @Test
    fun matchingIsLocalBoundedAndUsesStableKeys() {
        val matching = rule(3, "交互 AND UI")
        val catchAll = rule(4, "")
        val rules = listOf(rule(1, "UX"), rule(2, "ui", enabled = false), matching, catchAll, rule(5))
        val text = "关于交互 and ui 的想法"
        val encoded = CustomActions.encode(rules)
        val targets = CustomActions.targets(context, encoded, text)
        assertEquals(listOf(matching.key, catchAll.key), targets.map { it.key() })
        assertEquals(listOf(matching.name, catchAll.name), targets.map { it.label })
        for (target in targets) {
            assertNotNull(target.icon)
            assertTrue(target.isBuiltIn())
            assertNull(target.component)
            assertFalse(target.key().orEmpty().contains(text))
        }
        assertTrue(CustomActions.targets(context, encoded, "  ").isEmpty())
        assertTrue(CustomActions.targets(context, encoded, "长".repeat(3000)).isEmpty())
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun matchingRejectsInvalidAndDuplicateRecordsAndCapsStorage() {
        val good = rule(1)
        val badTemplate = rule(2).copy(template = "content://example.org?q={text}")
        val badId = rule(3).copy(id = "dragged text")
        val other = rule(4)
        val encoded = CustomActions.encode(listOf(good, good.copy(name = "重复"), badTemplate, badId, other))
        assertEquals(listOf(good, other), CustomActions.decode(encoded))
        assertTrue(CustomActions.decode("not JSON").isEmpty())
        val rules = (1..CustomActions.MAX_RULES + 2).map { rule(it) }
        assertEquals(rules.take(CustomActions.MAX_RULES), CustomActions.decode(CustomActions.encode(rules)))
    }

    @Test
    fun templateRequiresOnePlaceholderInAnHttpsQueryValue() {
        val rejected = listOf(
            "http://example.org/?q={text}",
            "javascript:search?q={text}",
            "intent://example.org/?q={text}",
            "https://user@example.org/?q={text}",
            "https://example.org:99999/?q={text}",
            "https://{text}.example.org/?q=search",
            "https://example.org/{text}?q=search",
            "https://example.org/?{text}=search",
            "https://example.org/?={text}",
            "https://example.org/?term=hello&{text}",
            "https://example.org/?term=hello;{text}",
            "https://example.org/?q=search#{text}",
            "https://example.org/#section?q={text}",
            "https://example.org/?q={text}&p={text}",
            "https://example.org/?q=%7Btext%7D",
        )
        rejected.forEach { template ->
            assertEquals(template, CustomActions.InvalidField.TEMPLATE, CustomActions.invalidField("搜", "", template))
        }
        assertNull(CustomActions.invalidField("B站搜索", "", "https://search.bilibili.com/all?keyword={text}"))
        assertNull(CustomActions.invalidField("搜索", "", "HTTPS://example.org/search?x=1&q=prefix-{text}&y=2#result"))
    }

    @Test
    fun selectedActionLaunchesOneBrowsableHttpsIntentWithEncodedText() {
        val rule = rule(1, "测试").copy(template = "HTTPS://example.org/search?lang=zh&q={text}&page=1#result")
        val encoded = CustomActions.encode(listOf(rule))
        val text = "测试/ A+B &user=other#fragment?%\n"
        assertFalse(CustomActions.launch(context, encoded, rule.key, "关键词不匹配"))
        assertFalse(CustomActions.launch(context, encoded, rule(2).key, text))
        assertNull(shadowOf(context).nextStartedActivity)

        assertTrue(CustomActions.launch(context, encoded, rule.key, text))
        val intent = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val uri = requireNotNull(intent.data)
        assertEquals("https", uri.scheme)
        assertEquals("example.org", uri.host)
        assertEquals("/search", uri.path)
        assertEquals("result", uri.fragment)
        assertEquals(setOf("q", "lang", "page"), uri.queryParameterNames)
        assertEquals(text, uri.getQueryParameter("q"))
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun missingActivityReportsFailure() {
        val unavailable = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) = throw ActivityNotFoundException()
        }
        val rule = rule(1)
        assertFalse(CustomActions.launch(unavailable, CustomActions.encode(listOf(rule)), rule.key, "查询"))
    }

    private fun rule(index: Int, keyword: String = "", enabled: Boolean = true) = CustomActions.Rule(
        UUID(0, index.toLong()).toString(),
        "搜索 $index",
        keyword,
        "https://example.org/search?q={text}",
        enabled,
    )
}
