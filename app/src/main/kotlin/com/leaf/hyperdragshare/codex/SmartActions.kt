package com.leaf.hyperdragshare.codex

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.net.toUri
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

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

    fun intent(): Intent? = when (kind) {
        Kind.COPY_LINK -> null
        Kind.LINK -> Intent(Intent.ACTION_VIEW, value.toUri())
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

internal object SmartActions {
    private val url = Regex("""(?i)https?://[a-z0-9.-]+(?::\d+)?(?:[/?#][^\s<>"'，。！？；、）】]*)?""")
    private val phone = Regex("""(?<![\dA-Za-z])(?:\+?86[ -]?)?1[3-9]\d[ -]?\d{4}[ -]?\d{4}(?![\dA-Za-z])""")
    private val express = Regex("""(?i)(?:快递(?:单号)?|运单号?)[：:\s]*([a-z0-9]{8,24})|(?<!\w)((?:SF|JD|YT|ZTO|EMS)\d{9,18})(?!\w)""")
    private val meeting = Regex(
        """(?:(今天|明天|后天)|(?:(20\d{2})[-年/.])?(\d{1,2})[月/.-](\d{1,2})[日号]?)\s*(上午|下午|晚上|中午)?\s*(\d{1,2})(?:[:：](\d{2})|[点时](?:(\d{1,2})分?|半)?)""",
    )
    private val location = Regex("""(?:省|市|区|县|镇|乡).{1,36}(?:路|街|大道|巷|号|广场|大厦|园区|小区|中心|车站|机场)|(?:路|街|大道|巷)\s*\d+号""")
    private val english = Regex("""[A-Za-z][A-Za-z\s,.?!'’\-]{1,200}""")
    private val product = Regex("""(?i)(?:手机|笔记本电脑|平板|耳机|显卡|手表|键盘|鼠标|相机|iPhone|MacBook|RTX\s*\d{4}|SKU|商品名)""")

    fun detect(raw: String?, today: LocalDate = LocalDate.now()): List<SuggestedAction> {
        val text = raw?.trim().orEmpty()
        if (text.isBlank() || text.length > 2048) return emptyList()
        val link = url.find(text)?.value?.trimEnd('.', ',', ')', ']', ';', '!', '?')
        if (link != null) {
            val uri = runCatching { java.net.URI(link) }.getOrNull()
            if (uri?.host != null && uri.userInfo == null && uri.host.contains('.') &&
                !text.substringAfter(link).startsWith("@")
            ) {
                return buildList {
                    add(SuggestedAction(SuggestedAction.Kind.LINK, link))
                    if (link != text) add(SuggestedAction(SuggestedAction.Kind.COPY_LINK, link))
                }
            }
        }
        val tracking = express.find(text)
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
        val event = meeting.find(text)
        if (event != null) {
            val start = parseMeeting(event, today)
            if (start != null) {
                val title = text.removeRange(event.range).trim(' ', '，', ',', '：', ':').take(80)
                return listOf(SuggestedAction(SuggestedAction.Kind.CALENDAR, title.ifEmpty { "新日程" }, start))
            }
        }
        if (text.length > 200) return emptyList()
        if (text.length in 4..90 && location.containsMatchIn(text)) {
            return listOf(SuggestedAction(SuggestedAction.Kind.MAP, text.substringAfter("地址：")))
        }
        val result = mutableListOf<SuggestedAction>()
        if (text.length <= 60 && product.containsMatchIn(text)) {
            result.add(SuggestedAction(SuggestedAction.Kind.SHOP, text))
        } else if (english.matches(text)) {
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
            else -> {
                val d = LocalDate.of(g[2].toIntOrNull() ?: today.year, g[3].toInt(), g[4].toInt())
                if (g[2].isBlank() && d.isBefore(today)) d.plusYears(1) else d
            }
        }
        var hour = g[6].toInt()
        if (g[5].isNotEmpty()) {
            require(hour in 1..12)
            if (hour < 12 && g[5] != "上午") hour += 12
            else if (hour == 12 && g[5] == "上午") hour = 0
        }
        val minute = g[7].toIntOrNull() ?: g[8].toIntOrNull() ?: if (match.value.endsWith("半")) 30 else 0
        date.atTime(hour, minute)
    }.getOrNull()

    fun targets(context: Context, text: String?): List<ShareTarget> = detect(text).mapNotNull { action ->
        val intent = action.intent()
        if (intent != null && intent.resolveActivity(context.packageManager) == null) return@mapNotNull null
        val kind = action.kind
        ShareTarget.action("builtin:" + kind.name, kind.label, kind.icon.drawable(context), action)
    }
}
