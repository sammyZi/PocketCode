package dev.pocketcode.app.ui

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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import com.composables.icons.lucide.R as Lucide
import dev.pocketcode.app.app
import dev.pocketcode.protocol.AllowRule
import dev.pocketcode.protocol.AuditEntry
import kotlinx.coroutines.launch

/** One bridge's allow rules (FR-4.5) and its approval history (FR-4.4), both kept on the computer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalsScreen(serverId: String, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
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
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), "Back") } },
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
                                }) { Icon(painterResource(Lucide.drawable.lucide_ic_trash_2), "Remove rule ${r.pattern}") }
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
