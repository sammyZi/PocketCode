package dev.pocketcode.bridge

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Terminals on this computer for bridges without OpenCode, with OpenCode's `/pty` API so the phone's terminal works
 * the same: list, create, resize, close, and a socket per terminal (keystrokes in, output out). The last output is
 * kept so a terminal reopened on the phone redraws.
 */
object Terminals {
    private class Term(val id: String, val cwd: String, val command: String, val process: PtyProcess) {
        val listeners = CopyOnWriteArrayList<Channel<ByteArray>>()
        private val tail = java.io.ByteArrayOutputStream()
        fun keep(b: ByteArray) = synchronized(tail) {
            tail.write(b)
            if (tail.size() > 200_000) { val a = tail.toByteArray(); tail.reset(); tail.write(a, a.size - 100_000, 100_000) }
        }
        fun history() = synchronized(tail) { tail.toByteArray() }
    }
    private val terms = ConcurrentHashMap<String, Term>()
    private var next = 0

    private fun json(t: Term) = buildJsonObject {
        put("id", t.id); put("title", "Terminal ${t.id.removePrefix("pty")}"); put("command", t.command); put("cwd", t.cwd)
        put("status", if (t.process.isAlive) "running" else "exited")
    }

    /** `pty`, `pty/{id}` with GET, POST, PUT (`{size: {cols, rows}}`) or DELETE. Null: not a terminal route. */
    fun handle(path: String, method: String, body: String, folder: String): JsonElement? {
        val id = path.removePrefix("pty").removePrefix("/").ifEmpty { null }
        if (path.startsWith("pty") && id != null && DesktopConsoles.owns(id)) return DesktopConsoles.handle(id, method, body)
        return when {
            !path.startsWith("pty") -> null
            id == null && method == "GET" -> buildJsonArray {
                terms.values.sortedBy { it.id }.forEach { add(json(it)) }
                DesktopConsoles.list().forEach { add(it) }
            }
            id == null && method == "POST" -> json(start(folder))
            method == "PUT" -> {
                val t = terms[id] ?: error("No terminal $id")
                (kotlinx.serialization.json.Json.parseToJsonElement(body) as? JsonObject)?.get("size")?.jsonObject?.let { s ->
                    val cols = (s["cols"] as? JsonPrimitive)?.content?.toIntOrNull(); val rows = (s["rows"] as? JsonPrimitive)?.content?.toIntOrNull()
                    if (cols != null && rows != null && cols > 0 && rows > 0) runCatching { t.process.winSize = WinSize(cols, rows) }
                }
                json(t)
            }
            method == "DELETE" -> { terms.remove(id)?.process?.destroyForcibly(); JsonPrimitive(true) }
            method == "GET" -> json(terms[id] ?: error("No terminal $id"))
            else -> null
        }
    }

    private fun start(folder: String): Term {
        val windows = System.getProperty("os.name").startsWith("Windows")
        val command = if (windows) arrayOf("powershell.exe", "-NoLogo") else arrayOf(System.getenv("SHELL") ?: "/bin/bash", "-l")
        val env = HashMap(System.getenv()).apply { put("TERM", "xterm-256color") }
        val process = PtyProcessBuilder(command).setDirectory(File(folder).canonicalPath).setEnvironment(env)
            .setInitialColumns(100).setInitialRows(30).setConsole(false)
            // ConPTY, not winpty: winpty repaints the whole screen on each key (flicker on the phone) and mangles input.
            .setUseWinConPty(true).start()
        val t = Term("pty${++next}", folder, command.first(), process)
        terms[t.id] = t
        Thread({
            val buf = ByteArray(8192)
            runCatching {
                while (true) {
                    val n = process.inputStream.read(buf)
                    if (n < 0) break
                    val b = buf.copyOf(n)
                    t.keep(b)
                    t.listeners.forEach { it.trySend(b) }
                }
            }
            t.listeners.forEach { it.close() }
        }, "terminal-${t.id}").apply { isDaemon = true }.start()
        return t
    }

    /** The phone's socket for terminal [id]: what's on screen so far, then live output; its frames are keystrokes. */
    suspend fun connect(id: String, phone: DefaultWebSocketSession): Unit = coroutineScope {
        if (DesktopConsoles.owns(id)) return@coroutineScope DesktopConsoles.connect(id, phone)
        val t = terms[id] ?: return@coroutineScope
        val out = Channel<ByteArray>(Channel.UNLIMITED)
        t.listeners += out
        try {
            phone.outgoing.send(Frame.Binary(true, t.history()))
            val down = launch { for (b in out) phone.outgoing.send(Frame.Binary(true, b)) }
            for (f in phone.incoming) {
                val bytes = when (f) { is Frame.Text, is Frame.Binary -> f.readBytes(); else -> continue }
                runCatching { t.process.outputStream.write(bytes); t.process.outputStream.flush() }
            }
            down.cancel()
        } finally {
            t.listeners -= out
        }
    }

    fun closeAll() = terms.values.forEach { it.process.destroyForcibly() }
}
