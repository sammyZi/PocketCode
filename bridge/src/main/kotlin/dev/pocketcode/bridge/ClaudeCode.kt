package dev.pocketcode.bridge

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ApprovalResolved
import dev.pocketcode.protocol.Attachment
import dev.pocketcode.protocol.Decision
import dev.pocketcode.protocol.ErrorData
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.MessageFinal
import dev.pocketcode.protocol.ModelInfo
import dev.pocketcode.protocol.ModelRef
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.SessionInfo
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import dev.pocketcode.protocol.Usage
import dev.pocketcode.protocol.classifyRisk
import dev.pocketcode.protocol.toData
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.io.IOException
import java.io.Writer
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Claude Code over the Agent Client Protocol: JSON-RPC, one message per line, on the stdio of
 * `@agentclientprotocol/claude-agent-acp`. Its sessions are Claude Code's own, the ones `claude` and
 * Claude Desktop's Code tab show, in every folder. Events come out as the same drafts OpenCode's do.
 */
class ClaudeCode(private val command: List<String>, private val log: File, private val emit: suspend (Draft) -> Unit) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Mutex()
    private var proc: Process? = null
    private var out: Writer? = null
    private val ids = AtomicLong()
    private val calls = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()

    private val folders = ConcurrentHashMap<String, String>()
    /** Sessions live in the running adapter (created or loaded); others are loaded on first use. */
    private val live = ConcurrentHashMap.newKeySet<String>()
    /** Sessions whose history the adapter is replaying right now: recorded, not sent to phones. */
    private val replaying = ConcurrentHashMap.newKeySet<String>()
    /** Session -> latest draft per message part and tool, for history. */
    private val transcript = ConcurrentHashMap<String, LinkedHashMap<String, Draft>>()
    private val texts = ConcurrentHashMap<String, StringBuilder>()
    private val tools = ConcurrentHashMap<String, MutableMap<String, JsonElement>>()
    /** Session -> (update kind, part key) of the text streaming now, so a tool call starts a new part after it. */
    private val segment = ConcurrentHashMap<String, Pair<String, String>>()
    private val lastMessage = ConcurrentHashMap<String, String>()
    private val model = ConcurrentHashMap<String, String>()
    private val cost = ConcurrentHashMap<String, Double>()

    /** Open permission requests: approval id -> (session, JSON-RPC id, options). */
    private data class Ask(val sessionId: String, val rpcId: JsonElement, val options: JsonArray)
    private val asks = ConcurrentHashMap<String, Ask>()

    @Volatile private var modelList: List<ModelInfo> = emptyList()

    fun owns(sessionId: String) = folders.containsKey(sessionId)

    suspend fun sessions(): List<SessionInfo> =
        // ponytail: first page only (the adapter returned all 197 here in one); follow nextCursor if that changes.
        request("session/list", JsonObject(emptyMap()))["sessions"]?.jsonArray.orEmpty().map { it.jsonObject }.map { s ->
            val id = s.str("sessionId").orEmpty()
            folders[id] = s.str("cwd").orEmpty()
            SessionInfo(id, s.str("title") ?: "Claude Code", s.str("cwd").orEmpty(), s.str("updatedAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0, AGENT)
        }

    suspend fun create(directory: String, title: String?): SessionInfo {
        val r = request("session/new", buildJsonObject { put("cwd", directory); putJsonArray("mcpServers") {} })
        val id = r.str("sessionId") ?: error("Claude Code returned no session")
        folders[id] = directory
        live += id
        options(r)
        modes(id, r)
        // Remote sessions ask before shell and writes (PRD §13): Manual mode, whatever Claude Code defaults to.
        runCatching { setMode(id, "default") }
        title?.let { t -> runCatching { request("session/set_title", buildJsonObject { put("sessionId", id); put("title", t) }) } }
        return SessionInfo(id, title ?: "New session", directory, System.currentTimeMillis(), AGENT)
    }

    /** Switches the permission mode; phones hear it as a "claude.mode" event. */
    suspend fun setMode(id: String, modeId: String) {
        load(id)
        request("session/set_mode", buildJsonObject { put("sessionId", id); put("modeId", modeId) })
        modeNow[id] = modeId
        publishMode(id)
    }

    suspend fun rename(id: String, title: String) {
        request("session/set_title", buildJsonObject { put("sessionId", id); put("title", title) })
    }

    suspend fun delete(id: String) {
        request("session/delete", buildJsonObject { put("sessionId", id) })
        folders.remove(id); live.remove(id); transcript.remove(id)
    }

    /** Claude Code's models, as offered for a session (a throwaway one when none is open yet: it leaves nothing on disk). */
    suspend fun models(): List<ModelInfo> {
        if (modelList.isEmpty()) runCatching {
            val r = request("session/new", buildJsonObject { put("cwd", System.getProperty("user.home")); putJsonArray("mcpServers") {} })
            options(r)
            r.str("sessionId")?.let { request("session/close", buildJsonObject { put("sessionId", it) }) }
        }
        return modelList
    }

    suspend fun history(id: String): List<Draft> {
        load(id)
        return synchronized(transcript) { transcript[id]?.values?.toList().orEmpty() }
    }

    suspend fun prompt(id: String, text: String, ref: ModelRef?, files: List<Attachment>) {
        load(id)
        if (ref != null && ref.providerId == PROVIDER) {
            request("session/set_config_option", buildJsonObject { put("sessionId", id); put("configId", "model"); put("value", ref.modelId) })
        }
        val turn = "you-${System.nanoTime()}"
        val shown = text + files.filterNot { it.mime.startsWith("image/") }.joinToString("") { "\n(${it.filename} not sent: Claude Code takes images only)" }
        publish(id, Draft(id, EventType.MESSAGE_DELTA, toData(MessageDelta(turn, turn, "user", shown))), turn)
        publish(id, Draft(id, EventType.SESSION_STATUS, toData(SessionStatus(true))))
        segment.remove(id)
        scope.launch {
            val r = runCatching {
                request("session/prompt", buildJsonObject {
                    put("sessionId", id)
                    putJsonArray("prompt") {
                        if (text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", text) })
                        files.filter { it.mime.startsWith("image/") }.forEach { f ->
                            add(buildJsonObject { put("type", "image"); put("mimeType", f.mime); put("data", f.url.substringAfter("base64,")) })
                        }
                    }
                })
            }
            val msg = lastMessage[id] ?: turn
            val u = r.getOrNull()?.obj("usage")
            val usage = Usage("anthropic", model[id].orEmpty(), (u?.num("inputTokens") ?: 0) + (u?.num("cachedReadTokens") ?: 0) + (u?.num("cachedWriteTokens") ?: 0), u?.num("outputTokens") ?: 0, cost[id] ?: 0.0)
            val stop = r.getOrNull()?.str("stopReason")
            val err = r.exceptionOrNull()?.message ?: stop?.takeIf { it == "refusal" || it == "max_tokens" }?.let { "Claude Code stopped: $it" }
            publish(id, Draft(id, EventType.MESSAGE_FINAL, JsonObject(toData(MessageFinal(msg, "assistant", model[id], err)) + ("usage" to toData(usage)))), "final:$msg")
            publish(id, Draft(id, EventType.SESSION_STATUS, toData(SessionStatus(false))))
        }
    }

    suspend fun cancel(id: String) {
        // Requests still waiting on the phone are answered "cancelled", as ACP requires before the turn can end.
        asks.filterValues { it.sessionId == id }.keys.forEach { a -> asks.remove(a)?.let { answer(it, buildJsonObject { put("outcome", "cancelled") }) } }
        notify("session/cancel", buildJsonObject { put("sessionId", id) })
    }

    suspend fun reply(approvalId: String, decision: String): Boolean {
        val ask = asks.remove(approvalId) ?: return false
        val kinds = when (decision) {
            Decision.ALWAYS -> listOf("allow_always", "allow_once")
            Decision.ONCE -> listOf("allow_once")
            else -> listOf("reject_once", "reject_always")
        }
        val options = ask.options.map { it.jsonObject }
        val option = kinds.firstNotNullOfOrNull { k -> options.firstOrNull { it.str("kind") == k } }
        answer(ask, buildJsonObject {
            if (option == null) put("outcome", "cancelled") else { put("outcome", "selected"); put("optionId", option.str("optionId")) }
        })
        synchronized(transcript) { transcript[ask.sessionId]?.remove("ask:$approvalId") }
        emit(Draft(ask.sessionId, EventType.APPROVAL_RESOLVED, toData(ApprovalResolved(approvalId, decision, "phone"))))
        return true
    }

    // ---- JSON-RPC ----

    private suspend fun load(id: String) {
        if (id in live) return
        synchronized(transcript) { transcript[id] = LinkedHashMap() }
        replaying += id
        try {
            val r = request("session/load", buildJsonObject { put("sessionId", id); put("cwd", folders[id] ?: "."); putJsonArray("mcpServers") {} })
            options(r)
            modes(id, r)
            live += id
        } finally {
            replaying -= id
            segment.remove(id)
        }
    }

    private val modeNow = ConcurrentHashMap<String, String>()
    private val modeList = ConcurrentHashMap<String, JsonArray>()

    private suspend fun modes(id: String, r: JsonObject) {
        val m = r.obj("modes") ?: return
        m["availableModes"]?.jsonArray?.let { modeList[id] = it }
        m.str("currentModeId")?.let { modeNow[id] = it }
        publishMode(id)
    }

    /** The session's mode and the modes it offers, as an event the app keeps (and history ends with). */
    private suspend fun publishMode(id: String) {
        val now = modeNow[id] ?: return
        publish(id, Draft(id, EventType.OC_EVENT, buildJsonObject {
            put("type", "claude.mode")
            putJsonObject("properties") {
                put("sessionID", id); put("modeId", now)
                put("modes", buildJsonArray {
                    modeList[id].orEmpty().forEach { e -> e.jsonObject.let { add(buildJsonObject { put("id", it.str("id")); put("name", it.str("name")); put("description", it.str("description")) }) } }
                })
            }
        }), "mode")
    }

    private fun options(r: JsonObject) {
        val m = r["configOptions"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { it.str("id") == "model" } ?: return
        modelList = m["options"]?.jsonArray.orEmpty().map { it.jsonObject }
            .filter { it.str("value") != "default" }
            .map { ModelInfo(PROVIDER, it.str("value").orEmpty(), it.str("name") ?: it.str("value").orEmpty()) }
    }

    private suspend fun writer(): Writer = lock.withLock {
        out?.takeIf { proc?.isAlive == true }?.let { return it }
        log.parentFile?.mkdirs()
        val p = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.appendTo(log)).start()
        val w = p.outputStream.bufferedWriter(Charsets.UTF_8)
        proc = p; out = w; live.clear()
        scope.launch {
            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line -> runCatching { receive(ProtocolJson.parseToJsonElement(line).jsonObject) }.onFailure { event(Style.bad("●") + " Claude Code: ${it.message}") } }
            }
            calls.values.forEach { it.completeExceptionally(IOException("Claude Code stopped. See ${log.path}")) }
            calls.clear()
        }
        call(w, "initialize", buildJsonObject {
            put("protocolVersion", 1)
            // No file or terminal access offered: Claude Code uses its own tools, and asks the phone before running them.
            putJsonObject("clientCapabilities") { putJsonObject("fs") { put("readTextFile", false); put("writeTextFile", false) }; put("terminal", false) }
            putJsonObject("clientInfo") { put("name", "pocketcode-bridge"); put("version", VERSION) }
        })
        w
    }

    private suspend fun request(method: String, params: JsonObject): JsonObject = call(writer(), method, params)

    private suspend fun call(w: Writer, method: String, params: JsonObject): JsonObject {
        val id = ids.incrementAndGet()
        val reply = CompletableDeferred<JsonElement>().also { calls[id] = it }
        write(w, buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); put("params", params) })
        return reply.await() as? JsonObject ?: JsonObject(emptyMap())
    }

    private suspend fun notify(method: String, params: JsonObject) =
        write(writer(), buildJsonObject { put("jsonrpc", "2.0"); put("method", method); put("params", params) })

    private suspend fun answer(ask: Ask, outcome: JsonObject) =
        write(writer(), buildJsonObject { put("jsonrpc", "2.0"); put("id", ask.rpcId); putJsonObject("result") { put("outcome", outcome) } })

    private fun write(w: Writer, o: JsonObject) = synchronized(w) { w.write(o.toString()); w.write("\n"); w.flush() }

    private suspend fun receive(m: JsonObject) {
        val method = m.str("method")
        val id = m["id"]
        when {
            method == null -> {
                val call = (id as? JsonPrimitive)?.longOrNull?.let(calls::remove) ?: return
                val err = m.obj("error")
                if (err != null) call.completeExceptionally(IOException(err.str("message") ?: "Claude Code error")) else call.complete(m["result"] ?: JsonObject(emptyMap()))
            }
            method == "session/request_permission" && id != null -> m.obj("params")?.let { permission(id, it) }
            id != null -> write(writer(), buildJsonObject {
                put("jsonrpc", "2.0"); put("id", id)
                putJsonObject("error") { put("code", -32601); put("message", "$method is not offered by PocketCode") }
            })
            method == "session/update" -> m.obj("params")?.let { p -> p.str("sessionId")?.let { s -> p.obj("update")?.let { update(s, it) } } }
        }
    }

    private suspend fun permission(rpcId: JsonElement, p: JsonObject) {
        val sid = p.str("sessionId") ?: return
        val call = p.obj("toolCall")
        val input = call?.obj("rawInput") ?: call?.str("toolCallId")?.let { tools[it]?.get("rawInput") as? JsonObject }
        val kind = when (call?.str("kind")) { "execute" -> "bash"; "edit", "delete", "move" -> "edit"; "read", "search" -> "read"; "fetch" -> "webfetch"; else -> call?.str("kind") ?: "tool" }
        val detail = input?.let(::inputText) ?: call?.str("title").orEmpty()
        val title = when (kind) {
            "bash" -> "Run a command"
            "edit" -> "Edit files"
            "read" -> "Read files"
            "webfetch" -> "Fetch a web page"
            else -> call?.str("title") ?: "Allow ${call?.str("kind") ?: "this"}"
        }
        val options = p["options"]?.jsonArray ?: JsonArray(emptyList())
        val kinds = options.mapNotNull { it.jsonObject.str("kind") }
        val approvalId = "claude-${(rpcId as? JsonPrimitive)?.contentOrNull}-${System.nanoTime()}"
        val shown = listOfNotNull(Decision.ONCE, Decision.ALWAYS.takeIf { "allow_always" in kinds }, Decision.REJECT)
        asks[approvalId] = Ask(sid, rpcId, options)
        val d = Draft(sid, EventType.APPROVAL_REQUESTED, toData(ApprovalRequested(approvalId, kind, title, detail, classifyRisk(kind, detail), call?.str("title"), shown)))
        publish(sid, d, "ask:$approvalId")
    }

    private suspend fun update(sid: String, u: JsonObject) {
        when (val kind = u.str("sessionUpdate")) {
            "user_message_chunk", "agent_message_chunk", "agent_thought_chunk" -> {
                val text = u.obj("content")?.takeIf { it.str("type") == "text" }?.str("text") ?: return
                val msg = u.str("messageId")
                val prev = segment[sid]
                val key = if (prev != null && prev.first == kind && (msg == null || prev.second.startsWith(msg))) prev.second
                    else "${msg ?: System.nanoTime().toString()}:$kind".also { segment[sid] = kind to it }
                val role = if (kind == "user_message_chunk") "user" else "assistant"
                if (role == "assistant") msg?.let { lastMessage[sid] = it }
                val full = texts.getOrPut(key) { StringBuilder() }.append(text).toString()
                publish(sid, Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msg ?: key, key, role, full, reasoning = kind == "agent_thought_chunk"))), key)
            }
            "tool_call", "tool_call_update" -> {
                val callId = u.str("toolCallId") ?: return
                segment.remove(sid)
                val t = tools.getOrPut(callId) { mutableMapOf() }.apply { u.forEach { (k, v) -> if (k != "sessionUpdate") put(k, v) } }
                val status = when ((t["status"] as? JsonPrimitive)?.contentOrNull) {
                    "completed" -> ToolStatus.DONE
                    "failed" -> ToolStatus.FAILED
                    "in_progress" -> ToolStatus.RUNNING
                    else -> ToolStatus.PENDING
                }
                val name = (t["_meta"] as? JsonObject)?.obj("claudeCode")?.str("toolName") ?: (t["name"] as? JsonPrimitive)?.contentOrNull ?: "tool"
                val output = ((t["rawOutput"] as? JsonPrimitive)?.contentOrNull
                    ?: (t["content"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.obj("content")?.str("text") }?.joinToString("\n")?.ifBlank { null })
                    // ponytail: output capped at 4k chars per event, like OpenCode's
                    ?.take(4_000)
                val call = ToolCall(lastMessage[sid] ?: callId, callId, name, (t["title"] as? JsonPrimitive)?.contentOrNull, (t["rawInput"] as? JsonObject)?.let(::inputText).orEmpty(), status, output)
                publish(sid, Draft(sid, EventType.TOOL_CALL, toData(call)), callId)
            }
            "plan" -> {
                val todos = buildJsonArray {
                    u["entries"]?.jsonArray.orEmpty().forEach { e -> e.jsonObject.let { add(buildJsonObject { put("content", it.str("content")); put("status", it.str("status")); put("priority", it.str("priority")) }) } }
                }
                publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject { put("type", "todo.updated"); putJsonObject("properties") { put("sessionID", sid); put("todos", todos) } }), "plan")
            }
            "current_mode_update" -> u.str("currentModeId")?.let { modeNow[sid] = it; publishMode(sid) }
            "usage_update" -> {
                u.obj("_meta")?.str("_claude/model")?.let { model[sid] = it }
                (u.obj("cost")?.get("amount") as? JsonPrimitive)?.doubleOrNull?.let { cost[sid] = it }
            }
        }
    }

    /** Sends a draft to phones (unless history is being replayed) and keeps it, under [key], for history. */
    private suspend fun publish(sid: String, d: Draft, key: String? = null) {
        if (key != null) synchronized(transcript) { transcript.getOrPut(sid) { LinkedHashMap() }[key] = d }
        if (sid !in replaying) emit(d)
    }

    private fun inputText(input: JsonObject) =
        listOf("command", "file_path", "path", "pattern", "url", "query").firstNotNullOfOrNull { input.str(it) } ?: input.toString()

    companion object {
        const val AGENT = "claude"
        const val PROVIDER = "claude"

        /** The adapter from npm, run through npx (cmd /c on Windows, where npx is a .cmd script). */
        fun defaultCommand(): List<String> {
            val npx = listOf("npx", "-y", "@agentclientprotocol/claude-agent-acp@latest")
            return if (System.getProperty("os.name").startsWith("Windows")) listOf("cmd", "/c") + npx else npx
        }

        /** Whether Claude Code is installed here (its CLI is on PATH). */
        fun installed(): Boolean = System.getenv("PATH").orEmpty().split(File.pathSeparator).any { d ->
            listOf("claude", "claude.exe", "claude.cmd").any { File(d, it).isFile }
        }
    }
}

private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
