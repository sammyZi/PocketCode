package dev.pocketcode.app.ui

import dev.pocketcode.app.data
import dev.pocketcode.protocol.payload
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Trash2
import dev.pocketcode.app.app
import dev.pocketcode.protocol.AllowRule
import dev.pocketcode.protocol.AuditEntry
import kotlinx.coroutines.launch

/** One bridge's allow rules (FR-4.5) and its approval history (FR-4.4), both kept on the computer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalsScreen(serverId: String, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    if (client.server.direct) return DirectApprovals(client, onBack)
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<List<AllowRule>?>(null) }
    var audit by remember { mutableStateOf<List<AuditEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(client) {
        runCatching { rules = client.rules(); audit = client.audit() }.onFailure { error = "Couldn't load from the bridge: ${it.message}" }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Approvals") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.l)) {
                error?.let { item { Note(it, MaterialTheme.colorScheme.error) } }
                item { Label("Always allowed") }
                rules?.let { list ->
                    if (list.isEmpty()) item { Note("Nothing yet. Tap \"Always allow\" on a request and it's approved here from then on, for that project only.") }
                    items(list, key = { "${it.directory}|${it.kind}|${it.pattern}" }) { r ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                            headlineContent = { Text(r.pattern, fontFamily = Mono, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${r.kind} · ${r.directory}", maxLines = 1, overflow = TextOverflow.StartEllipsis) },
                            trailingContent = {
                                IconButton(onClick = {
                                    scope.launch {
                                        runCatching { client.removeRule(r) }
                                            .onSuccess { rules = rules?.minus(r) }
                                            .onFailure { error = "Couldn't remove the rule: ${it.message}" }
                                    }
                                }) { Icon(rememberVectorPainter(Lucide.Trash2), "Remove rule ${r.pattern}") }
                            },
                        )
                    }
                }
                item { Label("History") }
                audit?.let { list ->
                    if (list.isEmpty()) item { Note("No decisions recorded yet.") }
                    items(list, key = { it.approvalId + it.ts }) { AuditRow(it) }
                }
            }
        }
    }
}

/** A request OpenCode 2.x is waiting on, with the session it came from. */
private data class Waiting(val sessionId: String, val session: String, val req: dev.pocketcode.protocol.ApprovalRequested)

/** A saved "always allow" rule in OpenCode 2.x, with its project's folder. */
private data class Saved(val id: String, val action: String, val resource: String, val project: String)

/**
 * Approvals from OpenCode 2.x's own API: requests waiting in every project (`/permission/request`), answered here, and
 * the saved "always allow" rules (`/permission/saved`), removable. OpenCode keeps no history of decisions, so none shows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DirectApprovals(client: dev.pocketcode.app.BridgeClient, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sessions by client.sessions.collectAsState()
    var waiting by remember { mutableStateOf<List<Waiting>?>(null) }
    var saved by remember { mutableStateOf<List<Saved>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        runCatching {
            val dirs = (sessions.map { it.directory } + listOfNotNull(client.info?.defaultDirectory)).filter { it.isNotBlank() }.distinct()
            waiting = dirs.flatMap { d -> runCatching { client.api("permission/request", directory = d).data.jsonArray.map { it.jsonObject } }.getOrDefault(emptyList()) }
                .distinctBy { it["id"]?.jsonPrimitive?.content }
                .map { o ->
                    val sid = o["sessionID"]?.jsonPrimitive?.content.orEmpty()
                    Waiting(sid, sessions.firstOrNull { it.id == sid }?.title.orEmpty().ifBlank { "Session" },
                        dev.pocketcode.app.OpenCode2.approval(o).payload())
                }
            val projects = client.api("project").let { (it as? kotlinx.serialization.json.JsonArray) ?: it.data.jsonArray }.map { it.jsonObject }
                .associate { it["id"]?.jsonPrimitive?.content to it["canonical"]?.jsonPrimitive?.content.orEmpty() }
            saved = client.api("permission/saved").data.jsonArray.map { it.jsonObject }.map { o ->
                fun f(k: String) = o[k]?.jsonPrimitive?.content.orEmpty()
                Saved(f("id"), f("action"), f("resource"), projects[f("projectID")] ?: f("projectID"))
            }
        }.onFailure { error = "Couldn't load approvals: ${it.message}" }
    }
    LaunchedEffect(client) { load() }
    fun act(block: suspend () -> Unit) = scope.launch { runCatching { block(); load() }.onFailure { error = it.message } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Approvals") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.l)) {
                error?.let { item { Note(it, MaterialTheme.colorScheme.error) } }
                item { Label("Waiting for you") }
                waiting?.let { list ->
                    if (list.isEmpty()) item { Note("Nothing is waiting. Requests show up here and in their chat.") }
                    items(list, key = { "w-" + it.req.approvalId }) { w ->
                        Column(Modifier.padding(horizontal = Space.m, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                            Text("${w.req.title} · ${w.session}", style = MaterialTheme.typography.titleSmall)
                            Text(w.req.detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 8, overflow = TextOverflow.Ellipsis)
                            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                                androidx.compose.material3.TextButton(onClick = { act { client.respond(w.sessionId, w.req.approvalId, "reject") } }) {
                                    Text("Deny", color = MaterialTheme.colorScheme.error)
                                }
                                androidx.compose.material3.OutlinedButton(onClick = { act { client.respond(w.sessionId, w.req.approvalId, "always") } }) { Text("Always") }
                                androidx.compose.material3.Button(onClick = { act { client.respond(w.sessionId, w.req.approvalId, "once") } }) { Text("Allow") }
                            }
                        }
                    }
                }
                item { Label("Always allowed") }
                saved?.let { list ->
                    if (list.isEmpty()) item { Note("Nothing yet. Tap \"Always\" on a request and OpenCode stops asking for it in that project.") }
                    items(list, key = { "s-" + it.id }) { r ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                            headlineContent = { Text(r.resource, fontFamily = Mono, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${r.action} · ${r.project}", maxLines = 1, overflow = TextOverflow.StartEllipsis) },
                            trailingContent = {
                                IconButton(onClick = { act { client.api("permission/saved/${r.id}", io.ktor.http.HttpMethod.Delete) } }) {
                                    Icon(rememberVectorPainter(Lucide.Trash2), "Remove rule ${r.resource}")
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditRow(e: AuditEntry) {
    val cs = MaterialTheme.colorScheme
    val answer = when (e.decision) {
        "reject" -> "Denied"
        "always" -> "Always allowed"
        else -> "Allowed"
    }
    val by = when (e.source) {
        "phone" -> "from phone"
        "rule" -> "by rule"
        else -> "at the computer"
    }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = cs.background),
        overlineContent = { Text("${e.ts.take(16).replace('T', ' ')} · ${e.kind}", fontFamily = Mono) },
        headlineContent = { Text(e.detail.ifBlank { e.title }, fontFamily = Mono, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text("$answer $by", color = if (e.decision == "reject") cs.error else cs.onSurfaceVariant) },
    )
}

@Composable
private fun Label(text: String) = Text(
    text.uppercase(),
    fontFamily = Mono,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = Space.m, top = Space.l, bottom = Space.s),
)

@Composable
private fun Note(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Column(Modifier.padding(horizontal = Space.m, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
    }
