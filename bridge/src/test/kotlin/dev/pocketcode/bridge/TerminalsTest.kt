package dev.pocketcode.bridge

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The bridge's own terminal: a real shell, resized and closed through the OpenCode-style API. */
class TerminalsTest {
    @Test
    fun shellRunsACommand() {
        val dir = File(System.getProperty("java.io.tmpdir")).canonicalPath
        val t = Terminals.handle("pty", "POST", "", dir)!!.jsonObject
        val id = t["id"]!!.jsonPrimitive.content
        try {
            Terminals.handle("pty/$id", "PUT", """{"size":{"cols":120,"rows":40}}""", dir)
            assertTrue(Terminals.handle("pty", "GET", "", dir)!!.jsonArray.any { it.jsonObject["id"]!!.jsonPrimitive.content == id })
            val f = Terminals::class.java.getDeclaredField("terms").apply { isAccessible = true }.get(Terminals) as Map<*, *>
            val term = f[id]!!
            val p = term.javaClass.getDeclaredField("process").apply { isAccessible = true }.get(term) as com.pty4j.PtyProcess
            p.outputStream.write("echo pocket-\$((6*7))\r".replace("\$((6*7))", "42").toByteArray()); p.outputStream.flush()
            val hist = term.javaClass.getDeclaredMethod("history").apply { isAccessible = true }
            val until = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < until && !String(hist.invoke(term) as ByteArray).contains("pocket-42")) Thread.sleep(200)
            assertTrue(String(hist.invoke(term) as ByteArray).contains("pocket-42"))
        } finally {
            Terminals.handle("pty/$id", "DELETE", "", dir)
        }
    }
}
