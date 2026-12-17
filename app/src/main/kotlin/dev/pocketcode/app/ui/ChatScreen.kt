package dev.pocketcode.app.ui

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.asImageBitmap
import dev.pocketcode.app.BgTask
import dev.pocketcode.app.ImageItem
import dev.pocketcode.app.AgentMode
import dev.pocketcode.app.ConfigOption
import androidx.compose.material3.FilterChip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowDown
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowUp
import com.composables.icons.lucide.Bot
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.CircleAlert
import com.composables.icons.lucide.CircleCheck
import com.composables.icons.lucide.Code
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.CornerDownRight
import com.composables.icons.lucide.EllipsisVertical
import com.composables.icons.lucide.File
import com.composables.icons.lucide.FileDiff
import com.composables.icons.lucide.FolderTree
import com.composables.icons.lucide.GitFork
import com.composables.icons.lucide.Globe
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.ListTodo
import com.composables.icons.lucide.Mic
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Redo2
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.Shrink
import com.composables.icons.lucide.Square
import com.composables.icons.lucide.Terminal
import com.composables.icons.lucide.TextCursor
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.Undo2
import com.composables.icons.lucide.X
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.model.rememberMarkdownState
import dev.pocketcode.app.BridgeClient
import dev.pocketcode.app.ChatState
import dev.pocketcode.app.Handoff
import dev.pocketcode.app.Item
import dev.pocketcode.app.Link
import dev.pocketcode.app.NoticeItem
import dev.pocketcode.app.TextItem
import dev.pocketcode.app.ToolItem
import dev.pocketcode.app.app
import dev.pocketcode.protocol.Attachment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.InputChip
import dev.pocketcode.app.OcAgent
import dev.pocketcode.app.OcCommand
import dev.pocketcode.app.OcSession
import dev.pocketcode.app.builtinCommands
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.pocketcode.protocol.ModelInfo
import dev.pocketcode.protocol.ModelRef
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    serverId: String,
    sessionId: String,
    onBack: () -> Unit,
    onDiff: () -> Unit,
    onOpenSession: (String) -> Unit,
    onFiles: () -> Unit,
    onTerminal: () -> Unit,
    onOpenFile: (String) -> Unit = {},
    onBrowser: () -> Unit = {},
) {
    val app = LocalContext.current.app
    val client = app.clients.collectAsState().value[serverId] ?: return onBack()
    val link by client.link.collectAsState()
    // An offline computer can't say it finished: don't claim it's still working. Back online, its state returns.
    val chat = (client.chats.collectAsState().value[sessionId] ?: ChatState()).let { if (link == Link.Online) it else it.copy(busy = false) }
    val sessions by client.sessions.collectAsState()
    val choice = client.modelChoice.collectAsState().value[sessionId]
    val title = sessions.firstOrNull { it.id == sessionId }?.title?.ifBlank { null } ?: "Session"
    // Claude Code (and Grok Build) run through the bridge's ACP client: chat, approvals, models and to-dos, none of
    // OpenCode's session tools. [claude] is that layout; [isClaude] adds what only Claude Code has (its orange, usage limits).
    // Decided once per chat: a list refresh that briefly lacks the session must not swap the whole screen (and the
    // voice recorder in it) between two layouts. A Claude-only bridge's sessions are all Claude Code's.
    val agentOf = sessions.firstOrNull { it.id == sessionId }?.agent
    val claude = rememberSaveable(sessionId, agentOf != null) {
        agentOf?.let { it == CodingApp.CLAUDE.id || it == CodingApp.GROK.id || it == CodingApp.CURSOR.id } ?: (!client.server.direct && "opencode" !in client.apps)
    }
    // A Cursor chat is read here and continued in the Cursor app.
    val readOnly = agentOf == CodingApp.CURSOR.id
    val isClaude = claude && agentOf != CodingApp.GROK.id && !readOnly
    // Claude Code chats wear Claude's orange, like Claude Code Desktop: buttons, ticks, tool names, the activity line.
    val cs0 = MaterialTheme.colorScheme
    if (isClaude && cs0.primary != ClaudeOrange) {
        val tint = ClaudeOrange.copy(alpha = 0.16f).compositeOver(cs0.surface)
        MaterialTheme(colorScheme = cs0.copy(primary = ClaudeOrange, onPrimary = Color.White, primaryContainer = tint, onPrimaryContainer = ClaudeOrange, secondaryContainer = tint, onSecondaryContainer = ClaudeOrange)) {
            ChatScreen(serverId, sessionId, onBack, onDiff, onOpenSession, onFiles, onTerminal, onOpenFile, onBrowser)
        }
        return
    }
    val hasOpenCode = "opencode" in client.apps
    val online = link == Link.Online
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var children by remember { mutableStateOf<List<OcSession>?>(null) }
    var held by remember { mutableStateOf<TextItem?>(null) }
    var editing by remember { mutableStateOf<TextItem?>(null) }
    var retrying by remember { mutableStateOf<TextItem?>(null) }
    var selecting by remember { mutableStateOf<TextItem?>(null) }
    val commands by client.commands.collectAsState()
    val agents by client.agents.collectAsState()
    val agent = client.agentChoice.collectAsState().value[sessionId]
    val clipboard = LocalClipboardManager.current

    DisposableEffect(sessionId) {
        app.visibleSession = sessionId
        // Opening the chat answers its notification.
        runCatching { androidx.core.app.NotificationManagerCompat.from(app).cancel(sessionId.hashCode()) }
        onDispose { if (app.visibleSession == sessionId) app.visibleSession = null }
    }
    // Until the history arrives, show a spinner, not the empty-session hint.
    var loaded by remember(sessionId) { mutableStateOf(false) }
    var loadError by remember(sessionId) { mutableStateOf<String?>(null) }
    var retry by remember(sessionId) { mutableStateOf(0) }
    // Offline, there's nothing to ask: the offline card shows instead, and the history loads once the computer is back.
    LaunchedEffect(sessionId, retry, online) {
        loaded = false; loadError = null
        if (!online) return@LaunchedEffect
        runCatching { client.open(sessionId) }.onFailure { loadError = it.message ?: "The computer didn't answer" }
        loaded = true
    }
    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block() }.onFailure { snack.showSnackbar(it.message ?: "Failed") } }
    fun share() = act {
        val url = client.share(sessionId) ?: return@act snack.showSnackbar("Shared, but OpenCode returned no link").let { }
        clipboard.setText(AnnotatedString(url))
        snack.showSnackbar("Share link copied")
    }

    /** The composer speaks TUI: `!cmd` runs in the shell, `/name args` runs a command, anything else is a prompt. */
    fun send(text: String, files: List<Attachment>) = act {
        if (files.isNotEmpty() || claude) return@act client.prompt(sessionId, text, files) // Claude Code runs its own /commands
        if (text.startsWith("!")) return@act client.shell(sessionId, text.drop(1).trim())
        if (!text.startsWith("/")) return@act client.prompt(sessionId, text)
        val name = text.drop(1).substringBefore(' ')
        val args = text.substringAfter(' ', "").trim()
        when (name) {
            "compact" -> client.compact(sessionId)
            "undo" -> client.undo(sessionId)
            "redo" -> client.redo(sessionId)
            "share" -> if (client.server.direct) client.prompt(sessionId, text) else share()
            "unshare" -> if (client.server.direct) client.prompt(sessionId, text) else { client.unshare(sessionId); snack.showSnackbar("No longer shared") }
            "models" -> picking = true
            "agents" -> sheet = "agents"
            in commands.map { it.name } -> client.command(sessionId, name, args)
            else -> client.prompt(sessionId, text)
        }
    }

    val chatHaze = rememberHazeState()
    val density = LocalDensity.current
    var topH by remember { mutableStateOf(0.dp) }
    var bottomH by remember { mutableStateOf(0.dp) }

    // Messages scroll underneath a frosted top bar and composer.
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.fillMaxSize().hazeSource(chatHaze).background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
            // Links in replies: web addresses open in the browser, file paths (`src/a.kt`, `src/a.kt:42`) in the file viewer.
            val web = androidx.compose.ui.platform.LocalUriHandler.current
            val links = remember(web) {
                object : androidx.compose.ui.platform.UriHandler {
                    override fun openUri(uri: String) {
                        if (Regex("^[a-zA-Z][a-zA-Z+.-]+:").containsMatchIn(uri) && !Regex("^[a-zA-Z]:[/\\\\]").containsMatchIn(uri) && !uri.startsWith("file:")) runCatching { web.openUri(uri) }
                        else onOpenFile(uri)
                    }
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides links) {
                Messages(chat, loaded, loadError, { if (online) retry++ else client.reconnect() }, Modifier.widthIn(max = Space.maxContent).fillMaxSize(), PaddingValues(top = topH, bottom = bottomH), onDiff, onOpenFile, offline = !online,
                    emptyHint = client.handoffs.collectAsState().value[sessionId]?.let { c -> Handoff.split(c + " ").first?.first }
                        ?.let { "Carrying on from $it: your first message takes that conversation along." }) { held = it }
            }
        }
        CompositionLocalProvider(LocalHaze provides chatHaze) {
            TopAppBar(
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (!online) link.label() else {
                                // The project folder, so it's clear which project this chat works in.
                                val folder = sessions.firstOrNull { it.id == sessionId }?.directory.orEmpty().trimEnd('/', '\\').substringAfterLast('\\').substringAfterLast('/')
                                if (claude) listOf("Claude Code", folder, chat.context?.let { (u, s) -> "${u * 100 / s.coerceAtLeast(1)}% context" }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
                                else listOf(folder, client.server.name).filter { it.isNotEmpty() }.joinToString(" · ")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (online) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                actions = {
                    // A terminal on the computer: OpenCode's, or the bridge's own; changes and files come from git and the disk.
                    if (hasOpenCode || !client.server.direct) IconButton(onClick = onTerminal) { Icon(rememberVectorPainter(Lucide.Terminal), "Terminal") }
                    // With changes, the count sits beside the icon in a pill; a badge on the corner always covers part of the icon.
                    if (chat.diff.isEmpty()) IconButton(onClick = onDiff) { Icon(rememberVectorPainter(Lucide.FileDiff), "Changed files") }
                    else Surface(
                        onClick = onDiff, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.padding(horizontal = 4.dp).semantics { contentDescription = "${chat.diff.size} changed files" },
                    ) {
                        Row(Modifier.padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(rememberVectorPainter(Lucide.FileDiff), null, Modifier.size(18.dp))
                            Text(if (chat.diff.size > 99) "99+" else "${chat.diff.size}", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(rememberVectorPainter(Lucide.EllipsisVertical), "Session actions") }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            @Composable
                            fun Item(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) = DropdownMenuItem(
                                text = { Text(label) },
                                leadingIcon = { Icon(rememberVectorPainter(icon), null, Modifier.size(18.dp)) },
                                enabled = enabled,
                                onClick = { menu = false; onClick() },
                            )
                            Item("To-dos" + if (chat.todos.isEmpty()) "" else " (${chat.todos.count { it.status == "completed" }}/${chat.todos.size})", Lucide.ListTodo) { sheet = "todos" }
                            if (!claude) Item("Sub-agents", Lucide.Bot) {
                                sheet = "children"; children = null
                                act { children = client.children(sessionId) }
                            }
                            Item("Files", Lucide.FolderTree, onClick = onFiles)
                            if (!client.server.direct) Item("Browser", Lucide.Globe, onClick = onBrowser)
                            if (claude) Item("Background tasks" + chat.tasks.count { it.state == "running" }.let { if (it > 0) " ($it)" else "" }, Lucide.Layers) { sheet = "tasks" }
                            if (claude && !readOnly) Item("Fork session", Lucide.GitFork, online) { act { onOpenSession(client.forkClaude(sessionId)) } }
                            if (!claude) {
                                Item("Fork session", Lucide.GitFork, online) { act { onOpenSession(client.fork(sessionId)) } }
                                Item("Compact", Lucide.Shrink, online && !chat.busy) { act { client.compact(sessionId) } }
                                Item("Undo last message", Lucide.Undo2, online && !chat.busy) { sheet = "undo" }
                                Item("Redo", Lucide.Redo2, online && !chat.busy) { sheet = "redo" }
                            }
                            // OpenCode 2's own API has no share links.
                            if (!client.server.direct && !claude) Item("Share link", Lucide.Share2, online) { share() }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                modifier = Modifier.glass().onSizeChanged { topH = with(density) { it.height.toDp() } },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    // No band behind the composer: its own card floats over the messages.
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .onSizeChanged { bottomH = with(density) { it.height.toDp() } },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = Space.maxContent).padding(horizontal = Space.s).padding(top = Space.s).animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    // Like Claude Code Desktop above its box: background work still running, and a usage limit running low.
                    if (claude) {
                        val running = chat.tasks.count { it.state == "running" }
                        var limit by remember { mutableStateOf<String?>(null) }
                        LaunchedEffect(chat.busy) { if (!chat.busy && isClaude) runCatching { limit = usageWarning(client.claudeQuota()) } }
                        val todoNow = chat.todos.firstOrNull { it.status == "in_progress" }
                        val todoLeft = chat.todos.any { it.status != "completed" && it.status != "cancelled" }
                        // Wraps onto a second line rather than running off the screen.
                        if (running > 0 || limit != null || todoLeft) FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs), itemVerticalAlignment = Alignment.CenterVertically) {
                            // Claude's to-do list, like the CLI shows it as it works: how far along, and what's being done.
                            if (todoLeft) androidx.compose.material3.AssistChip(
                                onClick = { sheet = "todos" },
                                label = {
                                    Text("${chat.todos.count { it.status == "completed" }}/${chat.todos.size}" + (todoNow?.let { " · ${it.content}" } ?: ""),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                                },
                                leadingIcon = { Icon(rememberVectorPainter(Lucide.ListTodo), null, Modifier.size(16.dp)) },
                            )
                            if (running > 0) androidx.compose.material3.AssistChip(
                                onClick = { sheet = "tasks" },
                                label = { Text(if (running == 1) "1 background task" else "$running background tasks") },
                                leadingIcon = { androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp) },
                            )
                            limit?.let {
                                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 300.dp)) {
                                    Text(it, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                }
                            }
                        }
                    }
                    chat.questions.forEach { q ->
                        QuestionCard(q, online) { answers -> act { client.answer(sessionId, q, answers) } }
                    }
                    chat.approvals.forEach { a ->
                        ApprovalCard(a, online, client.server.name) { d -> act { client.respond(sessionId, a.approvalId, d) } }
                    }
                    if (readOnly) Text(
                        "A Cursor chat: read it here, continue it in the Cursor app.",
                        Modifier.fillMaxWidth().padding(Space.m), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    ) else Composer(
                        draft = client.drafts.value[sessionId].orEmpty(),
                        onDraft = { d -> client.drafts.update { if (d.isBlank()) it - sessionId else it + (sessionId to d) } },
                        findFiles = if (client.server.direct) null else { q ->
                            client.ocGet<List<String>>("find/file?query=${java.net.URLEncoder.encode(q, Charsets.UTF_8)}&dirs=false&limit=8", client.dirOf(sessionId))
                        },
                        model = choice?.let { c -> client.models.value.firstOrNull { it.providerId == c.providerId && it.modelId == c.modelId }?.name ?: c.modelId },
                        agent = if (claude) chat.modes.firstOrNull { it.id == chat.mode }?.name ?: chat.mode?.let { "Manual" }
                            else agent ?: agents.firstOrNull()?.name ?: "build",
                        commands = if (claude) chat.commands else builtinCommands + commands,
                        shellPrefix = !claude,
                        enabled = online,
                        busy = chat.busy,
                        suggestion = chat.suggestion.takeIf { claude },
                        onModel = { picking = true },
                        onAgent = { sheet = if (claude) "modes" else "agents" },
                        contextUse = chat.context,
                        onContext = if (claude) ({ sheet = "context" }) else null,
                        onStop = { act { client.interrupt(sessionId) } },
                        onSend = { t, f -> send(t, f) },
                    )
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomH))
    }

    held?.let { item ->
        MessageActions(
            item,
            // OpenCode 2 can't edit or delete messages; only copy and select there.
            editable = !client.server.direct && !claude,
            // Claude Code: ask again differently from here, in a fork (the original stays as it was).
            onRetry = if (claude && !readOnly && item.role == "user" && !item.messageId.startsWith("you-") && !item.messageId.startsWith("queued:")) ({ retrying = item; held = null }) else null,
            onDismiss = { held = null },
            onCopy = { clipboard.setText(AnnotatedString(item.text)); held = null },
            onSelect = { selecting = item; held = null },
            onEdit = { editing = item; held = null },
            onDeletePart = { held = null; act { client.deletePart(sessionId, item.messageId, item.key) } },
            onDeleteMessage = { held = null; act { client.deleteMessage(sessionId, item.messageId) } },
        )
    }
    retrying?.let { item ->
        EditDialog(item.text, title = "Edit and resend", confirm = "Send", allowSame = true, onDismiss = { retrying = null }) { t ->
            retrying = null
            act {
                val fork = client.forkClaude(sessionId, before = item.messageId)
                client.prompt(fork, t)
                onOpenSession(fork)
            }
        }
    }
    editing?.let { item ->
        EditDialog(item.text, onDismiss = { editing = null }) { t -> editing = null; act { client.editPart(sessionId, item.messageId, item.key, t) } }
    }
    selecting?.let { item -> SelectDialog(item.text) { selecting = null } }
    when (sheet) {
        "todos" -> TodoSheet(chat.todos) { sheet = null }
        "tasks" -> TaskSheet(chat.tasks, onStop = { t -> act { client.stopTask(sessionId, t.id) } }) { sheet = null }
        "undo" -> Confirm(
            "Undo the last message?",
            "Your last message and the agent's reply are removed, and the file changes made since are reverted on the computer. You can redo it until you send something new.",
            "Undo",
            onDismiss = { sheet = null },
        ) { sheet = null; act { client.undo(sessionId); snack.showSnackbar("Undone. Files are back as they were.") } }
        "redo" -> Confirm(
            "Redo?",
            "Brings back the message you undid and re-applies its file changes on the computer.",
            "Redo",
            onDismiss = { sheet = null },
        ) { sheet = null; act { client.redo(sessionId); snack.showSnackbar("Redone.") } }
        "children" -> ChildrenSheet(children, onDismiss = { sheet = null }) { sheet = null; onOpenSession(it) }
        // Claude Code's /context and /compact; /clear starts a fresh conversation, here a new session in the same folder.
        "context" -> ContextSheet(chat.context, { client.claudeQuota() }, onContext = { what ->
            sheet = null
            when (what) {
                "details" -> act { client.prompt(sessionId, "/context") }
                "compact" -> act { client.prompt(sessionId, "/compact") }
                else -> act { onOpenSession(client.create(null, client.dirOf(sessionId), CodingApp.CLAUDE.id).id) }
            }
        }) { sheet = null }
        "modes" -> ModeSheet(chat.modes, chat.mode, chat.config, { id, v -> act { client.setConfig(sessionId, id, v) } }) { picked ->
            sheet = null
            if (picked != null && picked != chat.mode) act { client.setMode(sessionId, picked) }
        }
        "agents" -> AgentSheet(agents, agent) { picked ->
            if (picked != null) client.agentChoice.value += (sessionId to picked)
            sheet = null
        }
    }
    val agentNow = if (claude) agentOf ?: CodingApp.CLAUDE.id else CodingApp.OPENCODE.id
    var switchTo by remember { mutableStateOf<Pair<String, ModelRef>?>(null) }
    if (picking) ModelSheet(client, choice, agentNow, onDismiss = { picking = false }, onSwitch = { to, ref -> picking = false; switchTo = to to ref }) { ref ->
        client.modelChoice.value = client.modelChoice.value.let { if (ref == null) it - sessionId else it + (sessionId to ref) }
        picking = false
    }
    // Another agent's model: a new session of that agent in this folder, carrying this conversation with its first message.
    switchTo?.let { (to, ref) ->
        val target = CodingApp.entries.first { it.id == to }
        val from = CodingApp.entries.firstOrNull { it.id == agentNow }?.label ?: "another agent"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { switchTo = null },
            icon = { AppMark(target, size = 28.dp) },
            title = { Text("Continue in ${target.label}?") },
            text = { Text("A new ${target.label} session starts in this folder on ${ref.modelId}. This conversation goes with your first message there; this $from session stays as it is.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    switchTo = null
                    act {
                        val here = sessions.firstOrNull { it.id == sessionId }
                        val next = client.create(here?.title, here?.directory, agent = to)
                        client.modelChoice.value += (next.id to ref)
                        client.handoffs.value += (next.id to Handoff.prefix(from, Handoff.transcript(chat.items)))
                        onOpenSession(next.id)
                    }
                }) { Text("Continue") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { switchTo = null }) { Text("Cancel") } },
        )
    }
}

/** The computer can't be reached: an illustration and a calm word, not the connection's error text. */
@Composable
private fun OfflineCard(onRetry: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m)) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.widthIn(max = 260.dp).fillMaxWidth()) {
        val art = Modifier.fillMaxWidth()
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(dev.pocketcode.app.R.drawable.doodle_calm_accent), null, art,
            contentScale = androidx.compose.ui.layout.ContentScale.FillWidth, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(cs.primary.copy(alpha = 0.55f)),
        )
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(dev.pocketcode.app.R.drawable.doodle_calm_ink), null, art,
            contentScale = androidx.compose.ui.layout.ContentScale.FillWidth, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(cs.onSurface),
        )
    }
    Text("Your computer is offline", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Open PocketCode on your computer and keep it on the same network. This chat comes back on its own once it's reachable.",
        color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    androidx.compose.material3.FilledTonalButton(onClick = onRetry) { Text("Try again") }
}

@Composable
internal fun Messages(
    chat: ChatState, loaded: Boolean, loadError: String?, onRetry: () -> Unit, modifier: Modifier, padding: PaddingValues,
    onDiff: () -> Unit, onOpenFile: (String) -> Unit, offline: Boolean = false, emptyHint: String? = null, onHold: (TextItem) -> Unit,
) {
    val list = rememberLazyListState()
    val items = chat.items.asReversed()
    // Stick to the newest message while the user is at the bottom; jumping, not animating, avoids flicker per token.
    SideEffect { if (list.firstVisibleItemIndex <= 1) list.requestScrollToItem(0) }
    if (items.isEmpty()) {
        Box(modifier.padding(padding).padding(Space.l), contentAlignment = Alignment.Center) {
            if (offline) OfflineCard(onRetry)
            else if (!loaded) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m)) {
                CircularProgressIndicator()
                Text("Loading messages…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            // A history that failed to load isn't an empty session: say so, and offer another go.
            else if (loadError != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text("Couldn't load this chat's history", style = MaterialTheme.typography.titleMedium)
                // A proxy or captive portal can answer with a whole web page: never show that as the reason.
                if ('<' !in loadError && loadError.length < 200) Text(loadError, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                androidx.compose.material3.FilledTonalButton(onClick = onRetry) { Text("Try again") }
            }
            else Text(emptyHint ?: "Tell the agent what to do. You'll approve commands and edits here.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    val rows = remember(chat.items, chat.busy) { group(chat.items, chat.busy).asReversed() }
    // The newest run of thinking and tools is the live one while the agent works: its header is the activity line.
    val liveGroup = (rows.firstOrNull() as? Steps)?.takeIf { chat.busy }
    val scope = rememberCoroutineScope()
    val away by remember { derivedStateOf { list.firstVisibleItemIndex > 1 } }
    Box(modifier) {
        // reverseLayout flips the list, so the composer's padding is the "top" here and vice versa.
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(Space.s),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + Space.s, bottom = padding.calculateBottomPadding() + Space.s),
        ) {
            if (chat.busy && liveGroup == null) item(key = "activity") { ActivityLine(items.firstOrNull(), chat.busySince, Modifier.animateItem(placementSpec = null).padding(horizontal = Space.m)) }
            items(rows, key = { (it as? Steps)?.key ?: (it as? Changes)?.key ?: (it as Item).key }, contentType = { it::class }) { row ->
                Box(Modifier.animateItem(placementSpec = null)) {
                    when (row) {
                        is Steps -> StepsView(row, live = row === liveGroup, chat.busySince, Modifier.padding(horizontal = Space.m))
                        is Changes -> ChangesCard(row, onDiff, onOpenFile, Modifier.padding(horizontal = Space.m))
                        else -> ItemView(row as Item, onHold)
                    }
                }
            }
        }
        // Scrolled up into the history: one tap back to the newest message.
        AnimatedVisibility(
            away, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding() + Space.s),
        ) {
            SmallFloatingActionButton(
                onClick = { scope.launch { list.animateScrollToItem(0) } },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = CircleShape,
            ) { Icon(rememberVectorPainter(Lucide.ArrowDown), "Jump to the newest message", Modifier.size(20.dp)) }
        }
    }
}

/** What the agent is doing right now, Claude Code style: a turning star, a verb and the seconds so far. */
@Composable
private fun ActivityLine(latest: Item?, since: Long, modifier: Modifier, trailing: @Composable () -> Unit = {}) {
    val glyphs = "·✢✳✶✻✽✻✶✳✢"
    var tick by remember { mutableStateOf(0) }
    val start = since.takeIf { it > 0 } ?: remember { System.currentTimeMillis() }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(120); tick++ } }
    val secs = (System.currentTimeMillis() - start) / 1000
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(glyphs[tick % glyphs.length].toString(), color = cs.tertiary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(22.dp))
        Text(activity(latest), color = cs.tertiary, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text("  ${secs}s", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, fontFamily = Mono)
        trailing()
    }
}

/** A run of thinking and tool calls between two things the user reads (their prompt, the agent's answer). */
internal data class Steps(val key: String, val items: List<Item>)

/** A reply's file edits, Claude Desktop style: shown once the reply is done. */
internal data class Changes(val key: String, val files: List<ChangedFile>)
internal data class ChangedFile(val path: String, val added: Int, val removed: Int, val created: Boolean)

/** The files a diff from the bridge touched (its "+++ b/path" lines), with lines added and removed per file. */
internal fun changedFiles(patches: List<String>): List<ChangedFile> {
    val out = LinkedHashMap<String, ChangedFile>()
    for (p in patches) {
        var path: String? = null; var created = false; var add = 0; var del = 0
        fun flush() { path?.let { f -> out[f] = out[f]?.let { it.copy(added = it.added + add, removed = it.removed + del) } ?: ChangedFile(f, add, del, created) } }
        for (l in p.lines()) when {
            l.startsWith("--- ") -> { flush(); path = null; created = l == "--- /dev/null"; add = 0; del = 0 }
            l.startsWith("+++ ") -> path = l.removePrefix("+++ ").removePrefix("b/")
            l.startsWith("+") -> add++
            l.startsWith("-") -> del++
        }
        flush()
    }
    return out.values.toList()
}

/**
 * Folds each run of reasoning and tools into one [Steps], Claude Desktop style; prompts, answers and notices stay as
 * they are. A reply that edited files ends with a [Changes] card (the last one only once [busy] is over).
 */
internal fun group(items: List<Item>, busy: Boolean = false): List<Any> {
    val out = mutableListOf<Any>()
    var run = mutableListOf<Item>()
    var patches = mutableListOf<String>()
    var last: Item? = null
    fun flush() { if (run.isNotEmpty()) { out += Steps("steps-" + run.first().key, run); run = mutableListOf() } }
    fun changes() {
        flush()
        val files = changedFiles(patches)
        if (files.isNotEmpty()) out += Changes("changes-" + last?.key, files)
        patches = mutableListOf()
    }
    for (i in items) {
        if (i is TextItem && i.role == "user") changes()
        if (i is ToolItem) i.call.patch?.let { patches += it }
        if (i is ToolItem || (i is TextItem && i.reasoning)) run += i else { flush(); out += i }
        last = i
    }
    if (busy) flush() else changes()
    return out
}

/** What a run of steps did, as Claude Desktop says it: "Edited A.kt and B.kt, ran 2 commands". */
internal fun summary(steps: Steps): String {
    val tools = steps.items.filterIsInstance<ToolItem>().map { it.call }
    if (tools.isEmpty()) return "Thought"
    fun n(k: Int, one: String, many: String) = if (k == 1) one else "$k $many"
    fun names(paths: List<String>) = paths.distinct().map { it.substringAfterLast('/').substringAfterLast('\\') }.let {
        when (it.size) { 0 -> "a file"; 1 -> it[0]; 2 -> "${it[0]} and ${it[1]}"; else -> "${it.size} files" }
    }
    fun path(c: ToolCall) = changedFiles(listOfNotNull(c.patch)).firstOrNull()?.path
        ?: Regex("""(?:file_?[Pp]ath|path)["']?\s*[:=]\s*["']?([^"',\n}]+)""").find(c.input)?.groupValues?.get(1)?.trim()
    val kinds = tools.groupBy { c ->
        when (c.name.substringAfterLast("__").lowercase()) {
            "edit", "multiedit", "write", "patch", "notebookedit" -> "edit"
            "bash", "shell", "powershell", "bashoutput" -> "run"
            "read" -> "read"
            "grep", "glob", "list", "ls", "find", "search", "codesearch" -> "search"
            "webfetch", "websearch", "fetch" -> "web"
            "task", "agent" -> "agent"
            "todowrite", "todoread" -> "plan"
            else -> "other"
        }
    }
    val parts = listOf("edit", "run", "read", "search", "web", "agent", "plan", "other").mapNotNull { k ->
        val cs = kinds[k] ?: return@mapNotNull null
        when (k) {
            "edit" -> "edited " + names(cs.mapNotNull(::path))
            "run" -> "ran " + n(cs.size, "a command", "commands")
            "read" -> "read " + cs.mapNotNull(::path).let { if (it.isEmpty()) n(cs.size, "a file", "files") else names(it) }
            "search" -> "searched the code"
            "web" -> "searched the web"
            "agent" -> "ran " + n(cs.size, "an agent", "agents")
            "plan" -> "updated the plan"
            else -> "used " + n(cs.size, "a tool", "tools")
        }
    }
    return parts.joinToString(", ").replaceFirstChar { it.uppercase() }
}

/**
 * One collapsible section per run of thinking and tools. Live: the turning-star activity line. Done: the gist of the
 * thinking and how many tools ran; opening it shows each thought and tool on a thin timeline.
 */
@Composable
private fun StepsView(steps: Steps, live: Boolean, since: Long, modifier: Modifier) {
    var open by rememberSaveable(steps.key) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val failed = steps.items.any { it is ToolItem && it.call.status == ToolStatus.FAILED }
    val chevron = @Composable {
        Icon(rememberVectorPainter(if (open) Lucide.ChevronDown else Lucide.ChevronRight), if (open) "Hide steps" else "Show steps",
            Modifier.padding(start = 4.dp).size(16.dp), tint = cs.onSurfaceVariant)
    }
    Column(modifier.fillMaxWidth().animateContentSize()) {
        Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open }) {
            if (live) ActivityLine(steps.items.last(), since, Modifier, chevron)
            else Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    remember(steps) { summary(steps) },
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (failed) Text("  Failed", style = MaterialTheme.typography.bodyMedium, color = cs.error, maxLines = 1)
                // Lines the edits in this stretch added and removed, like Claude Code Desktop's "Edited 2 files +16 −3".
                val (add, del) = steps.items.filterIsInstance<ToolItem>().map { lineCounts(it.call.patch) }.fold(0 to 0) { x, y -> (x.first + y.first) to (x.second + y.second) }
                if (add + del > 0) ChangeCounts(add, del, Modifier.padding(start = 6.dp))
                chevron()
            }
        }
        if (open) {
            val rail = cs.outlineVariant
            Column(
                Modifier.padding(start = 6.dp, top = 4.dp, bottom = 4.dp).drawBehind { drawLine(rail, Offset(0f, 0f), Offset(0f, size.height), 1.5.dp.toPx()) }
                    .padding(start = 14.dp),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                steps.items.forEach { i ->
                    when (i) {
                        is ToolItem -> ToolRow(i.call, Modifier)
                        is TextItem -> if (i.text.isNotBlank()) Text(i.text.trim(), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        else -> {}
                    }
                }
            }
        }
    }
}

private fun activity(latest: Item?): String = when {
    latest is ToolItem && latest.call.status.let { it == ToolStatus.RUNNING || it == ToolStatus.PENDING } -> {
        val target = (latest.call.title ?: latest.call.input).lineSequence().firstOrNull().orEmpty().take(60)
        val verb = when (latest.call.name.lowercase()) {
            "read" -> "Reading"
            "write" -> "Writing"
            "edit", "multiedit", "patch", "apply_patch" -> "Editing"
            "bash", "shell" -> "Running"
            "grep", "glob", "list", "ls", "codesearch" -> "Searching"
            "webfetch", "websearch" -> "Browsing"
            "task" -> "Delegating"
            "todowrite", "todoread" -> "Planning"
            else -> "Using ${latest.call.name}"
        }
        if (target.isBlank()) verb else "$verb $target"
    }
    // Claude's thoughts open with a short heading: show it, like Claude Desktop, once there is one.
    latest is TextItem && latest.reasoning -> latest.text.lineSequence().firstOrNull()?.trim()
        ?.takeIf { it.startsWith("**") && it.endsWith("**") && it.length > 4 }?.trim('*')?.take(60) ?: "Thinking"
    latest is TextItem && latest.role != "user" -> "Writing"
    // Between steps: a tool just finished and the next hasn't started.
    latest is ToolItem -> "Working"
    else -> "Thinking"
}

@Composable
private fun ItemView(item: Item, onHold: (TextItem) -> Unit) {
    val side = Modifier.padding(horizontal = Space.m)
    // Long-press opens copy / select / edit / delete; local (unsent) prompts have nothing on the computer to change.
    fun Modifier.hold(t: TextItem) = if (t.local || t.messageId.isEmpty()) this else combinedClickable(onClick = {}, onLongClick = { onHold(t) })
    when (item) {
        is TextItem -> when {
            item.role == "user" -> Column(side.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                val (context, said) = remember(item.text) { Handoff.split(item.text) }
                if (context != null) Expandable(Modifier.padding(start = 48.dp, bottom = Space.xs), "Context from ${context.first}", context.second, mono = false)
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp),
                    modifier = Modifier.widthIn(max = 560.dp).padding(start = 48.dp).clip(RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)).hold(item),
                ) {
                    Text(said, Modifier.padding(horizontal = Space.m, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
            item.reasoning -> Expandable(side, "Thinking", item.text, mono = false)
            // Claude Code's /context report: a card instead of markdown tables.
            item.role != "user" && item.text.trimStart().startsWith("## Context Usage") && parseContext(item.text) != null ->
                ContextCard(remember(item.text) { parseContext(item.text)!! }, side)
            // Links in the accent colour, so it's clear they open something.
            else -> Markdown(
                rememberMarkdownState(item.text, retainState = true, immediate = true), modifier = side.fillMaxWidth().hold(item),
                components = copyableCode,
                typography = com.mikepenz.markdown.m3.markdownTypography(textLink = androidx.compose.ui.text.TextLinkStyles(
                    androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                )),
            )
        }
        is ToolItem -> ToolRow(item.call, side)
        is ImageItem -> {
            val bitmap = remember(item.key) {
                runCatching {
                    val bytes = android.util.Base64.decode(item.url.substringAfter("base64,"), android.util.Base64.DEFAULT)
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
            var viewing by remember { mutableStateOf(false) }
            if (viewing && bitmap != null) PhotoViewer(bitmap, "Image") { viewing = false }
            Row(side.fillMaxWidth(), horizontalArrangement = if (item.role == "user") Arrangement.End else Arrangement.Start) {
                if (bitmap != null) androidx.compose.foundation.Image(
                    bitmap, "Image, tap to open", Modifier.padding(start = 48.dp).heightIn(max = 280.dp).clip(RoundedCornerShape(16.dp)).clickable { viewing = true },
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                ) else Text("Image", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is NoticeItem -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium, modifier = side.fillMaxWidth()) {
            Row(Modifier.padding(Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Icon(rememberVectorPainter(Lucide.CircleAlert), null, tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(item.text, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Compact, monospace, status-first: a log line you can open, not a chat bubble. */
@Composable
private fun ToolRow(call: ToolCall, modifier: Modifier) {
    var open by rememberSaveable(call.partId) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.clickable { open = !open }.padding(horizontal = Space.m, vertical = 10.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                when (call.status) {
                    ToolStatus.PENDING, ToolStatus.RUNNING -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    ToolStatus.DONE -> Icon(rememberVectorPainter(Lucide.CircleCheck), "Done", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    ToolStatus.FAILED -> Icon(rememberVectorPainter(Lucide.CircleAlert), "Failed", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                }
                // MCP tools are "mcp__server__tool": the tool's own name is enough. One line; details open below.
                Text(call.name.substringAfterLast("__"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
                Text(
                    (call.title ?: call.input).lineSequence().firstOrNull().orEmpty(),
                    fontFamily = Mono,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val (add, del) = remember(call.patch) { lineCounts(call.patch) }
                if (add + del > 0) ChangeCounts(add, del)
                Icon(rememberVectorPainter(if (open) Lucide.ChevronUp else Lucide.ChevronDown), if (open) "Collapse" else "Expand", Modifier.size(18.dp))
            }
            if (open) {
                val patch = call.patch
                if (patch != null) {
                    // The edit itself: removed lines red, added green, as in the Changes screen.
                    if (call.input.isNotBlank()) Text(call.input, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.StartEllipsis, modifier = Modifier.padding(top = Space.s))
                    val lines = remember(patch) { dev.pocketcode.app.parseDiff(patch) }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.small, modifier = Modifier.padding(top = Space.s).fillMaxWidth()) {
                        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                            lines.forEach { DiffRow(it) }
                        }
                    }
                    call.output?.takeIf { it.isNotBlank() && call.status == ToolStatus.FAILED }?.let { CodeBlock(it) }
                } else {
                    if (call.input.isNotBlank()) CodeBlock(call.input)
                    call.output?.takeIf { it.isNotBlank() }?.let { CodeBlock(it) }
                }
            }
        }
    }
}

/** The end of a reply that edited files, like Claude Desktop's: each file with its counts, and the way to the diff. */
@Composable
private fun ChangesCard(c: Changes, onDiff: () -> Unit, onOpenFile: (String) -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.material3.OutlinedCard(modifier.fillMaxWidth()) {
        Text("Changed ${c.files.size} ${if (c.files.size == 1) "file" else "files"}", style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = Space.m, vertical = 10.dp))
        androidx.compose.material3.HorizontalDivider(color = cs.outlineVariant)
        c.files.forEach { f ->
            // A file opens itself (the viewer shows its changes); "View changes" opens them all.
            Row(Modifier.fillMaxWidth().clickable { onOpenFile(f.path) }.padding(horizontal = Space.m, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Icon(rememberVectorPainter(if (f.created) Lucide.File else Lucide.Code), null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                Text(f.path.substringAfterLast('/').substringAfterLast('\\'), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (f.created) DiffGreen else cs.onSurface, modifier = Modifier.weight(1f))
                if (f.created) Text("A", style = MaterialTheme.typography.labelMedium, color = DiffGreen)
                ChangeCounts(f.added, f.removed)
            }
        }
        Row(Modifier.fillMaxWidth().clickable(onClick = onDiff).padding(horizontal = Space.m, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Text("View changes", style = MaterialTheme.typography.bodyMedium)
            ChangeCounts(c.files.sumOf { it.added }, c.files.sumOf { it.removed })
        }
    }
}

/** Lines added and removed by a unified diff. */
internal fun lineCounts(patch: String?): Pair<Int, Int> {
    if (patch == null) return 0 to 0
    if (patch.startsWith("--- ")) return changedFiles(listOf(patch)).let { f -> f.sumOf { it.added } to f.sumOf { it.removed } }
    val lines = patch.lines().filterNot { it.startsWith("+++") || it.startsWith("---") }
    return lines.count { it.startsWith("+") } to lines.count { it.startsWith("-") }
}

@Composable
private fun ChangeCounts(add: Int, del: Int, modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (add > 0) Text("+$add", style = MaterialTheme.typography.labelMedium, color = DiffGreen)
    if (del > 0) Text("−$del", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
}

/** Added lines' count, green whatever the chat's accent (Claude's orange would read as a warning). */
internal val DiffGreen @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF4CAF50) else Color(0xFF2E7D32)

@Composable
private fun CodeBlock(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.small, modifier = Modifier.padding(top = Space.s).fillMaxWidth()) {
        SelectionContainer {
            Text(text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(Space.s))
        }
    }
}

@Composable
private fun Expandable(modifier: Modifier, label: String, text: String, mono: Boolean) {
    var open by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().clickable { open = !open }.animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(rememberVectorPainter(if (open) Lucide.ChevronUp else Lucide.ChevronDown), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = if (mono) Mono else null)
    }
}

/**
 * Pill composer: text on top, model chip and one action button below, all in a single rounded
 * surfaceContainerHigh card. The button is Send when there is text and Stop while the agent works.
 */
@Composable
private fun Composer(
    model: String?,
    agent: String?,
    commands: List<OcCommand>,
    shellPrefix: Boolean = true,
    suggestion: String? = null,
    enabled: Boolean,
    busy: Boolean,
    onModel: () -> Unit,
    onAgent: () -> Unit,
    /** Claude Code: how full the context is (a ring in the bar, like Desktop's), tap for details and limits. */
    contextUse: Pair<Long, Long>? = null,
    onContext: (() -> Unit)? = null,
    onStop: () -> Unit,
    /** The chat's unsent text, kept by the client so it survives leaving the chat. */
    draft: String = "",
    onDraft: (String) -> Unit = {},
    /** `@` mentions: files in the session's folder matching what's typed after the @. */
    findFiles: (suspend (String) -> List<String>)? = null,
    onSend: (String, List<Attachment>) -> Unit,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(draft, TextRange(draft.length))) }
    LaunchedEffect(field.text) { onDraft(field.text) }
    var files by remember { mutableStateOf<List<Attachment>>(emptyList()) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // Sending puts the keyboard away so the reply has the screen.
    fun sent() { field = TextFieldValue(""); files = emptyList(); keyboard?.hide(); focus.clearFocus() }
    val context = LocalContext.current
    // Voice typing in place (VoiceRecorder); the system's recogniser dialog only where no recognition service is listed.
    var recording by remember { mutableStateOf(false) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) recording = true }
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val heard = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@rememberLauncherForActivityResult
        val t = field.text.let { if (it.isBlank()) heard else it.trimEnd() + " " + heard }
        field = TextFieldValue(t, TextRange(t.length))
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        files = files + uris.mapNotNull { readAttachment(context, it) }
    }
    val text = field.text
    val c = MaterialTheme.colorScheme
    val stop = busy && text.isBlank() && files.isEmpty()
    val shell = shellPrefix && text.startsWith("!")
    val plan = agent.equals("plan", ignoreCase = true)
    val matches = remember(text, commands) {
        if (!text.startsWith("/") || ' ' in text) emptyList()
        else commands.filter { it.name.startsWith(text.drop(1), ignoreCase = true) }.distinctBy { it.name }.take(6)
    }
    // The word at the cursor, when it starts with @: a file to mention, like Claude Code's @-completion.
    val mention = text.take(field.selection.start).let { b -> b.substring(maxOf(b.lastIndexOf(' '), b.lastIndexOf('\n')) + 1) }.takeIf { it.startsWith("@") }
    var fileHits by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(mention) {
        fileHits = emptyList()
        val q = mention?.drop(1) ?: return@LaunchedEffect
        val find = findFiles ?: return@LaunchedEffect
        kotlinx.coroutines.delay(200)
        fileHits = runCatching { find(q) }.getOrDefault(emptyList())
    }
    Column(
        Modifier.padding(bottom = Space.s).fillMaxWidth().clip(RoundedCornerShape(28.dp)).glass()
            .border(if (plan && !shell) 1.5.dp else 1.dp, when { shell -> c.tertiary; plan -> PlanYellow; else -> c.outlineVariant.copy(alpha = 0.5f) }, RoundedCornerShape(28.dp)).padding(Space.s),
    ) {
        // Claude Code's suggested next prompt: tap to put it in the box.
        if (suggestion != null && text.isEmpty() && !busy && !recording) androidx.compose.material3.SuggestionChip(
            onClick = { field = TextFieldValue(suggestion, TextRange(suggestion.length)) },
            label = { Text(suggestion, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            icon = { Icon(rememberVectorPainter(Lucide.CornerDownRight), null, Modifier.size(16.dp)) },
            modifier = Modifier.padding(horizontal = Space.s),
        )
        if (mention != null && fileHits.isNotEmpty() && !recording) Column(Modifier.fillMaxWidth().padding(bottom = Space.xs)) {
            fileHits.forEach { path ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                        val at = field.selection.start - mention.length
                        val t = text.substring(0, at) + "@$path " + text.substring(field.selection.start)
                        field = TextFieldValue(t, TextRange(at + path.length + 2))
                    }.padding(horizontal = Space.m, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(rememberVectorPainter(Lucide.File), null, Modifier.size(16.dp), tint = c.onSurfaceVariant)
                    Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text(path.substringBeforeLast('/', ""), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f))
                }
            }
        }
        if (matches.isNotEmpty() && !recording) CommandPalette(matches) { cmd ->
            val t = "/${cmd.name} "
            field = TextFieldValue(t, TextRange(t.length))
        }
        if (files.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            files.forEach { f ->
                InputChip(
                    selected = false,
                    onClick = { files = files - f },
                    label = { Text(f.filename, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) },
                    trailingIcon = { Icon(rememberVectorPainter(Lucide.X), "Remove ${f.filename}", Modifier.size(16.dp)) },
                )
            }
        }
        if (recording) VoiceRecorder(onCancel = { recording = false }) { heard, sendNow ->
            recording = false
            val t = if (field.text.isBlank()) heard else field.text.trimEnd() + " " + heard
            if (sendNow && (t.isNotBlank() || files.isNotEmpty())) { onSend(t.trim(), files); sent() }
            else field = TextFieldValue(t, TextRange(t.length))
        } else {
        TextField(
            value = field,
            onValueChange = { field = it },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (shell || text.startsWith("/")) Mono else null),
            placeholder = { Text(if (busy) "Add a follow-up…" else if (shellPrefix) "Ask, /command or !shell" else "Ask, or /command") },
            maxLines = 6,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        // Agent first at full size, the model name takes what's left (ellipsized), then the buttons: nothing gets pushed off.
        // Claude Desktop's order: attach on the left, then the mode and the model as light labels; the context ring,
        // mic and send on the right. One filled thing (send), so the row doesn't read as a pile of buttons.
        // Every button the same 44 dp, the same gap between them, and room at both ends.
        Row(
            Modifier.fillMaxWidth().padding(top = Space.xs, start = 2.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(modifier = Modifier.size(44.dp), onClick = { pick.launch(if (!shellPrefix) arrayOf("image/*") else arrayOf("image/*", "text/*", "application/pdf", "application/json", "*/*")) }) {
                Icon(rememberVectorPainter(Lucide.Plus), "Attach files", Modifier.size(20.dp), tint = c.onSurfaceVariant)
            }
            val agentChip = remember { MutableInteractionSource() }
            if (agent != null || shell) {
                val tint = when { shell -> c.tertiary; plan -> PlanYellow; else -> c.onSurfaceVariant }
                Text(
                    if (shell) "shell" else agent.orEmpty(), style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 120.dp).pressScale(agentChip).clip(CircleShape)
                        .border(1.dp, if (plan && !shell) PlanYellow.copy(alpha = 0.6f) else c.outlineVariant, CircleShape)
                        .clickable(interactionSource = agentChip, indication = LocalIndication.current, onClick = onAgent)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            val chip = remember { MutableInteractionSource() }
            Row(
                Modifier.widthIn(max = 150.dp).pressScale(chip).clip(CircleShape)
                    .clickable(interactionSource = chip, indication = LocalIndication.current, onClick = onModel)
                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(model ?: "Default", style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(rememberVectorPainter(Lucide.ChevronDown), null, Modifier.size(14.dp), tint = c.onSurfaceVariant)
            }
            // Everything after this sits at the right edge; send/stop last.
            Spacer(Modifier.weight(1f))
            onContext?.let { open ->
                val f = contextUse?.let { (u, sz) -> (u.toFloat() / sz.coerceAtLeast(1)).coerceIn(0f, 1f) } ?: 0f
                IconButton(onClick = open, modifier = Modifier.size(44.dp).semantics { contentDescription = "Context ${(f * 100).toInt()}% used" }) {
                    androidx.compose.material3.CircularProgressIndicator(
                        progress = { f }, Modifier.size(16.dp), strokeWidth = 2.5.dp,
                        color = when { f > 0.85f -> c.error; f > 0.6f -> PlanYellow; else -> c.primary },
                        trackColor = c.outlineVariant,
                    )
                }
            }
            IconButton(modifier = Modifier.size(44.dp), onClick = {
                val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                if (android.speech.SpeechRecognizer.isRecognitionAvailable(context)) {
                    if (granted) recording = true else askMic.launch(android.Manifest.permission.RECORD_AUDIO)
                } else runCatching {
                    listen.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Tell the agent what to do"))
                }
            }) {
                Icon(rememberVectorPainter(Lucide.Mic), "Speak", Modifier.size(20.dp), tint = c.onSurfaceVariant)
            }
            val source = remember { MutableInteractionSource() }
            FilledIconButton(
                enabled = enabled && (stop || text.isNotBlank() || files.isNotEmpty()),
                onClick = { if (stop) onStop() else { onSend(text.trim(), files); sent() } },
                interactionSource = source,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = animateColorAsState(if (stop) c.errorContainer else c.primary, label = "act").value,
                    contentColor = animateColorAsState(if (stop) c.onErrorContainer else c.onPrimary, label = "actFg").value,
                ),
                modifier = Modifier.size(44.dp).pressScale(source),
            ) {
                AnimatedContent(stop, transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "act") { isStop ->
                    if (isStop) Icon(rememberVectorPainter(Lucide.Square), "Stop the agent", Modifier.size(18.dp))
                    else Icon(rememberVectorPainter(Lucide.ArrowUp), "Send", Modifier.size(22.dp))
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(
    client: BridgeClient, current: ModelRef?, agent: String, onDismiss: () -> Unit, onSwitch: (String, ModelRef) -> Unit, onPick: (ModelRef?) -> Unit,
) {
    // An ACP app's models come from the bridge under its id as provider ("claude", "grok"); OpenCode's are everything else.
    fun owner(m: ModelInfo) = if (m.providerId == CodingApp.CLAUDE.id || m.providerId == CodingApp.GROK.id) m.providerId else CodingApp.OPENCODE.id
    val switchable = setOf(CodingApp.CLAUDE.id, CodingApp.GROK.id, CodingApp.OPENCODE.id)
    // This session's agent first, then the others on this computer (a direct OpenCode link has only OpenCode).
    val order = listOf(agent) + if (client.server.direct) emptyList() else client.apps.filter { it != agent && it in switchable }
    val models = client.models.collectAsState().value
    var query by remember { mutableStateOf("") }
    fun matches(m: ModelInfo) = query.isBlank() || m.name.contains(query, true) || m.providerId.contains(query, true) || m.modelId.contains(query, true)
    val groups = order.map { a -> a to models.filter { owner(it) == a && matches(it) } }.filter { (a, ms) -> a == agent || ms.isNotEmpty() }
    // Opens at full height, and the list ends above the keyboard, so searching never hides the results.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        OutlinedTextField(
            query, { query = it }, placeholder = { Text("Search models") }, singleLine = true,
            leadingIcon = { Icon(rememberVectorPainter(Lucide.Search), null, Modifier.size(18.dp)) },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m),
        )
        LazyColumn(Modifier.fillMaxHeight().imePadding()) {
            groups.forEach { (a, ms) ->
                val app = CodingApp.entries.firstOrNull { it.id == a }
                val here = a == agent
                item(key = "head-$a") {
                    Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.m, top = Space.m, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        app?.let { AppMark(it, size = 20.dp) }
                        Column(Modifier.padding(start = Space.s).weight(1f)) {
                            Text(app?.label ?: a, style = MaterialTheme.typography.titleSmall)
                            if (!here) Text("Continues this chat in a new session", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (here) item(key = "default") {
                    ListItem(
                        headlineContent = { Text("Default model") },
                        supportingContent = { Text("Whatever the agent is configured to use") },
                        modifier = Modifier.clickable { onPick(null) },
                        trailingContent = { if (current == null) Icon(rememberVectorPainter(Lucide.CircleCheck), "Selected", tint = MaterialTheme.colorScheme.primary) },
                    )
                }
                items(ms, key = { a + ":" + it.providerId + "/" + it.modelId }) { m ->
                    ListItem(
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(m.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (m.free) Text(
                                    "Free", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        },
                        supportingContent = { Text("${m.providerId}/${m.modelId}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall) },
                        modifier = Modifier.clickable { ModelRef(m.providerId, m.modelId).let { if (here) onPick(it) else onSwitch(a, it) } },
                        trailingContent = {
                            if (here && current?.providerId == m.providerId && current.modelId == m.modelId) Icon(rememberVectorPainter(Lucide.CircleCheck), "Selected", tint = MaterialTheme.colorScheme.primary)
                        },
                    )
                }
            }
            if (models.isEmpty()) item { Text("No models reported by the bridge yet.", Modifier.padding(Space.m)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentSheet(agents: List<OcAgent>, current: String?, onPick: (String?) -> Unit) = ModalBottomSheet(onDismissRequest = { onPick(null) }) {
    Text("Agent", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    LazyColumn(Modifier.padding(bottom = Space.l)) {
        // Primary agents only (build, plan, ...), like the TUI's Tab; sub-agents are for the agent to call.
        items(agents.filter { it.mode != "subagent" && !it.hidden }, key = { it.name }) { a ->
            ListItem(
                headlineContent = { Text(a.name, fontFamily = Mono) },
                supportingContent = a.description?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
                trailingContent = if (a.name == (current ?: agents.firstOrNull()?.name)) {
                    { Icon(rememberVectorPainter(Lucide.Check), "Current") }
                } else null,
                modifier = Modifier.clickable { onPick(a.name) },
            )
        }
    }
}

@Composable
private fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { androidx.compose.material3.TextButton(onClick = onConfirm) { Text(action) } },
    dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
)

/** Plan mode wears gold, so it is obvious nothing will be edited: the pastel on dark, a deeper one on parchment. */
internal val PlanYellow @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFECDA98) else Color(0xFF8A6D12)
private val ClaudeOrange = Color(0xFFD97757)

/** How full the context is and the account's usage limits, like Claude Code Desktop's context panel, with its actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextSheet(
    context: Pair<Long, Long>?,
    quota: suspend () -> kotlinx.serialization.json.JsonObject,
    onContext: (String) -> Unit,
    onDismiss: () -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    val cs = MaterialTheme.colorScheme
    Text("Context", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    if (context == null) Text("Claude Code reports this after its first reply.", Modifier.padding(horizontal = Space.l), color = cs.onSurfaceVariant)
    // How full the context is, like Claude Code's context indicator.
    context?.let { (used, size) ->
        val f = (used.toFloat() / size).coerceIn(0f, 1f)
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.s)) {
            Text("Context  ${(f * 100).toInt()}%  ·  ${used / 1000}k of ${size / 1000}k tokens", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            androidx.compose.material3.LinearProgressIndicator(progress = { f }, Modifier.fillMaxWidth().padding(top = 6.dp), color = if (f > 0.85f) cs.error else cs.primary)
        }
    }
    onContext.let { on ->
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            androidx.compose.material3.AssistChip(onClick = { on("details") }, label = { Text("What's in context") })
            androidx.compose.material3.AssistChip(onClick = { on("compact") }, label = { Text("Compact") })
            androidx.compose.material3.AssistChip(onClick = { on("clear") }, label = { Text("Clear: new session") })
        }
    }
    Text("Usage limits", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = Space.l, end = Space.l, top = Space.l))
    // Usage limits (5-hour, weekly, …), like Claude Code's usage view: label, how much is used, when it resets.
    var meters by remember { mutableStateOf<List<Triple<String, Float, String?>>>(emptyList()) }
    LaunchedEffect(Unit) {
        runCatching {
            meters = quota()["pools"]?.jsonArray.orEmpty().flatMap { p -> p.jsonObject["meters"]?.jsonArray.orEmpty() }.map { m ->
                val o = m.jsonObject
                val reset = o.str("resetsAt")?.let { runCatching { java.time.OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault()) }.getOrNull() }
                    ?.let { java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm").format(it) }
                Triple(o.str("label") ?: o.str("meterId").orEmpty(), ((o.str("usedPercent")?.toFloatOrNull() ?: 0f) / 100f).coerceIn(0f, 1f), reset)
            }
        }
    }
    meters.forEach { (label, f, reset) ->
        Column(Modifier.padding(horizontal = Space.l, vertical = 6.dp)) {
            Text("$label  ${(f * 100).toInt()}% used" + (reset?.let { "  ·  resets $it" } ?: ""), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            androidx.compose.material3.LinearProgressIndicator(progress = { f }, Modifier.fillMaxWidth().padding(top = 6.dp), color = if (f > 0.85f) cs.error else cs.primary)
        }
    }
    Spacer(Modifier.padding(bottom = Space.l))
}

/** Claude Code's permission modes, as Claude Code Desktop offers them under the prompt. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSheet(
    modes: List<AgentMode>, current: String?, config: List<ConfigOption>,
    onConfig: (String, String) -> Unit,
    onPick: (String?) -> Unit,
) = ModalBottomSheet(onDismissRequest = { onPick(null) }) {
    // Effort, fast mode and the rest: one row of choices each.
    config.forEach { o ->
        Text(o.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = Space.l, end = Space.l, top = Space.m))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            o.options.forEach { c -> FilterChip(c.value == o.currentValue, { onConfig(o.id, c.value) }, label = { Text(c.name) }) }
        }
    }
    Text("Permission mode", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    if (modes.isEmpty()) Text("Waiting for Claude Code…", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.padding(bottom = Space.l)) {
        items(modes, key = { it.id }) { m ->
            ListItem(
                headlineContent = { Text(m.name) },
                supportingContent = m.description?.let { { Text(it) } },
                trailingContent = if (m.id == current) {
                    { Icon(rememberVectorPainter(Lucide.Check), "Current", tint = MaterialTheme.colorScheme.primary) }
                } else null,
                modifier = Modifier.clickable { onPick(m.id) },
            )
        }
    }
}

/** Reads a picked file into a `data:` URL. ponytail: whole file in memory, capped at 10 MB; stream it if bigger files matter. */
private fun readAttachment(context: android.content.Context, uri: android.net.Uri): Attachment? {
    val cr = context.contentResolver
    val mime = cr.getType(uri) ?: "application/octet-stream"
    val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"
    val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
    if (bytes.size > 10 * 1024 * 1024) {
        android.widget.Toast.makeText(context, "$name is over 10 MB", android.widget.Toast.LENGTH_SHORT).show()
        return null
    }
    return Attachment(mime, name, "data:$mime;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActions(
    item: TextItem,
    editable: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDeletePart: () -> Unit,
    onDeleteMessage: () -> Unit,
    onRetry: (() -> Unit)? = null,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Text(item.text.take(120), maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    @Composable
    fun Action(label: String, icon: ImageVector, danger: Boolean = false, onClick: () -> Unit) = ListItem(
        leadingContent = { Icon(rememberVectorPainter(icon), null, tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
        headlineContent = { Text(label, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
        modifier = Modifier.clickable(onClick = onClick),
    )
    Column(Modifier.padding(bottom = Space.l)) {
        Action("Copy", Lucide.Copy, onClick = onCopy)
        Action("Select text", Lucide.TextCursor, onClick = onSelect)
        onRetry?.let { Action("Edit and resend", Lucide.Pencil, onClick = it) }
        if (editable) {
            if (!item.reasoning) Action("Edit", Lucide.Pencil, onClick = onEdit)
            Action("Delete this part", Lucide.Trash2, danger = true, onClick = onDeletePart)
            Action("Delete the whole message", Lucide.Trash2, danger = true, onClick = onDeleteMessage)
        }
    }
}

@Composable
private fun EditDialog(text: String, title: String = "Edit message", confirm: String = "Save", allowSame: Boolean = false, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var t by remember { mutableStateOf(text) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(t, { t = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)) },
        confirmButton = { androidx.compose.material3.TextButton(enabled = t.isNotBlank() && (allowSame || t != text), onClick = { onSave(t) }) { Text(confirm) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SelectDialog(text: String, onDismiss: () -> Unit) = androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    text = { SelectionContainer { Text(text, Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) } },
    confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Done") } },
)

/**
 * The line Claude Code shows when a usage limit runs low: the fullest meter once it passes 75%, or the one used up.
 * Null while there's room.
 */
internal fun usageWarning(quota: kotlinx.serialization.json.JsonObject): String? {
    val meters = quota["pools"]?.jsonArray.orEmpty().flatMap { it.jsonObject["meters"]?.jsonArray.orEmpty() }.map { it.jsonObject }
    val m = meters.maxByOrNull { it.str("usedPercent")?.toDoubleOrNull() ?: 0.0 } ?: return null
    val used = m.str("usedPercent")?.toDoubleOrNull() ?: return null
    if (used < 75 && m.str("status") != "exceeded") return null
    // Claude's labels already say "limit" ("5-hour limit"): don't say it twice.
    val label = (m.str("label") ?: "usage").replaceFirstChar { it.lowercase() }.removeSuffix(" limit").removeSuffix(" Limit")
    val reset = m.str("resetsAt")?.let { runCatching { java.time.OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault()) }.getOrNull() }
        ?.let { java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm").format(it) }
    val head = if (used >= 100 || m.str("status") == "exceeded") "You've reached your $label limit" else "You've used ${used.toInt()}% of your $label limit"
    return head + (reset?.let { " · resets $it" } ?: "")
}
