package com.zhousl.aether

import com.zhousl.aether.data.SessionExecutionState
import com.zhousl.aether.ui.AssistantResponseBlock

/** No prompt, chat title, tool arguments, file names or model output cross the lock screen. */
internal enum class RunPhase { PREPARING, THINKING, WRITING, RECONNECTING, SHELL, READ, WRITE, SEARCH, BROWSER, PHONE, TOOL }

internal data class RunActivity(
    val sessionId: String,
    val startedAt: Long,
    val phase: RunPhase,
    val activeCount: Int,
    val queued: Int,
    val toolCount: Int,
    val groupId: String,
)

internal fun matchesRunningTurn(state: SessionExecutionState?, id: String, start: Long, group: String): Boolean =
    state != null && state.isRunning && state.sessionId == id && start > 0L &&
        state.activeTurnStartedAtMillis == start && group.isNotBlank() && state.activeResponseGroupId == group

internal fun runPhase(state: SessionExecutionState): RunPhase {
    val last = state.pendingResponseBlocks.lastOrNull()
    if (state.pendingStatusText.startsWith("Reconnecting", true) ||
        (last is AssistantResponseBlock.Status && last.text.startsWith("Reconnecting", true))) {
        return RunPhase.RECONNECTING
    }
    val tool = state.pendingToolInvocations.lastOrNull { it.isRunning }
    if (tool != null) return when (tool.toolName.lowercase()) {
        "bash", "shell", "shell_execute", "fetch_bash_output" -> RunPhase.SHELL
        "read", "file_read", "read_image", "ls" -> RunPhase.READ
        "edit", "write", "file_write", "file_edit" -> RunPhase.WRITE
        "find", "grep", "web_search", "search" -> RunPhase.SEARCH
        "browser", "browser_use", "chrome" -> RunPhase.BROWSER
        "agent_display" -> RunPhase.PHONE
        else -> RunPhase.TOOL
    }
    return when {
        last is AssistantResponseBlock.Reasoning && last.trace.completedAtMillis == null -> RunPhase.THINKING
        state.pendingAssistantText.isNotEmpty() -> RunPhase.WRITING
        state.pendingStatusDetail.contains("Python 3") -> RunPhase.PREPARING
        state.activeResponseGroupId == null && last == null && state.pendingStatusText.isEmpty() -> RunPhase.PREPARING
        else -> RunPhase.THINKING
    }
}

/** Pick the most recently started eligible task, not the session that happened to emit the last token. */
internal fun runActivity(states: Collection<SessionExecutionState>, keepInBackground: Boolean): RunActivity? {
    var focus: SessionExecutionState? = null
    var count = 0
    var queued = 0
    for (state in states) {
        if (!state.isRunning || (!keepInBackground && !state.phoneUseEnabled)) continue
        count++
        queued += state.pendingInputs.size
        val previous = focus
        if (previous == null || (state.activeTurnStartedAtMillis ?: 0) > (previous.activeTurnStartedAtMillis ?: 0)) {
            focus = state
        }
    }
    val active = focus ?: return null
    return RunActivity(active.sessionId, active.activeTurnStartedAtMillis ?: 0, runPhase(active), count,
        queued, active.pendingToolInvocations.size, active.activeResponseGroupId.orEmpty())
}

internal fun chipElapsed(elapsedMillis: Long): String {
    val seconds = (elapsedMillis / 1000L).coerceAtLeast(0)
    val hours = seconds / 3600
    val minutes = (seconds / 60) % 60
    val secs = (seconds % 60).toString().padStart(2, '0')
    return when {
        hours >= 10 -> "${hours.coerceAtMost(999)}h+"
        hours > 0 -> "$hours:${minutes.toString().padStart(2, '0')}:$secs"
        else -> "$minutes:$secs"
    }
}

/** Fixed monotonic anchor even if the system wall clock changes during an existing run. */
internal class ActivityClock {
    private var id = ""
    private var wallStart = Long.MIN_VALUE
    private var anchor = 0L
    fun elapsed(activity: RunActivity, wall: Long, uptime: Long): Long {
        if (id != activity.sessionId || wallStart != activity.startedAt) {
            id = activity.sessionId
            wallStart = activity.startedAt
            val age = if (wallStart in 1..wall) (wall - wallStart).coerceAtMost(uptime) else 0L
            anchor = uptime - age
        }
        return (uptime - anchor).coerceAtLeast(0L)
    }
}

/** System chronometers tick by themselves; only a visible Live Update needs short-text updates. */
internal data class NotificationKey(val task: RunActivity, val promoted: Boolean, val seconds: Long?)

internal fun notificationKey(task: RunActivity, promoted: Boolean, interactive: Boolean, elapsed: Long): NotificationKey =
    NotificationKey(task, promoted, if (promoted && interactive) elapsed.coerceAtLeast(0) / 1000L else null)
