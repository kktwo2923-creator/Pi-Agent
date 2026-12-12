package com.zhousl.aether.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTurnSelectionTest {
    private fun request(engine: ChatEngine) = SessionTurnRequest(
        sessionId = "thread", settings = AppSettings(chatEngine = engine), requestMessages = emptyList(),
        selectedSkillIds = listOf("writer"), activeSkills = emptyList(),
        activeMcpServerIds = listOf("selected"), agentModeEnabled = true, chromeEnabled = true,
    )

    @Test fun piKeepsTheSelection() {
        val pi = request(ChatEngine.Pi)
        assertSame(pi, pi.forSelectedEngine())
    }

    @Test fun switchingIsScopedToTheTurnAndDoesNotClearSavedChoices() {
        val saved = request(ChatEngine.FreeHand)
        val actual = saved.forSelectedEngine()
        assertFalse(actual.agentModeEnabled)
        assertFalse(actual.chromeEnabled)
        assertTrue(actual.activeMcpServerIds.isEmpty())
        assertEquals(saved.selectedSkillIds, actual.selectedSkillIds)
        assertEquals(saved.settings, actual.settings)
        assertTrue(saved.agentModeEnabled && saved.chromeEnabled)
        assertEquals(listOf("selected"), saved.activeMcpServerIds)
        assertEquals(actual, actual.forSelectedEngine())
    }
}
