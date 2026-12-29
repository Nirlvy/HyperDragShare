package com.leaf.hyperdragshare.codex

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.roundToInt

private const val TILE_INDIGO = 0xFF6264EA.toInt()
private const val TILE_GRAY = 0xFF707887.toInt()
private const val TILE_GREEN = 0xFF12996B.toInt()
private const val TILE_ORANGE = 0xFFE36A25.toInt()
private const val TILE_RED = 0xFFE94634.toInt()

/** Original 24-unit line icons, usable even in a host without the module's resources or fonts. */
internal enum class ActionIcon(
    private val pathData: String,
    private val background: Int = ShareTargetRepository.BUILT_IN_ACTION_TILE_COLOR,
) {
    RECOGNIZE(
        "M3 8V5Q3 3 5 3H8 M16 3H19Q21 3 21 5V8 M21 16V19Q21 21 19 21H16 " +
            "M8 21H5Q3 21 3 19V16 M5 12H19 M8 8H16 M8 16H13",
        0xFF078FCB.toInt(),
    ),
    SHELF(
        "M3 13L6 5H18L21 13V18Q21 20 19 20H5Q3 20 3 18Z " +
            "M3 13H8L10 16H14L16 13H21 M9 9H15",
        TILE_INDIGO,
    ),
    MORE("M5 12h.1 M12 12h.1 M19 12h.1", TILE_GRAY),
    DRAG("M4 8V5Q4 3 6 3H10 M15 3H20V8 M20 3L14 9 M11 13V10A1.7 1.7 0 0 0 7.6 10V16L5 14Q2 13 3 16L8 21H17Q19 20 19 17V14Q19 13 17 13L11 12"),
    PAUSE("M3 12A9 9 0 1 1 21 12A9 9 0 1 1 3 12 M9.5 9V15 M14.5 9V15", TILE_GRAY),
    RESUME("M3 12A9 9 0 1 1 21 12A9 9 0 1 1 3 12 M10 8L16 12L10 16Z"),
    HISTORY("M3 4V10H9 M3 10A9 9 0 1 1 4 16 M12 7V12L15 14", TILE_INDIGO),
    EXPORT("M12 3V15 M7 10L12 15L17 10 M4 15V19Q4 21 6 21H18Q20 21 20 19V15"),
    CLEAR("M4 6H20 M9 6V3H15V6 M6 6L7 19Q7 21 9 21H15Q17 21 17 19L18 6 M10 10V17 M14 10V17", TILE_RED),
    RESTART("M20 4V10H14 M20 10A8.5 8.5 0 1 0 20 15", TILE_INDIGO),
    ACCESS("M10 5A2 2 0 1 1 14 5A2 2 0 1 1 10 5 M3 8L12 10L21 8 M12 10V14L7 21 M12 14L17 21"),
    APPS("M5 3H8Q10 3 10 5V8Q10 10 8 10H5Q3 10 3 8V5Q3 3 5 3Z M16 3H19Q21 3 21 5V8Q21 10 19 10H16Q14 10 14 8V5Q14 3 16 3Z M5 14H8Q10 14 10 16V19Q10 21 8 21H5Q3 21 3 19V16Q3 14 5 14Z M14 17L17 20L22 14"),
    EXCLUDE("M3 12A9 9 0 1 1 21 12A9 9 0 1 1 3 12 M6 6L18 18", TILE_RED),
    LINK("M10 14L14 10 M8 11L5 14A3.6 3.6 0 0 0 10 19L13 16 M11 8L14 5A3.6 3.6 0 0 1 19 10L16 13"),
    COPY_LINK("M16 10V6Q16 4 14 4H6Q4 4 4 6V14Q4 16 6 16H9 M13 16L17 12 M11 14L10 15A3 3 0 0 0 15 19L16 18 M14 10L15 9A3 3 0 0 1 20 13L19 14"),
    DIAL("M8 4L10 9L7.5 11Q9 14.5 13 16.5L15 14L20 16V19Q20 21 17 21Q5 18 3 7Q3 4 5 4Z", TILE_GREEN),
    MESSAGE("M3 6Q3 4 6 4H18Q21 4 21 7V15Q21 18 18 18H11L5 21V17Q3 17 3 14Z M8 9H16 M8 13H13"),
    MAP("M12 21Q4.5 14 4.5 10A7.5 7.5 0 1 1 19.5 10Q19.5 14 12 21Z M9 10A3 3 0 1 1 15 10A3 3 0 1 1 9 10", TILE_GREEN),
    CALENDAR("M5 5H19Q21 5 21 7V19Q21 21 19 21H5Q3 21 3 19V7Q3 5 5 5Z M7 3V7 M17 3V7 M3 10H21 M9 15H15 M12 12V18"),
    DELIVERY("M3 7L12 3L21 7V17L12 21L3 17Z M3 7L12 11L21 7 M12 11V21 M8 5L16 9V12", TILE_ORANGE),
    TRANSLATE("M3 6H15 M9 3V6 M6 9Q7 13 12 16 M12 6Q11 14 4 17 M12 21L16.5 10L21 21 M14 17H19"),
    SEARCH("M3 10A7 7 0 1 1 17 10A7 7 0 1 1 3 10 M15 15L21 21"),
    SHOP("M5 8H19L21 20H3Z M8 11V7A4 4 0 1 1 16 7V11", TILE_ORANGE),
    CUSTOM("M3 10A7 7 0 1 1 17 10A7 7 0 1 1 3 10 M15 15L21 21 M7 10H13 M10 7V13", TILE_INDIGO),
    SORT("M3 6H14 M3 12H11 M3 18H8 M17 5V20 M13 16L17 20L21 16"),
    VISIBLE("M2 12Q12 -2 22 12Q12 26 2 12Z M9 12A3 3 0 1 1 15 12A3 3 0 1 1 9 12"),
    RULES("M4 6H8 M12 6H20 M4 12H14 M18 12H20 M4 18H6 M10 18H20 M8 6A2 2 0 1 1 12 6A2 2 0 1 1 8 6 M14 12A2 2 0 1 1 18 12A2 2 0 1 1 14 12 M6 18A2 2 0 1 1 10 18A2 2 0 1 1 6 18");

    private val path by lazy { PathParser.createPathFromPathData(pathData) }

    fun drawable(context: Context): BitmapDrawable {
        val resources = context.resources
        val size = (48f * resources.displayMetrics.density).roundToInt().coerceIn(36, 216)
        val tile = createBitmap(size, size)
        val canvas = Canvas(tile)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background }
        val unit = size / 32f
        canvas.scale(unit, unit)
        canvas.drawRoundRect(0f, 0f, 32f, 32f, 7.7f, 7.7f, paint)
        canvas.translate(4f, 4f)
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = if (this == MORE) 3.4f else 1.85f
        canvas.drawPath(path, paint)
        return tile.toDrawable(resources)
    }
}
