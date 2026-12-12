package dev.pocketcode.app

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.ApprovalResolved
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.Risk
import dev.pocketcode.protocol.toData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStateTest {
    private fun ev(type: String, data: kotlinx.serialization.json.JsonObject) = Event(1, "s", type = type, ts = "t", data = data)

    @Test
    fun streamingReplacesPartAndEchoDropsLocal() {
        var s = ChatState().withLocalPrompt("fix it")
        s = s.reduce(ev(EventType.MESSAGE_DELTA, toData(MessageDelta("u1", "p0", "user", "fix it"))))
        s = s.reduce(ev(EventType.MESSAGE_DELTA, toData(MessageDelta("m1", "p1", "assistant", "Wor"))))
        s = s.reduce(ev(EventType.MESSAGE_DELTA, toData(MessageDelta("m1", "p1", "assistant", "Working"))))
        assertEquals(listOf("fix it", "Working"), s.items.map { (it as TextItem).text })
        assertTrue(s.items.none { (it as TextItem).local })
    }

    @Test
    fun approvalsComeAndGo() {
        val a = ApprovalRequested("a1", "bash", "Run", "rm -rf build", Risk.DESTRUCTIVE)
        val s = ChatState().reduce(ev(EventType.APPROVAL_REQUESTED, toData(a)))
        assertEquals(1, s.approvals.size)
        assertEquals(0, s.reduce(ev(EventType.APPROVAL_RESOLVED, toData(ApprovalResolved("a1", "once", "phone")))).approvals.size)
    }

    @Test
    fun diffWordSpans() {
        val lines = parseDiff("--- a\n+++ b\n@@ -1 +1 @@\n-val x = 1\n+val x = 42\n ctx")
        assertEquals(listOf(LineKind.HUNK, LineKind.DEL, LineKind.ADD, LineKind.CTX), lines.map { it.kind })
        assertEquals(8..8, lines[1].hl)
        assertEquals(8..9, lines[2].hl)
    }
}
