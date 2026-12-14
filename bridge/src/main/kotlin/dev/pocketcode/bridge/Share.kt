package dev.pocketcode.bridge

import dev.pocketcode.protocol.ApprovalRespond
import dev.pocketcode.protocol.Command
import dev.pocketcode.protocol.CommandType
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.Prompt
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.toData
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/** Someone watching a shared session in their browser. */
data class Viewer(val id: String, val name: String, val from: String, val since: Long)

/**
 * A session shared over the internet: anyone with the link (and the PIN, if set) can watch it live until it expires;
 * with [control] they can also send messages, stop the turn and answer approvals.
 */
data class Share(
    val token: String,
    val sessionId: String,
    val title: String,
    val control: Boolean,
    val expiresAt: Long,
    val pin: String?,
    val maxViewers: Int?,
    val createdAt: Long = System.currentTimeMillis(),
    val viewers: List<Viewer> = emptyList(),
)

/**
 * The bridge's share links. They're served by a second server that listens on 127.0.0.1 only and has nothing but the
 * share pages on it; a Cloudflare quick tunnel makes that one server public. The phone's API (and its device tokens)
 * is never reachable through the tunnel.
 */
class Shares(
    private val hub: Hub,
    private val history: suspend (String) -> List<Draft>,
    private val command: suspend (Command) -> Unit,
    private val home: File,
    /** Off in tests: the share server runs, with no public tunnel in front of it. */
    private val publish: Boolean = true,
) {
    private val _all = MutableStateFlow<List<Share>>(emptyList())
    val all: StateFlow<List<Share>> = _all
    val tunnel = Tunnel(home)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val kicks = ConcurrentHashMap<String, Channel<String>>()
    private val wrongPins = ConcurrentHashMap<String, Int>()
    private var server: EmbeddedServer<*, *>? = null
    internal var port = 0; private set

    init {
        // Expired links end themselves, and the tunnel closes when nothing's shared.
        scope.launch {
            while (true) {
                delay(1_000)
                val now = System.currentTimeMillis()
                _all.value.filter { it.expiresAt <= now }.forEach { stop(it.token, "This link has expired") }
            }
        }
    }


    /** Shares [sessionId] and opens the tunnel if it isn't open yet. Returns the new share; its link comes with the tunnel. */
    fun create(sessionId: String, title: String, control: Boolean, minutes: Int, pin: String?, maxViewers: Int?): Share {
        startServer()
        val s = Share(Pairing.newToken(), sessionId, title.ifBlank { "Untitled" }, control, System.currentTimeMillis() + minutes * 60_000L, pin?.takeIf { it.isNotBlank() }, maxViewers)
        _all.update { it + s }
        if (publish) scope.launch(Dispatchers.IO) { runCatching { tunnel.start("http://127.0.0.1:$port") }.onFailure { event(Style.bad("●") + " Sharing: couldn't open a public link: ${it.message}") } }
        event(Style.ok("●") + " Shared “${s.title}” " + (if (control) "(can control)" else "(watch only)") + " for $minutes min")
        return s
    }

    /** A tunnel that dropped gets a new address: the links change, so they're shown again in the window. */
    fun reconnect() { tunnel.stop(); if (_all.value.isNotEmpty()) tunnel.start("http://127.0.0.1:$port") }

    fun extend(token: String, minutes: Int) = _all.update { l -> l.map { if (it.token == token) it.copy(expiresAt = maxOf(it.expiresAt, System.currentTimeMillis()) + minutes * 60_000L) else it } }

    /** Ends a share: its viewers are told why and disconnected, and its link stops working. */
    fun stop(token: String, reason: String = "The owner stopped sharing") {
        val s = _all.value.firstOrNull { it.token == token } ?: return
        _all.update { l -> l.filterNot { it.token == token } }
        s.viewers.forEach { kicks[it.id]?.trySend(reason) }
        wrongPins.remove(token)
        event(Style.dim("●") + " Stopped sharing “${s.title}”: $reason")
        if (_all.value.isEmpty()) tunnel.stop()
    }

    fun kick(viewerId: String) { kicks[viewerId]?.trySend("The owner removed you from this session") }

    private fun find(token: String) = _all.value.firstOrNull { MessageDigest.isEqual(it.token.toByteArray(), token.toByteArray()) }

    private fun viewers(token: String, f: (List<Viewer>) -> List<Viewer>) = _all.update { l -> l.map { if (it.token == token) it.copy(viewers = f(it.viewers)) else it } }

    @Synchronized
    private fun startServer() {
        if (server != null) return
        port = ServerSocket(0).use { it.localPort }
        val page = Shares::class.java.getResourceAsStream("/share/index.html")!!.readBytes().toString(Charsets.UTF_8)
        server = embeddedServer(Netty, host = "127.0.0.1", port = port) {
            install(WebSockets) { pingPeriod = 15.seconds }
            routing {
                get("/") { call.respondText("PocketCode", ContentType.Text.Plain) }
                get("/s/{token}") {
                    // The page is the same for every link; it reads its token from the address and asks over the socket.
                    call.response.header("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self' wss: ws:; img-src data:")
                    call.response.header("Referrer-Policy", "no-referrer")
                    call.response.header("X-Robots-Tag", "noindex")
                    if (find(call.parameters["token"].orEmpty()) == null) call.respondText(page, ContentType.Text.Html, HttpStatusCode.NotFound)
                    else call.respondText(page, ContentType.Text.Html)
                }
                webSocket("/s/{token}/ws") {
                    val token = call.parameters["token"].orEmpty()
                    fun deny(reason: String) = buildJsonObject { put("t", "denied"); put("reason", reason) }.toString()
                    val share = find(token) ?: return@webSocket run { outgoing.send(Frame.Text(deny("This link isn't shared any more"))); close() }
                    // First frame: the viewer's name and, for a link with a PIN, the PIN.
                    val hello = (incoming.receive() as? Frame.Text)?.readText()?.let { runCatching { ProtocolJson.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return@webSocket close()
                    if (share.pin != null && !MessageDigest.isEqual(share.pin.toByteArray(), hello.s("pin").orEmpty().toByteArray())) {
                        // Five wrong PINs end the share: a 4-digit PIN can't be guessed through it.
                        val n = wrongPins.merge(token, 1, Int::plus)!!
                        if (n >= 5) stop(token, "Too many wrong PINs")
                        outgoing.send(Frame.Text(deny(if (n >= 5) "Too many wrong PINs. The link was closed." else "Wrong PIN")))
                        return@webSocket close()
                    }
                    val now = find(token) ?: return@webSocket close()
                    if (now.maxViewers != null && now.viewers.size >= now.maxViewers) {
                        outgoing.send(Frame.Text(deny("This session already has ${now.maxViewers} viewer${if (now.maxViewers == 1) "" else "s"}")))
                        return@webSocket close()
                    }
                    val viewer = Viewer(Pairing.newToken().take(10), hello.s("name").orEmpty().trim().take(40).ifEmpty { "Guest" },
                        call.request.header("CF-Connecting-IP") ?: "unknown", System.currentTimeMillis())
                    val kick = Channel<String>(1).also { kicks[viewer.id] = it }
                    viewers(token) { it + viewer }
                    event(Style.accent("●") + " ${viewer.name} is watching “${share.title}”")

                    val lock = Mutex()
                    suspend fun send(o: JsonObject) = lock.withLock { outgoing.send(Frame.Text(o.toString())) }
                    suspend fun send(e: Event) = send(buildJsonObject { put("t", "event"); put("e", ProtocolJson.encodeToJsonElement(Event.serializer(), e)) })
                    val jobs = mutableListOf<Job>()
                    try {
                        send(buildJsonObject {
                            put("t", "hello"); put("title", share.title); put("control", share.control); put("expiresAt", share.expiresAt); put("viewer", viewer.name)
                        })
                        // Live events are collected before the history is sent, so nothing in between is lost.
                        val outbox = Channel<Event>(Channel.UNLIMITED)
                        val subscribed = kotlinx.coroutines.CompletableDeferred<Unit>()
                        jobs += launch { hub.events.onSubscription { subscribed.complete(Unit) }.collect { if (it.sessionId == share.sessionId) outbox.send(it) } }
                        subscribed.await()
                        runCatching { history(share.sessionId) }.getOrDefault(emptyList()).forEach {
                            send(Event(0, it.sessionId, type = it.type, ts = java.time.Instant.now().toString(), data = it.data))
                        }
                        // Then this run's live events (a turn in progress, approvals waiting), each sent once.
                        var sent = 0L
                        hub.recent(share.sessionId).forEach { send(it); sent = it.id }
                        jobs += launch { for (e in outbox) if (e.id > sent) send(e) }
                        // The expiry ticks on the page; an extension or the end comes from here.
                        jobs += launch {
                            var last = share.expiresAt
                            while (true) {
                                delay(2_000)
                                val s = find(token) ?: break
                                if (s.expiresAt != last) { last = s.expiresAt; send(buildJsonObject { put("t", "expires"); put("expiresAt", last) }) }
                            }
                        }
                        jobs += launch {
                            val reason = kick.receive()
                            send(buildJsonObject { put("t", "end"); put("reason", reason) })
                            close(CloseReason(CloseReason.Codes.NORMAL, reason))
                        }
                        for (frame in incoming) {
                            val m = (frame as? Frame.Text)?.readText()?.let { runCatching { ProtocolJson.parseToJsonElement(it).jsonObject }.getOrNull() } ?: continue
                            val s = find(token) ?: break
                            if (!s.control) continue // a watch-only link reads; nothing it sends is acted on
                            val cmd = when (m.s("t")) {
                                "prompt" -> m.s("text")?.takeIf { it.isNotBlank() }?.let { text ->
                                    event(Style.accent("●") + " ${viewer.name} sent a message in “${s.title}”")
                                    Command(CommandType.PROMPT, s.sessionId, toData(Prompt(text.take(20_000))))
                                }
                                "stop" -> Command(CommandType.INTERRUPT, s.sessionId)
                                "approve" -> {
                                    val decision = m.s("decision")?.takeIf { it == "once" || it == "reject" } ?: continue // no "always" from a guest
                                    Command(CommandType.APPROVAL_RESPOND, s.sessionId, toData(ApprovalRespond(m.s("id").orEmpty(), decision)))
                                }
                                else -> null
                            } ?: continue
                            runCatching { command(cmd) }.onFailure { send(buildJsonObject { put("t", "error"); put("message", it.message ?: "That didn't work") }) }
                        }
                    } finally {
                        jobs.forEach { it.cancel() }
                        kicks.remove(viewer.id)
                        viewers(token) { l -> l.filterNot { it.id == viewer.id } }
                        event(Style.dim("●") + " ${viewer.name} left “${share.title}”")
                    }
                }
            }
        }.start(wait = false)
    }

    fun close() { _all.value.forEach { stop(it.token, "The computer's bridge stopped") }; tunnel.stop(); server?.stop(500, 1_000) }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content
}

/**
 * A Cloudflare quick tunnel (no account): `cloudflared tunnel --url` gives the local share server a random
 * https://….trycloudflare.com address until it stops. cloudflared is used from PATH, else downloaded once into
 * ~/.pocketcode/bin from Cloudflare's GitHub releases. ponytail: the latest release, over HTTPS, with no checksum pin;
 * pin a version and its SHA-256 if this ships widely.
 */
class Tunnel(private val home: File) {
    enum class State { OFF, STARTING, ON, FAILED }
    private val _state = MutableStateFlow(State.OFF)
    val state: StateFlow<State> = _state
    private val _url = MutableStateFlow<String?>(null)
    val url: StateFlow<String?> = _url
    private val _message = MutableStateFlow<String?>(null)
    /** What it's doing or what went wrong, for the window. */
    val message: StateFlow<String?> = _message
    @Volatile private var process: Process? = null
    private val os = System.getProperty("os.name").lowercase()
    private val arm = System.getProperty("os.arch").lowercase().let { "aarch64" in it || "arm64" in it }

    /** [origin] is the local server to publish; an https one is the bridge's own self-signed key, so it isn't checked. */
    @Synchronized
    fun start(origin: String) {
        if (process?.isAlive == true) return
        _state.value = State.STARTING
        try {
            val exe = binary()
            _message.value = "Opening a public link…"
            // An empty config, so a ~/.cloudflared/config.yml for a named tunnel can't take this one over.
            val empty = File(home, "cloudflared-empty.yml").apply { if (!exists()) writeText("") }
            val p = ProcessBuilder(listOf(exe.path, "tunnel", "--no-autoupdate", "--config", empty.path, "--url", origin) + if (origin.startsWith("https")) listOf("--no-tls-verify") else emptyList())
                .redirectErrorStream(true).start()
            process = p
            val found = kotlinx.coroutines.CompletableDeferred<String>()
            Thread {
                val re = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com")
                p.inputStream.bufferedReader().forEachLine { line -> re.find(line)?.let { found.complete(it.value) } }
            }.apply { isDaemon = true }.start()
            val u = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(60.seconds) { found.await() } }
                ?: error("Cloudflare didn't give an address within a minute")
            _url.value = u; _state.value = State.ON; _message.value = null
            event(Style.ok("●") + " Public link open: $u")
            Thread { p.waitFor(); if (process === p) { _url.value = null; _state.value = State.FAILED; _message.value = "The public link closed. Reconnect to open a new one." } }
                .apply { isDaemon = true }.start()
        } catch (e: Exception) {
            process?.destroy(); process = null
            _state.value = State.FAILED; _message.value = e.message ?: "Couldn't open a public link"
            throw e
        }
    }

    @Synchronized
    fun stop() {
        val p = process; process = null
        p?.descendants()?.forEach { it.destroy() }; p?.destroy()
        _url.value = null; _state.value = State.OFF; _message.value = null
    }

    private fun binary(): File {
        val name = if ("win" in os) "cloudflared.exe" else "cloudflared"
        onPath(name)?.let { return it }
        val local = File(home, "bin/$name")
        if (local.canExecute()) return local
        local.parentFile.mkdirs()
        val asset = when {
            "win" in os -> "cloudflared-windows-amd64.exe"
            "mac" in os -> if (arm) "cloudflared-darwin-arm64.tgz" else "cloudflared-darwin-amd64.tgz"
            else -> if (arm) "cloudflared-linux-arm64" else "cloudflared-linux-amd64"
        }
        _message.value = "Downloading Cloudflare's tunnel (once, about 40 MB)…"
        val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        val tmp = File(local.parentFile, "$asset.part")
        val r = http.send(HttpRequest.newBuilder(URI("https://github.com/cloudflare/cloudflared/releases/latest/download/$asset")).build(), HttpResponse.BodyHandlers.ofFile(tmp.toPath()))
        check(r.statusCode() == 200) { "Couldn't download cloudflared (HTTP ${r.statusCode()})" }
        if (asset.endsWith(".tgz")) {
            check(ProcessBuilder("tar", "-xzf", tmp.path, "-C", local.parentFile.path).start().waitFor() == 0) { "Couldn't unpack cloudflared" }
            tmp.delete()
        } else tmp.renameTo(local)
        local.setExecutable(true)
        return local
    }

    private fun onPath(name: String): File? = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        .map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }
}
