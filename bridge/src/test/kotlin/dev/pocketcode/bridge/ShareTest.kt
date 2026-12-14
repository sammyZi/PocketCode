package dev.pocketcode.bridge

import dev.pocketcode.protocol.Command
import dev.pocketcode.protocol.CommandType
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.ProtocolJson
import dev.pocketcode.protocol.toData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.file.Files
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ShareTest {
    private val hub = Hub()
    private val sent = LinkedBlockingQueue<Command>()
    private val shares = Shares(
        hub,
        history = { sid -> listOf(Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta("m1", "p1", "user", "fix the login bug")))) },
        command = { sent.put(it) },
        Files.createTempDirectory("pc-share").toFile(),
        publish = false,
    )

    /** A friend's browser: the socket, and every message the bridge sends it. */
    private inner class Friend(token: String, hello: String) {
        val got = LinkedBlockingQueue<kotlinx.serialization.json.JsonObject>()
        val ws: WebSocket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI("ws://127.0.0.1:${shares.port}/s/$token/ws"), object : WebSocket.Listener {
            val buf = StringBuilder()
            override fun onText(w: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                buf.append(data); if (last) { got.put(ProtocolJson.parseToJsonElement(buf.toString()).jsonObject); buf.clear() }
                w.request(1); return null
            }
        }).get(10, TimeUnit.SECONDS).also { it.sendText(hello, true).get() }
        fun next(type: String): kotlinx.serialization.json.JsonObject {
            while (true) { val m = got.poll(10, TimeUnit.SECONDS) ?: error("no $type"); if (m["t"]!!.jsonPrimitive.content == type) return m }
        }
    }

    @Test
    fun aFriendSeesTheSessionAndOnlyAHelperCanAct() {
        val watch = shares.create("s1", "Login bug", control = false, minutes = 5, pin = "4321", maxViewers = null)
        // Wrong PIN: turned away.
        assertEquals("Wrong PIN", Friend(watch.token, """{"name":"Ana","pin":"0000"}""").next("denied")["reason"]!!.jsonPrimitive.content)

        val ana = Friend(watch.token, """{"name":"Ana","pin":"4321"}""")
        assertEquals("false", ana.next("hello")["control"]!!.jsonPrimitive.content)
        // The history so far, then what happens live.
        assertTrue(ana.next("event").toString().contains("fix the login bug"))
        runBlocking { hub.publish(Draft("s1", EventType.MESSAGE_DELTA, toData(MessageDelta("m2", "p2", "assistant", "Found it")))) }
        runBlocking { hub.publish(Draft("other", EventType.MESSAGE_DELTA, toData(MessageDelta("m3", "p3", "assistant", "not this session")))) }
        val live = ana.next("event").toString()
        assertTrue(live.contains("Found it"))
        Thread.sleep(300)
        assertTrue(shares.all.value.single { it.token == watch.token }.viewers.single().name == "Ana")
        // Watch only: what she sends is ignored.
        ana.ws.sendText("""{"t":"prompt","text":"rm -rf"}""", true).get()
        Thread.sleep(300)
        assertTrue(sent.isEmpty())

        val help = shares.create("s1", "Login bug", control = true, minutes = 5, pin = null, maxViewers = 1)
        val ben = Friend(help.token, """{"name":"Ben"}""")
        assertEquals("true", ben.next("hello")["control"]!!.jsonPrimitive.content)
        ben.ws.sendText("""{"t":"prompt","text":"try the other fix"}""", true).get()
        val c = sent.poll(5, TimeUnit.SECONDS)!!
        assertEquals(CommandType.PROMPT, c.type); assertEquals("s1", c.sessionId)
        // "Always allow" isn't something a guest can give.
        ben.ws.sendText("""{"t":"approve","id":"a1","decision":"always"}""", true).get()
        Thread.sleep(300)
        assertTrue(sent.isEmpty())
        // One viewer only: a second is turned away.
        assertTrue(Friend(help.token, """{"name":"Cy"}""").next("denied")["reason"]!!.jsonPrimitive.content.contains("1 viewer"))

        // Someone joining later still sees what happened live before they came (not just the saved history).
        val late = Friend(help.token.let { shares.create("s1", "Login bug", control = false, minutes = 5, pin = null, maxViewers = null).token }, """{"name":"Di"}""")
        late.next("hello"); late.next("event")
        assertTrue(late.next("event").toString().contains("Found it"))

        // Stopping a share tells its viewers and ends it.
        shares.stop(watch.token)
        assertEquals("The owner stopped sharing", ana.next("end")["reason"]!!.jsonPrimitive.content)
        shares.close()
    }
}
