package com.zhousl.aether.ui

data class DeliveryRows(val rows: List<List<String>>, val truncated: Boolean)

/** Bound both layout dimensions. Preserve escaped quotes, embedded newlines and empty cells. */
fun deliveryRows(text: String, delimiter: Char): DeliveryRows {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var cut = false
    var i = 0
    fun endCell() {
        if (row.size < 100) row.add(cell.toString()) else cut = true
        cell.clear()
    }
    fun endRow() {
        endCell()
        rows.add(row)
        row = mutableListOf()
    }
    while (i < text.length) {
        if (rows.size >= 1000) { cut = true; break }
        val c = text[i++]
        when {
            c == '"' && quoted && text.getOrNull(i) == '"' -> {
                i++
                if (cell.length < 4096) cell.append('"') else cut = true
            }
            c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
            !quoted && c == delimiter -> endCell()
            !quoted && (c == '\n' || c == '\r') -> {
                if (c == '\r' && text.getOrNull(i) == '\n') i++
                endRow()
            }
            cell.length < 4096 -> cell.append(c)
            else -> cut = true
        }
    }
    if (row.isNotEmpty() || cell.isNotEmpty() || text.endsWith('"')) {
        if (rows.size < 1000) endRow() else cut = true
    }
    return DeliveryRows(rows, cut || quoted)
}
