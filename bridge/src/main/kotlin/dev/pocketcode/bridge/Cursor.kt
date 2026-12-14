package dev.pocketcode.bridge

import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.MessageFinal
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.SessionInfo
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import dev.pocketcode.protocol.toData
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.util.concurrent.ConcurrentHashMap

/**
 * The Cursor app's agent chats, read from its own database (User/globalStorage/state.vscdb), read-only: Cursor has
 * no program the bridge could drive its agent with, so these chats are listed and shown, and continued in Cursor.
 * The format is Cursor's own and undocumented: a chat's header in table composerHeaders, its messages ("bubbles") in
 * cursorDiskKV under bubbleId:<chat>:<bubble>, in the order composerConvHeaders:<chat>:<chunk> lists them.
 */
class Cursor(private val db: File = defaultDb()) {
    private val folders = ConcurrentHashMap<String, String>()

    fun owns(id: String) = folders.containsKey(id)

    fun sessions(): List<SessionInfo> = query { c ->
        c.createStatement().executeQuery("SELECT composerId, value FROM composerHeaders WHERE isSubagent = 0 AND COALESCE(isArchived, 0) = 0").use { r ->
            buildList { while (r.next()) add(r.getString(1) to r.getString(2)) }
        }
    }.mapNotNull { (id, v) -> session(id, json(v) ?: return@mapNotNull null) }

    /** A chat from its header, or null for drafts and chats nothing was asked in yet (Cursor names a chat then). */
    internal fun session(id: String, h: JsonObject): SessionInfo? {
        if (h.str("isDraft") == "true") return null
        val name = h.str("name")?.ifBlank { null } ?: return null
        val folder = h.obj("workspaceIdentifier")?.obj("uri")?.str("fsPath") ?: System.getProperty("user.home")
        folders[id] = folder
        val at = (h["lastUpdatedAt"] as? JsonPrimitive)?.longOrNull ?: (h["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0
        return SessionInfo(id, name, folder, at, AGENT)
    }

    fun history(id: String): List<Draft> {
        require(id.matches(Regex("[A-Za-z0-9_-]+"))) { "Not a Cursor chat" }
        val (order, bubbles) = query { c ->
            fun rows(prefix: String) = c.prepareStatement("SELECT key, value FROM cursorDiskKV WHERE substr(key, 1, ?) = ? ORDER BY key").use { s ->
                s.setInt(1, prefix.length); s.setString(2, prefix)
                s.executeQuery().use { r -> buildList { while (r.next()) add(r.getString(1) to r.getString(2)) } }
            }
            rows("composerConvHeaders:$id:") to rows("bubbleId:$id:")
        }
        val ids = order.flatMap { (_, v) -> (runCatching { ProtocolJson.parseToJsonElement(v) }.getOrNull() as? JsonArray).orEmpty() }
            .mapNotNull { (it as? JsonObject)?.str("bubbleId") }
        val byId = bubbles.associate { (k, v) -> k.removePrefix("bubbleId:$id:") to json(v) }
        return drafts(id, ids.mapNotNull { b -> byId[b]?.let { b to it } })
    }

    /** Bubbles in order as chat drafts: type 1 is the user, 2 the agent (text, thinking, a tool call). */
    internal fun drafts(sid: String, bubbles: List<Pair<String, JsonObject>>): List<Draft> {
        val out = mutableListOf<Draft>()
        var lastAgent: String? = null
        var model: String? = null
        fun close() { lastAgent?.let { out += Draft(sid, EventType.MESSAGE_FINAL, toData(MessageFinal(it, "assistant", model))) }; lastAgent = null }
        for ((bid, b) in bubbles) {
            fun delta(key: String, role: String, text: String, reasoning: Boolean = false) =
                Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta(bid, key, role, text, reasoning)))
            if (b.str("type") == "1") {
                close()
                b.str("text")?.takeIf { it.isNotBlank() }?.let { out += delta(bid, "user", it) }
                continue
            }
            lastAgent = bid
            b.obj("modelInfo")?.str("modelName")?.let { model = it }
            b.obj("thinking")?.str("text")?.takeIf { it.isNotBlank() }?.let { out += delta("$bid:think", "assistant", it, reasoning = true) }
            b.obj("toolFormerData")?.let { t ->
                val status = when (t.str("status")) { "error", "failed", "cancelled" -> ToolStatus.FAILED; "loading", "running" -> ToolStatus.RUNNING; else -> ToolStatus.DONE }
                // ponytail: input shown as Cursor stored it (its tool's JSON arguments), capped like other tools' output
                val input = (t.str("rawArgs") ?: t.str("params")).orEmpty().take(500)
                out += Draft(sid, EventType.TOOL_CALL, toData(ToolCall(bid, t.str("toolCallId") ?: "$bid:tool", t.str("name") ?: "tool", null, input, status, t.str("result")?.take(4_000))))
            }
            b.str("text")?.takeIf { it.isNotBlank() }?.let { out += delta("$bid:text", "assistant", it) }
        }
        close()
        return out + Draft(sid, EventType.SESSION_STATUS, toData(SessionStatus(false)))
    }

    private fun json(v: String?) = v?.let { runCatching { ProtocolJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    /** A copy of the database (and its write-ahead log), so reading never holds a lock in Cursor's way. */
    // ponytail: copied again whenever either file changes (a few MB); a read-only connection if that gets slow
    private val copy = Files.createTempDirectory("pocketcode-cursor").toFile().apply { deleteOnExit() }
    private var stamp = ""

    @Synchronized
    private fun <T> query(block: (java.sql.Connection) -> T): T {
        val wal = File(db.path + "-wal")
        val now = "${db.lastModified()}/${db.length()}/${wal.lastModified()}/${wal.length()}"
        if (now != stamp) {
            File(copy, "state.vscdb-wal").delete(); File(copy, "state.vscdb-shm").delete()
            Files.copy(db.toPath(), File(copy, "state.vscdb").toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (wal.isFile) Files.copy(wal.toPath(), File(copy, "state.vscdb-wal").toPath(), StandardCopyOption.REPLACE_EXISTING)
            stamp = now
        }
        return DriverManager.getConnection("jdbc:sqlite:" + File(copy, "state.vscdb").path).use(block)
    }

    companion object {
        const val AGENT = "cursor"
        const val READ_ONLY = "Cursor's agent runs only inside the Cursor app: continue this chat there."

        fun defaultDb(): File {
            val os = System.getProperty("os.name")
            val home = System.getProperty("user.home")
            val base = when {
                os.startsWith("Windows") -> System.getenv("APPDATA") ?: "$home/AppData/Roaming"
                os.startsWith("Mac") -> "$home/Library/Application Support"
                else -> System.getenv("XDG_CONFIG_HOME") ?: "$home/.config"
            }
            return File(base, "Cursor/User/globalStorage/state.vscdb")
        }

        fun installed() = defaultDb().isFile
    }
}

private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
