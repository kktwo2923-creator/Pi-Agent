package com.zhousl.aether

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat

internal const val ForegroundChannelId = "aether_background_runs"
private const val CompletionChannelId = "aether_completed_runs"
const val ForegroundNotificationId = 1001
private const val PreviewId = 1002
private const val StopAction = "com.zhousl.aether.STOP_ACTIVE_TURN"

class RunStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != StopAction) return
        val target = intent.getStringExtra("session") ?: return
        val start = intent.getLongExtra("start", 0)
        val group = intent.getStringExtra("group") ?: return
        val runtime = context.aetherRuntime
        val manager = runtime.sessionExecutionManager
        val current = manager.executionStates.value[target] ?: return
        if (!matchesRunningTurn(current, target, start, group)) return
        manager.pauseSession(target)
    }
}

internal enum class RunPreview { LIVE, STANDARD, BLOCKED }

class AetherNotificationController(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
    private val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    private val open by lazy {
        PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }, flags)
    }

    fun ensureChannels() {
        val running = NotificationChannel(ForegroundChannelId, context.getString(R.string.run_channel),
            NotificationManager.IMPORTANCE_LOW).apply {
            description = context.getString(R.string.run_channel_desc)
            setShowBadge(false)
        }
        val completed = NotificationChannel(CompletionChannelId, context.getString(R.string.run_completion),
            NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = context.getString(R.string.run_completion_desc)
        }
        manager.createNotificationChannels(listOf(running, completed))
    }

    private fun stopIntent(activity: RunActivity): PendingIntent {
        val intent = Intent(context, RunStopReceiver::class.java).apply {
            action = StopAction
            // PendingIntent identity excludes extras. Include the unique group so a stale tap
            // can never stop a new turn of the same chat, including a queued follow-up.
            data = Uri.Builder().scheme("twoagent-internal").authority("stop")
                .appendPath(activity.sessionId).appendPath(activity.groupId).build()
            putExtra("session", activity.sessionId)
            putExtra("group", activity.groupId)
            putExtra("start", activity.startedAt)
        }
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    internal fun running(activity: RunActivity?, elapsed: Long, promote: Boolean, preview: Boolean = false): Notification {
        val phase = activity?.phase ?: RunPhase.PREPARING
        val label = when (phase) {
            RunPhase.PREPARING -> R.string.run_preparing
            RunPhase.THINKING -> R.string.run_thinking
            RunPhase.WRITING -> R.string.run_writing
            RunPhase.RECONNECTING -> R.string.run_reconnecting
            RunPhase.SHELL -> R.string.run_shell
            RunPhase.READ -> R.string.run_read
            RunPhase.WRITE -> R.string.run_write
            RunPhase.SEARCH -> R.string.run_search
            RunPhase.BROWSER -> R.string.run_browser
            RunPhase.PHONE -> R.string.run_phone
            RunPhase.TOOL -> R.string.run_tool
        }
        val icon = when (phase) {
            RunPhase.THINKING, RunPhase.PREPARING -> R.drawable.ic_run_thinking
            RunPhase.WRITING -> R.drawable.ic_run_writing
            RunPhase.RECONNECTING -> R.drawable.ic_run_reconnecting
            else -> R.drawable.ic_run_tool
        }
        val title = if (preview) context.getString(R.string.run_preview_title)
            else context.getString(R.string.run_session, context.getString(label))
        val detail = when {
            preview -> context.getString(R.string.run_preview_desc)
            activity == null -> context.getString(R.string.run_open)
            else -> context.getString(R.string.run_detail, activity.activeCount, activity.queued, activity.toolCount)
        }
        val builder = Notification.Builder(context, ForegroundChannelId)
            .setSmallIcon(icon).setContentTitle(title).setContentText(detail)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setShowWhen(activity != null || preview).setWhen(System.currentTimeMillis() - elapsed)
            .setUsesChronometer(activity != null || preview)
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (preview) builder.setTimeoutAfter(10_000L)
        if (!preview && activity != null && activity.startedAt > 0 && activity.groupId.isNotEmpty()) {
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
                context.getString(R.string.run_stop), stopIntent(activity)).build())
        }
        if (promote && Build.VERSION.SDK_INT >= 36) {
            return runCatching { this.promote(builder, elapsed, preview) }
                .getOrElse { running(activity, elapsed, false, preview) }
        }
        return builder.build()
    }

    @RequiresApi(36)
    private fun promote(builder: Notification.Builder, elapsed: Long, preview: Boolean): Notification {
        val style = Notification.ProgressStyle().addProgressSegment(Notification.ProgressStyle.Segment(100))
            .setStyledByProgress(false).setProgressIndeterminate(true)
        return builder.setStyle(style).setColorized(false)
            .setShortCriticalText(if (preview) "2Agent" else chipElapsed(elapsed))
            .addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) }).build()
    }

    internal fun refresh(notification: Notification) {
        manager.notify(ForegroundNotificationId, notification)
    }

    internal fun preview(enabled: Boolean): RunPreview {
        val capability = islandCapability(context)
        if (capability == IslandCapability.NOTIFICATIONS_OFF || capability == IslandCapability.CHANNEL_OFF) {
            return RunPreview.BLOCKED
        }
        val live = enabled && capability == IslandCapability.AVAILABLE
        return runCatching {
            val sample = running(null, 0, live, preview = true)
            manager.notify(PreviewId, sample)
            if (live && sample.extras.getBoolean("android.requestPromotedOngoing")) RunPreview.LIVE else RunPreview.STANDARD
        }.getOrDefault(RunPreview.BLOCKED)
    }

    fun notifyCompletion(sessionId: String, sessionTitle: String, summary: String, failed: Boolean) {
        if (!manager.areNotificationsEnabled()) return
        val title = context.getString(if (failed) R.string.run_failed else R.string.run_finished)
        val body = sessionTitle.ifBlank { context.getString(R.string.run_open) }
        val notification = NotificationCompat.Builder(context, CompletionChannelId)
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                if (summary.isNotBlank()) "$body\n${summary.take(512)}" else body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true).setContentIntent(open).build()
        // Use a tag, not a hash-only id which can overwrite a running service or preview.
        runCatching { manager.notify("completed:$sessionId", 1003, notification) }
    }
}
