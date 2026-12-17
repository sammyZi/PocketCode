package dev.pocketcode.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.composables.icons.lucide.ExternalLink
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.File
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.Search
import dev.pocketcode.app.FileContent
import dev.pocketcode.app.FileNode
import dev.pocketcode.app.FileStatus
import dev.pocketcode.app.app
import dev.pocketcode.app.parseDiff
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

private data class Hit(val path: String, val line: Int?, val text: String?)

/** The project's files through OpenCode: browse, read, see git changes, search names and text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(serverId: String, sessionId: String?, file: String? = null, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    val dir = remember { client.dirOf(sessionId) }
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("") }
    var nodes by remember { mutableStateOf<List<FileNode>?>(null) }
    var changes by remember { mutableStateOf<Map<String, FileStatus>>(emptyMap()) }
    // A file link tapped in a chat opens straight in the viewer; closing it goes back to the chat.
    val linked = remember { file?.let { linkedPath(dir, it) } }
    var open by remember { mutableStateOf(linked) }
    var query by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(SearchMode.Names) }
    var hits by remember { mutableStateOf<List<Hit>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { runCatching { changes = client.ocGet<List<FileStatus>>("file/status", dir).map { it.copy(path = it.path.slashes()) }.associateBy { it.path } } }
    LaunchedEffect(path) {
        nodes = null; error = null
        runCatching { nodes = client.ocGet<List<FileNode>>("file?path=${enc(path.ifEmpty { "." })}", dir).map { it.copy(path = it.path.slashes()) }.sortedWith(compareBy({ it.type != "directory" }, { it.name.lowercase() })) }
            .onFailure { error = it.message }
    }
    fun search() = scope.launch {
        if (query.isBlank()) { hits = null; return@launch }
        hits = null
        runCatching {
            hits = if (mode == SearchMode.Symbols) {
                client.oc("find/symbol?query=${enc(query)}", directory = dir).jsonArray.take(200).map {
                    val o = it.jsonObject
                    val loc = o["location"]?.jsonObject
                    val line = loc?.get("range")?.jsonObject?.get("start")?.jsonObject?.get("line")?.jsonPrimitive?.content?.toIntOrNull()
                    Hit(relativeTo(dir, loc?.get("uri")?.jsonPrimitive?.content.orEmpty()), line?.plus(1),
                        o["name"]?.jsonPrimitive?.content + "  " + symbolKind(o["kind"]?.jsonPrimitive?.content?.toIntOrNull()))
                }
            } else if (mode == SearchMode.Text) {
                client.oc("find?pattern=${enc(query)}", directory = dir).jsonArray.take(200).map {
                    val o = it.jsonObject
                    Hit(
                        o["path"]?.jsonObject?.get("text")?.jsonPrimitive?.content.orEmpty(),
                        o["line_number"]?.jsonPrimitive?.content?.toIntOrNull(),
                        o["lines"]?.jsonObject?.get("text")?.jsonPrimitive?.content?.trim(),
                    )
                }
            } else {
                client.ocGet<List<String>>("find/file?query=${enc(query)}&dirs=false&limit=100", dir).map { Hit(it, null, null) }
            }
        }.onFailure { error = it.message }
    }

    BackHandler(open != null || path.isNotEmpty() || hits != null) {
        when {
            open != null -> open = null
            hits != null -> { hits = null; query = "" }
            else -> path = path.substringBeforeLast('/', "")
        }
    }

    open?.let { return FileViewer(client, dir, it, changes[it]) { if (it == linked) onBack() else open = null } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Files")
                        Text(path.ifEmpty { dir ?: "/" }, style = MaterialTheme.typography.labelMedium, fontFamily = Mono, maxLines = 1,
                            overflow = TextOverflow.StartEllipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth()) {
                item {
                    Column(Modifier.padding(horizontal = Space.m, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        OutlinedTextField(
                            query, { query = it },
                            placeholder = { Text(mode.hint) },
                            leadingIcon = { Icon(rememberVectorPainter(Lucide.Search), null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            SearchMode.entries.filter { (!client.server.direct || it == SearchMode.Names) && (it != SearchMode.Symbols || "opencode" in client.apps) }.forEach { m -> FilterChip(mode == m, { mode = m; search() }, label = { Text(m.label) }) }
                        }
                    }
                }
                error?.let { item { Text(it, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error) } }
                val h = hits
                if (h != null) {
                    if (h.isEmpty()) item { Text("No matches.", Modifier.padding(Space.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(h) { hit ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                            headlineContent = { Text(hit.path + (hit.line?.let { ":$it" } ?: ""), fontFamily = Mono, maxLines = 1, overflow = TextOverflow.StartEllipsis) },
                            supportingContent = hit.text?.let { { Text(it, fontFamily = Mono, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
                            modifier = Modifier.clickable { open = hit.path },
                        )
                    }
                } else {
                    if (nodes == null && error == null) item { Text("Loading…", Modifier.padding(Space.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    // Like an editor's explorer: folders first, ignored ones (node_modules, build) last, compact rows.
                    val sorted = nodes.orEmpty().sortedWith(compareBy({ it.ignored }, { it.type != "directory" }, { it.name.lowercase() }))
                    items(sorted, key = { it.path }) { n ->
                        val dirNode = n.type == "directory"
                        val change = changes[n.path] ?: if (dirNode) changes.values.firstOrNull { it.path.startsWith(n.path + "/") } else null
                        val cs = MaterialTheme.colorScheme
                        Row(
                            Modifier.fillMaxWidth().clickable { if (dirNode) path = n.path else open = n.path }.padding(horizontal = Space.m, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(rememberVectorPainter(if (dirNode) Lucide.Folder else Lucide.File), null, Modifier.size(18.dp),
                                tint = if (n.ignored) cs.outline else if (dirNode) cs.primary else cs.onSurfaceVariant)
                            Text(n.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (n.ignored) cs.outline else cs.onSurface)
                            change?.let { ChangeMark(it, dirNode) }
                            if (dirNode) Icon(rememberVectorPainter(Lucide.ChevronRight), null, Modifier.size(16.dp), tint = cs.outline)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeMark(c: FileStatus, dir: Boolean) {
    val (mark, color) = when (c.status) {
        "added" -> "A" to MaterialTheme.colorScheme.primary
        "deleted" -> "D" to MaterialTheme.colorScheme.error
        else -> "M" to MaterialTheme.colorScheme.tertiary
    }
    Text(if (dir) "•" else mark, fontFamily = Mono, color = color, style = MaterialTheme.typography.labelLarge)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileViewer(client: dev.pocketcode.app.BridgeClient, dir: String?, path: String, change: FileStatus?, onBack: () -> Unit) {
    var file by remember { mutableStateOf<FileContent?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiff by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // Text and Markdown come as text; images, PDFs, video, audio and other binaries as their own bytes, into the cache.
    var kind by remember(path) { mutableStateOf(kindOf(path)) }
    var local by remember(path) { mutableStateOf<java.io.File?>(null) }
    var preview by remember(path) { mutableStateOf(true) }
    suspend fun fetchRaw() {
        val f = viewerFile(context, path)
        runCatching { client.download(path, dir, f); local = f }.onFailure { error = it.message ?: "Couldn't download the file" }
    }
    LaunchedEffect(path) {
        if (kind == FileKind.Text || kind == FileKind.Markdown) {
            runCatching { file = client.ocGet<FileContent>("file/content?path=${enc(path)}", dir) }.onFailure { error = it.message }
            // A file with an unknown extension that turns out to be binary: fetch it whole and offer to open it elsewhere.
            if (file?.type == "binary" || file?.content == "(binary file)") { kind = FileKind.Other; fetchRaw() }
        } else fetchRaw()
    }
    val lines = remember(file) { file?.content?.lines().orEmpty() }
    val diff = remember(file) { file?.diff?.takeIf { it.isNotBlank() }?.let(::parseDiff) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(path.substringAfterLast('/'), fontFamily = Mono, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                actions = {
                    if (kind == FileKind.Markdown && file != null && !showDiff) FilterChip(preview, { preview = !preview },
                        label = { Text(if (preview) "Preview" else "Source") }, modifier = Modifier.padding(end = Space.s))
                    local?.let { f -> IconButton(onClick = { openWith(context, f) }) { Icon(rememberVectorPainter(Lucide.ExternalLink), "Open with") } }
                    if (diff != null) FilterChip(showDiff, { showDiff = !showDiff },
                        label = { Text(change?.let { "+${it.added} −${it.removed}" } ?: "Changes") }, modifier = Modifier.padding(end = Space.s))
                },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                error != null -> Text(error!!, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error)
                local != null -> MediaView(kind, local!!)
                file == null -> Text(if (kind == FileKind.Text || kind == FileKind.Markdown) "Loading…" else "Downloading…", Modifier.padding(Space.m))
                showDiff && diff != null -> LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) { items(diff) { DiffRow(it) } }
                kind == FileKind.Markdown && preview -> SelectionContainer {
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.m)) {
                        com.mikepenz.markdown.m3.Markdown(file!!.content, components = copyableCode)
                    }
                }
                else -> SelectionContainer {
                    // ponytail: one Text per line in a lazy list; fine for source files, slow for multi-MB logs.
                    LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                        val width = lines.size.toString().length
                        itemsIndexed(lines) { i, l ->
                            Row {
                                Text((i + 1).toString().padStart(width), fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = Space.s, end = Space.m))
                                Text(l, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, softWrap = false, modifier = Modifier.padding(end = Space.m))
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class SearchMode(val label: String, val hint: String) {
    Names("File names", "Find a file by name"),
    Text("Text", "Search text in files"),
    Symbols("Symbols", "Find a function, class, …"),
}

/** `file:///C:/x/y.kt` inside [dir] `C:\\x` → `y.kt`; outside it, the full path. */
private fun relativeTo(dir: String?, uri: String): String {
    val abs = (runCatching { java.net.URI(uri).path }.getOrNull() ?: uri).replace('\\', '/').let { if (Regex("^/[A-Za-z]:").containsMatchIn(it)) it.drop(1) else it }
    val root = dir?.replace('\\', '/')?.trimEnd('/') ?: return abs
    return if (abs.startsWith("$root/", ignoreCase = true)) abs.substring(root.length + 1) else abs
}

/** A link's target as the viewer wants it: `src/a.kt:42`, `src/a.kt#L42`, `file:///D:/p/src/a.kt` → `src/a.kt`. */
internal fun linkedPath(dir: String?, link: String): String {
    val p = java.net.URLDecoder.decode(link.substringBefore('#').replace("+", "%2B"), Charsets.UTF_8).replace(Regex(":\\d+(:\\d+)?$"), "")
    if (p.startsWith("file:")) return relativeTo(dir, p)
    // A plain path: `D:/x` must not be read as a URI with scheme "D".
    val abs = p.replace('\\', '/').removePrefix("./")
    val root = dir?.replace('\\', '/')?.trimEnd('/') ?: return abs
    return if (abs.startsWith("$root/", ignoreCase = true)) abs.substring(root.length + 1) else abs
}

/** LSP SymbolKind numbers, the common ones. */
private fun symbolKind(k: Int?) = when (k) {
    5 -> "class"; 6 -> "method"; 8 -> "field"; 9 -> "constructor"; 10 -> "enum"; 11 -> "interface"
    12 -> "function"; 13 -> "variable"; 14 -> "constant"; 23 -> "struct"; 26 -> "type"; else -> ""
}

/** OpenCode on Windows says `android\\.gradle\\`; the app works in `android/.gradle`, which it accepts too. */
private fun String.slashes() = replace('\\', '/').trimEnd('/')
