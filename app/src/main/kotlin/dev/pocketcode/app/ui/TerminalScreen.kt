package dev.pocketcode.app.ui

import android.annotation.SuppressLint
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.composables.icons.lucide.R as Lucide
import dev.pocketcode.app.Pty
import dev.pocketcode.app.app
import dev.pocketcode.protocol.ProtocolJson
import io.ktor.http.HttpMethod
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * An OpenCode PTY on the phone: xterm.js in a WebView draws it, Kotlin carries the bytes over the bridge's
 * pinned-TLS WebSocket. Extra keys cover what phone keyboards lack (Esc, Tab, Ctrl, arrows).
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(serverId: String, sessionId: String?, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    val dir = remember { client.dirOf(sessionId) }
    val scope = rememberCoroutineScope()
    var ptys by remember { mutableStateOf<List<Pty>>(emptyList()) }
    var current by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Starting…") }
    var ready by remember { mutableStateOf(false) }
    var ctrl by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var font by remember { mutableIntStateOf(13) }
    val input = remember { Channel<String>(Channel.UNLIMITED) }
    var web by remember { mutableStateOf<WebView?>(null) }

    fun send(s: String) {
        // Sticky Ctrl turns the next letter into its control code, like Termux.
        val out = if (ctrl && s.length == 1 && s[0].isLetter()) { ctrl = false; (s[0].uppercaseChar().code - 64).toChar().toString() } else s
        input.trySend(out)
    }

    suspend fun reload() {
        ptys = client.ocGet<List<Pty>>("pty", dir)
    }

    suspend fun create(): String {
        val p = ProtocolJson.decodeFromJsonElement(Pty.serializer(), client.oc("pty", HttpMethod.Post, JsonObject(emptyMap()), dir))
        reload()
        return p.id
    }

    LaunchedEffect(Unit) {
        runCatching {
            reload()
            current = ptys.firstOrNull { it.status == "running" }?.id ?: create()
        }.onFailure { status = "Couldn't start a terminal: ${it.message}" }
    }

    // One socket per terminal; switching terminals restarts it and redraws from OpenCode's buffer.
    LaunchedEffect(current, ready) {
        val id = current ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        web?.evaluateJavascript("reset()", null)
        status = ""
        runCatching {
            client.pty(id, dir) {
                val writer = launch { for (s in input) outgoing.send(Frame.Text(s)) }
                try {
                    for (f in incoming) {
                        val bytes = when (f) {
                            is Frame.Text -> f.readBytes()
                            is Frame.Binary -> f.readBytes().takeUnless { it.firstOrNull() == 0.toByte() } ?: continue // 0x00 + JSON = control frame
                            else -> continue
                        }
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        web?.post { web?.evaluateJavascript("w('$b64')", null) }
                    }
                } finally {
                    writer.cancel()
                }
            }
            status = "Terminal closed"
        }.onFailure { status = "Disconnected: ${it.message}" }
    }

    val bridge = remember {
        object {
            @JavascriptInterface fun ready(cols: Int, rows: Int) { scope.launch { ready = true; resize(cols, rows) } }
            @JavascriptInterface fun input(d: String) = send(d)
            @JavascriptInterface fun resize(cols: Int, rows: Int) {
                val id = current ?: return
                scope.launch {
                    runCatching {
                        client.oc("pty/$id", HttpMethod.Put, buildJsonObject {
                            put("size", buildJsonObject { put("cols", cols); put("rows", rows) })
                        }, dir)
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) { onDispose { web?.destroy() } }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().imePadding()) {
        TopAppBar(
            title = {
                Column {
                    Text(ptys.firstOrNull { it.id == current }?.title ?: "Terminal", maxLines = 1)
                    Text(status.ifBlank { dir ?: "" }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), "Back") } },
            actions = {
                IconButton(onClick = { scope.launch { runCatching { current = create() }.onFailure { status = it.message ?: "Failed" } } }) {
                    Icon(painterResource(Lucide.drawable.lucide_ic_plus), "New terminal")
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(painterResource(Lucide.drawable.lucide_ic_ellipsis_vertical), "Terminal options") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        ptys.forEach { p ->
                            DropdownMenuItem(
                                text = { Text("${p.title}${if (p.status != "running") " (exited)" else ""}") },
                                leadingIcon = { if (p.id == current) Icon(painterResource(Lucide.drawable.lucide_ic_check), null) },
                                onClick = { menu = false; current = p.id },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Larger text") }, onClick = { font = (font + 1).coerceAtMost(22); web?.evaluateJavascript("setFont($font)", null) })
                        DropdownMenuItem(text = { Text("Smaller text") }, onClick = { font = (font - 1).coerceAtLeast(8); web?.evaluateJavascript("setFont($font)", null) })
                        DropdownMenuItem(text = { Text("Close this terminal", color = MaterialTheme.colorScheme.error) }, onClick = {
                            menu = false
                            val id = current ?: return@DropdownMenuItem
                            scope.launch {
                                runCatching { client.oc("pty/$id", HttpMethod.Delete, directory = dir); reload() }
                                current = ptys.firstOrNull { it.status == "running" }?.id
                                if (current == null) onBack()
                            }
                        })
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black),
        )
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    webViewClient = WebViewClient()
                    addJavascriptInterface(bridge, "Android")
                    loadUrl("file:///android_asset/term/index.html")
                    web = this
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        // A plain text box for commands: phone keyboards compose words instead of sending keys, which a terminal
        // page can miss. Enter sends the line and runs it; empty, it's just Enter (for prompts and pagers).
        var line by remember { mutableStateOf("") }
        fun run() { send(line + "\r"); line = "" }
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.OutlinedTextField(
                line, { line = it }, singleLine = true,
                placeholder = { Text("Type a command", fontFamily = Mono) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Send,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { run() }),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = ::run) { Icon(painterResource(Lucide.drawable.lucide_ic_corner_down_left), "Run") }
        }
        ExtraKeys(ctrl, onCtrl = { ctrl = !ctrl }, onKey = ::send)
    }
}

/** Keys phone keyboards don't have, as the escape sequences a terminal expects. */
@Composable
private fun ExtraKeys(ctrl: Boolean, onCtrl: () -> Unit, onKey: (String) -> Unit) {
    val keys = listOf(
        "Esc" to "\u001b", "Tab" to "\t", "Ctrl" to "", "↑" to "\u001b[A", "↓" to "\u001b[B", "←" to "\u001b[D", "→" to "\u001b[C",
        "|" to "|", "~" to "~", "/" to "/", "-" to "-", "Home" to "\u001b[H", "End" to "\u001b[F", "PgUp" to "\u001b[5~", "PgDn" to "\u001b[6~",
    )
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        keys.forEach { (label, seq) ->
            val on = label == "Ctrl" && ctrl
            Text(
                label,
                fontFamily = Mono,
                style = MaterialTheme.typography.labelLarge,
                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { if (label == "Ctrl") onCtrl() else onKey(seq) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }
    }
}
