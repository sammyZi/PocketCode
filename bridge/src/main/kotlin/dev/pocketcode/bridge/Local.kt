package dev.pocketcode.bridge

import dev.pocketcode.protocol.FileDiff
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The file and git routes the phone's Files and Changes screens use, answered from this computer's disk and git when
 * no OpenCode is behind the bridge (Claude Code sessions). Same shapes as OpenCode 1.x, so the app needs no second path.
 * Everything stays inside the folder the request names.
 */
object Local {
    private val skip = setOf(".git", "node_modules", "build", ".gradle", "dist", "target", ".idea", ".next", "__pycache__")

    /** Answers [route] (an OpenCode path without the query) or returns null when it isn't one of these. */
    fun handle(route: String, query: Map<String, String>, body: String, folder: String): JsonElement? {
        val root = File(folder).canonicalFile
        fun inside(path: String?): File {
            val f = File(root, path.orEmpty().ifEmpty { "." }).canonicalFile
            require(f.path == root.path || f.path.startsWith(root.path + File.separator)) { "Outside the project folder" }
            return f
        }
        fun rel(f: File) = f.relativeTo(root).path.replace('\\', '/')
        return when {
            route == "file" -> JsonArray(inside(query["path"]).listFiles().orEmpty().sortedBy { it.name.lowercase() }.map { f ->
                buildJsonObject { put("name", f.name); put("path", rel(f)); put("type", if (f.isDirectory) "directory" else "file"); put("ignored", f.name in skip) }
            })
            route == "file/content" -> buildJsonObject {
                val f = inside(query["path"])
                // ponytail: text up to 1 MB; binary files show as a note, not their bytes
                val bytes = f.readBytes()
                put("type", "text")
                put("content", if (bytes.size > 1_000_000) "(${bytes.size / 1024} KB, too big to show)" else if (bytes.take(8000).any { it == 0.toByte() }) "(binary file)" else String(bytes, Charsets.UTF_8))
            }
            route == "file/status" -> JsonArray(numstat(root).map { (path, n) ->
                buildJsonObject { put("path", path); put("added", n.first); put("removed", n.second); put("status", "modified") }
            })
            route == "find/file" -> {
                val q = query["query"].orEmpty().lowercase()
                JsonArray(walk(root).filter { q.isEmpty() || it.name.lowercase().contains(q) }.take(query["limit"]?.toIntOrNull() ?: 100).map { JsonPrimitive(rel(it)) }.toList())
            }
            route == "find" -> {
                val pattern = runCatching { Regex(query["pattern"].orEmpty(), RegexOption.IGNORE_CASE) }.getOrElse { Regex(Regex.escape(query["pattern"].orEmpty()), RegexOption.IGNORE_CASE) }
                // ponytail: a plain walk with a 200-hit cap and 1 MB files; ripgrep if projects get big
                val hits = walk(root).filter { it.length() < 1_000_000 }.flatMap { f ->
                    runCatching { f.readLines() }.getOrDefault(emptyList()).withIndex().filter { pattern.containsMatchIn(it.value) }.map { (i, line) ->
                        buildJsonObject {
                            putJsonObject("path") { put("text", rel(f)) }
                            put("line_number", i + 1)
                            putJsonObject("lines") { put("text", line.take(300)) }
                        }
                    }
                }.take(200).toList()
                JsonArray(hits)
            }
            route == "vcs/diff" || (route.startsWith("session/") && route.endsWith("/diff")) ->
                JsonArray(diff(root.path).map { buildJsonObject { put("file", it.path); put("patch", it.diff); put("additions", it.additions); put("deletions", it.deletions) } })
            route == "vcs/apply" -> {
                val patch = (kotlinx.serialization.json.Json.parseToJsonElement(body) as? JsonObject)?.get("patch")?.let { (it as JsonPrimitive).content }.orEmpty()
                val ok = git(root, listOf("apply", "--whitespace=nowarn", "-"), patch) != null
                buildJsonObject { put("applied", ok) }
            }
            // Asked for by the chat screen for OpenCode features: none here.
            // (Not question or todo: those 404 so the app keeps the ones from history.)
            route in setOf("find/symbol", "command", "agent") -> buildJsonArray { }
            else -> null
        }
    }

    /** Uncommitted changes in [folder]'s git repository (tracked edits and new files), one entry per file. */
    fun diff(folder: String): List<FileDiff> {
        val root = File(folder)
        val tracked = git(root, listOf("diff", "HEAD", "--no-color", "--no-ext-diff")) ?: git(root, listOf("diff", "--no-color", "--no-ext-diff")) ?: return emptyList()
        val counts = numstat(root)
        val files = Regex("(?m)^diff --git ").split(tracked).filter { it.isNotBlank() }.map { chunk ->
            val path = chunk.lineSequence().first().substringAfter(" b/").trim()
            val n = counts[path] ?: (0 to 0)
            FileDiff(path, "diff --git $chunk", n.first, n.second)
        }
        val untracked = git(root, listOf("ls-files", "--others", "--exclude-standard")).orEmpty().lines().filter { it.isNotBlank() }.take(100).map { path ->
            val lines = runCatching { File(root, path).takeIf { it.length() < 300_000 }?.readLines() }.getOrNull().orEmpty()
            FileDiff(path, "--- /dev/null\n+++ b/$path\n@@ -0,0 +1,${lines.size} @@\n" + lines.joinToString("\n") { "+$it" }, lines.size, 0)
        }
        return files + untracked
    }

    private fun numstat(root: File): Map<String, Pair<Int, Int>> =
        (git(root, listOf("diff", "HEAD", "--numstat")) ?: git(root, listOf("diff", "--numstat"))).orEmpty().lines().mapNotNull { l ->
            val p = l.split('\t'); if (p.size < 3) null else p[2] to ((p[0].toIntOrNull() ?: 0) to (p[1].toIntOrNull() ?: 0))
        }.toMap()

    private fun walk(root: File): Sequence<File> = root.walkTopDown().onEnter { it == root || it.name !in skip }.filter { it.isFile }

    /** Runs git in [dir]; null when it fails (not a repository, no commits yet, git missing). */
    private fun git(dir: File, args: List<String>, input: String? = null): String? = runCatching {
        val p = ProcessBuilder(listOf("git", "-C", dir.path) + args).redirectErrorStream(false).start()
        if (input != null) p.outputStream.bufferedWriter().use { it.write(input) } else p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText()
        p.errorStream.close()
        if (!p.waitFor(20, TimeUnit.SECONDS) || p.exitValue() != 0) null else out
    }.getOrNull()
}
