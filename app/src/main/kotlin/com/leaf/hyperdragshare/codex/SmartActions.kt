package com.leaf.hyperdragshare.codex

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.net.toUri
import java.net.URI
import java.net.URISyntaxException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Suggestions are computed on the device. Never resolve a URL or launch an app during recognition. */
internal data class SuggestedAction(
    val kind: Kind,
    val value: String,
    val start: LocalDateTime? = null,
) {
    enum class Kind(val label: String, val icon: ActionIcon) {
        LINK("打开链接", ActionIcon.LINK), COPY_LINK("提取链接", ActionIcon.COPY_LINK),
        DIAL("拨号", ActionIcon.DIAL), MESSAGE("短信", ActionIcon.MESSAGE),
        MAP("地图", ActionIcon.MAP), CALENDAR("建日程", ActionIcon.CALENDAR),
        DELIVERY("查快递", ActionIcon.DELIVERY), TRANSLATE("翻译", ActionIcon.TRANSLATE),
        SEARCH("搜索", ActionIcon.SEARCH), SHOP("搜商品", ActionIcon.SHOP),
    }

    val key get() = "builtin:" + kind.name

    fun intent(): Intent? = when (kind) {
        Kind.COPY_LINK -> null
        Kind.LINK -> Intent(Intent.ACTION_VIEW, value.toUri().normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)
        Kind.DIAL -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", value, null))
        Kind.MESSAGE -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", value, null))
        Kind.MAP -> Intent(Intent.ACTION_VIEW, ("geo:0,0?q=" + Uri.encode(value)).toUri())
        Kind.CALENDAR -> {
            val millis = requireNotNull(start).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, millis)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, millis + 3_600_000L)
                .putExtra(CalendarContract.Events.TITLE, value)
        }
        Kind.TRANSLATE -> Intent(Intent.ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, value)
        Kind.DELIVERY, Kind.SEARCH, Kind.SHOP -> Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra(SearchManager.QUERY, when (kind) {
                Kind.DELIVERY -> "快递查询 $value"
                Kind.SHOP -> "$value 价格"
                else -> value
            })
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Local package lookup only. No external activity is started by discovery. */
internal fun Intent.hasHandler(context: Context): Boolean = try {
    val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
    context.packageManager.queryIntentActivities(this, flags).any { TargetAvailability.allows(context, it.activityInfo) }
} catch (_: RuntimeException) {
    false
}

/** Validate the entire candidate, including any authority suffix, before offering an external action. */
internal fun scanWebLink(value: String): Uri? {
    val text = value.trim()
    val parsed = try {
        URI(text)
    } catch (_: URISyntaxException) {
        return null
    }
    if (!parsed.scheme.equals("http", true) && !parsed.scheme.equals("https", true)) return null
    if (parsed.host.isNullOrBlank() || parsed.rawUserInfo != null || parsed.rawAuthority.endsWith(':') ||
        (parsed.port != -1 && parsed.port !in 1..65535)
    ) return null
    return text.toUri().normalizeScheme()
}

internal object SmartActions {
    private val url = Regex("""(?i)(?<![a-z0-9+./_-])https?://[^\s<>"'，。！？；、：）】》”’]+""")
    private val phone = Regex("""(?<![\dA-Za-z])(?:\+?86[ -]?)?1[3-9]\d[ -]?\d{4}[ -]?\d{4}(?![\dA-Za-z])""")
    private val landline = Regex("""(?<![\dA-Za-z])(?:0\d{2,3}[ -]\d{7,8}|(?:400|800)[ -]?\d{3}[ -]?\d{4})(?![\dA-Za-z])""")
    private val express = Regex(
        """(?i)(?:快递(?:单号|编号)?|运单(?:号|编号)?|物流单号|顺丰|圆通|中通|申通|韵达|极兔|(?<!订)单号)[：:#\s]*([a-z0-9]{8,24})(?![a-z0-9])""" +
            """|(?<![a-z0-9])((?:SF|JD|JDX|YT|ZTO|JT|EMS)\d{9,18}|[A-Z]{2}\d{9}CN)(?![a-z0-9])""",
    )
    private val meeting = Regex(
        """(?:(今天|明天|后天|[本这下]?(?:周|星期)[一二三四五六日天])|(?<![\d./-])(?:(20\d{2})[-年/.])?(\d{1,2})[月/.-](\d{1,2})[日号]?)""" +
            """\s*(上午|下午|晚上|中午|早上|凌晨)?\s*(\d{1,2}|十一|十二|[一二两三四五六七八九十])""" +
            """(?:[:：](\d{2})|[点时](?:(\d{1,2})分?|半)?)(?!\d)""",
    )
    private val addressLabel = Regex("""(?:地址|地点|位置)\s*[:：]\s*""")
    private val landmark = Regex("""(?:大厦|广场|小区|公园|机场|车站)$""")
    private val location = Regex("""(?:省|市|区|县|镇|乡)[^，。！？\n]{1,36}(?:路|街|大道|巷|号|广场|大厦|园区|小区|中心|车站|机场)|(?:路|街|大道|巷)\s*\d+号|[\p{IsHan}]{2,}市[\p{IsHan}]{2,}[区县]""")
    private val foreign = Regex("""[\p{L}\p{M}\d\s,.?!¿¡'’"()\-:;。！？、]+""")
    private val product = Regex("""(?i)(?:手机|笔记本电脑|平板|耳机|显卡|手表|键盘|鼠标|相机|iPhone|MacBook|RTX\s*\d{4}|SKU|商品名)""")

    fun detect(raw: String?, today: LocalDate = LocalDate.now()): List<SuggestedAction> {
        val text = raw?.trim().orEmpty()
        if (text.isBlank() || text.length > 2048) return emptyList()
        for (match in url.findAll(text)) {
            var link = match.value.trimEnd('.', ',', ']', ';', '!', '?')
            if (link.endsWith(')') && link.count { it == ')' } > link.count { it == '(' }) link = link.dropLast(1)
            if (scanWebLink(link)?.host?.contains('.') == true) {
                return buildList {
                    add(SuggestedAction(SuggestedAction.Kind.LINK, link))
                    if (link != text) add(SuggestedAction(SuggestedAction.Kind.COPY_LINK, link))
                }
            }
        }
        val tracking = express.findAll(text).firstOrNull { it.value.count(Char::isDigit) >= 6 }
        if (tracking != null) {
            val number = tracking.groupValues[1].ifEmpty { tracking.groupValues[2] }
            return listOf(SuggestedAction(SuggestedAction.Kind.DELIVERY, number))
        }
        val phoneMatch = phone.find(text)
        if (phoneMatch != null) {
            val number = phoneMatch.value.replace(" ", "").replace("-", "")
            return listOf(
                SuggestedAction(SuggestedAction.Kind.DIAL, number),
                SuggestedAction(SuggestedAction.Kind.MESSAGE, number),
            )
        }
        landline.find(text)?.let {
            return listOf(SuggestedAction(SuggestedAction.Kind.DIAL, it.value.filter(Char::isDigit)))
        }
        val event = meeting.find(text)
        if (event != null) {
            val start = parseMeeting(event, today)
            if (start != null) {
                val title = text.removeRange(event.range).trim(' ', '，', ',', '：', ':').take(80)
                return listOf(SuggestedAction(SuggestedAction.Kind.CALENDAR, title.ifEmpty { "新日程" }, start))
            }
        }
        if (text.length > 200) return emptyList()
        val label = addressLabel.find(text)
        val address = text.substring(label?.range?.last?.plus(1) ?: 0).lineSequence().first().trim()
        if (address.length in 4..90 && (location.containsMatchIn(address) ||
                (label != null && landmark.containsMatchIn(address)))
        ) {
            return listOf(SuggestedAction(SuggestedAction.Kind.MAP, address))
        }
        val result = mutableListOf<SuggestedAction>()
        if (text.length <= 60 && product.containsMatchIn(text)) {
            result.add(SuggestedAction(SuggestedAction.Kind.SHOP, text))
        } else if (foreign.matches(text) && text.count { it.isLetter() && it !in '\u3400'..'\u9fff' } >= 2) {
            result.add(SuggestedAction(SuggestedAction.Kind.TRANSLATE, text))
        }
        result.add(SuggestedAction(SuggestedAction.Kind.SEARCH, text))
        return result
    }

    private fun parseMeeting(match: MatchResult, today: LocalDate): LocalDateTime? = runCatching {
        val g = match.groupValues
        val date = when (g[1]) {
            "今天" -> today
            "明天" -> today.plusDays(1)
            "后天" -> today.plusDays(2)
            "" -> {
                val d = LocalDate.of(g[2].toIntOrNull() ?: today.year, g[3].toInt(), g[4].toInt())
                if (g[2].isBlank() && d.isBefore(today)) d.plusYears(1) else d
            }
            else -> {
                val day = DayOfWeek.of("一二三四五六日天".indexOf(g[1].last()).coerceAtMost(6) + 1)
                when (g[1].first()) {
                    '下' -> today.with(DayOfWeek.MONDAY).plusWeeks(1).with(day)
                    '本', '这' -> today.with(day)
                    else -> today.with(TemporalAdjusters.nextOrSame(day))
                }
            }
        }
        var hour = g[6].toIntOrNull() ?: when (g[6]) {
            "十一" -> 11
            "十二" -> 12
            "两" -> 2
            else -> "一二三四五六七八九十".indexOf(g[6]) + 1
        }
        if (g[5].isNotEmpty()) {
            require(hour in 1..12)
            when (g[5]) {
                "上午", "早上", "凌晨" -> if (hour == 12) hour = 0
                "中午" -> if (hour <= 2) hour += 12
                else -> if (hour < 12) hour += 12
            }
        }
        val minute = g[7].toIntOrNull() ?: g[8].toIntOrNull() ?: if (match.value.endsWith("半")) 30 else 0
        date.atTime(hour, minute)
    }.getOrNull()

    fun target(context: Context, action: SuggestedAction, settings: DragShareSettings): ShareTarget? {
        if (!settings.isTargetVisible(action.key) || action.intent()?.hasHandler(context) == false) return null
        val kind = action.kind
        return ShareTarget.action(action.key, kind.label, kind.icon.drawable(context), action)
    }
}
