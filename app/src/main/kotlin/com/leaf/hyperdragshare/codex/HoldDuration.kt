package com.leaf.hyperdragshare.codex

internal object HoldDuration {
    const val DEFAULT_MS = 2_000L
    const val MIN_MS = 500L
    const val MAX_MS = 3_000L
    const val STEP_MS = 100L

    fun normalize(ms: Long): Long {
        val bounded = ms.coerceIn(MIN_MS, MAX_MS)
        return (bounded + STEP_MS / 2) / STEP_MS * STEP_MS
    }

    fun label(ms: Long): String {
        val tenths = normalize(ms) / 100
        val seconds = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0L) "$seconds 秒" else "$seconds.$fraction 秒"
    }
}
