package dev.pocketcode.app

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.net.Inet4Address

/** Android 17+ gates the local network behind a runtime permission once an app targets SDK 37 (this one does). */
const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

fun Context.hasLocalNetwork(): Boolean =
    Build.VERSION.SDK_INT < 37 || checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** A bridge announcing itself on this Wi-Fi (`_pocketcode._tcp`); [pin] is its TLS key pin from the TXT record. */
data class Nearby(val name: String, val url: String, val pin: String?)

/** Bridges on the local network, live while the caller is on screen. Empty until [enabled]. */
@Suppress("DEPRECATION") // resolveService/host: the replacements are API 34+, minSdk is 26.
@Composable
fun rememberNearbyBridges(enabled: Boolean): List<Nearby> {
    val context = LocalContext.current
    var found by remember { mutableStateOf<Map<String, Nearby>>(emptyMap()) }
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val nsd = context.getSystemService(NsdManager::class.java)
        val main = Handler(Looper.getMainLooper())
        // Older Android resolves one service at a time, so queue them.
        val queue = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        fun next() {
            if (resolving) return
            val s = queue.removeFirstOrNull() ?: return
            resolving = true
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = main.post { resolving = false; next() }.let { }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host as? Inet4Address
                    val pin = info.attributes["p"]?.decodeToString()
                    main.post {
                        if (host != null) found = found + (info.serviceName to Nearby(info.serviceName, "https://${host.hostAddress}:${info.port}", pin))
                        resolving = false
                        next()
                    }
                }
            })
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) = main.post { queue += s; next() }.let { }
            override fun onServiceLost(s: NsdServiceInfo) = main.post { found = found - s.serviceName }.let { }
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        nsd.discoverServices("_pocketcode._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        onDispose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }
    return found.values.sortedBy { it.name }
}

/**
 * While the app is open, watches the Wi-Fi for paired bridges: one announcing the same TLS key at another address (the
 * computer got a new IP) is moved there, so its sessions reconnect without pairing again.
 */
@Composable
fun FollowMovedBridges() {
    val context = LocalContext.current
    val app = context.applicationContext as PocketApp
    val servers by app.store.servers.collectAsState(emptyList())
    val nearby = rememberNearbyBridges(context.hasLocalNetwork() && servers.any { !it.direct && it.pin != null })
    LaunchedEffect(nearby, servers) {
        nearby.forEach { n ->
            servers.firstOrNull { !it.direct && it.pin != null && it.pin == n.pin && it.url != n.url }?.let { app.store.moved(it.id, n.url) }
        }
    }
}
