package com.zhousl.aether

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.PowerManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RunNotificationTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val task = RunActivity("private-id", 1234L, RunPhase.READ, 2, 3, 4, "group")

    @Test fun olderAndroidUsesOngoingChronometerAndOnlyOneStopButton() {
        val controller = AetherNotificationController(app)
        controller.ensureChannels()
        val card = controller.running(task, 3600L, true)
        assertEquals(ForegroundChannelId, card.channelId)
        assertTrue(card.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(Notification.VISIBILITY_PRIVATE, card.visibility)
        assertTrue(card.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertFalse(card.extras.getBoolean("android.requestPromotedOngoing"))
        assertEquals(1, card.actions.size)
        assertFalse(card.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(task.sessionId))
        assertNotNull(card.contentIntent)
    }

    @Test @Config(sdk = [36]) fun nativePromotionRequestAndPreviewAreDifferentFromTheRunningJob() {
        val controller = AetherNotificationController(app)
        controller.ensureChannels()
        val running = controller.running(task, 2000L, true)
        assertTrue(running.extras.getBoolean("android.requestPromotedOngoing"))
        assertEquals(Notification.ProgressStyle::class.java.name, running.extras.getString(Notification.EXTRA_TEMPLATE))
        assertEquals(1, running.actions.size)
        val preview = controller.running(null, 0, true, preview = true)
        assertEquals(10_000L, preview.timeoutAfter)
        assertTrue(preview.actions.isNullOrEmpty())
        assertFalse(controller.running(task, 0, false).extras.getBoolean("android.requestPromotedOngoing"))
    }

    @Test fun taskLeaseReleasesImmediatelyWhenForegroundOrIdle() {
        val manager = requireNotNull(app.getSystemService(PowerManager::class.java))
        val lease = RunCpuLease(manager)
        lease.update(true)
        val held = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        assertNotNull(held)
        assertTrue(held.isHeld)
        lease.update(true)
        lease.update(false)
        assertFalse(held.isHeld)
        lease.close()
        assertFalse(held.isHeld)
    }

    @Test fun preferencesSurviveServiceRecreationWithoutChangingMainChatSettings() {
        val settings = RunControls(app)
        settings.update(RunOptions(island = false, awake = true))
        assertEquals(settings.options.value, RunControls(app).options.value)
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(false)
        assertEquals(IslandCapability.NOTIFICATIONS_OFF, islandCapability(app))
        assertEquals(RunPreview.BLOCKED, AetherNotificationController(app).preview(true))
    }
}
