package com.zhousl.aether.runtime

import com.zhousl.aether.data.AppSettings
import com.zhousl.aether.data.ChatEngine
import com.zhousl.aether.data.FreeHandOptions
import com.zhousl.aether.data.parseAppSettings
import com.zhousl.aether.data.serializeAppSettings
import com.zhousl.aether.data.pi.PiSessionBranch
import com.zhousl.aether.data.pi.selectPiTurnRequestMessages
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class FreeHandEngineTest {
    @Test fun defaultsToPiAndSavesFreeHandIndependentlyOfModel() {
        assertEquals(ChatEngine.Pi, parseAppSettings("{}").chatEngine)
        val settings = AppSettings(modelId = "same-model", chatEngine = ChatEngine.FreeHand)
        val restored = parseAppSettings(serializeAppSettings(settings))
        assertEquals(ChatEngine.FreeHand, restored.chatEngine)
        assertEquals("same-model", restored.modelId)
    }

    @Test fun oldSettingsKeepDefaultsAndNewPreferencesRoundTrip() {
        val old = parseAppSettings("""{"chatEngine":"FreeHand"}""")
        assertTrue(old.showEngineSelector)
        assertEquals(FreeHandOptions(128, 120, 40_000, true), old.freeHandOptions)
        val edited = old.copy(showEngineSelector = false, freeHandOptions = FreeHandOptions(32, 300, 10_000, false))
        assertEquals(edited, parseAppSettings(serializeAppSettings(edited)))
        val invalid = edited.copy(freeHandOptions = FreeHandOptions(0, -1, Int.MAX_VALUE, false))
        assertEquals(edited.copy(freeHandOptions = FreeHandOptions(progressUpdates = false)),
            parseAppSettings(serializeAppSettings(invalid)))
    }

    @Test fun perTurnOptionsReachGuestAndLimitIsReported() = runTest {
        val process = FakeFreeHandProcess(listOf("""{"type":"ready"}""", """{"type":"error","reason":"stopped_max_turns"}"""))
        val failure = assertFailsWith<IllegalStateException> {
            process.run(options = FreeHandOptions(16, 60, 4_000, false))
        }
        val request = Json.parseToJsonElement(process.sent[1]).jsonObject
        assertEquals(16, request.getValue("max_turns").jsonPrimitive.int)
        assertEquals(60, request.getValue("bash_timeout_s").jsonPrimitive.int)
        assertEquals(4_000, request.getValue("tool_output_max_chars").jsonPrimitive.int)
        assertFalse(request.getValue("progress_updates").jsonPrimitive.boolean)
        assertTrue(failure.message.orEmpty().contains("16"))
        assertTrue(process.closed)
    }

    @Test fun switchingBackReplaysTheNativeChatNotTheStalePiLeaf() {
        val history = listOf("hello", "FreeHand reply", "follow up")
        val rebuild = needsPiHistoryRebuild("""{"provider":"freehand"}""")
        assertTrue(rebuild)
        assertFalse(needsPiHistoryRebuild("""{"provider":"other","model":"freehand"}"""))
        assertEquals(history, selectPiTurnRequestMessages(history, true, if (rebuild) PiSessionBranch() else null))
        assertEquals(listOf("follow up"), selectPiTurnRequestMessages(history, true, null))
    }

    @Test fun nativeTurnHandlesFragmentedFramesToolsAndUsageAndKeepsCredentialsInHost() = runTest {
        val process = FakeFreeHandProcess(listOf(
            """{"type":"ready"}""",
            """{"type":"model","context":{"systemPrompt":"第一步"}}""",
            """{"type":"tool","name":"bash","id":"1","args":{"command":"pwd"}}""",
            """{"type":"tool","name":"bash","id":"1","args":{},"output":"/workspace","ok":true}""",
            """{"type":"model","context":{"systemPrompt":"第二步"}}""",
            """{"type":"done","text":"完成","version":"0.1.5"}""",
        ))
        val events = mutableListOf<String?>()
        val result = process.run(infer = { context, _ ->
            assertTrue(context.contains("步"))
            """{"assistant_text":"完成","usage":{"total_tokens":7},"oauth_credential":{"dummy":"not-for-guest"}}"""
        }, onTool = { _,_,_,output,_ -> events += output })
        val response = Json.parseToJsonElement(result).jsonObject
        assertEquals("完成", response["assistant_text"]?.jsonPrimitive?.content)
        assertEquals(14, response["usage"]?.jsonObject?.get("total_tokens")?.jsonPrimitive?.int)
        assertEquals(2, response["usage"]?.jsonObject?.get("request_count")?.jsonPrimitive?.int)
        assertEquals(listOf(null, "/workspace"), events)
        assertEquals(4, process.sent.size)
        assertTrue(process.sent[1].contains("之前的回答"))
        assertFalse(process.sent.any { it.contains("not-for-guest") })
        assertTrue(process.closed)
    }

    @Test fun missingAlpineNeverStartsAnUnrequestedInstall() = runTest {
        val process = FakeFreeHandProcess(emptyList(), ready = false)
        assertFailsWith<IllegalStateException> { process.run() }
        assertFalse(process.started)
    }

    @Test fun modelFailureReturnsToTheComposerAndClosesTheProcess() = runTest {
        val process = FakeFreeHandProcess(listOf("""{"type":"ready"}""", """{"type":"model","context":{}}"""))
        val problem = assertFailsWith<IllegalStateException> {
            process.run(infer = { _, _ -> """{"error_message":"Model not available"}""" })
        }
        assertEquals("Model not available", problem.message)
        assertTrue(process.closed)
    }

    @Test fun cancellationReleasesStdinDuringInference() = runTest {
        val process = FakeFreeHandProcess(listOf("""{"type":"ready"}""", """{"type":"model","context":{}}"""))
        val started = CompletableDeferred<Unit>()
        val job = launch { process.run(infer = { _, _ -> started.complete(Unit); kotlinx.coroutines.awaitCancellation() }) }
        started.await()
        job.cancelAndJoin()
        assertTrue(process.closed)
    }
}

private class FakeFreeHandProcess(
    private val frames: List<String>,
    private val ready: Boolean = true,
) : RuntimeProcess, MultiplatformLocalRuntime {
    val sent = mutableListOf<String>()
    var started = false
    var closed = false
    override val pid = 1
    override val homeDirectory = "/root"
    override val workspaceRoot = "/workspace"
    override val fileSystem: RuntimeFileSystem get() = error("unneeded")
    override suspend fun isReady() = ready
    override suspend fun initialize(onProgress: (RuntimeSetupProgress) -> Unit) = Unit
    override suspend fun startProcess(spec: RuntimeProcessSpec): RuntimeProcess {
        check(spec.workingDirectory == workspaceRoot && spec.arguments == listOf("-c", "bootstrap"))
        started = true
        return this
    }
    override val stdout = flow {
        val data = frames.joinToString("\n", postfix = "\n").encodeToByteArray()
        for (i in data.indices step 7) emit(data.copyOfRange(i, minOf(i + 7, data.size)))
    }
    override val stderr = emptyFlow<ByteArray>()
    override suspend fun writeStdin(bytes: ByteArray) { sent += bytes.decodeToString() }
    override suspend fun closeStdin() { closed = true }
    override suspend fun signal(signal: RuntimeProcessSignal) = Unit
    override suspend fun awaitExit() = RuntimeProcessExit(0)
    suspend fun run(
        options: FreeHandOptions = FreeHandOptions(),
        infer: suspend (String, Boolean) -> String = { _, _ -> error("Unexpected inference") },
        onTool: suspend (String, String, String, String?, Boolean) -> Unit = { _,_,_,_,_ -> },
    ) = FreeHandEngine(this).runBundled(
        "model", """[{"role":"assistant","content":[{"type":"text","text":"之前的回答"}],"provider_payload":"not-for-guest"},{"role":"user","content":[]}]""",
        "instructions", options, infer, onTool, {},
    ) { FreeHandEngine.Core("bootstrap", "prompt", byteArrayOf(10)) }
}
