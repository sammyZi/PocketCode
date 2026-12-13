package dev.pocketcode.bridge

import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Terminals already open on this computer (Claude Desktop's terminal tabs, Windows Terminal, console windows), shown
 * on the phone next to its own. Windows only: a helper (console-mirror.ps1) attaches to the shell's console, reads
 * its screen and types into it. ponytail: the screen is text only (no colours) and redrawn from snapshots, which is
 * what the console API gives without hooking the shell.
 */
object DesktopConsoles {
    private const val PREFIX = "desk"
    private val windows = System.getProperty("os.name").startsWith("Windows")
    /** The phone's terminal size per desktop terminal: the screen is cut to fit it. */
    private val sizes = ConcurrentHashMap<String, Pair<Int, Int>>()
    private val shells = setOf("powershell.exe", "pwsh.exe", "cmd.exe", "bash.exe", "wsl.exe", "nu.exe")
    private val hosts = mapOf(
        "claude.exe" to "Claude Desktop", "windowsterminal.exe" to "Windows Terminal", "explorer.exe" to "Console",
        "code.exe" to "VS Code", "cursor.exe" to "Cursor",
    )

    fun owns(id: String) = id.startsWith(PREFIX)

    private data class Shell(val pid: Long, val name: String, val host: String, val started: String)

    /** Interactive shells whose parent is a terminal app; scripts (`-Command` without `-NoExit`, `/c`) are left out. */
    private fun shells(): List<Shell> {
        if (!windows) return emptyList()
        val p = ProcessBuilder(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            "Get-CimInstance Win32_Process | Select-Object ProcessId,ParentProcessId,Name,CommandLine,@{n='Start';e={\$_.CreationDate.ToString('HH:mm')}} | ConvertTo-Json -Compress",
        ).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        p.waitFor()
        val all = runCatching { Json.parseToJsonElement(out.substring(out.indexOf('['))).jsonArray.map { it.jsonObject } }.getOrNull() ?: return emptyList()
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.content?.toLongOrNull()
        val byPid = all.associateBy { it.l("ProcessId") }
        return all.mapNotNull { o ->
            val name = o.s("Name")?.lowercase() ?: return@mapNotNull null
            if (name !in shells) return@mapNotNull null
            val host = hosts[byPid[o.l("ParentProcessId")]?.s("Name")?.lowercase()] ?: return@mapNotNull null
            val cmd = " " + o.s("CommandLine").orEmpty().lowercase() + " "
            val script = listOf(" /c ", " -c ", " -command ", " -encodedcommand ", " -file ", " -noninteractive").any { it in cmd }
            if (script && " -noexit " !in cmd) return@mapNotNull null
            Shell(o.l("ProcessId")!!, name.removeSuffix(".exe"), host, o.s("Start").orEmpty())
        }
    }

    fun list(): List<JsonObject> = runCatching { shells() }.getOrDefault(emptyList()).map { s ->
        buildJsonObject {
            put("id", "$PREFIX${s.pid}"); put("title", "${s.host}: ${s.name} (${s.started})"); put("command", s.name); put("cwd", "")
            put("status", "running"); put("desktop", true)
        }
    }

    fun handle(id: String, method: String, body: String): JsonElement = when (method) {
        "PUT" -> {
            (Json.parseToJsonElement(body) as? JsonObject)?.get("size")?.jsonObject?.let { s ->
                val cols = s["cols"]?.jsonPrimitive?.intOrNull; val rows = s["rows"]?.jsonPrimitive?.intOrNull
                if (cols != null && rows != null && cols > 0 && rows > 0) sizes[id] = cols to rows
            }
            JsonPrimitive(true)
        }
        // The terminal is the user's own: the phone leaves it open.
        "DELETE" -> JsonPrimitive(true)
        else -> list().firstOrNull { it["id"]?.jsonPrimitive?.content == id } ?: error("That terminal is closed")
    }

    private val helper by lazy {
        File.createTempFile("pocketcode-console-mirror", ".ps1").apply {
            deleteOnExit()
            writeBytes(DesktopConsoles::class.java.getResourceAsStream("/console-mirror.ps1")!!.readBytes())
        }
    }

    /** The console's screen, cut to the phone's size and anchored on the cursor's line, as terminal output. */
    internal fun render(snap: JsonObject, cols: Int, rows: Int): String {
        val lines = snap["lines"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val x = snap["x"]?.jsonPrimitive?.int ?: 0
        val y = snap["y"]?.jsonPrimitive?.int ?: 0
        val top = maxOf(0, y - rows + 1)
        val sb = StringBuilder("\u001b[?25l\u001b[H")
        for (r in 0 until rows) {
            sb.append(lines.getOrNull(top + r).orEmpty().take(cols)).append("\u001b[K")
            if (r < rows - 1) sb.append("\r\n")
        }
        return sb.append("\u001b[${y - top + 1};${minOf(x, cols - 1) + 1}H\u001b[?25h").toString()
    }

    suspend fun connect(id: String, phone: DefaultWebSocketSession) = coroutineScope {
        val pid = id.removePrefix(PREFIX)
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", helper.path, "-TargetPid", pid).start()
        val stdin = p.outputStream.bufferedWriter()
        val screens = Channel<JsonObject>(Channel.CONFLATED)
        val reader = launch(Dispatchers.IO) {
            p.inputStream.bufferedReader().forEachLine { l -> runCatching { Json.parseToJsonElement(l).jsonObject }.getOrNull()?.let { screens.trySend(it) } }
            screens.close()
        }
        val down = launch {
            phone.outgoing.send(Frame.Binary(true, "\u001b[2J".toByteArray()))
            var lastSize: Pair<Int, Int>? = null
            for (s in screens) {
                if (s["error"] != null || s["closed"] != null) {
                    phone.outgoing.send(Frame.Binary(true, "\r\n[${s["error"]?.jsonPrimitive?.content ?: "The terminal closed"}]\r\n".toByteArray()))
                    break
                }
                val size = sizes[id] ?: (100 to 30)
                if (size != lastSize) { phone.outgoing.send(Frame.Binary(true, "\u001b[2J".toByteArray())); lastSize = size }
                phone.outgoing.send(Frame.Binary(true, render(s, size.first, size.second).toByteArray()))
            }
        }
        try {
            for (f in phone.incoming) {
                val bytes = when (f) { is Frame.Text, is Frame.Binary -> f.readBytes(); else -> continue }
                runCatching { stdin.write(Base64.getEncoder().encodeToString(bytes)); stdin.newLine(); stdin.flush() }
            }
        } finally {
            down.cancel(); reader.cancel(); p.destroy()
        }
    }
}
