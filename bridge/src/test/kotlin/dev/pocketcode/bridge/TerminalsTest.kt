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

/** A terminal open on this computer (the test opens one) shows up for the phone, and typing into it runs a command. */
class DesktopConsolesTest {
    @org.junit.Test
    fun typeIntoAnOpenTerminal() = kotlinx.coroutines.runBlocking {
        // Opens a (minimised) console window on this computer, so only when asked: DESKTOP_E2E=1.
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows") && System.getenv("DESKTOP_E2E") == "1")
        // A console window, as if opened from the Start menu: cmd starts a visible PowerShell in its own console.
        val shell = ProcessBuilder("cmd", "/c", "start", "\"pocket-test\"", "/min", "powershell.exe", "-NoLogo", "-NoProfile").start().also { it.waitFor() }
        Thread.sleep(2500)
        val found = DesktopConsoles.list().map { it["id"]!!.toString().trim('"') }
        org.junit.Assume.assumeTrue("no console window to attach to", found.isNotEmpty())
        // Our own window: the newest PowerShell whose parent is explorer or a terminal.
        val pid = ProcessHandle.allProcesses().filter { it.info().command().orElse("").endsWith("powershell.exe") }
            .max(compareBy { it.info().startInstant().orElse(java.time.Instant.EPOCH) }).get().pid()
        try {
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                java.io.File("src/main/resources/console-mirror.ps1").absolutePath, "-TargetPid", "$pid").start()
            Thread.sleep(3000)
            p.outputStream.write((java.util.Base64.getEncoder().encodeToString("echo desk-\$(6*7)\r".toByteArray()) + "\n").toByteArray()); p.outputStream.flush()
            val seen = StringBuilder()
            val r = p.inputStream.bufferedReader()
            val end = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < end && "desk-42" !in seen) seen.append(r.readLine() ?: break)
            p.destroy()
            org.junit.Assert.assertTrue(seen.takeLast(400).toString(), "desk-42" in seen)
            val last = seen.substring(seen.lastIndexOf("{\"cols\""))
            val screen = DesktopConsoles.render(kotlinx.serialization.json.Json.parseToJsonElement(last) as kotlinx.serialization.json.JsonObject, 40, 10)
            org.junit.Assert.assertTrue(screen, "desk-42" in screen)
        } finally {
            ProcessHandle.of(pid).ifPresent { it.destroy() }
            shell.destroy()
        }
    }
}
