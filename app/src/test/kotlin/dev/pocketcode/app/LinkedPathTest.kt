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

    @org.junit.Test
    fun contextReportReadsIntoItsParts() {
        val r = dev.pocketcode.app.ui.parseContext("""## Context Usage

**Model:** claude-opus-5-5  
**Tokens:** 276.6k / 1m (28%)

### Estimated usage by category

| Category | Tokens | Percentage |
|----------|--------|------------|
| System prompt | 10.3k | 1.0% |
| Messages | 247.5k | 24.7% |
| Free space | 690.4k | 69.0% |
| Autocompact buffer | 33k | 3.3% |

### Memory Files

| Type | Path | Tokens |
|------|------|--------|
| AutoMem | C:\\x\\MEMORY.md | 60 |

### Skills

| Skill | Source | Tokens |
|-------|--------|--------|
| pdf | claude.ai sync | ~150 |
| loop | Built-in | ~120 |
""")!!
        org.junit.Assert.assertEquals(listOf("claude-opus-5-5", "276.6k", "1m", "28"), listOf(r.model, r.used, r.size, "${r.percent}"))
        org.junit.Assert.assertEquals(listOf("System prompt", "Messages", "Free space", "Autocompact buffer"), r.categories.map { it.name })
        org.junit.Assert.assertEquals(24.7f, r.categories[1].percent)
        org.junit.Assert.assertEquals(listOf("Memory Files" to 1, "Skills" to 2), r.sections.map { it.first to it.second.size })
        org.junit.Assert.assertEquals("~150", r.sections[1].second[0].tokens)
        org.junit.Assert.assertEquals(null, dev.pocketcode.app.ui.parseContext("Just an answer"))
    }
}
