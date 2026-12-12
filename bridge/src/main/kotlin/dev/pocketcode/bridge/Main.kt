package dev.pocketcode.bridge

import dev.pocketcode.protocol.AllowRule
import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ApprovalRespond
import dev.pocketcode.protocol.AuditEntry
import dev.pocketcode.protocol.Decision
import dev.pocketcode.protocol.Risk
import dev.pocketcode.protocol.BridgeInfo
import dev.pocketcode.protocol.Command
import dev.pocketcode.protocol.CommandType
import dev.pocketcode.protocol.CreateSession
import dev.pocketcode.protocol.ErrorData
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.Heartbeat
import dev.pocketcode.protocol.PairRequest
import dev.pocketcode.protocol.PairResponse
import dev.pocketcode.protocol.Prompt
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.RenameSession
import dev.pocketcode.protocol.Resume
import dev.pocketcode.protocol.payload
import dev.pocketcode.protocol.toData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.ktor.server.request.contentType
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receive
import io.ktor.server.request.queryString
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.decodeFromJsonElement
import java.awt.image.BufferedImage
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.Instant
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.seconds

const val VERSION = "0.1.0"

private val usage = """
    PocketCode bridge $VERSION

    Usage: bridge [options]
      --host <ip>         Address to listen on (default: Tailscale IP, else LAN IP; never 0.0.0.0 unless you pass it)
      --port <n>          Port (default 8787)
      --opencode <url>    OpenCode server (default http://127.0.0.1:4096); start it with `opencode serve`
      --dir <path>        Default workspace for new sessions (default: current folder)
      --name <text>       Name shown on the phone (default: computer name)
      --devices           List paired devices and exit
      --revoke <name>     Remove a paired device and exit
    Env: OPENCODE_SERVER_PASSWORD / OPENCODE_SERVER_USERNAME if your OpenCode server uses Basic auth.
""".trimIndent()

fun main(args: Array<String>) {
    System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8))
    val opts = args.toList().windowed(2, 1, partialWindows = true).filter { it[0].startsWith("--") }
        .associate { it[0].removePrefix("--") to it.getOrNull(1)?.takeUnless { v -> v.startsWith("--") } }
    if ("help" in opts) return println(usage)

    val home = File(System.getProperty("user.home"), ".pocketcode").apply { mkdirs() }
    val pairing = Pairing(File(home, "bridge.json"))
    if ("devices" in opts) return pairing.devices.forEach { println("${it.name}  paired ${it.pairedAt}") }
    opts["revoke"]?.let { return println(if (pairing.revoke(it)) "Revoked $it" else "No device named $it") }

    val host = opts["host"] ?: privateAddress() ?: "127.0.0.1"
    val port = opts["port"]?.toInt() ?: 8787
    val dir = File(opts["dir"] ?: ".").canonicalPath
    val name = opts["name"] ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("bridge")
    val oc = OpenCode(
        opts["opencode"] ?: "http://127.0.0.1:4096",
        System.getenv("OPENCODE_SERVER_PASSWORD"),
        System.getenv("OPENCODE_SERVER_USERNAME") ?: "opencode",
    )
    val hub = Hub()
    val audit = Audit(File(home, "audit.jsonl"))
    val rules = Rules(File(home, "rules.json"))
    val scope = CoroutineScope(Dispatchers.Default)
    scope.launch {
        oc.stream { d ->
            audit.observe(d)
            if (d.type == EventType.APPROVAL_REQUESTED && autoApprove(oc, rules, d)) return@stream
            hub.publish(d)
        }
    }

    val keyStore = Tls.keyStore(File(home, "tls.jks"))
    val pin = Tls.pin(keyStore.getCertificate(Tls.ALIAS))
    val baseUrl = "https://$host:$port"
    val link = pairing.link(baseUrl, pin)
    val png = File(home, "pair.png").also { writeQrPng(link, it) }
    println(Pairing.qr(link))
    println("PocketCode bridge $VERSION on $baseUrl  (workspace: $dir)")
    println("TLS key pin: $pin  (the phone trusts only this key)")
    println("Scan the code with your phone camera, or paste this link into the app:\n  $link")
    println("QR image: ${png.path}   Pairing code expires in 10 minutes; restart the bridge for a new one.")
    if (host == "0.0.0.0") println("WARNING: listening on every interface. Prefer Tailscale or a LAN address.")

    embeddedServer(
        Netty,
        configure = {
            sslConnector(keyStore, Tls.ALIAS, { Tls.PASSWORD.toCharArray() }, { Tls.PASSWORD.toCharArray() }) {
                this.host = host
                this.port = port
            }
        },
    ) {
        install(WebSockets) {
            pingPeriod = 15.seconds
            timeout = 30.seconds
        }
        routing {
            post("/pair") {
                val req = call.body(PairRequest.serializer())
                val token = pairing.pair(req.pairToken, req.deviceName)
                if (token == null) {
                    call.respondText("Pairing code is wrong or expired", status = HttpStatusCode.Unauthorized)
                } else {
                    println("Paired ${req.deviceName}")
                    call.json(PairResponse.serializer(), PairResponse(token, name))
                }
            }
            get("/info") { authed(pairing) { call.json(BridgeInfo.serializer(), BridgeInfo(name, VERSION, listOf("opencode"), dir)) } }
            get("/sessions") { authed(pairing) { call.jsonList(oc.sessions(call.request.queryParameters["directory"] ?: dir)) } }
            post("/sessions") {
                authed(pairing) {
                    val req = call.body(CreateSession.serializer())
                    call.json(dev.pocketcode.protocol.SessionInfo.serializer(), oc.createSession(req.directory ?: dir, req.title))
                }
            }
            patch("/sessions/{id}") {
                authed(pairing) {
                    val req = call.body(RenameSession.serializer())
                    call.json(dev.pocketcode.protocol.SessionInfo.serializer(), oc.rename(call.parameters["id"]!!, req.title))
                }
            }
            delete("/sessions/{id}") { authed(pairing) { oc.delete(call.parameters["id"]!!); call.respondText("{}", ContentType.Application.Json) } }
            get("/sessions/{id}/history") { authed(pairing) { call.jsonList(oc.history(call.parameters["id"]!!).map { draftEvent(it) }) } }
            get("/models") { authed(pairing) { call.jsonList(oc.models()) } }
            get("/audit") { authed(pairing) { call.jsonList<AuditEntry>(audit.recent(call.request.queryParameters["limit"]?.toIntOrNull() ?: 200)) } }
            get("/rules") { authed(pairing) { call.jsonList<AllowRule>(rules.all) } }
            post("/rules/remove") { authed(pairing) { rules.remove(call.body(AllowRule.serializer())); call.respondText("{}", ContentType.Application.Json) } }

            // Everything else OpenCode offers (files, find, PTYs, MCP, providers, config, ...), forwarded as is.
            route("/oc/{ocPath...}") {
                handle {
                    authed(pairing) {
                        // Not "path": OpenCode routes take a ?path= query parameter, and Ktor merges both into call.parameters.
                        val path = call.pathParameters.getAll("ocPath").orEmpty().joinToString("/")
                        val type = call.request.contentType().takeIf { it != io.ktor.http.ContentType.Any }
                        val (status, bytes) = oc.proxy(call.request.httpMethod, path, call.request.queryString(), call.receive<ByteArray>(), type)
                        call.respondBytes(bytes, io.ktor.http.ContentType.Application.Json, status)
                    }
                }
            }
            webSocket("/pty/{id}") {
                if (!pairing.isAuthorized(call.bearer())) return@webSocket close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "unauthorized"))
                oc.pty(call.parameters["id"]!!, call.request.queryString(), this)
            }

            webSocket("/ws") {
                if (!pairing.isAuthorized(call.bearer())) return@webSocket close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "unauthorized"))
                val sendLock = Mutex()
                suspend fun push(e: Event) = sendLock.withLock { outgoing.send(Frame.Text(ProtocolJson.encodeToString(Event.serializer(), e))) }
                fun beat(resync: Boolean = false) = Event(0, type = EventType.HEARTBEAT, ts = now(), data = toData(Heartbeat(now(), hub.epoch, resync)))

                // Subscribe before replaying so nothing published in between is lost.
                val outbox = Channel<Event>(Channel.UNLIMITED)
                val subscribed = CompletableDeferred<Unit>()
                val sub = launch { hub.events.onSubscription { subscribed.complete(Unit) }.collect { outbox.send(it) } }
                subscribed.await()

                val first = (incoming.receive() as? Frame.Text)?.readText()?.let { ProtocolJson.decodeFromString(Command.serializer(), it) }
                val resume = first?.takeIf { it.type == CommandType.RESUME }?.payload<Resume>() ?: Resume(0)
                val replay = hub.since(resume.lastEventId, resume.epoch)
                push(beat(resync = replay == null))
                var last = 0L
                replay?.forEach { push(it); last = it.id }
                val writer = launch { for (e in outbox) if (e.id > last) { push(e); last = e.id } }
                val heart = launch { while (true) { delay(10_000); push(beat()) } }

                try {
                    for (frame in incoming) {
                        val cmd = (frame as? Frame.Text)?.readText()?.let { runCatching { ProtocolJson.decodeFromString(Command.serializer(), it) }.getOrNull() } ?: continue
                        runCatching { handle(oc, rules, cmd) }.onFailure {
                            push(Event(0, cmd.sessionId, type = EventType.ERROR, ts = now(), data = toData(ErrorData("command_failed", it.message ?: "Command failed", true))))
                        }
                    }
                } finally {
                    sub.cancel(); writer.cancel(); heart.cancel()
                }
            }
        }
    }.start(wait = true)
}

private suspend fun handle(oc: OpenCode, rules: Rules, cmd: Command) {
    val sid = cmd.sessionId ?: error("sessionId missing")
    when (cmd.type) {
        CommandType.PROMPT -> cmd.payload<Prompt>().let { oc.prompt(sid, it.text, it.model, it.agent) }
        CommandType.INTERRUPT -> oc.abort(sid)
        CommandType.APPROVAL_RESPOND -> {
            val r = cmd.payload<ApprovalRespond>()
            // "Always allow" from the phone becomes a rule for this project, beyond OpenCode's per-session memory.
            if (r.decision == Decision.ALWAYS) {
                oc.asks[r.approvalId]?.takeIf { it.risk != Risk.DESTRUCTIVE }?.let { a ->
                    (a.directory ?: oc.sessionDirectory(a.sessionId ?: sid))?.let { rules.add(it, a.kind, a.always) }
                }
            }
            oc.reply(r.approvalId, r.decision)
        }
    }
}

/** Answers a request from an allow rule (never a destructive one). True when it was handled. */
private suspend fun autoApprove(oc: OpenCode, rules: Rules, d: Draft): Boolean {
    val id = ProtocolJson.decodeFromJsonElement<ApprovalRequested>(d.data).approvalId
    val ask = oc.asks[id]?.takeIf { it.risk != Risk.DESTRUCTIVE } ?: return false
    val dir = ask.directory ?: ask.sessionId?.let { runCatching { oc.sessionDirectory(it) }.getOrNull() } ?: return false
    if (!rules.allows(dir, ask.kind, ask.patterns)) return false
    return runCatching { oc.reply(id, Decision.ONCE, source = "rule") }.isSuccess
}

private fun now() = Instant.now().toString()

private fun draftEvent(d: Draft) = Event(0, d.sessionId, type = d.type, ts = now(), data = d.data)

private fun ApplicationCall.bearer(): String? = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")?.trim()

private suspend fun RoutingContext.authed(pairing: Pairing, block: suspend RoutingContext.() -> Unit) {
    if (!pairing.isAuthorized(call.bearer())) return call.respondText("Unauthorized", status = HttpStatusCode.Unauthorized)
    runCatching { block() }.onFailure {
        call.respondText(it.message ?: "Bridge error", status = HttpStatusCode.BadGateway)
    }
}

private suspend fun <T> ApplicationCall.body(s: KSerializer<T>): T = ProtocolJson.decodeFromString(s, receiveText())

private suspend fun <T> ApplicationCall.json(s: KSerializer<T>, value: T) =
    respondText(ProtocolJson.encodeToString(s, value), ContentType.Application.Json)

private suspend inline fun <reified T> ApplicationCall.jsonList(value: List<T>) =
    respondText(ProtocolJson.encodeToString(value), ContentType.Application.Json)

/** Tailscale (100.64.0.0/10) first, then any private LAN IPv4. */
private fun privateAddress(): String? {
    val addrs = NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
    return addrs.firstOrNull { val b = it.address; b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 64 }?.hostAddress
        ?: addrs.firstOrNull { it.isSiteLocalAddress }?.hostAddress
}

private fun writeQrPng(text: String, file: File) {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 512, 512)
    val img = BufferedImage(m.width, m.height, BufferedImage.TYPE_INT_RGB)
    for (x in 0 until m.width) for (y in 0 until m.height) img.setRGB(x, y, if (m[x, y]) 0x000000 else 0xFFFFFF)
    ImageIO.write(img, "png", file)
}
