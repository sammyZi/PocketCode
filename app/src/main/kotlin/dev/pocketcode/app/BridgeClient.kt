package dev.pocketcode.app

import dev.pocketcode.protocol.AllowRule
import dev.pocketcode.protocol.Attachment
import dev.pocketcode.protocol.ApprovalRespond
import dev.pocketcode.protocol.AuditEntry
import dev.pocketcode.protocol.BridgeInfo
import dev.pocketcode.protocol.Command
import dev.pocketcode.protocol.CommandType
import dev.pocketcode.protocol.CreateSession
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.Heartbeat
import dev.pocketcode.protocol.ModelInfo
import dev.pocketcode.protocol.ModelRef
import dev.pocketcode.protocol.PairRequest
import dev.pocketcode.protocol.PairResponse
import dev.pocketcode.protocol.Prompt
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.RenameSession
import dev.pocketcode.protocol.Resume
import dev.pocketcode.protocol.SessionInfo
import dev.pocketcode.protocol.payload
import dev.pocketcode.protocol.toData
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.pingInterval
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

sealed interface Link {
    data object Connecting : Link
    data object Online : Link
    data class Offline(val reason: String) : Link
}

val sharedHttp = HttpClient(OkHttp) {
    install(WebSockets) { pingInterval = 15.seconds } // a failed ping closes half-open sockets
    install(HttpTimeout) // only for calls that ask for a longer wait, see BridgeClient.oc
    engine { config { connectTimeout(10, TimeUnit.SECONDS); readTimeout(30, TimeUnit.SECONDS); dispatcher(roomyDispatcher()); protocols(listOf(okhttp3.Protocol.HTTP_1_1)) } }
}

/**
 * OkHttp lets only 5 calls run per host, and an open WebSocket keeps its slot for its whole life (events, terminals).
 * With a few of those open every other request queued forever: files never loaded, fork/undo/compact did nothing.
 * HTTP/1.1 only: older bridges hung on HTTP/2 requests without a body (every GET through /oc/).
 */
fun roomyDispatcher() = okhttp3.Dispatcher().apply { maxRequests = 256; maxRequestsPerHost = 128 }

/**
 * A client that trusts exactly one key: the bridge's self-signed certificate whose public-key hash came in the
 * pairing QR (§13). No CA is involved, so the host name is not checked; the pin already proves who answers.
 */
fun httpFor(pin: String?): HttpClient {
    if (pin == null) return sharedHttp
    val trust = PinnedTrust(pin)
    val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    return HttpClient(OkHttp) {
        install(WebSockets) { pingInterval = 15.seconds }
        install(HttpTimeout)
        engine {
            config {
                connectTimeout(10, TimeUnit.SECONDS)
                readTimeout(30, TimeUnit.SECONDS)
                dispatcher(roomyDispatcher()); protocols(listOf(okhttp3.Protocol.HTTP_1_1))
                sslSocketFactory(tls.socketFactory, trust)
                hostnameVerifier { _, _ -> true }
            }
        }
    }
}

private class PinnedTrust(private val pin: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("Bridge sent no certificate")
        val got = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(leaf.publicKey.encoded))
        if (!MessageDigest.isEqual(got.toByteArray(), pin.toByteArray())) {
            throw CertificateException("This isn't the bridge you paired with (its key changed). Pair again if you reinstalled it.")
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("Not a server")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** One live link to one bridge: REST for session CRUD, a WebSocket for events and commands. */
class BridgeClient(val server: Server, private val scope: CoroutineScope) {
    private val token = Vault.decrypt(server.tokenEnc)
    // ponytail: one OkHttp client per pinned bridge, never closed; idle connections time out on their own.
    private val http = httpFor(server.pin)

    val link = MutableStateFlow<Link>(Link.Connecting)
    val sessions = MutableStateFlow<List<SessionInfo>>(emptyList())
    val chats = MutableStateFlow<Map<String, ChatState>>(emptyMap())
    val models = MutableStateFlow<List<ModelInfo>>(emptyList())
    // ponytail: per-session model choice lives in memory; persist it when people ask for it to survive restarts.
    val modelChoice = MutableStateFlow<Map<String, ModelRef>>(emptyMap())
    val agentChoice = MutableStateFlow<Map<String, String>>(emptyMap())
    val commands = MutableStateFlow<List<OcCommand>>(emptyList())
    val agents = MutableStateFlow<List<OcAgent>>(emptyList())
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    var info: BridgeInfo? = null; private set

    private var socket: DefaultClientWebSocketSession? = null
    private var job: Job? = null
    private var lastId = 0L
    private var epoch: String? = null
    private val opened = mutableSetOf<String>()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { loop() }
    }

    fun stop() {
        job?.cancel()
        link.value = Link.Offline("Disconnected")
    }

    private suspend fun loop() {
        var backoff = 1_000L
        while (scope.isActive) {
            link.value = Link.Connecting
            val reason = try {
                http.webSocket(urlString = server.url.replaceFirst("http", "ws") + "/ws", request = { auth() }) {
                    socket = this
                    send(Command(CommandType.RESUME, data = toData(Resume(lastId, epoch))))
                    while (true) {
                        // Heartbeats come every 10 s; silence for 30 s means the link is dead even if TCP says otherwise.
                        val frame = withTimeoutOrNull(30_000) { incoming.receive() } ?: throw IOException("No heartbeat from bridge")
                        val e = (frame as? Frame.Text)?.readText()?.let { ProtocolJson.decodeFromString(Event.serializer(), it) } ?: continue
                        if (e.type == EventType.HEARTBEAT) {
                            val hb = e.payload<Heartbeat>()
                            if (link.value != Link.Online) {
                                link.value = Link.Online
                                backoff = 1_000L
                                refreshQuietly()
                            }
                            if (hb.resync) { lastId = 0; opened.toList().forEach { reloadQuietly(it) } }
                            epoch = hb.epoch
                            continue
                        }
                        if (e.id > 0) lastId = e.id
                        apply(e)
                    }
                }
                "Bridge closed the connection"
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                t.message ?: t::class.simpleName ?: "Connection failed"
            }
            socket = null
            link.value = Link.Offline(reason)
            delay(backoff + Random.nextLong(backoff / 4)) // jitter so many phones don't stampede a restarted bridge
            backoff = (backoff * 2).coerceAtMost(15_000)
        }
    }

    private fun apply(e: Event) {
        val sid = e.sessionId
        if (sid != null) chats.update { it + (sid to (it[sid] ?: ChatState()).reduce(e)) }
        if (e.type == EventType.SESSION_STARTED || e.type == EventType.SESSION_ENDED) scope.launch { refreshQuietly() }
        events.tryEmit(e)
    }

    // ---- REST ----

    suspend fun refresh() {
        info = get("/info")
        sessions.value = get<List<SessionInfo>>("/sessions").sortedByDescending { it.updatedAt }
    }

    private suspend fun refreshQuietly() = runCatching { refresh() }

    suspend fun open(sessionId: String) {
        opened += sessionId
        val history = get<List<Event>>("/sessions/$sessionId/history")
        val fresh = history.fold(ChatState()) { s, e -> s.reduce(e) }
        // Keep live-only state (busy flag) that history can't know.
        chats.update { it + (sessionId to fresh.copy(busy = it[sessionId]?.busy ?: false)) }
        if (models.value.isEmpty()) runCatching { models.value = get("/models") }
        // Questions and todos aren't part of the bridge's history, so ask OpenCode for the current ones.
        val dir = dirOf(sessionId)
        runCatching {
            val qs = ProtocolJson.decodeFromJsonElement(ListSerializer(Question.serializer()), oc("question", directory = dir)).filter { it.sessionID == sessionId }
            val todos = ProtocolJson.decodeFromJsonElement(ListSerializer(Todo.serializer()), oc("session/$sessionId/todo", directory = dir))
            chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).copy(questions = qs, todos = todos)) }
        }
        if (commands.value.isEmpty()) runCatching {
            commands.value = ProtocolJson.decodeFromJsonElement(ListSerializer(OcCommand.serializer()), oc("command", directory = dir))
            agents.value = ProtocolJson.decodeFromJsonElement(ListSerializer(OcAgent.serializer()), oc("agent", directory = dir))
                .filter { it.mode != "subagent" && !it.hidden }
        }
    }

    fun dirOf(sessionId: String?): String? = sessions.value.firstOrNull { it.id == sessionId }?.directory ?: info?.defaultDirectory

    /**
     * Any OpenCode route, through the bridge's authenticated passthrough (`/oc/...`).
     * [path] may carry its own query string; [directory] picks the OpenCode project.
     * [waitMs] is for calls OpenCode holds open on purpose, like waiting for a sign-in to finish.
     */
    suspend fun oc(path: String, method: HttpMethod = HttpMethod.Get, body: JsonElement? = null, directory: String? = null, waitMs: Long? = null): JsonElement {
        val t = http.request(server.url + "/oc/" + path.trimStart('/')) {
            this.method = method
            auth()
            if (waitMs != null) timeout { requestTimeoutMillis = waitMs; socketTimeoutMillis = waitMs }
            if (directory != null) parameter("directory", directory)
            if (body != null) json(body.toString())
        }.text()
        return if (t.isBlank()) JsonNull else ProtocolJson.parseToJsonElement(t)
    }

    suspend inline fun <reified T> ocGet(path: String, directory: String? = null): T = ProtocolJson.decodeFromJsonElement(oc(path, directory = directory))

    /** Opens an OpenCode terminal over the bridge (`/pty/{id}`), raw frames both ways. */
    suspend fun pty(id: String, directory: String?, block: suspend DefaultClientWebSocketSession.() -> Unit) =
        http.webSocket(server.url.replaceFirst("http", "ws") + "/pty/$id", request = {
            auth()
            if (directory != null) parameter("directory", directory)
        }, block = block)

    // ---- TUI-style session actions ----

    /** `!command`: runs it in the session's shell and shows the output as a message, like the TUI. */
    suspend fun shell(sessionId: String, command: String) {
        oc("session/$sessionId/shell", HttpMethod.Post, buildJsonObject {
            put("agent", agentChoice.value[sessionId] ?: "build")
            put("command", command)
            modelChoice.value[sessionId]?.let { m -> put("model", buildJsonObject { put("providerID", m.providerId); put("modelID", m.modelId) }) }
        }, dirOf(sessionId))
    }

    /** `/name args` for a command OpenCode knows (custom commands, MCP prompts, skills, /init, /review). */
    suspend fun command(sessionId: String, name: String, arguments: String) {
        chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).withLocalPrompt("/$name $arguments".trim())) }
        oc("session/$sessionId/command", HttpMethod.Post, buildJsonObject {
            put("command", name)
            put("arguments", arguments)
            agentChoice.value[sessionId]?.let { put("agent", it) }
            modelChoice.value[sessionId]?.let { put("model", "${it.providerId}/${it.modelId}") }
        }, dirOf(sessionId))
    }

    private suspend fun messages(sessionId: String): List<JsonObject> =
        oc("session/$sessionId/message", directory = dirOf(sessionId)).jsonArray.map { it.jsonObject["info"]!!.jsonObject }

    /** The chosen model, or the one the session last used (what /compact needs). */
    private suspend fun modelFor(sessionId: String): ModelRef? = modelChoice.value[sessionId]
        ?: messages(sessionId).lastOrNull { it["role"]?.jsonPrimitive?.content == "assistant" }?.let {
            ModelRef(it["providerID"]?.jsonPrimitive?.content ?: return@let null, it["modelID"]?.jsonPrimitive?.content ?: return@let null)
        }

    suspend fun compact(sessionId: String) {
        val m = modelFor(sessionId) ?: throw IOException("Pick a model first")
        oc("session/$sessionId/summarize", HttpMethod.Post, buildJsonObject { put("providerID", m.providerId); put("modelID", m.modelId) }, dirOf(sessionId))
    }

    /** Reverts the last user message (and the file edits after it), like the TUI's /undo. */
    suspend fun undo(sessionId: String) {
        val last = messages(sessionId).lastOrNull { it["role"]?.jsonPrimitive?.content == "user" } ?: throw IOException("Nothing to undo")
        oc("session/$sessionId/revert", HttpMethod.Post, buildJsonObject { put("messageID", last["id"]!!) }, dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    suspend fun redo(sessionId: String) {
        oc("session/$sessionId/unrevert", HttpMethod.Post, directory = dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    /** Returns the public link. */
    suspend fun share(sessionId: String): String? =
        ProtocolJson.decodeFromJsonElement(OcSession.serializer(), oc("session/$sessionId/share", HttpMethod.Post, directory = dirOf(sessionId))).share?.url

    suspend fun unshare(sessionId: String) { oc("session/$sessionId/share", HttpMethod.Delete, directory = dirOf(sessionId)) }

    suspend fun fork(sessionId: String): String {
        val s = ProtocolJson.decodeFromJsonElement(OcSession.serializer(), oc("session/$sessionId/fork", HttpMethod.Post, JsonObject(emptyMap()), dirOf(sessionId)))
        refreshQuietly()
        return s.id
    }

    /** Sub-agent sessions this session started. */
    suspend fun children(sessionId: String): List<OcSession> = ocGet("session/$sessionId/children", dirOf(sessionId))

    /** Replaces a text part's text, keeping the rest of the part as OpenCode stored it. */
    suspend fun editPart(sessionId: String, messageId: String, partId: String, text: String) {
        val dir = dirOf(sessionId)
        val parts = oc("session/$sessionId/message/$messageId", directory = dir).jsonObject["parts"]!!.jsonArray
        val part = parts.map { it.jsonObject }.first { it["id"]?.jsonPrimitive?.content == partId }
        oc("session/$sessionId/message/$messageId/part/$partId", HttpMethod.Patch, JsonObject(part + ("text" to JsonPrimitive(text))), dir)
        reloadQuietly(sessionId)
    }

    suspend fun deletePart(sessionId: String, messageId: String, partId: String) {
        oc("session/$sessionId/message/$messageId/part/$partId", HttpMethod.Delete, directory = dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    suspend fun deleteMessage(sessionId: String, messageId: String) {
        oc("session/$sessionId/message/$messageId", HttpMethod.Delete, directory = dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    suspend fun answer(sessionId: String, q: Question, answers: List<List<String>>?) {
        if (answers == null) oc("question/${q.id}/reject", HttpMethod.Post, directory = dirOf(sessionId))
        else oc("question/${q.id}/reply", HttpMethod.Post, buildJsonObject {
            put("answers", buildJsonArray { answers.forEach { a -> add(buildJsonArray { a.forEach { add(it) } }) } })
        }, dirOf(sessionId))
        chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).let { c -> c.copy(questions = c.questions.filterNot { x -> x.id == q.id }) }) }
    }

    private suspend fun reloadQuietly(id: String) = runCatching { open(id) }

    suspend fun create(title: String?, directory: String?): SessionInfo =
        post<SessionInfo>("/sessions", ProtocolJson.encodeToString(CreateSession(title?.ifBlank { null }, directory?.ifBlank { null }))).also { refreshQuietly() }

    suspend fun rename(id: String, title: String) {
        check(http.patch(server.url + "/sessions/$id") { auth(); json(ProtocolJson.encodeToString(RenameSession(title))) }.ok())
        refreshQuietly()
    }

    suspend fun delete(id: String) {
        http.delete(server.url + "/sessions/$id") { auth() }.ok()
        refreshQuietly()
    }

    suspend fun audit(): List<AuditEntry> = get("/audit?limit=200")

    suspend fun rules(): List<AllowRule> = get("/rules")

    suspend fun removeRule(rule: AllowRule) {
        http.post(server.url + "/rules/remove") { auth(); json(ProtocolJson.encodeToString(AllowRule.serializer(), rule)) }.ok()
    }

    // ---- commands ----

    suspend fun prompt(sessionId: String, text: String, files: List<Attachment> = emptyList()) {
        if (text.isNotBlank()) chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).withLocalPrompt(text)) }
        send(Command(CommandType.PROMPT, sessionId, toData(Prompt(text, modelChoice.value[sessionId], agentChoice.value[sessionId], files))))
    }

    suspend fun interrupt(sessionId: String) = send(Command(CommandType.INTERRUPT, sessionId))

    suspend fun respond(sessionId: String, approvalId: String, decision: String) =
        send(Command(CommandType.APPROVAL_RESPOND, sessionId, toData(ApprovalRespond(approvalId, decision))))

    private suspend fun send(cmd: Command) {
        val s = socket ?: throw IOException("Not connected to ${server.name}")
        s.send(Frame.Text(ProtocolJson.encodeToString(Command.serializer(), cmd)))
    }

    private suspend fun DefaultClientWebSocketSession.send(cmd: Command) =
        outgoing.send(Frame.Text(ProtocolJson.encodeToString(Command.serializer(), cmd)))

    /** OpenCode's config files (project and global) as text: `[{path, global, text}]`. */
    suspend fun configFiles(directory: String?): List<JsonObject> =
        ProtocolJson.decodeFromString(http.get(server.url + "/config-files") { auth(); directory?.let { parameter("directory", it) } }.text())

    suspend fun saveConfigFile(directory: String?, path: String, text: String) {
        http.post(server.url + "/config-files") {
            auth(); directory?.let { parameter("directory", it) }
            json(buildJsonObject { put("path", path); put("global", false); put("text", text) }.toString())
        }.text()
    }

    /** Opens a web page in the computer's browser, for sign-ins that must finish where OpenCode runs. */
    suspend fun openOnComputer(url: String) {
        http.post(server.url + "/open") { auth(); json(buildJsonObject { put("url", url) }.toString()) }.text()
    }

    private fun HttpRequestBuilder.auth() = header(HttpHeaders.Authorization, "Bearer $token")

    private suspend inline fun <reified T> get(path: String): T =
        ProtocolJson.decodeFromString(http.get(server.url + path) { auth() }.text())

    private suspend inline fun <reified T> post(path: String, body: String): T =
        ProtocolJson.decodeFromString(http.post(server.url + path) { auth(); json(body) }.text())

    companion object {
        /** Exchanges a one-time pairing token (from the bridge's QR) for a stored device token. */
        suspend fun pair(url: String, pairToken: String, pin: String?, deviceName: String): Server {
            val res = httpFor(pin).post("${url.trimEnd('/')}/pair") { json(ProtocolJson.encodeToString(PairRequest(pairToken, deviceName))) }
            val pr = ProtocolJson.decodeFromString<PairResponse>(res.text())
            return Server(UUID.randomUUID().toString(), pr.bridgeName, url.trimEnd('/'), Vault.encrypt(pr.deviceToken), pin)
        }
    }
}

private fun HttpRequestBuilder.json(body: String) {
    contentType(ContentType.Application.Json)
    setBody(body)
}

private suspend fun HttpResponse.text(): String {
    val t = bodyAsText()
    if (!status.isSuccess()) throw IOException(t.ifBlank { status.toString() }.take(300))
    return t
}

private suspend fun HttpResponse.ok(): Boolean = text().let { true }
