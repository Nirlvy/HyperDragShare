package com.leaf.hyperdragshare.codex

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.util.UUID

internal object CustomActions {
    const val PREFIX = "custom:"
    const val MAX_RULES = 6
    const val MAX_VISIBLE = 2
    const val MAX_NAME = 14
    const val MAX_KEYWORD = 120
    const val MAX_TEMPLATE = 1024
    const val PLACEHOLDER = "{text}"
    private const val MAX_TEXT = 2048
    private const val MAX_ENCODED = 16_384
    private const val PREFS = "drag_share_custom_actions"
    private const val RULES = "rules"
    private val invalidLabelChars = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")

    data class Rule(
        val id: String,
        val name: String,
        val keyword: String,
        val template: String,
        val enabled: Boolean = true,
    ) {
        val key: String get() = PREFIX + id
    }

    enum class InvalidField { NAME, KEYWORD, TEMPLATE }

    fun invalidField(name: String, keyword: String, template: String): InvalidField? = when {
        name.isBlank() || name.codePointCount(0, name.length) > MAX_NAME ||
            invalidLabelChars.containsMatchIn(name) -> InvalidField.NAME
        keyword.length > MAX_KEYWORD || invalidLabelChars.containsMatchIn(keyword) -> InvalidField.KEYWORD
        !isValidTemplate(template) -> InvalidField.TEMPLATE
        else -> null
    }

    fun encoded(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(RULES, "").orEmpty()

    fun save(context: Context, rules: List<Rule>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(RULES, encode(rules)) }
        context.contentResolver.notifyChange(DragShareSettings.settingsUri(), null)
    }

    fun encode(rules: List<Rule>): String {
        if (rules.isEmpty()) return ""
        return JSONArray().apply {
            rules.take(MAX_RULES).forEach { rule ->
                put(JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("keyword", rule.keyword)
                    put("template", rule.template)
                    put("enabled", rule.enabled)
                })
            }
        }.toString()
    }

    fun decode(encoded: String): List<Rule> {
        if (encoded.isBlank() || encoded.length > MAX_ENCODED) return emptyList()
        val array = runCatching { JSONArray(encoded) }.getOrNull() ?: return emptyList()
        return buildList {
            val seen = mutableSetOf<String>()
            for (index in 0 until minOf(array.length(), MAX_RULES)) {
                val json = array.optJSONObject(index) ?: continue
                val id = json.opt("id") as? String ?: continue
                if (id.length != 36 || runCatching { UUID.fromString(id).toString() }.getOrNull() != id) continue
                val name = (json.opt("name") as? String)?.trim() ?: continue
                val keyword = (json.opt("keyword") as? String)?.trim() ?: continue
                val template = (json.opt("template") as? String)?.trim() ?: continue
                val enabled = json.opt("enabled") as? Boolean ?: continue
                if (invalidField(name, keyword, template) == null && seen.add(id)) {
                    add(Rule(id, name, keyword, template, enabled))
                }
            }
        }
    }

    fun targets(
        context: Context,
        encoded: String,
        text: String,
        available: (Rule) -> Boolean = { true },
    ): List<ShareTarget> {
        val rules = matchingRules(encoded, text).filter(available).take(MAX_VISIBLE).toList()
        if (rules.isEmpty()) return emptyList()
        val badge = ActionIcon.CUSTOM.drawable(context)
        return rules.map { rule ->
            ShareTarget.action(rule.key, rule.name, badge.constantState?.newDrawable(context.resources) ?: badge)
        }
    }

    fun intent(rule: Rule, text: String): Intent? {
        val value = URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20").replace("*", "%2A")
        val uri = parseUri(rule.template.replace(PLACEHOLDER, value)) ?: return null
        return Intent(Intent.ACTION_VIEW, uri.toASCIIString().toUri().normalizeScheme())
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun launch(context: Context, encoded: String, key: String, text: String): Boolean {
        val rule = matchingRules(encoded, text).firstOrNull { it.key == key } ?: return false
        val intent = intent(rule, text) ?: return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun matchingRules(encoded: String, text: String): Sequence<Rule> {
        if (text.length > MAX_TEXT || text.isBlank()) return emptySequence()
        return decode(encoded).asSequence()
            .filter { it.enabled && text.contains(it.keyword, ignoreCase = true) }
    }

    private fun isValidTemplate(template: String): Boolean {
        if (template.length > MAX_TEMPLATE) return false
        val placeholder = template.indexOf(PLACEHOLDER)
        if (placeholder < 0 || template.indexOf(PLACEHOLDER, placeholder + PLACEHOLDER.length) >= 0) return false
        val query = template.indexOf('?')
        val fragment = template.indexOf('#').let { if (it < 0) template.length else it }
        if (query < 0 || placeholder !in (query + 1) until fragment) return false
        val param = maxOf(query, template.lastIndexOf('&', placeholder), template.lastIndexOf(';', placeholder)) + 1
        val equals = template.indexOf('=', param)
        if (equals !in (param + 1) until placeholder) return false
        return parseUri(template.replace(PLACEHOLDER, "search")) != null
    }

    private fun parseUri(value: String): URI? {
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return null
        }
        return uri.takeIf {
            it.scheme.equals("https", ignoreCase = true) && it.host != null && it.userInfo == null &&
                (it.port == -1 || it.port in 1..65535)
        }
    }
}
