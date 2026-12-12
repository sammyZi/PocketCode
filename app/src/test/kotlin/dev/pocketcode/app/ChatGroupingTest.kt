package dev.pocketcode.app

import dev.pocketcode.app.ui.Steps
import dev.pocketcode.app.ui.group
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatGroupingTest {
    private val tool = ToolCall(messageId = "m2", partId = "c1", name = "bash", input = "ls", status = ToolStatus.DONE)
    private val chat = listOf(
        TextItem("u", "user", "list files"),
        TextItem("r1", "assistant", "**Looking around**", reasoning = true),
        ToolItem("c1", tool),
        TextItem("r2", "assistant", "Now the git state", reasoning = true),
        TextItem("a", "assistant", "Here are the files."),
    )

    @Test
    fun thinkingAndToolsBetweenPromptAndAnswerFoldIntoOneSection() {
        val rows = group(chat)
        assertEquals(3, rows.size)
        assertEquals(listOf("r1", "c1", "r2"), (rows[1] as Steps).items.map { it.key })
    }

    @Test
    fun savedChatsLoadBackTheSame() {
        val s = ListSerializer(Item.serializer())
        assertEquals(chat, ProtocolJson.decodeFromString(s, ProtocolJson.encodeToString(s, chat)))
    }

    @Test
    fun claudeModeEventSetsModeAndChoices() {
        val data = kotlinx.serialization.json.buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("claude.mode"))
            put("properties", ProtocolJson.parseToJsonElement("""{"modeId":"plan","modes":[{"id":"default","name":"Manual"},{"id":"plan","name":"Plan"}]}"""))
        }
        val s = ChatState().reduce(dev.pocketcode.protocol.Event(1, "s1", type = dev.pocketcode.protocol.EventType.OC_EVENT, ts = "", data = data))
        assertEquals("plan", s.mode)
        assertEquals(listOf("Manual", "Plan"), s.modes.map { it.name })
    }
}
