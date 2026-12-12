package com.zhousl.aether.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import com.zhousl.aether.platform.LocalReduceMotion
import com.zhousl.aether.shared.resources.Res
import com.zhousl.aether.shared.resources.stream_latest
import com.zhousl.aether.ui.theme.AetherOnSurface
import com.zhousl.aether.ui.theme.AetherSurfaceHigh
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import org.jetbrains.compose.resources.stringResource

/** Both lists have a tiny end anchor. Only react to measured overflow, never a raw token. */
@Composable
fun FollowStreamEnd(state: LazyListState, following: Boolean) {
    LaunchedEffect(state, following) {
        if (!following) return@LaunchedEffect
        snapshotFlow {
            val layout = state.layoutInfo
            if (!state.canScrollForward || state.isScrollInProgress || layout.totalItemsCount == 0) null
            else {
                val tail = layout.visibleItemsInfo.lastOrNull()
                Triple(layout.totalItemsCount, tail?.index, (tail?.offset ?: 0) + (tail?.size ?: 0) - layout.viewportEndOffset)
            }
        }.conflate().collect { target ->
            if (target != null) {
                withFrameNanos { }
                val last = state.layoutInfo.totalItemsCount - 1
                if (last >= 0 && !state.isScrollInProgress && state.canScrollForward) {
                    state.scrollToItem(last)
                }
            }
        }
    }
}

@Composable
fun StreamLatestButton(modifier: Modifier, onClick: () -> Unit) {
    Surface(modifier = modifier.size(48.dp), shape = CircleShape, color = AetherSurfaceHigh, shadowElevation = 3.dp) {
        IconButton(onClick = onClick) {
            Icon(Icons.Rounded.ArrowDownward, stringResource(Res.string.stream_latest),
                modifier = Modifier.size(22.dp), tint = AetherOnSurface)
        }
    }
}

@Composable
fun Modifier.streamGrowth(enabled: Boolean): Modifier =
    if (!enabled || LocalReduceMotion.current) this
    else clipToBounds().animateContentSize(tween(StreamGrowthMillis, easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)))
