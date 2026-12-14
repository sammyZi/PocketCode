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
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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

/** Claude's AskUserQuestion arrives as a question card and the phone's pick goes back as the form's answer. */
class AskTest {
    @Test
    fun questionCardRoundTrip() = runBlocking {
        val node = listOf("node", File(javaClass.getResource("/fake-acp.js")!!.toURI()).path)
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(node, File.createTempFile("claude", ".log")) { drafts += it }
        cc.sessions()
        cc.prompt("s1", "ask me", null, emptyList())
        withTimeout(10_000) { while (drafts.none { it.data["type"].toString() == "\"question.asked\"" }) delay(50) }
        val q = drafts.first { it.data["type"].toString() == "\"question.asked\"" }.data["properties"]!!.jsonObject
        val first = q["questions"]!!.jsonArray.single().jsonObject
        assertEquals("Which database?", first["question"]!!.jsonPrimitive.content)
        assertEquals(listOf("Postgres", "SQLite"), first["options"]!!.jsonArray.map { it.jsonObject["label"]!!.jsonPrimitive.content })
        cc.answerForm(q["id"]!!.jsonPrimitive.content, listOf(listOf("SQLite")))
        withTimeout(10_000) { while (drafts.none { it.type == EventType.MESSAGE_DELTA && it.data["text"].toString().contains("Got") }) delay(50) }
        val got = drafts.last { it.type == EventType.MESSAGE_DELTA && it.data["text"].toString().contains("Got") }.data["text"]!!.jsonPrimitive.content
        assertEquals("""Got {"action":"accept","content":{"question_0":"SQLite"}}""", got)
    }
}

/** Typing during a turn steers it; fork (whole or before a message) and usage limits go straight to the adapter. */
class SteerForkQuotaTest {
    @Test
    fun steerForkQuota() = runBlocking {
        val node = listOf("node", File(javaClass.getResource("/fake-acp.js")!!.toURI()).path)
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(node, File.createTempFile("claude", ".log")) { drafts += it }
        cc.sessions()
        cc.prompt("s1", "list files", null, emptyList()) // waits on its approval: the turn stays open
        withTimeout(10_000) { while (drafts.none { it.type == EventType.APPROVAL_REQUESTED }) delay(50) }
        cc.prompt("s1", "also count them", null, emptyList())
        assertTrue(drafts.any { it.type == EventType.MESSAGE_DELTA && it.data["text"]?.jsonPrimitive?.content == "also count them" })
        assertEquals("s2", cc.fork("s1", null).id)
        assertEquals("s3", cc.fork("s1", "u0").id)
        assertEquals("5-hour", cc.quota()["pools"]!!.jsonArray[0].jsonObject["meters"]!!.jsonArray[0].jsonObject["label"]!!.jsonPrimitive.content)
    }
}

/** Claude's background work: listed with its progress, then stopped from the phone. */
class BackgroundTaskTest {
    @Test
    fun listAndStop() = runBlocking {
        val node = listOf("node", File(javaClass.getResource("/fake-acp.js")!!.toURI()).path)
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(node, File.createTempFile("claude", ".log")) { drafts += it }
        cc.sessions()
        cc.prompt("s1", "in background", null, emptyList())
        fun tasks() = drafts.last { it.data["type"]?.jsonPrimitive?.content == "claude.tasks" }.data["properties"]!!.jsonObject["tasks"]!!.jsonArray[0].jsonObject
        withTimeout(10_000) { while (drafts.none { it.data["type"]?.jsonPrimitive?.content == "claude.tasks" && "summary" in it.data.toString() }) delay(50) }
        assertEquals(listOf("npm run dev", "running", "listening on 5173"), listOf("description", "state", "summary").map { tasks()[it]!!.jsonPrimitive.content })
        assertEquals("true", cc.stopTask("s1", "bg1")["stopped"]!!.jsonPrimitive.content)
        withTimeout(10_000) { while (tasks()["state"]!!.jsonPrimitive.content != "stopped") delay(50) }
    }
}

/** A session whose folder is gone (a removed worktree) still shows its chat, from the transcript, and can't be sent to. */
class GoneFolderTest {
    @Test
    fun readsTheTranscript() = runBlocking {
        val home = kotlin.io.path.createTempDirectory("claude-home").toFile()
        val gone = File(home, "worktree-removed").path
        File(home, "projects/x").mkdirs()
        File(home, "projects/x/s1.jsonl").writeText(listOf(
            """{"type":"user","uuid":"u1","message":{"role":"user","content":"make it blue"}}""",
            """{"type":"assistant","message":{"id":"m1","model":"claude-opus-5-5","content":[{"type":"text","text":"Done, it's blue."}],"stop_reason":"end_turn","usage":{"input_tokens":10,"cache_read_input_tokens":300000,"cache_creation_input_tokens":36000,"output_tokens":90}}}""",
        ).joinToString("\n"))
        val cc = ClaudeCode(listOf("unused"), File.createTempFile("claude", ".log"), claudeHome = home) { }
        cc.remember("s1", gone)
        val texts = cc.history("s1").filter { it.type == EventType.MESSAGE_DELTA }.map { it.data["text"]!!.jsonPrimitive.content }
        assertEquals(listOf("make it blue", "Done, it's blue."), texts)
        // How full the context is, from the last reply's token usage, for the ring before any new turn.
        val ctx = cc.history("s1").last { it.type == EventType.OC_EVENT && it.data["type"]?.jsonPrimitive?.content == "claude.context" }.data["properties"]!!.jsonObject
        assertEquals(336_100L to 1_000_000L, ctx["used"]!!.jsonPrimitive.content.toLong() to ctx["size"]!!.jsonPrimitive.content.toLong())
        assertTrue(runCatching { cc.prompt("s1", "again", null, emptyList()) }.exceptionOrNull()?.message.orEmpty().contains("no longer exists"))
    }
}

/** Lines Claude Desktop writes to a session's transcript, as the bridge passes them on while following it. */
class FollowTest {
    @Test
    fun aQueuedMessageTakenAsATurnShowsOnce() = runBlocking {
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(listOf("unused"), File.createTempFile("claude", ".log")) { drafts += it }
        listOf(
            """{"type":"queue-operation","operation":"enqueue","content":"terminal still stuck"}""",
            """{"type":"user","uuid":"u9","message":{"role":"user","content":"terminal still stuck"}}""",
        ).forEach { cc.followed("s1", ProtocolJson.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject) }
        val keys = drafts.filter { it.type == EventType.MESSAGE_DELTA }.map { ProtocolJson.decodeFromJsonElement(MessageDelta.serializer(), it.data).partId }
        assertEquals(1, keys.distinct().size)
    }

    @Test
    fun desktopLinesBecomeChatEvents() = runBlocking {
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(listOf("unused"), File.createTempFile("claude", ".log")) { drafts += it }
        val lines = listOf(
            """{"type":"user","uuid":"u1","message":{"role":"user","content":[{"type":"image","source":{"type":"base64","media_type":"image/png","data":"iVBORw0K"}},{"type":"text","text":"what is this"}]}}""",
            """{"type":"assistant","message":{"id":"m1","model":"claude-opus-5-5","content":[{"type":"thinking","thinking":"Looking at the image"}],"stop_reason":"tool_use"}}""",
            """{"type":"assistant","message":{"id":"m1","content":[{"type":"tool_use","id":"t1","name":"Read","input":{"file_path":"a.txt"}}],"stop_reason":"tool_use"}}""",
            """{"type":"user","uuid":"u2","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"t1","content":"hello"}]}}""",
            """{"type":"queue-operation","operation":"enqueue","content":"also check b.txt"}""",
            """{"type":"attachment","attachment":{"type":"queued_command","prompt":"also check b.txt","commandMode":"prompt"}}""",
            """{"type":"attachment","attachment":{"type":"queued_command","prompt":[{"type":"image","source":{"type":"base64","media_type":"image/png","data":"QUJD"}},{"type":"text","text":"no icon here"}],"commandMode":"prompt"}}""",
            """{"type":"assistant","message":{"id":"m2","content":[{"type":"text","text":"It says hello."}],"stop_reason":"end_turn"}}""",
        )
        lines.forEach { cc.followed("s1", ProtocolJson.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject) }
        val deltas = drafts.filter { it.type == EventType.MESSAGE_DELTA }.map { ProtocolJson.decodeFromJsonElement(MessageDelta.serializer(), it.data) }
        assertEquals(listOf("data:image/png;base64,iVBORw0K", "data:image/png;base64,QUJD"), deltas.mapNotNull { it.image })
        assertEquals(listOf("what is this", "Looking at the image", "also check b.txt", "no icon here", "It says hello."), deltas.filter { it.image == null }.map { it.text })
        val tool = drafts.filter { it.type == EventType.TOOL_CALL }.map { ProtocolJson.decodeFromJsonElement(ToolCall.serializer(), it.data) }.last()
        assertEquals(listOf("Read", "a.txt", "hello"), listOf(tool.name, tool.input, tool.output))
        assertEquals(ToolStatus.DONE, tool.status)
        val busy = drafts.filter { it.type == EventType.SESSION_STATUS }.map { it.data["busy"].toString() }
        assertEquals("false", busy.last())
    }
}

/** A real transcript's tail through [ClaudeCode.followed], printed. Run with FOLLOW_FILE=<path to a session .jsonl>. */
class FollowLiveTest {
    @Test
    fun realTranscriptTail() = runBlocking {
        val path = System.getenv("FOLLOW_FILE"); org.junit.Assume.assumeTrue(path != null)
        val drafts = CopyOnWriteArrayList<Draft>()
        val cc = ClaudeCode(listOf("unused"), File.createTempFile("claude", ".log")) { drafts += it }
        File(path).readLines().takeLast(60).forEach { runCatching { cc.followed("s", ProtocolJson.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject) } }
        drafts.forEach { d ->
            val x = d.data
            println("${d.type}: " + (x["text"] ?: x["name"]?.let { "$it ${x["input"]}".take(80) + " " + x["status"] } ?: x["image"]?.toString()?.take(40) ?: x).toString().replace("\n", " ").take(110))
        }
        assertTrue(drafts.isNotEmpty())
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
        println("quota: " + runCatching { cc.quota().toString().take(400) }.getOrElse { "failed: ${it.message}" })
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
        drafts.forEach { println("${it.type}: ${it.data.toString().takeLast(300)}") }
        assertEquals("hi", File(dir, "a.txt").readText().trim())
        assertTrue(cc.history(s.id).isNotEmpty())
    }
}
