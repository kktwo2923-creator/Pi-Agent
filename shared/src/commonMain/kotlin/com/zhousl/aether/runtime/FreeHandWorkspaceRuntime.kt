package com.zhousl.aether.runtime

import com.zhousl.aether.shared.resources.Res
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jetbrains.compose.resources.ExperimentalResourceApi

internal sealed interface FreeHandWorkspaceState {
    data object Idle : FreeHandWorkspaceState
    data object Starting : FreeHandWorkspaceState
    data object Preparing : FreeHandWorkspaceState
    data class Ready(val endpoint: FreeHandEndpoint) : FreeHandWorkspaceState
    data class Failed(val reason: FreeHandStartFailure) : FreeHandWorkspaceState
}

internal enum class FreeHandStartFailure { AlpineNotReady, StartupFailed, TimedOut, Exited }

/** The token is only given to the local WebView, never to diagnostics or saved state. */
internal class FreeHandEndpoint private constructor(val port: Int, private val token: String) {
    val origin = "http://127.0.0.1:$port"
    val url get() = "$origin/?token=$token"

    fun isLocalNavigation(url: String): Boolean = url == origin || url.startsWith("$origin/")

    override fun toString() = "FreeHandEndpoint(port=$port)"

    companion object {
        private val launchUrl = Regex("http://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/\\?token=([A-Za-z0-9_-]{32})")

        internal fun parse(line: String): FreeHandEndpoint? = runCatching {
            val response = Json.parseToJsonElement(line).jsonObject
            val version = response["version"] as? JsonPrimitive ?: return null
            val url = response["url"] as? JsonPrimitive ?: return null
            if (!version.isString || version.content != "0.1.5" || !url.isString) return null
            val match = launchUrl.matchEntire(url.content) ?: return null
            val port = match.groupValues[1].toInt().takeIf { it in 1..65535 } ?: return null
            FreeHandEndpoint(port, match.groupValues[2])
        }.getOrNull()
    }
}

/** Reads a small line protocol without buffering install output or a malformed handshake. */
internal class FreeHandStartupLines(private val onLine: (String) -> Unit) {
    private val buffer = ByteArray(2048)
    private var size = 0
    private var skipping = false

    fun accept(chunk: ByteArray) {
        for (byte in chunk) {
            if (byte == 10.toByte()) {
                if (!skipping) onLine(buffer.decodeToString(endIndex = size).trimEnd('\r'))
                skipping = false
                size = 0
            } else if (!skipping) {
                if (size < buffer.size) buffer[size++] = byte else skipping = true
            }
        }
    }
}

/** The UI session (not the dialog) owns the process, including across Android rotations. */
class FreeHandWorkspace internal constructor(
    private val owner: FreeHandWorkspaceRuntime,
    private val scope: CoroutineScope,
) {
    constructor(runtime: MultiplatformLocalRuntime, scope: CoroutineScope) :
        this(FreeHandWorkspaceRuntime(runtime), scope)

    internal val state = MutableStateFlow<FreeHandWorkspaceState>(FreeHandWorkspaceState.Idle)

    internal fun start() {
        if (state.value !is FreeHandWorkspaceState.Failed && state.value != FreeHandWorkspaceState.Idle) return
        state.value = FreeHandWorkspaceState.Starting
        scope.launch { owner.run { state.value = it } }
    }
}

/** Owns one foreground FreeHand process, independent of which workspace is visible. */
internal class FreeHandWorkspaceRuntime(
    private val runtime: MultiplatformLocalRuntime,
    private val launchScript: suspend () -> String = ::readFreeHandLauncher,
    private val startupTimeoutMillis: Long = 600_000,
) {
    private val processLock = Mutex()

    suspend fun run(onState: (FreeHandWorkspaceState) -> Unit): Unit = processLock.withLock {
        onState(FreeHandWorkspaceState.Starting)
        val failure = try {
            coroutineScope {
                var process: RuntimeProcess? = null
                val greeting = CompletableDeferred<FreeHandEndpoint?>()
                var stdout: Job? = null
                var stderr: Job? = null
                try {
                    val startup = withTimeoutOrNull(startupTimeoutMillis) {
                        if (!runtime.isReady()) return@withTimeoutOrNull Startup.NotReady
                        val script = launchScript()
                        // Retain the handle before a pending timeout/cancellation can discard it.
                        val started = withContext(NonCancellable) {
                            runtime.startProcess(
                                RuntimeProcessSpec(
                                    executable = "/bin/sh",
                                    arguments = listOf("-c", script),
                                    workingDirectory = "/workspace",
                                ),
                            ).also { process = it }
                        }
                        // These readers belong to the process lifetime, not the startup timeout.
                        stdout = this@coroutineScope.launch {
                            val lines = FreeHandStartupLines { line ->
                                if (!greeting.isCompleted) {
                                    if (line == "preparing") onState(FreeHandWorkspaceState.Preparing)
                                    else FreeHandEndpoint.parse(line)?.let { greeting.complete(it) }
                                }
                            }
                            try {
                                started.stdout.collect(lines::accept)
                            } finally {
                                greeting.complete(null)
                            }
                        }
                        stderr = this@coroutineScope.launch {
                            started.stderr.collect { /* Do not log launcher output or credentials. */ }
                        }
                        Startup.Handshake(greeting.await())
                    }
                    when (startup) {
                        null -> FreeHandStartFailure.TimedOut
                        Startup.NotReady -> FreeHandStartFailure.AlpineNotReady
                        is Startup.Handshake -> {
                            val endpoint = startup.endpoint
                            if (endpoint == null) FreeHandStartFailure.StartupFailed
                            else {
                                onState(FreeHandWorkspaceState.Ready(endpoint))
                                checkNotNull(process).awaitExit()
                                FreeHandStartFailure.Exited
                            }
                        }
                    }
                } finally {
                    process?.let { withContext(NonCancellable) { it.stopFreeHand() } }
                    stdout?.cancel()
                    stderr?.cancel()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FreeHandStartFailure.StartupFailed
        }
        onState(FreeHandWorkspaceState.Failed(failure))
    }

    private sealed interface Startup {
        data object NotReady : Startup
        data class Handshake(val endpoint: FreeHandEndpoint?) : Startup
    }
}

private suspend fun RuntimeProcess.stopFreeHand() {
    // EOF requests the official server's graceful shutdown and transcript flush.
    runCatching { closeStdin() }
    if (runCatching { withTimeoutOrNull(5_000) { awaitExit() } }.getOrNull() != null) return
    runCatching { signal(RuntimeProcessSignal.Terminate) }
    if (runCatching { withTimeoutOrNull(1_000) { awaitExit() } }.getOrNull() != null) return
    runCatching { signal(RuntimeProcessSignal.Kill) }
}

@OptIn(ExperimentalResourceApi::class)
private suspend fun readFreeHandLauncher() = Res.readBytes("files/freehand/launch.sh").decodeToString()
