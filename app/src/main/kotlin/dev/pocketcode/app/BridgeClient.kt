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
import dev.pocketcode.protocol.Usage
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
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodeURLQueryComponent
import io.ktor.http.isSuccess
import io.ktor.http.parseQueryString
import io.ktor.utils.io.jvm.javaio.copyTo
import io.ktor.utils.io.readUTF8Line
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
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

/**
 * One live link to one computer: a PocketCode bridge (REST for session CRUD, a WebSocket for events and commands), or
 * with [Server.direct] OpenCode 2.x itself (its `/api` routes and event stream, translated by [OpenCode2]).
 */
/** Last session list and info from a computer, kept on the phone so the list shows at launch before the network answers. */
@kotlinx.serialization.Serializable
private data class Cached(val info: BridgeInfo? = null, val sessions: List<SessionInfo> = emptyList())

/** A chat as last fetched, with the session's updated time then: if the computer's is the same, nothing changed. */
@kotlinx.serialization.Serializable
private data class SavedChat(
    val updatedAt: Long,
    val items: List<Item>,
    val usage: Usage? = null,
    val todos: List<Todo> = emptyList(),
    val agent: String? = null,
    val model: ModelRef? = null,
)

class BridgeClient(val server: Server, private val scope: CoroutineScope, private val cache: java.io.File? = null, private val onRemote: suspend (String) -> Unit = {}) {
    private val token = Vault.decrypt(server.tokenEnc)
    private val direct = server.direct
    // ponytail: one OkHttp client per pinned bridge, never closed; idle connections time out on their own.
    private val pinned = httpFor(server.pin)
    /** The bridge's public address, for away from its Wi-Fi; it tells us when that changes. */
    @Volatile var remoteUrl = server.remote; private set
    /** Connected through [remoteUrl]: Cloudflare's certificate, checked the usual way, instead of the pinned key. */
    @Volatile var viaRemote = false; private set
    private val http get() = if (viaRemote) sharedHttp else pinned
    private val base get() = remoteUrl?.takeIf { viaRemote } ?: server.url

    val link = MutableStateFlow<Link>(Link.Connecting)
    val sessions = MutableStateFlow<List<SessionInfo>>(emptyList())
    val chats = MutableStateFlow<Map<String, ChatState>>(emptyMap())
    val models = MutableStateFlow<List<ModelInfo>>(emptyList())
    /** Sessions continued from another agent's chat: the context block their first message carries ([Handoff]). */
    // ponytail: in memory; an app restart before that first message drops the context.
    val handoffs = MutableStateFlow<Map<String, String>>(emptyMap())
    // ponytail: per-session model choice lives in memory; persist it when people ask for it to survive restarts.
    val modelChoice = MutableStateFlow<Map<String, ModelRef>>(emptyMap())
    /** What's typed in each chat's box and not sent yet: kept while you look elsewhere. */
    val drafts = MutableStateFlow<Map<String, String>>(emptyMap())
    val agentChoice = MutableStateFlow<Map<String, String>>(emptyMap())
    val commands = MutableStateFlow<List<OcCommand>>(emptyList())
    val agents = MutableStateFlow<List<OcAgent>>(emptyList())
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    var info: BridgeInfo? = null; private set

    init {
        cache?.takeIf { it.exists() }?.let { f ->
            runCatching { ProtocolJson.decodeFromString(Cached.serializer(), f.readText()) }.getOrNull()?.let { info = it.info; sessions.value = it.sessions }
        }
    }

    private fun saveCache() { cache?.let { write(it, ProtocolJson.encodeToString(Cached.serializer(), Cached(info, sessions.value))) } }

    /** Write then rename, so a crash mid-write never leaves half a file to load next launch. */
    private fun write(f: java.io.File, text: String) = runCatching {
        f.parentFile?.mkdirs()
        val tmp = java.io.File(f.path + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f) || run { f.delete(); tmp.renameTo(f) }
    }

    // ponytail: one file per opened chat, never evicted; prune by age if phones fill up.
    private fun chatFile(sessionId: String) = cache?.let { java.io.File(it.parentFile, "chats-${server.id}/$sessionId.json") }

    /** Session id -> its updated time when this phone last fetched the chat. */
    private val fetchedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private var socket: DefaultClientWebSocketSession? = null
    private var job: Job? = null
    private var lastId = 0L
    private var epoch: String? = null
    private val opened = mutableSetOf<String>()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { loop() }
    }

    /** The phone's network changed (Wi-Fi to mobile data, or back): connect again now, by whichever address answers. */
    fun reconnect() {
        job?.cancel()
        job = scope.launch { loop() }
    }

    /**
     * Away from the computer's Wi-Fi its address never answers, and waiting out a 10 s connect before trying the public
     * one made every reconnect slow. A 1.5 s look at the Wi-Fi address decides; any answer at all (even 401) counts.
     */
    private suspend fun pickRoute() {
        if (direct || remoteUrl == null) return
        viaRemote = withTimeoutOrNull(1_500) {
            runCatching { pinned.get(server.url + "/info") { timeout { requestTimeoutMillis = 1_500; connectTimeoutMillis = 1_500 } }; true }.getOrDefault(false)
        } != true
    }

    fun stop() {
        job?.cancel()
        link.value = Link.Offline("Disconnected")
    }

    private suspend fun loop() {
        var backoff = 1_000L
        while (scope.isActive) {
            link.value = Link.Connecting
            pickRoute()
            val reason = try {
                if (direct) {
                    events2 { link.value = Link.Online; backoff = 1_000L; refreshQuietly(); opened.toList().forEach { reloadQuietly(it) } }
                    throw IOException("OpenCode closed the event stream")
                }
                http.webSocket(urlString = base.replaceFirst("http", "ws") + "/ws", request = { auth() }) {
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
            // A restarted bridge is back within seconds: waiting up to 15 s between tries made it look gone for a minute.
            backoff = (backoff * 2).coerceAtMost(4_000)
        }
    }

    /** OpenCode 2.x: its server-sent events, translated. Heartbeat comments every few seconds feed the 30 s read timeout. */
    private suspend fun events2(online: suspend () -> Unit) {
        val live = OpenCode2.Live()
        http.prepareGet(base + "/api/event") { auth() }.execute { res ->
            if (!res.status.isSuccess()) throw IOException(res.bodyAsText().ifBlank { res.status.toString() }.take(300))
            val body = res.bodyAsChannel()
            // Online only once OpenCode itself speaks (it sends server.connected first): a relay or proxy can answer
            // 200 and keep the stream open while OpenCode on the computer is off.
            var heard = false
            while (true) {
                val line = body.readUTF8Line() ?: return@execute
                if (!line.startsWith("data:")) continue
                if (!heard) { heard = true; online() }
                val r = runCatching { live.translate(ProtocolJson.parseToJsonElement(line.removePrefix("data:")).jsonObject) }.getOrNull() ?: continue
                r.events.forEach(::apply)
                r.reload?.takeIf { it in opened }?.let { scope.launch { reloadQuietly(it) } }
                if (r.sessionsChanged) scope.launch { refreshQuietly() }
            }
        }
    }

    private fun apply(e: Event) {
        val sid = e.sessionId
        // One event the app can't read is skipped, not fatal to the connection.
        if (sid != null) chats.update { it + (sid to (it[sid] ?: ChatState()).let { c -> runCatching { c.reduce(e) }.getOrDefault(c) }) }
        // A finished reply may have retitled the session and moved it up the list.
        if (e.type == EventType.SESSION_STARTED || e.type == EventType.SESSION_ENDED || e.type == EventType.MESSAGE_FINAL) scope.launch { refreshQuietly() }
        events.tryEmit(e)
    }

    // ---- REST ----

    suspend fun refresh() {
        if (direct) {
            val version = api("info").jsonObject.str("version").orEmpty()
            info = BridgeInfo(server.name, version, listOf("opencode"), api("location").jsonObject.str("directory").orEmpty())
            sessions.value = api("session?limit=200&parentID=null").data.jsonArray.map { OpenCode2.session(it.jsonObject) }.sortedByDescending { it.updatedAt }
        } else {
            info = get("/info")
            info?.remote?.takeIf { it != remoteUrl && it.startsWith("https://") }?.let { remoteUrl = it; runCatching { onRemote(it) } }
            sessions.value = get<List<SessionInfo>>("/sessions").sortedByDescending { it.updatedAt }
        }
        saveCache()
    }

    // ---- session menu (OpenCode 2.x's own API) ----

    private fun needsDirect() { if (!direct) throw IOException("Pair with OpenCode 2 directly for this.") }

    /** OpenCode's own export of a session (info, messages, everything), as pretty JSON. */
    suspend fun exportJson(sessionId: String): String {
        needsDirect()
        val json = kotlinx.serialization.json.Json { prettyPrint = true }
        return json.encodeToString(JsonElement.serializer(), api("experimental/session/$sessionId/export").data)
    }

    /** Label/value rows for the Session info sheet. */
    suspend fun details(sessionId: String): List<Pair<String, String>> {
        needsDirect()
        val s = api("session/$sessionId").data.jsonObject
        val t = s.obj("time")
        val tok = s.obj("tokens")
        fun date(k: String) = t?.num(k)?.toLong()?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) }
        return listOfNotNull(
            "Title" to s.str("title").orEmpty().ifBlank { "Untitled" },
            "ID" to s.str("id").orEmpty(),
            "Folder" to s.obj("location")?.str("directory").orEmpty(),
            s.str("parentID")?.let { "Parent" to it },
            s.str("agent")?.let { "Agent" to it },
            s.obj("model")?.let { "Model" to "${it.str("providerID")}/${it.str("id")}" + (it.str("variant")?.takeIf { v -> v != "default" }?.let { v -> " ($v)" } ?: "") },
            date("created")?.let { "Created" to it },
            date("updated")?.let { "Updated" to it },
            s.str("outcome")?.let { "Last run" to it },
            "Cost" to "$" + "%.4f".format(s.num("cost") ?: 0.0),
            tok?.let { "Tokens" to "%,d in · %,d out · %,d reasoning".format(it.num("input")?.toLong() ?: 0, it.num("output")?.toLong() ?: 0, it.num("reasoning")?.toLong() ?: 0) },
            tok?.obj("cache")?.let { "Cache" to "%,d read · %,d written".format(it.num("read")?.toLong() ?: 0, it.num("write")?.toLong() ?: 0) },
        )
    }

    class Media(val name: String, val mime: String, val bytes: ByteArray?)

    /** Files sent with prompts (OpenCode keeps them base64 in the message) and files tools produced. */
    suspend fun media(sessionId: String): List<Media> {
        needsDirect()
        return api("session/$sessionId/message?limit=200&order=asc").data.jsonArray.map { it.jsonObject }.flatMap { m ->
            val sent = m["files"]?.let { it as? JsonArray }.orEmpty().map { it.jsonObject }.map { f ->
                Media(f.str("name") ?: f.str("mime").orEmpty(), f.str("mime").orEmpty(), runCatching { Base64.getDecoder().decode(f.str("data")) }.getOrNull())
            }
            val made = m["content"]?.let { it as? JsonArray }.orEmpty().map { it.jsonObject }.filter { it.str("type") == "tool" }
                .flatMap { it.obj("state")?.get("content")?.let { c -> c as? JsonArray }.orEmpty() }.map { it.jsonObject }
                .filter { it.str("type") == "file" }
                .map { f -> Media(f.str("name") ?: f.str("uri").orEmpty().substringAfterLast('/'), f.str("mime").orEmpty(), null) }
            sent + made
        }
    }

    /** Round trip of a tiny authenticated request, in ms; null when the computer doesn't answer. */
    suspend fun ping(): Long? = runCatching {
        val t = System.nanoTime()
        http.get(base + if (direct) "/api/info" else "/info") { auth(); timeout { requestTimeoutMillis = 5_000 } }.text()
        (System.nanoTime() - t) / 1_000_000
    }.getOrNull()

    private suspend fun refreshQuietly() = runCatching { refresh() }

    /**
     * Shows the chat saved on the phone at once, then fetches it only if the session changed on the computer since
     * (its updated time differs). Live events keep an open chat current in between.
     */
    suspend fun open(sessionId: String) {
        opened += sessionId
        val saved = if (chats.value[sessionId] == null) chatFile(sessionId)?.takeIf { it.exists() }?.let { f ->
            runCatching { ProtocolJson.decodeFromString(SavedChat.serializer(), f.readText()) }.getOrNull()
        } else null
        saved?.let { c ->
            chats.update { if (sessionId in it) it else it + (sessionId to ChatState(items = c.items, usage = c.usage, todos = c.todos)) }
            c.agent?.let { a -> agentChoice.update { if (sessionId in it) it else it + (sessionId to a) } }
            c.model?.let { m -> modelChoice.update { if (sessionId in it) it else it + (sessionId to m) } }
        }
        // The saved copy shows at once; it's still fetched once per run (approvals, mode, and the bridge then follows the
        // session live). After that, only when the session changed.
        val seen = fetchedAt[sessionId]
        val now = sessions.value.firstOrNull { it.id == sessionId }?.updatedAt
        if (seen != null && now != null && now > 0 && seen == now) return extras(dirOf(sessionId))
        val stamp = if (direct) open2(sessionId) else { open1(sessionId); now ?: 0 }
        fetchedAt[sessionId] = stamp
        chatFile(sessionId)?.let { f ->
            val c = chats.value[sessionId] ?: return@let
            write(f, ProtocolJson.encodeToString(SavedChat.serializer(),
                SavedChat(stamp, c.items.filterNot { it is TextItem && it.local }, c.usage, c.todos, agentChoice.value[sessionId], modelChoice.value[sessionId])))
        }
    }

    /** Models, commands and agents for the pickers, once per connection. */
    private suspend fun extras(dir: String?) {
        if (direct) {
            if (models.value.isEmpty()) runCatching {
                models.value = api("model", directory = dir).data.jsonArray.map { it.jsonObject }
                    .map {
                        // Free: every price tier is $0 in and out (OpenCode lists none for models it can't price).
                        val tiers = (it["cost"] as? JsonArray).orEmpty().map { t -> t.jsonObject }
                        val free = (tiers.isNotEmpty() && tiers.all { t -> (t.num("input") ?: 1.0) == 0.0 && (t.num("output") ?: 1.0) == 0.0 }) ||
                            it.str("id").orEmpty().endsWith(":free")
                        ModelInfo(it.str("providerID").orEmpty(), it.str("id").orEmpty(), it.str("name") ?: it.str("id").orEmpty(), free)
                    }
            }
            if (commands.value.isEmpty()) runCatching {
                commands.value = api("command", directory = dir).data.jsonArray.map { it.jsonObject }.map { OcCommand(it.str("name").orEmpty(), it.str("description")) }
                agents.value = api("agent", directory = dir).data.jsonArray.map { it.jsonObject }
                    .filter { it.str("mode") != "subagent" && it.str("hidden") != "true" }
                    .map { OcAgent(it.str("id").orEmpty(), it.str("description"), it.str("mode")) }
            }
            return
        }
        if (models.value.isEmpty()) runCatching { models.value = get("/models") }
        if (commands.value.isEmpty()) runCatching {
            commands.value = ProtocolJson.decodeFromJsonElement(ListSerializer(OcCommand.serializer()), oc("command", directory = dir))
            agents.value = ProtocolJson.decodeFromJsonElement(ListSerializer(OcAgent.serializer()), oc("agent", directory = dir))
                .filter { it.mode != "subagent" && !it.hidden }
        }
    }

    private suspend fun open1(sessionId: String) {
        val history = get<List<Event>>("/sessions/$sessionId/history")
        val fresh = history.fold(ChatState()) { s, e -> runCatching { s.reduce(e) }.getOrDefault(s) }
        // History ends with the session's status when the bridge knows it; otherwise keep the live flag.
        val known = history.any { it.type == EventType.SESSION_STATUS }
        chats.update { it + (sessionId to if (known) fresh else fresh.copy(busy = it[sessionId]?.busy ?: false)) }
        // Questions and todos aren't part of the bridge's history, so ask OpenCode for the current ones.
        val dir = dirOf(sessionId)
        runCatching {
            val qs = ProtocolJson.decodeFromJsonElement(ListSerializer(Question.serializer()), oc("question", directory = dir)).filter { it.sessionID == sessionId }
            val todos = ProtocolJson.decodeFromJsonElement(ListSerializer(Todo.serializer()), oc("session/$sessionId/todo", directory = dir))
            chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).copy(questions = qs, todos = todos)) }
        }
        extras(dir)
    }

    /** Fetches a chat from OpenCode 2.x; returns the session's updated time. */
    private suspend fun open2(sessionId: String): Long {
        val s = api("session/$sessionId").data.jsonObject
        // An undo hides the reverted messages until the next prompt makes it final, like the TUI.
        val revert = s.obj("revert")?.str("messageID")
        // ponytail: the newest 200 messages (OpenCode's page limit); page back with its cursor if long sessions need more.
        val msgs = api("session/$sessionId/message?limit=200&order=desc").data.jsonArray.map { it.jsonObject }.reversed()
            .filter { revert == null || it.str("id").orEmpty() < revert }
        val t = s.obj("time")
        val busy = (t?.num("busy") ?: 0.0) > (t?.num("idle") ?: 0.0)
        val asks = api("session/$sessionId/permission").data.jsonArray.map { OpenCode2.approval(it.jsonObject) }
        val forms = api("session/$sessionId/form").data.jsonArray.mapNotNull { OpenCode2.form(it.jsonObject) }
        val fresh = (OpenCode2.history(sessionId, msgs) + asks).fold(ChatState()) { c, e -> c.reduce(e) }
        chats.update { it + (sessionId to fresh.copy(busy = busy, questions = forms)) }
        // The session remembers its agent and model; show them unless this phone picked others.
        s.str("agent")?.let { a -> synced[sessionId] = a to synced[sessionId]?.second; agentChoice.update { if (sessionId in it) it else it + (sessionId to a) } }
        s.obj("model")?.let { m ->
            val ref = ModelRef(m.str("providerID").orEmpty(), m.str("id").orEmpty())
            synced[sessionId] = synced[sessionId]?.first to ref
            modelChoice.update { if (sessionId in it) it else it + (sessionId to ref) }
        }
        extras(dirOf(sessionId))
        return t?.num("updated")?.toLong() ?: 0
    }

    /** The agent and model OpenCode 2.x has for each session, so a prompt only switches them when the choice changed. */
    private val synced = HashMap<String, Pair<String?, ModelRef?>>()

    private suspend fun syncChoice(sessionId: String) {
        val (agent, model) = synced[sessionId] ?: (null to null)
        agentChoice.value[sessionId]?.takeIf { it != agent }?.let { a ->
            api("session/$sessionId/agent", HttpMethod.Post, buildJsonObject { put("agent", a) })
            synced[sessionId] = a to model
        }
        modelChoice.value[sessionId]?.takeIf { it != model }?.let { m ->
            api("session/$sessionId/model", HttpMethod.Post, buildJsonObject { put("model", buildJsonObject { put("id", m.modelId); put("providerID", m.providerId) }) })
            synced[sessionId] = synced[sessionId]?.first to m
        }
    }

    /**
     * An OpenCode 2.x route under `/api`. [path] may carry its own query string; [directory] picks the project.
     * Returns the raw body; [api] parses it.
     */
    private suspend fun apiText(path: String, method: HttpMethod = HttpMethod.Get, body: JsonElement? = null, directory: String? = null): String =
        http.request(base + "/api/" + path) {
            this.method = method
            auth()
            if (directory != null) parameter("location[directory]", directory)
            if (body != null) json(body.toString())
        }.text()

    internal suspend fun api(path: String, method: HttpMethod = HttpMethod.Get, body: JsonElement? = null, directory: String? = null): JsonElement =
        apiText(path, method, body, directory).let { if (it.isBlank()) JsonNull else ProtocolJson.parseToJsonElement(it) }

    /**
     * The 1.x routes the screens ask for (files, search, diffs, terminals), answered from OpenCode 2.x in the 1.x shapes.
     * ponytail: a route map, not a second client; screens that need anything else say it takes the bridge.
     */
    private suspend fun ocDirect(path: String, method: HttpMethod, body: JsonElement?, dir: String?): JsonElement {
        val route = path.substringBefore('?')
        val q = parseQueryString(path.substringAfter('?', ""))
        fun enc(v: String) = v.encodeURLQueryComponent()
        return when {
            route == "file/status" -> JsonArray(api("vcs/status", directory = dir).data.jsonArray.map { it.jsonObject }.map { o ->
                buildJsonObject { put("path", o.str("file")); put("added", o.num("additions")?.toInt() ?: 0); put("removed", o.num("deletions")?.toInt() ?: 0); put("status", o.str("status")) }
            })
            route == "file" -> JsonArray(api("fs/list?path=${enc(q["path"] ?: ".")}", directory = dir).data.jsonArray.map { it.jsonObject }.map { o ->
                val p = o.str("path").orEmpty().replace('\\', '/').trimEnd('/')
                buildJsonObject { put("name", p.substringAfterLast('/')); put("path", p); put("type", o.str("type")) }
            })
            route == "file/content" -> buildJsonObject {
                put("type", "text")
                put("content", apiText("fs/read/" + q["path"].orEmpty().replace('\\', '/').split('/').joinToString("/") { it.encodeURLPathPart() }, directory = dir))
            }
            route == "find/file" -> JsonArray(api("fs/find?query=${enc(q["query"].orEmpty())}&type=file&limit=${q["limit"] ?: "100"}", directory = dir).data.jsonArray.map { JsonPrimitive(it.jsonObject.str("path")) })
            route == "vcs/diff" -> api("vcs/diff?mode=working", directory = dir).data // 1.x "git" = uncommitted changes
            route.startsWith("session/") && route.endsWith("/diff") -> api(path).data
            route == "pty" || route.startsWith("pty/") -> api(path, method, body, dir).data
            else -> throw IOException("This needs the PocketCode bridge; OpenCode 2.x has nothing like it yet.")
        }
    }

    fun dirOf(sessionId: String?): String? = sessions.value.firstOrNull { it.id == sessionId }?.directory ?: info?.defaultDirectory

    /**
     * Any OpenCode route, through the bridge's authenticated passthrough (`/oc/...`).
     * [path] may carry its own query string; [directory] picks the OpenCode project.
     * [waitMs] is for calls OpenCode holds open on purpose, like waiting for a sign-in to finish.
     */
    suspend fun oc(path: String, method: HttpMethod = HttpMethod.Get, body: JsonElement? = null, directory: String? = null, waitMs: Long? = null): JsonElement {
        if (direct) return ocDirect(path, method, body, directory)
        val t = http.request(base + "/oc/" + path.trimStart('/')) {
            this.method = method
            auth()
            if (waitMs != null) timeout { requestTimeoutMillis = waitMs; socketTimeoutMillis = waitMs }
            if (directory != null) parameter("directory", directory)
            if (body != null) json(body.toString())
        }.text()
        return if (t.isBlank()) JsonNull else ProtocolJson.parseToJsonElement(t)
    }

    suspend inline fun <reified T> ocGet(path: String, directory: String? = null): T = ProtocolJson.decodeFromJsonElement(oc(path, directory = directory))

    /** A project file's own bytes into [to] (`/oc/file/raw`), for the viewer: images, PDFs, video, audio and the rest. */
    suspend fun download(path: String, directory: String?, to: java.io.File) {
        if (direct) throw IOException("Viewing this file needs the PocketCode bridge on your computer.")
        http.prepareGet(base + "/oc/file/raw") {
            auth()
            parameter("path", path)
            if (directory != null) parameter("directory", directory)
            timeout { requestTimeoutMillis = 10 * 60_000; socketTimeoutMillis = 60_000 }
        }.execute { r ->
            if (!r.status.isSuccess()) throw IOException(r.bodyAsText().take(200).ifBlank { "The computer said ${r.status}" })
            to.parentFile?.mkdirs()
            to.outputStream().use { out -> r.bodyAsChannel().copyTo(out) }
        }
    }

    /** Opens an OpenCode terminal over the bridge (`/pty/{id}`), raw frames both ways. */
    suspend fun pty(id: String, directory: String?, block: suspend DefaultClientWebSocketSession.() -> Unit) =
        http.webSocket(base.replaceFirst("http", "ws") + if (direct) "/api/pty/$id/connect" else "/pty/$id", request = {
            auth()
            if (directory != null) parameter(if (direct) "location[directory]" else "directory", directory)
        }, block = block)

    // ---- TUI-style session actions ----

    /** `!command`: runs it in the session's shell and shows the output as a message, like the TUI. */
    suspend fun shell(sessionId: String, command: String) {
        if (direct) { api("session/$sessionId/shell", HttpMethod.Post, buildJsonObject { put("command", command) }); return }
        oc("session/$sessionId/shell", HttpMethod.Post, buildJsonObject {
            put("agent", agentChoice.value[sessionId] ?: "build")
            put("command", command)
            modelChoice.value[sessionId]?.let { m -> put("model", buildJsonObject { put("providerID", m.providerId); put("modelID", m.modelId) }) }
        }, dirOf(sessionId))
    }

    /** `/name args` for a command OpenCode knows (custom commands, MCP prompts, skills, /init, /review). */
    suspend fun command(sessionId: String, name: String, arguments: String) {
        chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).withLocalPrompt("/$name $arguments".trim())) }
        if (direct) {
            syncChoice(sessionId)
            api("session/$sessionId/command", HttpMethod.Post, buildJsonObject { put("name", name); put("text", arguments) })
            return
        }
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
        if (direct) { api("session/$sessionId/compact", HttpMethod.Post, JsonObject(emptyMap())); return }
        val m = modelFor(sessionId) ?: throw IOException("Pick a model first")
        oc("session/$sessionId/summarize", HttpMethod.Post, buildJsonObject { put("providerID", m.providerId); put("modelID", m.modelId) }, dirOf(sessionId))
    }

    /** Reverts the last user message (and the file edits after it), like the TUI's /undo. */
    suspend fun undo(sessionId: String) {
        if (direct) {
            // Each undo steps back one more prompt from where the last one left off.
            val before = api("session/$sessionId").data.jsonObject.obj("revert")?.str("messageID")
            val last = api("session/$sessionId/message?limit=200&order=desc&type=user").data.jsonArray
                .mapNotNull { it.jsonObject.str("id") }.firstOrNull { before == null || it < before } ?: throw IOException("Nothing to undo")
            api("session/$sessionId/revert/stage", HttpMethod.Post, buildJsonObject { put("messageID", last) })
            reloadQuietly(sessionId)
            return
        }
        val last = messages(sessionId).lastOrNull { it["role"]?.jsonPrimitive?.content == "user" } ?: throw IOException("Nothing to undo")
        oc("session/$sessionId/revert", HttpMethod.Post, buildJsonObject { put("messageID", last["id"]!!) }, dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    suspend fun redo(sessionId: String) {
        if (direct) { api("session/$sessionId/revert", HttpMethod.Delete); reloadQuietly(sessionId); return }
        oc("session/$sessionId/unrevert", HttpMethod.Post, directory = dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    /** Returns the public link. */
    suspend fun share(sessionId: String): String? = needsBridge() ?:
        ProtocolJson.decodeFromJsonElement(OcSession.serializer(), oc("session/$sessionId/share", HttpMethod.Post, directory = dirOf(sessionId))).share?.url

    suspend fun unshare(sessionId: String) { needsBridge(); oc("session/$sessionId/share", HttpMethod.Delete, directory = dirOf(sessionId)) }

    /** Claude Code: a copy of the session, whole or up to just before user message [before]. Returns the new session's id. */
    suspend fun forkClaude(sessionId: String, before: String? = null): String {
        val s = post<SessionInfo>("/sessions/$sessionId/fork" + (before?.let { "?before=${java.net.URLEncoder.encode(it, Charsets.UTF_8)}" } ?: ""), "{}")
        refreshQuietly()
        if (sessions.value.none { it.id == s.id }) sessions.update { listOf(s) + it }
        return s.id
    }

    /** A page of one of the computer's own servers (localhost), fetched by the bridge: status, type, headers, body. */
    suspend fun preview(url: String, headers: Map<String, String>): Preview {
        val r = http.get(base + "/preview") {
            auth(); parameter("url", url)
            headers.forEach { (k, v) -> header(k, v) }
        }
        return Preview(r.status.value, r.status.description, r.headers[HttpHeaders.ContentType], r.headers.entries().flatMap { (k, vs) -> vs.map { k to it } }, r.readRawBytes())
    }
    class Preview(val status: Int, val reason: String, val type: String?, val headers: List<Pair<String, String>>, val body: ByteArray)

    /** The project's dev servers from its `.claude/launch.json`: name to address. */
    suspend fun previewServers(directory: String?): List<Pair<String, String>> =
        ProtocolJson.parseToJsonElement(http.get(base + "/preview-servers") { auth(); directory?.let { parameter("directory", it) } }.text())
            .jsonArray.map { it.jsonObject.str("name").orEmpty() to it.jsonObject.str("url").orEmpty() }

    /** Claude Code: stops a background task, leaving the turn running. */
    suspend fun stopTask(sessionId: String, task: String) {
        http.post(base + "/sessions/$sessionId/tasks/${java.net.URLEncoder.encode(task, Charsets.UTF_8)}/stop") { auth() }.ok()
    }

    /** Claude Code: the account's usage limits, as the bridge's adapter reports them. */
    suspend fun claudeQuota(): JsonObject = get("/claude/quota")

    suspend fun fork(sessionId: String): String {
        if (direct) return api("session/$sessionId/fork", HttpMethod.Post, JsonObject(emptyMap())).data.jsonObject.str("id").orEmpty().also { refreshQuietly() }
        val s = ProtocolJson.decodeFromJsonElement(OcSession.serializer(), oc("session/$sessionId/fork", HttpMethod.Post, JsonObject(emptyMap()), dirOf(sessionId)))
        refreshQuietly()
        return s.id
    }

    /** Sub-agent sessions this session started. */
    suspend fun children(sessionId: String): List<OcSession> =
        if (direct) api("session?parentID=$sessionId").data.jsonArray.map { it.jsonObject }.map { OcSession(it.str("id").orEmpty(), it.str("title").orEmpty(), parentID = sessionId) }
        else ocGet("session/$sessionId/children", dirOf(sessionId))

    /** Replaces a text part's text, keeping the rest of the part as OpenCode stored it. */
    suspend fun editPart(sessionId: String, messageId: String, partId: String, text: String) {
        needsBridge()
        val dir = dirOf(sessionId)
        val parts = oc("session/$sessionId/message/$messageId", directory = dir).jsonObject["parts"]!!.jsonArray
        val part = parts.map { it.jsonObject }.first { it["id"]?.jsonPrimitive?.content == partId }
        oc("session/$sessionId/message/$messageId/part/$partId", HttpMethod.Patch, JsonObject(part + ("text" to JsonPrimitive(text))), dir)
        reloadQuietly(sessionId)
    }

    suspend fun deletePart(sessionId: String, messageId: String, partId: String) {
        needsBridge()
        oc("session/$sessionId/message/$messageId/part/$partId", HttpMethod.Delete, directory = dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    suspend fun deleteMessage(sessionId: String, messageId: String) {
        needsBridge()
        oc("session/$sessionId/message/$messageId", HttpMethod.Delete, directory = dirOf(sessionId))
        reloadQuietly(sessionId)
    }

    suspend fun answer(sessionId: String, q: Question, answers: List<List<String>>?) {
        if (direct) {
            if (answers == null) api("session/$sessionId/form/${q.id}", HttpMethod.Delete)
            else api("session/$sessionId/form/${q.id}/reply", HttpMethod.Post, buildJsonObject { put("answer", OpenCode2.formAnswer(q, answers)) })
        } else if (answers == null) oc("question/${q.id}/reject", HttpMethod.Post, directory = dirOf(sessionId))
        else oc("question/${q.id}/reply", HttpMethod.Post, buildJsonObject {
            put("answers", buildJsonArray { answers.forEach { a -> add(buildJsonArray { a.forEach { add(it) } }) } })
        }, dirOf(sessionId))
        chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).let { c -> c.copy(questions = c.questions.filterNot { x -> x.id == q.id }) }) }
    }

    private suspend fun reloadQuietly(id: String) = runCatching { open(id) }

    /** Which apps this computer runs (OpenCode 2 directly: just OpenCode). */
    val apps: List<String> get() = info?.agents?.ifEmpty { null } ?: listOf("opencode")

    suspend fun create(title: String?, directory: String?, agent: String? = null, worktree: Boolean = false): SessionInfo = if (direct) {
        OpenCode2.session(api("session", HttpMethod.Post, buildJsonObject {
            title?.takeIf { it.isNotBlank() }?.let { put("title", it) }
            directory?.takeIf { it.isNotBlank() }?.let { d -> put("location", buildJsonObject { put("directory", d) }) }
        }).data.jsonObject).also { refreshQuietly() }
    } else
        post<SessionInfo>("/sessions", ProtocolJson.encodeToString(CreateSession(title?.ifBlank { null }, directory?.ifBlank { null }, agent, worktree))).also { s ->
            refreshQuietly()
            // Claude Code lists a session only once it has a message: keep the new one listed (and known as Claude's).
            if (sessions.value.none { it.id == s.id }) sessions.update { listOf(s) + it }
        }

    suspend fun rename(id: String, title: String) {
        if (direct) { api("session/$id", HttpMethod.Patch, buildJsonObject { put("title", title) }); refreshQuietly(); return }
        check(http.patch(base + "/sessions/$id") { auth(); json(ProtocolJson.encodeToString(RenameSession(title))) }.ok())
        refreshQuietly()
    }

    suspend fun delete(id: String) {
        if (direct) { api("session/$id", HttpMethod.Delete); refreshQuietly(); return }
        http.delete(base + "/sessions/$id") { auth() }.ok()
        refreshQuietly()
    }

    suspend fun audit(): List<AuditEntry> = needsBridge() ?: get("/audit?limit=200")

    suspend fun rules(): List<AllowRule> = needsBridge() ?: get("/rules")

    suspend fun removeRule(rule: AllowRule) {
        http.post(base + "/rules/remove") { auth(); json(ProtocolJson.encodeToString(AllowRule.serializer(), rule)) }.ok()
    }

    // ---- commands ----

    suspend fun prompt(sessionId: String, typed: String, files: List<Attachment> = emptyList()) {
        // A /command stays a command: the context waits for the first real message.
        val context = handoffs.value[sessionId]?.takeIf { !typed.startsWith("/") }
        val text = if (context != null) context + typed else typed
        if (context != null) handoffs.update { it - sessionId }
        if (text.isNotBlank()) chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).withLocalPrompt(text)) }
        if (direct) {
            syncChoice(sessionId)
            api("session/$sessionId/prompt", HttpMethod.Post, buildJsonObject {
                put("text", text)
                if (files.isNotEmpty()) put("files", buildJsonArray { files.forEach { f -> add(buildJsonObject { put("uri", f.url); put("name", f.filename) }) } })
            })
            return
        }
        // Not sent (the connection dropped): take back the optimistic copy, or the chat would wait forever.
        runCatching { send(Command(CommandType.PROMPT, sessionId, toData(Prompt(text, modelChoice.value[sessionId], agentChoice.value[sessionId], files)))) }
            .onFailure { e ->
                chats.update { it + (sessionId to (it[sessionId] ?: ChatState()).withoutLocal()) }
                if (context != null) handoffs.update { it + (sessionId to context) }
                throw e
            }
    }

    /** Claude Code sessions (through the bridge): switch the permission mode. */
    suspend fun setMode(sessionId: String, modeId: String) =
        send(Command(CommandType.SET_MODE, sessionId, toData(dev.pocketcode.protocol.SetMode(modeId))))

    /** Claude Code sessions: change a setting such as effort or fast mode. */
    suspend fun setConfig(sessionId: String, configId: String, value: String) =
        send(Command(CommandType.SET_CONFIG, sessionId, toData(dev.pocketcode.protocol.SetConfig(configId, value))))

    suspend fun interrupt(sessionId: String) =
        if (direct) { api("session/$sessionId/interrupt", HttpMethod.Post); Unit } else send(Command(CommandType.INTERRUPT, sessionId))

    suspend fun respond(sessionId: String, approvalId: String, decision: String) =
        if (direct) { api("session/$sessionId/permission/$approvalId/reply", HttpMethod.Post, buildJsonObject { put("decision", decision) }); Unit } else send(Command(CommandType.APPROVAL_RESPOND, sessionId, toData(ApprovalRespond(approvalId, decision))))

    private suspend fun send(cmd: Command) {
        val s = socket ?: throw IOException("Not connected to ${server.name}")
        s.send(Frame.Text(ProtocolJson.encodeToString(Command.serializer(), cmd)))
    }

    private suspend fun DefaultClientWebSocketSession.send(cmd: Command) =
        outgoing.send(Frame.Text(ProtocolJson.encodeToString(Command.serializer(), cmd)))

    /** OpenCode's config files (project and global) as text: `[{path, global, text}]`. */
    suspend fun configFiles(directory: String?): List<JsonObject> = needsBridge() ?:
        ProtocolJson.decodeFromString(http.get(base + "/config-files") { auth(); directory?.let { parameter("directory", it) } }.text())

    suspend fun saveConfigFile(directory: String?, path: String, text: String) {
        http.post(base + "/config-files") {
            auth(); directory?.let { parameter("directory", it) }
            json(buildJsonObject { put("path", path); put("global", false); put("text", text) }.toString())
        }.text()
    }

    /** Opens a web page in the computer's browser, for sign-ins that must finish where OpenCode runs. */
    suspend fun openOnComputer(url: String) {
        needsBridge()
        http.post(base + "/open") { auth(); json(buildJsonObject { put("url", url) }.toString()) }.text()
    }

    private fun HttpRequestBuilder.auth() = header(HttpHeaders.Authorization, if (direct) basic(token) else "Bearer $token")

    /** Bridge-only features (audit log, allow rules, sharing, editing messages) throw when paired straight to OpenCode. */
    private fun needsBridge(): Nothing? = if (direct) throw IOException("This needs the PocketCode bridge.") else null

    private suspend inline fun <reified T> get(path: String): T =
        ProtocolJson.decodeFromString(http.get(base + path) { auth() }.text())

    private suspend inline fun <reified T> post(path: String, body: String): T =
        ProtocolJson.decodeFromString(http.post(base + path) { auth(); json(body) }.text())

    companion object {
        /**
         * Redeems an `opencode pair` code (single use, 5 minutes) for a token that OpenCode 2.x then takes as its server
         * password. The QR lists every address the computer has (virtual adapters too), so all are probed at once and
         * the code goes to the first that answers.
         */
        suspend fun pairDirect(urls: List<String>, code: String): Server {
            val base = kotlinx.coroutines.coroutineScope {
                val probes = urls.map { it.trimEnd('/') }.map { u ->
                    async { runCatching { kotlinx.coroutines.withTimeout(4_000) { sharedHttp.get("$u/api/info") } }.getOrNull()?.let { u } }
                }
                // The first probe that reaches OpenCode wins (any answer counts, a 401 too); the rest are cancelled.
                val pending = probes.toMutableList()
                var found: String? = null
                while (found == null && pending.isNotEmpty()) {
                    val (done, url) = kotlinx.coroutines.selects.select { pending.forEach { p -> p.onAwait { p to it } } }
                    pending.remove(done)
                    found = url
                }
                pending.forEach { it.cancel() }
                found
            } ?: throw IOException("Couldn't reach OpenCode at ${urls.joinToString()}. Is the phone on the same Wi-Fi?")
            val token = ProtocolJson.parseToJsonElement(sharedHttp.get("$base/auth/connect/$code") { header(HttpHeaders.Accept, "application/json") }.text())
                .jsonObject.str("token") ?: throw IOException("OpenCode sent no token")
            val name = runCatching {
                ProtocolJson.parseToJsonElement(sharedHttp.get("$base/api/info") { header(HttpHeaders.Authorization, basic(token)) }.text()).jsonObject.str("hostname")
            }.getOrNull() ?: io.ktor.http.Url(base).host
            return Server(UUID.randomUUID().toString(), name, base, Vault.encrypt(token), direct = true)
        }

        /** Exchanges a one-time pairing token (from the bridge's QR) for a stored device token. */
        suspend fun pair(url: String, pairToken: String, pin: String?, deviceName: String, remote: String? = null): Server {
            val body = ProtocolJson.encodeToString(PairRequest(pairToken, deviceName))
            // Away from the computer's Wi-Fi, its public address answers instead (a code is used only once either way).
            val res = try {
                httpFor(pin).post("${url.trimEnd('/')}/pair") { json(body) }
            } catch (e: IOException) {
                sharedHttp.post("${(remote ?: throw e).trimEnd('/')}/pair") { json(body) }
            }
            val pr = ProtocolJson.decodeFromString<PairResponse>(res.text())
            return Server(UUID.randomUUID().toString(), pr.bridgeName, url.trimEnd('/'), Vault.encrypt(pr.deviceToken), pin, remote = remote)
        }
    }
}

private fun basic(token: String) = "Basic " + Base64.getEncoder().encodeToString("opencode:$token".toByteArray())

/** OpenCode 2.x wraps results as `{data: …}`. */
internal val JsonElement.data: JsonElement get() = (this as? JsonObject)?.get("data") ?: JsonNull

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
