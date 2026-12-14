package dev.pocketcode.bridge

import dev.pocketcode.protocol.ProtocolJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Claude Desktop's list of Code sessions: one record per session (`local_<uuid>.json`) under its data folder, pointing
 * at the Claude Code transcript (`cliSessionId`). It lists only sessions it has a record for, so a session the phone
 * started never showed there. After a phone turn this adds a record when there's none, and keeps the ones it made
 * current (activity time, title), so the session and its messages show in Claude Desktop.
 *
 * ponytail: Windows only, where the folder is known (%LOCALAPPDATA%\Claude-Data\claude_*\claude-code-sessions). The
 * record format is Claude Desktop's own and undocumented: a minimal set of its fields, settings copied from its newest
 * record. Records it made are never rewritten here.
 */
class ClaudeDesktop(private val root: File? = defaultRoot()) {
    /** Transcript id -> its record, from a scan of every account folder. */
    private val records = ConcurrentHashMap<String, File>()

    /** Adds or refreshes the record for [cliId] after a turn from the phone; [transcript] is its .jsonl. */
    @Synchronized
    fun sync(cliId: String, cwd: String, transcript: File?) {
        val base = root?.takeIf { it.isDirectory } ?: return
        val now = System.currentTimeMillis()
        val title = transcript?.let(::titleOf)
        val existing = records[cliId]?.takeIf { it.isFile } ?: scan(base)[cliId]
        if (existing != null) {
            val r = ProtocolJson.parseToJsonElement(existing.readText()).jsonObject
            if (r["madeBy"] != JsonPrimitive(MARK)) return // Claude Desktop's own: it keeps that one up to date itself
            write(existing, JsonObject(r + mapOf(
                "lastActivityAt" to JsonPrimitive(now),
                "title" to JsonPrimitive(title ?: r.s("title") ?: "Session from phone"),
            )))
            return
        }
        val template = newest(base) ?: return // no record to copy the account folder and settings from
        val t = runCatching { ProtocolJson.parseToJsonElement(template.readText()).jsonObject }.getOrNull() ?: return
        val id = "local_" + UUID.randomUUID()
        val wt = worktree.matchEntire(cwd.replace('\\', '/').trimEnd('/'))
        val record = buildJsonObject {
            put("recordKind", "ccd")
            put("sessionId", id)
            put("cliSessionId", cliId)
            put("cwd", cwd)
            put("originCwd", wt?.groupValues?.get(1)?.replace('/', File.separatorChar) ?: cwd)
            wt?.let { put("worktreePath", cwd); put("worktreeName", it.groupValues[2]) }
            put("createdAt", now); put("lastActivityAt", now); put("lastFocusedAt", now)
            t.s("model")?.let { put("model", it) }
            t.s("effort")?.let { put("effort", it) }
            put("isArchived", false)
            put("title", title ?: "Session from phone")
            put("titleSource", "auto")
            t.s("permissionMode")?.let { put("permissionMode", it) }
            put("completedTurns", 1)
            put("madeBy", MARK)
        }
        val file = File(template.parentFile, "$id.json")
        write(file, record)
        records[cliId] = file
    }

    private fun scan(base: File): Map<String, File> {
        base.walkTopDown().maxDepth(3).filter { it.isFile && it.name.startsWith("local_") && it.name.endsWith(".json") && it !in records.values }.forEach { f ->
            runCatching { ProtocolJson.parseToJsonElement(f.readText()).jsonObject.s("cliSessionId") }.getOrNull()?.let { records[it] = f }
        }
        return records
    }

    /** The account folder in use is the one holding the most recently written record. */
    private fun newest(base: File) = base.walkTopDown().maxDepth(3)
        .filter { it.isFile && it.name.startsWith("local_") && it.name.endsWith(".json") }.maxByOrNull { it.lastModified() }

    /** Written beside it and moved into place, so Claude Desktop never reads half a record. */
    private fun write(f: File, o: JsonObject) {
        val tmp = File(f.parentFile, ".pocketcode-${UUID.randomUUID()}.tmp")
        tmp.writeText(o.toString())
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val MARK = "pocketcode"
        private val worktree = Regex("^(.*)/\\.claude/worktrees/([^/]+)$")

        fun defaultRoot(): File? {
            if (!System.getProperty("os.name").startsWith("Windows")) return null
            val local = System.getenv("LOCALAPPDATA") ?: return null
            return File(local, "Claude-Data").listFiles()?.firstOrNull { it.name.startsWith("claude_") }?.let { File(it, "claude-code-sessions") }
        }

        /** The latest title Claude Code gave the session, from the transcript's tail. */
        internal fun titleOf(transcript: File): String? = runCatching {
            val tail = java.io.RandomAccessFile(transcript, "r").use { r ->
                val from = maxOf(0L, r.length() - 262_144); r.seek(from); ByteArray((r.length() - from).toInt()).also(r::readFully)
            }.decodeToString()
            Regex("\"aiTitle\":\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(tail).lastOrNull()?.groupValues?.get(1)
                ?.let { ProtocolJson.parseToJsonElement("\"$it\"").let { e -> (e as JsonPrimitive).content } }
        }.getOrNull()

        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
