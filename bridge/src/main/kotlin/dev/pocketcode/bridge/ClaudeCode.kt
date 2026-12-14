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
 *
 * The same client drives Grok Build (`grok agent stdio`, see [grok]): what its docs don't promise (listing and
 * reopening sessions, modes, models) is used when it answers and skipped when it doesn't.
 */
class ClaudeCode(
    private val command: List<String>,
    private val log: File,
    /** Claude Code's own folder (transcripts under projects/); null for an agent without Claude Code's transcripts. */
    private val claudeHome: File? = File(System.getenv("CLAUDE_CONFIG_DIR") ?: File(System.getProperty("user.home"), ".claude").path),
    /** Claude Desktop's session list, so sessions the phone starts or continues show there too; null in tests. */
    private val desktop: ClaudeDesktop? = null,
    /** The app's id in SessionInfo.agent and ModelInfo.providerId, and its name in messages. */
    val agent: String = AGENT,
    private val name: String = "Claude Code",
    /** ACP auth methods to try after initialize, in order (only those the agent offers). */
    private val auth: List<String> = emptyList(),
    /** Folders to list sessions of one by one, for an agent whose session/list covers one folder at a time. */
    private val listFolders: () -> List<String> = { emptyList() },
    private val emit: suspend (Draft) -> Unit,
) {
    private val claude = agent == AGENT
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

    /** Sessions started here, for an agent that can't list its own. */
    private val made = ConcurrentHashMap<String, SessionInfo>()

    suspend fun sessions(): List<SessionInfo> {
        // ponytail: first page only (the adapter returned all 197 here in one); follow nextCursor if that changes.
        val r = runCatching { request("session/list", JsonObject(emptyMap())) }.getOrElse { e -> if (claude) throw e else return made.values.toList() }
        val more = listFolders().flatMap { f -> runCatching { request("session/list", buildJsonObject { put("cwd", f) })["sessions"]?.jsonArray.orEmpty() }.getOrDefault(JsonArray(emptyList())) }
        return (r["sessions"]?.jsonArray.orEmpty() + more).map { it.jsonObject }.distinctBy { it.str("sessionId") }.map { s ->
            val id = s.str("sessionId").orEmpty()
            folders[id] = s.str("cwd").orEmpty()
            SessionInfo(id, s.str("title") ?: name, s.str("cwd").orEmpty(), s.str("updatedAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0, agent)
        }
    }

    suspend fun create(directory: String, title: String?): SessionInfo {
        val r = request("session/new", buildJsonObject { put("cwd", directory); putJsonArray("mcpServers") {} })
        val id = r.str("sessionId") ?: error("$name returned no session")
        folders[id] = directory
        live += id
        options(r)
        modes(id, r)
        config(id, r)
        // Remote sessions ask before shell and writes (PRD §13): Manual mode, whatever Claude Code defaults to.
        if (claude) runCatching { setMode(id, "default") }
        title?.let { t -> runCatching { request("session/set_title", buildJsonObject { put("sessionId", id); put("title", t) }) } }
        return SessionInfo(id, title ?: "New session", directory, System.currentTimeMillis(), agent).also { made[id] = it }
    }

    /** Switches the permission mode; phones hear it as a "claude.mode" event. */
    /** Sets one of the session's settings (effort, fast mode, …) and passes the new values on. */
    suspend fun setConfig(id: String, configId: String, value: String) {
        load(id)
        val r = request("session/set_config_option", buildJsonObject { put("sessionId", id); put("configId", configId); put("value", value) })
        config(id, r)
    }

    /**
     * The session's settings other than model and mode, which have their own pickers: effort, fast mode and the like,
     * as Claude Code lists them (each with its choices and current value).
     */
    private suspend fun config(id: String, r: JsonObject) {
        val all = r["configOptions"]?.jsonArray?.map { it.jsonObject } ?: return
        publish(id, Draft(id, EventType.OC_EVENT, buildJsonObject {
            put("type", "claude.config")
            putJsonObject("properties") {
                put("sessionID", id)
                putJsonArray("options") {
                    all.filter { it.str("id") !in setOf("model", "mode") && it.str("type") != "boolean" }.forEach { o ->
                        add(buildJsonObject {
                            put("id", o.str("id")); put("name", o.str("name") ?: o.str("id"))
                            put("currentValue", o.str("currentValue"))
                            putJsonArray("options") {
                                o["options"]?.jsonArray.orEmpty().forEach { c -> c.jsonObject.let { add(buildJsonObject { put("value", it.str("value")); put("name", it.str("name") ?: it.str("value")) }) } }
                            }
                        })
                    }
                }
            }
        }), "config")
    }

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
        // Only Claude's adapter is known to leave nothing behind; others' models come with their first session.
        if (modelList.isEmpty() && claude) runCatching {
            val r = request("session/new", buildJsonObject { put("cwd", System.getProperty("user.home")); putJsonArray("mcpServers") {} })
            options(r)
            r.str("sessionId")?.let { request("session/close", buildJsonObject { put("sessionId", it) }) }
        }
        return modelList
    }

    /** Whether [path] is a Claude Code session's folder (or inside one): the only places the phone may browse. */
    fun knows(path: String): Boolean {
        val p = File(path).canonicalPath
        return folders.values.any { f -> File(f).canonicalPath.let { p == it || p.startsWith(it + File.separator) } }
    }

    suspend fun history(id: String): List<Draft> {
        load(id)
        // Ends with whether a turn is running, so a reopened chat shows Stop (or not) correctly.
        return synchronized(transcript) { transcript[id]?.values?.toList().orEmpty() } + Draft(id, EventType.SESSION_STATUS, toData(SessionStatus(id in running || id in elsewhere)))
    }

    /** Background tasks per session: id → what the phone shows (name, description, state, summary, canStop). */
    private val tasks = ConcurrentHashMap<String, MutableMap<String, JsonObject>>()

    private suspend fun task(sid: String, u: JsonObject) {
        val id = u.str("asyncTaskId") ?: return
        val all = tasks.getOrPut(sid) { java.util.concurrent.ConcurrentSkipListMap() }
        val old = all[id] ?: JsonObject(emptyMap())
        val keep = listOf("name", "taskType", "description", "summary", "state", "canStop", "lastToolName")
        all[id] = JsonObject(old + u.filterKeys { it in keep } + ("id" to JsonPrimitive(id)) +
            (if (u.str("sessionUpdate") == "async_task_spawned") mapOf("state" to JsonPrimitive("running")) else emptyMap()))
        publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
            put("type", "claude.tasks")
            putJsonObject("properties") { put("sessionID", sid); put("tasks", JsonArray(all.values.toList())) }
        }), "tasks")
    }

    /** Stops background task [task] of session [id], leaving the turn running. */
    suspend fun stopTask(id: String, task: String): JsonObject =
        request("_session/async_task/stop", buildJsonObject { put("sessionId", id); put("asyncTaskId", task) })

    /** The account's usage limits (5-hour, weekly, …): `{pools: [{label, meters: [{label, usedPercent, resetsAt}]}]}`. */
    suspend fun quota(): JsonObject = request("quota/status", JsonObject(emptyMap()))

    /**
     * A copy of the session as a new one: all of it, or (with [beforeMessage], a user message's id) the part before
     * that message, so it can be asked differently.
     */
    suspend fun fork(id: String, beforeMessage: String?): SessionInfo {
        load(id)
        val r = runCatching {
            request("session/fork", buildJsonObject {
                put("sessionId", id); put("cwd", folders[id] ?: "."); putJsonArray("mcpServers") {}
                beforeMessage?.let { put("cursorId", "before:$it") }
            })
        }.getOrElse { throw IOException("$name couldn't fork this session: ${it.message}") }
        val fork = r.str("sessionId") ?: error("$name returned no session")
        folders[fork] = folders[id] ?: "."
        live += fork
        modes(fork, r)
        config(fork, r)
        return SessionInfo(fork, "Fork", folders[fork] ?: ".", System.currentTimeMillis(), agent).also { made[fork] = it }
    }

    suspend fun prompt(id: String, text: String, ref: ModelRef?, files: List<Attachment>) {
        load(id)
        check(id !in readOnly) { "This session's folder (${folders[id]}) no longer exists, so it can be read but not continued. Start a new session to carry on." }
        // A turn is running: steer it (Claude reads the message at its next step), as typing mid-turn in Claude Code does.
        if (id in running && files.isEmpty()) {
            val r = runCatching {
                request("_session/steering", buildJsonObject {
                    put("sessionId", id)
                    putJsonArray("prompt") { add(buildJsonObject { put("type", "text"); put("text", text) }) }
                    putJsonObject("_meta") { putJsonObject("steering") { put("idleBehavior", "promptRequired") } }
                })
            }.getOrNull()
            if (r?.str("outcome") == "injected") {
                val turn = "you-${System.nanoTime()}"
                publish(id, Draft(id, EventType.MESSAGE_DELTA, toData(MessageDelta(turn, turn, "user", text))), turn)
                return
            }
        }
        // One session, one Claude Code: if Claude Desktop (or a terminal's claude) has it open, it would go on beside us
        // with its own copy, and neither window would show the other's messages. Stop it there; carry on from here,
        // from the transcript on disk, which both read.
        if (id !in running && claude) {
            val others = runCatching { OtherClaude.with(id) }.getOrDefault(emptyList())
            if (others.isNotEmpty()) {
                others.forEach(OtherClaude::stop)
                elsewhere -= id
                runCatching { request("session/close", buildJsonObject { put("sessionId", id) }) }
                live -= id
                event(Style.accent("●") + " Stopped Claude Code on this computer in a session the phone continued")
                publish(id, Draft(id, EventType.ERROR, toData(ErrorData("moved", "Stopped this session in Claude Code on the computer, so it carries on from here. Reopen it there to see these messages."))))
            }
        }
        // Claude Desktop (or the CLI) wrote to this session since the adapter loaded it: reload, so the reply builds on that.
        val f = file(id)
        if (id in live && f != null && f.length() > (synced[id] ?: 0)) {
            runCatching { request("session/close", buildJsonObject { put("sessionId", id) }) }
            live -= id
        }
        load(id)
        if (ref != null && ref.providerId == agent) {
            request("session/set_config_option", buildJsonObject { put("sessionId", id); put("configId", "model"); put("value", ref.modelId) })
        }
        running += id
        val turn = "you-${System.nanoTime()}"
        val shown = text + files.filterNot { it.mime.startsWith("image/") }.joinToString("") { "\n(${it.filename} not sent: $name takes images only)" }
        publish(id, Draft(id, EventType.MESSAGE_DELTA, toData(MessageDelta(turn, turn, "user", shown))), turn)
        files.filter { it.mime.startsWith("image/") }.forEachIndexed { i, img ->
            publish(id, Draft(id, EventType.MESSAGE_DELTA, toData(MessageDelta(turn, "$turn:img$i", "user", "", image = img.url))), "$turn:img$i")
        }
        publish(id, Draft(id, EventType.SESSION_STATUS, toData(SessionStatus(true))))
        segment.remove(id)
        scope.launch { try {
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
            val usage = Usage(if (claude) "anthropic" else agent, model[id].orEmpty(), (u?.num("inputTokens") ?: 0) + (u?.num("cachedReadTokens") ?: 0) + (u?.num("cachedWriteTokens") ?: 0), u?.num("outputTokens") ?: 0, cost[id] ?: 0.0)
            val stop = r.getOrNull()?.str("stopReason")
            val err = r.exceptionOrNull()?.message ?: stop?.takeIf { it == "refusal" || it == "max_tokens" }?.let { "$name stopped: $it" }
            publish(id, Draft(id, EventType.MESSAGE_FINAL, JsonObject(toData(MessageFinal(msg, "assistant", model[id], err)) + ("usage" to toData(usage)))), "final:$msg")
            publish(id, Draft(id, EventType.SESSION_STATUS, toData(SessionStatus(false))))
            publishDiff(id)
            // What the adapter wrote this turn was already sent live; follow the file from here.
            file(id)?.length()?.let { synced[id] = it; offsets[id] = it }
            desktop?.let { d -> runCatching { d.sync(id, folders[id] ?: ".", file(id)) }.onFailure { event(Style.bad("●") + " Claude Desktop's session list: ${it.message}") } }
        } finally {
            running -= id
            // Asks still open when the turn ends can't be answered any more: clear their cards.
            asks.filterValues { it.sessionId == id }.keys.forEach { resolved(id, it) }
        } }
    }

    /**
     * Whether the transcript's last message leaves a turn open (a prompt or tool result waiting, or a reply that
     * didn't stop), written in the last two minutes.
     */
    // ponytail: a turn Desktop abandoned mid-way reads as working until the next line; a timeout if that shows up
    internal fun midTurn(f: File): Boolean {
        if (System.currentTimeMillis() - f.lastModified() > 120_000) return false
        val tail = java.io.RandomAccessFile(f, "r").use { r ->
            val from = maxOf(0L, r.length() - 262_144)
            r.seek(from); ByteArray((r.length() - from).toInt()).also { r.readFully(it) }
        }.decodeToString()
        val last = tail.lines().asReversed().firstNotNullOfOrNull { l ->
            runCatching { ProtocolJson.parseToJsonElement(l) as JsonObject }.getOrNull()?.takeIf { it.str("type") in setOf("user", "assistant") && it.str("isSidechain") != "true" }
        } ?: return false
        return last.str("type") == "user" || last.obj("message")?.str("stop_reason") !in setOf("end_turn", "stop_sequence", "max_tokens", "refusal")
    }

    /** Takes an ask's card off phones and out of history, as declined. */
    suspend fun resolved(sid: String, approvalId: String) {
        asks.remove(approvalId)
        synchronized(transcript) { transcript[sid]?.remove("ask:$approvalId") }
        emit(Draft(sid, EventType.APPROVAL_RESOLVED, toData(ApprovalResolved(approvalId, Decision.REJECT, "stopped"))))
    }

    suspend fun cancel(id: String) {
        // Requests still waiting on the phone are answered "cancelled", as ACP requires before the turn can end.
        asks.filterValues { it.sessionId == id }.keys.forEach { a ->
            asks[a]?.let { answer(it, buildJsonObject { put("outcome", "cancelled") }) }
            resolved(id, a)
        }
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

    /** Each model's context window, as the adapter reports it during a turn; kept for chats opened without one. */
    private val windowsFile = File(log.parentFile, "context-windows.json")
    private val windows = ConcurrentHashMap<String, Long>().apply {
        runCatching { (ProtocolJson.parseToJsonElement(windowsFile.readText()) as JsonObject).forEach { (k, v) -> (v as? JsonPrimitive)?.longOrNull?.let { put(k, it) } } }
    }

    private fun learnWindow(model: String, size: Long) {
        if (size <= 0 || windows.put(model, size) == size) return
        runCatching { windowsFile.writeText(JsonObject(windows.mapValues { JsonPrimitive(it.value) }).toString()) }
    }

    /**
     * How full the context is from a reply's token usage (what Claude Code counts: input, cache reads and writes,
     * output), for chats opened or followed without a turn of the adapter's. The window is the model's as last
     * reported, else Claude Code's own default for a model it doesn't know (1M).
     */
    private suspend fun contextFrom(sid: String, modelId: String?, usage: JsonObject) {
        val used = listOf("input_tokens", "cache_read_input_tokens", "cache_creation_input_tokens", "output_tokens").sumOf { (usage[it] as? JsonPrimitive)?.longOrNull ?: 0L }
        if (used <= 0) return
        val size = modelId?.let { windows[it] } ?: windows.entries.firstOrNull { modelId != null && it.key.startsWith(modelId) }?.value ?: 1_000_000L
        publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
            put("type", "claude.context"); putJsonObject("properties") { put("sessionID", sid); put("used", used); put("size", size) }
        }), "context")
    }

    /** The context of a chat just opened: from the last reply in its saved transcript. */
    private suspend fun contextOnOpen(sid: String) {
        val f = file(sid) ?: return
        val tail = kotlinx.coroutines.withContext(Dispatchers.IO) {
            java.io.RandomAccessFile(f, "r").use { r ->
                val n = minOf(r.length(), 512_000L); r.seek(r.length() - n); ByteArray(n.toInt()).also(r::readFully)
            }
        }
        val last = String(tail, Charsets.UTF_8).lines().asReversed().firstNotNullOfOrNull { l ->
            if (!l.contains("\"usage\"") || !l.contains("\"assistant\"")) return@firstNotNullOfOrNull null
            runCatching { ProtocolJson.parseToJsonElement(l).jsonObject }.getOrNull()
                ?.takeIf { it.str("type") == "assistant" && it.str("isSidechain") != "true" }?.obj("message")
        } ?: return
        last.obj("usage")?.let { contextFrom(sid, last.str("model"), it) }
    }

    /** For tests: session [id] works in [folder]. */
    internal fun remember(id: String, folder: String) { folders[id] = folder }

    /** Sessions whose folder is gone (a worktree Claude Desktop removed): shown from their transcript, read-only. */
    private val readOnly = ConcurrentHashMap.newKeySet<String>()

    private suspend fun load(id: String) {
        if (id in live || id in readOnly) return
        synchronized(transcript) { transcript[id] = LinkedHashMap() }
        // Claude Code won't open a session in a folder that no longer exists; its transcript still has the chat.
        val folder = folders[id]
        val saved = file(id)
        if (folder != null && !File(folder).isDirectory && saved != null) {
            val lines = saved.readLines()
            replaying += id
            try { lines.forEach { l -> runCatching { followed(id, ProtocolJson.parseToJsonElement(l).jsonObject) } } } finally { replaying -= id }
            readOnly += id
            return
        }
        replaying += id
        val size = file(id)?.length()
        try {
            val r = runCatching { request("session/load", buildJsonObject { put("sessionId", id); put("cwd", folders[id] ?: "."); putJsonArray("mcpServers") {} }) }.getOrElse { e ->
                if (claude) throw e
                // Not every agent reopens past sessions: show why, and still let a prompt try.
                publish(id, Draft(id, EventType.ERROR, toData(ErrorData("no_history", "$name didn't reopen this session (${e.message}), so its earlier messages aren't shown here."))), "no_history")
                live += id
                return
            }
            options(r)
            modes(id, r)
            config(id, r)
            publishDiff(id)
            if (synchronized(transcript) { transcript[id]?.containsKey("context") } != true) contextOnOpen(id)
            live += id
            size?.let { synced[id] = it; offsets[id] = it }
            file(id)?.let { if (midTurn(it)) elsewhere += id else elsewhere -= id }
            follow(id)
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
            .map { ModelInfo(agent, it.str("value").orEmpty(), it.str("name") ?: it.str("value").orEmpty()) }
    }

    private suspend fun writer(): Writer = lock.withLock {
        out?.takeIf { proc?.isAlive == true }?.let { return it }
        log.parentFile?.mkdirs()
        val p = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.appendTo(log)).start()
        val w = p.outputStream.bufferedWriter(Charsets.UTF_8)
        proc = p; out = w; live.clear()
        scope.launch {
            p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line -> runCatching { receive(ProtocolJson.parseToJsonElement(line).jsonObject) }.onFailure { event(Style.bad("●") + " $name: ${it.message}") } }
            }
            calls.values.forEach { it.completeExceptionally(IOException("$name stopped. See ${log.path}")) }
            calls.clear()
        }
        val init = call(w, "initialize", buildJsonObject {
            put("protocolVersion", 1)
            // No file or terminal access offered: Claude Code uses its own tools, and asks the phone before running them.
            putJsonObject("clientCapabilities") {
                putJsonObject("fs") { put("readTextFile", false); put("writeTextFile", false) }
                put("terminal", false)
                // Claude's AskUserQuestion tool is on only for clients that can show a form.
                putJsonObject("elicitation") { putJsonObject("form") {} }
                // A suggested next prompt after each turn, like Claude Code's grey suggestion.
                putJsonObject("session") { putJsonObject("promptSuggestions") {} }
                // Background work (shells, agents, monitors) as tasks with a state and a stop: only this part of
                // JetBrains' AIR extension, nothing else of it.
                putJsonObject("_meta") { putJsonObject("jetbrains") { putJsonObject("air") { put("version", 1); putJsonArray("capabilities") { add(JsonPrimitive("asyncTasks")) } } } }
            }
            putJsonObject("clientInfo") { put("name", "pocketcode-bridge"); put("version", VERSION) }
        })
        // Signed in already (`grok login`) or by API key: say which, headless, so nothing opens a browser here.
        authMethod(init["authMethods"]?.jsonArray?.mapNotNull { (it as? JsonObject)?.str("id") }, auth)?.let { m ->
            runCatching { call(w, "authenticate", buildJsonObject { put("methodId", m); putJsonObject("_meta") { put("headless", true) } }) }
                .onFailure { event(Style.bad("●") + " $name sign-in: ${it.message}") }
        }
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
                if (err != null) call.completeExceptionally(IOException(err.str("message") ?: "$name error")) else call.complete(m["result"] ?: JsonObject(emptyMap()))
            }
            method == "session/request_permission" && id != null -> m.obj("params")?.let { permission(id, it) }
            method == "elicitation/create" && id != null -> m.obj("params")?.let { form(id, it) }
            id != null -> write(writer(), buildJsonObject {
                event(Style.dim("●") + " $name asked for $method, which PocketCode doesn't answer yet")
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
        // Leaving plan mode offers several kinds of "yes" (auto mode, bypass, accept edits, approve each edit): ask with
        // Claude's own choices, under the plan, instead of a generic Allow that could pick one silently.
        val plan = input?.str("plan")
        if (plan != null || options.size > 3) {
            val qid = "claude-q-${System.nanoTime()}"
            val names = options.map { it.jsonObject.str("name").orEmpty() }
            forms[qid] = Form(sid, rpcId, emptyList(), options)
            return publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
                put("type", "question.asked")
                putJsonObject("properties") {
                    put("id", qid); put("sessionID", sid)
                    putJsonArray("questions") {
                        add(buildJsonObject {
                            put("question", plan ?: call?.str("title") ?: "Continue?")
                            put("header", call?.str("title") ?: "Ready to code?")
                            put("plan", plan != null)
                            putJsonArray("options") { names.forEach { n -> add(buildJsonObject { put("label", n) }) } }
                            put("custom", false)
                        })
                    }
                }
            }), "q:$qid")
        }
        val approvalId = "claude-${(rpcId as? JsonPrimitive)?.contentOrNull}-${System.nanoTime()}"
        val shown = listOfNotNull(Decision.ONCE, Decision.ALWAYS.takeIf { "allow_always" in kinds }, Decision.REJECT)
        asks[approvalId] = Ask(sid, rpcId, options)
        // An edit shows its change: ACP's diff content, else the edit tool's own input.
        val toolName = call?.obj("_meta")?.obj("claudeCode")?.str("toolName") ?: when {
            input?.containsKey("edits") == true -> "MultiEdit"; input?.containsKey("old_string") == true -> "Edit"; input?.containsKey("content") == true -> "Write"; else -> null
        }
        val patch = (call?.get("content") as? JsonArray)?.mapNotNull { c -> (c as? JsonObject)?.takeIf { it.str("type") == "diff" } }
            ?.mapNotNull { d -> Local.patch(d.str("oldText").orEmpty(), d.str("newText").orEmpty())?.let { Local.header(d.str("path"), d.str("oldText") == null) + it } }
            ?.joinToString("")?.ifEmpty { null } ?: toolName?.let { Local.patchOf(it, input) }
        val d = Draft(sid, EventType.APPROVAL_REQUESTED, toData(ApprovalRequested(approvalId, kind, title, detail, classifyRisk(kind, detail), call?.str("title"), shown, patch)))
        publish(sid, d, "ask:$approvalId")
    }

    /** A form Claude is waiting on: AskUserQuestion fields ([fields]: key, its "Other" key, multi-select), or a plan approval ([choices]). */
    private data class Form(val sessionId: String, val rpcId: JsonElement, val fields: List<Triple<String, String, Boolean>>, val choices: JsonArray? = null)
    private val forms = ConcurrentHashMap<String, Form>()

    fun asking(id: String) = forms.containsKey(id)

    /** Claude's AskUserQuestion, as the app's question card: one card, a question per field, "Other" as free text. */
    private suspend fun form(rpcId: JsonElement, p: JsonObject) {
        val sid = p.str("sessionId") ?: return
        val props = p.obj("requestedSchema")?.obj("properties") ?: return
        val keys = props.keys.filter { !it.endsWith("_custom") }
        val qid = "claude-q-${System.nanoTime()}"
        forms[qid] = Form(sid, rpcId, keys.map { k -> Triple(k, "${k}_custom", props.obj(k)?.str("type") == "array") })
        publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
            put("type", "question.asked")
            putJsonObject("properties") {
                put("id", qid); put("sessionID", sid)
                putJsonArray("questions") {
                    keys.forEach { k ->
                        val f = props.obj(k) ?: return@forEach
                        val opts = (f["oneOf"] ?: f.obj("items")?.get("anyOf"))?.jsonArray.orEmpty().map { it.jsonObject }
                        add(buildJsonObject {
                            put("question", f.str("description") ?: p.str("message").orEmpty())
                            put("header", f.str("title").orEmpty())
                            putJsonArray("options") { opts.forEach { o -> add(buildJsonObject { put("label", o.str("title") ?: o.str("const").orEmpty()); put("description", o.str("description").orEmpty()) }) } }
                            put("multiple", f.str("type") == "array")
                            put("custom", props.containsKey("${k}_custom"))
                        })
                    }
                }
            }
        }), "q:$qid")
    }

    /** The phone's answer to a question card: one list of picked labels (or typed text) per question; null = skipped. */
    suspend fun answerForm(qid: String, answers: List<List<String>>?) {
        val f = forms.remove(qid) ?: return
        synchronized(transcript) { transcript[f.sessionId]?.remove("q:$qid") }
        val choices = f.choices
        if (choices != null) {
            // Plan approval: the picked choice's option, or "keep planning" when skipped.
            val picked = answers?.firstOrNull()?.firstOrNull()
            val option = choices.map { it.jsonObject }.let { os -> os.firstOrNull { it.str("name") == picked } ?: os.firstOrNull { it.str("kind")?.startsWith("reject") == true } }
            answer(Ask(f.sessionId, f.rpcId, choices), buildJsonObject {
                if (option == null) put("outcome", "cancelled") else { put("outcome", "selected"); put("optionId", option.str("optionId")) }
            })
        } else write(writer(), buildJsonObject {
            put("jsonrpc", "2.0"); put("id", f.rpcId)
            putJsonObject("result") {
                if (answers == null) put("action", "decline") else {
                    put("action", "accept")
                    putJsonObject("content") {
                        f.fields.forEachIndexed { i, (key, custom, multi) ->
                            val picked = answers.getOrNull(i).orEmpty()
                            if (picked.isEmpty()) return@forEachIndexed
                            // ponytail: a typed answer that equals an option label counts as that option
                            if (multi) putJsonArray(key) { picked.forEach { add(JsonPrimitive(it)) } } else put(key, picked.first())
                            if (!multi && picked.size > 1) put(custom, picked.drop(1).joinToString(", "))
                        }
                    }
                }
            }
        })
        emit(Draft(f.sessionId, EventType.OC_EVENT, buildJsonObject { put("type", "question.replied"); putJsonObject("properties") { put("requestID", qid) } }))
    }

    private suspend fun update(sid: String, u: JsonObject) {
        when (val kind = u.str("sessionUpdate")) {
            "user_message_chunk", "agent_message_chunk", "agent_thought_chunk" -> {
                val content = u.obj("content") ?: return
                if (content.str("type") == "image") {
                    val msg = u.str("messageId") ?: System.nanoTime().toString()
                    val key = "$msg:img${images.merge(msg, 1, Int::plus)}"
                    val url = "data:${content.str("mimeType") ?: "image/png"};base64,${content.str("data").orEmpty()}"
                    return publish(sid, Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msg, key, if (kind == "user_message_chunk") "user" else "assistant", "", image = url))), key)
                }
                val text = content.takeIf { it.str("type") == "text" }?.str("text") ?: return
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
                // A file edit: ACP's diff content (old and new text), else the tool's own input.
                val patch = (t["content"] as? JsonArray)?.mapNotNull { c -> (c as? JsonObject)?.takeIf { it.str("type") == "diff" } }
                    ?.mapNotNull { d -> Local.patch(d.str("oldText").orEmpty(), d.str("newText").orEmpty())?.let { Local.header(d.str("path"), d.str("oldText") == null) + it } }?.joinToString("")?.ifEmpty { null }
                    ?: Local.patchOf(name, t["rawInput"] as? JsonObject)
                val call = ToolCall(lastMessage[sid] ?: callId, callId, name, (t["title"] as? JsonPrimitive)?.contentOrNull, (t["rawInput"] as? JsonObject)?.let(::inputText).orEmpty(), status, output, patch)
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
                (u["size"] as? JsonPrimitive)?.longOrNull?.let { size -> (u.obj("_meta")?.str("_claude/model") ?: model[sid])?.let { learnWindow(it, size) } }
                (u.obj("cost")?.get("amount") as? JsonPrimitive)?.doubleOrNull?.let { cost[sid] = it }
                // How full the context window is, for the chat's header.
                val used = (u["used"] as? JsonPrimitive)?.longOrNull
                val size = (u["size"] as? JsonPrimitive)?.longOrNull
                if (used != null && size != null && size > 0) publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
                    put("type", "claude.context"); putJsonObject("properties") { put("sessionID", sid); put("used", used); put("size", size) }
                }), "context")
            }
            "config_option_update" -> config(sid, u)
            "async_task_spawned", "async_task_progress", "async_task_state_update" -> task(sid, u)
            "prompt_suggestions_update" -> publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
                put("type", "claude.suggestion")
                putJsonObject("properties") {
                    put("sessionID", sid)
                    put("text", u["suggestions"]?.jsonArray?.firstOrNull()?.jsonObject?.get("prompt")?.jsonArray?.firstOrNull()?.jsonObject?.str("text"))
                }
            }), "suggestion")
            // Claude Code's slash commands (its own, the project's and plugins'), for the composer's / list.
            "available_commands_update" -> publish(sid, Draft(sid, EventType.OC_EVENT, buildJsonObject {
                put("type", "claude.commands")
                putJsonObject("properties") {
                    put("sessionID", sid)
                    putJsonArray("commands") {
                        u["availableCommands"]?.jsonArray.orEmpty().forEach { c -> c.jsonObject.let { add(buildJsonObject { put("name", it.str("name")); put("description", it.str("description")) }) } }
                    }
                }
            }), "commands")
        }
    }

    // ---- Following sessions that Claude Desktop or the CLI is running ----

    private val paths = ConcurrentHashMap<String, File>()
    private val images = ConcurrentHashMap<String, Int>()
    /** Session -> bytes of its transcript file the adapter has seen (load or its own turn), and the phone has been sent. */
    private val synced = ConcurrentHashMap<String, Long>()
    private val offsets = ConcurrentHashMap<String, Long>()
    /** Sessions with a phone turn running in the adapter: it streams those itself, so the file isn't followed then. */
    private val running = ConcurrentHashMap.newKeySet<String>()
    /** Sessions Claude Desktop or the CLI is mid-turn in, from their transcript. */
    private val elsewhere = ConcurrentHashMap.newKeySet<String>()
    private val queuedShown = ConcurrentHashMap.newKeySet<String>()
    private val following = ConcurrentHashMap.newKeySet<String>()
    private val followedTools = ConcurrentHashMap<String, ToolCall>()

    /** Claude Code's transcript of a session: projects/<folder>/<id>.jsonl in its config folder. */
    private fun file(id: String): File? = paths[id] ?: claudeHome?.let { File(it, "projects") }?.listFiles()?.map { File(it, "$id.jsonl") }?.firstOrNull { it.isFile }?.also { paths[id] = it }

    /**
     * Sends phones each step another Claude Code process (Desktop, the CLI) appends to an open session's transcript,
     * a step at a time as it's written. ponytail: polls every 0.7 s and never stops once a session is opened; a file
     * watcher and closing on idle if many sessions get followed.
     */
    private fun follow(id: String) {
        if (!following.add(id)) return
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(700)
                val f = file(id) ?: continue
                val start = offsets[id] ?: continue
                val len = f.length()
                if (id in running || len == start) continue
                if (len < start) { offsets[id] = len; continue }
                val bytes = java.io.RandomAccessFile(f, "r").use { r -> r.seek(start); ByteArray((len - start).toInt()).also(r::readFully) }
                val end = bytes.lastIndexOf('\n'.code.toByte())
                if (end < 0) continue // a line still being written
                offsets[id] = start + end + 1
                String(bytes, 0, end, Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.forEach { line ->
                    runCatching { followed(id, ProtocolJson.parseToJsonElement(line).jsonObject) }
                }
            }
        }
    }

    /** One transcript line as drafts, keyed like the adapter's replay so nothing shows twice. */
    internal suspend fun followed(sid: String, r: JsonObject) {
        if (r.str("isSidechain") == "true" || r.str("isMeta") == "true") return
        // Typed in Desktop while a turn ran: an "enqueue" line at once, a queued_command attachment when Claude takes
        // it. Shown from whichever comes first, once.
        if (r.str("type") == "queue-operation" || r.str("type") == "attachment") {
            // The prompt is plain text, or (with a picture attached) a list of text and image blocks.
            val prompt = when (r.str("type")) {
                "queue-operation" -> r["content"].takeIf { r.str("operation") == "enqueue" }
                else -> r.obj("attachment")?.takeIf { it.str("type") == "queued_command" && it.str("commandMode") != "bash" }?.get("prompt")
            } ?: return
            val blocks = (prompt as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            val text = ((prompt as? JsonPrimitive)?.content ?: blocks.filter { it.str("type") == "text" }.joinToString("\n") { it.str("text").orEmpty() })
                .trim().takeUnless { it.startsWith("<") } ?: return
            val images = blocks.filter { it.str("type") == "image" }.mapNotNull { b ->
                b.obj("source")?.takeIf { it.str("type") == "base64" }?.let { "data:${it.str("media_type") ?: "image/png"};base64,${it.str("data").orEmpty()}" }
            }
            if (text.isEmpty() && images.isEmpty()) return
            val key = "queued:${text.hashCode()}"
            if (!queuedShown.add("$sid/$key")) return
            images.forEachIndexed { i, url -> publish(sid, Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(key, "$key:img$i", "user", "", image = url))), "$key:img$i") }
            if (text.isNotEmpty()) publish(sid, Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(key, key, "user", text))), key)
            return
        }
        val m = r.obj("message") ?: return
        val blocks = (m["content"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?: m.str("content")?.let { listOf(buildJsonObject { put("type", "text"); put("text", it) }) } ?: return
        fun delta(key: String, msg: String, role: String, text: String, reasoning: Boolean = false, image: String? = null) =
            Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msg, key, role, text, reasoning, image)))
        when (r.str("type")) {
            "user" -> {
                val uuid = r.str("uuid") ?: return
                var asked = false
                blocks.forEachIndexed { i, b ->
                    when (b.str("type")) {
                        "text" -> b.str("text")?.takeUnless { it.isBlank() || it.trimStart().startsWith("<") }?.let {
                            // Already shown from its "enqueue" line (typed while Claude was busy, taken right after):
                            // this replaces that copy instead of showing the message twice.
                            val queued = "queued:${it.trim().hashCode()}"
                            val key = if (queuedShown.remove("$sid/$queued")) queued else "$uuid:user_message_chunk"
                            publish(sid, delta(key, uuid, "user", it), key); asked = true
                        }
                        "image" -> b.obj("source")?.let { s ->
                            publish(sid, delta("$uuid:img$i", uuid, "user", "", image = "data:${s.str("media_type") ?: "image/png"};base64,${s.str("data").orEmpty()}"), "$uuid:img$i")
                        }
                        "tool_result" -> {
                            val id = b.str("tool_use_id") ?: return@forEachIndexed
                            val before = followedTools[id] ?: synchronized(transcript) { transcript[sid]?.get(id) }?.let { ProtocolJson.decodeFromJsonElement(ToolCall.serializer(), it.data) }
                                ?: ToolCall(lastMessage[sid] ?: id, id, "tool", status = ToolStatus.RUNNING)
                            val out = (b["content"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("text") }?.joinToString("\n") ?: b.str("content")
                            val call = before.copy(status = if (b.str("is_error") == "true") ToolStatus.FAILED else ToolStatus.DONE, output = out?.take(4_000))
                            followedTools[id] = call
                            publish(sid, Draft(sid, EventType.TOOL_CALL, toData(call)), id)
                        }
                    }
                }
                if (asked) {
                    elsewhere += sid
                    publish(sid, Draft(sid, EventType.SESSION_STATUS, toData(SessionStatus(true))))
                }
            }
            "assistant" -> {
                m.obj("usage")?.let { contextFrom(sid, m.str("model"), it) }
                val msg = m.str("id") ?: r.str("uuid") ?: return
                lastMessage[sid] = msg
                m.str("model")?.let { model[sid] = it }
                blocks.forEach { b ->
                    when (b.str("type")) {
                        "text" -> b.str("text")?.let { t ->
                            val key = "$msg:agent_message_chunk"
                            publish(sid, delta(key, msg, "assistant", texts.getOrPut(key) { StringBuilder() }.append(t).toString()), key)
                        }
                        "thinking" -> b.str("thinking")?.takeIf { it.isNotBlank() }?.let { t ->
                            val key = "$msg:agent_thought_chunk"
                            publish(sid, delta(key, msg, "assistant", texts.getOrPut(key) { StringBuilder() }.append(t).toString(), reasoning = true), key)
                        }
                        "tool_use" -> {
                            val id = b.str("id") ?: return@forEach
                            val call = ToolCall(msg, id, b.str("name") ?: "tool", null, b.obj("input")?.let(::inputText).orEmpty(), ToolStatus.RUNNING,
                                patch = Local.patchOf(b.str("name").orEmpty(), b.obj("input")))
                            followedTools[id] = call
                            publish(sid, Draft(sid, EventType.TOOL_CALL, toData(call)), id)
                        }
                    }
                }
                val done = m.str("stop_reason") in setOf("end_turn", "stop_sequence", "max_tokens", "refusal")
                if (done) {
                    publish(sid, Draft(sid, EventType.MESSAGE_FINAL, toData(MessageFinal(msg, "assistant", m.str("model")))), "final:$msg")
                    publishDiff(sid)
                }
                if (done) elsewhere -= sid else elsewhere += sid
                publish(sid, Draft(sid, EventType.SESSION_STATUS, toData(SessionStatus(!done))))
            }
        }
    }

    /** The session folder's uncommitted git changes, for the chat's Changes list. */
    private suspend fun publishDiff(sid: String) {
        val folder = folders[sid] ?: return
        val files = kotlinx.coroutines.withContext(Dispatchers.IO) { Local.diff(folder) }
        publish(sid, Draft(sid, EventType.DIFF_UPDATED, toData(dev.pocketcode.protocol.DiffUpdated(files))), "diff")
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

        const val GROK = "grok"

        /**
         * Grok Build over ACP (`grok agent stdio`). Signed in with `grok login` (cached_token), or XAI_API_KEY
         * (xai.api_key) when that's set.
         */
        fun grok(log: File, emit: suspend (Draft) -> Unit) = ClaudeCode(
            listOf(grokExe()?.path ?: "grok", "agent", "stdio").let { if (grokExe() == null && System.getProperty("os.name").startsWith("Windows")) listOf("cmd", "/c") + it else it },
            log, claudeHome = null, agent = GROK, name = "Grok Build",
            // Signed in with `grok login` (Cursor or xAI): cached_token. XAI_API_KEY, when set, first.
            auth = if (System.getenv("XAI_API_KEY").isNullOrBlank()) listOf("cached_token") else listOf("xai.api_key", "cached_token"),
            listFolders = ::grokFolders,
            emit = emit,
        )

        private val grokHome get() = File(System.getenv("GROK_HOME") ?: File(System.getProperty("user.home"), ".grok").path)

        /** Grok's own install (~/.grok/bin), found even when this process started before the installer changed PATH. */
        private fun grokExe(): File? = listOf("grok.exe", "grok").map { File(grokHome, "bin/$it") }.firstOrNull { it.isFile }

        /**
         * The folders Grok has sessions in: ~/.grok/sessions/<URL-encoded folder>/, or a `.cwd` file inside when the
         * name was too long (Grok's docs, Session Management → Storage Layout).
         */
        internal fun grokFolders(home: File = grokHome): List<String> = File(home, "sessions").listFiles()?.filter { it.isDirectory }?.map { d ->
            File(d, ".cwd").takeIf { it.isFile }?.readText()?.trim() ?: java.net.URLDecoder.decode(d.name, Charsets.UTF_8)
        }.orEmpty()

        /** Whether Grok Build's CLI is here: in its own folder or on PATH. */
        fun grokInstalled(): Boolean = grokExe() != null || System.getenv("PATH").orEmpty().split(File.pathSeparator).any { d -> listOf("grok", "grok.exe", "grok.cmd").any { File(d, it).isFile } }

        /** The first of [wanted] the agent offers (any of them when it lists none); null when there's nothing to try. */
        internal fun authMethod(offered: List<String>?, wanted: List<String>): String? =
            wanted.firstOrNull { offered == null || it in offered }

        /** Whether Claude Code is used here: its CLI on PATH, or its sessions folder (Claude Desktop has one, the CLI may be off PATH). */
        fun installed(): Boolean = File(System.getenv("CLAUDE_CONFIG_DIR") ?: File(System.getProperty("user.home"), ".claude").path, "projects").isDirectory ||
            System.getenv("PATH").orEmpty().split(File.pathSeparator).any { d -> listOf("claude", "claude.exe", "claude.cmd").any { File(d, it).isFile } }
    }
}

private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())

/** An app id from BridgeInfo.agents as people know it. */
fun appName(id: String?) = when (id) { ClaudeCode.AGENT -> "Claude Code"; ClaudeCode.GROK -> "Grok Build"; Cursor.AGENT -> "Cursor"; else -> "OpenCode" }

/**
 * Claude Code processes outside this bridge with a session open: Claude Desktop runs one per open session
 * (`claude.exe … --resume=<id>`), and so does `claude --resume <id>` in a terminal. A `/resume` typed inside the CLI
 * leaves no trace in the command line, so that one isn't found.
 */
internal object OtherClaude {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    fun with(sessionId: String): List<Long> {
        require(sessionId.matches(Regex("[A-Za-z0-9_-]+"))) { "Not a session id" }
        val mine = ProcessHandle.current().descendants().map { it.pid() }.toList().toSet() + ProcessHandle.current().pid()
        // Encoded, so Windows' argument quoting can't mangle the script's quotes.
        val script = "Get-CimInstance Win32_Process -Filter \"Name='claude.exe' or Name='node.exe'\" | ForEach-Object { [string]\$_.ProcessId + ' ' + \$_.CommandLine }"
        val cmd = if (windows) listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand",
            java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE)))
        else listOf("ps", "-axo", "pid=,command=")
        val out = ProcessBuilder(cmd).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }
        return matching(out, sessionId).filter { it !in mine }
    }

    /** Pids from "pid command line" rows whose command resumes [sessionId]. */
    internal fun matching(rows: String, sessionId: String): List<Long> {
        val re = Regex("""--(resume|session-id)[= ]\"?""" + Regex.escape(sessionId) + """(\b|")""")
        return rows.lines().mapNotNull { l ->
            val t = l.trim()
            t.substringBefore(' ').toLongOrNull()?.takeIf { re.containsMatchIn(t.substringAfter(' ')) }
        }
    }

    fun stop(pid: Long) {
        ProcessHandle.of(pid).ifPresent { h ->
            h.descendants().forEach { it.destroy() }
            h.destroy()
            runCatching { h.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS) }
        }
    }
}
