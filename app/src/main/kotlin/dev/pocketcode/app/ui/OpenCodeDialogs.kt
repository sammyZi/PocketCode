package dev.pocketcode.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import dev.pocketcode.app.BridgeClient
import io.ktor.http.HttpMethod
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** A string field of a JSON object, or null. Numbers and booleans come back as their text. */
internal fun JsonElement?.str(key: String): String? =
    ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content

@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onOk: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = onOk) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

@Composable
internal fun PromptDialog(title: String, label: String, confirm: String, initial: String = "", mono: Boolean = false, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it }, label = { Text(label) },
                textStyle = if (mono) TextStyle(fontFamily = Mono) else MaterialTheme.typography.bodyLarge,
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
            )
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Opens a sign-in page on the phone, or (for redirects to OpenCode's localhost callback) on the computer. */
@Composable
private fun SignInLinks(client: BridgeClient, url: String, onError: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SelectionContainer { Text(url, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 3) }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) { Text("Open here") }
        OutlinedButton(onClick = { scope.launch { runCatching { client.openOnComputer(url) }.onFailure { onError(it.message ?: "Couldn't open it") } } }) { Text("Open on computer") }
    }
}

/**
 * Connects a provider the way OpenCode's `auth login` does: pick a method; an API key is stored as is,
 * OAuth asks its prompts, then either takes a pasted code or waits for the browser to finish.
 */
@Composable
internal fun ProviderDialog(client: BridgeClient, dir: String?, id: String, name: String, onDismiss: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var methods by remember { mutableStateOf<List<JsonObject>?>(null) }
    var chosen by remember { mutableStateOf<Int?>(null) }
    val inputs = remember { mutableStateMapOf<String, String>() }
    var key by remember { mutableStateOf("") }
    var started by remember { mutableStateOf<JsonObject?>(null) } // {url, method: auto|code, instructions}
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val all = runCatching { client.oc("provider/auth", directory = dir).jsonObject[id]?.jsonArray?.map { it.jsonObject } }.getOrNull()
        // No plugin methods: an API key is all OpenCode takes for this provider.
        methods = all?.takeIf { it.isNotEmpty() } ?: listOf(buildJsonObject { put("type", "api"); put("label", "API key") })
        if (methods!!.size == 1) chosen = 0
    }
    fun run(block: suspend () -> Unit) = scope.launch {
        busy = true; error = null
        runCatching { block() }.onFailure { error = it.message ?: "Failed" }
        busy = false
    }
    val method = chosen?.let { methods?.getOrNull(it) }
    val prompts = method?.get("prompts")?.jsonArray.orEmpty().map { it.jsonObject }.filter { p ->
        val w = p["when"] as? JsonObject ?: return@filter true
        val v = inputs[w.str("key")].orEmpty()
        if (w.str("op") == "neq") v != w.str("value") else v == w.str("value")
    }
    // "auto" sign-ins finish on their own: OpenCode holds the callback open until the browser is done.
    LaunchedEffect(started) {
        val s = started ?: return@LaunchedEffect
        if (s.str("method") == "auto") run {
            val ok = client.oc("provider/$id/oauth/callback", HttpMethod.Post, buildJsonObject { put("method", chosen!!) }, dir, waitMs = 10 * 60_000L)
            check(ok.toString() == "true") { "Sign-in didn't complete." }
            onDone()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect $name") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                val s = started
                when {
                    methods == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    method == null -> methods!!.forEachIndexed { i, m ->
                        OutlinedButton(onClick = { chosen = i }, Modifier.fillMaxWidth()) { Text(m.str("label") ?: m.str("type").orEmpty()) }
                    }
                    method.str("type") == "api" -> OutlinedTextField(key, { key = it.trim() }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        label = { Text("API key") }, modifier = Modifier.fillMaxWidth())
                    s == null -> prompts.forEach { p ->
                        val k = p.str("key").orEmpty()
                        Text(p.str("message").orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        if (p.str("type") == "select") {
                            p["options"]?.jsonArray.orEmpty().map { it.jsonObject }.forEach { o ->
                                FilterChip(inputs[k] == o.str("value"), { inputs[k] = o.str("value").orEmpty() }, label = { Text(o.str("label").orEmpty()) })
                            }
                        } else {
                            OutlinedTextField(inputs[k].orEmpty(), { inputs[k] = it }, singleLine = true, placeholder = { p.str("placeholder")?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    else -> {
                        s.str("instructions")?.takeIf { it.isNotBlank() }?.let { SelectionContainer { Text(it) } }
                        SignInLinks(client, s.str("url").orEmpty()) { error = it }
                        if (s.str("method") == "code") {
                            OutlinedTextField(code, { code = it.trim() }, singleLine = true, label = { Text("Code from the sign-in page") }, modifier = Modifier.fillMaxWidth())
                        } else {
                            Text("Waiting for you to finish signing in…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val s = started
            when {
                method == null -> {}
                method.str("type") == "api" -> TextButton(enabled = key.isNotEmpty() && !busy, onClick = {
                    run { client.oc("auth/$id", HttpMethod.Put, buildJsonObject { put("type", "api"); put("key", key) }, dir); onDone() }
                }) { Text("Save on computer") }
                s == null -> TextButton(enabled = !busy && prompts.all { !inputs[it.str("key")].isNullOrBlank() }, onClick = {
                    run {
                        started = client.oc("provider/$id/oauth/authorize", HttpMethod.Post, buildJsonObject {
                            put("method", chosen!!)
                            putJsonObject("inputs") { prompts.forEach { p -> p.str("key")?.let { k -> put(k, inputs[k].orEmpty()) } } }
                        }, dir).jsonObject
                    }
                }) { Text("Continue") }
                s.str("method") == "code" -> TextButton(enabled = code.isNotEmpty() && !busy, onClick = {
                    run {
                        val ok = client.oc("provider/$id/oauth/callback", HttpMethod.Post, buildJsonObject { put("method", chosen!!); put("code", code) }, dir, waitMs = 60_000L)
                        check(ok.toString() == "true") { "That code wasn't accepted." }
                        onDone()
                    }
                }) { Text("Finish") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Adds an MCP server for this OpenCode session (saved by OpenCode only if you also put it in the config). */
@Composable
internal fun AddMcpDialog(onDismiss: () -> Unit, onAdd: (String, JsonObject) -> Unit) {
    var name by remember { mutableStateOf("") }
    var remote by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add MCP server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                OutlinedTextField(name, { name = it.trim() }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    FilterChip(!remote, { remote = false }, label = { Text("Local command") })
                    FilterChip(remote, { remote = true }, label = { Text("Remote URL") })
                }
                OutlinedTextField(
                    target, { target = it }, singleLine = true,
                    label = { Text(if (remote) "https://…/mcp" else "npx -y @some/mcp-server") },
                    textStyle = TextStyle(fontFamily = Mono),
                    keyboardOptions = KeyboardOptions(keyboardType = if (remote) KeyboardType.Uri else KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotEmpty() && target.isNotBlank(), onClick = {
                onAdd(name, buildJsonObject {
                    put("type", if (remote) "remote" else "local")
                    if (remote) put("url", target.trim())
                    else putJsonArray("command") { target.trim().split(Regex("\\s+")).forEach { add(JsonPrimitive(it)) } }
                })
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * MCP OAuth: OpenCode makes the sign-in link and listens for its redirect on the computer, so opening it there
 * finishes by itself. Opened on the phone, the redirect fails; paste the `code` from that page's address instead.
 */
@Composable
internal fun McpAuthDialog(client: BridgeClient, dir: String?, name: String, onDismiss: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { url = client.oc("mcp/$name/auth", HttpMethod.Post, directory = dir).str("authorizationUrl") }.onFailure { error = it.message }
        while (true) { // done when the server shows up as connected
            delay(2000)
            val st = runCatching { client.oc("mcp", directory = dir).jsonObject[name].str("status") }.getOrNull()
            if (st == "connected") return@LaunchedEffect onDone()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign in to $name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                val u = url
                if (u != null) SignInLinks(client, u) { e -> error = e } else if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedTextField(code, { code = it.trim() }, singleLine = true, label = { Text("Code (only if opened on the phone)") }, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = code.isNotEmpty(), onClick = {
                scope.launch {
                    runCatching {
                        val st = client.oc("mcp/$name/auth/callback", HttpMethod.Post, buildJsonObject { put("code", code) }, dir, waitMs = 60_000L)
                        check(st.str("status") == "connected") { st.str("error") ?: "Not connected: ${st.str("status")}" }
                        onDone()
                    }.onFailure { error = it.message }
                }
            }) { Text("Finish") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Edits OpenCode's config files as text: the project's opencode.json(c) and the global ones. OpenCode reads
 * them when a project starts, so a save offers to reload. `.json` files are checked before saving.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfigEditor(client: BridgeClient, dir: String?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var current by remember { mutableStateOf(0) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { client.configFiles(dir) }.onSuccess { files = it; text = it.firstOrNull().str("text").orEmpty() }.onFailure { error = it.message }
    }
    val file = files.getOrNull(current)
    val global = file.str("global") == "true"
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Config") },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(rememberVectorPainter(Lucide.X), "Close") } },
                    actions = {
                        TextButton(enabled = file != null, onClick = {
                            val path = file.str("path")!!
                            if (path.endsWith(".json") && text.isNotBlank()) {
                                runCatching { Json.parseToJsonElement(text) as? JsonObject ?: error("The config must be one JSON object { … }") }
                                    .onFailure { error = "Not valid JSON: ${it.message}"; return@TextButton }
                            }
                            scope.launch {
                                runCatching { client.saveConfigFile(dir, path, text) }
                                    .onSuccess { error = null; saved = true; files = files.toMutableList().also { it[current] = JsonObject(file!! + ("text" to JsonPrimitive(text))) } }
                                    .onFailure { error = it.message }
                            }
                        }) { Text("Save") }
                    },
                )
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    files.forEachIndexed { i, f ->
                        val name = f.str("path").orEmpty().replace('\\', '/').split('/').takeLast(if ("/.opencode/" in f.str("path").orEmpty().replace('\\', '/')) 2 else 1).joinToString("/")
                        FilterChip(i == current, { current = i; text = f.str("text").orEmpty(); saved = false; error = null },
                            label = { Text((if (f.str("global") == "true") "Global · " else "Project · ") + name) })
                    }
                }
                file.str("path")?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (saved) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Saved. OpenCode reads it when ${if (global) "projects reload" else "this project reloads"}; running sessions stop.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { client.oc(if (global) "global/dispose" else "instance/dispose", HttpMethod.Post, directory = dir) }
                                .onSuccess { saved = false; error = null }.onFailure { error = it.message }
                        }
                    }) { Text("Reload now") }
                }
                OutlinedTextField(
                    text, { text = it; saved = false },
                    placeholder = { Text("{\n  \"\$schema\": \"https://opencode.ai/config.json\"\n}", fontFamily = Mono) },
                    textStyle = TextStyle(fontFamily = Mono, fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

/** Drives an OpenCode TUI attached to this server: type into its prompt, send it, or pop a toast. */
@Composable
internal fun TuiDialog(client: BridgeClient, dir: String?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    fun go(vararg steps: Pair<String, JsonObject?>) = scope.launch {
        runCatching { steps.forEach { (r, b) -> client.oc("tui/$r", HttpMethod.Post, b, dir) } }
            .onSuccess { note = "Sent."; text = "" }.onFailure { note = it.message }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("OpenCode TUI") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text("Works when the OpenCode TUI on the computer is attached to this server.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(text, { text = it }, label = { Text("Text") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    OutlinedButton(enabled = text.isNotBlank(), onClick = { go("show-toast" to buildJsonObject { put("message", text); put("variant", "info") }) }) { Text("Toast") }
                    OutlinedButton(enabled = text.isNotBlank(), onClick = { go("append-prompt" to buildJsonObject { put("text", text) }) }) { Text("Type") }
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { go("append-prompt" to buildJsonObject { put("text", text) }, "submit-prompt" to null) }) { Text("Type and send") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
