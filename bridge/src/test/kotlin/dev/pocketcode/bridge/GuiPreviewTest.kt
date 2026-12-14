package dev.pocketcode.bridge

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dev.pocketcode.protocol.SessionInfo
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Draws each page of the window to a PNG in PREVIEW_DIR, to look at without a desktop. Skipped unless it's set. */
class GuiPreviewTest {
    @Test
    fun drawEveryPage() {
        val out = System.getenv("PREVIEW_DIR")?.let(::File)
        assumeTrue(out != null)
        out!!.mkdirs()
        val home = Files.createTempDirectory("pc-gui").toFile()
        val pairing = Pairing(File(home, "bridge.json"))
        pairing.pair(pairing.pairToken, "Pixel 9")
        val hub = Hub()
        val shares = Shares(hub, { emptyList() }, { }, home, publish = false)
        val now = System.currentTimeMillis()
        shares.create("s1", "Fix the login redirect loop", control = true, minutes = 60, pin = "4821", maxViewers = 5)
        shares.create("s2", "Dark mode for settings", control = false, minutes = 15, pin = null, maxViewers = null)
        EventLog.add("10:41  ● Paired Pixel 9"); EventLog.add("10:42  ● Shared “Fix the login redirect loop” (can control) for 60 min")
        val ui = BridgeUi(
            "studio-pc", "https://192.168.1.2:8787", "D:\\projects\\flow", "AB12CD34EF56", listOf(ClaudeCode.AGENT), pairing,
            link = { pairing.link("https://192.168.1.2:8787", "AB12CD34EF56") },
            sessions = {
                listOf(
                    SessionInfo("s1", "Fix the login redirect loop", "D:\\projects\\flow", now - 60_000, ClaudeCode.AGENT),
                    SessionInfo("s2", "Dark mode for settings", "D:\\projects\\pocketcode", now - 3_600_000, ClaudeCode.AGENT),
                    SessionInfo("s3", "Write release notes", "D:\\projects\\pdf-app", now - 86_400_000, ClaudeCode.AGENT),
                )
            },
            hub, shares, SettingsStore(File(home, "settings.json")), home, startHidden = false,
        )
        for (dark in listOf(true, false)) for (page in Page.entries) {
            val scene = ImageComposeScene(1080, 740, Density(1f)) {
                MaterialTheme(colorScheme = if (dark) NordDark else NordLight) { Surface(color = MaterialTheme.colorScheme.background) { Shell(ui, page) } }
            }
            scene.render(0); Thread.sleep(300); scene.render(500_000_000); scene.render(1_000_000_000)
            File(out, "${if (dark) "dark" else "light"}-${page.name.lowercase()}.png").writeBytes(scene.render(2_000_000_000).encodeToData()!!.bytes)
            scene.close()
        }
        shares.close()
    }
}
