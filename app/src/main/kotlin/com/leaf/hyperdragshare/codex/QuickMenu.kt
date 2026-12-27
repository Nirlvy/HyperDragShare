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

internal object QuickMenu {
    const val SLOTS = 6
    const val MORE = "builtin:more"

    fun decorate(context: Context?, item: ShareTarget, settings: DragShareSettings): ShareTarget {
        val alias = settings.customTargets[item.key()] ?: return item
        val icon = if (alias.glyph.isEmpty() || context == null) item.icon else badge(context, alias.glyph)
        return ShareTarget(item.component, alias.name.ifBlank { item.label?.toString().orEmpty() }, icon)
    }

    fun arrange(
        context: Context?,
        ordered: List<ShareTarget>,
        settings: DragShareSettings,
        image: Boolean,
        actions: List<ShareTarget>,
    ): List<ShareTarget> {
        val apps = ordered.filterNot { it.isBuiltIn() }.associateBy { it.key() }
        val chosen = linkedMapOf<String, ShareTarget>()
        fun select(key: String?) {
            val item = apps[key] ?: return
            if (key != null) chosen.putIfAbsent(key, item)
        }
        settings.pinnedFor(image).forEach(::select)
        val pinnedCount = chosen.size
        if (settings.showRecent && settings.compactMenu) {
            val limit = minOf(SLOTS, chosen.size + 2)
            for (key in settings.recentFor(image)) {
                if (chosen.size >= limit) break
                select(key)
            }
        }
        for (key in apps.keys) {
            if (settings.compactMenu && chosen.size >= SLOTS) break
            select(key)
        }
        return buildList {
            // Keep previously pinned app positions stable as tools are added or hidden.
            addAll(ordered.filter { it.isBuiltIn() && it.key() !in DropTools.keys })
            val displayed = chosen.values.map { decorate(context, it, settings) }
            addAll(displayed.take(pinnedCount))
            addAll(ordered.filter { it.key() in DropTools.keys })
            addAll(actions.take(2))
            addAll(displayed.drop(pinnedCount))
            if (apps.size > chosen.size) {
                add(ShareTarget.action(MORE, "更多", context?.let { badge(it, "•••") }))
            }
        }
    }

    fun badge(context: Context, glyph: String): BitmapDrawable {
        val size = (48f * context.resources.displayMetrics.density).roundToInt().coerceIn(36, 216)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (glyph == "•••") 0xFF687688.toInt() else 0xFF227C73.toInt()
        }
        val w = size.toFloat()
        canvas.drawRoundRect(RectF(0f, 0f, w, w), w * 0.28f, w * 0.28f, paint)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = w * if (glyph == "•••") 0.42f else 0.55f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(glyph, w / 2, (w - paint.ascent() - paint.descent()) / 2, paint)
        return bitmap.toDrawable(context.resources)
    }
}
