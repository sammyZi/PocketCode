package dev.pocketcode.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.BatteryCharging
import com.composables.icons.lucide.Bell
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.CodeXml
import com.composables.icons.lucide.ExternalLink
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.Paintbrush
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.ShieldCheck
import dev.pocketcode.app.Prefs
import dev.pocketcode.app.ThemeMode
import dev.pocketcode.app.app
import kotlinx.coroutines.launch

private const val REPO = "https://github.com/sammyZi/PocketCode"

/**
 * Quiet, editorial settings: a plain title right under the status bar, mono section labels like the
 * onboarding, theme as three little window mockups, and hairline groups with grey icons.
 */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app = context.app
    val prefs by app.store.prefs.collectAsState(initial = Prefs())
    val servers by app.store.servers.collectAsState(initial = emptyList())
    val bottom = LocalBottomInset.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    fun open(intent: Intent) = runCatching { context.startActivity(intent) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = Space.maxContent).fillMaxWidth().verticalScroll(rememberScrollState())
                .statusBarsPadding().padding(horizontal = Space.m).padding(top = Space.m, bottom = bottom + Space.l),
        ) {
            Text(
                "Settings",
                fontFamily = Mono,
                fontWeight = FontWeight.Medium,
                fontSize = 30.sp,
                letterSpacing = (-0.02).em,
                modifier = Modifier.padding(horizontal = Space.xs),
            )

            Label("Appearance")
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                ThemeMode.entries.forEach { m ->
                    ThemeTile(m, selected = prefs.theme == m, Modifier.weight(1f)) { app.scope.launch { app.store.setTheme(m) } }
                }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                Spacer(Modifier.height(Space.m))
                Group {
                    Item(
                        Lucide.Paintbrush, "Wallpaper colors", "Use Material You colors instead of parchment",
                        Modifier.toggleable(prefs.dynamicColor, role = Role.Switch) { on -> app.scope.launch { app.store.setDynamicColor(on) } },
                    ) { Switch(prefs.dynamicColor, onCheckedChange = null) }
                }
            }

            Label("General")
            Group {
                Item(
                    Lucide.Bell, "Notifications", "Approvals, finished tasks and errors",
                    Modifier.clickable { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) },
                ) { Trailing(Lucide.ChevronRight) }
                Divider()
                Item(
                    Lucide.BatteryCharging, "Battery optimization", "Exempt PocketCode so approvals keep arriving",
                    Modifier.clickable { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                ) { Trailing(Lucide.ChevronRight) }
            }

            Label("Privacy")
            Group {
                Item(Lucide.ShieldCheck, "No analytics", "Nothing leaves the phone except to bridges you paired")
                Divider()
                Item(
                    Lucide.Lock, "Keystore encryption",
                    "${servers.size} paired ${if (servers.size == 1) "bridge" else "bridges"}, tokens sealed on this device",
                )
            }

            Label("About")
            Group {
                Item(Lucide.Info, "Version", version ?: "—")
                Divider()
                Item(
                    Lucide.RotateCcw, "Show the intro again", "The three welcome screens",
                    Modifier.clickable { app.scope.launch { app.store.setOnboarded(false) } },
                ) { Trailing(Lucide.ChevronRight) }
                Divider()
                Item(
                    Lucide.CodeXml, "Source code", "github.com/sammyZi/PocketCode",
                    Modifier.clickable { open(Intent(Intent.ACTION_VIEW, Uri.parse(REPO))) },
                ) { Trailing(Lucide.ExternalLink) }
            }
        }
    }
}

@Composable
private fun Label(text: String) = Text(
    text.uppercase(),
    fontFamily = Mono,
    fontSize = 11.sp,
    letterSpacing = 0.16.em,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = Space.xs, top = 28.dp, bottom = 10.dp),
)

private val GroupShape = RoundedCornerShape(20.dp)

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(GroupShape).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, GroupShape),
    content = content,
)

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Item(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Space.m, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(rememberVectorPainter(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.s))
            trailing()
        }
    }
}

@Composable
private fun Trailing(icon: ImageVector) =
    Icon(rememberVectorPainter(icon), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)

/** A tiny window in the theme it stands for; System is split diagonally between the two. */
@Composable
private fun ThemeTile(mode: ThemeMode, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val ring by animateColorAsState(if (selected) c.primary else c.outlineVariant, label = "ring")
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.pressScale(source).selectable(selected, interactionSource = source, indication = null, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(shape).border(if (selected) 2.dp else 1.dp, ring, shape)) {
            when (mode) {
                ThemeMode.LIGHT -> mock(light = true, accent = c.primary)
                ThemeMode.DARK -> mock(light = false, accent = c.primary)
                ThemeMode.SYSTEM -> {
                    mock(light = true, accent = c.primary)
                    val half = Path().apply { moveTo(size.width, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                    clipPath(half) { mock(light = false, accent = c.primary) }
                }
            }
        }
        Spacer(Modifier.height(Space.s))
        Text(
            mode.name.lowercase().replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) c.onSurface else c.onSurfaceVariant,
        )
    }
}

/** A miniature app screen: header bar, a message card with two lines, and an accent button. */
private fun DrawScope.mock(light: Boolean, accent: Color) {
    val bg = if (light) Color(0xFFF6F3F1) else Color(0xFF161514)
    val card = if (light) Color(0xFFE6E1DE) else Color(0xFF2A2827)
    val line = if (light) Color(0xFFCECAC8) else Color(0xFF3A3836)
    drawRect(bg)
    val w = size.width
    val h = size.height
    val pad = w * 0.12f
    val r = CornerRadius(h * 0.03f)
    drawRoundRect(line, Offset(pad, h * 0.12f), Size(w * 0.4f, h * 0.06f), r)
    drawRoundRect(card, Offset(pad, h * 0.28f), Size(w - pad * 2, h * 0.3f), CornerRadius(h * 0.06f))
    drawRoundRect(line, Offset(pad * 1.6f, h * 0.35f), Size(w * 0.5f, h * 0.045f), r)
    drawRoundRect(line, Offset(pad * 1.6f, h * 0.45f), Size(w * 0.35f, h * 0.045f), r)
    drawRoundRect(accent, Offset(pad, h * 0.72f), Size(w - pad * 2, h * 0.13f), CornerRadius(h * 0.065f))
}
