package com.zhousl.aether

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private data class ServiceInputs(val task: RunActivity?, val options: RunOptions, val foreground: Boolean)

class AetherForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val cpu by lazy { RunCpuLease(power) }
    private val clock = ActivityClock()
    private var active = false
    private var observer: Job? = null
    private var latest: ServiceInputs? = null
    private var idle: Job? = null
    private var refreshJob: Job? = null
    private var promotion = false
    private var nextProbe = 0L
    private var lastUpdate = 0L
    private var lastKey: NotificationKey? = null
    private var lastStart = 0

    override fun onCreate() {
        super.onCreate()
        startRequested.set(true)
        // Enter foreground once, before waiting for the asynchronous preference store.
        val initial = aetherRuntime.notificationController.running(null, 0, false)
        try {
            ServiceCompat.startForeground(this, ForegroundNotificationId, initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            active = true
        } catch (e: RuntimeException) {
            startRequested.set(false)
            aetherRuntime.diagnosticLogger.exception(category = "session", event = "foreground_entry_failed", throwable = e)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (!active) { stopSelfResult(startId); return START_NOT_STICKY }
        startRequested.set(true)
        if (observer == null) {
            val runtime = aetherRuntime
            observer = scope.launch {
                // The notification does not subscribe to the chat DB. Text, token and tool output
                // deltas with the same phase collapse before reaching the main-thread renderer.
                val status = combine(runtime.sessionExecutionManager.executionStates,
                    runtime.settingsRepository.settings.map { it.keepTasksRunningInBackground }.distinctUntilChanged()
                ) { states, enabled -> runActivity(states.values, enabled) }
                    .distinctUntilChanged().flowOn(Dispatchers.Default)
                combine(status, runtime.runControls.options, runtime.appForegroundTracker.isForeground) { task, options, foreground ->
                    ServiceInputs(task, options, foreground)
                }.distinctUntilChanged().collect { change -> applyInputs(change) }
            }
            scope.launch {
                while (isActive) {
                    val current = latest
                    if (current?.task != null) {
                        cpu.update(current.options.awake && !current.foreground)
                        refresh()
                    }
                    delay(when {
                        current?.task == null -> 1_000L
                        promotion && power?.isInteractive == true -> 1_000L
                        else -> 5_000L
                    })
                }
            }
        }
        // The service is a lease on current in-process work, not a way to resurrect an idle process.
        return START_NOT_STICKY
    }

    private fun applyInputs(input: ServiceInputs) {
        if (!active) return
        if (input.foreground != latest?.foreground || input.options != latest?.options) nextProbe = 0L
        latest = input
        idle?.cancel()
        refreshJob?.cancel()
        cpu.update(input.task != null && input.options.awake && !input.foreground)
        if (input.task == null) {
            // An alarm requests the service just before it dispatches the turn. Give that dispatch
            // and sequential queued turns a short grace period without holding a CPU lock.
            idle = scope.launch {
                delay(if (lastKey == null) 4_000L else 600L)
                if (latest?.task == null) finishService()
            }
            return
        }
        val wait = (350L - (SystemClock.elapsedRealtime() - lastUpdate)).coerceAtLeast(0L)
        refreshJob = scope.launch { if (wait > 0) delay(wait); refresh() }
    }

    private fun refresh() {
        val state = latest ?: return
        val task = state.task ?: return
        if (!active) return
        val now = SystemClock.elapsedRealtime()
        if (now >= nextProbe) {
            promotion = state.options.island && islandCapability(this) == IslandCapability.AVAILABLE
            nextProbe = now + 5_000L
        }
        val elapsed = clock.elapsed(task, System.currentTimeMillis(), now)
        val key = notificationKey(task, promotion, power?.isInteractive == true, elapsed)
        if (lastKey == key) return
        val controller = aetherRuntime.notificationController
        val posted = runCatching { controller.refresh(controller.running(task, elapsed, promotion)) }
        if (posted.isFailure) {
            promotion = false
            nextProbe = now + 30_000L
            if (runCatching { controller.refresh(controller.running(task, elapsed, false)) }.isFailure) return
        }
        lastKey = notificationKey(task, promotion, key.seconds != null, elapsed)
        lastUpdate = now
    }

    private fun finishService() {
        if (!active) return
        active = false
        startRequested.set(false)
        scope.cancel()
        cpu.close()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastStart)
    }

    override fun onTimeout(startId: Int, fgsType: Int) { finishService() }

    override fun onDestroy() {
        scope.cancel()
        cpu.close()
        if (active) startRequested.set(false)
        active = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private val startRequested = AtomicBoolean(false)
        fun ensureRunning(context: Context) {
            if (!startRequested.compareAndSet(false, true)) return
            try {
                ContextCompat.startForegroundService(context.applicationContext,
                    Intent(context.applicationContext, AetherForegroundService::class.java))
                    ?: startRequested.set(false)
            } catch (e: RuntimeException) {
                startRequested.set(false)
                throw e
            }
        }
    }
}
