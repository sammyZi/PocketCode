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

        // A worktree: its own folder and branch, then a commit there.
        val wt = Local.worktree(repo.path)
        assertTrue(File(wt, "a.txt").exists())
        File(wt, "c.txt").writeText("new\n")
        val r = Local.commit(wt, """{"message":"Add c","push":false}""")
        assertTrue(r["branch"]!!.jsonPrimitive.content.startsWith("claude/pocket-"))
        assertTrue(Local.diff(wt).isEmpty())
        assertTrue(runCatching { Local.commit(wt, """{"message":" "}""") }.isFailure)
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
