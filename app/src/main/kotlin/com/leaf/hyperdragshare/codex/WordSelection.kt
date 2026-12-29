package com.leaf.hyperdragshare.codex

import android.icu.text.BreakIterator

/**
 * Ranges use the original UTF-16 offsets. Both the native tokenizer and the split action
 * can cut through a combining sequence, so only present boundaries between graphemes.
 */
internal class WordSelection(val text: String, segments: IntArray) {
    private val graphemes = BreakIterator.getCharacterInstance().also { it.setText(text) }
    val initial: List<IntRange> = buildList {
        // The native result contains words followed by -1 and punctuation. Recover the
        // intervening punctuation directly from the source without losing line breaks.
        var offset = 0
        fun gap(until: Int) {
            while (offset < until) {
                val end = graphemes.following(offset)
                if (!text[offset].isWhitespace()) add(offset until end)
                offset = end
            }
        }
        var i = 0
        while (i + 1 < segments.size && segments[i] != -1) {
            val start = segments[i++]
            val last = segments[i++]
            if (start !in offset..last || last >= text.length) continue
            gap(start)
            if (offset > last) continue
            val end = graphemes.following(last)
            add(offset until end)
            offset = end
        }
        gap(text.length)
    }

    fun canSplit(range: IntRange) = graphemes.following(range.first) <= range.last

    fun expand(split: Set<Int>): List<IntRange> {
        if (split.isEmpty()) return initial
        return buildList {
            for (word in initial) {
                if (word.first !in split) {
                    add(word)
                    continue
                }
                var start = word.first
                while (start <= word.last) {
                    val end = graphemes.following(start)
                    add(start until end)
                    start = end
                }
            }
        }
    }

    /** Only bridge whitespace between adjacent selected tokens. All actions use this same value. */
    fun selectedText(words: List<IntRange>, selected: Set<Int>): String {
        if (selected.isEmpty() || words.isEmpty()) return ""
        if (words.all { it.first in selected }) return text
        return buildString {
            var previousEnd: Int? = null
            for (word in words) {
                if (word.first !in selected) {
                    previousEnd = null
                    continue
                }
                append(text, previousEnd ?: word.first, word.last + 1)
                previousEnd = word.last + 1
            }
        }
    }
}

/** The initial selection is immutable throughout a swipe, including when the finger backtracks. */
internal fun sweepSelection(
    words: List<IntRange>, baseline: Set<Int>, anchor: Int, current: Int,
): Set<Int> {
    val add = words[anchor].first !in baseline
    return baseline.toMutableSet().apply {
        for (index in minOf(anchor, current)..maxOf(anchor, current)) {
            val id = words[index].first
            if (add) add(id) else remove(id)
        }
    }
}
