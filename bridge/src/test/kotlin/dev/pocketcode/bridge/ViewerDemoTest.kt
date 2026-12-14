package dev.pocketcode.bridge

import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.MessageDelta
import dev.pocketcode.protocol.Risk
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import dev.pocketcode.protocol.toData
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A share link with sample content on 127.0.0.1 for 150 s, to look at the friend's page. Skipped unless VIEWER_DEMO names a file for its address. */
class ViewerDemoTest {
    @Test
    fun serveASampleShare() {
        val out = System.getenv("VIEWER_DEMO")?.let(::File)
        assumeTrue(out != null)
        val hub = Hub()
        val sid = "demo"
        val history = listOf(
            Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta("u1", "u1p", "user", "The login page redirects forever after sign-in. Can you fix it?"))),
            Draft(sid, EventType.MESSAGE_DELTA, toData(MessageDelta("a1", "a1p", "assistant", "I'll look at the **auth middleware** first.\n\nThe loop comes from `redirectTo` being set on every request:\n\n```kotlin\nif (!session.valid) redirect(\"/login\")\n```\n\n- check the cookie domain\n- skip the redirect on `/login` itself"))),
            Draft(sid, EventType.TOOL_CALL, toData(ToolCall("a1", "t1", "Read", "Read src/auth/Middleware.kt", status = ToolStatus.DONE, output = "fun guard(call: Call) {\n  if (!call.session.valid) call.redirect(\"/login\")\n}"))),
            Draft(sid, EventType.TOOL_CALL, toData(ToolCall("a1", "t2", "Edit", "Edit src/auth/Middleware.kt", status = ToolStatus.DONE,
                patch = "--- a/src/auth/Middleware.kt\n+++ b/src/auth/Middleware.kt\n@@ -1,3 +1,4 @@\n fun guard(call: Call) {\n-  if (!call.session.valid) call.redirect(\"/login\")\n+  if (call.path == \"/login\") return\n+  if (!call.session.valid) call.redirect(\"/login\")\n }"))),
        )
        val shares = Shares(hub, { history }, { event("demo got $it") }, Files.createTempDirectory("pc-demo").toFile(), publish = false)
        val s = shares.create(sid, "Fix the login redirect loop", control = true, minutes = 30, pin = null, maxViewers = null)
        out!!.writeText("http://127.0.0.1:${shares.port}/s/${s.token}")
        Thread.sleep(8_000)
        runBlocking {
            hub.publish(Draft(sid, EventType.SESSION_STATUS, toData(SessionStatus(true))))
            hub.publish(Draft(sid, EventType.TOOL_CALL, toData(ToolCall("a2", "t3", "Bash", "Run the tests", status = ToolStatus.RUNNING, input = "./gradlew test"))))
            hub.publish(Draft(sid, EventType.APPROVAL_REQUESTED, toData(ApprovalRequested("ap1", "bash", "Run git push", "git push origin fix/login-loop", Risk.SHELL))))
        }
        Thread.sleep(142_000)
        shares.close()
    }
}
