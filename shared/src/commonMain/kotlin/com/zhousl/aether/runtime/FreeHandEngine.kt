package com.zhousl.aether.runtime

import com.zhousl.aether.data.FreeHandOptions
import com.zhousl.aether.shared.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okio.Buffer
import org.jetbrains.compose.resources.ExperimentalResourceApi

/** One AZ chat turn. The guest owns FreeHand's loop; only the host can invoke a configured model. */
class FreeHandEngine(private val runtime: MultiplatformLocalRuntime) {
    suspend fun runTurn(
        model: String,
        messagesJson: String,
        instructions: String,
        options: FreeHandOptions,
        infer: suspend (context: String, summary: Boolean) -> String,
        onTool: suspend (id: String, name: String, args: String, output: String?, error: Boolean) -> Unit,
        onPreparing: suspend () -> Unit,
    ): String = runBundled(model, messagesJson, instructions, options, infer, onTool, onPreparing, ::loadCore)

    internal suspend fun runBundled(
        model: String,
        messagesJson: String,
        instructions: String,
        options: FreeHandOptions,
        infer: suspend (String, Boolean) -> String,
        onTool: suspend (String, String, String, String?, Boolean) -> Unit,
        onPreparing: suspend () -> Unit,
        load: suspend () -> Core,
    ): String = coroutineScope {
        check(runtime.isReady()) { "FreeHand: 请先在设置中完成 Alpine 初始化。" }
        val core = withContext(Dispatchers.Default) { load() }
        val request = withContext(Dispatchers.Default) {
            val messages = Json.parseToJsonElement(messagesJson).jsonArray.mapNotNull { item ->
                val message = item.jsonObject
                if (message.field("role") !in listOf("user", "assistant")) return@mapNotNull null
                // Keep provider metadata, reasoning, and credentials out of FreeHand's files.
                buildJsonObject {
                    put("role", message.getValue("role"))
                    put("content", message.getValue("content"))
                }
            }
            require(messages.lastOrNull()?.field("role") == "user") { "FreeHand: 没有可发送的消息。" }
            buildJsonObject {
                put("model", model)
                val safe = options.normalized()
                put("max_turns", safe.maxTurns)
                put("bash_timeout_s", safe.bashTimeoutSeconds)
                put("tool_output_max_chars", safe.toolOutputMaxChars)
                put("progress_updates", safe.progressUpdates)
                put("prompt", core.prompt + "\n\n" + instructions)
                put("messages", JsonArray(messages))
            }.line()
        }
        val process = withContext(NonCancellable) {
            runtime.startProcess(RuntimeProcessSpec("/bin/sh", listOf("-c", core.launch), workingDirectory = "/workspace"))
        }
        val stderr = launch { process.stderr.collect { /* never expose guest stderr to chat or telemetry */ } }
        try {
            val usage = mutableMapOf<String, Long>()
            var calls = 0
            var started = false
            val result = process.frames().first { frame ->
                when (frame.field("type")) {
                    "preparing" -> onPreparing()
                    "ready" -> {
                        check(!started) { "FreeHand: 重复的启动帧。" }
                        started = true
                        withContext(Dispatchers.Default) {
                            process.writeStdin(core.modules)
                            process.writeStdin(request)
                        }
                    }
                    "model" -> {
                        check(started)
                        val summary = frame["summary"]?.jsonPrimitive?.booleanOrNull == true
                        val context = frame.getValue("context").jsonObject
                        val response = Json.parseToJsonElement(infer(context.toString(), summary)).jsonObject
                        val failure = response.field("error_message")
                        check(failure.isBlank()) { failure }
                        check(response.field("stop_reason") !in listOf("error", "aborted")) { "FreeHand: 模型请求已中断。" }
                        val tokens = response["usage"] as? JsonObject ?: JsonObject(emptyMap())
                        for ((key, value) in tokens) {
                            val n = (value as? JsonPrimitive)?.longOrNull ?: continue
                            usage[key] = (usage[key] ?: 0L) + n
                        }
                        calls++
                        val blocks = (response["assistant_message"] as? JsonObject)?.get("content") as? JsonArray
                        val tools = blocks.orEmpty().mapNotNull { value ->
                            val block = value.jsonObject
                            if (block.field("type") != "toolCall") return@mapNotNull null
                            buildJsonObject {
                                put("id", block.field("id"))
                                put("name", block.field("name"))
                                put("arguments", block.getValue("arguments"))
                            }
                        }
                        // Do not send the full completion (which can carry refreshed OAuth credentials).
                        process.writeStdin(buildJsonObject {
                            put("text", response.field("assistant_text"))
                            put("calls", JsonArray(tools))
                            put("usage", tokens)
                        }.line())
                    }
                    "tool" -> {
                        check(started && calls > 0)
                        onTool(frame.field("id"), frame.field("name"), frame.getValue("args").toString(),
                            frame["output"]?.jsonPrimitive?.contentOrNull, frame["ok"]?.jsonPrimitive?.booleanOrNull == false)
                    }
                    "done" -> {
                        check(calls > 0 && frame.field("version") == "0.1.5") { "FreeHand: 内核版本或响应不匹配。" }
                        return@first true
                    }
                    "error" -> {
                        val reason = frame.field("reason").take(100)
                        if (reason == "stopped_max_turns") {
                            error("FreeHand: 已达到本次循环上限（${options.normalized().maxTurns}），可继续发送或在双核与工作区中调整。")
                        }
                        error("FreeHand: $reason")
                    }
                }
                false
            }
            buildJsonObject {
                put("assistant_text", result.field("text"))
                put("provider", "freehand")
                put("model", model)
                put("stop_reason", "stop")
                if (usage.isNotEmpty()) put("usage", buildJsonObject {
                    usage.forEach { (key, count) -> put(key, count) }
                    put("request_count", calls)
                })
            }.toString()
        } catch (_: NoSuchElementException) {
            error("FreeHand: 内核未返回结果，请检查 Alpine 中的 Python 3 和工作目录。")
        } finally {
            withContext(NonCancellable) {
                runCatching { process.closeStdin() }
                if (runCatching { withTimeoutOrNull(2_000) { process.awaitExit() } }.getOrNull() == null) {
                    runCatching { process.signal(RuntimeProcessSignal.Terminate) }
                    if (runCatching { withTimeoutOrNull(1_000) { process.awaitExit() } }.getOrNull() == null) {
                        runCatching { process.signal(RuntimeProcessSignal.Kill) }
                    }
                }
            }
            stderr.cancel()
        }
    }

    internal data class Core(val launch: String, val prompt: String, val modules: ByteArray)
}

private fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.line() = (toString() + "\n").encodeToByteArray()

// A model frame can contain an inline image. Accumulate chunks without re-copying the whole prefix.
private fun RuntimeProcess.frames() = flow {
    val bytes = Buffer()
    stdout.collect { chunk ->
        val offset = bytes.size
        bytes.write(chunk)
        var end = bytes.indexOf(10.toByte(), offset)
        while (end >= 0L) {
            val line = bytes.readUtf8(end)
            bytes.skip(1L)
            if (line.startsWith('{')) emit(Json.parseToJsonElement(line).jsonObject)
            end = bytes.indexOf(10.toByte())
        }
        check(bytes.size <= 16L * 1024 * 1024) { "FreeHand: 消息过大，请减小附件或压缩上下文。" }
    }
}

// One immutable packaged core per process. Never cache a turn, user prompt, history or credentials.
internal class BundledCoreCache {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private var loaded: FreeHandEngine.Core? = null

    suspend fun get(read: suspend () -> FreeHandEngine.Core): FreeHandEngine.Core {
        mutex.lock()
        try {
            return loaded ?: read().also { loaded = it }
        } finally {
            mutex.unlock()
        }
    }
}

private val bundledCoreCache = BundledCoreCache()

private suspend fun loadCore(): FreeHandEngine.Core = bundledCoreCache.get(::readBundledCore)

@OptIn(ExperimentalResourceApi::class)
private suspend fun readBundledCore(): FreeHandEngine.Core {
    suspend fun read(name: String) = Res.readBytes("files/freehand/$name").decodeToString()
    val paths = listOf("bridge.py", "workspace_tools.py", "runtime/agent.py", "runtime/auth.py", "runtime/calltrace.py",
        "runtime/compaction.py", "runtime/progress.py", "runtime/providers.py", "runtime/shellenv.py")
    val modules = paths.associateWith { JsonPrimitive(read(it)) }
    return FreeHandEngine.Core(read("launch.sh"), read("prompt.md"), JsonObject(modules).line())
}

/** After a FreeHand reply Pi's JSONL leaf is stale: seed a new leaf from the AZ thread. */
fun needsPiHistoryRebuild(previousAssistantPayload: String): Boolean =
    previousAssistantPayload.contains("freehand") && runCatching {
        Json.parseToJsonElement(previousAssistantPayload).jsonObject.field("provider") == "freehand"
    }.getOrDefault(false)
