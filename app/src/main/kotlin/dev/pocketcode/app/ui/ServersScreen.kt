package dev.pocketcode.app.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import android.os.Build
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.painterResource
import com.composables.icons.lucide.R as Lucide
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
                    IconButton(onClick = { pasting = true }) { Icon(painterResource(Lucide.drawable.lucide_ic_clipboard_paste), "Paste pairing link") }
                },
            )
        },
        floatingActionButton = {
            val source = remember { MutableInteractionSource() }
            ExtendedFloatingActionButton(
                onClick = { scanQr(context) { pasted = it } },
                icon = { Icon(painterResource(Lucide.drawable.lucide_ic_scan_qr_code), null) },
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
                        leadingContent = { Icon(painterResource(Lucide.drawable.lucide_ic_wifi), null) },
                        headlineContent = { Text("Allow access to your Wi-Fi") },
                        supportingContent = { Text("Needed to find and reach the computer running the bridge.") },
                        trailingContent = { TextButton(onClick = { askLan.launch(LOCAL_NETWORK) }) { Text("Allow") } },
                    )
                }
                if (nearby.isNotEmpty()) {
                    item { SectionLabel("On this Wi-Fi") }
                    items(nearby, key = { "near-" + it.url }) { n ->
                        ListItem(
                            leadingContent = { Icon(painterResource(Lucide.drawable.lucide_ic_laptop), null, tint = MaterialTheme.colorScheme.primary) },
                            headlineContent = { Text(n.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(n.url.removePrefix("https://"), fontFamily = Mono) },
                            trailingContent = { Text("Pair", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) },
                            modifier = Modifier.animateItem().clickable { pasted = Pending.Pair(n.url, "", n.pin) },
                        )
                    }
                }
                if (clients.isEmpty()) {
                    item { EmptyBridges(Modifier.padding(Space.l)) }
                } else {
                    if (nearby.isNotEmpty()) item { SectionLabel("Paired") }
                    items(clients.values.toList(), key = { it.server.id }) { c -> ServerRow(c, onOpen, onApprovals, onTools, Modifier.animateItem()) }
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
        Icon(painterResource(Lucide.drawable.lucide_ic_laptop), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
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
private fun ServerRow(c: BridgeClient, onOpen: (String) -> Unit, onApprovals: (String) -> Unit, onTools: (String) -> Unit, modifier: Modifier) {
    val link by c.link.collectAsState()
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    ListItem(
        modifier = modifier.clickable { onOpen(c.server.id) },
        leadingContent = { StatusDot(link) },
        headlineContent = { Text(c.server.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text("${c.server.url} · ${link.label()}", maxLines = 2) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(painterResource(Lucide.drawable.lucide_ic_ellipsis_vertical), "More for ${c.server.name}") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("OpenCode: files, terminal, MCP…") }, onClick = {
                            menu = false
                            onTools(c.server.id)
                        })
                        DropdownMenuItem(text = { Text("Approvals and rules") }, onClick = {
                            menu = false
                            onApprovals(c.server.id)
                        })
                        DropdownMenuItem(text = { Text("Forget this bridge") }, onClick = {
                            menu = false
                            context.app.scope.launch { context.app.store.remove(c.server.id) }
                        })
                    }
                }
                Icon(painterResource(Lucide.drawable.lucide_ic_chevron_right), null)
            }
        },
    )
}

@Composable
fun StatusDot(link: Link) {
    val color = when (link) {
        Link.Online -> MaterialTheme.colorScheme.primary
        Link.Connecting -> MaterialTheme.colorScheme.outline
        is Link.Offline -> MaterialTheme.colorScheme.error
    }
    Box(Modifier.size(10.dp).background(color, CircleShape).semantics { contentDescription = link.label() })
}

fun Link.label(): String = when (this) {
    Link.Online -> "Online"
    Link.Connecting -> "Connecting…"
    is Link.Offline -> "Offline: $reason"
}

@Composable
private fun PasteLinkDialog(onDismiss: () -> Unit, onLink: (Pending.Pair) -> Unit) {
    var text by remember { mutableStateOf("") }
    val link = remember(text) { parsePairLink(text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste pairing link") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("pocketcode://pair?…") },
                isError = text.isNotBlank() && link == null,
                supportingText = { Text("The bridge prints this link under the QR code.") },
            )
        },
        confirmButton = { TextButton(enabled = link != null, onClick = { link?.let(onLink) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Google's code scanner: Play services shows its own camera screen and hands back only the decoded text,
 * so PocketCode needs no camera permission. The result still goes through the pairing confirmation.
 */
private fun scanQr(context: Context, onPair: (Pending.Pair) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { code ->
            parsePairLink(code.rawValue)?.let(onPair)
                ?: Toast.makeText(context, "That QR code isn't a PocketCode pairing code.", Toast.LENGTH_LONG).show()
        }
        .addOnFailureListener { Toast.makeText(context, "Couldn't open the scanner: ${it.message}", Toast.LENGTH_LONG).show() }
}

/** Pairing always asks first: a link can come from anywhere, so the user sees which address they trust. */
@Composable
private fun PairDialog(p: Pending.Pair, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Found on the network rather than scanned: no token yet, so ask for the code the terminal shows.
    val needsCode = p.token.isBlank()
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Pair with this computer?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text("This phone will be able to run your coding agent on:")
                CodeChip(p.url)
                if (needsCode) {
                    OutlinedTextField(
                        code, { code = it.filter(Char::isDigit).take(6) },
                        label = { Text("Code shown on the computer") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = Mono),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // Anyone on the Wi-Fi can announce a bridge; the key must match what the real terminal prints.
                    p.pin?.let { Text("Check the computer shows key ${it.take(8)}", style = MaterialTheme.typography.bodySmall, fontFamily = Mono) }
                }
                Text("Only pair with a computer you control.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (!needsCode || code.length == 6), onClick = {
                busy = true
                scope.launch {
                    runCatching { BridgeClient.pair(p.url, if (needsCode) code else p.token, p.pin, Build.MODEL) }
                        .onSuccess {
                            context.app.store.add(it)
                            ConnectionService.start(context)
                            onDone()
                        }
                        .onFailure { error = "Couldn't pair: ${it.message}" }
                    busy = false
                }
            }) { Text(if (busy) "Pairing…" else "Pair") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text("Cancel") } },
    )
}

@Composable
private fun SectionLabel(text: String) = Text(
    text.uppercase(), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = Space.m, top = Space.m, bottom = Space.xs),
)
