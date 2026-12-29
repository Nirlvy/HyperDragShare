package com.leaf.hyperdragshare.codex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class WordSelectionTest {
    private fun selection(text: String, vararg spans: Int) =
        WordSelection(text, requireNotNull(TextSegmenter.buildSegments(text, spans)))

    @Test
    fun onlyAdjacentSelectionsBridgeWhitespaceAndSelectAllRestoresTheSource() {
        val text = "\t甲方 \r\n乙方， 丙！\n"
        val model = selection(text, 1, 3, 6, 8, 8, 9, 10, 11)
        val words = model.initial
        assertEquals(listOf(1..2, 6..7, 8..8, 10..10, 11..11), words)
        assertEquals("", model.selectedText(words, emptySet()))
        assertEquals("甲方 \r\n乙方，", model.selectedText(words, setOf(8, 6, 1)))
        assertEquals("甲方！", model.selectedText(words, setOf(11, 1)))
        assertEquals("乙方丙", model.selectedText(words, setOf(6, 10)))
        assertEquals(text, model.selectedText(words, setOf(1, 6, 8, 10, 11)))
    }

    @Test
    fun symbolOnlyInputKeepsJoinedEmojiSelectableAsOneItem() {
        val model = selection("…👩‍💻！", 0, 1, 1, 3, 3, 4, 4, 6, 6, 7)
        assertEquals(listOf(0..0, 1..5, 6..6), model.initial)
        assertEquals("👩‍💻", model.selectedText(model.initial, setOf(1)))
        assertFalse(model.canSplit(1..5))
    }

    @Test
    fun nativeCutBeforeCombiningMarkDoesNotCreateAnExtraItem() {
        val model = selection("e\u0301文", 0, 1, 1, 2, 2, 3)
        assertEquals(listOf(0..1, 2..2), model.initial)
        assertEquals("e\u0301", model.selectedText(model.initial, setOf(0)))
    }

    @Test
    fun splittingOneWordPreservesGraphemesAndOtherWordOffsets() {
        val model = selection("前 e\u0301🌙👩‍💻Z 尾", 0, 1, 2, 12, 13, 14)
        val before = model.initial
        assertEquals(listOf(0..0, 2..11, 13..13), before)
        assertTrue(model.canSplit(before[1]))
        val after = model.expand(setOf(2))
        assertEquals(listOf(0..0, 2..3, 4..5, 6..10, 11..11, 13..13), after)
        assertTrue(after.none(model::canSplit))
        assertEquals(
            model.selectedText(before, setOf(2, 13)),
            model.selectedText(after, setOf(2, 4, 6, 11, 13)),
        )
        assertEquals("🌙尾", model.selectedText(after, setOf(4, 13)))
    }

    @Test
    fun addingAcrossTheAnchorRestoresOriginalSelectionsWhenBacktracking() {
        val words = listOf(0..2, 4..5, 7..7, 8..9, 11..12)
        val baseline = mutableSetOf(0, 8)
        assertEquals(setOf(0, 7, 8, 11), sweepSelection(words, baseline, anchor = 2, current = 4))
        assertEquals(setOf(0, 7, 8), sweepSelection(words, baseline, anchor = 2, current = 2))
        assertEquals(setOf(0, 4, 7, 8), sweepSelection(words, baseline, anchor = 2, current = 0))
        assertEquals(setOf(0, 8), baseline)
    }

    @Test
    fun startingOnASelectedWordClearsOnlyTheCurrentRange() {
        val words = listOf(0..2, 4..5, 7..7, 8..9, 11..12)
        val baseline = mutableSetOf(0, 7, 8, 11)
        assertEquals(setOf(11), sweepSelection(words, baseline, anchor = 3, current = 0))
        assertEquals(setOf(0, 11), sweepSelection(words, baseline, anchor = 3, current = 2))
        assertEquals(setOf(0, 7), sweepSelection(words, baseline, anchor = 3, current = 4))
        assertEquals(setOf(0, 7, 8, 11), baseline)
    }
}
