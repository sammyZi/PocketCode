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
import io.ktor.server.response.respondFile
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

const val VERSION = "0.1.0"

private val usage = """
    PocketCode bridge $VERSION

    Usage: pocketcode [options]
      --host <ip>         Address to listen on (default: Tailscale IP, else LAN IP; never 0.0.0.0 unless you pass it)
      --port <n>          Port (default 8787)
      --opencode <url>    Use this OpenCode server (default: one already on :4096, else the bridge starts its own)
      --agent <list>      Apps to run: claude (Claude Code), grok (Grok Build), or opencode for OpenCode 1.x through
                          the bridge. Without it, the bridge asks (and adds Grok Build when grok is on PATH). --agents works too
      --dir <path>        Default workspace for new sessions (default: current folder; home when opened from an icon)
      --name <text>       Name shown on the phone (default: computer name)
      --devices           List paired devices and exit
      --revoke <name>     Remove a paired device and exit
      --link              Also print the pairing link and QR image path (for pasting)
      --no-gui            Terminal only: no window (also the case over SSH or without a desktop)
      --minimized         Start with the window hidden in the tray (used by Start at login)
    Env: OPENCODE_SERVER_PASSWORD / OPENCODE_SERVER_USERNAME if your OpenCode server uses Basic auth.
""".trimIndent()

fun main(args: Array<String>) {
    utf8Console()
    System.setOut(PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8))
    val opts = args.toList().windowed(2, 1, partialWindows = true).filter { it[0].startsWith("--") }
        .associate { it[0].removePrefix("--") to it.getOrNull(1)?.takeUnless { v -> v.startsWith("--") } }
    if ("help" in opts) return println(usage)

    val home = File(System.getProperty("user.home"), ".pocketcode").apply { mkdirs() }
    val pairing = Pairing(File(home, "bridge.json"))
    if ("devices" in opts) return pairing.devices.forEach { println("${it.name}  paired ${it.pairedAt}") }
    opts["revoke"]?.let { return println(if (pairing.revoke(it)) "Revoked $it" else "No device named $it") }

    val host = opts["host"] ?: reachableAddress() ?: "127.0.0.1"
    val port = opts["port"]?.toInt() ?: 8787
    val gui = canShowWindow(opts)
    // Opened from a desktop icon there's no terminal, and the current folder is the install folder or /: use home.
    val dir = File(opts["dir"] ?: if (gui && System.console() == null) System.getProperty("user.home") else ".").canonicalPath
    // A second double-click finds the first one running: say where it is instead of failing on the port.
    if (gui && runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), 400) }; true }.getOrDefault(false)) return alreadyRunning()
    val name = opts["name"] ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("bridge")
    // --agent works too: it's the obvious spelling for one app. Without either, ask (OpenCode isn't offered:
    // phones pair with OpenCode 2 directly; --agents opencode still runs it through the bridge).
    val picked = (opts["agents"] ?: opts["agent"])?.split(',')?.map { it.trim().lowercase() }
    // A desktop gets the window; there's nothing to choose yet (Claude Code is the one app), so it isn't asked in the terminal.
    val agents = (picked ?: ((if (gui) listOf(ClaudeCode.AGENT) else chooseApp()) + listOfNotNull(ClaudeCode.GROK.takeIf { ClaudeCode.grokInstalled() }))).toMutableList()
    // One command: reuse an OpenCode that's already running, otherwise start a private one.
    var oc = OpenCode(
        opts["opencode"] ?: "http://127.0.0.1:4096",
        System.getenv("OPENCODE_SERVER_PASSWORD"),
        System.getenv("OPENCODE_SERVER_USERNAME") ?: "opencode",
    )
    if ("opencode" in agents && opts["opencode"] == null && runBlocking { !oc.health() }) {
        print("  " + Style.dim("Starting OpenCode (the first start can take a minute)…") + "\r")
        val spawned = runCatching { SpawnedOpenCode.start(File(dir), File(home, "opencode.log")) }
            .getOrElse { return println("  " + Style.bad("Couldn't start OpenCode: ${it.message}") + "\n  Install it with " + Style.bold("npm i -g opencode-ai") + ", or pass --opencode <url>.") }
        oc = OpenCode(spawned.url, spawned.password)
        val up = runBlocking { withTimeoutOrNull(120.seconds) { while (!oc.health()) delay(300); true } }
        if (up == null) return println("  " + Style.bad("OpenCode didn't start within 2 minutes.") + " See ${File(home, "opencode.log")}").also { spawned.stop() }
    }
    val ocVersion = if ("opencode" in agents) runBlocking { oc.version() } else null
    print("\r" + " ".repeat(70) + "\r")
    val hub = Hub()
    val audit = Audit(File(home, "audit.jsonl"))
    val rules = Rules(File(home, "rules.json"))
    val scope = CoroutineScope(Dispatchers.Default)
    val claude = if (ClaudeCode.AGENT in agents) ClaudeCode(ClaudeCode.defaultCommand(), File(home, "claude.log"), desktop = ClaudeDesktop()) { d -> audit.observe(d); hub.publish(d) } else null
    val grok = if (ClaudeCode.GROK in agents) ClaudeCode.grok(File(home, "grok.log")) { d -> audit.observe(d); hub.publish(d) } else null
    /** The ACP agents (Claude Code, Grok Build), and the one a session belongs to. */
    val acps = listOfNotNull(claude, grok)
    fun acp(sid: String) = acps.firstOrNull { it.owns(sid) }
    val apps = agents.filter { it == "opencode" || acps.any { a -> a.agent == it } }
    /** The Cursor app's chats, shown read-only (not an app phones can start sessions in, so not in [apps]). */
    val cursor = if (Cursor.installed()) Cursor() else null
    fun cursorSessions() = cursor?.let { c -> runCatching { c.sessions() }.onFailure { e -> event(Style.bad("●") + " Cursor: ${e.message}") }.getOrNull() }.orEmpty()
    if ("opencode" in agents) scope.launch {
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
    val png = File(home, "pair.svg").also { writeQrSvg(link, it) }
    if (host != "127.0.0.1") Discovery.announce(host, port, name, pin)
    fun row(label: String, value: String) = println("  " + Style.dim(label.padEnd(10)) + value)
    println()
    println("  " + Style.accent(Style.bold("▍PocketCode")) + "  " + Style.dim("bridge $VERSION"))
    println()
    println(Pairing.qr(link).lines().filter { it.isNotEmpty() }.joinToString("\n") { "  $it" })
    println()
    println("  " + Style.bold("Pair a phone"))
    println("  " + Style.accent("›") + " Scan the code above in the PocketCode app")
    println("  " + Style.accent("›") + " Or tap " + Style.bold(name) + " under On this Wi-Fi and enter " + Style.code(Pairing.spaced(pairing.code)))
    println()
    row("Address", baseUrl)
    row("Project", dir)
    if ("opencode" in agents) row("OpenCode", ocVersion?.let { Style.ok("● ") + it } ?: Style.bad("● unknown"))
    if (claude != null) row("Claude", Style.ok("● ") + "Claude Code" + Style.dim("  via npx @agentclientprotocol/claude-agent-acp"))
    if (grok != null) row("Grok", Style.ok("● ") + "Grok Build" + Style.dim("  via grok agent stdio"))
    if (cursor != null) row("Cursor", Style.ok("● ") + "Cursor" + Style.dim("  its chats, read-only"))
    row("Key", pin.take(8) + Style.dim("  the app shows this too; they must match"))
    if (host == "0.0.0.0") println("\n  " + Style.bad("Listening on every interface.") + " Prefer Tailscale or a LAN address (--host).")
    if ("link" in opts) println("\n  $link\n  ${png.path}")
    println()
    println("  " + Style.dim("The code works for 10 minutes. Ctrl+C to stop."))
    println()

    // Away from Wi-Fi: a Cloudflare tunnel to this bridge. Phones keep its address next to the Wi-Fi one.
    val settings = SettingsStore(File(home, "settings.json"))
    val remote = Tunnel(home)
    fun remoteOn(on: Boolean) = scope.launch(Dispatchers.IO) {
        if (!on) return@launch remote.stop()
        runCatching { remote.start(baseUrl) }.onFailure { event(Style.bad("●") + " Away from Wi-Fi: ${it.message}") }
    }
    if (settings.state.value.remote) remoteOn(true)
    Runtime.getRuntime().addShutdownHook(Thread { remote.stop() })

    val shares = Shares(
        hub,
        history = { sid -> acp(sid)?.history(sid) ?: cursor?.takeIf { it.owns(sid) }?.history(sid) ?: oc.history(sid) },
        command = { cmd -> if (cursor?.owns(cmd.sessionId.orEmpty()) == true) error(Cursor.READ_ONLY); handle(oc, acp(cmd.sessionId.orEmpty()), rules, cmd) },
        home,
    )
    Runtime.getRuntime().addShutdownHook(Thread { Terminals.closeAll(); shares.close() })
    embeddedServer(
        Netty,
        configure = {
            sslConnector(keyStore, Tls.ALIAS, { Tls.PASSWORD.toCharArray() }, { Tls.PASSWORD.toCharArray() }) {
                this.host = host
                this.port = port
            }
            // HTTP/1.1 only. Over HTTP/2 a request with no body (every GET through /oc/) waited forever for one, so
            // files, changes, fork, undo and the rest never answered on the phone, which negotiates HTTP/2.
            enableHttp2 = false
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
                    event(Style.ok("✓") + " Paired " + Style.bold(req.deviceName) + Style.dim("   next phone: ") + Style.code(Pairing.spaced(pairing.code)))
                    call.json(PairResponse.serializer(), PairResponse(token, name))
                }
            }
            get("/info") { authed(pairing) { call.json(BridgeInfo.serializer(), BridgeInfo(name, VERSION, apps, dir, remote.url.value)) } }
            get("/sessions") {
                authed(pairing) {
                    val d = call.request.queryParameters["directory"]
                    val open = if ("opencode" in agents) oc.sessions(d) else emptyList()
                    // Each ACP agent's list fails alone if it can't start, so the others' still show.
                    val cc = acps.flatMap { a -> runCatching { a.sessions() }.onFailure { e -> event(Style.bad("●") + " ${appName(a.agent)}: ${e.message}") }.getOrNull().orEmpty() }
                        .filter { d == null || it.directory.equals(d, ignoreCase = true) }
                    val cur = cursorSessions().filter { d == null || it.directory.equals(d, ignoreCase = true) }
                    call.jsonList((open + cc + cur).sortedByDescending { it.updatedAt })
                }
            }
            post("/sessions") {
                authed(pairing) {
                    val req = call.body(CreateSession.serializer())
                    val folder = (req.directory ?: dir).let { if (req.worktree) Local.worktree(it) else it }
                    val s = if (req.agent != null && req.agent != "opencode") (acps.firstOrNull { it.agent == req.agent } ?: error("${appName(req.agent)} isn't on this bridge")).create(folder, req.title)
                        else oc.createSession(folder, req.title)
                    call.json(dev.pocketcode.protocol.SessionInfo.serializer(), s)
                }
            }
            patch("/sessions/{id}") {
                authed(pairing) {
                    val req = call.body(RenameSession.serializer())
                    val id = call.parameters["id"]!!
                    val a = acp(id)
                    if (cursor?.owns(id) == true) error(Cursor.READ_ONLY)
                    if (a != null) { a.rename(id, req.title); call.respondText("{}", ContentType.Application.Json) }
                    else call.json(dev.pocketcode.protocol.SessionInfo.serializer(), oc.rename(id, req.title))
                }
            }
            delete("/sessions/{id}") {
                authed(pairing) {
                    val id = call.parameters["id"]!!
                    if (cursor?.owns(id) == true) error(Cursor.READ_ONLY)
                    acp(id)?.delete(id) ?: oc.delete(id)
                    call.respondText("{}", ContentType.Application.Json)
                }
            }
            get("/sessions/{id}/history") {
                authed(pairing) {
                    val id = call.parameters["id"]!!
                    call.jsonList((acp(id)?.history(id) ?: cursor?.takeIf { it.owns(id) }?.history(id) ?: oc.history(id)).map { draftEvent(it) })
                }
            }
            // ACP agents: fork a session (whole, or before one of its user messages). Claude Code: the account's usage limits.
            post("/sessions/{id}/fork") {
                authed(pairing) {
                    val id = call.parameters["id"]!!
                    val cc = acp(id) ?: error("Only Claude Code and Grok Build sessions fork here")
                    val before = call.request.queryParameters["before"]
                    call.json(dev.pocketcode.protocol.SessionInfo.serializer(), cc.fork(id, before))
                }
            }
            // The phone's browser: pages of this computer's own servers (localhost only), like Claude Code Desktop's preview.
            route("/preview") {
                handle {
                    authed(pairing) {
                        val method = call.request.httpMethod.value
                        val body = if (method == "GET" || method == "HEAD") null else call.receive<ByteArray>()
                        val headers = call.request.headers.entries().filter { (k, _) -> k.lowercase() in Preview.forwarded }.associate { it.key to it.value.joinToString(", ") }
                        val r = runCatching { Preview.fetch(call.request.queryParameters["url"].orEmpty(), method, headers, body) }
                            .getOrElse { return@authed call.respondText(it.message ?: "Couldn't open it", status = HttpStatusCode.BadGateway) }
                        r.headers.forEach { (k, v) -> call.response.headers.append(k, v, safeOnly = false) }
                        call.respondBytes(r.body, r.type?.let { runCatching { ContentType.parse(it) }.getOrNull() }, HttpStatusCode.fromValue(r.status))
                    }
                }
            }
            get("/preview-servers") {
                authed(pairing) {
                    val q = call.request.queryParameters["directory"]
                    val folder = q?.takeIf { f -> File(f).canonicalPath.let { it == dir || it.startsWith(dir + File.separator) } || acps.any { it.knows(f) } } ?: dir
                    call.respondText(Preview.servers(folder).toString(), ContentType.Application.Json)
                }
            }
            post("/sessions/{id}/tasks/{task}/stop") {
                authed(pairing) {
                    val cc = acp(call.parameters["id"]!!) ?: error("Not a Claude Code or Grok Build session")
                    call.respondText(cc.stopTask(call.parameters["id"]!!, call.parameters["task"]!!).toString(), ContentType.Application.Json)
                }
            }
            get("/claude/quota") {
                authed(pairing) {
                    val cc = claude ?: error("Claude Code isn't on this bridge")
                    call.respondText(cc.quota().toString(), ContentType.Application.Json)
                }
            }
            get("/models") {
                authed(pairing) {
                    val open = if ("opencode" in agents) oc.models() else emptyList()
                    call.jsonList(open + acps.flatMap { a -> runCatching { a.models() }.getOrNull().orEmpty() })
                }
            }
            get("/audit") { authed(pairing) { call.jsonList<AuditEntry>(audit.recent(call.request.queryParameters["limit"]?.toIntOrNull() ?: 200)) } }
            get("/rules") { authed(pairing) { call.jsonList<AllowRule>(rules.all) } }
            post("/rules/remove") { authed(pairing) { rules.remove(call.body(AllowRule.serializer())); call.respondText("{}", ContentType.Application.Json) } }

            get("/config-files") { authed(pairing) { call.jsonList(ConfigFiles.list(call.request.queryParameters["directory"] ?: dir)) } }
            post("/config-files") {
                authed(pairing) {
                    val f = call.body(ConfigFile.serializer())
                    runCatching { ConfigFiles.write(call.request.queryParameters["directory"] ?: dir, f.path, f.text) }
                        .onSuccess { call.respondText("{}", ContentType.Application.Json) }
                        .onFailure { call.respondText(it.message ?: "Couldn't save", status = HttpStatusCode.BadRequest) }
                }
            }
            post("/open") {
                authed(pairing) {
                    val url = call.body(JsonObject.serializer())["url"]?.jsonPrimitive?.content.orEmpty()
                    if (!url.startsWith("https://") && !url.startsWith("http://")) return@authed call.respondText("Only web links", status = HttpStatusCode.BadRequest)
                    openInBrowser(url)
                    call.respondText("{}", ContentType.Application.Json)
                }
            }

            // Everything else OpenCode offers (files, find, PTYs, MCP, providers, config, ...), forwarded as is.
            route("/oc/{ocPath...}") {
                handle {
                    authed(pairing) {
                        // Not "path": OpenCode routes take a ?path= query parameter, and Ktor merges both into call.parameters.
                        val path = call.pathParameters.getAll("ocPath").orEmpty().joinToString("/")
                        // Commit (and push) from the phone, on any bridge: git on this computer, in a folder it knows.
                        if (path == "vcs/commit" || path == "vcs/commit-message" || path == "vcs/push" || path == "vcs/status") {
                            val q = call.request.queryParameters["directory"]
                            val folder = q?.takeIf { f -> File(f).canonicalPath.let { it == dir || it.startsWith(dir + File.separator) } || acps.any { it.knows(f) } } ?: dir
                            if (path == "vcs/push" || path == "vcs/status") {
                                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { if (path == "vcs/push") Local.push(folder) else Local.status(folder) }
                                return@authed call.respondText(r.toString(), ContentType.Application.Json)
                            }
                            if (path == "vcs/commit-message") {
                                val m = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Local.commitMessage(folder) }
                                return@authed call.respondText(kotlinx.serialization.json.JsonObject(mapOf("message" to kotlinx.serialization.json.JsonPrimitive(m))).toString(), ContentType.Application.Json)
                            }
                            val body = call.receiveText()
                            val res = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Local.commit(folder, body) } }
                                .getOrElse { return@authed call.respondText(it.message ?: "Commit failed", status = HttpStatusCode.BadRequest) }
                            return@authed call.respondText(res.toString(), ContentType.Application.Json)
                        }
                        // A file's own bytes (images, PDFs, video, audio), for the phone's viewer. Same folders the text
                        // route serves: on an OpenCode bridge any project OpenCode would read, otherwise the bridge's and
                        // Claude Code sessions' folders. Never outside the folder.
                        if (path == "file/raw") {
                            val q = call.request.queryParameters["directory"]
                            val folder = File(q?.takeIf { f -> "opencode" in agents || File(f).canonicalPath.let { it == dir || it.startsWith(dir + File.separator) } || acps.any { it.knows(f) } } ?: dir).canonicalFile
                            val f = Local.rawFile(folder, call.request.queryParameters["path"].orEmpty())
                                ?: return@authed call.respondText("No such file", status = HttpStatusCode.NotFound)
                            return@authed call.respondFile(f)
                        }
                        // Claude Code's question cards are answered the way OpenCode's are.
                        Regex("question/([^/]+)/(reply|reject)").matchEntire(path)?.let { m -> acps.firstOrNull { it.asking(m.groupValues[1]) }?.let { a -> m to a } }?.let { (m, a) ->
                            val answers = if (m.groupValues[2] == "reject") null else
                                (ProtocolJson.parseToJsonElement(call.receiveText()) as JsonObject)["answers"]?.jsonArray?.map { a -> a.jsonArray.map { it.jsonPrimitive.content } }.orEmpty()
                            a.answerForm(m.groupValues[1], answers)
                            return@authed call.respondText("true", ContentType.Application.Json)
                        }
                        // No OpenCode here (a Claude Code bridge): files and git come from this computer's disk.
                        if ("opencode" !in agents) {
                            val q = call.request.queryParameters.entries().associate { it.key to it.value.firstOrNull().orEmpty() }
                            val body = if (call.request.httpMethod == io.ktor.http.HttpMethod.Get) "" else call.receiveText()
                            // Only the bridge's folder and Claude Code session folders, never any path a phone names.
                            val folder = q["directory"]?.takeIf { f -> File(f).canonicalPath.let { it == dir || it.startsWith(dir + File.separator) } || acps.any { it.knows(f) } } ?: dir
                            val res = runCatching { Terminals.handle(path, call.request.httpMethod.value, body, folder) ?: Local.handle(path, q, body, folder) }
                                .getOrElse { return@authed call.respondText(it.message ?: "Failed", status = HttpStatusCode.BadRequest) }
                                ?: return@authed call.respondText("Not on a Claude Code bridge", status = HttpStatusCode.NotFound)
                            return@authed call.respondText(res.toString(), ContentType.Application.Json)
                        }
                        val type = call.request.contentType().takeIf { it != io.ktor.http.ContentType.Any }
                        val hasBody = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.let { it > 0 } ?: (call.request.headers[HttpHeaders.TransferEncoding] != null)
                        val body = if (hasBody) call.receive<ByteArray>() else ByteArray(0)
                        val (status, bytes) = oc.proxy(call.request.httpMethod, path, call.request.queryString(), body, type)
                        call.respondBytes(bytes, io.ktor.http.ContentType.Application.Json, status)
                    }
                }
            }
            webSocket("/pty/{id}") {
                if (!pairing.isAuthorized(call.bearer())) return@webSocket close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "unauthorized"))
                if ("opencode" in agents) oc.pty(call.parameters["id"]!!, call.request.queryString(), this)
                else Terminals.connect(call.parameters["id"]!!, this)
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
                        runCatching { if (cursor?.owns(cmd.sessionId.orEmpty()) == true) error(Cursor.READ_ONLY); handle(oc, acp(cmd.sessionId.orEmpty()), rules, cmd) }.onFailure {
                            push(Event(0, cmd.sessionId, type = EventType.ERROR, ts = now(), data = toData(ErrorData("command_failed", it.message ?: "Command failed", true))))
                        }
                    }
                } finally {
                    sub.cancel(); writer.cancel(); heart.cancel()
                }
            }
        }
    }.let { server ->
        // Two launches at once both pass the check above; the one that loses the port says so instead of crashing
        // ("Failed to launch JVM"). Shutdown hooks stop anything it started.
        runCatching { server.start(wait = !gui) }.onFailure { e ->
            if (!gui || generateSequence(e) { it.cause }.none { it is java.net.BindException }) throw e
            alreadyRunning()
            kotlin.system.exitProcess(0)
        }
    }
    if (gui) {
        println("  " + Style.dim("The PocketCode window is open. Closing it keeps the bridge in the tray; Quit there to stop."))
        runWindow(BridgeUi(
            name, baseUrl, dir, pin, apps, pairing,
            link = { pairing.link(baseUrl, pin, remote.url.value) },
            sessions = {
                val open = if ("opencode" in agents) oc.sessions(null) else emptyList()
                open + acps.flatMap { a -> runCatching { a.sessions() }.getOrNull().orEmpty() } + cursorSessions()
            },
            hub, shares, settings, home, startHidden = "minimized" in opts, remote = remote, remoteOn = { remoteOn(it) },
        ))
    }
}

/** A second PocketCode on a desktop: point at the one already running instead of starting another. */
private fun alreadyRunning() = javax.swing.JOptionPane.showMessageDialog(
    null, "PocketCode is already running. Open it from the " + (if (System.getProperty("os.name").startsWith("Mac")) "menu bar" else "tray") + ".",
    "PocketCode", javax.swing.JOptionPane.INFORMATION_MESSAGE,
)

/** Asks which app to run; Claude Code when nobody's at the keyboard (or on Enter). */
private fun chooseApp(): List<String> {
    if (System.console() == null) return listOf(ClaudeCode.AGENT)
    println()
    println("  " + Style.bold("Which app should this bridge run?"))
    println("  " + Style.accent("1") + "  Claude Code  " + Style.dim(if (ClaudeCode.installed()) "your CLI and Claude Desktop sessions" else "not found: install it from claude.com/claude-code"))
    println("  " + Style.dim("2  Codex        coming soon"))
    println("  " + Style.dim("   OpenCode needs no bridge: run ") + Style.code("opencode pair") + Style.dim(" and scan it in the app."))
    print("  Choose " + Style.dim("[1]") + ": ")
    if (readlnOrNull()?.trim() == "2") println("  " + Style.dim("Codex isn't supported yet; running Claude Code."))
    return listOf(ClaudeCode.AGENT)
}

/** [claude]: the ACP agent (Claude Code or Grok Build) that owns the command's session, if one does. */
private suspend fun handle(oc: OpenCode, claude: ClaudeCode?, rules: Rules, cmd: Command) {
    val sid = cmd.sessionId ?: error("sessionId missing")
    if (claude != null) return when (cmd.type) {
        CommandType.PROMPT -> cmd.payload<Prompt>().let { claude.prompt(sid, it.text, it.model, it.files) }
        CommandType.INTERRUPT -> claude.cancel(sid)
        // A card whose ask is gone (turn stopped, bridge restarted): just take it off the phone.
        CommandType.APPROVAL_RESPOND -> cmd.payload<ApprovalRespond>().let { if (!claude.reply(it.approvalId, it.decision)) claude.resolved(sid, it.approvalId) }
        CommandType.SET_MODE -> claude.setMode(sid, cmd.payload<dev.pocketcode.protocol.SetMode>().modeId)
        CommandType.SET_CONFIG -> cmd.payload<dev.pocketcode.protocol.SetConfig>().let { claude.setConfig(sid, it.configId, it.value) }
        else -> Unit
    }
    when (cmd.type) {
        CommandType.PROMPT -> cmd.payload<Prompt>().let { oc.prompt(sid, it.text, it.model, it.agent, it.files) }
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
/** The pairing QR as an SVG file, for when the terminal can't show it (opens in any browser). */
private fun writeQrSvg(text: String, file: File) {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 4))
    val path = buildString { for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) append("M$x ${y}h1v1h-1z") }
    file.writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${m.width} ${m.height}" width="512" height="512" shape-rendering="crispEdges"><rect width="100%" height="100%" fill="#fff"/><path d="$path"/></svg>""")
}
