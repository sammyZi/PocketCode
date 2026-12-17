package dev.pocketcode.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Laptop
import com.composables.icons.lucide.MessageSquareCode
import com.composables.icons.lucide.Settings
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import dev.pocketcode.app.Pending
import dev.pocketcode.app.Prefs
import dev.pocketcode.app.ThemeMode
import dev.pocketcode.app.app
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable object SessionsTab
@Serializable object BridgesTab
@Serializable object SettingsTab
@Serializable data class SessionsRoute(val serverId: String)
@Serializable data class ChatRoute(val serverId: String, val sessionId: String)
@Serializable data class DiffRoute(val serverId: String, val sessionId: String)
@Serializable data class ApprovalsRoute(val serverId: String)
@Serializable data class FilesRoute(val serverId: String, val sessionId: String?, val file: String? = null)
@Serializable data class SharedRoute(val url: String)
@Serializable data class BrowserRoute(val serverId: String, val sessionId: String?)
@Serializable data class TerminalRoute(val serverId: String, val sessionId: String?)
@Serializable data class ToolsRoute(val serverId: String)

/** Asks for biometric / screen-lock confirmation, then runs onOk. */
fun interface Auth {
    fun confirm(reason: String, onOk: () -> Unit)
}

val LocalAuth = staticCompositionLocalOf<Auth> { Auth { _, ok -> ok() } }

/** Room the floating bar takes at the bottom of tab screens; 0 on pushed screens. */
val LocalBottomInset = compositionLocalOf { 0.dp }

private val BarSpace: Dp = 88.dp

private data class Tab(val route: Any, val type: KClass<*>, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(SessionsTab, SessionsTab::class, "Sessions", Lucide.MessageSquareCode),
    Tab(BridgesTab, BridgesTab::class, "Bridges", Lucide.Laptop),
    Tab(SettingsTab, SettingsTab::class, "Settings", Lucide.Settings),
)

private val slideSpring = spring<IntOffset>(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold)
private val forwardIn: EnterTransition = slideInHorizontally(slideSpring) { it / 3 } + fadeIn()
private val forwardOut: ExitTransition = slideOutHorizontally(slideSpring) { -it / 6 } + fadeOut()
// Going back is a short plain fade. Predictive back is off (manifest), so a back swipe never shrinks the screen.
private val backIn: EnterTransition = fadeIn(tween(150))
private val backOut: ExitTransition = fadeOut(tween(150))

// Bottom tabs use Material's fade-through: the old tab fades out quickly, then the new one fades in. Switching tabs
// pops the old one (popUpTo), so its pop transitions must be the same plain fade, not the back-swipe slide.
private val tabIn: EnterTransition = fadeIn(tween(210, delayMillis = 90))
private val tabOut: ExitTransition = fadeOut(tween(90))

@Composable
fun AppNav(pending: MutableStateFlow<Pending?>) {
    val app = LocalContext.current.app
    val prefs by app.store.prefs.collectAsState(initial = null)
    val ready = prefs ?: return // first DataStore read; a blank frame beats flashing onboarding at a returning user
    AnimatedContent(ready.onboarded, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith fadeOut() }, label = "root") { onboarded ->
        if (onboarded) Main(pending) else PocketTheme(ready.theme, ready.dynamicColor) { OnboardingScreen(onDone = { app.scope.launch { app.store.setOnboarded() } }) }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Main(pending: MutableStateFlow<Pending?>) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val servers by context.app.store.servers.collectAsState(initial = emptyList())
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(servers.isNotEmpty()) {
        if (servers.isNotEmpty() && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val p by pending.collectAsState()
    LaunchedEffect(p) {
        when (val x = p) {
            is Pending.Open -> { nav.navigate(ChatRoute(x.serverId, x.sessionId)) { launchSingleTop = true }; pending.value = null }
            is Pending.Pair -> nav.navigate(BridgesTab) { launchSingleTop = true }
            is Pending.Share -> { nav.navigate(SharedRoute(x.url)) { launchSingleTop = true }; pending.value = null }
            null -> Unit
        }
    }

    val entry by nav.currentBackStackEntryAsState()
    val currentTab = tabs.firstOrNull { t -> entry?.destination?.hasRoute(t.type) == true }
    val haze = rememberHazeState()

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.fillMaxSize().hazeSource(haze).background(MaterialTheme.colorScheme.background)) {
            CompositionLocalProvider(LocalHaze provides haze) {
                NavHost(
                    nav,
                    startDestination = SessionsTab,
                    enterTransition = { forwardIn },
                    exitTransition = { forwardOut },
                    popEnterTransition = { backIn },
                    popExitTransition = { backOut },
                ) {
                    composable<SessionsTab>(enterTransition = { tabIn }, exitTransition = { tabOut }, popEnterTransition = { if (initialState.isTab()) tabIn else backIn }, popExitTransition = { tabOut }) {
                        Screen(tab = true) { SessionsScreen(null, onBack = {}, onOpen = { s, sid -> nav.navigate(ChatRoute(s, sid)) }) }
                    }
                    composable<BridgesTab>(enterTransition = { tabIn }, exitTransition = { tabOut }, popEnterTransition = { if (initialState.isTab()) tabIn else backIn }, popExitTransition = { tabOut }) {
                        Screen(tab = true) {
                            ServersScreen(pair = p as? Pending.Pair, onPairHandled = { pending.value = null }, onOpen = { nav.navigate(SessionsRoute(it)) }, onApprovals = { nav.navigate(ApprovalsRoute(it)) }, onTools = { nav.navigate(ToolsRoute(it)) })
                        }
                    }
                    composable<SettingsTab>(enterTransition = { tabIn }, exitTransition = { tabOut }, popEnterTransition = { if (initialState.isTab()) tabIn else backIn }, popExitTransition = { tabOut }) {
                        Screen(tab = true) { SettingsScreen() }
                    }
                    composable<SessionsRoute> {
                        val r = it.toRoute<SessionsRoute>()
                        Screen() { SessionsScreen(r.serverId, onBack = nav::popBackStack, onOpen = { s, sid -> nav.navigate(ChatRoute(s, sid)) }) }
                    }
                    composable<ChatRoute> {
                        val r = it.toRoute<ChatRoute>()
                        Screen() {
                            ChatScreen(
                                r.serverId, r.sessionId,
                                onBack = nav::popBackStack,
                                onDiff = { nav.navigate(DiffRoute(r.serverId, r.sessionId)) },
                                onOpenSession = { nav.navigate(ChatRoute(r.serverId, it)) },
                                onFiles = { nav.navigate(FilesRoute(r.serverId, r.sessionId)) },
                                onTerminal = { nav.navigate(TerminalRoute(r.serverId, r.sessionId)) },
                                onOpenFile = { f -> nav.navigate(FilesRoute(r.serverId, r.sessionId, f)) },
                                onBrowser = { nav.navigate(BrowserRoute(r.serverId, r.sessionId)) },
                            )
                        }
                    }
                    composable<FilesRoute> {
                        val r = it.toRoute<FilesRoute>()
                        Screen() { FilesScreen(r.serverId, r.sessionId, r.file, onBack = nav::popBackStack) }
                    }
                    composable<SharedRoute> {
                        val r = it.toRoute<SharedRoute>()
                        Screen() { SharedScreen(r.url, onBack = nav::popBackStack) }
                    }
                    composable<BrowserRoute> {
                        val r = it.toRoute<BrowserRoute>()
                        Screen() { BrowserScreen(r.serverId, r.sessionId, onBack = nav::popBackStack) }
                    }
                    composable<TerminalRoute> {
                        val r = it.toRoute<TerminalRoute>()
                        Screen() { TerminalScreen(r.serverId, r.sessionId, onBack = nav::popBackStack) }
                    }
                    composable<ToolsRoute> {
                        val serverId = it.toRoute<ToolsRoute>().serverId
                        Screen() {
                            ToolsScreen(
                                serverId,
                                onBack = nav::popBackStack,
                                onFiles = { s -> nav.navigate(FilesRoute(s, null)) },
                                onTerminal = { s -> nav.navigate(TerminalRoute(s, null)) },
                                onChanges = { s -> nav.navigate(DiffRoute(s, "")) },
                                onSession = { sid -> nav.navigate(ChatRoute(serverId, sid)) },
                            )
                        }
                    }
                    composable<ApprovalsRoute> {
                        Screen() { ApprovalsScreen(it.toRoute<ApprovalsRoute>().serverId, onBack = nav::popBackStack) }
                    }
                    composable<DiffRoute> {
                        val r = it.toRoute<DiffRoute>()
                        Screen() { DiffScreen(r.serverId, r.sessionId, onBack = nav::popBackStack) }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = currentTab != null,
            enter = slideInVertically(spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)) { it * 2 } + fadeIn(),
            exit = slideOutVertically { it * 2 } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            CompositionLocalProvider(LocalHaze provides haze) {
                FloatingNavBar(currentTab) { nav.switchTab(it.route) }
            }
        }
    }
}

@Composable
private fun Screen(tab: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBottomInset provides if (tab) BarSpace else 0.dp, LocalHaze provides null) {
        content()
    }
}

private fun androidx.navigation.NavBackStackEntry.isTab() = tabs.any { destination.hasRoute(it.type) }

private fun NavHostController.switchTab(route: Any) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun FloatingNavBar(current: Tab?, onSelect: (Tab) -> Unit) {
    Surface(
        color = Color.Transparent,
        shape = CircleShape,
        shadowElevation = 6.dp,
        modifier = Modifier.navigationBarsPadding().padding(bottom = 12.dp),
    ) {
        Row(
            Modifier
                .clip(CircleShape)
                .glass(film = 0.75f, tint = DockWarm)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEach { t -> NavPill(t, selected = current == t) { onSelect(t) } }
        }
    }
}

@Composable
private fun NavPill(t: Tab, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val bg by animateColorAsState(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, label = "pill")
    val fg by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "pillContent",
    )
    Row(
        Modifier
            .pressScale(source)
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = source, indication = ripple(), role = Role.Tab, onClickLabel = t.label, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .animateContentSize(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(rememberVectorPainter(t.icon), if (selected) null else t.label, Modifier.size(24.dp), tint = fg)
        AnimatedVisibility(selected, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Text(t.label, style = MaterialTheme.typography.labelLarge, color = fg, modifier = Modifier.padding(start = 8.dp))
        }
    }
}
