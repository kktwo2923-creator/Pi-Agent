package com.zhousl.aether.ui

import androidx.compose.ui.text.buildAnnotatedString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamingRevealTest {
    @Test fun historyStartsVisibleAndDoesNotReplay() {
        val timeline = StreamingRevealTimeline("Saved answer")
        timeline.update("Saved answer", 0, isStreaming = false)
        assertEquals("Saved answer", timeline.visibleText)
        assertFalse(timeline.hasWork())
    }

    @Test fun mappingsFollowVisibleLabelsAcrossRemovedMarkdownSyntax() {
        val rendered = buildAnnotatedString {
            appendStreamingSource("bold", 2)
            appendStreamingSource(" link", 10)
        }
        assertEquals(listOf(2..6), streamingDisplayRanges(rendered, 4..12))
        assertEquals(emptyList(), streamingDisplayRanges(rendered, 6..9))
        assertEquals("bold link", rendered.text)
    }

    @Test fun singlePassMasksMatchIndependentSourceMappings() {
        val rendered = buildAnnotatedString {
            appendStreamingSource("bold", 2)
            appendStreamingSource(" link", 10)
            appendStreamingSource("!", 100)
        }
        val batches = listOf(0..3, 4..12, 13..14, 15..94, 100..104).mapIndexed { i, range ->
            StreamingRevealBatch(range, i * 10L)
        }
        val expected = batches.flatMap { b -> streamingDisplayRanges(rendered, b.range).map { b to it } }
        assertEquals(expected, streamingMasks(rendered, batches))
        assertTrue(streamingMasks(rendered, emptyList()).isEmpty())
    }

    @Test fun alreadyCompletedBlocksHaveNoMasksForTheNewTail() {
        val fixed = buildAnnotatedString { appendStreamingSource("Old text", 0) }
        val live = buildAnnotatedString { appendStreamingSource("New text", 11) }
        val word = StreamingRevealBatch(11..13, 10L)
        assertTrue(streamingMasks(fixed, listOf(word)).isEmpty())
        assertEquals(listOf(word to 0..2), streamingMasks(live, listOf(word)))
    }
}
