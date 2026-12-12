package dev.pocketcode.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as Lucide

/** The coding apps a computer can run, by the id bridges use in BridgeInfo.agents and SessionInfo.agent. */
enum class CodingApp(val id: String, val label: String, val icon: Int, val color: Color) {
    OPENCODE("opencode", "OpenCode", Lucide.drawable.lucide_ic_code_xml, Color(0xFF4C566A)),
    CLAUDE("claude", "Claude Code", Lucide.drawable.lucide_ic_asterisk, Color(0xFFD97757)),
    CODEX("codex", "Codex", Lucide.drawable.lucide_ic_hexagon, Color(0xFF10A37F));

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: OPENCODE
    }
}

/** A small tile with the app's color and glyph: which app a session or computer belongs to. */
@Composable
fun AppMark(app: CodingApp, modifier: Modifier = Modifier, size: Dp = 20.dp) =
    Box(modifier.size(size).clip(RoundedCornerShape(size / 4)).background(app.color), contentAlignment = Alignment.Center) {
        Icon(painterResource(app.icon), app.label, Modifier.size(size * 0.65f), tint = Color.White)
    }
