package dev.pocketcode.app.ui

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
import androidx.compose.ui.res.painterResource
import com.composables.icons.lucide.R as Lucide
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffScreen(serverId: String, sessionId: String, onBack: () -> Unit) {
    val client = LocalContext.current.app.clients.collectAsState().value[serverId] ?: return onBack()
    val diff = client.chats.collectAsState().value[sessionId]?.diff.orEmpty()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Changed files") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Lucide.drawable.lucide_ic_arrow_left), "Back") } },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            if (diff.isEmpty()) {
                Text("The agent hasn't changed any files in this session.", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.widthIn(max = Space.maxContent).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                items(diff, key = { it.path }) { FileCard(it, expandedByDefault = diff.size == 1) }
            }
        }
    }
}

@Composable
private fun FileCard(f: FileDiff, expandedByDefault: Boolean) {
    var open by rememberSaveable(f.path) { mutableStateOf(expandedByDefault) }
    val lines = remember(f.diff) { parseDiff(f.diff) }
    OutlinedCard(Modifier.padding(horizontal = Space.s).fillMaxWidth()) {
        Row(Modifier.clickable { open = !open }.padding(Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(f.path, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f))
            Text("+${f.additions}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            Text("−${f.deletions}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(if (open) Lucide.drawable.lucide_ic_chevron_up else Lucide.drawable.lucide_ic_chevron_down), if (open) "Collapse" else "Expand")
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
private fun DiffRow(l: DiffLine) {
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
