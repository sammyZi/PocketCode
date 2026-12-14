package dev.pocketcode.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Circle
import com.composables.icons.lucide.CircleCheck
import com.composables.icons.lucide.CircleDot
import com.composables.icons.lucide.CircleStop
import com.composables.icons.lucide.CircleX
import dev.pocketcode.app.BgTask
import dev.pocketcode.app.OcCommand
import dev.pocketcode.app.OcSession
import dev.pocketcode.app.Question
import dev.pocketcode.app.Todo

/** The agent's `question` tool: pick options (one or several) or type an answer, per question. [onAnswer] null = dismiss. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuestionCard(q: Question, online: Boolean, onAnswer: (List<List<String>>?) -> Unit) {
    val picked = remember(q.id) { q.questions.map { mutableStateListOf<String>() } }
    val typed = remember(q.id) { q.questions.map { mutableStateOf("") } }
    val quick = q.questions.size == 1 && q.questions[0].let { !it.multiple && !it.custom && it.options.isNotEmpty() }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            q.questions.forEachIndexed { i, info ->
                if (info.header.isNotBlank()) Text(info.header.uppercase(), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                // A plan is markdown and can be long: formatted, in its own scrolling box, so the composer stays in view.
                if (info.plan || info.question.length > 200) androidx.compose.material3.Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
                ) {
                    com.mikepenz.markdown.m3.Markdown(info.question, modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(Space.m))
                } else Text(info.question, style = MaterialTheme.typography.titleMedium)
                // One question, one choice, nothing to type: each option answers on its own tap.
                if (quick) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    info.options.forEachIndexed { n, o ->
                        val label = @Composable { Column(Modifier.padding(vertical = 2.dp)) {
                            Text(o.label)
                            if (o.description.isNotBlank()) Text(o.description, style = MaterialTheme.typography.bodySmall)
                        } }
                        if (n == 0) Button(enabled = online, onClick = { onAnswer(listOf(listOf(o.label))) }, modifier = Modifier.fillMaxWidth()) { label() }
                        else androidx.compose.material3.OutlinedButton(enabled = online, onClick = { onAnswer(listOf(listOf(o.label))) }, modifier = Modifier.fillMaxWidth()) { label() }
                    }
                } else FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    info.options.forEach { o ->
                        val on = o.label in picked[i]
                        FilterChip(
                            selected = on,
                            onClick = {
                                if (!info.multiple) picked[i].clear()
                                if (on) picked[i].remove(o.label) else picked[i].add(o.label)
                            },
                            label = { Text(o.label) },
                        )
                    }
                }
                if (!quick) info.options.firstOrNull { it.label in picked[i] && it.description.isNotBlank() }?.let {
                    Text(it.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (info.custom) {
                    OutlinedTextField(typed[i].value, { typed[i].value = it }, placeholder = { Text("Or type an answer") }, modifier = Modifier.fillMaxWidth(), singleLine = false, maxLines = 4)
                }
            }
            val answers = q.questions.indices.map { i -> picked[i].toList() + listOfNotNull(typed[i].value.trim().ifBlank { null }) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End)) {
                TextButton(enabled = online, onClick = { onAnswer(null) }) { Text(if (q.questions.any { it.plan }) "Keep planning" else "Dismiss") }
                if (!quick) Button(enabled = online && answers.all { it.isNotEmpty() }, onClick = { onAnswer(answers) }) { Text("Answer") }
            }
        }
    }
}

/** Shown above the composer while typing `/name`, like the TUI's command palette. */
@Composable
fun CommandPalette(matches: List<OcCommand>, onPick: (OcCommand) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = Space.xs)) {
        matches.forEach { c ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = Space.m, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("/${c.name}", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text(c.description.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                c.source?.takeIf { it != "command" }?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskSheet(tasks: List<BgTask>, onStop: (BgTask) -> Unit, onDismiss: () -> Unit) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Text("Background tasks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    if (tasks.isEmpty()) Text("Nothing is running in the background in this session.", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.padding(bottom = Space.l)) {
        items(tasks.sortedBy { it.state != "running" }, key = { it.id }) { t ->
            val running = t.state == "running"
            ListItem(
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                leadingContent = {
                    if (running) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(rememberVectorPainter(when (t.state) {
                        "completed" -> Lucide.CircleCheck
                        "failed" -> Lucide.CircleX
                        else -> Lucide.CircleStop
                    }), null, tint = if (t.state == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                },
                headlineContent = { Text(t.description ?: t.name ?: "Task", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                supportingContent = {
                    val what = listOfNotNull(t.taskType?.replace('_', ' '), t.state.takeUnless { running }, t.summary ?: t.lastToolName?.let { "last: $it" })
                    if (what.isNotEmpty()) Text(what.joinToString(" · "), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                },
                trailingContent = { if (running && t.canStop) androidx.compose.material3.TextButton(onClick = { onStop(t) }) { Text("Stop") } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoSheet(todos: List<Todo>, onDismiss: () -> Unit) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Text("To-dos", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    if (todos.isEmpty()) Text("The agent hasn't made a to-do list in this session.", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.padding(bottom = Space.l)) {
        items(todos) { t ->
            val done = t.status == "completed" || t.status == "cancelled"
            ListItem(
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                leadingContent = {
                    Icon(
                        rememberVectorPainter(
                            when (t.status) {
                                "completed" -> Lucide.CircleCheck
                                "in_progress" -> Lucide.CircleDot
                                "cancelled" -> Lucide.CircleX
                                else -> Lucide.Circle
                            },
                        ),
                        t.status, Modifier.size(20.dp),
                        tint = if (t.status == "in_progress") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                headlineContent = { Text(t.content, textDecoration = if (done) TextDecoration.LineThrough else null, color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface) },
                trailingContent = t.priority.takeIf { it == "high" }?.let { { Text("high", fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildrenSheet(children: List<OcSession>?, onDismiss: () -> Unit, onOpen: (String) -> Unit) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Text("Sub-agents", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.l, vertical = Space.s))
    when {
        children == null -> Text("Loading…", Modifier.padding(Space.l))
        children.isEmpty() -> Text("This session hasn't started any sub-agents.", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyColumn(Modifier.padding(bottom = Space.l)) {
        items(children.orEmpty(), key = { it.id }) { s ->
            ListItem(
                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                headlineContent = { Text(s.title.ifBlank { s.id }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                trailingContent = { Icon(rememberVectorPainter(Lucide.ChevronRight), null) },
                modifier = Modifier.clickable { onOpen(s.id) },
            )
        }
    }
}
