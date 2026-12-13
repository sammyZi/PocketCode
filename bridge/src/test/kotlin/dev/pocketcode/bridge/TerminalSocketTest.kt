package dev.pocketcode.bridge

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Keystrokes typed on the phone reach the shell over the socket, and its output comes back. */
class TerminalSocketTest {
    @Test
    fun typeACommand() = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "a-folder-with-a-rather-long-name-like-real-ones").apply { mkdirs() }.canonicalPath
        val id = Terminals.handle("pty", "POST", "", dir)!!.jsonObject["id"]!!.jsonPrimitive.content
        val server = embeddedServer(Netty, port = 0) {
            install(WebSockets)
            routing { webSocket("/pty/{id}") { Terminals.connect(call.parameters["id"]!!, this) } }
        }.start()
        val port = server.engine.resolvedConnectors().first().port
        val http = HttpClient(OkHttp) { install(ClientWebSockets) }
        val seen = StringBuilder()
        try {
            Terminals.handle("pty/$id", "PUT", """{"size":{"cols":45,"rows":30}}""", dir)
            http.webSocket("ws://127.0.0.1:$port/pty/$id") {
                // The phone sends each key as its own text frame.
                "echo typed-\$(6*7)".forEach { outgoing.send(Frame.Text(it.toString())) }
                outgoing.send(Frame.Text("\r"))
                withTimeout(20_000) {
                    for (f in incoming) {
                        seen.append(String(f.readBytes()))
                        if ("typed-42" in seen) break // only the command's output says 42; the echo says $(6*7)
                    }
                }
            }
        } finally {
            println(seen.toString().replace("\u001b", "\\e").takeLast(600))
            http.close(); server.stop(); Terminals.handle("pty/$id", "DELETE", "", dir)
        }
        assertTrue(seen.contains("typed-42"))
    }
}
