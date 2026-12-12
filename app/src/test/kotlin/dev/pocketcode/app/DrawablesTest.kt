package dev.pocketcode.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawablesTest {
    /** aapt2 replaces strings over 32767 chars with "STRING_TOO_LARGE" in release builds, and the vector parser then crashes. */
    @Test
    fun vectorPathsFitInAResourceString() {
        val long = File("src/main/res").walk().filter { it.extension == "xml" }.flatMap { f ->
            Regex("pathData=\"([^\"]*)\"").findAll(f.readText()).filter { it.groupValues[1].length > 32_000 }.map { "${f.name}: ${it.groupValues[1].length}" }
        }.toList()
        assertTrue("Paths too long for a release build: $long", long.isEmpty())
    }
}
