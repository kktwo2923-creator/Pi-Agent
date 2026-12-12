package com.zhousl.aether.ui

/** A link, not proof that the file exists. No directory walk or file reads until the user taps it. */
internal data class ChatDelivery(val path: String, val label: String) {
    val name: String get() = path.substringAfterLast('/')

    fun matches(query: String): Boolean {
        val term = query.trim()
        return path.contains(term, ignoreCase = true) || label.contains(term, ignoreCase = true)
    }
}

internal data class ChatDeliveries(val files: List<ChatDelivery>, val limited: Boolean)

private const val MaxFiles = 100
private const val MaxChars = 1_000_000
private const val MaxDestination = 4096
private const val MaxLabel = 256

/** Inputs are visible, completed assistant messages, newest first. Keep link order inside one reply. */
internal fun chatDeliveries(
    replies: List<String>, workspace: String, otherWorkspace: String? = null,
): ChatDeliveries {
    val files = linkedMapOf<String, ChatDelivery>()
    var remaining = MaxChars
    for (reply in replies) {
        if (remaining == 0) return ChatDeliveries(files.values.toList(), true)
        val text = reply.take(remaining)
        remaining -= text.length
        for ((label, raw) in deliveryDestinations(text)) {
            val path = deliveryFilePath(raw, workspace, otherWorkspace) ?: continue
            if (path in files) continue
            if (files.size == MaxFiles) return ChatDeliveries(files.values.toList(), true)
            files[path] = ChatDelivery(path, label.trim())
        }
        if (text.length != reply.length) return ChatDeliveries(files.values.toList(), true)
    }
    return ChatDeliveries(files.values.toList(), false)
}

// Only explicit inline Markdown links/images. Never interpret examples inside code as deliveries.
private fun deliveryDestinations(text: String): Sequence<Pair<String, String>> = sequence {
    var fence = ""
    for (line in text.lineSequence()) {
        val content = line.trimStart()
        if (fence.isNotEmpty()) {
            if (content.startsWith(fence) && content.trimEnd().all { it == fence[0] }) fence = ""
            continue
        }
        if (content.startsWith("```") || content.startsWith("~~~")) {
            fence = content.takeWhile { it == content[0] }
            continue
        }
        if (line.startsWith("    ") || line.startsWith('\t')) continue
        var i = 0
        var ticks = 0
        var labelStart = -1
        while (i < line.length) {
            val c = line[i++]
            if (c == '`') {
                val start = i - 1
                while (line.getOrNull(i) == '`') i++
                if (ticks == 0) ticks = i - start else if (i - start == ticks) ticks = 0
                continue
            }
            if (ticks != 0) continue
            if (c == '\\') { i++; continue }
            if (c == '[') labelStart = i
            if (c != ']' || labelStart < 0 || line.getOrNull(i) != '(') continue
            val start = labelStart
            labelStart = -1
            if (i - 1 - start > MaxLabel) continue
            val destination = readDestination(line, i + 1) ?: continue
            yield(line.substring(start, i - 1) to destination.first.replace("&amp;", "&"))
            i = destination.second
        }
    }
}

private fun readDestination(line: String, start: Int): Pair<String, Int>? {
    val limit = minOf(line.length, start + MaxDestination)
    var i = start
    while (i < limit && line[i].isWhitespace()) i++
    if (i >= limit) return null
    val value = StringBuilder()
    val bracketed = line[i] == '<'
    if (bracketed) i++
    var depth = 0
    while (i < limit) {
        val c = line[i]
        if (c == '\\' && i + 1 < limit && line[i + 1] in "()<>\\") {
            value.append(line[i + 1]); i += 2; continue
        }
        if (bracketed) {
            if (c == '>') break
        } else {
            if (c.isWhitespace() || (c == ')' && depth == 0)) break
            if (c == '(') depth++
            if (c == ')') depth--
        }
        value.append(c)
        i++
    }
    if (depth != 0 || value.isEmpty() || i >= limit) return null
    if (bracketed) i++
    val titleStart = i
    while (i < limit && line[i].isWhitespace()) i++
    if (titleStart != i && i < limit && line[i] in "\"'") {
        val quote = line[i++]
        while (i < limit && line[i] != quote) i++
        i++
        while (i < limit && line[i].isWhitespace()) i++
    }
    if (i >= limit || line[i] != ')') return null
    return value.toString() to i + 1
}
