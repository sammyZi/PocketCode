package dev.pocketcode.app.ui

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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.ui.res.painterResource
import com.composables.icons.lucide.R as Lucide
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
import dev.pocketcode.app.BridgeClient
import dev.pocketcode.app.ChatState
import dev.pocketcode.app.Item
import dev.pocketcode.app.Link
import dev.pocketcode.app.NoticeItem
import dev.pocketcode.app.TextItem
import dev.pocketcode.app.ToolItem
import dev.pocketcode.app.app
import dev.pocketcode.app.OcAgent
import dev.pocketcode.app.OcCommand
import dev.pocketcode.app.OcSession
import dev.pocketcode.app.builtinCommands
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.pocketcode.protocol.ModelRef
import dev.pocketcode.protocol.ToolCall
import dev.pocketcode.protocol.ToolStatus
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
) {
    val app = LocalContext.current.app
    val client = app.clients.collectAsState().value[serverId] ?: return onBack()
    val chat = client.chats.collectAsState().value[sessionId] ?: ChatState()
    val link by client.link.collectAsState()
    val sessions by client.sessions.collectAsState()
    val choice = client.modelChoice.collectAsState().value[sessionId]
    val title = sessions.firstOrNull { it.id == sessionId }?.title?.ifBlank { null } ?: "Session"
    val online = link == Link.Online
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var children by remember { mutableStateOf<List<OcSession>?>(null) }
    val commands by client.commands.collectAsState()
    val agents by client.agents.collectAsState()
    val agent = client.agentChoice.collectAsState().value[sessionId]
    val clipboard = LocalClipboardManager.current

    DisposableEffect(sessionId) {
        app.visibleSession = sessionId
        onDispose { if (app.visibleSession == sessionId) app.visibleSession = null }
    }
    LaunchedEffect(sessionId) { runCatching { client.open(sessionId) }.onFailure { snack.showSnackbar("Couldn't load history: ${it.message}") } }
    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block() }.onFailure { snack.showSnackbar(it.message ?: "Failed") } }
    fun share() = act {
        val url = client.share(sessionId) ?: return@act snack.showSnackbar("Shared, but OpenCode returned no link").let { }
        clipboard.setText(AnnotatedString(url))
        snack.showSnackbar("Share link copied")
    }

    /** The composer speaks TUI: `!cmd` runs in the shell, `/name args` runs a command, anything else is a prompt. */
    fun send(text: String) = act {
        if (text.startsWith("!")) return@act client.shell(sessionId, text.drop(1).trim())
        if (!text.startsWith("/")) return@act client.prompt(sessionId, text)
        val name = text.drop(1).substringBefore(' ')
        val args = text.substringAfter(' ', "").trim()
        when (name) {
            "compact" -> client.compact(sessionId)
            "undo" -> client.undo(sessionId)
            "redo" -> client.redo(sessionId)
            "share" -> share()
            "unshare" -> { client.unshare(sessionId); snack.showSnackbar("No longer shared") }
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
        Box(Modifier.fillMaxSize().hazeSource(chatHaze), contentAlignment = Alignment.TopCenter) {
            Messages(chat, Modifier.widthIn(max = Space.maxContent).fillMaxSize(), PaddingValues(top = topH, bottom = bottomH))
        }
        CompositionLocalProvider(LocalHaze provides chatHaze) {
            TopAppBar(
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.shared("title-$sessionId"))
                        Text(
                            if (!online) link.label() else if (chat.busy) "Working…" else client.server.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (online) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), "Back") } },
                actions = {
                    IconButton(onClick = onTerminal) { Icon(painterResource(Lucide.drawable.lucide_ic_terminal), "Terminal") }
                    IconButton(onClick = onDiff) {
                        BadgedBox(badge = { if (chat.diff.isNotEmpty()) Badge { Text("${chat.diff.size}") } }) {
                            Icon(painterResource(Lucide.drawable.lucide_ic_file_diff), "Changed files")
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(painterResource(Lucide.drawable.lucide_ic_ellipsis_vertical), "Session actions") }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            @Composable
                            fun Item(label: String, icon: Int, enabled: Boolean = true, onClick: () -> Unit) = DropdownMenuItem(
                                text = { Text(label) },
                                leadingIcon = { Icon(painterResource(icon), null, Modifier.size(18.dp)) },
                                enabled = enabled,
                                onClick = { menu = false; onClick() },
                            )
                            Item("To-dos" + if (chat.todos.isEmpty()) "" else " (${chat.todos.count { it.status == "completed" }}/${chat.todos.size})", Lucide.drawable.lucide_ic_list_todo) { sheet = "todos" }
                            Item("Sub-agents", Lucide.drawable.lucide_ic_bot) {
                                sheet = "children"; children = null
                                act { children = client.children(sessionId) }
                            }
                            Item("Files", Lucide.drawable.lucide_ic_folder_tree, onClick = onFiles)
                            Item("Fork session", Lucide.drawable.lucide_ic_git_fork, online) { act { onOpenSession(client.fork(sessionId)) } }
                            Item("Compact", Lucide.drawable.lucide_ic_shrink, online && !chat.busy) { act { client.compact(sessionId) } }
                            Item("Undo last message", Lucide.drawable.lucide_ic_undo_2, online && !chat.busy) { act { client.undo(sessionId) } }
                            Item("Redo", Lucide.drawable.lucide_ic_redo_2, online && !chat.busy) { act { client.redo(sessionId) } }
                            Item("Share link", Lucide.drawable.lucide_ic_share_2, online) { share() }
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
                    .glass()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .onSizeChanged { bottomH = with(density) { it.height.toDp() } },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = Space.maxContent).padding(horizontal = Space.s).padding(top = Space.s).animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    chat.questions.forEach { q ->
                        QuestionCard(q, online) { answers -> act { client.answer(sessionId, q, answers) } }
                    }
                    chat.approvals.forEach { a ->
                        ApprovalCard(a, online, client.server.name) { d -> act { client.respond(sessionId, a.approvalId, d) } }
                    }
                    Composer(
                        model = choice?.let { c -> client.models.value.firstOrNull { it.providerId == c.providerId && it.modelId == c.modelId }?.name ?: c.modelId },
                        agent = agent ?: agents.firstOrNull()?.name ?: "build",
                        commands = builtinCommands + commands,
                        enabled = online,
                        busy = chat.busy,
                        onModel = { picking = true },
                        onAgent = { sheet = "agents" },
                        onStop = { act { client.interrupt(sessionId) } },
                        onSend = ::send,
                    )
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomH))
    }

    when (sheet) {
        "todos" -> TodoSheet(chat.todos) { sheet = null }
        "children" -> ChildrenSheet(children, onDismiss = { sheet = null }) { sheet = null; onOpenSession(it) }
        "agents" -> AgentSheet(agents, agent) { picked ->
            if (picked != null) client.agentChoice.value += (sessionId to picked)
            sheet = null
        }
    }
    if (picking) ModelSheet(client, choice, onDismiss = { picking = false }) { ref ->
        client.modelChoice.value = client.modelChoice.value.let { if (ref == null) it - sessionId else it + (sessionId to ref) }
        picking = false
    }
}

@Composable
private fun Messages(chat: ChatState, modifier: Modifier, padding: PaddingValues) {
    val list = rememberLazyListState()
    val items = chat.items.asReversed()
    // Stick to the newest message while the user is at the bottom; jumping, not animating, avoids flicker per token.
    SideEffect { if (list.firstVisibleItemIndex <= 1) list.requestScrollToItem(0) }
    if (items.isEmpty()) {
        Box(modifier.padding(padding).padding(Space.l), contentAlignment = Alignment.Center) {
            Text("Tell the agent what to do. You'll approve commands and edits here.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    // reverseLayout flips the list, so the composer's padding is the "top" here and vice versa.
    LazyColumn(
        modifier,
        state = list,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(Space.s),
        contentPadding = PaddingValues(top = padding.calculateTopPadding() + Space.s, bottom = padding.calculateBottomPadding() + Space.s),
    ) {
        items(items, key = { it.key }, contentType = { it::class }) { Box(Modifier.animateItem()) { ItemView(it) } }
    }
}

@Composable
private fun ItemView(item: Item) {
    val side = Modifier.padding(horizontal = Space.m)
    when (item) {
        is TextItem -> when {
            item.role == "user" -> Row(side.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp),
                    modifier = Modifier.widthIn(max = 560.dp).padding(start = 48.dp),
                ) {
                    SelectionContainer { Text(item.text, Modifier.padding(horizontal = Space.m, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge) }
                }
            }
            item.reasoning -> Expandable(side, "Thinking", item.text, mono = false)
            else -> SelectionContainer(side) { Markdown(content = item.text, modifier = Modifier.fillMaxWidth()) }
        }
        is ToolItem -> ToolRow(item.call, side)
        is NoticeItem -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium, modifier = side.fillMaxWidth()) {
            Row(Modifier.padding(Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Icon(painterResource(Lucide.drawable.lucide_ic_circle_alert), null, tint = MaterialTheme.colorScheme.onErrorContainer)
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
                    ToolStatus.DONE -> Icon(painterResource(Lucide.drawable.lucide_ic_circle_check), "Done", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    ToolStatus.FAILED -> Icon(painterResource(Lucide.drawable.lucide_ic_circle_alert), "Failed", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                }
                Text(call.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    call.title ?: call.input,
                    fontFamily = Mono,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (open) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(painterResource(if (open) Lucide.drawable.lucide_ic_chevron_up else Lucide.drawable.lucide_ic_chevron_down), if (open) "Collapse" else "Expand", Modifier.size(18.dp))
            }
            if (open) {
                if (call.title != null && call.input.isNotBlank()) CodeBlock(call.input)
                call.output?.takeIf { it.isNotBlank() }?.let { CodeBlock(it) }
            }
        }
    }
}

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
            Icon(painterResource(if (open) Lucide.drawable.lucide_ic_chevron_up else Lucide.drawable.lucide_ic_chevron_down), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
    agent: String,
    commands: List<OcCommand>,
    enabled: Boolean,
    busy: Boolean,
    onModel: () -> Unit,
    onAgent: () -> Unit,
    onStop: () -> Unit,
    onSend: (String) -> Unit,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val text = field.text
    val c = MaterialTheme.colorScheme
    val stop = busy && text.isBlank()
    val shell = text.startsWith("!")
    val matches = remember(text, commands) {
        if (!text.startsWith("/") || ' ' in text) emptyList()
        else commands.filter { it.name.startsWith(text.drop(1), ignoreCase = true) }.distinctBy { it.name }.take(6)
    }
    Column(
        Modifier.padding(bottom = Space.s).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceContainerHigh)
            .border(1.dp, (if (shell) c.tertiary else c.outlineVariant.copy(alpha = 0.5f)), RoundedCornerShape(28.dp)).padding(Space.s),
    ) {
        if (matches.isNotEmpty()) CommandPalette(matches) { cmd ->
            val t = "/${cmd.name} "
            field = TextFieldValue(t, TextRange(t.length))
        }
        TextField(
            value = field,
            onValueChange = { field = it },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (shell || text.startsWith("/")) Mono else null),
            placeholder = { Text(if (busy) "Add a follow-up…" else "Ask, /command or !shell") },
            maxLines = 6,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            val chip = remember { MutableInteractionSource() }
            Row(
                Modifier.pressScale(chip).clip(CircleShape).background(c.secondaryContainer)
                    .clickable(interactionSource = chip, indication = LocalIndication.current, onClick = onModel)
                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(painterResource(Lucide.drawable.lucide_ic_sparkles), null, Modifier.size(16.dp), tint = c.onSecondaryContainer)
                Text(model ?: "Default model", style = MaterialTheme.typography.labelLarge, color = c.onSecondaryContainer, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                Icon(painterResource(Lucide.drawable.lucide_ic_chevron_down), null, Modifier.size(16.dp), tint = c.onSecondaryContainer)
            }
            Spacer(Modifier.size(Space.s))
            val agentChip = remember { MutableInteractionSource() }
            Row(
                Modifier.pressScale(agentChip).clip(CircleShape).border(1.dp, c.outlineVariant, CircleShape)
                    .clickable(interactionSource = agentChip, indication = LocalIndication.current, onClick = onAgent)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (shell) "shell" else agent, fontFamily = Mono, style = MaterialTheme.typography.labelLarge, color = if (shell) c.tertiary else c.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            val source = remember { MutableInteractionSource() }
            FilledIconButton(
                enabled = enabled && (stop || text.isNotBlank()),
                onClick = { if (stop) onStop() else { onSend(text.trim()); field = TextFieldValue("") } },
                interactionSource = source,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = animateColorAsState(if (stop) c.errorContainer else c.primary, label = "act").value,
                    contentColor = animateColorAsState(if (stop) c.onErrorContainer else c.onPrimary, label = "actFg").value,
                ),
                modifier = Modifier.size(44.dp).pressScale(source),
            ) {
                AnimatedContent(stop, transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "act") { isStop ->
                    if (isStop) Icon(painterResource(Lucide.drawable.lucide_ic_square), "Stop the agent", Modifier.size(18.dp))
                    else Icon(painterResource(Lucide.drawable.lucide_ic_arrow_up), "Send", Modifier.size(22.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(client: BridgeClient, current: ModelRef?, onDismiss: () -> Unit, onPick: (ModelRef?) -> Unit) {
    val models by client.models.collectAsState()
    var query by remember { mutableStateOf("") }
    val shown = models.filter { query.isBlank() || it.name.contains(query, true) || it.providerId.contains(query, true) || it.modelId.contains(query, true) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        OutlinedTextField(query, { query = it }, placeholder = { Text("Search models") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m))
        LazyColumn(Modifier.heightIn(max = 520.dp)) {
            item {
                ListItem(
                    headlineContent = { Text("Default model") },
                    supportingContent = { Text("Whatever the agent is configured to use") },
                    modifier = Modifier.clickable { onPick(null) },
                    trailingContent = { if (current == null) Icon(painterResource(Lucide.drawable.lucide_ic_circle_check), "Selected", tint = MaterialTheme.colorScheme.primary) },
                )
            }
            items(shown, key = { it.providerId + "/" + it.modelId }) { m ->
                ListItem(
                    headlineContent = { Text(m.name) },
                    supportingContent = { Text("${m.providerId}/${m.modelId}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall) },
                    modifier = Modifier.clickable { onPick(ModelRef(m.providerId, m.modelId)) },
                    trailingContent = {
                        if (current?.providerId == m.providerId && current.modelId == m.modelId) Icon(painterResource(Lucide.drawable.lucide_ic_circle_check), "Selected", tint = MaterialTheme.colorScheme.primary)
                    },
                )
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
        items(agents, key = { it.name }) { a ->
            ListItem(
                headlineContent = { Text(a.name, fontFamily = Mono) },
                supportingContent = a.description?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
                trailingContent = if (a.name == (current ?: agents.firstOrNull()?.name)) {
                    { Icon(painterResource(Lucide.drawable.lucide_ic_check), "Current") }
                } else null,
                modifier = Modifier.clickable { onPick(a.name) },
            )
        }
    }
}
