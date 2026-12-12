package com.zhousl.aether

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RunOptions(val island: Boolean = true, val awake: Boolean = true)

/** These two controls depend on this device, not on the chosen provider or synced chat settings. */
internal class RunControls(context: Context) {
    private val prefs = context.getSharedPreferences("run_controls", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(RunOptions(prefs.getBoolean("island", true), prefs.getBoolean("awake", true)))
    val options = state.asStateFlow()
    fun update(options: RunOptions) {
        prefs.edit().putBoolean("island", options.island).putBoolean("awake", options.awake).apply()
        state.value = options
    }
}

internal enum class IslandCapability { AVAILABLE, OS_TOO_OLD, NOTIFICATIONS_OFF, CHANNEL_OFF, NOT_PROMOTED }

internal fun islandCapability(context: Context): IslandCapability {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return IslandCapability.NOTIFICATIONS_OFF
    return runCatching {
        when {
            !nm.areNotificationsEnabled() -> IslandCapability.NOTIFICATIONS_OFF
            (nm.getNotificationChannel(ForegroundChannelId)?.importance ?: NotificationManager.IMPORTANCE_LOW) <
                NotificationManager.IMPORTANCE_LOW -> IslandCapability.CHANNEL_OFF
            Build.VERSION.SDK_INT < 36 -> IslandCapability.OS_TOO_OLD
            !nm.canPostPromotedNotifications() -> IslandCapability.NOT_PROMOTED
            else -> IslandCapability.AVAILABLE
        }
    }.getOrDefault(IslandCapability.NOT_PROMOTED)
}

/** Acquired only for actual work, never to keep an idle process resident. Each lease self-expires. */
internal class RunCpuLease(private val power: PowerManager?) {
    private var lock: PowerManager.WakeLock? = null
    private var renewAfter = 0L
    fun update(needed: Boolean) {
        if (!needed) return close()
        val now = SystemClock.elapsedRealtime()
        if (now < renewAfter) return
        runCatching {
            val current = lock ?: power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "2Agent:ActiveTurn")
                ?.apply { setReferenceCounted(false) }?.also { lock = it } ?: return
            current.acquire(120_000L)
            renewAfter = now + 90_000L
        }.onFailure { renewAfter = now + 60_000L }
    }
    fun close() {
        val held = lock ?: return
        lock = null
        renewAfter = 0L
        runCatching { if (held.isHeld) held.release() }
    }
}
