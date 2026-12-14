package dev.pocketcode.bridge

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.composables.icons.lucide.Activity
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Clock
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.ExternalLink
import com.composables.icons.lucide.Eye
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.FolderOpen
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.Laptop
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MessagesSquare
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.QrCode
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.ScrollText
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.ShieldCheck
import com.composables.icons.lucide.Smartphone
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.TriangleAlert
import com.composables.icons.lucide.UserX
import com.composables.icons.lucide.Users
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.pocketcode.protocol.EventType
import dev.pocketcode.protocol.SessionInfo
import dev.pocketcode.protocol.SessionStatus
import dev.pocketcode.protocol.payload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.system.exitProcess

/** Everything the window shows and does, handed over by main() once the bridge is up. */
class BridgeUi(
    val name: String,
    val baseUrl: String,
    val dir: String,
    val keyPin: String,
    val apps: List<String>,
    val pairing: Pairing,
    val link: () -> String,
    val sessions: suspend () -> List<SessionInfo>,
    val hub: Hub,
    val shares: Shares,
    val settings: SettingsStore,
    val home: File,
    val startHidden: Boolean,
)

/** True when a window can be shown: a desktop session, not SSH or a server, and not turned off with --no-gui. */
fun canShowWindow(opts: Map<String, String?>): Boolean =
    "no-gui" !in opts && !java.awt.GraphicsEnvironment.isHeadless() && System.getenv("SSH_CONNECTION") == null

/** Opens the window (and the tray icon where there is one). Returns when the user quits. */
fun runWindow(ui: BridgeUi) = application {
    val settings by ui.settings.state.collectAsState()
    val tray = isTraySupported
    var visible by remember { mutableStateOf(!(ui.startHidden && tray)) }
    val icon = rememberVectorPainter(AppIcon)
    fun quit() { ui.shares.close(); exitApplication(); exitProcess(0) }
    if (tray) Tray(icon, tooltip = "PocketCode bridge · ${ui.name}", onAction = { visible = true }) {
        Item("Open PocketCode", onClick = { visible = true })
        Item("Quit", onClick = ::quit)
    }
    Window(
        onCloseRequest = { if (tray && settings.closeToTray) visible = false else quit() },
        visible = visible,
        title = "PocketCode",
        icon = icon,
        state = rememberWindowState(size = DpSize(1080.dp, 740.dp)),
    ) {
        window.minimumSize = java.awt.Dimension(820, 600)
        val dark = when (settings.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
        MaterialTheme(colorScheme = if (dark) NordDark else NordLight) {
            Surface(color = MaterialTheme.colorScheme.background) { Shell(ui) }
        }
    }
}

internal enum class Page(val label: String, val icon: ImageVector) {
    Pair("Pair", Lucide.QrCode), Devices("Devices", Lucide.Smartphone), Sessions("Sessions", Lucide.MessagesSquare),
    Sharing("Sharing", Lucide.Share2), Activity("Activity", Lucide.ScrollText), Settings("Settings", Lucide.Settings),
}

@Composable
internal fun Shell(ui: BridgeUi, start: Page = Page.Pair) {
    var page by remember { mutableStateOf(start) }
    var sharing by remember { mutableStateOf<SessionInfo?>(null) }
    val shares by ui.shares.all.collectAsState()
    // Which sessions are working right now, from the bridge's own events.
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(Unit) {
        ui.hub.events.collect { e ->
            if (e.type == EventType.SESSION_STATUS && e.sessionId != null) busy[e.sessionId!!] = runCatching { e.payload<SessionStatus>().busy }.getOrDefault(false)
        }
    }
    Row(Modifier.fillMaxSize()) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, header = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 18.dp, bottom = 12.dp)) {
                Logo(40.dp)
            }
        }) {
            Page.entries.forEach { p ->
                NavigationRailItem(
                    selected = page == p, onClick = { page = p }, label = { Text(p.label) },
                    icon = {
                        if (p == Page.Sharing && shares.isNotEmpty()) BadgedBox(badge = { Badge { Text("${shares.size}") } }) { Icon(p.icon, null) }
                        else Icon(p.icon, null)
                    },
                )
            }
            Spacer(Modifier.weight(1f))
            Text("v$VERSION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 14.dp))
        }
        AnimatedContent(page, transitionSpec = { fadeIn() togetherWith fadeOut() }, modifier = Modifier.fillMaxSize()) { p ->
            when (p) {
                Page.Pair -> PairPage(ui)
                Page.Devices -> DevicesPage(ui)
                Page.Sessions -> SessionsPage(ui, busy) { sharing = it }
                Page.Sharing -> SharingPage(ui) { page = Page.Sessions }
                Page.Activity -> ActivityPage(ui)
                Page.Settings -> SettingsPage(ui)
            }
        }
    }
    sharing?.let { s -> ShareDialog(ui, s, onDismiss = { sharing = null }) { sharing = null; page = Page.Sharing } }
}

// ——— Pages ———

@Composable
private fun PageFrame(title: String, subtitle: String, actions: @Composable RowScope.() -> Unit = {}, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        Spacer(Modifier.height(22.dp))
        Column(
            (if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).widthIn(max = 980.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
        )
    }
}

@Composable
private fun PairPage(ui: BridgeUi) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    // The QR and code change after each pairing and on "New code": read them fresh every tick.
    val link = remember(now / 1_000) { ui.link() }
    val code = ui.pairing.code
    val left = 10 * 60_000L - (now - ui.pairing.issuedAt)
    val clipboard = LocalClipboardManager.current
    PageFrame("Pair a phone", "Scan the code in the PocketCode app, or pick ${ui.name} under On this Wi-Fi and type the six digits.") {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Panel(Modifier.width(340.dp)) {
                Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(18.dp), contentAlignment = Alignment.Center) {
                    if (left > 0) Qr(link, Modifier.fillMaxSize())
                    else Text("Code expired", color = Color(0xFF2E3440), style = MaterialTheme.typography.titleMedium)
                }
                Text("Open PocketCode on your phone, tap Add computer and scan.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Panel {
                    Label("Or type this code")
                    Text(Pairing.spaced(code), fontFamily = FontFamily.Monospace, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp,
                        color = if (left > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Lucide.Clock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (left > 0) "Works for ${clock(left)}, and for one phone" else "Expired. Make a new one to pair.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = { ui.pairing.rotatePairToken(); now = System.currentTimeMillis() }) {
                            Icon(Lucide.RefreshCw, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("New code")
                        }
                    }
                    if (left in 1..60_000) LinearProgressIndicator(progress = { left / 60_000f }, Modifier.fillMaxWidth())
                }
                Panel {
                    Fact(Lucide.Laptop, "Computer", ui.name)
                    Fact(Lucide.Globe, "Address", ui.baseUrl) { clipboard.setText(AnnotatedString(ui.baseUrl)) }
                    Fact(Lucide.Folder, "New sessions start in", ui.dir) { openFolder(File(ui.dir)) }
                    Fact(Lucide.ShieldCheck, "Key", ui.keyPin.take(8) + "  (the app shows this too; they must match)")
                    Fact(Lucide.Activity, "Apps", ui.apps.joinToString(", ") { if (it == ClaudeCode.AGENT) "Claude Code" else "OpenCode" }.ifEmpty { "none" })
                }
                Hint(Lucide.Smartphone, "The phone and this computer need the same Wi-Fi, or Tailscale on both. To show a session to a friend anywhere, use Sharing.")
            }
        }
    }
}

@Composable
private fun DevicesPage(ui: BridgeUi) {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } }
    val devices = remember(tick) { ui.pairing.devices.sortedByDescending { it.pairedAt } }
    var revoking by remember { mutableStateOf<Device?>(null) }
    PageFrame("Paired devices", "Phones that can use this computer. Remove one and it has to pair again.") {
        if (devices.isEmpty()) Empty(Lucide.Smartphone, "No phones yet", "Pair one from the Pair page.")
        devices.forEach { d ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    IconBubble(Lucide.Smartphone)
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = MaterialTheme.typography.titleMedium)
                        Text("Paired ${ago(runCatching { java.time.Instant.parse(d.pairedAt).toEpochMilli() }.getOrDefault(0))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = { revoking = d }) { Icon(Lucide.Trash2, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Remove") }
                }
            }
        }
    }
    revoking?.let { d ->
        AlertDialog(
            onDismissRequest = { revoking = null },
            title = { Text("Remove ${d.name}?") }, text = { Text("It loses access to this computer at once. Pair it again to use it.") },
            confirmButton = { Button(onClick = { ui.pairing.revoke(d.name); event(Style.dim("●") + " Removed ${d.name}"); revoking = null; tick++ }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SessionsPage(ui: BridgeUi, busy: Map<String, Boolean>, onShare: (SessionInfo) -> Unit) {
    var list by remember { mutableStateOf<List<SessionInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) {
        runCatching { withContext(Dispatchers.IO) { ui.sessions() } }.onSuccess { list = it.sortedByDescending { s -> s.updatedAt }; error = null }.onFailure { error = it.message }
    }
    PageFrame("Sessions", "Your coding sessions on this computer. Share one to let a friend watch or help over the internet.", actions = {
        OutlinedTextField(query, { query = it }, placeholder = { Text("Search") }, singleLine = true, modifier = Modifier.width(240.dp))
        IconButton(onClick = { reload++ }) { Icon(Lucide.RefreshCw, "Refresh") }
    }) {
        error?.let { Hint(Lucide.TriangleAlert, "Couldn't list sessions: $it") }
        if (list == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        val shown = list.orEmpty().filter { query.isBlank() || it.title.contains(query, true) || it.directory.contains(query, true) }.take(80)
        if (list != null && shown.isEmpty()) Empty(Lucide.MessagesSquare, if (query.isBlank()) "No sessions yet" else "Nothing matches “$query”", "Start one from the phone app.")
        shown.forEach { s ->
            val working = busy[s.id] == true
            Panel(accent = if (working) MaterialTheme.colorScheme.primary else null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (working) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                    Column(Modifier.weight(1f)) {
                        Text(s.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(if (working) "Working" else null, File(s.directory).name, ago(s.updatedAt), if (s.agent == ClaudeCode.AGENT) "Claude Code" else "OpenCode").joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    IconButton(onClick = { openFolder(File(s.directory)) }) { Icon(Lucide.FolderOpen, "Open folder") }
                    FilledTonalButton(onClick = { onShare(s) }) { Icon(Lucide.Share2, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Share") }
                }
            }
        }
    }
}

@Composable
private fun SharingPage(ui: BridgeUi, onPick: () -> Unit) {
    val shares by ui.shares.all.collectAsState()
    val state by ui.shares.tunnel.state.collectAsState()
    val url by ui.shares.tunnel.url.collectAsState()
    val message by ui.shares.tunnel.message.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    PageFrame("Sharing", "Live links to a session, for anyone you send them to. Each link ends on its own when its time runs out.", actions = {
        Button(onClick = onPick) { Icon(Lucide.Plus, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Share a session") }
    }) {
        if (shares.isNotEmpty()) Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val color = when (state) { Tunnel.State.ON -> Green; Tunnel.State.FAILED -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.primary }
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Column(Modifier.weight(1f)) {
                    Text(when (state) { Tunnel.State.ON -> "Public link is open"; Tunnel.State.STARTING -> "Opening a public link…"; Tunnel.State.FAILED -> "The public link isn't open"; Tunnel.State.OFF -> "Not shared" },
                        style = MaterialTheme.typography.titleSmall)
                    Text(message ?: url ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                if (state == Tunnel.State.FAILED) FilledTonalButton(onClick = {
                    scope.launch(Dispatchers.IO) { runCatching { ui.shares.reconnect() } }
                }) { Text("Reconnect") }
            }
            if (state == Tunnel.State.STARTING) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (shares.isEmpty()) Empty(Lucide.Share2, "Nothing is shared", "Pick a session and choose who can watch or help, for how long, and with an optional PIN.")
        shares.forEach { s ->
            val link = ui.shares.url(s)
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconBubble(if (s.control) Lucide.Users else Lucide.Eye)
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Chip(if (s.control) "Can control" else "Watch only", if (s.control) Amber else MaterialTheme.colorScheme.primary)
                            Chip("⏱ ${clock(s.expiresAt - now)} left", MaterialTheme.colorScheme.onSurfaceVariant)
                            if (s.pin != null) Chip("PIN ${s.pin}", MaterialTheme.colorScheme.onSurfaceVariant)
                            if (s.maxViewers != null) Chip("Up to ${s.maxViewers}", MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = { ui.shares.extend(s.token, 30) }) { Text("+30 min") }
                    OutlinedButton(onClick = { ui.shares.stop(s.token) }) { Text("Stop sharing") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                SelectionContainer(Modifier.weight(1f)) {
                                    Text(link ?: "Waiting for the public link…", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(enabled = link != null, onClick = { clipboard.setText(AnnotatedString(link!!)) }) { Icon(Lucide.Copy, "Copy link", Modifier.size(18.dp)) }
                                IconButton(enabled = link != null, onClick = { openInBrowser(link!!) }) { Icon(Lucide.ExternalLink, "Open", Modifier.size(18.dp)) }
                            }
                        }
                        Label(if (s.viewers.isEmpty()) "No one is watching yet" else "Watching now (${s.viewers.size})")
                        s.viewers.forEach { v ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                                    Text(v.name.take(1).uppercase(), style = MaterialTheme.typography.labelLarge)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(v.name, style = MaterialTheme.typography.bodyMedium)
                                    Text("joined ${ago(v.since)} · ${v.from}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { ui.shares.kick(v.id) }) { Icon(Lucide.UserX, "Remove ${v.name}", Modifier.size(18.dp)) }
                            }
                        }
                    }
                    if (link != null) Box(Modifier.size(132.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp)) { Qr(link, Modifier.fillMaxSize()) }
                }
            }
        }
        Hint(Lucide.Lock, "Anyone with a link can see that session's messages, commands and file changes while it's shared: secrets in them too. " +
            "Links go through Cloudflare's free quick tunnel; your phone's own connection is never exposed.")
    }
}

@Composable
private fun ActivityPage(ui: BridgeUi) {
    val lines by EventLog.lines.collectAsState()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1) }
    PageFrame("Activity", "What the bridge has been doing since it started.", scroll = false, actions = {
        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(lines.joinToString("\n"))) }) { Icon(Lucide.Copy, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Copy") }
        OutlinedButton(onClick = { openFolder(ui.home) }) { Icon(Lucide.FolderOpen, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Logs folder") }
    }) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            if (lines.isEmpty()) Empty(Lucide.ScrollText, "Quiet so far", "Pairings, viewers and errors show up here.")
            else SelectionContainer {
                LazyColumn(state = listState, modifier = Modifier.padding(16.dp)) {
                    items(lines) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(ui: BridgeUi) {
    val s by ui.settings.state.collectAsState()
    var autostart by remember { mutableStateOf(Autostart.isOn()) }
    var autostartError by remember { mutableStateOf<String?>(null) }
    var update by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PageFrame("Settings", "How the bridge looks and behaves on this computer.") {
        Panel {
            Label("Appearance")
            SingleChoiceSegmentedButtonRow {
                listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEachIndexed { i, (id, label) ->
                    SegmentedButton(s.theme == id, { ui.settings.update { it.copy(theme = id) } }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
                }
            }
        }
        Panel {
            Toggle("Keep running when the window closes", if (isTraySupported) "The bridge stays in the tray so your phone stays connected." else "This desktop has no tray, so closing the window stops the bridge.",
                s.closeToTray && isTraySupported, enabled = isTraySupported) { on -> ui.settings.update { it.copy(closeToTray = on) } }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Toggle("Start when I log in", autostartError ?: if (Autostart.program == null) "Works with the installed bridge." else "Starts minimized, ready for your phone.",
                autostart, enabled = Autostart.program != null) { on ->
                runCatching { Autostart.set(on, ui.dir) }.onSuccess { autostart = on; autostartError = null }.onFailure { autostartError = it.message }
            }
        }
        Panel {
            Label("New share links last")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 60, 240, 1440).forEach { m -> FilterChip(s.shareMinutes == m, { ui.settings.update { it.copy(shareMinutes = m) } }, label = { Text(minutes(m)) }) }
            }
        }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("PocketCode bridge $VERSION", style = MaterialTheme.typography.titleSmall)
                    Text(update ?: "Pairing keys and settings are in ${ui.home.path}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(enabled = !checking, onClick = {
                    checking = true
                    scope.launch { update = withContext(Dispatchers.IO) { latestRelease() }; checking = false }
                }) { Icon(Lucide.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text(if (checking) "Checking…" else "Check for updates") }
            }
        }
    }
}

@Composable
private fun ShareDialog(ui: BridgeUi, session: SessionInfo, onDismiss: () -> Unit, onShared: () -> Unit) {
    val defaults = ui.settings.state.value
    var control by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf(defaults.shareMinutes) }
    var pin by remember { mutableStateOf("") }
    var max by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Lucide.Share2, null) },
        title = { Text("Share “${session.title.ifBlank { "Untitled" }}”") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("They can")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(!control, { control = false }, SegmentedButtonDefaults.itemShape(0, 2), icon = { Icon(Lucide.Eye, null, Modifier.size(16.dp)) }) { Text("Watch only") }
                        SegmentedButton(control, { control = true }, SegmentedButtonDefaults.itemShape(1, 2), icon = { Icon(Lucide.Users, null, Modifier.size(16.dp)) }) { Text("Watch and help") }
                    }
                    Text(if (control) "They can send messages, stop a turn and allow or reject commands (never “always allow”)." else "They see the chat, commands and file changes live, and can't change anything.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("For")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15, 60, 240, 1440).forEach { m -> FilterChip(minutes == m, { minutes = m }, label = { Text(minutes(m)) }) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("Viewers")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1 to "Just one", 5 to "Up to 5", null to "No limit").forEach { (n, l) -> FilterChip(max == n, { max = n }, label = { Text(l) }) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pin, { v -> pin = v.filter(Char::isDigit).take(8) }, label = { Text("PIN (optional)") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(onClick = { pin = Pairing.newCode().take(4) }) { Text("Make one") }
                }
                Hint(Lucide.TriangleAlert, "Anyone with the link sees what this session shows, including any secrets in it.")
            }
        },
        confirmButton = {
            Button(onClick = { ui.shares.create(session.id, session.title, control, minutes, pin.takeIf { it.length >= 4 }, max); onShared() }) { Text("Share") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ——— Pieces ———

@Composable
private fun Panel(modifier: Modifier = Modifier, accent: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = accent?.copy(alpha = 0.08f)?.let { androidx.compose.ui.graphics.lerp(cs.surfaceContainerLow, it, 0.6f) } ?: cs.surfaceContainerLow,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier.fillMaxWidth().then(if (accent != null) Modifier.border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(22.dp)) else Modifier),
    ) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
}

@Composable
private fun Label(text: String) = Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Fact(icon: ImageVector, label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(170.dp))
        SelectionContainer(Modifier.weight(1f)) { Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (onClick != null) IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
            Icon(if (icon == Lucide.Folder) Lucide.FolderOpen else Lucide.Copy, null, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun Hint(icon: ImageVector, text: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Empty(icon: ImageVector, title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IconBubble(icon, 56.dp)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun IconBubble(icon: ImageVector, size: androidx.compose.ui.unit.Dp = 44.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size / 2), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = color,
        modifier = Modifier.clip(CircleShape).border(1.dp, color.copy(alpha = 0.45f), CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
}

@Composable
private fun Toggle(title: String, text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onChange, enabled = enabled)
    }
}

@Composable
private fun Logo(size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3.5f)).background(Brush.linearGradient(listOf(Color(0xFF88C0D0), Color(0xFFB48EAD)))), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = size / 8, height = size / 2).clip(RoundedCornerShape(2.dp)).background(Color(0xFF0B0D12)))
    }
}

@Composable
private fun Qr(text: String, modifier: Modifier) {
    val m = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)) }
    Canvas(modifier) {
        val cell = minOf(size.width, size.height) / m.width
        val x0 = (size.width - cell * m.width) / 2; val y0 = (size.height - cell * m.height) / 2
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) drawRect(Color(0xFF0B0D12), Offset(x0 + x * cell, y0 + y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

/** The tray and window icon: the app's gradient square with its cursor bar. */
private val AppIcon: ImageVector = ImageVector.Builder("PocketCode", 32.dp, 32.dp, 32f, 32f).apply {
    path(fill = Brush.linearGradient(listOf(Color(0xFF88C0D0), Color(0xFFB48EAD)), Offset(0f, 0f), Offset(32f, 32f))) {
        moveTo(9f, 0f); lineTo(23f, 0f); quadTo(32f, 0f, 32f, 9f); lineTo(32f, 23f); quadTo(32f, 32f, 23f, 32f)
        lineTo(9f, 32f); quadTo(0f, 32f, 0f, 23f); lineTo(0f, 9f); quadTo(0f, 0f, 9f, 0f); close()
    }
    path(fill = SolidColor(Color(0xFF0B0D12))) { moveTo(14f, 8f); lineTo(18f, 8f); lineTo(18f, 24f); lineTo(14f, 24f); close() }
}.build()

private val Green = Color(0xFFA3BE8C)
private val Amber = Color(0xFFD9A84E)

internal val NordDark: ColorScheme = darkColorScheme(
    primary = Color(0xFF88C0D0), onPrimary = Color(0xFF242933), primaryContainer = Color(0xFF1F3A45), onPrimaryContainer = Color(0xFFB3ECFC),
    secondary = Color(0xFF81A1C1), onSecondary = Color(0xFF242933), secondaryContainer = Color(0xFF263445), onSecondaryContainer = Color(0xFFCEE5FF),
    tertiary = Color(0xFFB48EAD), background = Color(0xFF0B0D12), onBackground = Color(0xFFE5E9F0), surface = Color(0xFF0B0D12), onSurface = Color(0xFFE5E9F0),
    onSurfaceVariant = Color(0xFF9AA4B5), outline = Color(0xFF5E6A7E), outlineVariant = Color(0xFF2A3142), error = Color(0xFFBF616A),
    surfaceContainerLowest = Color(0xFF07080C), surfaceContainerLow = Color(0xFF13161D), surfaceContainer = Color(0xFF181C25),
    surfaceContainerHigh = Color(0xFF1E2330), surfaceContainerHighest = Color(0xFF262C3A),
)

internal val NordLight: ColorScheme = lightColorScheme(
    primary = Color(0xFF3B6E8F), onPrimary = Color.White, primaryContainer = Color(0xFFD3E6F2), onPrimaryContainer = Color(0xFF0F2D3F),
    secondary = Color(0xFF5E81AC), secondaryContainer = Color(0xFFDCE4F0), onSecondaryContainer = Color(0xFF1C2B40), tertiary = Color(0xFF7B5A8A),
    background = Color(0xFFECEFF4), onBackground = Color(0xFF2E3440), surface = Color(0xFFECEFF4), onSurface = Color(0xFF2E3440),
    onSurfaceVariant = Color(0xFF4C566A), outline = Color(0xFF7B88A1), outlineVariant = Color(0xFFD0D6E0), error = Color(0xFFB0464F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F7FA), surfaceContainer = Color(0xFFE5E9F0),
    surfaceContainerHigh = Color(0xFFDFE4EC), surfaceContainerHighest = Color(0xFFD8DEE9),
)

// ——— Helpers ———

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "${s / 3600}h ${s % 3600 / 60}m" else "${s / 60}:${"%02d".format(s % 60)}"
}

private fun minutes(m: Int) = if (m < 60) "$m min" else if (m < 1440) "${m / 60} hour${if (m >= 120) "s" else ""}" else "${m / 1440} day"

private fun ago(t: Long): String {
    val s = (System.currentTimeMillis() - t) / 1000
    return when {
        t <= 0 -> "a while ago"
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} d ago"
    }
}

private fun openFolder(f: File) {
    runCatching { java.awt.Desktop.getDesktop().open(f) }.onFailure { openInBrowser(f.toURI().toString()) }
}

/** The newest release on GitHub, compared with this one. */
private fun latestRelease(): String = runCatching {
    val r = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI("https://api.github.com/repos/sammyZi/PocketCode/releases/latest")).header("Accept", "application/vnd.github+json").build(),
        HttpResponse.BodyHandlers.ofString(),
    )
    if (r.statusCode() == 404) return@runCatching "No releases published yet. You're on $VERSION."
    val tag = Regex("\"tag_name\"\\s*:\\s*\"v?([^\"]+)\"").find(r.body())?.groupValues?.get(1) ?: error("GitHub didn't say")
    if (tag == VERSION) "You're on the latest version ($VERSION)." else "Version $tag is out (you have $VERSION): github.com/sammyZi/PocketCode/releases"
}.getOrElse { "Couldn't check: ${it.message}" }
