package com.zhousl.aether.ui

/** Display clock only. The engine and its durable transcript always own the unabridged text. */
internal const val StreamingFadeMillis = 450L
internal const val StreamStaggerMillis = 100L
internal const val StreamMaskLimit = 160
internal const val StreamGrowthMillis = 200

internal fun streamInterval(length: Int): Long = when {
    length < 500 -> 200L
    length < 2_000 -> 300L
    length < 32_000 -> 500L
    length < 64_000 -> 1_000L
    length < 128_000 -> 1_500L
    else -> 2_000L
}

internal data class StreamingRevealBatch(val range: IntRange, val startedAtMillis: Long) {
    fun alpha(nowMillis: Long): Float {
        val left = 1f - ((nowMillis - startedAtMillis).toFloat() / StreamingFadeMillis).coerceIn(0f, 1f)
        return 1f - left * left * left
    }
}

/** Latin words and short CJK phrases. Never split inside a surrogate pair or next to a joiner. */
internal fun streamWords(source: String, offset: Int, limit: Int): List<IntRange>? {
    val words = mutableListOf<IntRange>()
    var start = -1
    fun finish(end: Int): Boolean {
        if (start < 0) return true
        if (words.size >= limit) return false
        words.add(start until end)
        start = -1
        return true
    }
    for (i in offset until source.length) {
        val c = source[i]
        if (c.isWhitespace()) {
            if (!finish(i)) return null
            continue
        }
        if (start < 0) start = i
        val split = c in "，。！？、；：" || (i - start >= 5 && c.code in 0x2E80..0x9FFF)
        if (!split) continue
        val next = source.getOrNull(i + 1)
        if (next != null && (next == '\u200D' || next.isLowSurrogate() ||
                next.category == CharCategory.NON_SPACING_MARK || next.category == CharCategory.ENCLOSING_MARK ||
                next.category == CharCategory.COMBINING_SPACING_MARK || next in "，。！？、；：")) continue
        if (!finish(i + 1)) return null
    }
    return if (finish(source.length)) words else null
}

internal class StreamingRevealTimeline(initialText: String = "") {
    var source = initialText
        private set
    var visibleText = initialText
        private set
    var batches = emptyList<StreamingRevealBatch>()
        private set
    private var lastPublish: Long? = null
    private var deadline: Long? = null
    private var newline = false
    private var live = true

    fun update(text: String, nowMillis: Long, isStreaming: Boolean = true) {
        // A completed block, a retry or a replaced snapshot must not replay or blank old words.
        if (!isStreaming || !live || !text.startsWith(source)) {
            source = text
            visibleText = text
            batches = emptyList()
            deadline = null
            lastPublish = null
            newline = false
            live = isStreaming
            return
        }
        if (source.length == text.length) {
            advance(nowMillis)
            return
        }
        if (text.length < 5_000 && !newline) newline = text.indexOf('\n', source.length) != -1
        source = text
        val previous = lastPublish
        val immediate = previous == null || (newline && text.length < 5_000 && text.length - visibleText.length >= 50)
        // Pin the trailing deadline once: a burst or a tier change cannot starve the last delta.
        if (immediate) deadline = nowMillis
        else if (deadline == null) deadline = previous + streamInterval(text.length)
        advance(nowMillis)
    }

    fun advance(nowMillis: Long) {
        if (batches.any { it.alpha(nowMillis) >= 1f }) batches = batches.filter { it.alpha(nowMillis) < 1f }
        val due = deadline ?: return
        if (nowMillis < due) return
        deadline = null
        // A partial UTF-16 scalar is carried to the next delta. Finalization always shows the source verbatim.
        val next = if (source.lastOrNull()?.isHighSurrogate() == true) source.dropLast(1) else source
        if (next.length <= visibleText.length) return
        val suffixLength = next.length - visibleText.length
        val words = if (suffixLength > 8_000) null else streamWords(next, visibleText.length, StreamMaskLimit - batches.size)
        batches = when {
            words == null -> emptyList() // reconnect dumps render opaque, without hundreds of paths
            words.isEmpty() -> batches
            else -> batches + words.mapIndexed { i, word ->
                StreamingRevealBatch(word, nowMillis + i * (StreamStaggerMillis / words.size))
            }
        }
        visibleText = next
        lastPublish = nowMillis
        newline = false
    }

    fun alphaAt(sourceOffset: Int, nowMillis: Long): Float =
        batches.firstOrNull { sourceOffset in it.range }?.alpha(nowMillis) ?: 1f

    fun hasWork(): Boolean = deadline != null || batches.isNotEmpty()
    fun delayUntilWork(nowMillis: Long): Long =
        if (batches.isNotEmpty()) 0 else ((deadline ?: nowMillis) - nowMillis).coerceAtLeast(0)
}

/** Keep only what was actually shown, and only for live blocks in this conversation. */
internal class StreamPrefixCache {
    private val seen = linkedMapOf<String, String>()
    fun remember(id: String, text: String) {
        if (id.isBlank()) return
        seen.remove(id)
        if (text.isNotEmpty()) seen[id] = text.take(32_768)
        if (seen.size > 12) seen.remove(seen.keys.first())
    }
    fun seed(id: String, text: String): String {
        val prior = seen[id]?.takeIf { text.startsWith(it) } ?: return ""
        return if (prior.length == 32_768) text else prior
    }
}
