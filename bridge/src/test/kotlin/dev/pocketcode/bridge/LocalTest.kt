package dev.pocketcode.bridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalTest {
    private val repo = Files.createTempDirectory("pc-local").toFile()
    private fun git(vararg a: String) = ProcessBuilder(listOf("git", "-C", repo.path) + a).redirectErrorStream(true).start().waitFor()

    @Test
    fun changesFilesAndSearchStayInTheFolder() {
        git("init", "-q"); git("config", "user.email", "t@t"); git("config", "user.name", "t")
        File(repo, "a.txt").writeText("one\ntwo\n")
        git("add", "."); git("commit", "-qm", "first")
        File(repo, "a.txt").writeText("one\nTWO\nthree\n")
        File(repo, "src").mkdirs(); File(repo, "src/new.kt").writeText("fun hello() = 1\n")

        val diff = Local.diff(repo.path).associateBy { it.path }
        assertEquals(setOf("a.txt", "src/new.kt"), diff.keys)
        assertEquals(2 to 1, diff.getValue("a.txt").let { it.additions to it.deletions })
        assertTrue(diff.getValue("src/new.kt").diff.contains("+fun hello() = 1"))

        val list = Local.handle("file", mapOf("path" to "."), "", repo.path) as JsonArray
        assertTrue(list.any { (it as JsonObject)["path"]!!.jsonPrimitive.content == "src" })
        val text = Local.handle("file/content", mapOf("path" to "src/new.kt"), "", repo.path) as JsonObject
        assertEquals("fun hello() = 1\n", text["content"]!!.jsonPrimitive.content)
        assertEquals(1, (Local.handle("find", mapOf("pattern" to "hello"), "", repo.path) as JsonArray).size)
        assertEquals("src/new.kt", (Local.handle("find/file", mapOf("query" to "new"), "", repo.path) as JsonArray).single().jsonPrimitive.content)
        assertTrue(runCatching { Local.handle("file/content", mapOf("path" to "../../etc/passwd"), "", repo.path) }.isFailure)
        // Whole files for the viewer: only files, only inside the folder.
        assertEquals(File(repo, "src/new.kt").canonicalPath, Local.rawFile(repo, "src/new.kt")?.path)
        assertEquals(null, Local.rawFile(repo, "src"))
        assertEquals(null, Local.rawFile(repo, "../${repo.name}-x/secret"))
        assertEquals(null, Local.rawFile(repo, "../../etc/passwd"))

        // A worktree: its own folder and branch, then a commit there.
        val wt = Local.worktree(repo.path)
        assertTrue(File(wt, "a.txt").exists())
        File(wt, "c.txt").writeText("new\n")
        val r = Local.commit(wt, """{"message":"Add c","push":false}""")
        assertTrue(r["branch"]!!.jsonPrimitive.content.startsWith("claude/pocket-"))
        assertTrue(Local.diff(wt).isEmpty())
        assertTrue(runCatching { Local.commit(wt, """{"message":" "}""") }.isFailure)
    }

    @Test(timeout = 15_000)
    fun aFolderOutsideAnyRepositoryHasNoChangesAndDoesNotHang() {
        // git prints a long usage text there; unread, it used to stall git and the bridge with it.
        val plain = Files.createTempDirectory("pc-plain").toFile()
        assertTrue(Local.diff(plain.path).isEmpty())
    }

    @Test
    fun pushGoesToTheRemoteTheRepositoryReallyUses() {
        // Like a fork set up by hand: "origin" is a leftover, main tracks "mytube", and a worktree's new branch has no upstream.
        val bare = Files.createTempDirectory("pc-remote").toFile()
        ProcessBuilder("git", "init", "-q", "--bare", bare.path).start().waitFor()
        git("init", "-q", "-b", "main"); git("config", "user.email", "t@t"); git("config", "user.name", "t")
        git("commit", "-q", "--allow-empty", "-m", "start")
        git("remote", "add", "origin", File(repo, "no-such-remote").path)
        git("remote", "add", "mytube", bare.path)
        git("push", "-q", "-u", "mytube", "main")
        git("checkout", "-q", "-b", "claude/feature")
        File(repo, "x.txt").writeText("x\n")
        assertEquals("mytube", Local.remoteFor(repo.path))
        assertEquals(1, Local.status(repo.path)["uncommitted"]!!.jsonPrimitive.content.toInt())

        val r = Local.commit(repo.path, """{"message":"Add x","push":true}""")
        assertEquals("true", r["pushed"]!!.jsonPrimitive.content)
        assertEquals("mytube", r["remote"]!!.jsonPrimitive.content)
        val after = Local.status(repo.path)
        assertEquals(0, after["uncommitted"]!!.jsonPrimitive.content.toInt())
        assertEquals(0, after["ahead"]!!.jsonPrimitive.content.toInt())
        assertEquals("mytube/claude/feature", after["upstream"]!!.jsonPrimitive.content)
    }

    @Test
    fun aNewBinaryFileIsMarkedNotListedAsLines() {
        git("init", "-q", "-b", "main"); git("config", "user.email", "t@t"); git("config", "user.name", "t")
        git("commit", "-q", "--allow-empty", "-m", "start")
        File(repo, "font.ttf").writeBytes(byteArrayOf(0, 1, 0, 10, 0, 65, 10))
        File(repo, "note.txt").writeText("one\ntwo\n")
        val d = Local.diff(repo.path).associateBy { it.path }
        assertTrue(d.getValue("font.ttf").diff.contains("Binary files"))
        assertEquals(0 to 0, d.getValue("font.ttf").let { it.additions to it.deletions })
        assertEquals(2, d.getValue("note.txt").additions)
    }

    @Test
    fun pushErrorsSayWhatToDo() {
        assertTrue(Local.explainPush("git@github.com: Permission denied (publickey).\nfatal: Could not read from remote repository.", "mytube").contains("SSH key"))
        assertTrue(Local.explainPush("ERROR: Repository not found.", "origin").contains("doesn't exist"))
    }

    @Test
    fun editsBecomeDiffs() {
        val p = Local.patch("a\nb\nc\nd\ne\n", "a\nb\nC\nC2\nd\ne\n")!!
        assertEquals(listOf("@@ -1,5 +1,6 @@", " a", " b", "-c", "+C", "+C2", " d", " e"), p.trimEnd().lines())
        assertEquals(null, Local.patch("same", "same"))
        val w = Local.patchOf("Write", kotlinx.serialization.json.Json.parseToJsonElement("""{"file_path":"x","content":"one\ntwo"}""") as kotlinx.serialization.json.JsonObject)!!
        assertEquals(listOf("--- /dev/null", "+++ b/x", "@@ -1,0 +1,2 @@", "+one", "+two"), w.trimEnd().lines())
    }

    @Test
    fun commitMessageFallsBackToTheFileNames() {
        val repo = kotlin.io.path.createTempDirectory("msg").toFile()
        fun git(vararg a: String) = ProcessBuilder(listOf("git", "-C", repo.path) + a).start().waitFor()
        git("init", "-q"); git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "start")
        File(repo, "a.kt").writeText("x")
        // No Claude CLI under this name: the plain message.
        assertEquals("Update a.kt", Local.commitMessage(repo.path, claude = "no-such-claude-cli"))
    }
}
