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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as Lucide
import dev.pocketcode.app.BridgeClient
import dev.pocketcode.app.app
import io.ktor.http.HttpMethod
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private val pretty = Json { prettyPrint = true }
private fun JsonElement?.s(key: String): String? = (this as? JsonObject)?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

/** A row in the tools list: name, detail, an optional status word and action. */
private data class ToolEntry(val title: String, val detail: String? = null, val status: String? = null, val good: Boolean = true, val toggle: Boolean? = null, val onClick: (() -> Unit)? = null)

/**
 * Everything around the chat that OpenCode exposes: health and paths, providers and keys, MCP servers,
 * LSP and formatters, skills, projects and worktrees, and the merged config.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(serverId: String, onBack: () -> Unit, onFiles: (String) -> Unit, onTerminal: (String) -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    val dir = client.info?.defaultDirectory
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Map<String, JsonElement?>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var keyFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showConfig by remember { mutableStateOf(false) }

    suspend fun load() = coroutineScope {
        val routes = listOf("global/health", "path", "provider", "mcp", "lsp", "formatter", "skill", "project", "experimental/worktree", "config", "vcs")
        data = routes.map { r -> r to async { runCatching { client.oc(r, directory = dir) }.getOrNull() } }.associate { (r, d) -> r to d.await() }
    }
    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block(); load() }.onFailure { error = it.message } }
    LaunchedEffect(Unit) { load() }

    val sections: List<Pair<String, List<ToolEntry>>> = remember(data) {
        val health = data["global/health"]
        val path = data["path"]
        val vcs = data["vcs"]
        val providers = data["provider"]?.jsonObject
        val connected = providers?.get("connected")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty().toSet()
        listOf(
            "Server" to listOfNotNull(
                ToolEntry("OpenCode", health.s("version")?.let { "v$it" }, if (health != null) "healthy" else "unreachable", health != null),
                path.s("directory")?.let { ToolEntry("Project", it) },
                vcs.s("branch")?.let { ToolEntry("Git branch", it) },
                path.s("config")?.let { ToolEntry("Config folder", it) },
                ToolEntry("Browse files", dir, onClick = { onFiles(serverId) }),
                ToolEntry("Open a terminal", dir, onClick = { onTerminal(serverId) }),
            ),
            "Providers" to providers?.get("all")?.jsonArray.orEmpty().map { it.jsonObject }
                .sortedWith(compareBy({ it.s("id") !in connected }, { it.s("name") }))
                .map { p ->
                    val id = p.s("id").orEmpty()
                    val on = id in connected
                    ToolEntry(p.s("name") ?: id, "${p["models"]?.jsonObject?.size ?: 0} models", if (on) "connected" else "add key", on,
                        onClick = { keyFor = id to (p.s("name") ?: id) })
                },
            "MCP servers" to (data["mcp"] as? JsonObject).orEmpty().map { (name, st) ->
                val status = st.s("status") ?: "unknown"
                ToolEntry(name, st.s("error"), status, status == "connected", toggle = status == "connected", onClick = {
                    act { client.oc("mcp/$name/${if (status == "connected") "disconnect" else "connect"}", HttpMethod.Post, directory = dir) }
                })
            },
            "Language servers" to (data["lsp"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { l ->
                ToolEntry(l.s("name") ?: l.s("id").orEmpty(), l.s("root"), l.s("status"), l.s("status") == "connected")
            },
            "Formatters" to (data["formatter"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { f ->
                val on = f.s("enabled") == "true"
                ToolEntry(f.s("name").orEmpty(), f.jsonObject["extensions"]?.jsonArray?.joinToString(" ") { it.jsonPrimitive.content }, if (on) "on" else "off", on)
            },
            "Skills" to (data["skill"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { ToolEntry(it.s("name").orEmpty(), it.s("description")) },
            "Projects" to (data["project"] as? kotlinx.serialization.json.JsonArray).orEmpty().map {
                ToolEntry(it.s("name") ?: it.s("worktree").orEmpty().substringAfterLast('/').substringAfterLast('\\'), it.s("worktree"))
            },
            "Worktrees" to (data["experimental/worktree"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { ToolEntry(it.jsonPrimitive.content) },
            "Config" to listOf(ToolEntry("Merged config (opencode.json)", "Global and project settings, read-only here", onClick = { showConfig = true })),
        ).filter { it.second.isNotEmpty() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("OpenCode") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), "Back") } },
                actions = { IconButton(onClick = { act { } }) { Icon(painterResource(Lucide.drawable.lucide_ic_refresh_cw), "Refresh") } },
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

    keyFor?.let { (id, name) -> KeyDialog(name, onDismiss = { keyFor = null }) { key ->
        keyFor = null
        act { client.oc("auth/$id", HttpMethod.Put, buildJsonObject { put("type", "api"); put("key", key) }, dir) }
    } }
    if (showConfig) ConfigDialog(data["config"]) { showConfig = false }
}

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
            r.onClick != null -> { { Icon(painterResource(Lucide.drawable.lucide_ic_chevron_right), null, Modifier.size(20.dp)) } }
            else -> null
        },
        modifier = if (r.onClick != null && r.toggle == null) Modifier.clickable(onClick = r.onClick) else Modifier,
    )
}

@Composable
private fun KeyDialog(provider: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API key for $provider") },
        text = {
            OutlinedTextField(key, { key = it.trim() }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                placeholder = { Text("Paste the key") }, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { TextButton(enabled = key.isNotEmpty(), onClick = { onSave(key) }) { Text("Save on computer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ConfigDialog(config: JsonElement?, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Config") },
    text = {
        SelectionContainer {
            Text(
                config?.let { pretty.encodeToString(JsonElement.serializer(), it) } ?: "Couldn't load the config.",
                fontFamily = Mono,
                style = MaterialTheme.typography.bodySmall,
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
)
