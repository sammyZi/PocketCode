package dev.pocketcode.bridge

import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** Reads a small database laid out like the Cursor app's state.vscdb (the shapes seen in Cursor 3.22). */
class CursorTest {
    @Test
    fun listsChatsAndShowsTheirMessages() {
        val db = File(kotlin.io.path.createTempDirectory().toFile(), "state.vscdb")
        DriverManager.getConnection("jdbc:sqlite:${db.path}").use { c ->
            val s = c.createStatement()
            s.execute("CREATE TABLE composerHeaders (composerId TEXT PRIMARY KEY, workspaceId TEXT, createdAt INTEGER, lastUpdatedAt INTEGER, isArchived INTEGER, isSubagent INTEGER, recency INTEGER, checkpointAt INTEGER, subagentTypeName TEXT, value TEXT)")
            s.execute("CREATE TABLE cursorDiskKV (key TEXT UNIQUE ON CONFLICT REPLACE, value BLOB)")
            fun head(id: String, json: String) = s.execute("INSERT INTO composerHeaders VALUES ('$id', 'w', 1, 2, 0, 0, 2, NULL, '', '$json')")
            head("c1", """{"type":"head","composerId":"c1","name":"Fix tests","lastUpdatedAt":1797255420445,"isDraft":false,"workspaceIdentifier":{"id":"w","uri":{"fsPath":"D:\\work"}}}""")
            head("draft", """{"type":"head","composerId":"draft","isDraft":true}""")
            head("empty", """{"type":"head","composerId":"empty","isDraft":false}""")
            fun kv(k: String, v: String) = s.execute("INSERT INTO cursorDiskKV VALUES ('$k', '$v')")
            kv("composerConvHeaders:c1:000000", """[{"bubbleId":"u1","type":1},{"bubbleId":"u1/s:0","type":2},{"bubbleId":"u1/s:1","type":2},{"bubbleId":"u1/s:2","type":2}]""")
            kv("bubbleId:c1:u1", """{"type":1,"text":"run the tests"}""")
            kv("bubbleId:c1:u1/s:0", """{"type":2,"text":"","thinking":{"text":"Run them first."},"modelInfo":{"modelName":"grok-4.7"}}""")
            kv("bubbleId:c1:u1/s:1", """{"type":2,"text":"","toolFormerData":{"toolCallId":"t1","name":"run_terminal_cmd","rawArgs":"{\"command\":\"npm test\"}","status":"completed","result":"2 passed"}}""")
            kv("bubbleId:c1:u1/s:2", """{"type":2,"text":"All 2 pass."}""")
        }
        val cursor = Cursor(db)

        val s = cursor.sessions().single()
        assertEquals(listOf("c1", "Fix tests", "D:\\work", Cursor.AGENT), listOf(s.id, s.title, s.directory, s.agent))
        assertTrue(cursor.owns("c1"))

        val h = cursor.history("c1")
        val texts = h.filter { it.type == EventType.MESSAGE_DELTA }.map { ProtocolJson.decodeFromJsonElement(MessageDelta.serializer(), it.data) }
        assertEquals(listOf("user" to "run the tests", "assistant" to "Run them first.", "assistant" to "All 2 pass."), texts.map { it.role to it.text })
        assertTrue(texts[1].reasoning)
        val tool = ProtocolJson.decodeFromJsonElement(ToolCall.serializer(), h.single { it.type == EventType.TOOL_CALL }.data)
        assertEquals(listOf("run_terminal_cmd", "{\"command\":\"npm test\"}", "2 passed"), listOf(tool.name, tool.input, tool.output))
        assertEquals(ToolStatus.DONE, tool.status)
        assertEquals(listOf(EventType.MESSAGE_FINAL, EventType.SESSION_STATUS), h.takeLast(2).map { it.type })
    }
}
