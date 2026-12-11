package com.zhousl.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SubagentInvocationInfoTest {
    @Test
    fun parsesBackgroundLaunchWithoutTreatingInstructionsAsResult() {
        val invocation = ChatToolInvocation(
            id = "call-1",
            toolName = "Agent",
            argumentsJson = """{"description":"Port patch","subagent_type":"general-purpose","prompt":"Do the work","run_in_background":true}""",
            outputJson = """Agent started in background.
Agent ID: 12271a6c-6b0c-4b7
Type: Agent
Description: Port patch

You will be notified when this agent completes.""",
            isRunning = false,
        )

        val info = subagentInvocationInfo(invocation)

        assertEquals("general-purpose", info.type)
        assertEquals("Port patch", info.description)
        assertEquals("Do the work", info.prompt)
        assertTrue(info.background)
        assertTrue(info.startedInBackground)
        assertEquals("12271a6c-6b0c-4b7", info.agentId)
        assertEquals("", info.result)
    }

    @Test
    fun parsesForegroundResult() {
        val invocation = ChatToolInvocation(
            id = "call-2",
            toolName = "Agent",
            argumentsJson = """{"description":"Check tree","subagent_type":"Explore"}""",
            outputJson = """{"result":"Found three files."}""",
            isRunning = false,
        )

        val info = subagentInvocationInfo(invocation)

        assertFalse(info.background)
        assertFalse(info.startedInBackground)
        assertEquals("Found three files.", info.result)
    }
}
