package dev.pocketcode.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.RefreshCw
import dev.pocketcode.app.BridgeClient
import dev.pocketcode.app.app
import io.ktor.http.HttpMethod
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import dev.pocketcode.app.sharedHttp
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A row in the tools list: name, detail, an optional status word and action. */
private data class ToolEntry(val title: String, val detail: String? = null, val status: String? = null, val good: Boolean = true, val toggle: Boolean? = null, val onClick: (() -> Unit)? = null)

/** A yes/no question before something with side effects on the computer. */
private data class Ask(val title: String, val text: String, val confirm: String, val action: suspend () -> Unit)

/**
 * Everything around the chat that OpenCode exposes: health and paths, providers and sign-in, MCP servers,
 * LSP and formatters, skills, projects and worktrees, config, maintenance and the TUI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(serverId: String, onBack: () -> Unit, onFiles: (String) -> Unit, onTerminal: (String) -> Unit, onChanges: (String) -> Unit, onSession: (String) -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    if (client.server.direct) return DirectTools(client, onBack, onFiles, onTerminal, onChanges, onSession)
    val dir = client.info?.defaultDirectory
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Map<String, JsonElement?>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var provider by remember { mutableStateOf<Pair<String, String>?>(null) }
    var addMcp by remember { mutableStateOf(false) }
    var mcpAuth by remember { mutableStateOf<String?>(null) }
    var config by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var newWorktree by remember { mutableStateOf(false) }
    var worktree by remember { mutableStateOf<String?>(null) }
    var upgradeTo by remember { mutableStateOf<String?>(null) } // "" = latest version unknown, ask for one
    var tui by remember { mutableStateOf(false) }

    suspend fun load() = coroutineScope {
        val routes = listOf("global/health", "path", "provider", "mcp", "lsp", "formatter", "skill", "project", "experimental/worktree", "vcs")
        data = routes.map { r -> r to async { runCatching { client.oc(r, directory = dir) }.getOrNull() } }.associate { (r, d) -> r to d.await() }
    }
    fun act(block: suspend () -> Unit) = scope.launch { error = null; notice = null; runCatching { block(); load() }.onFailure { error = it.message } }
    fun startIn(directory: String) = scope.launch { runCatching { onSession(client.create(null, directory).id) }.onFailure { error = it.message } }
    LaunchedEffect(Unit) { load() }

    val sections: List<Pair<String, List<ToolEntry>>> = remember(data) {
        val health = data["global/health"]
        val path = data["path"]
        val vcs = data["vcs"]
        val providers = data["provider"]?.jsonObject
        val connected = providers?.get("connected")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toSet()
        listOf(
            "Server" to listOfNotNull(
                ToolEntry("OpenCode", health.str("version")?.let { "v$it" }, if (health != null) "healthy" else "unreachable", health != null),
                path.str("directory")?.let { ToolEntry("Project", it) },
                vcs.str("branch")?.let { ToolEntry("Git branch", it) },
                vcs.str("branch")?.let { ToolEntry("Uncommitted changes", "Diff of the working tree, or apply a patch", onClick = { onChanges(serverId) }) },
                path.str("config")?.let { ToolEntry("Config folder", it) },
                ToolEntry("Browse files", dir, onClick = { onFiles(serverId) }),
                ToolEntry("Open a terminal", dir, onClick = { onTerminal(serverId) }),
            ),
            "Providers" to providers?.get("all")?.jsonArray.orEmpty().map { it.jsonObject }
                .sortedWith(compareBy({ it.str("id") !in connected }, { it.str("name") }))
                .map { p ->
                    val id = p.str("id").orEmpty()
                    val on = id in connected
                    ToolEntry(p.str("name") ?: id, "${p["models"]?.jsonObject?.size ?: 0} models", if (on) "connected" else "connect", on,
                        onClick = { provider = id to (p.str("name") ?: id) })
                },
            "MCP servers" to (data["mcp"] as? JsonObject).orEmpty().map { (name, st) ->
                when (val status = st.str("status") ?: "unknown") {
                    "connected", "disabled" -> ToolEntry(name, null, status, status == "connected", toggle = status == "connected", onClick = {
                        act { client.oc("mcp/$name/${if (status == "connected") "disconnect" else "connect"}", HttpMethod.Post, directory = dir) }
                    })
                    "needs_auth" -> ToolEntry(name, "Needs you to sign in", "sign in", false, onClick = { mcpAuth = name })
                    else -> ToolEntry(name, st.str("error"), status.replace('_', ' '), false, onClick = {
                        act { client.oc("mcp/$name/connect", HttpMethod.Post, directory = dir) }
                    })
                }
            } + ToolEntry("Add MCP server", "A local command or a remote URL", onClick = { addMcp = true }),
            "Language servers" to (data["lsp"] as? JsonArray).orEmpty().map { l ->
                ToolEntry(l.str("name") ?: l.str("id").orEmpty(), l.str("root"), l.str("status"), l.str("status") == "connected")
            },
            "Formatters" to (data["formatter"] as? JsonArray).orEmpty().map { f ->
                val on = f.str("enabled") == "true"
                ToolEntry(f.str("name").orEmpty(), f.jsonObject["extensions"]?.jsonArray?.joinToString(" ") { it.jsonPrimitive.content }, if (on) "on" else "off", on)
            },
            "Skills" to (data["skill"] as? JsonArray).orEmpty().map { ToolEntry(it.str("name").orEmpty(), it.str("description")) },
            "Projects" to (data["project"] as? JsonArray).orEmpty().mapNotNull { p ->
                val root = p.str("worktree") ?: return@mapNotNull null
                ToolEntry(p.str("name") ?: root.substringAfterLast('/').substringAfterLast('\\'), root, "new session", onClick = { startIn(root) })
            },
            "Worktrees" to (data["experimental/worktree"] as? JsonArray).orEmpty().map { w ->
                val d = w.jsonPrimitive.content
                ToolEntry(d.substringAfterLast('/').substringAfterLast('\\'), d, onClick = { worktree = d })
            } + listOfNotNull(vcs.str("branch")?.let { ToolEntry("New worktree", "A separate checkout on its own branch, for a parallel session", onClick = { newWorktree = true }) }),
            "Config" to listOf(ToolEntry("Edit config", "opencode.json for this project and for all projects", onClick = { config = true })),
            "Maintenance" to listOf(
                ToolEntry("Upgrade OpenCode", health.str("version")?.let { "Installed: v$it" }, onClick = {
                    scope.launch { upgradeTo = runCatching { latestOpenCode() }.getOrNull() ?: "" }
                }),
                ToolEntry("Reload this project", "Restarts OpenCode's state for this folder (LSPs, MCP, config)", onClick = {
                    ask = Ask("Reload this project?", "Running sessions in this folder stop.", "Reload") { client.oc("instance/dispose", HttpMethod.Post, directory = dir) }
                }),
                ToolEntry("Reload all projects", "Same, for every folder OpenCode has open", onClick = {
                    ask = Ask("Reload all projects?", "Every running session stops.", "Reload all") { client.oc("global/dispose", HttpMethod.Post, directory = dir) }
                }),
                ToolEntry("Send to the TUI", "Type into an OpenCode TUI attached to this server", onClick = { tui = true }),
            ),
        ).filter { it.second.isNotEmpty() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OpenCode") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                actions = { IconButton(onClick = { act { } }) { Icon(rememberVectorPainter(Lucide.RefreshCw), "Refresh") } },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.l)) {
                error?.let { item { Text(it, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error) } }
                notice?.let { item { Text(it, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.primary) } }
                if (data.isEmpty()) item { Text("Loading…", Modifier.padding(Space.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                sections.forEach { (title, rows) ->
                    item(key = "h-$title") {
                        Text(title.uppercase(), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = Space.m, top = Space.l, bottom = Space.xs))
                    }
                    items(rows, key = { "$title-${it.title}-${it.detail}" }) { r -> ToolRow(r) }
                }
            }
        }
    }

    provider?.let { (id, name) -> ProviderDialog(client, dir, id, name, onDismiss = { provider = null }) { provider = null; act { } } }
    if (addMcp) AddMcpDialog(onDismiss = { addMcp = false }) { name, cfg ->
        addMcp = false
        act { client.oc("mcp", HttpMethod.Post, buildJsonObject { put("name", name); put("config", cfg) }, dir) }
    }
    mcpAuth?.let { name -> McpAuthDialog(client, dir, name, onDismiss = { mcpAuth = null; act { } }) { mcpAuth = null; act { } } }
    if (config) ConfigEditor(client, dir) { config = false; act { } }
    if (tui) TuiDialog(client, dir) { tui = false }
    if (newWorktree) PromptDialog("New worktree", "Name (also the branch)", "Create and start a session", onDismiss = { newWorktree = false }) { name ->
        newWorktree = false
        scope.launch {
            runCatching {
                val w = client.oc("experimental/worktree", HttpMethod.Post, buildJsonObject { put("name", name.trim()) }, dir, waitMs = 120_000L)
                onSession(client.create(null, w.str("directory")!!).id)
            }.onFailure { error = it.message }
        }
    }
    worktree?.let { d ->
        AlertDialog(
            onDismissRequest = { worktree = null },
            title = { Text(d.substringAfterLast('/').substringAfterLast('\\')) },
            text = { Text(d, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { worktree = null; startIn(d) }) { Text("Start a session here") } },
            dismissButton = {
                TextButton(onClick = {
                    worktree = null
                    ask = Ask("Remove this worktree?", "Deletes the folder $d and its uncommitted changes. The branch stays.", "Remove") {
                        client.oc("experimental/worktree", HttpMethod.Delete, buildJsonObject { put("directory", d) }, dir)
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
    upgradeTo?.let { v ->
        val run: (String) -> Unit = { target ->
            upgradeTo = null
            act {
                val r = client.oc("global/upgrade", HttpMethod.Post, buildJsonObject { put("target", target.trim().removePrefix("v")) }, dir, waitMs = 10 * 60_000L)
                check(r.str("success") == "true") { r.str("error") ?: "Upgrade failed" }
                notice = "Upgraded to v${r.str("version")}. Restart the bridge to use it."
            }
        }
        if (v.isEmpty()) PromptDialog("Upgrade OpenCode", "Version, like 1.20.0", "Upgrade", onDismiss = { upgradeTo = null }, onOk = run)
        else ConfirmDialog("Upgrade OpenCode to v$v?", "Installs it on the computer the same way OpenCode was installed. Running sessions may stop.", "Upgrade", { upgradeTo = null }) { run(v) }
    }
    ask?.let { a -> ConfirmDialog(a.title, a.text, a.confirm, { ask = null }) { ask = null; act(a.action) } }
}

/**
 * The same screen for OpenCode 2.x paired directly, from its own API: server and git, providers (integrations, API keys),
 * MCP servers, skills, agents, commands, projects and worktrees, and reloading config. 1.x-only parts (LSP, formatters,
 * the TUI, upgrades, config editing) aren't in that API, so they aren't here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DirectTools(client: dev.pocketcode.app.BridgeClient, onBack: () -> Unit, onFiles: (String) -> Unit, onTerminal: (String) -> Unit, onChanges: (String) -> Unit, onSession: (String) -> Unit) {
    val serverId = client.server.id
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Map<String, JsonElement?>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var keyFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var newWorktree by remember { mutableStateOf(false) }
    var worktree by remember { mutableStateOf<String?>(null) }
    suspend fun load() = coroutineScope {
        val location = runCatching { client.api("location") }.getOrNull()
        val project = (location as? JsonObject)?.get("project").str("id")
        val routes = listOf("info", "vcs", "integration", "mcp", "skill", "agent", "command", "project")
        data = routes.map { r -> r to async { runCatching { client.api(r) }.getOrNull() } }.associate { (r, d) -> r to d.await() } +
            ("location" to location) + ("worktree" to project?.let { runCatching { client.api("worktree?projectID=$it") }.getOrNull() })
    }
    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block(); load() }.onFailure { error = it.message } }
    fun startIn(directory: String) = scope.launch { runCatching { onSession(client.create(null, directory).id) }.onFailure { error = it.message } }
    LaunchedEffect(Unit) { load() }
    fun list(k: String) = ((data[k] as? JsonObject)?.get("data") ?: data[k]) as? JsonArray ?: JsonArray(emptyList())
    val location = data["location"] as? JsonObject
    val projectId = location?.get("project").str("id")
    val dir = location.str("directory")

    val sections: List<Pair<String, List<ToolEntry>>> = remember(data) {
        val info = data["info"]
        val branch = ((data["vcs"] as? JsonObject)?.get("data") as? JsonObject)?.get("branch").str("current")
        listOf(
            "Server" to listOfNotNull(
                ToolEntry("OpenCode", info.str("version")?.let { "v$it" }, if (info != null) "healthy" else "unreachable", info != null),
                dir?.let { ToolEntry("Project", it) },
                branch?.let { ToolEntry("Git branch", it) },
                branch?.let { ToolEntry("Uncommitted changes", "Diff of the working tree", onClick = { onChanges(serverId) }) },
                ToolEntry("Browse files", dir, onClick = { onFiles(serverId) }),
                ToolEntry("Open a terminal", dir, onClick = { onTerminal(serverId) }),
            ),
            "Providers" to list("integration").map { it.jsonObject }
                .sortedWith(compareBy({ it["connections"]?.jsonArray.isNullOrEmpty() }, { it.str("name") }))
                .map { p ->
                    val id = p.str("id").orEmpty()
                    val name = p.str("name") ?: id
                    val on = !p["connections"]?.jsonArray.isNullOrEmpty()
                    val byKey = p["methods"]?.jsonArray.orEmpty().any { it.str("type") == "key" }
                    ToolEntry(name, null, if (on) "connected" else if (byKey) "add key" else "on computer", on, onClick = {
                        if (byKey) keyFor = id to name else error = "Connect $name on the computer: opencode auth"
                    })
                },
            "MCP servers" to list("mcp").map { it.jsonObject }.map { m ->
                val name = m.str("name").orEmpty()
                when (val status = m["status"].str("status") ?: "unknown") {
                    "connected", "disabled" -> ToolEntry(m.str("title") ?: name, null, status, status == "connected", toggle = status == "connected", onClick = {
                        act { client.api("experimental/mcp/$name/${if (status == "connected") "disconnect" else "connect"}", HttpMethod.Post, directory = dir) }
                    })
                    "needs_auth" -> ToolEntry(m.str("title") ?: name, "Sign in on the computer: opencode mcp auth", "sign in", false)
                    else -> ToolEntry(m.str("title") ?: name, m["status"].str("error"), status.replace('_', ' '), false, onClick = {
                        act { client.api("experimental/mcp/$name/connect", HttpMethod.Post, directory = dir) }
                    })
                }
            },
            "Skills" to list("skill").map { ToolEntry(it.str("name").orEmpty(), it.str("description")) },
            "Agents" to list("agent").map { it.jsonObject }.filter { it.str("hidden") != "true" }
                .map { ToolEntry(it.str("name") ?: it.str("id").orEmpty(), it.str("description"), it.str("mode")) },
            "Commands" to list("command").map { ToolEntry("/" + it.str("name").orEmpty(), it.str("description")) },
            "Projects" to list("project").map { it.jsonObject }.map { p ->
                val root = p.str("canonical").orEmpty()
                ToolEntry(p.str("name") ?: root.substringAfterLast('/').substringAfterLast('\\'), root, "new session", onClick = { startIn(root) })
            },
            "Worktrees" to list("worktree").map { it.str("directory").orEmpty() }.map { d ->
                ToolEntry(d.substringAfterLast('/').substringAfterLast('\\'), d, onClick = { worktree = d })
            } + listOfNotNull(projectId?.let { ToolEntry("New worktree", "A separate checkout on its own branch, for a parallel session", onClick = { newWorktree = true }) }),
            "Maintenance" to listOf(
                ToolEntry("Reload config", "OpenCode reads its config, agents, commands and MCP servers again", onClick = {
                    ask = Ask("Reload OpenCode's config?", "Running sessions keep going; new settings apply from the next step.", "Reload") { client.api("location/reload", HttpMethod.Post, directory = dir) }
                }),
            ),
        ).filter { it.second.isNotEmpty() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OpenCode") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                actions = { IconButton(onClick = { act { } }) { Icon(rememberVectorPainter(Lucide.RefreshCw), "Refresh") } },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.l)) {
                error?.let { item { Text(it, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error) } }
                if (data.isEmpty()) item { Text("Loading…", Modifier.padding(Space.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                sections.forEach { (title, rows) ->
                    item(key = "h-$title") {
                        Text(title.uppercase(), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = Space.m, top = Space.l, bottom = Space.xs))
                    }
                    items(rows, key = { "$title-${it.title}-${it.detail}" }) { r -> ToolRow(r) }
                }
            }
        }
    }

    keyFor?.let { (id, name) ->
        PromptDialog("$name API key", "Key", "Save", onDismiss = { keyFor = null }) { key ->
            keyFor = null
            act { client.api("integration/$id/connect/key", HttpMethod.Post, buildJsonObject { put("key", key.trim()) }, dir) }
        }
    }
    if (newWorktree) PromptDialog("New worktree", "Name (also the branch)", "Create and start a session", onDismiss = { newWorktree = false }) { name ->
        newWorktree = false
        scope.launch {
            runCatching {
                val w = client.api("worktree", HttpMethod.Post, buildJsonObject { put("projectID", projectId); put("name", name.trim()) })
                onSession(client.create(null, w.str("directory")!!).id)
            }.onFailure { error = it.message }
        }
    }
    worktree?.let { d ->
        AlertDialog(
            onDismissRequest = { worktree = null },
            title = { Text(d.substringAfterLast('/').substringAfterLast('\\')) },
            text = { Text(d, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { worktree = null; startIn(d) }) { Text("Start a session here") } },
            dismissButton = {
                TextButton(onClick = {
                    worktree = null
                    ask = Ask("Remove this worktree?", "Deletes the folder $d and its uncommitted changes. The branch stays.", "Remove") {
                        client.api("worktree", HttpMethod.Delete, buildJsonObject { put("projectID", projectId); put("directory", d); put("force", false) })
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
    ask?.let { a -> ConfirmDialog(a.title, a.text, a.confirm, { ask = null }) { ask = null; act(a.action) } }
}

/** The newest OpenCode release, from npm (where every install method gets its version from). */
private suspend fun latestOpenCode(): String? =
    Json.parseToJsonElement(sharedHttp.get("https://registry.npmjs.org/opencode-ai/latest").bodyAsText()).str("version")

@Composable
private fun ToolRow(r: ToolEntry) {
    val cs = MaterialTheme.colorScheme
    ListItem(
        colors = ListItemDefaults.colors(containerColor = cs.background),
        headlineContent = { Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = r.detail?.takeIf { it.isNotBlank() }?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, fontFamily = if ('/' in it || '\\' in it) Mono else null) } },
        trailingContent = when {
            r.toggle != null -> { { Switch(r.toggle, { r.onClick?.invoke() }) } }
            r.status != null -> { { Text(r.status, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = if (r.good) cs.primary else cs.onSurfaceVariant) } }
            r.onClick != null -> { { Icon(rememberVectorPainter(Lucide.ChevronRight), null, Modifier.size(20.dp)) } }
            else -> null
        },
        modifier = if (r.onClick != null && r.toggle == null) Modifier.clickable(onClick = r.onClick) else Modifier,
    )
}
