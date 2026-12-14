package dev.pocketcode.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowUp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Square
import dev.pocketcode.app.ChatState
import dev.pocketcode.app.reduce
import dev.pocketcode.app.sharedHttp
import dev.pocketcode.protocol.Event
import dev.pocketcode.protocol.ProtocolJson
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** A share link from someone's PocketCode window: https://<host>/s/<token>. */
private val shareLink = Regex("""https://[A-Za-z0-9.-]+(:\d+)?/s/[A-Za-z0-9_-]{20,}""")

/** The window's QR (pocketcode://share?u=<link>) or the copied link itself; null for anything else. */
fun parseShareLink(text: String?): String? {
    val t = text?.trim() ?: return null
    val u = runCatching { android.net.Uri.parse(t) }.getOrNull() ?: return null
    val link = if (u.scheme == "pocketcode" && u.host == "share") u.getQueryParameter("u") else t
    return link?.takeIf { shareLink.matches(it) }
}

private fun JsonObject.s(k: String) = this[k]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

/**
 * Someone else's session, shared from their computer: watched live in the app, with the same chat as your own
 * sessions. A link that can help also gets a message box, Stop, and Allow once / Reject on commands.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedScreen(url: String, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var joined by rememberSaveable { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    var ended by remember { mutableStateOf<String?>(null) }
    var live by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("Shared session") }
    var control by remember { mutableStateOf(false) }
    var expiresAt by remember { mutableLongStateOf(0L) }
    var chat by remember { mutableStateOf(ChatState()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val outbox = remember { Channel<String>(Channel.UNLIMITED) }
    val host = remember(url) { runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty() }

    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    LaunchedEffect(joined) {
        if (!joined) return@LaunchedEffect
        // Reconnects on its own after a dropped connection; stops when the share ends or turns us away.
        while (joined && ended == null) {
            runCatching {
                sharedHttp.webSocket(url.replaceFirst("https://", "wss://") + "/ws") {
                    send(Frame.Text(buildJsonObject { put("name", name.trim().ifEmpty { "Guest" }); put("pin", pin) }.toString()))
                    val sender = launch { for (m in outbox) send(Frame.Text(m)) }
                    try {
                        for (f in incoming) {
                            val o = (f as? Frame.Text)?.readText()?.let { runCatching { ProtocolJson.parseToJsonElement(it).jsonObject }.getOrNull() } ?: continue
                            when (o.s("t")) {
                                "hello" -> {
                                    title = o.s("title") ?: title; control = o.s("control") == "true"
                                    expiresAt = o["expiresAt"]?.jsonPrimitive?.long ?: 0L
                                    chat = ChatState(); live = true; problem = null
                                }
                                "event" -> runCatching { ProtocolJson.decodeFromJsonElement(Event.serializer(), o["e"]!!) }.getOrNull()?.let { chat = chat.reduce(it) }
                                "expires" -> expiresAt = o["expiresAt"]?.jsonPrimitive?.long ?: expiresAt
                                "denied" -> { refused = o.s("reason"); joined = false }
                                "end" -> ended = o.s("reason") ?: "The share ended"
                                "error" -> problem = o.s("message")
                            }
                        }
                    } finally { sender.cancel() }
                }
            }.onFailure { if (joined && ended == null) problem = "Can't reach the shared session. Trying again…" }
            live = false
            if (joined && ended == null) delay(3_000)
        }
    }
    fun say(o: JsonObject) { outbox.trySend(o.toString()) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(rememberVectorPainter(Lucide.ArrowLeft), "Back") } },
                title = {
                    Column {
                        Text(if (joined) title else "Join a shared session", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (joined && ended == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                            Surface(Modifier.size(7.dp), shape = CircleShape, color = if (live) DiffGreen else MaterialTheme.colorScheme.outline) {}
                            val left = (expiresAt - now).coerceAtLeast(0) / 1000
                            Text(
                                (if (control) "Can help" else "Watch only") + (if (expiresAt > 0) "  ·  ${left / 60}:${"%02d".format(left % 60)} left" else ""),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        when {
            ended != null -> Box(Modifier.fillMaxSize().padding(padding).padding(Space.l), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    Text("This shared session has ended", style = MaterialTheme.typography.titleMedium)
                    Text(ended!!, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    FilledTonalButton(onClick = onBack) { Text("Close") }
                }
            }
            !joined -> Column(
                Modifier.fillMaxSize().padding(padding).padding(Space.l).imePadding().widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                Text("Someone shared a live coding session with you from $host.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    pin, { v -> pin = v.filter(Char::isDigit).take(8) }, label = { Text("PIN, if you were given one") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
                )
                refused?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                Button(onClick = { refused = null; joined = true }, modifier = Modifier.fillMaxWidth()) { Text("Join") }
                Text("They see your name. Whatever the session shows, including any secrets in it, is visible to you while it's shared.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                Messages(
                    chat, loaded = live || chat.items.isNotEmpty(), loadError = null, onRetry = {}, modifier = Modifier.weight(1f).fillMaxWidth(),
                    padding = PaddingValues(horizontal = Space.s, vertical = Space.s), onDiff = {}, onOpenFile = {}, onHold = {},
                )
                problem?.let { Text(it, Modifier.padding(horizontal = Space.l, vertical = Space.xs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (control) {
                    chat.approvals.forEach { a ->
                        Card(Modifier.fillMaxWidth().padding(horizontal = Space.s, vertical = Space.xs), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                                Text(a.title, style = MaterialTheme.typography.titleSmall)
                                Text(a.detail, style = MaterialTheme.typography.bodySmall, fontFamily = Mono, maxLines = 6, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                                    Button(onClick = { say(buildJsonObject { put("t", "approve"); put("id", a.approvalId); put("decision", "once") }) }) { Text("Allow once") }
                                    OutlinedButton(onClick = { say(buildJsonObject { put("t", "approve"); put("id", a.approvalId); put("decision", "reject") }) }) { Text("Reject") }
                                }
                            }
                        }
                    }
                    var text by rememberSaveable { mutableStateOf("") }
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(Space.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        OutlinedTextField(text, { text = it }, placeholder = { Text("Message the agent") }, maxLines = 5, modifier = Modifier.weight(1f))
                        if (chat.busy) FilledIconButton(onClick = { say(buildJsonObject { put("t", "stop") }) }) { Icon(rememberVectorPainter(Lucide.Square), "Stop") }
                        else FilledIconButton(enabled = text.isNotBlank() && live, onClick = { say(buildJsonObject { put("t", "prompt"); put("text", text) }); text = "" }) {
                            Icon(rememberVectorPainter(Lucide.ArrowUp), "Send")
                        }
                    }
                } else Text(
                    "Watching live. Only the person who shared it can change anything.",
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(Space.m), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
        }
    }
}
