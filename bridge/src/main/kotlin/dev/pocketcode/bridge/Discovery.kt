package dev.pocketcode.bridge

import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * Announces the bridge on the local network as `_pocketcode._tcp` so the app can list it without a QR.
 * The TXT record carries the TLS key pin; pairing still needs the six-digit code from this terminal.
 */
object Discovery {
    const val TYPE = "_pocketcode._tcp.local."

    fun announce(host: String, port: Int, name: String, pin: String): JmDNS? = runCatching {
        JmDNS.create(InetAddress.getByName(host), name).apply {
            registerService(ServiceInfo.create(TYPE, name, port, 0, 0, mapOf("p" to pin, "v" to VERSION)))
            Runtime.getRuntime().addShutdownHook(Thread { runCatching { close() } })
        }
    }.getOrNull()
}
