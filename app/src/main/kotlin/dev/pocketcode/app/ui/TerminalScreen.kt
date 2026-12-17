package dev.pocketcode.app.ui

import android.annotation.SuppressLint
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ClipboardPaste
import com.composables.icons.lucide.CornerDownLeft
import com.composables.icons.lucide.Keyboard
import com.composables.icons.lucide.PanelLeft
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.X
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
    var alt by remember { mutableStateOf(false) }
    val input = remember { Channel<String>(Channel.UNLIMITED) }
    var web by remember { mutableStateOf<WebView?>(null) }
    // The page's size in characters. The page reports it before a terminal exists, so it's kept and sent on connect,
    // else the shell draws for 100 columns on a 45-column screen and typing lands off the right edge.
    var size by remember { mutableStateOf(0 to 0) }

    fun send(s: String) {
        // Sticky Ctrl turns the next letter into its control code, like Termux.
        var out = if (ctrl && s.length == 1 && s[0].isLetter()) { ctrl = false; (s[0].uppercaseChar().code - 64).toChar().toString() } else s
        if (alt) { alt = false; out = "\u001b" + out } // Alt: Esc before the key, as terminals take it
        tlog("send ${out.length} chars: ${out.take(40).map { if (it < ' ') "^" + (it.code + 64).toChar() else it.toString() }.joinToString("")}")
        input.trySend(out)
    }

    suspend fun sendSize(id: String, s: Pair<Int, Int>) {
        if (s.first <= 0) return
        runCatching {
            client.oc("pty/$id", HttpMethod.Put, buildJsonObject {
                put("size", buildJsonObject { put("cols", s.first); put("rows", s.second) })
            }, dir)
        }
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
            current = ptys.firstOrNull { it.status == "running" && !it.desktop }?.id ?: create()
        }.onFailure { status = "Couldn't start a terminal: ${it.message}" }
    }

    // The page says when it has measured itself; if it never does (a script error, a WebView that never lays out),
    // connect anyway after 4 s at the bridge's default size rather than sit on "Starting…".
    LaunchedEffect(current) {
        if (current == null || ready) return@LaunchedEffect
        kotlinx.coroutines.delay(4_000)
        if (!ready) { tlog("page never said ready; connecting anyway"); ready = true }
    }

    // One socket per terminal; switching terminals restarts it and redraws from OpenCode's buffer.
    LaunchedEffect(current, ready) {
        val id = current ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        tlog("connect $id size=$size")
        web?.evaluateJavascript("reset()", null)
        status = ""
        sendSize(id, size)
        runCatching {
            client.pty(id, dir) {
                tlog("socket open")
                var got = 0L
                val writer = launch { for (s in input) { outgoing.send(Frame.Text(s)); tlog("sent frame") } }
                try {
                    for (f in incoming) {
                        val bytes = when (f) {
                            is Frame.Text -> f.readBytes()
                            is Frame.Binary -> f.readBytes().takeUnless { it.firstOrNull() == 0.toByte() } ?: continue // 0x00 + JSON = control frame
                            else -> continue
                        }
                        got += bytes.size
                        tlog("got ${bytes.size} bytes (total $got): ${String(bytes).take(60).replace("\u001b", "\\e").replace("\r", "\\r").replace("\n", "\\n")}")
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        web?.post { web?.evaluateJavascript("w('$b64')", null) }
                    }
                } finally {
                    writer.cancel()
                }
            }
            status = "Terminal closed"
            tlog("socket closed")
        }.onFailure { status = "Disconnected: ${it.message}"; tlog("socket failed: $it") }
    }

    val bridge = remember {
        object {
            @JavascriptInterface fun ready(cols: Int, rows: Int) { scope.launch { size = cols to rows; ready = true } }
            @JavascriptInterface fun input(d: String) = send(d)
            @JavascriptInterface fun log(m: String) { tlog("page: $m") }
            @JavascriptInterface fun resize(cols: Int, rows: Int) {
                tlog("resize $cols x $rows")
                scope.launch { size = cols to rows; current?.let { sendSize(it, size) } }
            }
        }
    }

    DisposableEffect(Unit) { onDispose { web?.destroy() } }

    val drawer = androidx.compose.material3.rememberDrawerState(androidx.compose.material3.DrawerValue.Closed)
    androidx.activity.compose.BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun pick(id: String) { current = id; scope.launch { drawer.close() } }
    // Termux's layout: the terminal edge to edge, sessions in a drawer from the left, two rows of extra keys below.
    androidx.compose.material3.ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = true,
        drawerContent = {
            androidx.compose.material3.ModalDrawerSheet(drawerContainerColor = Color(0xFF1C1B1A), modifier = Modifier.width(300.dp)) {
                LaunchedEffect(drawer.isOpen) { if (drawer.isOpen) runCatching { reload() } }
                Text("Sessions", style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.padding(16.dp))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
                    val (desktop, own) = ptys.partition { it.desktop }
                    items(own.size) { i -> SessionRow(own[i], i + 1, own[i].id == current) { pick(own[i].id) } }
                    if (desktop.isNotEmpty()) item {
                        Text("Open on this computer", style = MaterialTheme.typography.labelLarge, color = Color(0xFFA7A4A3),
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
                    }
                    items(desktop.size) { i -> SessionRow(desktop[i], null, desktop[i].id == current) { pick(desktop[i].id) } }
                }
                HorizontalDivider(color = Color(0xFF343130))
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DrawerAction(Lucide.Plus, "New") {
                        scope.launch { runCatching { pick(create()) }.onFailure { status = it.message ?: "Failed" } }
                    }
                    DrawerAction(Lucide.Keyboard, "Keyboard") {
                        scope.launch { drawer.close() }
                        web?.let { w -> w.requestFocus(); w.evaluateJavascript("term.focus()", null)
                            (w.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(w, 0) }
                    }
                    DrawerAction(Lucide.ClipboardPaste, "Paste") { clipboard.getText()?.text?.let(::send); scope.launch { drawer.close() } }
                    DrawerAction(Lucide.X, "Close") {
                        val id = current ?: return@DrawerAction
                        scope.launch {
                            runCatching { client.oc("pty/$id", HttpMethod.Delete, directory = dir); reload() }
                            current = ptys.firstOrNull { it.status == "running" && !it.desktop }?.id
                            if (current == null) onBack() else drawer.close()
                        }
                    }
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().background(Color(0xFF161514)).statusBarsPadding().navigationBarsPadding().imePadding()) {
            // A slim bar: the way back, and the sessions drawer for anyone who doesn't know to swipe from the edge.
            Row(Modifier.fillMaxWidth().height(44.dp).background(Color(0xFF100F0F)), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back", tint = Color.White, modifier = Modifier.size(20.dp)) }
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { scope.launch { drawer.open() } }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(rememberVectorPainter(Lucide.PanelLeft), "Sessions", tint = Color.White, modifier = Modifier.size(18.dp))
                    val p = ptys.firstOrNull { it.id == current }
                    Text(p?.let { if (it.desktop) it.title else "Terminal ${ptys.filter { o -> !o.desktop }.indexOf(it) + 1}" } ?: "Terminal",
                        color = Color.White, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Text("${ptys.size}", color = Color.Black, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.background(Color(0xFFA0B5EB), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 1.dp))
                }
                IconButton(onClick = { scope.launch { runCatching { pick(create()) }.onFailure { status = it.message ?: "Failed" } } }) {
                    Icon(rememberVectorPainter(Lucide.Plus), "New session", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            if (status.isNotBlank()) Text(status, color = Color(0xFFECDA98), fontFamily = Mono, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.fillMaxWidth().background(Color(0xFF1C1B1A)).padding(horizontal = 8.dp, vertical = 4.dp))
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        // Fill the space Compose gives it: as wrap-content (Compose's default) the page's height is its
                        // content's, so "100%" comes out one line tall.
                        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                        setBackgroundColor(android.graphics.Color.BLACK)
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        webViewClient = WebViewClient()
                        addJavascriptInterface(bridge, "Android")
                        loadUrl("file:///android_asset/term/index.html")
                        web = this
                    }
                },
                // Any change of the view's size (keyboard, drawer, rotation) re-measures the terminal in characters.
                modifier = Modifier.weight(1f).fillMaxWidth().onSizeChanged { web?.evaluateJavascript("window.fitNow && fitNow()", null) },
            )
            // Swipe the keys left for a text box, like Termux: what the phone's keyboard composes goes in whole.
            val pager = androidx.compose.foundation.pager.rememberPagerState { 2 }
            androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxWidth().height(80.dp)) { page ->
                if (page == 0) ExtraKeys(ctrl, alt, onCtrl = { ctrl = !ctrl }, onAlt = { alt = !alt }, onKey = ::send)
                else {
                    var line by remember { mutableStateOf("") }
                    fun run() { send(line + "\r"); line = "" }
                    Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.text.BasicTextField(
                            line, { line = it }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono, color = Color.White),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii,
                                imeAction = androidx.compose.ui.text.input.ImeAction.Send,
                            ),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { run() }),
                            decorationBox = { inner ->
                                Box(Modifier.fillMaxWidth().background(Color(0xFF2A2827), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 10.dp)) {
                                    if (line.isEmpty()) Text("Text input", color = Color(0xFF797776), fontFamily = Mono)
                                    inner()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = ::run) { Icon(rememberVectorPainter(Lucide.CornerDownLeft), "Run", tint = Color.White) }
                    }
                }
            }
        }
    }
}

/** The terminal's own trail in the phone's log (tag PocketTerm), to look into what a session did. */
private fun tlog(m: String) { android.util.Log.i("PocketTerm", m) }

@Composable
private fun SessionRow(p: Pty, number: Int?, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(if (selected) Color(0xFF343130) else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(if (number != null) "[$number] ${p.command.ifBlank { "shell" }}" else p.title, color = Color.White, fontFamily = Mono,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        val sub = if (p.status != "running") "exited" else p.cwd
        if (sub.isNotBlank()) Text(sub, color = Color(0xFFA7A4A3), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun DrawerAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(rememberVectorPainter(icon), null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, color = Color(0xFFCECAC8), style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/**
 * Termux's extra keys, its default two rows: what phone keyboards lack, as the escape sequences a terminal expects.
 * Ctrl and Alt stick for the next key and light up meanwhile.
 */
@Composable
private fun ExtraKeys(ctrl: Boolean, alt: Boolean, onCtrl: () -> Unit, onAlt: () -> Unit, onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("ESC" to "\u001b", "/" to "/", "-" to "-", "HOME" to "\u001b[H", "↑" to "\u001b[A", "END" to "\u001b[F", "PGUP" to "\u001b[5~"),
        listOf("TAB" to "\t", "CTRL" to "", "ALT" to "", "←" to "\u001b[D", "↓" to "\u001b[B", "→" to "\u001b[C", "PGDN" to "\u001b[6~"),
    )
    Column(Modifier.fillMaxSize().background(Color(0xFF161514))) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                row.forEach { (label, seq) ->
                    val on = (label == "CTRL" && ctrl) || (label == "ALT" && alt)
                    Box(
                        Modifier.weight(1f).fillMaxSize().clickable {
                            when (label) { "CTRL" -> onCtrl(); "ALT" -> onAlt(); else -> onKey(seq) }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, fontFamily = Mono, style = MaterialTheme.typography.labelLarge,
                            color = if (on) Color(0xFFA0B5EB) else Color(0xFFF6F3F1), maxLines = 1)
                    }
                }
            }
        }
    }
}
