package com.zhousl.aether.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** Small and completed blocks retain synchronous layout. A long live block has one parse worker.
 * Its immutable checkpoint keeps closed paragraphs, with absolute source offsets for inline masks.
 */
@Composable
fun <T> rememberStreamMarkdown(
    text: String,
    sourceOffset: Int = 0,
    parse: (String, Int) -> List<T>,
): List<T> {
    if (!isLiveStreamPresentation()) {
        val history = LocalStreamMarkdownHistory.current
        return remember(history, text, sourceOffset, parse) {
            history?.parse(text, sourceOffset, parse) ?: parse(text, sourceOffset)
        }
    }
    val latest by rememberUpdatedState(text)
    var checkpoint by remember(sourceOffset, parse) { mutableStateOf(StreamMarkdown<T>()) }
    if (text.length < 1_500) {
        val parsed = remember(text, sourceOffset, parse) { parse(text, sourceOffset) }
        androidx.compose.runtime.SideEffect {
            if (checkpoint.source != text) checkpoint = StreamMarkdown.initial(text, parsed)
        }
        return parsed
    }
    LaunchedEffect(sourceOffset, parse) {
        snapshotFlow { latest }.conflate().collect { candidate ->
            val previous = checkpoint
            val next = withContext(Dispatchers.Default) {
                previous.next(candidate) { tail, offset -> parse(tail, sourceOffset + offset) }
            }
            // Advancing to a valid prefix is OK; publishing a superseded attempt is not.
            if (latest.startsWith(candidate)) checkpoint = next
        }
    }
    return if (text.startsWith(checkpoint.source)) checkpoint.blocks else emptyList()
}
