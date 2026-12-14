package dev.pocketcode.bridge

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class OtherClaudeTest {
    private val id = "0944aac9-196c-4386-afed-bafee390ebdf"

    @Test
    fun findsDesktopAndTerminalResumesOfThatSessionOnly() {
        val rows = """
            8376 C:\Users\me\claude-code\2.1.345\claude.exe --output-format stream-json --resume=$id --effort=high
            9001 node C:\npm\claude\cli.js --resume $id
            9002 claude.exe --resume=${id}x
            9003 claude.exe --resume=11111111-196c-4386-afed-bafee390ebdf
            9004 "C:\Program Files\Claude\Claude.exe" --type=renderer
            9005 claude --session-id "$id" -p hi
        """.trimIndent()
        assertEquals(listOf(8376L, 9001L, 9005L), OtherClaude.matching(rows, id))
    }

    /** Lists, never stops, the live processes for SESSION_ID: a check of the Windows query itself. */
    @Test
    fun liveLookup() {
        val sid = System.getenv("SESSION_ID")
        assumeTrue(sid != null)
        println("OTHER_CLAUDE " + OtherClaude.with(sid!!))
    }
}
