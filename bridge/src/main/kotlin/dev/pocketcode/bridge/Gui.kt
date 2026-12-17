package dev.pocketcode.bridge

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.composables.icons.lucide.Activity
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.ExternalLink
import com.composables.icons.lucide.FolderOpen
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.MessagesSquare
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.QrCode
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.ScrollText
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.Smartphone
import com.composables.icons.lucide.TriangleAlert
import com.composables.icons.lucide.X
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
    /** The Cloudflare tunnel to this bridge, for phones away from its Wi-Fi; [remoteOn] opens or closes it. */
    val remote: Tunnel = Tunnel(home),
    val remoteOn: (Boolean) -> Unit = {},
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
    if (tray) Tray(icon, tooltip = "PocketCode · ${ui.name}", onAction = { visible = true }) {
        Item("Open PocketCode", onClick = { visible = true })
        Item("Quit", onClick = ::quit)
    }
    Window(
        onCloseRequest = { if (tray && settings.closeToTray) visible = false else quit() },
        visible = visible,
        title = "PocketCode",
        icon = icon,
        state = rememberWindowState(size = DpSize(1040.dp, 700.dp)),
    ) {
        window.minimumSize = java.awt.Dimension(820, 560)
        val dark = when (settings.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
        BridgeTheme(dark) { Shell(ui) }
    }
}

@Composable
internal fun BridgeTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = Type) {
        Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface, content = content)
    }
}

internal enum class Page(val label: String, val icon: ImageVector) {
    Pair("Pair a phone", Lucide.QrCode), Devices("Devices", Lucide.Smartphone), Sessions("Sessions", Lucide.MessagesSquare),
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
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(232.dp).fillMaxHeight().background(cs.surfaceContainerLow).padding(horizontal = 12.dp, vertical = 16.dp)) {
            Row(Modifier.padding(start = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Mark(20.dp)
                Text("PocketCode", style = MaterialTheme.typography.titleSmall)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Page.entries.forEach { p -> NavItem(p.icon, p.label, page == p, if (p == Page.Sharing && shares.isNotEmpty()) "${shares.size}" else null) { page = p } }
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot(Green)
                Text(ui.name, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("v$VERSION", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(cs.outlineVariant))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (page) {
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
    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 32.dp, bottom = 24.dp)) {
        Row(Modifier.widthIn(max = 860.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        Spacer(Modifier.height(28.dp))
        Column(
            (if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).widthIn(max = 860.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(28.dp), content = content,
        )
    }
}

/** The switch for phones away from this computer's Wi-Fi: a Cloudflare tunnel, whose address goes into the QR. */
@Composable
private fun AwayFromWifi(ui: BridgeUi) {
    val settings by ui.settings.state.collectAsState()
    val state by ui.remote.state.collectAsState()
    val url by ui.remote.url.collectAsState()
    val message by ui.remote.message.collectAsState()
    Section("Away from Wi-Fi") {
        ListRow(
            "Reach this computer over the internet",
            when {
                !settings.remote -> "Phones connect only on this Wi-Fi (or Tailscale)."
                state == Tunnel.State.ON -> "On. Phones paired from the code above work anywhere."
                state == Tunnel.State.FAILED -> message ?: "Couldn't open the public address."
                else -> message ?: "Opening a public address…"
            },
        ) {
            Toggle(settings.remote, true) { on -> ui.settings.update { it.copy(remote = on) }; ui.remoteOn(on) }
        }
        if (settings.remote && url != null) {
            Sep(); Field("Public address", url!!, mono = true) { Dot(Green) }
        }
    }
    if (settings.remote) Note(Lucide.Lock, "Traffic goes through Cloudflare, which can see it, as with share links. Only paired phones get in. " +
        "The address changes when PocketCode restarts; paired phones pick up the new one next time they're on this Wi-Fi.")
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
    val cs = MaterialTheme.colorScheme
    PageFrame("Pair a phone", "Scan the code with the PocketCode app, or choose ${ui.name} on the same Wi-Fi and enter the code.") {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Box(Modifier.size(232.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp)).padding(16.dp), contentAlignment = Alignment.Center) {
                if (left > 0) Qr(link, Modifier.fillMaxSize()) else Text("Expired", color = Color(0xFF6E6E76), style = MaterialTheme.typography.bodyMedium)
            }
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Caption("Pairing code")
                Text(Pairing.spaced(code), fontFamily = Mono, fontSize = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = 4.sp,
                    color = if (left > 0) cs.onSurface else cs.onSurfaceVariant)
                Text(if (left > 0) "Expires in ${clock(left)} · works for one phone" else "This code has expired.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Btn("New code", Lucide.RefreshCw, Kind.Secondary) { ui.pairing.rotatePairToken(); now = System.currentTimeMillis() }
            }
        }
        AwayFromWifi(ui)
        Section("This computer") {
            Field("Name", ui.name)
            Sep(); Field("Address", ui.baseUrl, mono = true) { IconBtn(Lucide.Copy, "Copy address") { clipboard.setText(AnnotatedString(ui.baseUrl)) } }
            Sep(); Field("New sessions in", ui.dir, mono = true) { IconBtn(Lucide.FolderOpen, "Open folder") { openFolder(File(ui.dir)) } }
            Sep(); Field("Key", ui.keyPin.take(8), mono = true, note = "Matches the key shown in the app")
            Sep(); Field("Agents", ui.apps.joinToString(", ") { appName(it) }.ifEmpty { "None" })
        }
        Note(Lucide.Smartphone, "Your phone and this computer need to be on the same network, or both on Tailscale. To show a session to someone elsewhere, use Sharing.")
    }
}

@Composable
private fun DevicesPage(ui: BridgeUi) {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2_000); tick++ } }
    val devices = remember(tick) { ui.pairing.devices.sortedByDescending { it.pairedAt } }
    var revoking by remember { mutableStateOf<Device?>(null) }
    PageFrame("Devices", "Phones that can connect to this computer. A removed phone has to pair again.") {
        Section(null) {
            if (devices.isEmpty()) Empty("No paired phones", "Pair one from Pair a phone.")
            devices.forEachIndexed { i, d ->
                if (i > 0) Sep()
                ListRow(d.name, "Paired ${ago(runCatching { java.time.Instant.parse(d.pairedAt).toEpochMilli() }.getOrDefault(0))}", leading = { Glyph(Lucide.Smartphone) }) {
                    Btn("Remove", kind = Kind.Ghost, danger = true) { revoking = d }
                }
            }
        }
    }
    revoking?.let { d ->
        Modal("Remove ${d.name}?", onDismiss = { revoking = null }, actions = {
            Btn("Cancel", kind = Kind.Secondary) { revoking = null }
            Btn("Remove", kind = Kind.Primary, danger = true) { ui.pairing.revoke(d.name); event(Style.dim("●") + " Removed ${d.name}"); revoking = null; tick++ }
        }) { Text("It loses access to this computer immediately.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
    PageFrame("Sessions", "Coding sessions on this computer. Share one to let someone watch or help.", actions = {
        Input(query, { query = it }, "Search", Modifier.width(220.dp), Lucide.Search)
        IconBtn(Lucide.RefreshCw, "Refresh") { reload++ }
    }) {
        error?.let { Note(Lucide.TriangleAlert, "Couldn't list sessions: $it") }
        val shown = list.orEmpty().filter { query.isBlank() || it.title.contains(query, true) || it.directory.contains(query, true) }
        when {
            list == null && error == null -> Section(null) { Empty("Loading sessions…", "") }
            shown.isEmpty() -> Section(null) { Empty(if (query.isBlank()) "No sessions yet" else "No results for “$query”", if (query.isBlank()) "Start one from the phone app." else "") }
        }
        // One card per project, like the phone: worktree sessions sit under the project they branch from.
        var folded by remember { mutableStateOf(setOf<String>()) }
        shown.groupBy { projectOf(it.directory).lowercase() }.values.forEach { group ->
            val project = projectOf(group.first().directory)
            val name = project.substringAfterLast('/').ifEmpty { project.ifEmpty { "No folder" } }
            val key = project.lowercase()
            val open = key !in folded || query.isNotBlank()
            val working = group.count { busy[it.id] == true }
            val tint = projectColor(name)
            Section(null) {
                Row(
                    Modifier.fillMaxWidth().clickable { folded = if (key in folded) folded - key else folded + key }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.24f)), contentAlignment = Alignment.Center) {
                        Icon(Lucide.Folder, null, Modifier.size(16.dp), tint = tint)
                    }
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (working > 0) Tag("$working working", Green)
                    Tag("${group.size}", MaterialTheme.colorScheme.onSurfaceVariant)
                    IconBtn(Lucide.FolderOpen, "Open $name") { openFolder(File(project)) }
                    Icon(if (open) Lucide.ChevronUp else Lucide.ChevronDown, if (open) "Fold" else "Unfold", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (open) group.forEach { s ->
                    Sep()
                    val busyNow = busy[s.id] == true
                    ListRow(
                        s.title.ifBlank { "Untitled" },
                        listOfNotNull(worktreeOf(s.directory)?.let { "worktree $it" }, ago(s.updatedAt), appName(s.agent)).joinToString("  ·  "),
                        leading = {
                            // The project's colour, the same one the phone gives it; green while it works.
                            val t = if (busyNow) Green else tint
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(t.copy(alpha = 0.24f)), contentAlignment = Alignment.Center) {
                                Text(s.title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "·", color = t, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                        },
                        badge = if (busyNow) "Working" else null,
                    ) {
                        IconBtn(Lucide.FolderOpen, "Open folder") { openFolder(File(s.directory)) }
                        Btn("Share", kind = Kind.Secondary) { onShare(s) }
                    }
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
    val qrOpen = remember { mutableStateMapOf<String, Boolean>() }
    val cs = MaterialTheme.colorScheme
    PageFrame("Sharing", "Live links to a session. Each one stops working when its time runs out.", actions = {
        Btn("New share", Lucide.Plus, Kind.Primary, onClick = onPick)
    }) {
        if (shares.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Dot(when (state) { Tunnel.State.ON -> Green; Tunnel.State.FAILED -> cs.error; else -> Amber })
            Text(when (state) { Tunnel.State.ON -> "Public link open"; Tunnel.State.STARTING -> "Opening public link…"; Tunnel.State.FAILED -> "Public link unavailable"; Tunnel.State.OFF -> "Not shared" },
                style = MaterialTheme.typography.bodyMedium)
            Text(message ?: url.orEmpty(), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (state == Tunnel.State.FAILED) Btn("Reconnect", Lucide.RefreshCw, Kind.Secondary) { scope.launch(Dispatchers.IO) { runCatching { ui.shares.reconnect() } } }
        }
        if (shares.isEmpty()) Section(null) { Empty("Nothing shared", "Pick a session, choose who can watch or help and for how long.") }
        shares.forEach { s ->
            // From the collected address, so the card redraws when the tunnel opens or moves.
            val link = url?.let { "$it/s/${s.token}" }
            Section(null) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Tag(if (s.control) "Can help" else "Watch only")
                            if (s.pin != null) Tag("PIN ${s.pin}")
                            if (s.maxViewers != null) Tag(if (s.maxViewers == 1) "1 viewer" else "Up to ${s.maxViewers}")
                        }
                    }
                    Text(clock(s.expiresAt - now), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    Btn("+30 min", kind = Kind.Ghost) { ui.shares.extend(s.token, 30) }
                    Btn("Stop", kind = Kind.Secondary) { ui.shares.stop(s.token) }
                }
                Sep()
                Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    SelectionContainer(Modifier.weight(1f)) {
                        Text(link ?: "Waiting for the public link…", fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                            color = if (link != null) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (link != null) {
                        IconBtn(Lucide.Copy, "Copy link") { clipboard.setText(AnnotatedString(link)) }
                        IconBtn(Lucide.QrCode, "QR code") { qrOpen[s.token] = qrOpen[s.token] != true }
                        IconBtn(Lucide.ExternalLink, "Open in browser") { openInBrowser(link) }
                    }
                }
                if (link != null && qrOpen[s.token] == true) {
                    Sep()
                    // Opens the PocketCode app from the phone's camera; the app's own scanner takes it too.
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(148.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(10.dp)) {
                            Qr("pocketcode://share?u=" + java.net.URLEncoder.encode(link, Charsets.UTF_8), Modifier.fillMaxSize())
                        }
                        Text("Scan with a phone's camera to open it in the PocketCode app. Or send the link: in the app, paste it under Computers › Add.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
                Sep()
                if (s.viewers.isEmpty()) Text("No one is watching yet", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                s.viewers.forEachIndexed { i, v ->
                    if (i > 0) Sep()
                    ListRow(v.name, "Joined ${ago(v.since)}  ·  ${v.from}", leading = {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                            Text(v.name.take(1).uppercase(), style = MaterialTheme.typography.labelMedium)
                        }
                    }) { Btn("Remove", kind = Kind.Ghost, danger = true) { ui.shares.kick(v.id) } }
                }
            }
        }
        Note(Lucide.Lock, "Anyone with a link sees that session's messages, commands and file changes while it's shared, including any secrets in them. " +
            "Links go through a Cloudflare quick tunnel; the connection your phone uses is never exposed.")
    }
}

@Composable
private fun ActivityPage(ui: BridgeUi) {
    val lines by EventLog.lines.collectAsState()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1) }
    val cs = MaterialTheme.colorScheme
    PageFrame("Activity", "What the bridge has done since it started.", scroll = false, actions = {
        Btn("Copy", Lucide.Copy, Kind.Secondary) { clipboard.setText(AnnotatedString(lines.joinToString("\n"))) }
        Btn("Open folder", Lucide.FolderOpen, Kind.Secondary) { openFolder(ui.home) }
    }) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(20.dp)).background(cs.surfaceContainerLow)) {
            if (lines.isEmpty()) Empty("Nothing yet", "Pairings, viewers and errors appear here.")
            else SelectionContainer {
                LazyColumn(state = listState, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    items(lines) { Text(it, fontFamily = Mono, fontSize = 13.sp, lineHeight = 22.sp, color = cs.onSurface) }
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
    PageFrame("Settings", "How the bridge looks and runs on this computer.") {
        Section("Appearance") {
            ListRow("Theme", null) {
                Segmented(listOf("system" to "System", "light" to "Light", "dark" to "Dark"), s.theme) { id -> ui.settings.update { it.copy(theme = id) } }
            }
        }
        Section("General") {
            ListRow("Keep running when closed", if (isTraySupported) "Stays in the tray so your phone stays connected." else "This desktop has no tray, so closing the window stops the bridge.") {
                Toggle(s.closeToTray && isTraySupported, isTraySupported) { on -> ui.settings.update { it.copy(closeToTray = on) } }
            }
            Sep()
            ListRow("Start at login", autostartError ?: if (Autostart.program == null) "Available in the installed bridge." else "Starts in the tray, ready for your phone.") {
                Toggle(autostart, Autostart.program != null) { on ->
                    runCatching { Autostart.set(on, ui.dir) }.onSuccess { autostart = on; autostartError = null }.onFailure { autostartError = it.message }
                }
            }
        }
        Section("Sharing") {
            ListRow("Default link length", "Used when you create a new share.") {
                Segmented(listOf(15, 60, 240, 1440).map { it to minutes(it) }, s.shareMinutes) { m -> ui.settings.update { it.copy(shareMinutes = m) } }
            }
        }
        Section("About") {
            ListRow("PocketCode bridge $VERSION", update ?: "Data in ${ui.home.path}") {
                Btn(if (checking) "Checking…" else "Check for updates", kind = Kind.Secondary, enabled = !checking) {
                    checking = true
                    scope.launch { update = withContext(Dispatchers.IO) { latestRelease() }; checking = false }
                }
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
    var max by remember { mutableStateOf(0) }
    val cs = MaterialTheme.colorScheme
    Modal("Share session", session.title.ifBlank { "Untitled" }, onDismiss = onDismiss, actions = {
        Btn("Cancel", kind = Kind.Secondary, onClick = onDismiss)
        Btn("Create link", kind = Kind.Primary) { ui.shares.create(session.id, session.title, control, minutes, pin.takeIf { it.length >= 4 }, max.takeIf { it > 0 }); onShared() }
    }) {
        FormRow("Access", if (control) "Can send messages, stop a turn, and allow or reject commands once." else "Sees the chat, commands and file changes live. Can't change anything.") {
            Segmented(listOf(false to "Watch only", true to "Can help"), control) { control = it }
        }
        FormRow("Expires after", null) { Segmented(listOf(15, 60, 240, 1440).map { it to minutes(it) }, minutes) { minutes = it } }
        FormRow("Viewers", null) { Segmented(listOf(1 to "One", 5 to "Up to 5", 0 to "Unlimited"), max) { max = it } }
        FormRow("PIN", "Optional, 4 to 8 digits.") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Input(pin, { v -> pin = v.filter(Char::isDigit).take(8) }, "None", Modifier.width(140.dp))
                Btn("Generate", kind = Kind.Ghost) { pin = Pairing.newCode().take(4) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Icon(Lucide.TriangleAlert, null, Modifier.size(14.dp).padding(top = 2.dp), tint = cs.onSurfaceVariant)
            Text("Anyone with the link sees what this session shows, including secrets.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

// ——— Building blocks ———

private enum class Kind { Primary, Secondary, Ghost }

@Composable
private fun Btn(text: String, icon: ImageVector? = null, kind: Kind = Kind.Secondary, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    val (bg, fg) = when (kind) {
        Kind.Primary -> (if (danger) cs.error else cs.primary).let { if (hovered) it.copy(alpha = 0.88f) else it } to (if (danger) Color.White else cs.onPrimary)
        Kind.Secondary -> (if (hovered) cs.surfaceContainer else cs.background) to (if (danger) cs.error else cs.onSurface)
        Kind.Ghost -> (if (hovered) cs.surfaceContainer else Color.Transparent) to (if (danger) cs.error else cs.onSurface)
    }
    Row(
        Modifier.height(36.dp).clip(shape).background(bg)
            .then(if (kind == Kind.Secondary) Modifier.border(1.dp, cs.outlineVariant, shape) else Modifier)
            .hoverable(hover).clickable(enabled = enabled, onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val c = if (enabled) fg else fg.copy(alpha = 0.45f)
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = c)
        Text(text, style = MaterialTheme.typography.labelLarge, color = c, maxLines = 1)
    }
}

@Composable
private fun IconBtn(icon: ImageVector, description: String, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(if (hovered) cs.surfaceContainer else Color.Transparent)
            .hoverable(hover).clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(15.dp), tint = if (hovered) cs.onSurface else cs.onSurfaceVariant) }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, badge: String?, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(50))
            .background(if (selected) cs.surfaceContainerHigh else if (hovered) cs.surfaceContainer else Color.Transparent)
            .hoverable(hover).clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = if (selected) cs.onSurface else cs.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) cs.onSurface else cs.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (badge != null) Text(badge, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

/** A titled group of rows in a thin outlined box. */
@Composable
private fun Section(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title != null) Caption(title)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp)), content = content)
    }
}

@Composable
private fun Sep() = HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun ListRow(title: String, subtitle: String?, leading: (@Composable () -> Unit)? = null, badge: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (badge != null) Tag(badge, Green)
            }
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = trailing)
    }
}

/** A label and its value, for facts about this computer. */
@Composable
private fun Field(label: String, value: String, mono: Boolean = false, note: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(160.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(value, style = if (mono) MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono, fontSize = 14.sp) else MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp))
        Row(content = trailing)
    }
}

@Composable
private fun FormRow(label: String, help: String?, control: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        control()
        if (help != null) Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(cs.surfaceContainer).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier.fillMaxHeight().clip(RoundedCornerShape(50)).background(if (on) cs.background else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, cs.outlineVariant, RoundedCornerShape(50)) else Modifier)
                    .clickable { onSelect(value) }.pointerHoverIcon(PointerIcon.Hand).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) cs.onSurface else cs.onSurfaceVariant) }
        }
    }
}

@Composable
private fun Input(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val cs = MaterialTheme.colorScheme
    BasicTextField(
        value, onChange, singleLine = true, cursorBrush = SolidColor(cs.onSurface),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
        modifier = modifier.height(36.dp),
        decorationBox = { field ->
            Row(Modifier.fillMaxSize().clip(RoundedCornerShape(50)).border(1.dp, cs.outlineVariant, RoundedCornerShape(50)).background(cs.background).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    field()
                }
            }
        },
    )
}

@Composable
private fun Toggle(on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Switch(
        on, onChange, enabled = enabled, modifier = Modifier.scale(0.72f),
        colors = SwitchDefaults.colors(
            checkedTrackColor = cs.primary, checkedThumbColor = cs.onPrimary, checkedBorderColor = cs.primary,
            uncheckedTrackColor = cs.surfaceContainerHigh, uncheckedThumbColor = cs.onSurfaceVariant, uncheckedBorderColor = cs.outlineVariant,
        ),
    )
}

@Composable
private fun Modal(title: String, subtitle: String? = null, onDismiss: () -> Unit, actions: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(color = cs.background, shape = RoundedCornerShape(28.dp), border = BorderStroke(1.dp, cs.outlineVariant), shadowElevation = 16.dp, modifier = Modifier.width(460.dp)) {
            Column {
                Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconBtn(Lucide.X, "Close", onDismiss)
                }
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp), content = content)
                Sep()
                Row(Modifier.fillMaxWidth().background(cs.surfaceContainerLow).padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = actions)
            }
        }
    }
}

@Composable
private fun Caption(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Note(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 2.dp).size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Empty(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Glyph(icon: ImageVector) = Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Tag(text: String, tone: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = tone,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(tone.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp))
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(7.dp).clip(CircleShape).background(color))

@Composable
private fun Mark(size: Dp) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(cs.onSurface), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = size / 7, height = size / 2).background(cs.background))
    }
}

@Composable
private fun Qr(text: String, modifier: Modifier) {
    val m = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)) }
    Canvas(modifier) {
        val cell = minOf(size.width, size.height) / m.width
        val x0 = (size.width - cell * m.width) / 2; val y0 = (size.height - cell * m.height) / 2
        for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) drawRect(Color(0xFF111113), Offset(x0 + x * cell, y0 + y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}

/** The tray and window icon: a dark rounded square with a cursor bar. */
private val AppIcon: ImageVector = ImageVector.Builder("PocketCode", 32.dp, 32.dp, 32f, 32f).apply {
    path(fill = SolidColor(Color(0xFF18181B))) {
        moveTo(8f, 0f); lineTo(24f, 0f); quadTo(32f, 0f, 32f, 8f); lineTo(32f, 24f); quadTo(32f, 32f, 24f, 32f)
        lineTo(8f, 32f); quadTo(0f, 32f, 0f, 24f); lineTo(0f, 8f); quadTo(0f, 0f, 8f, 0f); close()
    }
    path(fill = SolidColor(Color.White)) { moveTo(14f, 8f); lineTo(18f, 8f); lineTo(18f, 24f); lineTo(14f, 24f); close() }
}.build()

// The phone app's colours: parchment and ink, with its mint and gold for status (deeper shades on the light theme).
private val isDark @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f
private val Green @Composable get() = if (isDark) Color(0xFF8EE3B5) else Color(0xFF2E7D55)
/** As the phone files them: a session in <project>/.claude/worktrees/<name> belongs to <project>. */
private val worktreeDir = Regex("^(.*)/\\.claude/worktrees/([^/]+)$")
private fun projectOf(dir: String) = dir.replace('\\', '/').trimEnd('/').let { d -> worktreeDir.matchEntire(d)?.groupValues?.get(1) ?: d }
private fun worktreeOf(dir: String) = worktreeDir.matchEntire(dir.replace('\\', '/').trimEnd('/'))?.groupValues?.get(2)

/** Same list and order as the phone's Aurora.of, so a project has one colour on both. */
@Composable
private fun projectColor(key: String): Color {
    val dark = listOf(0xFFA0B5EB, 0xFF8EE3B5, 0xFFFF9473, 0xFFECDA98, 0xFFC4AEF0, 0xFFF5A45B, 0xFF8FD0D8, 0xFFF08DA0)
    val light = listOf(0xFF2B59D1, 0xFF2E7D55, 0xFFC2502B, 0xFF8A6D12, 0xFF7048B8, 0xFFB35A00, 0xFF237A85, 0xFFB23A57)
    return Color((if (isDark) dark else light)[Math.floorMod(key.lowercase().hashCode(), dark.size)])
}
private val Amber @Composable get() = if (isDark) Color(0xFFECDA98) else Color(0xFF8A6D12)

internal val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFA0B5EB), onPrimary = Color(0xFF0F2257), primaryContainer = Color(0xFF2B59D1), onPrimaryContainer = Color(0xFFF6F3F1),
    background = Color(0xFF161514), onBackground = Color(0xFFF6F3F1), surface = Color(0xFF161514), onSurface = Color(0xFFF6F3F1),
    onSurfaceVariant = Color(0xFFA7A4A3), outline = Color(0xFF797776), outlineVariant = Color(0xFF3A3836), error = Color(0xFFFFB4AB),
    surfaceContainerLowest = Color(0xFF100F0F), surfaceContainerLow = Color(0xFF1C1B1A), surfaceContainer = Color(0xFF211F1E),
    surfaceContainerHigh = Color(0xFF2A2827), surfaceContainerHighest = Color(0xFF343130),
)

internal val LightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF2B59D1), onPrimary = Color(0xFFF6F3F1), primaryContainer = Color(0xFFCFDAF5), onPrimaryContainer = Color(0xFF173B95),
    background = Color(0xFFF6F3F1), onBackground = Color(0xFF242424), surface = Color(0xFFF6F3F1), onSurface = Color(0xFF242424),
    onSurfaceVariant = Color(0xFF4E4D4D), outline = Color(0xFF797776), outlineVariant = Color(0xFFCECAC8), error = Color(0xFFB3261E),
    surfaceContainerLowest = Color(0xFFFCFBFA), surfaceContainerLow = Color(0xFFF0ECE9), surfaceContainer = Color(0xFFEBE7E4),
    surfaceContainerHigh = Color(0xFFE6E1DE), surfaceContainerHighest = Color(0xFFDEDAD7),
)

/** The phone app's font, JetBrains Mono (SIL OFL), as JetBrains' static cuts: they're hinted, the variable font isn't and reads soft on Windows. */
internal val Mono = listOf(FontWeight.Normal to "Regular", FontWeight.Medium to "Medium", FontWeight.SemiBold to "SemiBold", FontWeight.Bold to "Bold")
    .mapNotNull { (w, name) ->
        BridgeUi::class.java.getResourceAsStream("/fonts/JetBrainsMono-$name.ttf")?.use { androidx.compose.ui.text.platform.Font("JetBrainsMono-$name", it.readBytes(), w) }
    }
    .let { if (it.isEmpty()) FontFamily.Default else FontFamily(it) }

/** The phone app's text font, Inter (SIL OFL), from the app's own font folder. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Sans = BridgeUi::class.java.getResourceAsStream("/fonts/inter.ttf")?.use { it.readBytes() }?.let { data ->
    FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { w ->
        androidx.compose.ui.text.platform.Font("inter-${w.weight}", data, w, variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w.weight)))
    })
} ?: FontFamily.Default

// Inter's variable font ships unhinted; forcing the auto-hinter keeps it crisp on Windows at UI sizes.
// Lazy, like Type: main() loads this file before Compose's text engine exists, and building these then crashes the launch.
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Crisp by lazy { androidx.compose.ui.text.PlatformTextStyle(
    null,
    androidx.compose.ui.text.PlatformParagraphStyle(
        androidx.compose.ui.text.FontRasterizationSettings(
            androidx.compose.ui.text.FontSmoothing.SubpixelAntiAlias, androidx.compose.ui.text.FontHinting.Normal, true, true,
        ),
    ),
) }

private val Type by lazy { Typography().let { t ->
    fun s(size: Int, weight: FontWeight = FontWeight.Normal, line: Int = size + 6) =
        TextStyle(fontFamily = Sans, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp, platformStyle = Crisp)
    t.copy(
        titleLarge = s(26, FontWeight.SemiBold, 34), titleMedium = s(18, FontWeight.SemiBold), titleSmall = s(16, FontWeight.Medium),
        bodyLarge = s(16), bodyMedium = s(15, line = 22), bodySmall = s(14, line = 20),
        labelLarge = s(15, FontWeight.Medium), labelMedium = s(14, FontWeight.Medium), labelSmall = s(13, FontWeight.Medium, 18),
    )
} }

// ——— Helpers ———

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "${s / 3600}h ${"%02d".format(s % 3600 / 60)}m" else "${s / 60}:${"%02d".format(s % 60)}"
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
    if (tag == VERSION) "You're on the latest version ($VERSION)." else "Version $tag is available (you have $VERSION): github.com/sammyZi/PocketCode/releases"
}.getOrElse { "Couldn't check: ${it.message}" }
