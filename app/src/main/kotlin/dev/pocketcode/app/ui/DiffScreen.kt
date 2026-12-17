package dev.pocketcode.app.ui

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.GitBranch
import com.composables.icons.lucide.GitCommitHorizontal
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.Upload
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.pocketcode.app.DiffLine
import dev.pocketcode.app.LineKind
import dev.pocketcode.app.app
import dev.pocketcode.app.parseDiff
import dev.pocketcode.protocol.FileDiff
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import io.ktor.http.HttpMethod
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** A session's changes, or with an empty [sessionId] the project's uncommitted git changes (with patch apply). */
fun DiffScreen(serverId: String, sessionId: String, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    val git = sessionId.isEmpty()
    val session = client.chats.collectAsState().value[sessionId]?.diff.orEmpty()
    var working by remember { mutableStateOf<List<FileDiff>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf(false) }
    var committing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    val folder = if (git) client.info?.defaultDirectory else client.dirOf(sessionId)
    val scope = rememberCoroutineScope()
    // The commit message is written while you look at the changes, so it's usually ready when the dialog opens.
    suspend fun message() = client.oc("vcs/commit-message", HttpMethod.Post, buildJsonObject { }, folder).jsonObject.str("message").orEmpty()
    var early by remember { mutableStateOf<kotlinx.coroutines.Deferred<String>?>(null) }
    // Git's own view of the folder: what's still uncommitted and what isn't pushed. The session's list below is what the
    // agent changed, which stays the same after a commit, so it can't say whether there's anything left to commit.
    var vcs by remember { mutableStateOf<kotlinx.serialization.json.JsonObject?>(null) }
    suspend fun refreshVcs() { if (!client.server.direct) vcs = runCatching { client.oc("vcs/status", directory = folder).jsonObject }.getOrNull() }
    LaunchedEffect(Unit) { refreshVcs() }
    val uncommitted = vcs?.str("uncommitted")?.toIntOrNull()
    val ahead = vcs?.str("ahead")?.toIntOrNull() ?: 0
    var pushing by remember { mutableStateOf(false) }
    val canCommit = !client.server.direct && (uncommitted?.let { it > 0 } ?: (if (git) working.orEmpty() else session.ifEmpty { working.orEmpty() }).isNotEmpty())
    LaunchedEffect(canCommit) { if (canCommit && early == null) early = scope.async { message() } }
    suspend fun fetch(route: String, dir: String?) = client.oc(route, directory = dir).jsonArray.map { it.jsonObject }.map {
        FileDiff(it.str("file").orEmpty(), it.str("patch").orEmpty(), it.str("additions")?.toDouble()?.toInt() ?: 0, it.str("deletions")?.toDouble()?.toInt() ?: 0)
    }
    suspend fun load() { working = fetch("vcs/diff?mode=git", client.info?.defaultDirectory) }
    // A session's changes: ask OpenCode in the session's own folder, so sessions in other projects show theirs too.
    LaunchedEffect(Unit) {
        runCatching { if (git) load() else working = fetch("session/$sessionId/diff", client.dirOf(sessionId)) }
            .onFailure { if (git || session.isEmpty()) error = it.message }
    }
    val diff = if (git) working.orEmpty() else session.ifEmpty { working.orEmpty() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (git) "Uncommitted changes" else "Changed in this session") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                actions = {
                    if (git && !client.server.direct) TextButton(onClick = { applying = true }) { Text("Apply patch") }
                    // Commit from the phone, like Claude Code's commit button: a message, and push if you like.
                    if (canCommit) androidx.compose.material3.FilledTonalButton(onClick = { committing = true }, Modifier.padding(end = Space.s)) {
                        Icon(rememberVectorPainter(Lucide.GitCommitHorizontal), null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Commit")
                    }
                },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            // Committing (and pushing) can take a while: a bar under the title until it's done.
            if (busy || pushing) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                // Where the branch stands: what's left to commit, and commits waiting to go to GitHub with a Push button.
                vcs?.let { v ->
                    item(key = "vcs") {
                        val cs = MaterialTheme.colorScheme
                        androidx.compose.material3.Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.m)) {
                            Row(Modifier.padding(horizontal = Space.m, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                                Icon(rememberVectorPainter(Lucide.GitBranch), null, Modifier.size(20.dp), tint = cs.primary)
                                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                    Text(v.str("branch").orEmpty(), style = MaterialTheme.typography.labelLarge, fontFamily = Mono, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text(
                                        listOfNotNull(
                                            uncommitted?.takeIf { it > 0 }?.let { "$it file${if (it == 1) "" else "s"} not committed" },
                                            ahead.takeIf { it > 0 }?.let { "$it commit${if (it == 1) "" else "s"} not pushed" + (v.str("remote")?.let { r -> " to $r" } ?: "") },
                                        ).ifEmpty { listOf(if (v.str("remote") == null) "Everything is committed" else "Everything is committed and pushed") }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                    )
                                }
                                if (ahead > 0 && v.str("remote") != null) androidx.compose.material3.FilledTonalButton(enabled = !pushing, onClick = {
                                    pushing = true
                                    scope.launch {
                                        runCatching { client.oc("vcs/push", HttpMethod.Post, buildJsonObject { }, folder).jsonObject }
                                            .onSuccess { r -> done = if (r.str("pushed") == "true") "Pushed ${v.str("branch")} to ${r.str("remote")}" else "Push failed: ${r.str("error")}" }
                                            .onFailure { done = "Push failed: ${it.message}" }
                                        refreshVcs(); pushing = false
                                    }
                                }) { Text("Push") }
                            }
                        }
                    }
                }
                // Below the branch card, not under it.
                if (diff.isEmpty() && error == null) item(key = "empty") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        if (working == null) androidx.compose.material3.CircularProgressIndicator(Modifier.padding(Space.l))
                        else Text(if (git) "No uncommitted changes." else "The agent hasn't changed any files in this session.", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                error?.let { item { Text(it, Modifier.padding(Space.l), color = MaterialTheme.colorScheme.error) } }
                items(diff, key = { it.path }) { FileCard(it, expandedByDefault = diff.size == 1) }
            }
        }
    }
    if (committing && diff.isNotEmpty()) CommitDialog(diff.size, suggest = { (early?.also { early = null } ?: scope.async { message() }).await() },
        onDismiss = { committing = false }) { message, push ->
        committing = false
        busy = true; error = null
        scope.launch {
            runCatching {
                val r = client.oc("vcs/commit", HttpMethod.Post, buildJsonObject { put("message", message); put("push", push) }, folder).jsonObject
                done = "Committed ${r.str("commit")} on ${r.str("branch")}" + when {
                    r.str("pushed") == "true" -> ", pushed"
                    r.str("pushError") != null -> ", but not pushed. Push failed: ${r.str("pushError")}"
                    else -> ""
                }
                working = emptyList()
                runCatching { if (git) load() else working = fetch("session/$sessionId/diff", folder) }
            }.onFailure { error = it.message }
            refreshVcs()
            busy = false
        }
    }
    done?.let { msg ->
        AlertDialog(onDismissRequest = { done = null }, title = { Text(if ("failed" in msg) "Not pushed" else "Done") }, text = { Text(msg) }, confirmButton = { TextButton(onClick = { done = null }) { Text("OK") } })
    }
    if (applying) PromptDialog("Apply a patch", "Paste a unified diff (git apply format)", "Apply", mono = true, onDismiss = { applying = false }) { patch ->
        applying = false
        scope.launch {
            runCatching {
                val r = client.oc("vcs/apply", HttpMethod.Post, buildJsonObject { put("patch", patch) }, client.info?.defaultDirectory)
                check(r.jsonObject.str("applied") == "true") { "The patch didn't apply cleanly." }
                load()
            }.onFailure { error = it.message }
        }
    }
}

@Composable
private fun FileCard(f: FileDiff, expandedByDefault: Boolean) {
    var open by rememberSaveable(f.path) { mutableStateOf(expandedByDefault) }
    val lines = remember(f.diff) { parseDiff(f.diff) }
    OutlinedCard(Modifier.padding(horizontal = Space.s).fillMaxWidth()) {
        Row(Modifier.clickable { open = !open }.padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            // Name first, folder under it: StartEllipsis only works on one line, and two lines cut the name off.
            val name = f.path.trimEnd('/').substringAfterLast('/')
            val folder = f.path.trimEnd('/').substringBeforeLast('/', "")
            Column(Modifier.weight(1f)) {
                Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (folder.isNotEmpty()) Text(folder, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            // A font, image or other binary has no lines to count: say what happened to it instead of "+0 −0".
            if (f.additions == 0 && f.deletions == 0) Text(
                when {
                    "deleted file mode" in f.diff -> "Deleted"
                    "new file mode" in f.diff || "--- /dev/null" in f.diff -> "Added"
                    "rename from" in f.diff -> "Renamed"
                    "Binary files" in f.diff -> "Binary"
                    else -> "No line changes"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
            ) else {
                Text("+${f.additions}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                Text("−${f.deletions}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
            }
            Icon(rememberVectorPainter(if (open) Lucide.ChevronUp else Lucide.ChevronDown), if (open) "Collapse" else "Expand")
        }
        if (open) {
            // ponytail: renders every line of the patch; add paging if multi-thousand-line diffs show up.
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = Space.s)) {
                lines.forEach { DiffRow(it) }
            }
        }
    }
}

@Composable
fun DiffRow(l: DiffLine) {
    val cs = MaterialTheme.colorScheme
    val (bg, strong, sign) = when (l.kind) {
        LineKind.ADD -> Triple(cs.primaryContainer.copy(alpha = 0.55f), cs.primary.copy(alpha = 0.30f), "+")
        LineKind.DEL -> Triple(cs.errorContainer.copy(alpha = 0.55f), cs.error.copy(alpha = 0.25f), "−")
        LineKind.HUNK -> Triple(cs.surfaceContainerHigh, Color.Transparent, "")
        LineKind.CTX -> Triple(Color.Transparent, Color.Transparent, " ")
    }
    Text(
        text = annotate(sign, l, strong),
        fontFamily = Mono,
        style = MaterialTheme.typography.bodySmall,
        color = if (l.kind == LineKind.HUNK) cs.onSurfaceVariant else cs.onSurface,
        softWrap = false,
        modifier = Modifier.background(bg).padding(horizontal = Space.m, vertical = 1.dp),
    )
}

private fun annotate(sign: String, l: DiffLine, strong: Color): AnnotatedString = buildAnnotatedString {
    append(sign.padEnd(2))
    val hl = l.hl
    if (hl == null) {
        append(l.text)
    } else {
        append(l.text.substring(0, hl.first))
        withStyle(SpanStyle(background = strong)) { append(l.text.substring(hl.first, hl.last + 1)) }
        append(l.text.substring(hl.last + 1))
    }
}

/**
 * The commit pop-up: the message (Claude writes one from the diff as it opens, unless you start typing first; the chip
 * writes it again) and whether to push the branch afterwards.
 */
@Composable
private fun CommitDialog(files: Int, suggest: suspend () -> String, onDismiss: () -> Unit, onCommit: (String, Boolean) -> Unit) {
    var message by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf(false) }
    // On by default: committing from the phone almost always means "and send it to GitHub".
    var push by remember { mutableStateOf(true) }
    var writing by remember { mutableStateOf(false) }
    var tries by remember { mutableStateOf(0) }
    LaunchedEffect(tries) {
        writing = true
        runCatching { suggest() }.onSuccess { if (!typed || tries > 0) { message = it; typed = false } }
        writing = false
    }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(rememberVectorPainter(Lucide.GitCommitHorizontal), null) },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Commit changes")
                Text("$files ${if (files == 1) "file" else "files"}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                OutlinedTextField(
                    message, { message = it; typed = true },
                    placeholder = { Text(if (writing) "Writing a message…" else "What changed and why") },
                    minLines = 3, maxLines = 6, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                )
                androidx.compose.material3.AssistChip(
                    onClick = { tries++ }, enabled = !writing,
                    label = { Text(if (writing) "Writing…" else "Write it for me") },
                    leadingIcon = {
                        if (writing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Icon(rememberVectorPainter(Lucide.Sparkles), null, Modifier.size(16.dp))
                    },
                )
                androidx.compose.material3.Surface(color = cs.surfaceContainerHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.clickable { push = !push }.padding(horizontal = Space.m, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        Icon(rememberVectorPainter(Lucide.Upload), null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            Text("Push after committing", style = MaterialTheme.typography.bodyLarge)
                            Text("Sends this branch to origin", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        androidx.compose.material3.Switch(push, { push = it })
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.Button(enabled = message.isNotBlank(), onClick = { onCommit(message.trim(), push) }) {
                Text(if (push) "Commit and push" else "Commit")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
