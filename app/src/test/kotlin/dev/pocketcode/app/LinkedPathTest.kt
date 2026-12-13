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
}
