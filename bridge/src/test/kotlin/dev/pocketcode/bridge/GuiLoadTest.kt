package dev.pocketcode.bridge

import org.junit.Test
import java.io.File
import java.net.URLClassLoader

class GuiLoadTest {
    /** main() touches Gui.kt before any window exists: its top-level values must not need Compose yet ("Failed to launch JVM"). */
    @Test
    fun guiFileLoadsBeforeCompose() {
        // A fresh loader, so nothing another test set up in this JVM (a rendered preview) hides the problem.
        val urls = System.getProperty("java.class.path").split(File.pathSeparator).map { File(it).toURI().toURL() }.toTypedArray()
        URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { Class.forName("dev.pocketcode.bridge.GuiKt", true, it) }
    }
}
