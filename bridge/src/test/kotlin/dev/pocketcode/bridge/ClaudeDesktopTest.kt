package dev.pocketcode.bridge

import dev.pocketcode.protocol.ProtocolJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ClaudeDesktopTest {
    @Test
    fun addsARecordOnceThenKeepsItCurrentAndLeavesDesktopsOwnAlone() {
        val root = Files.createTempDirectory("ccd").toFile()
        val account = File(root, "a/b").apply { mkdirs() }
        File(account, "local_own.json").writeText("""{"recordKind":"ccd","sessionId":"local_own","cliSessionId":"desk-1","model":"claude-opus-5-5","effort":"high","permissionMode":"auto","title":"Mine"}""")
        val t = File(root, "t.jsonl").apply { writeText("""{"type":"ai-title","aiTitle":"Fix \"login\" loop","sessionId":"phone-1"}""" + "\n") }
        val d = ClaudeDesktop(root)

        d.sync("phone-1", "D:\\projects\\Flow\\.claude\\worktrees\\calm-cat", t)
        d.sync("phone-1", "D:\\projects\\Flow\\.claude\\worktrees\\calm-cat", t) // a second turn: same record
        val made = account.listFiles()!!.filter { it.name.startsWith("local_") && it.name != "local_own.json" }
        assertEquals(1, made.size)
        val r = ProtocolJson.parseToJsonElement(made.single().readText()).jsonObject
        fun s(k: String) = r[k]!!.jsonPrimitive.content
        assertEquals("phone-1", s("cliSessionId"))
        assertEquals("Fix \"login\" loop", s("title"))
        assertEquals("D:\\projects\\Flow", s("originCwd").replace('/', '\\'))
        assertEquals("calm-cat", s("worktreeName"))
        assertEquals("claude-opus-5-5", s("model"))
        assertEquals("auto", s("permissionMode"))
        assertTrue(s("sessionId").startsWith("local_"))

        val before = File(account, "local_own.json").readText()
        d.sync("desk-1", "D:\\x", t)
        assertEquals(before, File(account, "local_own.json").readText())
        assertTrue(account.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
}
