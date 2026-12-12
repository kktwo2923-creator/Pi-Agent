package com.zhousl.aether.runtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class FreeHandWorkspaceRuntimeTest {
    @Test
    fun acceptsOnlyItsPinnedVersionAndExactLoopbackOrigin() {
        val endpoint = assertNotNull(FreeHandEndpoint.parse(greeting()))
        assertEquals(43210, endpoint.port)
        assertTrue(endpoint.isLocalNavigation("http://127.0.0.1:43210/chat"))
        assertFalse(endpoint.isLocalNavigation("https://127.0.0.1:43210/"))
        assertFalse(endpoint.isLocalNavigation("http://127.0.0.1:432100/"))
        assertFalse(endpoint.isLocalNavigation("http://127.0.0.1:43210@example.invalid/"))
        assertFalse(endpoint.toString().contains(Token))
        assertNull(FreeHandEndpoint.parse(greeting().replace("0.1.5", "0.1.6")))
        assertNull(FreeHandEndpoint.parse(greeting().replace("43210", "65536")))
        assertNull(FreeHandEndpoint.parse(greeting().replace("127.0.0.1", "0.0.0.0")))
        assertNull(FreeHandEndpoint.parse(greeting().replace(Token, "short")))
    }

    @Test
    fun waitsForGreetingDuringPreparationAndKeepsProcessUntilOwnerIsCancelled() = runTest {
        val process = FreeHandFakeProcess()
        val runtime = FreeHandFakeRuntime(process)
        val states = mutableListOf<FreeHandWorkspaceState>()
        val owner = launch { launchRuntime(runtime).run(states::add) }
        runCurrent()
        assertEquals(listOf(FreeHandWorkspaceState.Starting), states.toList())
        val spec = assertNotNull(runtime.lastSpec)
        assertEquals("/bin/sh", spec.executable)
        assertEquals(listOf("-c", "launcher"), spec.arguments)
        assertEquals("/workspace", spec.workingDirectory)
        process.send("prepa")
        process.send("ring\r\n" + "x".repeat(3000) + "\n" + greeting().take(32))
        process.send(greeting().drop(32) + "\n")
        runCurrent()
        assertEquals(FreeHandWorkspaceState.Preparing, states[1])
        assertIs<FreeHandWorkspaceState.Ready>(states.last())
        assertTrue(owner.isActive)
        assertFalse(process.stdinClosed)
        owner.cancelAndJoin()
        assertTrue(process.stdinClosed)
        assertTrue(process.signals.isEmpty())
        assertIs<FreeHandWorkspaceState.Ready>(states.last())
    }

    @Test
    fun switchingWorkspacesReusesTheLiveServerAndDoesNotExposeItsToken() = runTest {
        val process = FreeHandFakeProcess()
        val runtime = FreeHandFakeRuntime(process)
        val workspace = FreeHandWorkspace(launchRuntime(runtime), backgroundScope)
        workspace.start()
        workspace.start()
        process.send(greeting() + "\n")
        runCurrent()
        val initial = assertIs<FreeHandWorkspaceState.Ready>(workspace.state.value)
        workspace.start()
        runCurrent()
        assertEquals(1, runtime.startCount)
        assertEquals(initial, workspace.state.value)
        assertFalse(initial.toString().contains(Token))
        assertFalse(process.stdinClosed)
        process.exit()
        runCurrent()
        assertIs<FreeHandWorkspaceState.Failed>(workspace.state.value)
    }

    @Test
    fun refusesToRunUntilAlpineIsAvailable() = runTest {
        val runtime = FreeHandFakeRuntime(FreeHandFakeProcess(), ready = false)
        val states = mutableListOf<FreeHandWorkspaceState>()
        launchRuntime(runtime).run(states::add)
        assertEquals(FreeHandWorkspaceState.Failed(FreeHandStartFailure.AlpineNotReady), states.last())
        assertNull(runtime.lastSpec)
    }

    @Test
    fun appliesTimeoutToTheGreetingAndCleansUpBeforeReportingFailure() = runTest {
        val process = FreeHandFakeProcess(graceful = false)
        val states = mutableListOf<FreeHandWorkspaceState>()
        launchRuntime(FreeHandFakeRuntime(process), timeout = 100).run(states::add)
        assertTrue(process.stdinClosed)
        assertEquals(listOf(RuntimeProcessSignal.Terminate, RuntimeProcessSignal.Kill), process.signals)
        assertEquals(FreeHandWorkspaceState.Failed(FreeHandStartFailure.TimedOut), states.last())
    }

    @Test
    fun closesProcessThatCompletesLaunchAfterCancellation() = runTest {
        val process = FreeHandFakeProcess()
        val runtime = FreeHandFakeRuntime(process, startDelay = 200)
        val states = mutableListOf<FreeHandWorkspaceState>()
        val owner = launch { launchRuntime(runtime).run(states::add) }
        runCurrent()
        assertNotNull(runtime.lastSpec)
        advanceTimeBy(50)
        owner.cancelAndJoin()
        assertTrue(process.stdinClosed)
        assertEquals(listOf(FreeHandWorkspaceState.Starting), states.toList())
    }

    @Test
    fun reportsUnexpectedExitAndEofWithoutGreeting() = runTest {
        for (ready in listOf(false, true)) {
            val process = FreeHandFakeProcess()
            val states = mutableListOf<FreeHandWorkspaceState>()
            val owner = launch { launchRuntime(FreeHandFakeRuntime(process)).run(states::add) }
            runCurrent()
            if (ready) {
                process.send(greeting() + "\n")
                runCurrent()
                assertIs<FreeHandWorkspaceState.Ready>(states.last())
            }
            process.exit()
            owner.join()
            val reason = if (ready) FreeHandStartFailure.Exited else FreeHandStartFailure.StartupFailed
            assertEquals(FreeHandWorkspaceState.Failed(reason), states.last())
        }
    }

    private fun launchRuntime(runtime: FreeHandFakeRuntime, timeout: Long = 1_000) =
        FreeHandWorkspaceRuntime(runtime, launchScript = { "launcher" }, startupTimeoutMillis = timeout)

    private fun greeting() = """{"url":"http://127.0.0.1:43210/?token=$Token","version":"0.1.5"}"""

    private companion object {
        const val Token = "0123456789abcdefghijklmnopqrstuv"
    }
}

private class FreeHandFakeRuntime(
    private val process: FreeHandFakeProcess,
    private val ready: Boolean = true,
    private val startDelay: Long = 0,
) : MultiplatformLocalRuntime {
    override val homeDirectory = "/root"
    override val workspaceRoot = "/workspace"
    override val fileSystem: RuntimeFileSystem get() = error("Launcher uses the runtime process seam only")
    var startCount = 0
    var lastSpec: RuntimeProcessSpec? = null

    override suspend fun isReady() = ready
    override suspend fun initialize(onProgress: (RuntimeSetupProgress) -> Unit) = Unit
    override suspend fun startProcess(spec: RuntimeProcessSpec): RuntimeProcess {
        startCount++
        lastSpec = spec
        delay(startDelay)
        return process
    }
}

private class FreeHandFakeProcess(private val graceful: Boolean = true) : RuntimeProcess {
    private val output = Channel<ByteArray>(Channel.UNLIMITED)
    private val exit = CompletableDeferred<RuntimeProcessExit>()
    override val pid = 42
    override val stdout = output.receiveAsFlow()
    override val stderr = emptyFlow<ByteArray>()
    val signals = mutableListOf<RuntimeProcessSignal>()
    var stdinClosed = false

    fun send(text: String) { check(output.trySend(text.encodeToByteArray()).isSuccess) }
    fun exit() {
        output.close()
        exit.complete(RuntimeProcessExit(0))
    }
    override suspend fun writeStdin(bytes: ByteArray) = Unit
    override suspend fun closeStdin() {
        stdinClosed = true
        if (graceful) exit()
    }
    override suspend fun awaitExit() = exit.await()
    override suspend fun signal(signal: RuntimeProcessSignal) {
        signals += signal
        if (signal == RuntimeProcessSignal.Kill) exit()
    }
}
