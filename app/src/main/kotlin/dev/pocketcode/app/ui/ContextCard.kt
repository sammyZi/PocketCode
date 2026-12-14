package dev.pocketcode.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight

/** Claude Code's `/context` reply, read into its parts: totals, the categories, and the lists under them. */
internal data class ContextReport(
    val model: String?,
    val used: String?, val size: String?, val percent: Int?,
    val categories: List<Row3>,
    val sections: List<Pair<String, List<Row3>>>,
)
/** A table row: what it is, a detail column (where it comes from), and its tokens. */
internal data class Row3(val name: String, val detail: String, val tokens: String, val percent: Float? = null)

/** "10.3k" → 10300; "1m" → 1000000. */
internal fun tokenCount(s: String): Double {
    val t = s.trim().lowercase().removePrefix("~").replace(",", "")
    val n = t.trimEnd('k', 'm').toDoubleOrNull() ?: return 0.0
    return n * when { t.endsWith("k") -> 1e3; t.endsWith("m") -> 1e6; else -> 1.0 }
}

/** Null when [text] isn't a `/context` report, so it shows as ordinary text. */
internal fun parseContext(text: String): ContextReport? {
    if (!text.trimStart().startsWith("## Context Usage")) return null
    var model: String? = null; var used: String? = null; var size: String? = null; var pct: Int? = null
    val sections = mutableListOf<Pair<String, MutableList<Row3>>>()
    var heading = ""
    for (raw in text.lines()) {
        val l = raw.trim().removeSuffix("  ")
        when {
            l.startsWith("**Model:**") -> model = l.removePrefix("**Model:**").trim()
            l.startsWith("**Tokens:**") -> Regex("""([\d.,]+[km]?)\s*/\s*([\d.,]+[km]?)\s*\((\d+)%\)""", RegexOption.IGNORE_CASE)
                .find(l)?.destructured?.let { (a, b, c) -> used = a; size = b; pct = c.toIntOrNull() }
            l.startsWith("### ") -> { heading = l.removePrefix("### ").trim(); sections += heading to mutableListOf() }
            l.startsWith("|") && sections.isNotEmpty() -> {
                val cols = l.trim('|').split("|").map { it.trim() }
                if (cols.all { c -> c.all { it == '-' || it == ':' } }) continue // the |---|---| line
                val list = sections.last().second
                if (list.isEmpty() && cols.lastOrNull()?.let { tokenCount(it) == 0.0 && it.toFloatOrNull() == null && !it.endsWith("%") } == true &&
                    cols.firstOrNull()?.firstOrNull()?.isUpperCase() == true && cols.any { it.equals("Tokens", true) }) continue // the header line
                val pctCol = cols.lastOrNull { it.endsWith("%") }?.removeSuffix("%")?.toFloatOrNull()
                val tokenCol = cols.drop(1).firstOrNull { tokenCount(it) > 0 || it == "0" } ?: cols.last()
                list += Row3(cols.first(), cols.drop(1).filter { it != tokenCol && !it.endsWith("%") }.joinToString(" · "), tokenCol, pctCol)
            }
        }
    }
    val cats = sections.firstOrNull { it.first.contains("usage", true) || it.first.contains("categor", true) }?.second ?: return null
    if (cats.isEmpty()) return null
    return ContextReport(model, used, size, pct, cats, sections.filter { it.second !== cats && it.second.isNotEmpty() })
}

private val palette = listOf(
    Color(0xFF6C8EF5), Color(0xFFE8833A), Color(0xFF2BB39A), Color(0xFFB07CE8), Color(0xFFE25C7A),
    Color(0xFFD9B44A), Color(0xFF5BB5E0), Color(0xFF9CB86A), Color(0xFFA08A78),
)

/** Free space is the empty part of the bar, the auto-compact buffer its hatched end: neither gets a colour. */
private fun isFree(name: String) = name.contains("free", true)
private fun isBuffer(name: String) = name.contains("buffer", true) || name.contains("compact", true)

/** The `/context` reply as a card, like Claude Desktop's context panel. */
@Composable
internal fun ContextCard(r: ContextReport, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val shown = r.categories.filterNot { isFree(it.name) }
    val color = shown.filterNot { isBuffer(it.name) }.mapIndexed { i, c -> c.name to palette[i % palette.size] }.toMap()
    fun share(c: Row3) = (c.percent ?: 0f) / 100f
    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("Context", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                r.model?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                val p = r.percent ?: 0
                Text("$p% used", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium,
                    color = when { p >= 85 -> cs.error; p >= 60 -> PlanYellow; else -> cs.onSurface })
                if (r.used != null && r.size != null) Text("${r.used} of ${r.size} tokens", style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp))
            }
            // One bar, one segment per category; the rest of the track is free space.
            Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(cs.surfaceContainerHighest)) {
                shown.forEach { c ->
                    val f = share(c)
                    if (f > 0.002f) Box(
                        Modifier.weight(f).fillMaxHeight().then(
                            if (isBuffer(c.name)) Modifier.border(1.dp, cs.outline) else Modifier.background(color[c.name] ?: cs.outline),
                        ),
                    )
                }
                val free = 1f - shown.sumOf { share(it).toDouble() }.toFloat()
                if (free > 0.002f) Spacer(Modifier.weight(free))
            }
            Column(Modifier.padding(top = 4.dp)) {
                r.categories.forEach { c ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).then(
                                when {
                                    isFree(c.name) -> Modifier.background(cs.surfaceContainerHighest)
                                    isBuffer(c.name) -> Modifier.border(1.dp, cs.outline, RoundedCornerShape(3.dp))
                                    else -> Modifier.background(color[c.name] ?: cs.outline)
                                },
                            ),
                        )
                        Text(c.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = Space.s).weight(1f))
                        Text(c.tokens, style = MaterialTheme.typography.bodyMedium, fontFamily = Mono, color = cs.onSurfaceVariant)
                        Text(c.percent?.let { "%.1f%%".format(it) }.orEmpty(), style = MaterialTheme.typography.bodyMedium, fontFamily = Mono,
                            color = cs.onSurfaceVariant, modifier = Modifier.width(56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
            r.sections.forEach { (title, rows) -> ContextSection(title, rows) }
        }
    }
}

/** Memory files, skills, MCP tools…: folded, with a count and their total, opened on a tap. */
@Composable
private fun ContextSection(title: String, rows: List<Row3>) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.animateContentSize()) {
        HorizontalDivider(color = cs.outlineVariant)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text("  ${rows.size}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            val total = rows.sumOf { tokenCount(it.tokens) }
            if (total > 0) Text(if (total >= 1000) "%.1fk".format(total / 1000) else "${total.toInt()}", style = MaterialTheme.typography.labelMedium,
                fontFamily = Mono, color = cs.onSurfaceVariant)
            Icon(rememberVectorPainter(if (open) Lucide.ChevronDown else Lucide.ChevronRight), if (open) "Hide" else "Show",
                Modifier.padding(start = 6.dp).size(16.dp), tint = cs.onSurfaceVariant)
        }
        if (open) rows.sortedByDescending { tokenCount(it.tokens) }.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.name.substringAfterLast('\\').substringAfterLast('/'), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(row.tokens, style = MaterialTheme.typography.bodySmall, fontFamily = Mono, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = Space.s))
            }
        }
    }
}
