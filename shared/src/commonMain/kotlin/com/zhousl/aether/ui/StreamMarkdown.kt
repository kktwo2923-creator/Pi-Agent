package com.zhousl.aether.ui

// A blank line seals a paragraph, but not inside a fenced block or a multiline formula.
// Only commit full lines: a partial ``` or $$ may be extended in the next delta.
internal fun sealedStreamEnd(text: String, from: Int): Int {
    var lineStart = from
    var through = from
    var close: String? = null
    while (lineStart < text.length) {
        val end = text.indexOf('\n', lineStart)
        if (end == -1) break
        val line = text.substring(lineStart, end).trim()
        when (close) {
            "```" -> if (line.startsWith("```")) close = null
            "~~~" -> if (line.startsWith("~~~")) close = null
            null -> when {
                line.startsWith("```") -> close = "```"
                line.startsWith("~~~") -> close = "~~~"
                line == "$$" -> close = "$$"
                line == "\\[" -> close = "\\]"
                line.isEmpty() -> through = end + 1
            }
            else -> if (line == close) close = null
        }
        lineStart = end + 1
    }
    return through
}

/** UI-only, scoped to a single mounted conversation. No rendered views, colors or click handlers. */
internal class StreamMarkdownHistory(
    private val maxEntries: Int = 32,
    private val maxChars: Int = 96 * 1024,
) {
    private data class Key(val text: String, val offset: Int, val parser: Any)
    private val entries = linkedMapOf<Key, List<*>>()
    private var chars = 0

    fun <T> parse(text: String, offset: Int, parser: (String, Int) -> List<T>): List<T> {
        if (text.isEmpty() || text.length > maxChars || maxEntries <= 0) return parser(text, offset)
        val key = Key(text, offset, parser)
        entries.remove(key)?.let { hit ->
            entries[key] = hit
            // The parser itself is part of the key; only its own output can be returned.
            @Suppress("UNCHECKED_CAST")
            return hit as List<T>
        }
        val blocks = parser(text, offset)
        while (entries.size >= maxEntries || chars + text.length > maxChars) {
            val oldest = entries.keys.first()
            entries.remove(oldest)
            chars -= oldest.text.length
        }
        entries[key] = blocks
        chars += text.length
        return blocks
    }
}

/** Immutable parse checkpoints: cancelled background work cannot change the current prefix. */
class StreamMarkdown<T> private constructor(
    val source: String,
    private val split: Int,
    private val prefix: List<T>,
    val blocks: List<T>,
) {
    constructor() : this("", 0, emptyList(), emptyList())

    companion object {
        fun <T> initial(source: String, blocks: List<T>): StreamMarkdown<T> =
            StreamMarkdown(source, 0, emptyList(), blocks)
    }

    fun next(text: String, parse: (String, Int) -> List<T>): StreamMarkdown<T> {
        if (text == source) return this
        val reuse = split > 0 && text.startsWith(source)
        val from = if (reuse) split else 0
        val sealed = sealedStreamEnd(text, from)
        val existing = if (reuse) prefix else emptyList()
        val fixed = if (sealed == from) existing else existing + parse(text.substring(from, sealed), from)
        val result = if (sealed == text.length) fixed else fixed + parse(text.substring(sealed), sealed)
        return StreamMarkdown(text, sealed, fixed, result)
    }
}
