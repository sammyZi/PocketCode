package dev.pocketcode.app.ui

import kotlinx.coroutines.delay
import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ClipboardPaste
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.Laptop
import com.composables.icons.lucide.ScanQrCode
import com.composables.icons.lucide.ShieldCheck
import com.composables.icons.lucide.Wifi
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pocketcode.app.BridgeClient
import dev.pocketcode.app.ConnectionService
import dev.pocketcode.app.parsePairLink
import dev.pocketcode.app.Link
import dev.pocketcode.app.Pending
import dev.pocketcode.app.app
import dev.pocketcode.app.LOCAL_NETWORK
import dev.pocketcode.app.hasLocalNetwork
import dev.pocketcode.app.rememberNearbyBridges
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(pair: Pending.Pair?, onPairHandled: () -> Unit, onOpen: (String) -> Unit, onApprovals: (String) -> Unit, onTools: (String) -> Unit) {
    val context = LocalContext.current
    val clients by context.app.clients.collectAsState()
    var pasting by remember { mutableStateOf(false) }
    val bottom = LocalBottomInset.current
    var pasted by remember { mutableStateOf<Pending.Pair?>(null) }
    var lan by remember { mutableStateOf(context.hasLocalNetwork()) }
    val askLan = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { lan = it }
    // The Bridges tab is where pairing happens, so this is the moment to ask for local network access (Android 17+).
    LaunchedEffect(Unit) { if (!lan) askLan.launch(LOCAL_NETWORK) }
    val nearby = rememberNearbyBridges(lan).filter { n -> clients.values.none { it.server.url == n.url } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bridges") },
                actions = {
                    IconButton(onClick = { pasting = true }) { Icon(rememberVectorPainter(Lucide.ClipboardPaste), "Paste pairing link") }
                },
            )
        },
        floatingActionButton = {
            val source = remember { MutableInteractionSource() }
            ExtendedFloatingActionButton(
                onClick = { scanQr(context) { pasted = it } },
                icon = { Icon(rememberVectorPainter(Lucide.ScanQrCode), null) },
                text = { Text("Scan QR") },
                interactionSource = source,
                modifier = Modifier.padding(bottom = bottom).pressScale(source),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), contentPadding = PaddingValues(bottom = bottom + 88.dp)) {
                if (!lan) item {
                    ListItem(
                        leadingContent = { Icon(rememberVectorPainter(Lucide.Wifi), null) },
                        headlineContent = { Text("Allow access to your Wi-Fi") },
                        supportingContent = { Text("Needed to find and reach the computer running the bridge.") },
                        trailingContent = { TextButton(onClick = { askLan.launch(LOCAL_NETWORK) }) { Text("Allow") } },
                    )
                }
                if (nearby.isNotEmpty()) {
                    item { SectionLabel("On this Wi-Fi") }
                    items(nearby, key = { "near-" + it.url }) { n ->
                        Row(
                            Modifier.animateItem().fillMaxWidth().clickable { pasted = Pending.Pair(n.url, "", n.pin, n.name) }
                                .padding(horizontal = Space.m, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BridgeTile(dot = null)
                            Spacer(Modifier.width(Space.m))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(n.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(n.url.removePrefix("https://"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(onClick = { pasted = Pending.Pair(n.url, "", n.pin, n.name) }) { Text("Pair") }
                        }
                    }
                }
                if (clients.isEmpty()) {
                    item { EmptyBridges(Modifier.padding(Space.l)) }
                } else {
                    if (nearby.isNotEmpty()) item { SectionLabel("Paired") }
                    // One entry per computer: OpenCode (direct) and a Claude Code bridge on one laptop share its name, so
                    // they show as that computer with a line per app.
                    items(clients.values.groupBy { it.server.name }.entries.toList(), key = { it.key }) { (name, list) ->
                        if (list.size == 1) ServerRow(list.single(), onOpen, onApprovals, onTools, Modifier.animateItem())
                        else Column(Modifier.animateItem()) {
                            Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.m, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                BridgeTile(dot = null)
                                Spacer(Modifier.width(Space.m))
                                Column {
                                    Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${list.size} connections", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            list.forEach { c -> ServerRow(c, onOpen, onApprovals, onTools, Modifier, nested = true) }
                        }
                    }
                }
            }
        }
    }

    if (pasting) {
        PasteLinkDialog(onDismiss = { pasting = false }, onLink = { link ->
            pasting = false
            pasted = link
        })
    }
    (pair ?: pasted)?.let { p -> PairDialog(p, onDone = { onPairHandled(); pasted = null }) }
}

@Composable
private fun EmptyBridges(modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Icon(rememberVectorPainter(Lucide.Laptop), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Pair your computer", style = MaterialTheme.typography.headlineSmall)
        Text(
            "PocketCode talks to a small bridge that runs next to your coding agent. Nothing is opened to the internet.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Step(1, "In your project folder on the computer, run:", "pocketcode")
        Step(2, "Tap Scan QR and point the phone at the code it prints, or pick the computer above and enter the six-digit code.", null)
    }
}

@Composable
private fun Step(n: Int, text: String, code: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Box(
            Modifier.size(28.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("$n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer) }
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (code != null) CodeChip(code)
        }
    }
}

@Composable
fun CodeChip(code: String) {
    Text(
        code,
        fontFamily = Mono,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
            .padding(horizontal = Space.s, vertical = Space.xs),
    )
}

@Composable
private fun ServerRow(c: BridgeClient, onOpen: (String) -> Unit, onApprovals: (String) -> Unit, onTools: (String) -> Unit, modifier: Modifier, nested: Boolean = false) {
    val link by c.link.collectAsState()
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val tint = when (link) {
        Link.Online -> Color(0xFFA3BE8C) // Nord green
        Link.Connecting -> cs.outline
        is Link.Offline -> cs.error
    }
    // A ping every 2 s while the list is on screen.
    var ms by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(c) {
        while (true) {
            ms = c.ping()
            delay(2_000)
        }
    }
    // Which address it's on right now: the Wi-Fi one, or the public one (Cloudflare) when away. Read each ping.
    val via = c.remoteUrl?.takeIf { c.viaRemote }
    val host = (via ?: c.server.url).substringAfter("://").substringBefore('/')
    Row(
        modifier.fillMaxWidth().clickable { onOpen(c.server.id) }.padding(start = Space.m, end = Space.xs, top = if (nested) 8.dp else 12.dp, bottom = if (nested) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!nested) {
            BridgeTile(dot = tint, label = link.label())
            Spacer(Modifier.width(Space.m))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Inside a computer's entry, each line is named by its apps, with the connection's state as a dot.
                if (nested) {
                    Box(Modifier.size(8.dp).background(tint, CircleShape))
                    Spacer(Modifier.width(Space.s))
                    c.apps.forEach { id -> AppMark(CodingApp.of(id), size = 18.dp); Spacer(Modifier.width(4.dp)) }
                }
                Text(if (nested) c.apps.joinToString(" · ") { CodingApp.of(it).label } else c.server.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ms?.let { Text("$it ms", fontFamily = Mono, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant) }
            }
            Text(
                "$host · ${if (via != null) "Over the internet" else if (isLan(host)) "Local network" else "Internet"}" +
                    (if (via == null && c.remoteUrl != null) " · works away from Wi-Fi" else "") + " · ${if (c.server.direct) "OpenCode" else "Bridge"}",
                fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(link.label(), style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Which coding apps this computer runs for the phone.
            if (!nested) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                c.apps.forEach { id ->
                    val a = CodingApp.of(id)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AppMark(a, size = 16.dp)
                        Text(a.label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(rememberVectorPainter(Lucide.EllipsisVertical), "More for ${c.server.name}") }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                // Only where OpenCode runs: a Claude Code bridge has no OpenCode files, terminal or MCP.
                if ("opencode" in c.apps) DropdownMenuItem(text = { Text("OpenCode: files, terminal, MCP…") }, onClick = {
                    menu = false
                    onTools(c.server.id)
                })
                DropdownMenuItem(text = { Text("Approvals and rules") }, onClick = {
                    menu = false
                    onApprovals(c.server.id)
                })
                DropdownMenuItem(text = { Text(if (c.server.direct) "Forget this computer" else "Forget this bridge") }, onClick = {
                    menu = false
                    context.app.scope.launch { context.app.store.remove(c.server.id) }
                })
            }
        }
    }
}

private fun isLan(host: String): Boolean {
    val h = host.substringBeforeLast(':').trim('[', ']')
    val b = h.split('.').mapNotNull { it.toIntOrNull() }
    return h.endsWith(".local") || h == "localhost" || (b.size == 4 && (b[0] == 10 || b[0] == 127 || (b[0] == 192 && b[1] == 168) || (b[0] == 172 && b[1] in 16..31)))
}


/** A laptop in a rounded tonal tile; [dot] (the connection state) sits on its corner like a badge. */
@Composable
private fun BridgeTile(dot: Color?, label: String? = null) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(48.dp)) {
        Box(Modifier.fillMaxSize().background(cs.secondaryContainer, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Icon(rememberVectorPainter(Lucide.Laptop), null, Modifier.size(24.dp), tint = cs.onSecondaryContainer)
        }
        if (dot != null) Box(
            Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(14.dp)
                .background(cs.background, CircleShape).padding(2.5.dp).background(dot, CircleShape)
                .semantics { contentDescription = label.orEmpty() },
        )
    }
}

fun Link.label(): String = when (this) {
    Link.Online -> "Online"
    Link.Connecting -> "Connecting…"
    is Link.Offline -> "Offline: $reason"
}

@Composable
private fun PasteLinkDialog(onDismiss: () -> Unit, onLink: (Pending.Pair) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    val link = remember(text) { parsePairLink(text) }
    val share = remember(text) { parseShareLink(text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste pairing link") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Pairing link") },
                isError = text.isNotBlank() && link == null && share == null,
                supportingText = { Text("A pairing link from the bridge or opencode pair, or a shared session's link.") },
            )
        },
        confirmButton = {
            TextButton(enabled = link != null || share != null, onClick = {
                link?.let(onLink) ?: share?.let { openShare(context, it); onDismiss() }
            }) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Opens through the app's own link, like the phone's camera does, so it lands on the shared-session screen. */
private fun openShare(context: Context, link: String) = context.startActivity(
    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("pocketcode://share?u=" + android.net.Uri.encode(link)))
        .setPackage(context.packageName),
)

/**
 * Google's code scanner: Play services shows its own camera screen and hands back only the decoded text,
 * so PocketCode needs no camera permission. The result still goes through the pairing confirmation.
 */
private fun scanQr(context: Context, onPair: (Pending.Pair) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { code ->
            val raw = code.rawValue.orEmpty().trim()
            when {
                parsePairLink(raw) != null -> onPair(parsePairLink(raw)!!)
                // A session someone shared from their computer's window: open it here, in the app.
                parseShareLink(raw) != null -> openShare(context, parseShareLink(raw)!!)
                else -> Toast.makeText(context, "That QR code isn't a PocketCode pairing code or shared session.", Toast.LENGTH_LONG).show()
            }
        }
        .addOnFailureListener { Toast.makeText(context, "Couldn't open the scanner: ${it.message}", Toast.LENGTH_LONG).show() }
}

/** Pairing always asks first: a link can come from anywhere, so the user sees which address they trust. */
/**
 * Pairing as a bottom sheet: which computer, the six-digit code from its terminal (for bridges found on the
 * Wi-Fi; a scanned QR already carries a token), and the key fingerprint to compare with the terminal's.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PairDialog(p: Pending.Pair, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val needsCode = p.token.isBlank() && !p.direct
    var code by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }

    fun pair() {
        if (busy || (needsCode && code.length != 6)) return
        busy = true; error = null
        scope.launch {
            runCatching { if (p.direct) BridgeClient.pairDirect(p.urls, p.token) else BridgeClient.pair(p.url, if (needsCode) code else p.token, p.pin, Build.MODEL, p.remote) }
                .onSuccess {
                    context.app.store.add(it)
                    ConnectionService.start(context)
                    onDone()
                }
                .onFailure {
                    error = if (needsCode) "That code didn't work. Check the terminal; it changes after 5 wrong tries." else "Couldn't pair: ${it.message}"
                    code = ""
                }
            busy = false
        }
    }
    if (needsCode) LaunchedEffect(Unit) { focus.requestFocus() }

    ModalBottomSheet(onDismissRequest = { if (!busy) onDone() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.l).padding(bottom = Space.l).imePadding(),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).background(cs.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(rememberVectorPainter(Lucide.Laptop), null, Modifier.size(24.dp), tint = cs.onPrimaryContainer)
                }
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Text(p.name ?: "Pair with this computer", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(p.url.substringAfter("://").substringBefore("/auth/connect/"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (needsCode) {
                Text("Enter the code shown in its terminal", style = MaterialTheme.typography.bodyLarge)
                CodeBoxes(code, { code = it; if (it.length == 6) pair() }, enabled = !busy, modifier = Modifier.focusRequester(focus))
            } else {
                Text(
                    if (p.direct) "Connect straight to OpenCode on this computer, no bridge needed." else "This phone will be able to run your coding agent on it.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            p.pin?.let { pin ->
                Row(
                    Modifier.fillMaxWidth().background(cs.surfaceContainerHigh, RoundedCornerShape(14.dp)).padding(horizontal = Space.m, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(rememberVectorPainter(Lucide.ShieldCheck), null, Modifier.size(20.dp), tint = cs.primary)
                    Spacer(Modifier.width(Space.m))
                    Column(Modifier.weight(1f)) {
                        Text("Key  ${pin.take(8)}", fontFamily = Mono, style = MaterialTheme.typography.titleSmall)
                        Text("Must match the Key line in the terminal", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }

            // The QR carries the computer's public address when "Reach this computer over the internet" is on.
            if (!p.direct) Text(
                if (p.remote != null) "Also works away from Wi-Fi, through ${p.remote.substringAfter("://")}"
                else "Wi-Fi only. To use it anywhere, turn on Reach this computer over the internet on the computer, then scan its new code.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodyMedium) }

            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedButton(onClick = onDone, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp)) { Text("Cancel") }
                Button(onClick = ::pair, enabled = !busy && (!needsCode || code.length == 6), modifier = Modifier.weight(1f).height(52.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.onPrimary) else Text("Pair")
                }
            }
            Text("Only pair with a computer you control.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

/** Six digit boxes in two groups of three, like the terminal prints the code; one hidden text field behind them. */
@Composable
private fun CodeBoxes(code: String, onChange: (String) -> Unit, enabled: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    BasicTextField(
        code, { onChange(it.filter(Char::isDigit).take(6)) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = modifier.fillMaxWidth().semantics { contentDescription = "Six-digit pairing code" },
        decorationBox = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                repeat(6) { i ->
                    if (i == 3) Text("–", Modifier.padding(horizontal = Space.s), color = cs.outline, style = MaterialTheme.typography.titleLarge)
                    val current = i == code.length && enabled
                    Box(
                        Modifier.padding(horizontal = 3.dp).weight(1f, fill = false).widthIn(max = 52.dp).fillMaxWidth().height(60.dp)
                            .border(if (current) 2.dp else 1.dp, if (current) cs.primary else cs.outlineVariant, RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainerHigh, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(code.getOrNull(i)?.toString() ?: "", fontFamily = Mono, style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        },
    )
}

@Composable
private fun SectionLabel(text: String) = Text(
    text.uppercase(), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = Space.m, top = Space.m, bottom = Space.xs),
)
