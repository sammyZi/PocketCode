package dev.pocketcode.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pocketcode.app.BridgeClient
import dev.pocketcode.app.ChatState
import dev.pocketcode.app.app
import dev.pocketcode.protocol.SessionInfo
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private data class Row(val client: BridgeClient, val session: SessionInfo, val chat: ChatState?)

/** Sessions of one bridge ([serverId]) or, as the home tab, of every paired bridge (null). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(serverId: String?, onBack: () -> Unit, onOpen: (String, String) -> Unit) {
    val all by LocalContext.current.app.clients.collectAsState()
    val clients = if (serverId == null) all.values.toList() else listOfNotNull(all[serverId])
    if (serverId != null && clients.isEmpty()) return onBack()
    val rows by remember(clients) {
        if (clients.isEmpty()) flowOf(emptyList())
        else combine(clients.map { c -> combine(c.sessions, c.chats) { s, ch -> s.map { Row(c, it, ch[it.id]) } } }) { lists ->
            lists.flatMap { it }.sortedByDescending { it.session.updatedAt }
        }
    }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val bottom = LocalBottomInset.current
    var refreshing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Row?>(null) }
    var deleting by remember { mutableStateOf<Row?>(null) }

    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block() }.onFailure { snack.showSnackbar(it.message ?: "Something went wrong") } }
    LaunchedEffect(clients.map { it.server.id }) { clients.forEach { c -> runCatching { c.refresh() } } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (serverId == null) {
                        Text("Sessions")
                    } else {
                        val c = clients.first()
                        val link by c.link.collectAsState()
                        Column {
                            Text(c.server.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(link.label(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                },
                navigationIcon = { if (serverId != null) IconButton(onClick = onBack) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), "Back") } },
            )
        },
        floatingActionButton = {
            if (clients.isNotEmpty()) {
                val source = remember { MutableInteractionSource() }
                ExtendedFloatingActionButton(
                    onClick = { creating = true },
                    icon = { Icon(painterResource(Lucide.drawable.lucide_ic_plus), null) },
                    text = { Text("New session") },
                    interactionSource = source,
                    modifier = Modifier.padding(bottom = bottom).pressScale(source),
                )
            }
        },
        snackbarHost = { SnackbarHost(snack, Modifier.padding(bottom = bottom)) },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; act { try { clients.forEach { it.refresh() } } finally { refreshing = false } } },
            modifier = Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                if (rows.isEmpty()) {
                    Text(
                        if (clients.isEmpty()) "Pair a computer on the Bridges tab to get started."
                        else "No sessions yet. Start one and give the agent a task.",
                        Modifier.widthIn(max = Space.maxContent).padding(Space.l),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(
                    Modifier.widthIn(max = Space.maxContent).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + bottom + 88.dp),
                ) {
                    items(rows, key = { it.client.server.id + it.session.id }) { r ->
                        SessionRow(
                            r,
                            showBridge = serverId == null && clients.size > 1,
                            onOpen = { onOpen(r.client.server.id, r.session.id) },
                            onRename = { renaming = r },
                            onDelete = { deleting = r },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        NewSessionDialog(clients, onDismiss = { creating = false }) { c, title, dir ->
            creating = false
            act { onOpen(c.server.id, c.create(title, dir).id) }
        }
    }
    renaming?.let { r ->
        TextPrompt("Rename session", r.session.title, "Title", onDismiss = { renaming = null }) { renaming = null; act { r.client.rename(r.session.id, it) } }
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this session?") },
            text = { Text("“${r.session.title}” and its history are removed from the computer. Files the agent changed stay as they are.") },
            confirmButton = { TextButton(onClick = { deleting = null; act { r.client.delete(r.session.id) } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SessionRow(r: Row, showBridge: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit, modifier: Modifier) {
    var menu by remember { mutableStateOf(false) }
    val s = r.session
    val busy = r.chat?.busy == true
    val pending = r.chat?.approvals?.size ?: 0
    val time = DateUtils.getRelativeTimeSpanString(s.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
    val folder = s.directory.substringAfterLast('\\').substringAfterLast('/')
    ListItem(
        modifier = modifier.clickable(onClick = onOpen),
        headlineContent = {
            Text(s.title.ifBlank { "Untitled" }, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.shared("title-${s.id}"))
        },
        supportingContent = {
            val where = if (showBridge) "${r.client.server.name} · $folder" else folder
            val status = when {
                pending > 0 -> "Waiting for you · "
                busy -> "Working · "
                else -> ""
            }
            Text("$status$time · $where", maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingContent = if (busy) {
            { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pending > 0) Badge(containerColor = MaterialTheme.colorScheme.tertiary) { Text("$pending") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(painterResource(Lucide.drawable.lucide_ic_ellipsis_vertical), "More for ${s.title}") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        },
    )
}

@Composable
private fun NewSessionDialog(clients: List<BridgeClient>, onDismiss: () -> Unit, onCreate: (BridgeClient, String, String) -> Unit) {
    var client by remember { mutableStateOf(clients.first()) }
    var title by remember { mutableStateOf("") }
    var dir by remember(client) { mutableStateOf(client.info?.defaultDirectory.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                if (clients.size > 1) {
                    clients.forEach { c ->
                        Row(Modifier.fillMaxWidth().clickable { client = c }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = c == client, onClick = { client = c })
                            Text(c.server.name)
                        }
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("Title (optional)") }, singleLine = true)
                OutlinedTextField(dir, { dir = it }, label = { Text("Folder on the computer") }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono))
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(client, title, dir) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun TextPrompt(title: String, initial: String, label: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
