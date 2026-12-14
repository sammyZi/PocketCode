package dev.pocketcode.bridge

import dev.pocketcode.protocol.ProtocolJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** The desktop window's choices, kept in ~/.pocketcode/settings.json. */
@Serializable
data class Settings(
    /** "system", "light" or "dark". */
    val theme: String = "system",
    /** Closing the window leaves the bridge running in the tray (where the desktop has one). */
    val closeToTray: Boolean = true,
    /** How long a new share link lasts unless you pick another length. */
    val shareMinutes: Int = 60,
    /** Phones reach this computer through a Cloudflare tunnel too, away from its Wi-Fi. */
    val remote: Boolean = false,
)

class SettingsStore(private val file: File) {
    private val _state = MutableStateFlow(runCatching { ProtocolJson.decodeFromString(Settings.serializer(), file.readText()) }.getOrDefault(Settings()))
    val state: StateFlow<Settings> = _state

    fun update(f: (Settings) -> Settings) {
        _state.value = f(_state.value)
        runCatching { file.writeText(ProtocolJson.encodeToString(Settings.serializer(), _state.value)) }
    }
}

/**
 * Start the bridge when you log in: a Run key on Windows, a LaunchAgent on macOS, an autostart entry on Linux. Only the
 * installed bridge can do this (a `gradlew run` has no program of its own to start).
 */
object Autostart {
    private val os = System.getProperty("os.name").lowercase()
    private const val KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private val plist = File(System.getProperty("user.home"), "Library/LaunchAgents/dev.pocketcode.bridge.plist")
    private val desktop = File(System.getProperty("user.home"), ".config/autostart/pocketcode.desktop")

    /** The installed bridge program, or null when running from a JDK (a build, a test). */
    val program: String? = ProcessHandle.current().info().command().orElse(null)
        ?.takeUnless { File(it).name.lowercase().let { n -> n == "java" || n == "java.exe" || n == "javaw.exe" } }

    fun isOn(): Boolean = when {
        "win" in os -> runCatching { ProcessBuilder("reg", "query", KEY, "/v", "PocketCode").start().waitFor() == 0 }.getOrDefault(false)
        "mac" in os -> plist.exists()
        else -> desktop.exists()
    }

    /** Starts the bridge minimized, in [dir], at every login (or stops doing so). */
    fun set(on: Boolean, dir: String) {
        val exe = program ?: error("Start at login works with the installed bridge")
        when {
            "win" in os -> {
                val cmd = if (on) listOf("reg", "add", KEY, "/v", "PocketCode", "/t", "REG_SZ", "/d", "\"$exe\" --minimized --dir \"$dir\"", "/f")
                    else listOf("reg", "delete", KEY, "/v", "PocketCode", "/f")
                check(ProcessBuilder(cmd).start().waitFor() == 0) { "Windows didn't accept the change" }
            }
            "mac" in os -> if (!on) plist.delete() else {
                plist.parentFile.mkdirs()
                fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
                plist.writeText("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>dev.pocketcode.bridge</string>
<key>ProgramArguments</key><array><string>${x(exe)}</string><string>--minimized</string><string>--dir</string><string>${x(dir)}</string></array>
<key>RunAtLoad</key><true/>
</dict></plist>
""")
            }
            else -> if (!on) desktop.delete() else {
                desktop.parentFile.mkdirs()
                desktop.writeText("[Desktop Entry]\nType=Application\nName=PocketCode\nExec=\"$exe\" --minimized --dir \"$dir\"\nX-GNOME-Autostart-enabled=true\n")
            }
        }
    }
}
