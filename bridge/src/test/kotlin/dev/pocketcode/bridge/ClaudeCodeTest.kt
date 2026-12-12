package dev.pocketcode.bridge

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.Decision
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Runs [ClaudeCode] against fake-acp.js, a Node stand-in for the adapter (Node is what the real one runs on). */
class ClaudeCodeTest {
    private val drafts = CopyOnWriteArrayList<Draft>()
    private val script = File(javaClass.getResource("/fake-acp.js")!!.toURI()).path
    private val cc = ClaudeCode(listOf("node", script), File.createTempFile("claude", ".log")) { drafts += it }

    private suspend fun until(what: String, check: () -> Boolean) = withTimeout(10_000) { while (!check()) delay(20) }.also { println("ok: $what") }

    @Test
    fun listsLoadsPromptsAndAsks() = runBlocking {
        val s = cc.sessions().single()
        assertEquals("Fix tests", s.title)
        assertEquals("claude", s.agent)
        assertTrue(cc.owns("s1"))

        // History replays into the transcript, not to phones.
        val history = cc.history("s1").filter { it.type == EventType.MESSAGE_DELTA }.map { ProtocolJson.decodeFromJsonElement(MessageDelta.serializer(), it.data) }
        assertEquals(listOf("user" to "earlier question", "assistant" to "earlier answer"), history.map { it.role to it.text })
        assertTrue(drafts.isEmpty())
        assertEquals(listOf("haiku"), cc.models().map { it.modelId })
        fun mode(d: Draft?) = d?.data?.get("properties")?.let { (it as kotlinx.serialization.json.JsonObject)["modeId"].toString().trim('"') }
        assertEquals("auto", mode(cc.history("s1").lastOrNull { it.data["type"].toString() == "\"claude.mode\"" }))
        cc.setMode("s1", "default")
        assertEquals("default", mode(drafts.lastOrNull { it.data["type"].toString() == "\"claude.mode\"" }))
        drafts.clear()

        cc.prompt("s1", "list files", null, emptyList())
        until("approval asked") { drafts.any { it.type == EventType.APPROVAL_REQUESTED } }
        val ask = ProtocolJson.decodeFromJsonElement(ApprovalRequested.serializer(), drafts.first { it.type == EventType.APPROVAL_REQUESTED }.data)
        assertEquals("bash", ask.kind)
        assertEquals("ls", ask.detail)
        assertTrue(cc.reply(ask.approvalId, Decision.ONCE))
        until("turn ended") { drafts.count { it.type == EventType.SESSION_STATUS } == 2 }

        val tool = drafts.filter { it.type == EventType.TOOL_CALL }.map { ProtocolJson.decodeFromJsonElement(ToolCall.serializer(), it.data) }.last()
        assertEquals(ToolStatus.DONE, tool.status)
        assertEquals("a.txt", tool.output)
        val texts = drafts.filter { it.type == EventType.MESSAGE_DELTA }.map { ProtocolJson.decodeFromJsonElement(MessageDelta.serializer(), it.data) }
        assertEquals(listOf("list files", "Need to list files", "Found a.txt"), texts.map { it.text })
        assertTrue(texts[1].reasoning)
        assertTrue(drafts.any { it.type == EventType.APPROVAL_RESOLVED })
        assertTrue(drafts.any { it.type == EventType.MESSAGE_FINAL })
    }
}

/** The real adapter through npx, listing this computer's Claude Code sessions and models (no model call). Run with CLAUDE_E2E=1. */
class ClaudeCodeLiveTest {
    @Test
    fun realAdapterListsSessionsAndModels() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("CLAUDE_E2E") == "1")
        val cc = ClaudeCode(ClaudeCode.defaultCommand(), File.createTempFile("claude", ".log")) { }
        val sessions = withTimeout(180_000) { cc.sessions() }
        println("sessions: ${sessions.size}, newest: ${sessions.maxByOrNull { it.updatedAt }?.title}")
        val models = withTimeout(60_000) { cc.models() }
        println("models: ${models.joinToString { it.name }}")
        assertTrue(sessions.isNotEmpty() && models.isNotEmpty())
    }

    /** One Haiku turn that must ask before writing a file; the approval goes back as the phone's would. Run with CLAUDE_E2E=prompt. */
    @Test
    fun realPromptAsksAndWrites() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("CLAUDE_E2E") == "prompt")
        val dir = File(System.getenv("CLAUDE_E2E_DIR")).apply { mkdirs() }
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(ClaudeCode.defaultCommand(), File.createTempFile("claude", ".log")) { drafts += it }
        val s = withTimeout(180_000) { cc.create(dir.path, "PocketCode bridge test") }
        cc.prompt(s.id, "Create a file named a.txt containing the word hi. Use the Write tool. Then say done.", dev.pocketcode.protocol.ModelRef("claude", "haiku"), emptyList())
        withTimeout(180_000) {
            while (drafts.count { it.type == EventType.SESSION_STATUS } < 2) {
                drafts.firstOrNull { it.type == EventType.APPROVAL_REQUESTED }?.let { d ->
                    val a = ProtocolJson.decodeFromJsonElement(ApprovalRequested.serializer(), d.data)
                    if (cc.reply(a.approvalId, Decision.ONCE)) println("approved: ${a.title} · ${a.kind} · ${a.detail}")
                }
                delay(100)
            }
        }
        drafts.forEach { println("${it.type}: ${it.data.toString().take(160)}") }
        assertEquals("hi", File(dir, "a.txt").readText().trim())
        assertTrue(cc.history(s.id).isNotEmpty())
    }
}
