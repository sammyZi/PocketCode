package dev.pocketcode.app

import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffTest {
    @Test
    fun transcriptWrapsAndUnwraps() {
        val items = listOf(
            TextItem("1", "user", "fix the login bug"),
            TextItem("2", "assistant", "thinking about it", reasoning = true),
            ToolItem("3", ToolCall("m", "p", "edit", "src/Login.kt", status = ToolStatus.DONE)),
            TextItem("4", "assistant", "Fixed: the token was never refreshed."),
        )
        val t = Handoff.transcript(items)
        assertEquals("User: fix the login bug\n\n[Tool edit: src/Login.kt]\n\nAssistant: Fixed: the token was never refreshed.", t)

        val sent = Handoff.prefix("Claude Code", t) + "now add a test"
        val (context, rest) = Handoff.split(sent)
        assertEquals("Claude Code", context!!.first)
        assertTrue(context.second.contains("[Tool edit: src/Login.kt]"))
        assertEquals("now add a test", rest)

        // A message without a block is left alone, and a carried-over block isn't nested in the next handoff.
        assertNull(Handoff.split("hello").first)
        assertEquals("User: now add a test", Handoff.transcript(listOf(TextItem("5", "user", sent))))
        // Too long: the newest part is kept.
        assertTrue(Handoff.transcript(listOf(TextItem("6", "user", "x".repeat(50) + "END")), max = 10).endsWith("xxxxxxxEND"))
    }
}
