package dev.pocketcode.bridge

import dev.pocketcode.protocol.FileDiff
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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

    /**
     * A new worktree of [folder]'s repository, Claude Code style: `.claude/worktrees/<name>` on a new branch
     * `claude/<name>` from the current commit. Returns its folder.
     */
    fun worktree(folder: String): String {
        val root = git(File(folder), listOf("rev-parse", "--show-toplevel"))?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("$folder isn't in a git repository, so it can't have a worktree")
        val name = "pocket-" + java.lang.Long.toString(System.currentTimeMillis() % 2_176_782_336L, 36)
        val path = File(root, ".claude/worktrees/$name")
        // stderr is what explains a refusal (no commits yet, branch exists): keep it for the error.
        val p = ProcessBuilder("git", "-C", root, "worktree", "add", "-b", "claude/$name", path.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0) { "Couldn't make a worktree: ${out.trim().lines().lastOrNull().orEmpty()}" }
        return path.canonicalPath
    }

    /**
     * Commits everything changed in [folder] with the message in [body] (`{"message", "push"}`); pushes the branch
     * when asked (setting its upstream the first time). Returns what happened, for the phone to show.
     */
    /**
     * A commit message for the folder's uncommitted changes, written by Claude (`claude -p`, Haiku, no tools, nothing
     * saved) from the diff, as Claude Desktop offers. Without the CLI, or if it fails: "Update a.kt, b.kt".
     */
    fun commitMessage(folder: String, claude: String = "claude"): String {
        fun git(vararg args: String) = ProcessBuilder(listOf("git", "-C", folder) + args).redirectErrorStream(true).start()
            .let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor(60, TimeUnit.SECONDS) } }
        val files = git("status", "--porcelain").lines().filter { it.length > 3 }.map { it.substring(3).trim().trim('"').substringAfterLast(" -> ") }
        val names = files.map { it.substringAfterLast('/') }.distinct()
        val plain = when {
            names.isEmpty() -> "Update files"
            names.size <= 3 -> "Update " + names.joinToString(", ")
            else -> "Update ${names.take(2).joinToString(", ")} and ${names.size - 2} more"
        }
        // Every file is named (the stat), and each file's change is cut to a short excerpt: a message that covers the
        // whole change, from a prompt small enough to answer in seconds. ponytail: 2 KB a file, 16 KB in all.
        val stat = git("diff", "HEAD", "--stat=120")
        val excerpts = git("diff", "HEAD", "-U1").split(Regex("(?m)^(?=diff --git )")).filter { it.isNotBlank() }
            .joinToString("") { it.take(2_000) + if (it.length > 2_000) "\n[…]\n" else "" }.take(16_000)
        val added = git("ls-files", "--others", "--exclude-standard").lines().filter { it.isNotBlank() }
        val prompt = buildString {
            append("Write a git commit message that sums up ALL of these changes, not just the first file.\n")
            append("First line: imperative mood, under 72 characters, naming the main change. If the change does several ")
            append("unrelated things, add a blank line and up to 4 short \"- \" bullet lines. Reply with the message only.\n\n")
            append("Files changed:\n").append(stat)
            if (added.isNotEmpty()) append("\nNew files: ").append(added.take(30).joinToString(", "))
            append("\n\nExcerpts of the diff:\n").append(excerpts)
        }
        // Nothing uncommitted: nothing for Claude to describe (asked anyway, it answers the prompt, not the change).
        if (files.isEmpty()) return ""
        return runCatching {
            // No MCP servers or skills to load: this is one plain question, so it starts fast.
            val p = ProcessBuilder(claude, "-p", "--model", "haiku", "--no-session-persistence", "--tools", "", "--strict-mcp-config", "--disable-slash-commands")
                .directory(File(folder)).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            p.outputStream.bufferedWriter().use { it.write(prompt) }
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor(90, TimeUnit.SECONDS) && p.exitValue() == 0)
            out.trim().removePrefix("```").removeSuffix("```").trim().trim('"', '\'').lines().map { it.trimEnd() }
                .dropWhile { it.isBlank() }.joinToString("\n").take(600).ifBlank { null }!!
                // A reply to the prompt ("I don't see the diff… could you paste it?") isn't a commit message.
                .also { m -> val first = m.lines().first(); check(!first.endsWith("?") && !Regex("^(I |I'm |Sorry|Could you|Please|Here)", RegexOption.IGNORE_CASE).containsMatchIn(first)) }
        }.getOrDefault(plain)
    }

    fun commit(folder: String, body: String): JsonObject {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(body) as JsonObject
        val message = (o["message"] as? JsonPrimitive)?.content?.trim().orEmpty()
        require(message.isNotEmpty()) { "Write a commit message" }
        val push = (o["push"] as? JsonPrimitive)?.content == "true"
        val root = File(folder)
        fun run(vararg args: String): String {
            val p = ProcessBuilder(listOf("git", "-C", root.path) + args).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            check(p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0) { out.lines().lastOrNull { it.isNotBlank() } ?: "git ${args.first()} failed" }
            return out
        }
        run("add", "-A")
        run("commit", "-m", message)
        val hash = run("rev-parse", "--short", "HEAD")
        val branch = run("rev-parse", "--abbrev-ref", "HEAD")
        val pushed = if (push) runCatching { run("push", "-u", "origin", "HEAD") }.exceptionOrNull()?.message else null
        return buildJsonObject {
            put("commit", hash); put("branch", branch); put("pushed", push && pushed == null)
            pushed?.let { put("pushError", it) }
        }
    }

    /**
     * An edit of [old] to [new] as one unified-diff hunk: the lines that differ, with up to 3 unchanged lines around
     * them. ponytail: trims the common start and end instead of a full line diff; a change in two far-apart places
     * shows as one block, which is fine for one edit's snippet.
     */
    fun patch(old: String, new: String): String? {
        val a = if (old.isEmpty()) emptyList() else old.trimEnd('\n').lines()
        val b = if (new.isEmpty()) emptyList() else new.trimEnd('\n').lines()
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var end = 0
        while (end < a.size - start && end < b.size - start && a[a.size - 1 - end] == b[b.size - 1 - end]) end++
        if (start == a.size && start == b.size) return null
        val from = maxOf(0, start - 3)
        val to = minOf(3, end)
        val out = StringBuilder()
        out.append("@@ -${from + 1},${a.size - end + to - from} +${from + 1},${b.size - end + to - from} @@\n")
        for (i in from until start) out.append(' ').append(a[i]).append('\n')
        for (i in start until a.size - end) out.append('-').append(a[i]).append('\n')
        for (i in start until b.size - end) out.append('+').append(b[i]).append('\n')
        for (i in a.size - end until a.size - end + to) out.append(' ').append(a[i]).append('\n')
        return out.toString()
    }

    /** A diff's file lines: which file, and "/dev/null" before when the edit created it. */
    fun header(path: String?, created: Boolean) = if (path == null) "" else "--- ${if (created) "/dev/null" else "a/$path"}\n+++ b/$path\n"

    /** A Claude Code edit tool's input as a diff: Edit (old/new), MultiEdit (several), Write (the whole new file). */
    fun patchOf(tool: String, input: JsonObject?): String? {
        input ?: return null
        fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val path = s(input, "file_path") ?: s(input, "filePath") ?: s(input, "path")
        return when (tool) {
            "Edit" -> patch(s(input, "old_string") ?: return null, s(input, "new_string") ?: return null)?.let { header(path, false) + it }
            "MultiEdit" -> (input["edits"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { e ->
                (e as? JsonObject)?.let { patch(s(it, "old_string").orEmpty(), s(it, "new_string").orEmpty()) }
            }?.joinToString("")?.ifEmpty { null }?.let { header(path, false) + it }
            "Write" -> patch("", s(input, "content") ?: return null)?.let { header(path, true) + it }
            else -> null
        }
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
