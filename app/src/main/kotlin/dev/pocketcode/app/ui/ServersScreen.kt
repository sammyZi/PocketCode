package dev.pocketcode.app.ui

import android.net.Uri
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
import dev.pocketcode.app.Link
import dev.pocketcode.app.Pending
import dev.pocketcode.app.app
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(pair: Pending.Pair?, onPairHandled: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val clients by context.app.clients.collectAsState()
    var pasting by remember { mutableStateOf(false) }
    val bottom = LocalBottomInset.current
    var pasted by remember { mutableStateOf<Pending.Pair?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Bridges") }) },
        floatingActionButton = {
            val source = remember { MutableInteractionSource() }
            ExtendedFloatingActionButton(
                onClick = { pasting = true },
                icon = { Icon(painterResource(Lucide.drawable.lucide_ic_plus), null) },
                text = { Text("Pair") },
                interactionSource = source,
                modifier = Modifier.padding(bottom = bottom).pressScale(source),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            if (clients.isEmpty()) {
                EmptyBridges(Modifier.widthIn(max = Space.maxContent).padding(Space.l))
            } else {
                LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), contentPadding = PaddingValues(bottom = bottom + 88.dp)) {
                    items(clients.values.toList(), key = { it.server.id }) { c -> ServerRow(c, onOpen, Modifier.animateItem()) }
                }
            }
        }
    }

    if (pasting) {
        PasteLinkDialog(onDismiss = { pasting = false }, onLink = { url, token ->
            pasting = false
            pasted = Pending.Pair(url, token)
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
        Step(1, "On your computer, start OpenCode:", "opencode serve")
        Step(2, "In your project folder, start the bridge:", "bridge")
        Step(3, "Scan the QR code it prints with your camera, or tap Pair and paste the link.", null)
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
private fun ServerRow(c: BridgeClient, onOpen: (String) -> Unit, modifier: Modifier) {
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
private fun PasteLinkDialog(onDismiss: () -> Unit, onLink: (String, String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val uri = remember(text) { runCatching { Uri.parse(text.trim()) }.getOrNull() }
    val url = uri?.takeIf { it.scheme == "pocketcode" }?.getQueryParameter("u")
    val token = uri?.takeIf { it.scheme == "pocketcode" }?.getQueryParameter("t")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste pairing link") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("pocketcode://pair?…") },
                isError = text.isNotBlank() && (url == null || token == null),
                supportingText = { Text("The bridge prints this link under the QR code.") },
            )
        },
        confirmButton = { TextButton(enabled = url != null && token != null, onClick = { onLink(url!!, token!!) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Pairing always asks first: a link can come from anywhere, so the user sees which address they trust. */
@Composable
private fun PairDialog(p: Pending.Pair, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Pair with this computer?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text("This phone will be able to run your coding agent on:")
                CodeChip(p.url)
                Text("Only pair with a computer you control.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { BridgeClient.pair(p.url, p.token, Build.MODEL) }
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
