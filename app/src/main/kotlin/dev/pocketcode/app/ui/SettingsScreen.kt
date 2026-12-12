package dev.pocketcode.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pocketcode.app.Palette
import dev.pocketcode.app.Prefs
import com.composables.icons.lucide.R as Lucide
import dev.pocketcode.app.ThemeMode
import dev.pocketcode.app.app
import kotlinx.coroutines.launch

private const val REPO = "https://github.com/sammyZi/PocketCode"

/** Android 16 style: large collapsing title, settings grouped into connected rounded cards, tinted icon badges. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app = context.app
    val prefs by app.store.prefs.collectAsState(initial = Prefs())
    val servers by app.store.servers.collectAsState(initial = emptyList())
    val bottom = LocalBottomInset.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val c = MaterialTheme.colorScheme
    fun open(intent: Intent) = runCatching { context.startActivity(intent) }

    Column(Modifier.fillMaxSize().nestedScroll(bar.nestedScrollConnection)) {
        LargeTopAppBar(
            title = { Text("Settings") },
            scrollBehavior = bar,
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = Space.maxContent).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.m).padding(bottom = bottom + Space.l),
            ) {
                Group("Appearance") {
                    Card(0, 3) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Badge(Lucide.drawable.lucide_ic_sun_moon, c.primaryContainer, c.onPrimaryContainer)
                            Spacer(Modifier.width(Space.m))
                            Text("Theme", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.heightIn(min = Space.m))
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            val icons = mapOf<ThemeMode, Int>(
                                ThemeMode.SYSTEM to Lucide.drawable.lucide_ic_smartphone,
                                ThemeMode.LIGHT to Lucide.drawable.lucide_ic_sun,
                                ThemeMode.DARK to Lucide.drawable.lucide_ic_moon,
                            )
                            ThemeMode.entries.forEachIndexed { i, m ->
                                SegmentedButton(
                                    selected = prefs.theme == m,
                                    onClick = { app.scope.launch { app.store.setTheme(m) } },
                                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                                    icon = { Icon(painterResource(icons.getValue(m)), null, Modifier.size(18.dp)) },
                                ) { Text(m.name.lowercase().replaceFirstChar { it.uppercase() }) }
                            }
                        }
                    }
                    Card(1, 3) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Badge(Lucide.drawable.lucide_ic_swatch_book, c.secondaryContainer, c.onSecondaryContainer)
                            Spacer(Modifier.width(Space.m))
                            Column {
                                Text("Palette", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (prefs.dynamicColor) "Wallpaper colors are on" else prefs.palette.label,
                                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.heightIn(min = Space.m))
                        PalettePicker(prefs.palette, enabled = !prefs.dynamicColor) { p -> app.scope.launch { app.store.setPalette(p) } }
                    }
                    if (Build.VERSION.SDK_INT >= 31) {
                        Row3(
                            2, 3, Lucide.drawable.lucide_ic_paintbrush, c.tertiaryContainer, c.onTertiaryContainer,
                            "Wallpaper colors", "Material You colors from your wallpaper",
                            Modifier.toggleable(prefs.dynamicColor, role = Role.Switch) { on -> app.scope.launch { app.store.setDynamicColor(on) } },
                        ) { Switch(prefs.dynamicColor, onCheckedChange = null) }
                    }
                }

                Group("Staying connected") {
                    Row3(
                        0, 2, Lucide.drawable.lucide_ic_bell, c.primaryContainer, c.onPrimaryContainer,
                        "Notifications", "Approvals, finished tasks and errors",
                        Modifier.clickable {
                            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        },
                    ) { Chevron() }
                    Row3(
                        1, 2, Lucide.drawable.lucide_ic_battery_charging, c.secondaryContainer, c.onSecondaryContainer,
                        "Battery optimization", "Exempt PocketCode so approvals keep arriving",
                        Modifier.clickable { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                    ) { Chevron() }
                }

                Group("Privacy") {
                    Row3(
                        0, 2, Lucide.drawable.lucide_ic_shield_check, c.tertiaryContainer, c.onTertiaryContainer,
                        "No analytics", "Nothing leaves the phone except to bridges you paired",
                    )
                    Row3(
                        1, 2, Lucide.drawable.lucide_ic_lock, c.primaryContainer, c.onPrimaryContainer,
                        "Keystore encryption", "${servers.size} paired ${if (servers.size == 1) "bridge" else "bridges"}, tokens sealed on this device",
                    )
                }

                Group("About") {
                    Row3(0, 2, Lucide.drawable.lucide_ic_info, c.secondaryContainer, c.onSecondaryContainer, "PocketCode", "Version $version")
                    Row3(
                        1, 2, Lucide.drawable.lucide_ic_code_xml, c.tertiaryContainer, c.onTertiaryContainer,
                        "Source code", "github.com/sammyZi/PocketCode",
                        Modifier.clickable { open(Intent(Intent.ACTION_VIEW, Uri.parse(REPO))) },
                    ) { Icon(painterResource(Lucide.drawable.lucide_ic_external_link), null, Modifier.size(20.dp), tint = c.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = Space.m, top = Space.l, bottom = Space.s),
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
}

/** Connected-group shape: big corners on the outside of the group, small ones where cards touch. */
private fun groupShape(index: Int, count: Int): Shape {
    val big = 24.dp
    val small = 6.dp
    return RoundedCornerShape(
        topStart = if (index == 0) big else small, topEnd = if (index == 0) big else small,
        bottomStart = if (index == count - 1) big else small, bottomEnd = if (index == count - 1) big else small,
    )
}

@Composable
private fun Card(index: Int, count: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(groupShape(index, count)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = Space.m, vertical = Space.m),
        content = content,
    )
}

@Composable
private fun Row3(
    index: Int,
    count: Int,
    @DrawableRes icon: Int,
    badge: Color,
    onBadge: Color,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(groupShape(index, count))
            .background(MaterialTheme.colorScheme.surfaceContainer).then(modifier).padding(horizontal = Space.m, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(icon, badge, onBadge)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.s))
            trailing()
        }
    }
}

@Composable
private fun Badge(@DrawableRes icon: Int, bg: Color, fg: Color) {
    Box(Modifier.size(40.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = fg)
    }
}

@Composable
private fun Chevron() =
    Icon(painterResource(Lucide.drawable.lucide_ic_chevron_right), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun PalettePicker(selected: Palette, enabled: Boolean, onPick: (Palette) -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Palette.entries.forEach { p ->
            val on = p == selected
            val source = remember { MutableInteractionSource() }
            val border by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, label = "pal")
            Column(
                Modifier.pressScale(source).clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(if (on) 2.dp else 1.dp, border, MaterialTheme.shapes.large)
                    .selectable(on, enabled = enabled, role = Role.RadioButton, interactionSource = source, indication = LocalIndication.current) { onPick(p) }
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                    p.swatches(dark).forEach { sw ->
                        Box(Modifier.size(24.dp).border(2.dp, MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).padding(1.dp).background(sw, CircleShape))
                    }
                }
                Text(p.label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
