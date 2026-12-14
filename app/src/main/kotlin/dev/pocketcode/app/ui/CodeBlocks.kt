package dev.pocketcode.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Copy

// Its own file: the markdown library's classes are built for a newer Java than the unit tests run on, so they stay out
// of ChatScreen's compiled class that the tests load.

/** Code blocks with a copy button in their corner, like Claude Desktop's. */
internal val copyableCode by lazy { com.mikepenz.markdown.compose.components.markdownComponents(
    codeFence = { CopyableCode(it, fence = true) },
    codeBlock = { CopyableCode(it, fence = false) },
) } // lazy: made the first time a reply is drawn, not when this file's code loads

@Composable
private fun CopyableCode(m: com.mikepenz.markdown.compose.components.MarkdownComponentModel, fence: Boolean) {
    val clipboard = LocalClipboardManager.current
    Box(Modifier.fillMaxWidth()) {
        if (fence) com.mikepenz.markdown.compose.elements.MarkdownCodeFence(m.content, m.node, m.typography.code)
        else com.mikepenz.markdown.compose.elements.MarkdownCodeBlock(m.content, m.node, m.typography.code)
        IconButton(
            onClick = {
                val raw = m.content.substring(m.node.startOffset, m.node.endOffset)
                val code = if (fence) raw.lines().drop(1).let { l -> if (l.lastOrNull()?.trim()?.startsWith("```") == true) l.dropLast(1) else l }.joinToString("\n") else raw.trimIndent()
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(code))
            },
            modifier = Modifier.align(Alignment.TopEnd),
        ) { Icon(rememberVectorPainter(Lucide.Copy), "Copy code", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

