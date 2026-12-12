package com.zhousl.aether

import com.zhousl.aether.data.SessionExecutionState
import com.zhousl.aether.data.PendingSessionInput
import com.zhousl.aether.data.SessionFollowUpMode
import com.zhousl.aether.data.completePendingReconnectBlocks
import com.zhousl.aether.ui.AssistantResponseBlock
import com.zhousl.aether.ui.ChatToolInvocation
import com.zhousl.aether.ui.ReasoningTrace
import org.junit.Assert.*
import org.junit.Test

class RunActivityTest {
    private val task = SessionExecutionState("a", isRunning = true, activeTurnStartedAtMillis = 100L,
        activeResponseGroupId = "group")

    @Test fun stateTracksTransitionsWithoutLeakingTheResponse() {
        assertEquals(RunPhase.PREPARING, runPhase(task.copy(activeResponseGroupId = null)))
        assertEquals(RunPhase.THINKING, runPhase(task))
        val writing = task.copy(pendingAssistantText = "a private response")
        assertEquals(RunPhase.WRITING, runPhase(writing))
        val reasoning = writing.copy(pendingResponseBlocks = listOf(AssistantResponseBlock.Reasoning(
            "trace", ReasoningTrace("trace", rawText = "private data"))))
        assertEquals(RunPhase.THINKING, runPhase(reasoning))
        val tools = reasoning.copy(pendingToolInvocations = listOf(
            ChatToolInvocation("id", "read", "private/path", isRunning = true)))
        assertEquals(RunPhase.READ, runPhase(tools))
        assertEquals(RunPhase.RECONNECTING, runPhase(tools.copy(pendingStatusText = "Reconnecting... 2")))
        assertFalse(runActivity(listOf(tools), true).toString().contains("private"))
    }

    @Test fun fallbackToolNameIsNeverArbitraryText() {
        val tools = listOf(ChatToolInvocation("0", "user-defined", "sensitive", isRunning = true),
            ChatToolInvocation("1", "bash", "pwd", isRunning = false))
        assertEquals(RunPhase.TOOL, runPhase(task.copy(pendingToolInvocations = tools)))
        val active = runActivity(listOf(task.copy(pendingToolInvocations = tools)), true)!!
        assertFalse(active.toString().contains("user-defined"))
        assertEquals(2, active.toolCount)
    }

    @Test fun newestActiveTaskWinsAndStoppingItRestoresOlderTask() {
        val other = task.copy(sessionId = "b", activeTurnStartedAtMillis = 200L,
            pendingInputs = listOf(PendingSessionInput("id", SessionFollowUpMode.Queue, "draft", 1)))
        val both = runActivity(listOf(task, other), true)!!
        assertEquals("b", both.sessionId)
        assertEquals(2, both.activeCount)
        assertEquals(1, both.queued)
        assertEquals("a", runActivity(listOf(task, other.copy(isRunning = false)), true)!!.sessionId)
        assertNull(runActivity(listOf(task.copy(isRunning = false)), true))
    }

    @Test fun disabledBackgroundHonorsOnlyRequiredPhoneJobs() {
        assertNull(runActivity(listOf(task), false))
        val phone = task.copy(sessionId = "phone", phoneUseEnabled = true)
        val shown = runActivity(listOf(task, phone), false)!!
        assertEquals("phone", shown.sessionId)
        assertEquals(1, shown.activeCount)
    }

    @Test fun staleActionCannotStopTheFollowingTurn() {
        assertTrue(matchesRunningTurn(task, "a", 100, "group"))
        assertFalse(matchesRunningTurn(task, "a", 99, "group"))
        assertFalse(matchesRunningTurn(task, "a", 100, "stale"))
        assertFalse(matchesRunningTurn(task, "b", 100, "group"))
        assertFalse(matchesRunningTurn(task.copy(isRunning = false), "a", 100, "group"))
        assertFalse(matchesRunningTurn(null, "a", 100, "group"))
    }

    @Test fun monotonicTimerSurvivesWallClockJumpsAndResetsForNewTask() {
        val clock = ActivityClock()
        val activity = runActivity(listOf(task), true)!!
        assertEquals(100L, clock.elapsed(activity, 200, 150))
        assertEquals(200L, clock.elapsed(activity, 10_000, 250))
        assertEquals(0L, clock.elapsed(activity.copy(startedAt = 20_000), 12_000, 260))
        assertEquals("0:00", chipElapsed(-1))
        assertEquals("1:02", chipElapsed(62_100))
        assertEquals("1:00:05", chipElapsed(3_605_000))
        assertTrue(chipElapsed(Long.MAX_VALUE).length <= 7)
    }

    @Test fun tenThousandTokensAreNotTenThousandNotificationUpdates() {
        val regular = mutableSetOf<NotificationKey>()
        val screenOff = mutableSetOf<NotificationKey>()
        val chip = mutableSetOf<NotificationKey>()
        repeat(10_000) { tick ->
            val display = runActivity(listOf(task.copy(pendingAssistantText = "delta $tick")), true)!!
            regular += notificationKey(display, false, true, tick.toLong())
            screenOff += notificationKey(display, true, false, tick.toLong())
            chip += notificationKey(display, true, true, tick.toLong())
        }
        assertEquals(1, regular.size)
        assertEquals(1, screenOff.size)
        assertEquals(10, chip.size)
    }

    @Test fun unchangedToolHistoryDoesNotAllocateAReplacementList() {
        val history = listOf(AssistantResponseBlock.Text("a", "b"))
        assertSame(history, completePendingReconnectBlocks(history))
        val status = AssistantResponseBlock.Status("r", "Reconnecting... 2")
        val resumed = completePendingReconnectBlocks(history + status)
        assertEquals("Reconnected 2", (resumed.last() as AssistantResponseBlock.Status).text)
        assertEquals("Reconnecting... 2", status.text)
    }
}
