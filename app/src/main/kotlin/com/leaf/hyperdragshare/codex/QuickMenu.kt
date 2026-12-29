package com.leaf.hyperdragshare.codex

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.roundToInt

internal data class MenuAlias(val name: String, val glyph: String) {
    companion object {
        private fun sanitize(text: String, length: Int): String {
            val clean = text.replace(Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]"), "").trim()
            return clean.substring(0, clean.offsetByCodePoints(0, minOf(length, clean.codePointCount(0, clean.length))))
        }

        fun decode(source: String): Map<String, MenuAlias> = buildMap {
            for (line in source.lineSequence()) {
                val fields = line.split('\t')
                if (fields.size == 3 && fields[0].isNotBlank()) {
                    put(fields[0], MenuAlias(sanitize(fields[1], 14), sanitize(fields[2], 1)))
                }
            }
        }

        fun encode(aliases: Map<String, MenuAlias>): String = aliases.mapNotNull { (key, alias) ->
            val name = sanitize(alias.name, 14)
            val glyph = sanitize(alias.glyph, 1)
            if (name.isEmpty() && glyph.isEmpty()) null else "$key\t$name\t$glyph"
        }.joinToString("\n")
    }
}

/** Shares pixel rounding with the overlay so the last visible drop target fits in full. */
internal class MenuViewport private constructor(
    val slots: Int,
    private val usableWidth: Int,
    private val preferredWidth: Int,
    val compactSide: Boolean = false,
) {
    val rowHeightDp get() = if (compactSide) SHORT_ROW_DP else ROW_DP

    fun itemWidth(count: Int): Int =
        minOf(preferredWidth, usableWidth / count.coerceIn(1, slots)).coerceAtLeast(1)

    companion object {
        private const val ROW_DP = 84
        private const val SHORT_ROW_DP = 50

        fun measure(
            settings: DragShareSettings,
            width: Int,
            height: Int,
            vertical: Boolean,
            density: Float,
            fontScale: Float,
        ): MenuViewport {
            fun px(dp: Int) = (dp * density).roundToInt().coerceAtLeast(1)
            val portal = settings.uiStyle == DragShareSettings.STYLE_PORTAL
            val padding = px(when {
                portal -> 10
                settings.isModernStyle() -> 6
                else -> 4
            }) * 2
            val preferred = px(if (portal) 78 else 76)
            if (!settings.compactMenu) return MenuViewport(Int.MAX_VALUE, Int.MAX_VALUE, preferred)
            if (settings.uiStyle == DragShareSettings.STYLE_CIRCLE) {
                return MenuViewport(CircleMenuOverlayView.MAX_ITEMS, Int.MAX_VALUE, preferred)
            }
            if (vertical && !portal) {
                val available = height - padding
                // In landscape, put the icon beside its label to keep a recipient visible.
                val compactSide = available < px(ROW_DP) * 5
                val itemHeight = px(if (compactSide) SHORT_ROW_DP else ROW_DP)
                return MenuViewport((available / itemHeight).coerceAtLeast(1), Int.MAX_VALUE, preferred, compactSide)
            }
            val available = (width - padding).coerceAtLeast(1)
            val minimum = px(when {
                portal -> 59
                fontScale > 1.3f -> 56
                else -> 54
            })
            return MenuViewport((available / minimum).coerceAtLeast(1), available, preferred)
        }
    }
}

internal object QuickMenu {
    const val SLOTS = 6 // Pin limit also used by existing settings.
    private const val DEFAULT_APPS = 4
    const val MORE = "builtin:more"

    fun decorate(context: Context?, item: ShareTarget, settings: DragShareSettings): ShareTarget {
        val alias = settings.customTargets[item.key()] ?: return item
        val icon = if (alias.glyph.isEmpty() || context == null) item.icon else badge(context, alias.glyph)
        return ShareTarget(item.component, alias.name.ifBlank { item.label?.toString().orEmpty() }, icon)
    }

    fun textActions(
        context: Context, settings: DragShareSettings, text: String?, includeSearch: Boolean = true,
    ): List<ShareTarget> {
        if (text.isNullOrBlank()) return emptyList()
        val custom = CustomActions.targets(context, settings.customActions, text) { rule ->
            settings.isTargetVisible(rule.key) && CustomActions.intent(rule, text)?.hasHandler(context) == true
        }
        if (!settings.suggestions || custom.size >= CustomActions.MAX_VISIBLE) return custom
        return custom + SmartActions.detect(text).asSequence()
            .filter { includeSearch || it.kind != SuggestedAction.Kind.SEARCH }
            .mapNotNull { SmartActions.target(context, it, settings) }
            .take(CustomActions.MAX_VISIBLE - custom.size)
    }

    fun arrange(
        context: Context?,
        ordered: List<ShareTarget>,
        settings: DragShareSettings,
        image: Boolean,
        actions: List<ShareTarget>,
        visibleSlots: Int = Int.MAX_VALUE,
    ): List<ShareTarget> {
        val apps = ordered.filterNot { it.isBuiltIn() }.associateBy { it.key() }
        val tools = ordered.filter { it.key() == DropTools.SHELF }
        val primary = ordered.filter { it.isBuiltIn() && it.key() != DropTools.SHELF }
        val free = (visibleSlots - primary.size).coerceAtLeast(0)
        val more = settings.compactMenu && (tools.isNotEmpty() || actions.isNotEmpty() ||
            apps.size > minOf(free, DEFAULT_APPS))
        val appLimit = minOf(DEFAULT_APPS, if (more) (free - 1).coerceAtLeast(0) else free)
        val chosen = linkedMapOf<String, ShareTarget>()
        fun select(key: String?) {
            val item = apps[key] ?: return
            if (key != null) chosen.putIfAbsent(key, item)
        }
        settings.pinnedFor(image).forEach(::select)
        val pinnedCount = chosen.size
        if (settings.showRecent && settings.compactMenu) {
            val limit = minOf(appLimit, chosen.size + 2)
            for (key in settings.recentFor(image)) {
                if (chosen.size >= limit) break
                select(key)
            }
        }
        for (key in apps.keys) {
            if (settings.compactMenu && chosen.size >= appLimit) break
            select(key)
        }
        return buildList {
            addAll(primary)
            val displayed = chosen.values.map { decorate(context, it, settings) }
            addAll(displayed.take(pinnedCount))
            if (!settings.compactMenu) {
                addAll(tools)
                addAll(actions.take(2))
            }
            addAll(displayed.drop(pinnedCount))
            if (more) {
                // On a narrow display extra pinned apps can scroll, but More is always in reach.
                val index = minOf(size, visibleSlots.coerceAtLeast(1) - 1)
                add(index, ShareTarget.action(MORE, "更多", context?.let { ActionIcon.MORE.drawable(it) }))
            }
        }
    }

    private fun badge(context: Context, glyph: String): BitmapDrawable {
        val size = (48f * context.resources.displayMetrics.density).roundToInt().coerceIn(36, 216)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF227C73.toInt()
        }
        val w = size.toFloat()
        canvas.drawRoundRect(RectF(0f, 0f, w, w), w * 0.28f, w * 0.28f, paint)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = w * 0.55f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(glyph, w / 2, (w - paint.ascent() - paint.descent()) / 2, paint)
        return bitmap.toDrawable(context.resources)
    }
}
