package dev.pocketcode.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pocketcode.protocol.ApprovalRequested
import dev.pocketcode.protocol.Decision
import dev.pocketcode.protocol.Risk
import kotlinx.coroutines.launch

/**
 * FR-4.1–4.3: the full command, wrapped and scrollable, never cut off. Reads are one tap, writes and shell
 * commands ask again, destructive commands need a 1.2 s hold plus biometric/screen lock. Offline = no buttons.
 */
@Composable
fun ApprovalCard(a: ApprovalRequested, online: Boolean, bridgeName: String, onDecide: (String) -> Unit) {
    val auth = LocalAuth.current
    var confirm by remember { mutableStateOf<String?>(null) }
    val destructive = a.risk == Risk.DESTRUCTIVE
    val (container, onContainer) = if (destructive) {
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface
    }

    Card(colors = CardDefaults.cardColors(containerColor = container, contentColor = onContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(riskLabel(a.risk).uppercase(), style = MaterialTheme.typography.labelMedium, color = if (destructive) onContainer else MaterialTheme.colorScheme.primary)
            Text(a.title, style = MaterialTheme.typography.titleMedium)
            // An edit: its change, red and green, before it's allowed.
            if (a.patch != null) Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.small) {
                val lines = remember(a.patch) { dev.pocketcode.app.parseDiff(a.patch!!) }
                Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                    Text(a.detail, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Space.m, vertical = 4.dp))
                    lines.forEach { DiffRow(it) }
                }
            } else Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.small) {
                SelectionContainer {
                    Text(
                        a.detail,
                        fontFamily = Mono,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(Space.s),
                    )
                }
            }
            if (!online) {
                Text("The link to $bridgeName is down. Decisions are paused until it reconnects.", style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                TextButton(enabled = online, onClick = { onDecide(Decision.REJECT) }) { Text("Deny") }
                // Only when Claude offers it: otherwise the bridge would quietly allow just once.
                if (!destructive && Decision.ALWAYS in a.options) {
                    OutlinedButton(enabled = online, onClick = { if (a.risk == Risk.READ) onDecide(Decision.ALWAYS) else confirm = Decision.ALWAYS }) { Text("Always allow") }
                }
                when (a.risk) {
                    Risk.READ -> Button(enabled = online, onClick = { onDecide(Decision.ONCE) }) { Text("Allow") }
                    Risk.WRITE, Risk.SHELL -> Button(enabled = online, onClick = { confirm = Decision.ONCE }) { Text("Allow once") }
                    Risk.DESTRUCTIVE -> HoldToConfirm("Hold to allow", online) { auth.confirm(a.detail.take(120)) { onDecide(Decision.ONCE) } }
                }
            }
        }
    }

    confirm?.let { decision ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (decision == Decision.ALWAYS) "Always allow this on $bridgeName?" else "Allow this on $bridgeName?") },
            text = { SelectionContainer { Text(a.detail, fontFamily = Mono, modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { confirm = null; onDecide(decision) }) { Text("Allow") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

fun riskLabel(r: Risk) = when (r) {
    Risk.READ -> "Reads files"
    Risk.WRITE -> "Changes files"
    Risk.SHELL -> "Runs a command"
    Risk.DESTRUCTIVE -> "Destructive command"
}

@Composable
private fun HoldToConfirm(label: String, enabled: Boolean, onConfirmed: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val color = if (enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Surface(
        color = color,
        contentColor = MaterialTheme.colorScheme.onError,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics {
                role = Role.Button
                // TalkBack can't hold; the screen-lock check still guards it.
                if (enabled) onClick(label = "Allow after screen lock check") { onConfirmed(); true }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    val job = scope.launch {
                        progress.animateTo(1f, tween(1_200))
                        onConfirmed()
                    }
                    tryAwaitRelease()
                    if (progress.value < 1f) job.cancel()
                    scope.launch { progress.animateTo(0f, tween(200)) }
                })
            },
    ) {
        val fill = MaterialTheme.colorScheme.onError.copy(alpha = 0.25f)
        Box(Modifier.drawBehind { drawRect(fill, size = size.copy(width = size.width * progress.value)) }, contentAlignment = Alignment.CenterStart) {
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = 14.dp))
        }
    }
}
