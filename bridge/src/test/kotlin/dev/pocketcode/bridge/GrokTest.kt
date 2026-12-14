package dev.pocketcode.bridge

import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.ProtocolJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Grok Build through the ACP client, against fake-grok.js: only what its docs promise works, the rest fails soft. */
class GrokTest {
    @Test
    fun startsAndPromptsWithoutListOrLoad() = runBlocking {
        val drafts = CopyOnWriteArrayList<Draft>()
        val script = File(javaClass.getResource("/fake-grok.js")!!.toURI()).path
        val g = ClaudeCode(listOf("node", script), File.createTempFile("grok", ".log"), claudeHome = null, agent = ClaudeCode.GROK, name = "Grok Build",
            auth = listOf("cached_token")) { drafts += it }

        val s = g.create("/work", "Try grok")
        assertEquals("g1" to "grok", s.id to s.agent)
        // No session/list: the sessions started here still show.
        assertEquals(listOf("g1"), g.sessions().map { it.id })
        assertTrue(g.models().isEmpty())
        g.prompt("g1", "hi", null, emptyList())
        withTimeout(10_000) { while (drafts.count { it.type == EventType.SESSION_STATUS } < 2) delay(20) }
        val texts = drafts.filter { it.type == EventType.MESSAGE_DELTA }.map { ProtocolJson.decodeFromJsonElement(MessageDelta.serializer(), it.data).text }
        assertEquals(listOf("hi", "signed in by cached_token"), texts)

        // No session/load: a past session opens with a note instead of failing.
        g.remember("old", "/work")
        assertEquals(EventType.ERROR, g.history("old").first().type)
        // No session/fork: a clear message, not a raw protocol error.
        val e = runCatching { g.fork("g1", null) }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().startsWith("Grok Build couldn't fork"))
    }

    @Test
    fun findsGrokSessionFolders() {
        val home = kotlin.io.path.createTempDirectory().toFile()
        File(home, "sessions/D%3A%5Cprojects%5Capp/0190").mkdirs()
        File(home, "sessions/long-slug-ab12").mkdirs()
        File(home, "sessions/long-slug-ab12/.cwd").writeText("D:\\a\\very\\long\\folder\n")
        assertEquals(setOf("D:\\projects\\app", "D:\\a\\very\\long\\folder"), ClaudeCode.grokFolders(home).toSet())
    }

    @Test
    fun picksAnOfferedAuthMethod() {
        assertEquals("cached_token", ClaudeCode.authMethod(listOf("cached_token"), listOf("xai.api_key", "cached_token")))
        assertEquals("xai.api_key", ClaudeCode.authMethod(null, listOf("xai.api_key")))
        assertEquals(null, ClaudeCode.authMethod(listOf("oauth"), listOf("cached_token")))
        assertEquals(null, ClaudeCode.authMethod(listOf("cached_token"), emptyList()))
    }
}
