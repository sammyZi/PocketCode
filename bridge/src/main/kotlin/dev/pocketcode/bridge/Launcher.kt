package dev.pocketcode.bridge

import java.io.File
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Base64

private val windows = System.getProperty("os.name").startsWith("Windows")

/** Old Windows consoles default to code page 437, which garbles the QR's block characters. Switch this console to UTF-8. */
fun utf8Console() {
    if (windows) runCatching { ProcessBuilder("cmd", "/c", "chcp 65001 >nul").inheritIO().start().waitFor() }
}

/** An OpenCode server the bridge started itself, private to this machine and stopped with the bridge. */
class SpawnedOpenCode(val url: String, val password: String, private val process: Process) {
    fun stop() {
        process.descendants().forEach { it.destroy() }
        process.destroy()
    }

    companion object {
        /** Runs `opencode serve` on a free localhost port with a random password; logs go to [log]. */
        fun start(dir: File, log: File): SpawnedOpenCode {
            val port = ServerSocket(0).use { it.localPort }
            val password = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) })
            val cmd = listOf("opencode", "serve", "--hostname", "127.0.0.1", "--port", port.toString())
            // npm installs opencode as a .cmd shim on Windows, which only cmd can run.
            val process = ProcessBuilder(if (windows) listOf("cmd", "/c") + cmd else cmd)
                .directory(dir)
                .redirectErrorStream(true)
                .redirectOutput(log)
                .also { it.environment()["OPENCODE_SERVER_PASSWORD"] = password }
                .start()
            return SpawnedOpenCode("http://127.0.0.1:$port", password, process).also { oc -> Runtime.getRuntime().addShutdownHook(Thread(oc::stop)) }
        }
    }
}

/**
 * The address the phone should use: Tailscale if this machine has it, else the one on the default route
 * (the Wi-Fi/Ethernet adapter, not Hyper-V/VMware/WSL virtual ones), else any private address.
 */
fun reachableAddress(): String? {
    val v4 = NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
    v4.firstOrNull { val b = it.address; b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 64 }?.let { return it.hostAddress }
    // Connecting a UDP socket sends nothing; it only asks the OS which local address routes outward.
    runCatching { DatagramSocket().use { it.connect(InetAddress.getByName("8.8.8.8"), 53); it.localAddress } }.getOrNull()
        ?.takeIf { !it.isAnyLocalAddress && !it.isLoopbackAddress }?.let { return it.hostAddress }
    return v4.firstOrNull { it.isSiteLocalAddress }?.hostAddress
}

/**
 * Opens [url] in this computer's default browser. Some OAuth sign-ins redirect to a callback server
 * that OpenCode runs on localhost, so they have to finish here rather than on the phone.
 */
fun openInBrowser(url: String) {
    val os = System.getProperty("os.name").lowercase()
    val cmd = when {
        "win" in os -> listOf("rundll32", "url.dll,FileProtocolHandler", url) // no shell, so & in the URL is safe
        "mac" in os -> listOf("open", url)
        else -> listOf("xdg-open", url)
    }
    ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}

/**
 * Terminal styling in the app's Nord colours. Off when output isn't a terminal or NO_COLOR is set
 * (no-color.org). Windows Terminal, PowerShell and cmd on Windows 10+ all understand these codes.
 */
object Style {
    private val on = System.console() != null && System.getenv("NO_COLOR").isNullOrEmpty() && System.getenv("TERM") != "dumb"
    private fun sgr(code: String, s: String) = if (on) "\u001B[${code}m$s\u001B[0m" else s
    fun bold(s: String) = sgr("1", s)
    fun dim(s: String) = sgr("2", s)
    fun accent(s: String) = sgr("38;2;136;192;208", s) // Frost
    fun code(s: String) = sgr("1;38;2;235;203;139", s) // Aurora yellow, bold: the one thing to read out
    fun ok(s: String) = sgr("38;2;163;190;140", s) // Aurora green
    fun bad(s: String) = sgr("38;2;191;97;106", s) // Aurora red
}

/** A line in the bridge's running log: `  14:02  ✓ Paired Pixel 8`. */
fun event(message: String) {
    val time = java.time.LocalTime.now().withNano(0).toString().take(5)
    println("  ${Style.dim(time)}  $message")
    EventLog.add("$time  " + message.replace(Regex("\u001B\\[[0-9;]*m"), ""))
}

/** The bridge's recent events, for the desktop window's Activity page. */
object EventLog {
    val lines = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    fun add(line: String) = lines.update { (it + line).takeLast(1_000) }
    private inline fun <T> kotlinx.coroutines.flow.MutableStateFlow<T>.update(f: (T) -> T) { value = f(value) }
}
