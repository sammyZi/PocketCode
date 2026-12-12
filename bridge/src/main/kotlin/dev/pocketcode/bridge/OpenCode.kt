package dev.pocketcode.bridge

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.Attachment
import dev.pocketcode.protocol.ApprovalResolved
import dev.pocketcode.protocol.DiffUpdated
import dev.pocketcode.protocol.ErrorData
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.FileDiff
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.MessageFinal
import dev.pocketcode.protocol.ModelInfo
import dev.pocketcode.protocol.ModelRef
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.Risk
import dev.pocketcode.protocol.SessionInfo
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import dev.pocketcode.protocol.Usage
import dev.pocketcode.protocol.classifyRisk
import dev.pocketcode.protocol.toData
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.request
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode

import kotlinx.coroutines.launch
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A unified event before the hub stamps it with an id and timestamp. */
data class Draft(val sessionId: String?, val type: String, val data: JsonObject)

/**
 * Adapter for `opencode serve` (verified against opencode 1.19.6, classic routes).
 * Talks HTTP for commands and `/global/event` SSE for everything that happens.
 */
class OpenCode(private val baseUrl: String, password: String?, username: String = "opencode") {
    private val http = HttpClient(OkHttp) {
        install(SSE)
        install(io.ktor.client.plugins.websocket.WebSockets)
        engine {
            config {
                readTimeout(0, TimeUnit.SECONDS) // SSE stays open for hours
                // OkHttp's default of 5 calls per host starves everything else once a few terminals (WebSockets,
                // which hold their slot while open) and long prompt calls are running.
                dispatcher(okhttp3.Dispatcher().apply { maxRequests = 256; maxRequestsPerHost = 128 })
            }
        }
        defaultRequest {
            url(baseUrl.trimEnd('/') + "/")
            if (password != null) {
                val basic = Base64.getEncoder().encodeToString("$username:$password".toByteArray())
                header(HttpHeaders.Authorization, "Basic $basic")
            }
        }
    }

    private val partText = ConcurrentHashMap<String, String>()
    private val roles = ConcurrentHashMap<String, String>()
    private val finished = ConcurrentHashMap.newKeySet<String>()

    /** Who answered an approval (phone or rule), so `permission.replied` can say where the decision came from. */
    private val answeredBy = ConcurrentHashMap<String, String>()

    /** What each open permission request was about, for allow rules. */
    data class Ask(val sessionId: String?, val directory: String?, val kind: String, val patterns: List<String>, val always: List<String>, val risk: Risk)
    val asks = ConcurrentHashMap<String, Ask>()

    suspend fun health(): Boolean = runCatching { http.get("global/health").status.isSuccess() }.getOrDefault(false)

    suspend fun version(): String? = runCatching { json(http.get("global/health")).jsonObject.str("version") }.getOrNull()

    /**
     * OpenCode keeps sessions per project and looks them up in the project named by `?directory=`
     * (its own folder when absent), so every session call carries the session's project folder.
     */
    private val dirs = ConcurrentHashMap<String, String>()

    private fun HttpRequestBuilder.project(sessionId: String?) {
        sessionId?.let(dirs::get)?.let { parameter("directory", it) }
    }

    /** Sessions in [directory], or in every project OpenCode knows when it's null. Sub-agent and archived ones are hidden. */
    suspend fun sessions(directory: String?): List<SessionInfo> {
        val list = if (directory != null) json(http.get("session") { parameter("directory", directory) })
        else json(http.get("experimental/session") { parameter("roots", true); parameter("limit", 300) })
        return list.jsonArray.map { it.jsonObject }
            .onEach { s -> s.str("id")?.let { id -> s.str("directory")?.let { dirs[id] = it } } }
            .filter { it.str("parentID") == null && it["time"]?.jsonObject?.get("archived").let { a -> a == null || a is JsonNull } }
            .map(::sessionInfo)
    }

    suspend fun createSession(directory: String, title: String?): SessionInfo =
        sessionInfo(
            json(
                http.post("session") {
                    parameter("directory", directory)
                    jsonBody(
                        buildJsonObject {
                            if (title != null) put("title", title)
                            // Remote sessions ask before shell and writes (PRD §13), whatever opencode.json allows.
                            putJsonArray("permission") {
                                for (p in listOf("bash", "edit", "external_directory")) {
                                    add(buildJsonObject { put("permission", p); put("pattern", "*"); put("action", "ask") })
                                }
                            }
                        },
                    )
                },
            ).jsonObject,
        ).also { dirs[it.id] = directory }

    suspend fun rename(id: String, title: String): SessionInfo =
        sessionInfo(json(http.patch("session/$id") {
            project(id); jsonBody(buildJsonObject { put("title", title) }) }).jsonObject)

    suspend fun delete(id: String) {
        check(http.delete("session/$id") { project(id) }.status.isSuccess()) { "delete failed" }
    }

    suspend fun prompt(id: String, text: String, model: ModelRef?, agent: String? = null, files: List<Attachment> = emptyList()) {
        val body = buildJsonObject {
            putJsonArray("parts") {
                if (text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", text) })
                files.forEach { f -> add(buildJsonObject { put("type", "file"); put("mime", f.mime); put("filename", f.filename); put("url", f.url) }) }
            }
            if (model != null) putJsonObject("model") { put("providerID", model.providerId); put("modelID", model.modelId) }
            if (agent != null) put("agent", agent)
        }
        val res = http.post("session/$id/prompt_async") { project(id); jsonBody(body) }
        check(res.status.isSuccess()) { "prompt failed: ${res.status} ${res.bodyAsText().take(300)}" }
    }

    suspend fun abort(id: String) {
        http.post("session/$id/abort") { project(id) }
    }

    suspend fun reply(approvalId: String, decision: String, source: String = "phone") {
        answeredBy[approvalId] = source
        val res = http.post("permission/$approvalId/reply") { asks[approvalId]?.directory?.let { parameter("directory", it) }; jsonBody(buildJsonObject { put("reply", decision) }) }
        check(res.status.isSuccess()) { "reply failed: ${res.status}" }
    }

    suspend fun sessionDirectory(id: String): String? = dirs[id] ?: json(http.get("session/$id")).jsonObject.str("directory")

    suspend fun models(): List<ModelInfo> {
        val providers = json(http.get("config/providers")).jsonObject["providers"]?.jsonArray ?: return emptyList()
        return providers.flatMap { p ->
            val pid = p.jsonObject.str("id") ?: return@flatMap emptyList()
            p.jsonObject.obj("models").orEmpty().values.map { m ->
                val mo = m.jsonObject
                val cost = mo.obj("cost")
                fun price(k: String) = (cost?.get(k) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() // exact: num() rounds to whole dollars
                val free = (price("input") == 0.0 && price("output") == 0.0) || mo.str("id").orEmpty().endsWith(":free")
                ModelInfo(pid, mo.str("id") ?: "", mo.str("name") ?: mo.str("id") ?: "", free)
            }
        }
    }

    /** Past messages plus still-pending approvals for one session, as unified drafts. */
    suspend fun history(id: String): List<Draft> {
        val messages = json(http.get("session/$id/message") { project(id) }).jsonArray.flatMap { m ->
            val info = m.jsonObject.obj("info") ?: return@flatMap emptyList()
            val parts = m.jsonObject["parts"]?.jsonArray.orEmpty().map { it.jsonObject }
            roles[info.str("id") ?: ""] = info.str("role") ?: "assistant"
            parts.mapNotNull { part(id, it) } + listOfNotNull(messageUpdated(id, info, history = true))
        }
        val pending = json(http.get("permission") { project(id) }).jsonArray.map { it.jsonObject }
            .filter { it.str("sessionID") == id }
            .map(::permissionAsked)
        val diff = runCatching { diff(id) }.getOrNull()
        return messages + pending + listOfNotNull(diff)
    }

    suspend fun diff(id: String): Draft? {
        val files = json(http.get("session/$id/diff") { project(id) }).jsonArray.map { it.jsonObject }
        if (files.isEmpty()) return null
        return diffDraft(id, files)
    }

    /** Follows `/global/event` forever, reconnecting with backoff. */
    suspend fun stream(emit: suspend (Draft) -> Unit) {
        var backoff = 1_000L
        var down = false
        while (true) {
            runCatching {
                http.sse("global/event") {
                    backoff = 1_000L
                    if (down) event(Style.ok("●") + " OpenCode reconnected").also { down = false }
                    incoming.collect { frame ->
                        val raw = frame.data ?: return@collect
                        val frameJson = runCatching { ProtocolJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return@collect
                        val payload = frameJson.obj("payload") ?: return@collect
                        // Learn each session's project from the stream, so new sessions route right too.
                        frameJson.str("directory")?.let { d -> payload.obj("properties")?.str("sessionID")?.let { dirs[it] = d } }
                        map(payload, frameJson.str("directory")).forEach { emit(it) }
                    }
                }
            }.onFailure { if (!down) event(Style.bad("●") + " OpenCode unreachable " + Style.dim("(${it.message}), retrying…")).also { down = true } }
            emit(Draft(null, EventType.ERROR, toData(ErrorData("agent_offline", "Lost the OpenCode event stream, reconnecting", true))))
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(30_000)
        }
    }

    private fun map(e: JsonObject, directory: String?): List<Draft> {
        val p = e.obj("properties") ?: return emptyList()
        val sid = p.str("sessionID")
        return when (e.str("type")) {
            "message.updated" -> listOfNotNull(p.obj("info")?.let { messageUpdated(sid, it, history = false) })
            "message.part.updated" -> listOfNotNull(p.obj("part")?.let { part(sid, it) })
            "message.part.delta" -> {
                val partId = p.str("partID") ?: return emptyList()
                if (p.str("field") != "text") return emptyList()
                val text = partText.merge(partId, p.str("delta").orEmpty(), String::plus)!!
                val msgId = p.str("messageID").orEmpty()
                listOf(Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msgId, partId, roles[msgId] ?: "assistant", text))))
            }
            "session.status" -> {
                val st = p.obj("status")
                val busy = st?.str("type") != "idle"
                listOf(Draft(sid, EventType.SESSION_STATUS, toData(SessionStatus(busy, st?.str("message")))))
            }
            "session.error" -> {
                val err = p.obj("error")
                if (err?.str("name") == "MessageAbortedError") return emptyList()
                listOf(Draft(sid, EventType.ERROR, toData(ErrorData(err?.str("name") ?: "error", errorMessage(err), false))))
            }
            "session.diff" -> listOfNotNull(
                p["diff"]?.jsonArray?.map { it.jsonObject }?.takeIf { it.isNotEmpty() }?.let { diffDraft(sid, it) },
            )
            "session.created" -> listOf(Draft(sid, EventType.SESSION_STARTED, p.obj("info")?.let { toData(sessionInfo(it)) } ?: JsonObject(emptyMap())))
            "session.deleted" -> listOf(Draft(sid, EventType.SESSION_ENDED, JsonObject(emptyMap())))
            "permission.asked" -> listOf(permissionAsked(p, directory))
            "permission.replied" -> {
                val id = p.str("requestID") ?: return emptyList()
                asks.remove(id)
                val source = answeredBy.remove(id) ?: "keyboard"
                listOf(Draft(sid, EventType.APPROVAL_RESOLVED, toData(ApprovalResolved(id, p.str("reply") ?: "", source))))
            }
            in quiet -> emptyList()
            else -> listOf(Draft(sid, EventType.OC_EVENT, e))
        }
    }

    /** OpenCode events the phone has no use for. */
    private val quiet = setOf("server.heartbeat", "server.connected", "plugin.added", "catalog.updated", "message.part.removed")

    /**
     * Forwards one phone request to OpenCode as is, so the app can use every route OpenCode has.
     * The SSE streams are left out (the bridge already streams), and so are permission replies, which must go
     * through the bridge's WebSocket so the audit log and allow rules see them.
     */
    suspend fun proxy(method: HttpMethod, path: String, query: String, body: ByteArray, type: ContentType?): Pair<HttpStatusCode, ByteArray> {
        if (path.matches(Regex("""(api/)?(global/)?event|.*permissions?/[^/]+(/reply)?"""))) {
            return HttpStatusCode.Forbidden to """{"error":"Not available through the bridge"}""".toByteArray()
        }
        val res = http.request(path + if (query.isEmpty()) "" else "?$query") {
            this.method = method
            if (body.isNotEmpty()) setBody(io.ktor.http.content.ByteArrayContent(body, type ?: ContentType.Application.Json))
        }
        return res.status to res.readRawBytes()
    }

    /** Pipes a terminal between the phone and an OpenCode PTY, frames untouched both ways. */
    suspend fun pty(id: String, query: String, phone: io.ktor.websocket.DefaultWebSocketSession) {
        val ws = baseUrl.trimEnd('/').replaceFirst("http", "ws") + "/pty/$id/connect" + if (query.isEmpty()) "" else "?$query"
        http.webSocket(ws) {
            val down = launch { for (f in incoming) phone.outgoing.send(f.copy()) }
            try { for (f in phone.incoming) outgoing.send(f.copy()) } finally { down.cancel() }
        }
    }

    private fun messageUpdated(sid: String?, info: JsonObject, history: Boolean): Draft? {
        val id = info.str("id") ?: return null
        val role = info.str("role") ?: "assistant"
        roles[id] = role
        if (role != "assistant" || info.obj("time")?.get("completed") == null) return null
        if (!history && !finished.add(id)) return null
        val model = listOfNotNull(info.str("providerID"), info.str("modelID")).joinToString("/")
        val err = info.obj("error")?.takeIf { it.str("name") != "MessageAbortedError" }
        val tokens = info.obj("tokens")
        val usage = Usage(
            info.str("providerID").orEmpty(),
            info.str("modelID").orEmpty(),
            tokens?.num("input") ?: 0,
            tokens?.num("output") ?: 0,
            (info["cost"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0,
        )
        val final = MessageFinal(id, role, model, err?.let(::errorMessage))
        return Draft(sid, EventType.MESSAGE_FINAL, JsonObject(toData(final) + ("usage" to toData(usage))))
    }

    private fun part(sid: String?, part: JsonObject): Draft? {
        val partId = part.str("id") ?: return null
        val msgId = part.str("messageID").orEmpty()
        return when (part.str("type")) {
            "text", "reasoning" -> {
                if (part["synthetic"]?.let { (it as? JsonPrimitive)?.contentOrNull } == "true") return null
                val text = part.str("text").orEmpty()
                partText[partId] = text
                val delta = MessageDelta(msgId, partId, roles[msgId] ?: "assistant", text, reasoning = part.str("type") == "reasoning")
                Draft(sid, EventType.MESSAGE_DELTA, toData(delta))
            }
            "file" -> {
                val name = part.str("filename") ?: part.str("mime") ?: "file"
                Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(msgId, partId, roles[msgId] ?: "user", "Attached $name")))
            }
            "tool" -> {
                val state = part.obj("state") ?: return null
                val status = when (state.str("status")) {
                    "completed" -> ToolStatus.DONE
                    "error" -> ToolStatus.FAILED
                    "running" -> ToolStatus.RUNNING
                    else -> ToolStatus.PENDING
                }
                val input = state.obj("input")
                val inputText = input?.str("command") ?: input?.str("filePath") ?: input?.str("pattern") ?: input?.toString().orEmpty()
                // ponytail: output capped at 4k chars per event; the file viewer (FR-3.2) is where full output belongs
                val output = (state.str("output") ?: state.str("error"))?.take(4_000)
                Draft(sid, EventType.TOOL_CALL, toData(ToolCall(msgId, partId, part.str("tool") ?: "tool", state.str("title"), inputText, status, output)))
            }
            else -> null
        }
    }

    private fun permissionAsked(p: JsonObject, directory: String? = null): Draft {
        val kind = p.str("permission") ?: p.str("type") ?: "unknown"
        val patterns = p["patterns"]?.jsonArray?.mapNotNull { it.primitiveOrNull() }.orEmpty()
        val always = p["always"]?.jsonArray?.mapNotNull { it.primitiveOrNull() }.orEmpty()
        val detail = p.obj("metadata")?.str("command") ?: patterns.joinToString("\n").ifEmpty { p.obj("metadata")?.toString().orEmpty() }
        val title = when (kind) {
            "bash" -> "Run a command"
            "edit" -> "Edit files"
            "read" -> "Read files"
            "webfetch" -> "Fetch a web page"
            "external_directory" -> "Access a folder outside the project"
            else -> "Allow $kind"
        }
        val req = ApprovalRequested(p.str("id") ?: "", kind, title, detail, classifyRisk(kind, detail), kind)
        asks[req.approvalId] = Ask(p.str("sessionID"), directory, kind, patterns, always.ifEmpty { patterns }, req.risk)
        return Draft(p.str("sessionID"), EventType.APPROVAL_REQUESTED, toData(req))
    }

    private fun diffDraft(sid: String?, files: List<JsonObject>) = Draft(
        sid,
        EventType.DIFF_UPDATED,
        toData(DiffUpdated(files.map { FileDiff(it.str("file").orEmpty(), it.str("patch").orEmpty(), it.num("additions").toInt(), it.num("deletions").toInt()) })),
    )

    private fun sessionInfo(s: JsonObject) = SessionInfo(
        id = s.str("id").orEmpty(),
        title = s.str("title").orEmpty(),
        directory = s.str("directory").orEmpty(),
        updatedAt = s.obj("time")?.num("updated") ?: 0,
    )

    private fun errorMessage(err: JsonObject?) = err?.obj("data")?.str("message") ?: err?.str("name") ?: "Unknown error"

    private suspend fun json(res: HttpResponse): JsonElement {
        val text = res.bodyAsText()
        check(res.status.isSuccess()) { "OpenCode ${res.status}: ${text.take(300)}" }
        return ProtocolJson.parseToJsonElement(text)
    }

    private fun io.ktor.client.request.HttpRequestBuilder.jsonBody(body: JsonObject) {
        contentType(ContentType.Application.Json)
        setBody(body.toString())
    }
}

internal fun JsonObject.str(key: String): String? = this[key]?.primitiveOrNull()
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.num(key: String): Long = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() } ?: 0
internal fun JsonElement.primitiveOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonArray?.orEmpty(): JsonArray = this ?: buildJsonArray { }
