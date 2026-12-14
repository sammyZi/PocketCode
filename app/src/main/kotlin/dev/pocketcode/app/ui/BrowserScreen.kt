package dev.pocketcode.app.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.RotateCw
import dev.pocketcode.app.app
import kotlinx.coroutines.runBlocking

private val loopback = setOf("localhost", "127.0.0.1", "[::1]", "::1", "0.0.0.0")

/**
 * The computer's dev servers on the phone, like Claude Code Desktop's browser: `localhost` here means the computer,
 * every request goes through the bridge. Other addresses load straight from the internet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(serverId: String, sessionId: String?, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    val dir = remember { client.dirOf(sessionId) }
    var servers by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var address by rememberSaveable { mutableStateOf("http://localhost:3000") }
    var loading by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(Unit) {
        runCatching { servers = client.previewServers(dir) }
        servers.firstOrNull()?.let { address = it.second; web?.loadUrl(it.second) }
    }
    // Asked at the time of the press: the page's history changes without the screen recomposing.
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onBack() }
    DisposableEffect(Unit) { onDispose { web?.destroy() } }

    fun go(to: String) {
        val u = to.trim().let { if ("://" in it) it else "http://$it" }
        address = u
        web?.loadUrl(u)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                OutlinedTextField(
                    address, { address = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go(address) }),
                    modifier = Modifier.fillMaxWidth().padding(end = Space.xs),
                )
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
            actions = { IconButton(onClick = { web?.reload() }) { Icon(rememberVectorPainter(Lucide.RotateCw), "Reload") } },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (servers.isNotEmpty()) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) { servers.forEach { (name, url) -> AssistChip(onClick = { go(url) }, label = { Text(name) }) } }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // Fill the space Compose gives it: as wrap-content (Compose's default) the page's height is its
                        // content's, so "100%" comes out one line tall.
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) { loading = true; address = url }
                            override fun onPageFinished(view: WebView, url: String) { loading = false }
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                val url = request.url
                                if (url.host?.lowercase() !in loopback || request.method != "GET") return null
                                return runCatching { fetch(url.toString(), request.requestHeaders) }.getOrElse {
                                    WebResourceResponse("text/plain", "utf-8", 502, "Bad Gateway", emptyMap(), (it.message ?: "Couldn't reach it").byteInputStream())
                                }
                            }
                            /** Through the bridge, following redirects (the WebView won't for a response given to it). */
                            private fun fetch(start: String, headers: Map<String, String>): WebResourceResponse {
                                var url = start
                                repeat(5) {
                                    val cookies = CookieManager.getInstance().getCookie(url)
                                    val p = runBlocking { client.preview(url, headers + listOfNotNull(cookies?.let { "Cookie" to it })) }
                                    p.headers.filter { it.first.equals("set-cookie", true) }.forEach { CookieManager.getInstance().setCookie(url, it.second) }
                                    val next = p.headers.firstOrNull { it.first.equals("location", true) }?.second
                                    if (p.status in 300..399 && next != null) { url = java.net.URI(url).resolve(next).toString(); return@repeat }
                                    val type = p.type?.substringBefore(';')?.trim() ?: "application/octet-stream"
                                    val charset = p.type?.substringAfter("charset=", "")?.trim()?.ifEmpty { null } ?: "utf-8"
                                    val keep = p.headers.filterNot { it.first.lowercase() in setOf("set-cookie", "location", "content-type", "content-length", "transfer-encoding", "content-encoding") }.toMap()
                                    return WebResourceResponse(type, charset, p.status, p.reason.ifBlank { "OK" }, keep, p.body.inputStream())
                                }
                                error("Too many redirects")
                            }
                        }
                        loadUrl(address)
                        web = this
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}
