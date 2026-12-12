package dev.pocketcode.app

import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.ToolStatus
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Shapes trimmed from a real OpenCode 2.5.1 run: read a file, then answer. */
class OpenCode2Test {
    private fun o(s: String) = ProtocolJson.parseToJsonElement(s).jsonObject

    private val stream = listOf(
        """{"type":"session.inbox.enqueued","data":{"inboxID":"msg_1","sessionID":"s","item":{"type":"user","payload":{"text":"read it"},"delivery":"steer"}}}""",
        """{"type":"session.execution.started","data":{"sessionID":"s"}}""",
        """{"type":"session.step.started","data":{"sessionID":"s","assistantMessageID":"msg_2","agent":"build","model":{"id":"big-pickle","providerID":"opencode"}}}""",
        """{"type":"session.tool.input.started","data":{"sessionID":"s","assistantMessageID":"msg_2","id":"call_1","name":"read"}}""",
        """{"type":"session.tool.called","data":{"sessionID":"s","assistantMessageID":"msg_2","id":"call_1","input":{"path":"README.md"}}}""",
        """{"type":"session.tool.success","data":{"sessionID":"s","assistantMessageID":"msg_2","id":"call_1","content":[{"type":"text","text":"1: # demo"}]}}""",
        """{"type":"session.step.ended","data":{"sessionID":"s","assistantMessageID":"msg_2","finish":"tool-calls","cost":0,"tokens":{"input":5,"output":1}}}""",
        """{"type":"session.reasoning.started","data":{"sessionID":"s","assistantMessageID":"msg_3","ordinal":0}}""",
        """{"type":"session.reasoning.delta","data":{"sessionID":"s","assistantMessageID":"msg_3","ordinal":0,"delta":"The file "}}""",
        """{"type":"session.reasoning.delta","data":{"sessionID":"s","assistantMessageID":"msg_3","ordinal":0,"delta":"says demo"}}""",
        """{"type":"session.text.delta","data":{"sessionID":"s","assistantMessageID":"msg_3","ordinal":0,"delta":"# de"}}""",
        """{"type":"session.text.delta","data":{"sessionID":"s","assistantMessageID":"msg_3","ordinal":0,"delta":"mo"}}""",
        """{"type":"session.text.ended","data":{"sessionID":"s","assistantMessageID":"msg_3","ordinal":0,"text":"# demo"}}""",
        """{"type":"session.execution.succeeded","data":{"sessionID":"s"}}""",
    )

    private val history = listOf(
        """{"id":"msg_1","type":"user","text":"read it"}""",
        """{"id":"msg_2","type":"assistant","model":{"id":"big-pickle","providerID":"opencode"},"content":[{"type":"tool","id":"call_1","name":"read","state":{"status":"completed","input":{"path":"README.md"},"content":[{"type":"text","text":"1: # demo"}]}}]}""",
        """{"id":"msg_3","type":"assistant","model":{"id":"big-pickle","providerID":"opencode"},"content":[{"type":"reasoning","text":"The file says demo"},{"type":"text","text":"# demo"}]}""",
        """{"id":"msg_4","type":"idle"}""",
    )

    @Test
    fun liveAndHistoryBuildTheSameChat() {
        val live = OpenCode2.Live()
        val streamed = stream.flatMap { live.translate(o(it)).events }.fold(ChatState().withLocalPrompt("read it")) { c, e -> c.reduce(e) }
        val loaded = OpenCode2.history("s", history.map(::o)).fold(ChatState()) { c, e -> c.reduce(e) }

        assertEquals(loaded.items.map { it.key }, streamed.items.map { it.key })
        assertEquals(listOf("msg_1:t0", "call_1", "msg_3:r0", "msg_3:t0"), streamed.items.map { it.key })
        assertEquals("The file says demo", (streamed.items[2] as TextItem).text)
        assertEquals("# demo", (streamed.items[3] as TextItem).text)
        val tool = (streamed.items[1] as ToolItem).call
        assertEquals("read" to ToolStatus.DONE, tool.name to tool.status)
        assertEquals("README.md", tool.input)
        assertFalse(streamed.busy)
    }

    @Test
    fun formsBecomeQuestionsAndBack() {
        val q = OpenCode2.form(o("""{"id":"f1","sessionID":"s","title":"Pick","fields":[
            {"key":"db","type":"string","title":"Database?","options":[{"value":"pg","label":"Postgres"},{"value":"lite","label":"SQLite"}]},
            {"key":"tests","type":"boolean","title":"Add tests?"},
            {"key":"langs","type":"multiselect","title":"Languages","options":[{"value":"kt","label":"Kotlin"},{"value":"ts","label":"TypeScript"}]}]}"""))!!
        assertEquals(listOf("Database?", "Add tests?", "Languages"), q.questions.map { it.question })
        assertEquals(listOf("Yes", "No"), q.questions[1].options.map { it.label })
        val answer = OpenCode2.formAnswer(q, listOf(listOf("SQLite"), listOf("No"), listOf("Kotlin", "TypeScript")))
        assertEquals("""{"db":"lite","tests":false,"langs":["kt","ts"]}""", answer.toString())
    }
}
