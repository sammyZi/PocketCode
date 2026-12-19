package dev.pocketcode.app.ui

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.composables.icons.lucide.FolderPlus
import com.composables.icons.lucide.Archive
import com.composables.icons.lucide.ArchiveRestore
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Bell
import com.composables.icons.lucide.BellOff
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.File
import com.composables.icons.lucide.FoldVertical
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.GitFork
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Images
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.Mail
import com.composables.icons.lucide.MailOpen
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Pin
import com.composables.icons.lucide.PinOff
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.SquareTerminal
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.X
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
import dev.pocketcode.app.Link
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async

private data class Row(val client: BridgeClient, val session: SessionInfo, val chat: ChatState?) {
    val key get() = client.server.id + "/" + session.id
}

/** What the phone marks on a session (pinned, unread, muted), shown on its row. */
private data class Marks(val pinned: Boolean, val unread: Boolean, val muted: Boolean, val archived: Boolean = false)

/** Sessions of one bridge ([serverId]) or, as the home tab, of every paired bridge (null). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(serverId: String?, onBack: () -> Unit, onOpen: (String, String) -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val all by app.clients.collectAsState()
    val pinned by app.store.marks("pinned").collectAsState(emptySet())
    val unread by app.store.marks("unread").collectAsState(emptySet())
    val muted by app.store.marks("muted").collectAsState(emptySet())
    // Archived sessions leave the list for a section at the bottom; nothing on the computer changes.
    val archived by app.store.marks("archived").collectAsState(emptySet())
    var showArchived by remember { mutableStateOf(false) }
    val filter by app.store.appFilter.collectAsState("all")
    val collapsed by app.store.marks("collapsed").collectAsState(emptySet())
    // Project folders start folded; the ones you open stay open (kept on the phone).
    val opened by app.store.marks("opened").collectAsState(emptySet())
    val clients = if (serverId == null) all.values.toList() else listOfNotNull(all[serverId])
    if (serverId != null && clients.isEmpty()) return onBack()
    val rows by remember(clients) {
        if (clients.isEmpty()) flowOf(emptyList())
        else combine(clients.map { c -> combine(c.sessions, c.chats, c.link) { s, ch, l ->
            // Offline, the last "working" may be stale: show it only while the computer is reachable.
            s.map { Row(c, it, ch[it.id]?.let { x -> if (l == Link.Online) x else x.copy(busy = false) }) }
        } }) { lists ->
            lists.flatMap { it }.sortedByDescending { it.session.updatedAt }
        }
    }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val bottom = LocalBottomInset.current
    var refreshing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    /** The folder (and its computer) a folder header's + starts in; null for the main New session button. */
    var startIn by remember { mutableStateOf<Pair<BridgeClient, String>?>(null) }
    var renaming by remember { mutableStateOf<Row?>(null) }
    var deleting by remember { mutableStateOf<Row?>(null) }
    var info by remember { mutableStateOf<Pair<Row, List<Pair<String, String>>>?>(null) }
    var media by remember { mutableStateOf<Pair<Row, List<BridgeClient.Media>>?>(null) }
    // Export: the text waits here while the system's "Save to…" picker is open.
    var exporting by remember { mutableStateOf<String?>(null) }
    val written = { uri: android.net.Uri? ->
        val text = exporting
        exporting = null
        if (uri != null && text != null) scope.launch {
            runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }
                .onSuccess { snack.showSnackbar("Exported") }.onFailure { snack.showSnackbar("Couldn't save: ${it.message}") }
        }
        Unit
    }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), written)
    val saveMarkdown = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown"), written)

    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block() }.onFailure { snack.showSnackbar(it.message ?: "Something went wrong") } }
    // No fetch here: the list comes from the phone's cache at launch, and each connection refreshes it when it comes up.

    // Search, like Claude Desktop's sidebar: titles and folders.
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                        androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
                        androidx.compose.foundation.text.BasicTextField(
                            query, { query = it }, singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                            decorationBox = { inner -> Box { if (query.isEmpty()) Text("Search sessions", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); inner() } },
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    } else if (serverId == null) {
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
                navigationIcon = { if (serverId != null) IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                        Icon(rememberVectorPainter(if (searching) Lucide.X else Lucide.Search), if (searching) "Close search" else "Search sessions")
                    }
                },
            )
        },
        floatingActionButton = {
            if (clients.isNotEmpty()) {
                val source = remember { MutableInteractionSource() }
                ExtendedFloatingActionButton(
                    onClick = { startIn = null; creating = true },
                    icon = { Icon(rememberVectorPainter(Lucide.Plus), null) },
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
            // Each computer on its own, at once: one that's off (OpenCode not running) neither stops the others nor
            // blames them; a failure names its computer and app.
            onRefresh = {
                refreshing = true
                scope.launch {
                    val failed = clients.filter { it.link.value !is Link.Offline }.map { c ->
                        async { runCatching { c.refresh() }.exceptionOrNull()?.let { c } }
                    }.awaitAll().filterNotNull()
                    refreshing = false
                    failed.firstOrNull()?.let { c ->
                        snack.showSnackbar("Couldn't refresh ${c.apps.joinToString(" & ") { CodingApp.of(it).label }} on ${c.server.name}")
                    }
                }
            },
            modifier = Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    Modifier.widthIn(max = Space.maxContent).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + bottom + 88.dp),
                ) {
                    // Filter chips by app, once more than one app is on the paired computers. The choice is kept.
                    val apps = CodingApp.entries.filter { a -> clients.any { a.id in it.apps } || rows.any { it.session.agent == a.id } }
                    if (apps.size > 1) item(key = "filter") {
                        // Wraps instead of scrolling, so every app's chip is always in view.
                        androidx.compose.foundation.layout.FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.xs),
                            horizontalArrangement = Arrangement.spacedBy(Space.s),
                        ) {
                            AppChip("All", null, filter == "all") { scope.launch { app.store.setAppFilter("all") } }
                            apps.forEach { a -> AppChip(a.label, a, filter == a.id) { scope.launch { app.store.setAppFilter(a.id) } } }
                        }
                    }
                    // In the list, under the chips: drawn behind the list, the chips covered it.
                    if (rows.isEmpty()) item(key = "empty") {
                        Text(
                            if (clients.isEmpty()) "Pair a computer on the Bridges tab to get started."
                            else "No sessions yet. Start one and give the agent a task.",
                            Modifier.padding(Space.l),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val byApp = if (filter == "all" || apps.none { it.id == filter }) rows else rows.filter { it.session.agent == filter }
                    val q = query.trim()
                    val shown = if (q.isEmpty()) byApp else byApp.filter { it.session.title.contains(q, true) || it.session.directory.contains(q, true) }
                    if (q.isNotEmpty() && shown.isEmpty()) item(key = "nomatch") {
                        Text("No sessions match “$q”.", Modifier.padding(Space.l), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (q.isEmpty() && shown.isEmpty() && rows.isNotEmpty()) item(key = "none") {
                        Text(
                            "No ${CodingApp.of(filter).label} sessions yet.", Modifier.padding(Space.l),
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Like Claude Code's sidebar: pinned first, then a section per project folder, newest activity first.
                    // A folder's header folds it away; folded folders are kept on the phone.
                    // Each folder is one card: its header on top, its sessions inside, divided by hairlines.
                    fun row(list: List<Row>, showFolder: Boolean) = items(list, key = { it.key }) { r ->
                        val last = r == list.last()
                        val k = r.key
                        fun mark(kind: String, on: Boolean) = scope.launch { app.store.mark(kind, k, on) }
                        SessionRow(
                            r,
                            Marks(k in pinned, k in unread, k in muted, k in archived),
                            showBridge = serverId == null && clients.map { it.server.name }.distinct().size > 1,
                            showApp = filter == "all" && apps.size > 1,
                            showFolder = showFolder,
                            onOpen = { mark("unread", false); onOpen(r.client.server.id, r.session.id) },
                            modifier = Modifier.animateItem().padding(horizontal = Space.s)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerLow.let { base ->
                                        // A working session is tinted inside its folder card, like its folder's header.
                                        if (r.chat?.busy == true) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f).compositeOver(base) else base
                                    }, if (last) RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp) else RoundedCornerShape(0.dp))
                                .padding(bottom = if (last) Space.xs else 0.dp),
                            divider = !last,
                        ) { action ->
                            val id = r.session.id
                            when (action) {
                                "pin" -> mark("pinned", k !in pinned)
                                "rename" -> renaming = r
                                "copy" -> {
                                    val cb = context.getSystemService(android.content.ClipboardManager::class.java)
                                    cb.setPrimaryClip(android.content.ClipData.newPlainText("Session ID", id))
                                    act { snack.showSnackbar("Session ID copied") }
                                }
                                "unread" -> mark("unread", k !in unread)
                                "mute" -> mark("muted", k !in muted)
                                "archive" -> { mark("archived", k !in archived); if (k !in archived) mark("pinned", false) }
                                "resume" -> {
                                    // Claude Code's session id is this one: the same conversation carries on in a terminal.
                                    val cmd = "cd \"${r.session.directory}\" && claude --resume $id"
                                    val cb = context.getSystemService(android.content.ClipboardManager::class.java)
                                    cb.setPrimaryClip(android.content.ClipData.newPlainText("Resume command", cmd))
                                    act { snack.showSnackbar("Copied. Paste it in a terminal on ${r.client.server.name} to carry on there.") }
                                }
                                "compact" -> act { r.client.compact(id); snack.showSnackbar("Compacting “${r.session.title}”") }
                                "fork" -> act { onOpen(r.client.server.id, r.client.fork(id)) }
                                "json" -> act { exporting = r.client.exportJson(id); saveJson.launch("${fileName(r.session.title)}.json") }
                                "markdown" -> act {
                                    if (r.client.chats.value[id] == null) r.client.open(id)
                                    exporting = markdown(r.session.title, r.client.chats.value[id] ?: ChatState())
                                    saveMarkdown.launch("${fileName(r.session.title)}.md")
                                }
                                "media" -> act { media = r to r.client.media(id) }
                                "info" -> act { info = r to r.client.details(id) }
                                "delete" -> deleting = r
                            }
                        }
                    }
                    val archivedRows = shown.filter { it.key in archived }
                    val live = shown.filterNot { it.key in archived }
                    val pinnedRows = live.filter { it.key in pinned }
                    if (pinnedRows.isNotEmpty()) {
                        item(key = "h:pinned") { FolderHeader("Pinned", pinnedRows.size, open = "pinned" !in collapsed, pin = true, modifier = Modifier.animateItem()) { scope.launch { app.store.mark("collapsed", "pinned", "pinned" !in collapsed) } } }
                        if ("pinned" !in collapsed) row(pinnedRows, showFolder = true)
                    }
                    live.filterNot { it.key in pinned }.groupBy { folderKey(it.session.directory) }.entries
                        .sortedByDescending { e -> e.value.maxOf { it.session.updatedAt } }
                        .forEach { (key, list) ->
                            val path = projectOf(list.first().session.directory)
                            // Searching opens every folder with a match, so results aren't hidden behind a fold.
                            val open = key in opened || q.isNotEmpty()
                            val working = list.count { it.chat?.busy == true }
                            val waiting = list.count { (it.chat?.approvals?.size ?: 0) + (it.chat?.questions?.size ?: 0) > 0 }
                            item(key = "h:$key") {
                                FolderHeader(folderName(path), list.size, open = open, working = working, waiting = waiting, modifier = Modifier.animateItem(),
                                    onNew = { startIn = list.first().client to path; creating = true }) {
                                    scope.launch { app.store.mark("opened", key, key !in opened) }
                                }
                            }
                            if (open) row(list, showFolder = false)
                        }
                    if (archivedRows.isNotEmpty()) {
                        item(key = "h:archived") {
                            FolderHeader("Archived", archivedRows.size, open = showArchived || q.isNotEmpty(), modifier = Modifier.animateItem()) { showArchived = !showArchived }
                        }
                        if (showArchived || q.isNotEmpty()) row(archivedRows, showFolder = true)
                    }
                }
            }
        }
    }

    if (creating) {
        NewSessionDialog(clients, filter, rows.map { projectOf(it.session.directory) }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }.take(12), start = startIn, onDismiss = { creating = false }) { c, title, dir, agent, worktree ->
            creating = false
            act { onOpen(c.server.id, c.create(title, dir, agent, worktree).id) }
        }
    }
    renaming?.let { r ->
        TextPrompt("Rename session", r.session.title, "Title", onDismiss = { renaming = null }) { renaming = null; act { r.client.rename(r.session.id, it) } }
    }
    info?.let { (r, rows) ->
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text("Session info") },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        rows.forEach { (label, value) ->
                            Column {
                                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = if (label in setOf("ID", "Folder", "Parent")) Mono else null)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { info = null }) { Text("Done") } },
        )
    }
    media?.let { (r, files) ->
        AlertDialog(
            onDismissRequest = { media = null },
            title = { Text("Session media") },
            text = {
                if (files.isEmpty()) Text("No files were sent or made in “${r.session.title}”.")
                else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    files.forEach { f ->
                        val image = remember(f) {
                            f.bytes?.takeIf { f.mime.startsWith("image/") }?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                        }
                        var viewing by remember { mutableStateOf(false) }
                        if (viewing && image != null) PhotoViewer(image, f.name) { viewing = false }
                        if (image != null) androidx.compose.foundation.Image(
                            image, f.name, Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(MaterialTheme.shapes.medium).clickable { viewing = true },
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(rememberVectorPainter(if (image != null) Lucide.Image else Lucide.File), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(Space.s))
                            Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            f.bytes?.let { Text(android.text.format.Formatter.formatShortFileSize(context, it.size.toLong()), style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { media = null }) { Text("Done") } },
        )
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

/** Claude Code worktrees live in `<project>/.claude/worktrees/<name>`: they belong with their project. */
private val worktreeDir = Regex("^(.*)/\\.claude/worktrees/([^/]+)$")
internal fun projectOf(dir: String) = dir.replace('\\', '/').trimEnd('/').let { d -> worktreeDir.matchEntire(d)?.groupValues?.get(1) ?: d }
internal fun worktreeOf(dir: String) = worktreeDir.matchEntire(dir.replace('\\', '/').trimEnd('/'))?.groupValues?.get(2)
private fun folderKey(dir: String) = projectOf(dir).lowercase()
private fun folderName(dir: String) = dir.replace('\\', '/').trimEnd('/').substringAfterLast('/').ifEmpty { dir.ifEmpty { "No folder" } }

/** The top of a folder's card: folder icon, name, session count and a chevron that folds it. Folded, the card is just this. */
@Composable
private fun FolderHeader(
    name: String, count: Int, open: Boolean, pin: Boolean = false, working: Int = 0, waiting: Int = 0,
    modifier: Modifier = Modifier, onNew: (() -> Unit)? = null, onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shape = if (open) RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp) else RoundedCornerShape(20.dp)
    // A project with something running (or waiting on you) stands out even folded: tinted, outlined, and says how many.
    val accent = when { waiting > 0 -> Aurora.waiting; working > 0 -> Aurora.working; else -> null }
    val tint = if (pin) cs.primary else Aurora.of(name)
    Row(
        modifier.padding(start = Space.s, end = Space.s, top = Space.m).fillMaxWidth().clip(shape)
            .background(accent?.copy(alpha = 0.14f)?.compositeOver(cs.surfaceContainerLow) ?: cs.surfaceContainerLow)
            .then(if (accent != null) Modifier.border(1.dp, accent.copy(alpha = 0.5f), shape) else Modifier)
            .clickable(onClick = onToggle).padding(horizontal = Space.m, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(rememberVectorPainter(if (pin) Lucide.Pin else Lucide.Folder), null, Modifier.size(16.dp), tint = tint)
        }
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (accent != null) Text(
            if (waiting > 0) "$waiting waiting" else "$working working", style = MaterialTheme.typography.labelMedium, color = cs.surface,
            modifier = Modifier.clip(CircleShape).background(accent).padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Text("$count", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
            modifier = Modifier.clip(CircleShape).background(cs.surfaceContainerHighest).padding(horizontal = 8.dp, vertical = 2.dp))
        // Start a session in this project, without picking its folder again.
        if (onNew != null) Box(
            Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onNew).semantics { contentDescription = "New session in $name" },
            contentAlignment = Alignment.Center,
        ) { Icon(rememberVectorPainter(Lucide.Plus), null, Modifier.size(18.dp), tint = tint) }
        Icon(rememberVectorPainter(if (open) Lucide.ChevronUp else Lucide.ChevronDown), if (open) "Fold" else "Unfold", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
    }
}

/** A filter chip: filled in the primary color with a check when selected, so the choice reads at a glance. */
@Composable
private fun AppChip(label: String, app: CodingApp?, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    FilterChip(
        selected, onClick,
        label = { Text(label, fontWeight = if (selected) FontWeight.SemiBold else null) },
        leadingIcon = {
            if (selected) Icon(rememberVectorPainter(Lucide.Check), null, Modifier.size(18.dp))
            else app?.let { AppMark(it, size = 18.dp) }
        },
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = cs.primary, selectedLabelColor = cs.onPrimary, selectedLeadingIconColor = cs.onPrimary,
        ),
    )
}

@Composable
private fun SessionRow(r: Row, marks: Marks, showBridge: Boolean, showApp: Boolean, showFolder: Boolean, onOpen: () -> Unit, modifier: Modifier, divider: Boolean = false, onAction: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    val s = r.session
    val busy = r.chat?.busy == true
    val pending = (r.chat?.approvals?.size ?: 0) + (r.chat?.questions?.size ?: 0)
    val time = DateUtils.getRelativeTimeSpanString(s.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
    val folder = s.directory.substringAfterLast('\\').substringAfterLast('/')
    val cs = MaterialTheme.colorScheme
    val line = cs.outlineVariant.copy(alpha = 0.5f)
    ListItem(
        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = modifier.clickable(onClick = onOpen).drawBehind {
            // A hairline between sessions in the same folder card.
            if (divider) drawLine(line, androidx.compose.ui.geometry.Offset(16.dp.toPx(), size.height), androidx.compose.ui.geometry.Offset(size.width - 16.dp.toPx(), size.height), 1.dp.toPx())
        },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (marks.unread) Box(Modifier.size(8.dp).background(cs.primary, CircleShape))
                if (showApp) AppMark(CodingApp.of(s.agent), size = 22.dp)
                Text(
                    s.title.ifBlank { "Untitled" }, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (marks.unread) FontWeight.SemiBold else null,
                )
                if (marks.pinned) Icon(rememberVectorPainter(Lucide.Pin), "Pinned", Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                if (marks.muted) Icon(rememberVectorPainter(Lucide.BellOff), "Muted", Modifier.size(14.dp), tint = cs.onSurfaceVariant)
            }
        },
        supportingContent = {
            val status = when {
                pending > 0 -> "Waiting for you"
                busy -> "Working"
                else -> null
            }
            val parts = listOfNotNull(worktreeOf(s.directory)?.let { "worktree $it" }, folder.takeIf { showFolder && worktreeOf(s.directory) == null },
                time.toString(), r.client.server.name.takeIf { showBridge })
            val statusColor = if (pending > 0) Aurora.waiting else Aurora.working
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    status?.let { withStyle(androidx.compose.ui.text.SpanStyle(color = statusColor, fontWeight = FontWeight.SemiBold)) { append(it) }; append(" · ") }
                    append(parts.joinToString(" · "))
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            // The project's colour, so sessions from one folder belong together wherever they're listed.
            val tint = Aurora.of(folderName(projectOf(s.directory)))
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.24f)), contentAlignment = Alignment.Center) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Aurora.working, strokeWidth = 2.dp)
                else Text(s.title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "·", color = tint, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pending > 0) Badge(containerColor = Aurora.waiting, contentColor = cs.surface) { Text("$pending") }
                Box {
                    IconButton(onClick = { menu = true; export = false }) { Icon(rememberVectorPainter(Lucide.EllipsisVertical), "More for ${s.title}") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        @Composable
                        fun item(label: String, icon: ImageVector, action: String, color: androidx.compose.ui.graphics.Color = cs.onSurface) = DropdownMenuItem(
                            text = { Text(label, color = color) },
                            leadingIcon = { Icon(rememberVectorPainter(icon), null, Modifier.size(20.dp), tint = color) },
                            onClick = { menu = false; onAction(action) },
                        )
                        item(if (marks.pinned) "Unpin" else "Pin", if (marks.pinned) Lucide.PinOff else Lucide.Pin, "pin")
                        item("Rename", Lucide.Pencil, "rename")
                        item("Copy session ID", Lucide.Copy, "copy")
                        item(if (marks.unread) "Mark as read" else "Mark as unread", if (marks.unread) Lucide.MailOpen else Lucide.Mail, "unread")
                        item(if (marks.muted) "Unmute" else "Mute", if (marks.muted) Lucide.Bell else Lucide.BellOff, "mute")
                        item(if (marks.archived) "Unarchive" else "Archive", if (marks.archived) Lucide.ArchiveRestore else Lucide.Archive, "archive")
                        if (r.session.agent == "claude") item("Continue on computer", Lucide.SquareTerminal, "resume")
                        HorizontalDivider()
                        // Compact and fork are OpenCode's; JSON, media and info need OpenCode 2 paired directly.
                        val oc = CodingApp.of(r.session.agent) == CodingApp.OPENCODE
                        val direct = r.client.server.direct
                        if (oc) item("Compact", Lucide.FoldVertical, "compact")
                        if (oc) item("Fork", Lucide.GitFork, "fork")
                        DropdownMenuItem(
                            text = { Text("Export") },
                            leadingIcon = { Icon(rememberVectorPainter(Lucide.Share2), null, Modifier.size(20.dp)) },
                            trailingIcon = { Icon(rememberVectorPainter(if (export) Lucide.ChevronUp else Lucide.ChevronDown), null, Modifier.size(18.dp)) },
                            onClick = { export = !export },
                        )
                        if (export) {
                            DropdownMenuItem(text = { Text("As Markdown") }, onClick = { menu = false; onAction("markdown") }, modifier = Modifier.padding(start = Space.l))
                            if (direct) DropdownMenuItem(text = { Text("As JSON") }, onClick = { menu = false; onAction("json") }, modifier = Modifier.padding(start = Space.l))
                        }
                        if (direct) item("Session media", Lucide.Images, "media")
                        if (direct) item("Session info", Lucide.Info, "info")
                        HorizontalDivider()
                        item("Delete session", Lucide.Trash2, "delete", cs.error)
                    }
                }
            }
        },
    )
}

/** A session's chat as Markdown: prompts as quotes, replies as they are, tools as one line with their input. */
private fun markdown(title: String, chat: ChatState): String = buildString {
    append("# ").append(title.ifBlank { "Untitled" }).append("\n\n")
    chat.items.forEach { item ->
        when (item) {
            is dev.pocketcode.app.TextItem -> when {
                item.reasoning -> {}
                item.role == "user" -> append(item.text.lines().joinToString("\n") { "> $it" }).append("\n\n")
                else -> append(item.text.trim()).append("\n\n")
            }
            is dev.pocketcode.app.ToolItem -> append("- `").append(item.call.name).append("` ").append(item.call.input.lineSequence().firstOrNull().orEmpty()).append("\n\n")
            is dev.pocketcode.app.NoticeItem -> append("_").append(item.text).append("_\n\n")
            is dev.pocketcode.app.ImageItem -> append("_(image)_\n\n")
        }
    }
}

private fun fileName(title: String) = title.ifBlank { "session" }.replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().take(60).ifBlank { "session" }

@Composable
private fun NewSessionDialog(clients: List<BridgeClient>, filter: String, folders: List<String>, start: Pair<BridgeClient, String>? = null, onDismiss: () -> Unit, onCreate: (BridgeClient, String, String, String?, Boolean) -> Unit) {
    var worktree by remember { mutableStateOf(false) }
    var client by remember { mutableStateOf(start?.first ?: clients.firstOrNull { filter in it.apps } ?: clients.first()) }
    var agent by remember(client) { mutableStateOf(filter.takeIf { it in client.apps } ?: client.apps.first()) }
    var title by remember { mutableStateOf("") }
    // Folders you already work in, most used first, then the computer's default: picked, not typed on a phone keyboard.
    val choices = remember(client, folders) { (listOfNotNull(start?.second) + folders + listOfNotNull(client.info?.defaultDirectory?.ifBlank { null })).distinct().take(6) }
    var dir by remember(client) { mutableStateOf(choices.firstOrNull().orEmpty()) }
    var typing by remember(client) { mutableStateOf(choices.isEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New session") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                if (clients.size > 1) {
                    clients.forEach { c ->
                        Row(Modifier.fillMaxWidth().clickable { client = c }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = c == client, onClick = { client = c })
                            Text(c.server.name)
                        }
                    }
                }
                if (client.apps.size > 1) {
                    Text("App", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    client.apps.forEach { id ->
                        val a = CodingApp.of(id)
                        Row(Modifier.fillMaxWidth().clickable { agent = id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = agent == id, onClick = { agent = id })
                            AppMark(a)
                            Spacer(Modifier.width(Space.s))
                            Text(a.label)
                        }
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("Title (optional)") }, singleLine = true)
                Text("Folder", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Space.xs))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    choices.forEach { f -> FolderChoice(f, selected = !typing && dir == f) { dir = f; typing = false } }
                    FolderChoice(null, selected = typing) { typing = true; dir = "" }
                }
                if (typing) OutlinedTextField(
                    dir, { dir = it }, label = { Text("Path on ${client.server.name}") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
                )
                // Like Claude Code: the session gets its own branch and copy of the files, so parallel sessions don't collide.
                if (!client.server.direct) Row(Modifier.fillMaxWidth().clickable { worktree = !worktree }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("New worktree", style = MaterialTheme.typography.bodyLarge)
                        Text("Its own branch and files, apart from your other sessions", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(worktree, { worktree = it })
                }
            }
        },
        confirmButton = { TextButton(enabled = dir.isNotBlank(), onClick = { onCreate(client, title, dir, agent.takeIf { it != "opencode" }, worktree) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One folder to start in: its project colour, name and full path; null is "Other folder…", for typing a path. */
@Composable
private fun FolderChoice(path: String?, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val name = path?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')?.ifBlank { path }
    val tint = if (path == null) cs.onSurfaceVariant else Aurora.of(name!!)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).background(if (selected) cs.primary.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            Icon(rememberVectorPainter(if (path == null) Lucide.FolderPlus else Lucide.Folder), null, Modifier.size(16.dp), tint = tint)
        }
        Column(Modifier.weight(1f)) {
            Text(name ?: "Other folder…", style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (path != null) Text(path, style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono), color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        if (selected) Icon(rememberVectorPainter(Lucide.Check), "Selected", Modifier.size(18.dp), tint = cs.primary)
    }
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
