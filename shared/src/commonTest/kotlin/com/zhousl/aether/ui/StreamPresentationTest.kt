package com.zhousl.aether.ui

import kotlin.test.*

class StreamPresentationTest {
    @Test fun firstDeltaIsImmediateAndNewestSnapshotWinsAtOriginalDeadline() {
        val t = StreamingRevealTimeline()
        t.update("第", 0)
        assertEquals("第", t.visibleText)
        t.update("第一", 10)
        t.update("第一段。", 199)
        assertEquals("第", t.visibleText)
        val alpha = t.alphaAt(0, 100)
        t.advance(200)
        assertEquals("第一段。", t.visibleText)
        assertTrue(t.alphaAt(0, 200) > alpha)
        assertEquals(0f, t.alphaAt(1, 200))
        t.advance(650)
        assertFalse(t.hasWork())
    }

    @Test fun completionAndToolBoundariesFlushImmediately() {
        val t = StreamingRevealTimeline()
        t.update("Hello", 0)
        t.update("Hello world", 10)
        t.update("Hello world!", 11, false)
        assertEquals("Hello world!", t.visibleText)
        assertFalse(t.hasWork())
        assertEquals(1f, t.alphaAt(1, 11))
    }

    @Test fun newlineIsFastOnlyForEnoughUnflushedText() {
        val t = StreamingRevealTimeline()
        t.update("A", 0)
        t.update("A\n" + "x".repeat(48), 50)
        assertEquals("A", t.visibleText)
        t.update(t.source + "y", 51)
        assertEquals(t.source, t.visibleText)
        t.update(t.source + "\n" + "x".repeat(5000), 60)
        assertEquals(51, t.visibleText.length)
        t.advance(551)
        assertEquals(t.source, t.visibleText)
    }

    @Test fun unfinishedCodeAppearsAndIsNeverHeldForAClosingFence() {
        val t = StreamingRevealTimeline()
        t.update("```kotlin\nval x", 0)
        assertEquals(t.source, t.visibleText)
        t.update(t.source + " = 1", 50)
        t.advance(200)
        assertEquals("```kotlin\nval x = 1", t.visibleText)
        t.update(t.source + "\n```", 210, false)
        assertEquals(t.source, t.visibleText)
    }

    @Test fun easeOutAndWordStaggerHaveFixedBudget() {
        val t = StreamingRevealTimeline()
        t.update("One two three four", 0)
        assertEquals(listOf(0L,25L,50L,75L), t.batches.map { it.startedAtMillis })
        assertEquals(0.875f, t.alphaAt(0, 225), 0.0001f)
        assertEquals(1f, t.alphaAt(3, 0))
        t.advance(525)
        assertFalse(t.hasWork())
    }

    @Test fun replacingOrDeletingDoesNotReplayAReadPrefix() {
        val t = StreamingRevealTimeline()
        t.update("previous", 0)
        t.update("replacement", 3)
        assertEquals("replacement", t.visibleText)
        assertTrue(t.batches.isEmpty())
        t.update("", 4)
        assertEquals("", t.source)
        assertFalse(t.hasWork())
    }

    @Test fun splitSurrogateAndCombiningMarksStayReadable() {
        val t = StreamingRevealTimeline()
        val chars = "𠀀"
        t.update(chars.take(1), 1)
        assertEquals("", t.visibleText)
        t.update(chars, 2)
        assertEquals(chars, t.visibleText)
        val source = "你好👨‍👩‍👧‍👦，Cafe\u0301 与𠀀字符。"
        val ranges = streamWords(source, 0, 160)!!
        assertEquals(source.replace(" ", ""), ranges.joinToString("") { source.substring(it) })
        assertTrue(ranges.none { source[it.last].isHighSurrogate() || source[it.last] == '\u200D' })
    }

    @Test fun reconnectAndBacklogDoNotBuildAnAnimationQueue() {
        val t = StreamingRevealTimeline()
        t.update("a ".repeat(160), 0)
        assertEquals(160, t.batches.size)
        t.update(t.source + "again", 200)
        assertEquals(t.source, t.visibleText)
        assertTrue(t.batches.isEmpty())
        t.update(t.source + "文".repeat(130_000), 300)
        t.advance(2200)
        assertEquals(t.source, t.visibleText)
        assertFalse(t.hasWork())
    }

    @Test fun throttleTiersAndNoStarvationAcrossBoundaries() {
        assertEquals(listOf(200L,300L,500L,1000L,1500L,2000L),
            listOf(499,500,2000,32000,64000,128000).map(::streamInterval))
        val t = StreamingRevealTimeline()
        t.update("a".repeat(498), 0)
        t.update(t.source + "1", 1)
        t.update(t.source + "2", 199)
        t.advance(200)
        assertEquals(500, t.visibleText.length)
    }

    @Test fun prefixCacheIsScopedBoundedAndSkipsPreviouslyReadWords() {
        val cache = StreamPrefixCache()
        cache.remember("turn/text", "hello")
        assertEquals("hello", cache.seed("turn/text", "hello world"))
        assertEquals("", cache.seed("other/text", "hello"))
        assertEquals("", cache.seed("turn/text", "help"))
        val t = StreamingRevealTimeline(cache.seed("turn/text", "hello world"))
        t.update("hello world", 90)
        assertEquals(1f, t.alphaAt(0, 90))
        assertEquals(0f, t.alphaAt(6, 90))
        repeat(12) { cache.remember("n$it", "text") }
        assertEquals("", cache.seed("turn/text", "hello"))
    }

    @Test fun historyHitsOnlyExactTextParserOffsetAndConversationWithinBudget() {
        var calls = 0
        val parser = { s: String, offset: Int -> calls++; listOf("$offset:$s") }
        val history = StreamMarkdownHistory(maxEntries = 2, maxChars = 6)
        repeat(5) { assertEquals(listOf("0:Aa"), history.parse("Aa", 0, parser)) }
        assertEquals(1, calls)
        // Same String hash on JVM, different source.
        assertEquals(listOf("0:BB"), history.parse("BB", 0, parser))
        assertEquals(listOf("1:Aa"), history.parse("Aa", 1, parser))
        history.parse("Aa", 0, parser)
        assertEquals(4, calls)
        assertEquals(listOf(2), history.parse("Aa", 0) { text, _ -> listOf(text.length) })
        StreamMarkdownHistory().parse("Aa", 0, parser)
        history.parse("12345", 0, parser)
        history.parse("Aa", 0, parser)
        repeat(2) { history.parse("1234567", 0, parser) }
        assertEquals(9, calls)
    }

    @Test fun blockSplitExcludesFencesMathAndUnfinishedLines() {
        val head = "a\n\n"
        for (marker in listOf("```kt", "~~~", "$$", "\\[")) {
            assertEquals(head.length, sealedStreamEnd(head + marker + "\nabc\n\nnext", 0))
        }
        assertEquals(0, sealedStreamEnd("text\n   ", 0))
        assertEquals(12, sealedStreamEnd("a\n\n```\n```\n\nabc", 0))
    }

    @Test fun appendParsesOnlyUnsealedSuffixAndReplacementInvalidatesPrefix() {
        val calls = mutableListOf<Int>()
        fun parse(s: String, offset: Int): List<String> { calls += offset; return listOf(s) }
        val t = StreamMarkdown<String>().next("first\n\nsecond", ::parse)
        calls.clear()
        val u = t.next(t.source + "!", ::parse)
        assertEquals(listOf(7), calls)
        assertEquals(u.source, u.blocks.joinToString(""))
        assertSame(u, u.next(u.source, ::parse))
        val v = u.next("a new answer", ::parse)
        assertEquals(listOf("a new answer"), v.blocks)
    }

    @Test fun simulatedFiveMsStreamDoesNotDropTheTailOrRestartItsDeadline() {
        val t = StreamingRevealTimeline()
        var renders = 0
        var last = ""
        for (i in 1..1000) {
            val body = "字".repeat(i)
            t.update(body, i * 5L)
            assertTrue(t.visibleText.startsWith(last))
            if (t.visibleText != last) renders++
            last = t.visibleText
        }
        assertTrue(renders in 19..23)
        t.advance(5400)
        assertEquals("字".repeat(1000), t.visibleText)
        t.advance(6000)
        assertFalse(t.hasWork())
    }
}
