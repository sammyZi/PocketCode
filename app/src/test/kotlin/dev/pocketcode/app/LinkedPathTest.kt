package dev.pocketcode.app

import dev.pocketcode.app.ui.linkedPath
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkedPathTest {
    @Test
    fun links() {
        val d = "D:\\projects\\pocketcode"
        assertEquals("app/src/a.kt", linkedPath(d, "app/src/a.kt"))
        assertEquals("app/src/a.kt", linkedPath(d, "app/src/a.kt:42"))
        assertEquals("app/src/a.kt", linkedPath(d, "./app/src/a.kt#L3"))
        assertEquals("app/src/a b.kt", linkedPath(d, "app/src/a%20b.kt"))
        assertEquals("app/src/a.kt", linkedPath(d, "D:/projects/pocketcode/app/src/a.kt:7:2"))
        assertEquals("app/src/a.kt", linkedPath(d, "file:///D:/projects/pocketcode/app/src/a.kt"))
    }

    @Test
    fun usageLine() {
        fun q(p: Double, status: String? = null) = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"pools":[{"meters":[{"label":"Weekly","usedPercent":20},{"label":"5-hour limit","usedPercent":$p${status?.let { ",\"status\":\"$it\"" } ?: ""}}]}]}""",
        ) as kotlinx.serialization.json.JsonObject
        assertEquals(null, dev.pocketcode.app.ui.usageWarning(q(40.0)))
        assertEquals("You've used 82% of your 5-hour limit", dev.pocketcode.app.ui.usageWarning(q(82.4)))
        assertEquals("You've reached your 5-hour limit", dev.pocketcode.app.ui.usageWarning(q(100.0, "exceeded")))
    }

    @Test
    fun worktrees() {
        assertEquals("D:/projects/pdf-app", dev.pocketcode.app.ui.projectOf("D:\\projects\\pdf-app\\.claude\\worktrees\\silly-turing-4809fb"))
        assertEquals("silly-turing-4809fb", dev.pocketcode.app.ui.worktreeOf("D:/projects/pdf-app/.claude/worktrees/silly-turing-4809fb/"))
        assertEquals("D:/projects/pdf-app", dev.pocketcode.app.ui.projectOf("D:/projects/pdf-app"))
        assertEquals(null, dev.pocketcode.app.ui.worktreeOf("D:/projects/pdf-app"))
    }
}
