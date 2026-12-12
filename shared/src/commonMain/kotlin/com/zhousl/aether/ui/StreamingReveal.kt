package com.zhousl.aether.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import com.zhousl.aether.platform.LocalReduceMotion
import androidx.compose.runtime.SideEffect
import kotlinx.coroutines.channels.Channel
import kotlin.time.TimeSource

internal const val StreamingSourceTag = "aether-markdown-source"

@Stable
private class StreamingRevealState(seed: String) {
    val timeline = StreamingRevealTimeline(seed)
    val signals = Channel<Unit>(Channel.CONFLATED)
    var text by mutableStateOf(seed)
    var frameMillis by mutableLongStateOf(0L)
    var batches by mutableStateOf(emptyList<StreamingRevealBatch>())
    private val epoch = TimeSource.Monotonic.markNow()
    private fun now() = epoch.elapsedNow().inWholeMilliseconds

    fun accept(value: String) {
        if (timeline.source == value) return
        val time = now()
        timeline.update(value, time)
        publish(time)
        signals.trySend(Unit)
    }

    private fun publish(time: Long) {
        text = timeline.visibleText
        batches = timeline.batches
        frameMillis = time
    }

    // One driver per live block. A burst updates the pending value, not the lifetime of the frame loop.
    suspend fun drive() {
        while (true) {
            signals.receive()
            while (timeline.hasWork()) {
                val wait = timeline.delayUntilWork(now())
                if (wait > 0) {
                    // A structural flush or fresh word can arrive while a long document is idle.
                    kotlinx.coroutines.withTimeoutOrNull(wait) { signals.receive() }
                } else withFrameMillis { }
                val time = now()
                timeline.advance(time)
                publish(time)
            }
        }
    }
}

private val LocalStreamingReveal = compositionLocalOf<StreamingRevealState?> { null }
private val LocalStreamPrefixes = compositionLocalOf<StreamPrefixCache?> { null }

@Composable
internal fun isLiveStreamPresentation(): Boolean = LocalStreamingReveal.current != null

internal val LocalStreamMarkdownHistory = compositionLocalOf<StreamMarkdownHistory?> { null }

@Composable
fun StreamingRevealHost(conversationKey: String, content: @Composable () -> Unit) {
    val prefixes = remember(conversationKey) { StreamPrefixCache() }
    val history = remember(conversationKey) { StreamMarkdownHistory() }
    CompositionLocalProvider(
        LocalStreamPrefixes provides prefixes,
        LocalStreamMarkdownHistory provides history,
        content = content,
    )
}

@Composable
fun StreamingRevealContent(
    source: String,
    isStreaming: Boolean = true,
    streamKey: String = "",
    content: @Composable (String) -> Unit,
) {
    // MarkdownContent is also used inside the live stream. Keep the outer drawing context intact.
    if (!isStreaming || LocalReduceMotion.current) {
        content(source)
        return
    }
    val normalized = remember(source) { source.replace("\r\n", "\n") }
    val cache = LocalStreamPrefixes.current
    val state = remember(streamKey, cache) {
        StreamingRevealState(cache?.seed(streamKey, normalized).orEmpty())
    }
    val displayed = state.text
    SideEffect {
        cache?.remember(streamKey, displayed)
        state.accept(normalized)
    }
    LaunchedEffect(state) { state.drive() }
    CompositionLocalProvider(LocalStreamingReveal provides state) { content(displayed) }
}

/** Source mappings survive removal of Markdown delimiters and link destinations. */
fun AnnotatedString.Builder.appendStreamingSource(text: String, sourceOffset: Int) {
    if (text.isEmpty()) return
    val start = length
    append(text)
    addStringAnnotation(StreamingSourceTag, sourceOffset.toString(), start, length)
}

internal fun streamingDisplayRanges(text: AnnotatedString, sourceRange: IntRange): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    for (annotation in text.getStringAnnotations(StreamingSourceTag, 0, text.length)) {
        val sourceStart = annotation.item.toIntOrNull() ?: continue
        val start = maxOf(sourceStart, sourceRange.first)
        val end = minOf(sourceStart + annotation.end - annotation.start, sourceRange.last + 1)
        if (end <= start) continue
        val displayStart = annotation.start + start - sourceStart
        val displayEnd = annotation.start + end - sourceStart
        if (ranges.lastOrNull()?.last?.plus(1) == displayStart) {
            ranges[ranges.lastIndex] = ranges.last().first until displayEnd
        } else ranges += displayStart until displayEnd
    }
    return ranges
}

// Walk sorted source spans and sorted append batches once, not once per word.
internal fun streamingMasks(
    text: AnnotatedString,
    active: List<StreamingRevealBatch>,
): List<Pair<StreamingRevealBatch, IntRange>> {
    if (active.isEmpty()) return emptyList()
    val masks = mutableListOf<Pair<StreamingRevealBatch, IntRange>>()
    var cursor = 0
    var previousStart = -1
    for (span in text.getStringAnnotations(StreamingSourceTag, 0, text.length)) {
        val start = span.item.toIntOrNull() ?: continue
        if (start < previousStart) cursor = 0
        previousStart = start
        val end = start + span.end - span.start
        while (cursor < active.size && active[cursor].range.last < start) cursor++
        var i = cursor
        while (i < active.size && active[i].range.first < end) {
            val word = active[i++]
            val from = span.start + maxOf(start, word.range.first) - start
            val to = span.start + minOf(end, word.range.last + 1) - start
            if (from >= to) continue
            val prior = masks.lastOrNull()
            if (prior != null && prior.first == word && prior.second.last + 1 == from) {
                masks[masks.lastIndex] = word to (prior.second.first until to)
            } else masks.add(word to (from until to))
        }
    }
    return masks
}

@Composable
fun RevealingMarkdownText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    onClick: ((Int) -> Unit)? = null,
) {
    val state = LocalStreamingReveal.current
    if (state == null) {
        if (onClick == null) BasicText(text, modifier = modifier, style = style)
        else {
            @Suppress("DEPRECATION")
            ClickableText(text, modifier = modifier, style = style, onClick = onClick)
        }
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val paint = remember { Paint() }
    val maskRanges by remember(text, state) {
        // A completed paragraph stays empty as the active batch moves down the document.
        androidx.compose.runtime.derivedStateOf(androidx.compose.runtime.structuralEqualityPolicy()) {
            streamingMasks(text, state.batches)
        }
    }
    val maskCache = remember(text, maskRanges) { StreamingTextMaskCache() }
    val revealModifier = if (maskRanges.isEmpty()) modifier else modifier.drawWithContent {
        val now = state.frameMillis
        if (maskRanges.none { it.first.alpha(now) < 1f }) {
            drawContent()
        } else if (layout?.layoutInput?.text != text) {
            // A stale layout must not hide a complete frame while Markdown reflows.
            drawContent()
        } else {
            val masks = maskCache.paths(requireNotNull(layout), maskRanges)
            // Mask alpha, preserving link colors, bold text, code backgrounds and selection.
            drawIntoCanvas { it.saveLayer(Rect(0f, 0f, size.width, size.height), paint) }
            drawContent()
            for ((batch, path) in masks) {
                val alpha = batch.alpha(now)
                if (alpha < 1f) drawPath(path, Color.Black, alpha = 1f - alpha, blendMode = BlendMode.DstOut)
            }
            drawIntoCanvas { it.restore() }
        }
    }
    if (onClick == null) {
        BasicText(text, modifier = revealModifier, style = style, onTextLayout = { layout = it })
    } else {
        @Suppress("DEPRECATION")
        ClickableText(text, modifier = revealModifier, style = style, onTextLayout = { layout = it }, onClick = onClick)
    }
}

private class StreamingTextMaskCache {
    private var layout: TextLayoutResult? = null
    private var masks = emptyList<Pair<StreamingRevealBatch, Path>>()
    fun paths(currentLayout: TextLayoutResult, ranges: List<Pair<StreamingRevealBatch, IntRange>>): List<Pair<StreamingRevealBatch, Path>> {
        if (layout !== currentLayout) {
            layout = currentLayout
            masks = ranges.map { (batch, range) -> batch to currentLayout.getPathForRange(range.first, range.last + 1) }
        }
        return masks
    }
}

/** Apply before backgrounds/padding so a code block's entire surface fades as one unit. */
@Composable
fun Modifier.streamingBlockReveal(sourceOffset: Int): Modifier {
    val state = LocalStreamingReveal.current ?: return this
    return graphicsLayer { alpha = state.timeline.alphaAt(sourceOffset, state.frameMillis) }
}
