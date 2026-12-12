package dev.pocketcode.app.ui

import android.app.Activity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.composables.icons.lucide.R as Lucide
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private data class Page(val eyebrow: String, val title: String, val body: String)

private val pages = listOf(
    Page("01 — REMOTE", "Your agent,\nin your pocket.", "Start a task in OpenCode, walk away, keep steering it from your phone. Replies, tools and diffs stream in live."),
    Page("02 — APPROVALS", "Nothing runs\nwithout you.", "Shell commands and edits wait for your yes. Destructive ones need a hold and your fingerprint."),
    Page("03 — PRIVATE", "Straight to\nyour machine.", "The phone pairs with a bridge on your computer over Wi-Fi or Tailscale. No account, no cloud relay."),
)

private val Ink = Color(0xFF0B0B0E)
private val Glass = Color.White.copy(alpha = 0.06f)
private val Hairline = Color.White.copy(alpha = 0.10f)
private val Dim = Color.White.copy(alpha = 0.62f)

/**
 * Always-dark, dev-tool style onboarding: an aurora of the palette's own colours drifting over film grain,
 * editorial type, and slices of the real UI (terminal, approval, pairing) instead of stock illustrations.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex
    LightSystemBars()

    Box(Modifier.fillMaxSize().background(Ink)) {
        Aurora(pager)
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.s, top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Progress(pager, Modifier.weight(1f))
                Text(
                    "Skip",
                    fontFamily = Mono,
                    fontSize = 13.sp,
                    color = Dim,
                    modifier = Modifier.graphicsLayer { alpha = if (last) 0f else 1f }.clip(CircleShape)
                        .clickable(enabled = !last, role = Role.Button, onClick = onDone).padding(horizontal = Space.m, vertical = 12.dp),
                )
            }
            HorizontalPager(pager, Modifier.weight(1f)) { i -> PageView(pages[i], pager, i) }
            val source = remember { MutableInteractionSource() }
            Row(
                Modifier.padding(horizontal = Space.l).padding(bottom = Space.l).widthIn(max = 480.dp).fillMaxWidth().height(60.dp)
                    .pressScale(source).clip(CircleShape).background(Color.White)
                    .clickable(source, indication = null, role = Role.Button) {
                        if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    last,
                    transitionSpec = { (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) },
                    label = "cta",
                ) { isLast -> Text(if (isLast) "Get started" else "Continue", color = Ink, style = MaterialTheme.typography.titleMedium) }
                Spacer(Modifier.width(Space.s))
                Icon(painterResource(Lucide.drawable.lucide_ic_arrow_right), null, Modifier.size(20.dp), tint = Ink)
            }
        }
    }
}

@Composable
private fun PageView(p: Page, pager: PagerState, index: Int) {
    fun offset() = (pager.currentPage - index) + pager.currentPageOffsetFraction
    Column(Modifier.fillMaxSize().padding(horizontal = Space.l)) {
        Box(
            Modifier.fillMaxWidth().weight(1f).graphicsLayer {
                // The UI slice moves faster than the text, so the page has depth as you swipe.
                translationX = offset() * size.width * 0.45f
                alpha = 1f - offset().absoluteValue.coerceAtMost(1f) * 0.6f
            },
            contentAlignment = Alignment.Center,
        ) {
            when (index) {
                0 -> TerminalSlice()
                1 -> ApprovalSlice()
                else -> PairSlice()
            }
        }
        Text(p.eyebrow, fontFamily = Mono, fontSize = 12.sp, letterSpacing = 0.18.em, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(Space.m))
        Text(p.title, color = Color.White, fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.02).em)
        Spacer(Modifier.height(Space.m))
        Text(p.body, style = MaterialTheme.typography.bodyLarge, color = Dim, modifier = Modifier.widthIn(max = 480.dp))
        Spacer(Modifier.height(40.dp))
    }
}

/** Three soft colour fields drifting slowly over near-black, plus film grain so the gradients never band. */
@Composable
private fun Aurora(pager: PagerState) {
    val c = MaterialTheme.colorScheme
    val t by rememberInfiniteTransition(label = "aurora").animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(24_000, easing = LinearEasing)), label = "t",
    )
    val grain = remember { ShaderBrush(ImageShader(grain(), TileMode.Repeated, TileMode.Repeated)) }
    // Everything is read inside the draw lambda, so the drift and the swipe only redraw, never recompose.
    Canvas(Modifier.fillMaxSize()) {
        val p = (pager.currentPage + pager.currentPageOffsetFraction) / 2f
        val w = size.width
        val h = size.height
        fun blob(color: Color, alpha: Float, x: Float, y: Float, r: Float) =
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), Offset(x, y), r), r, Offset(x, y))
        blob(c.primary, 0.55f, w * (0.1f + 0.5f * p) + sin(t) * w * 0.08f, h * 0.16f + cos(t) * h * 0.04f, w * 0.95f)
        blob(c.tertiary, 0.40f, w * (1.0f - 0.4f * p) + cos(t * 2) * w * 0.06f, h * (0.40f + 0.12f * p), w * 0.8f)
        blob(c.secondary, 0.30f, w * (0.25f + 0.5f * p) + sin(t + 2f) * w * 0.1f, h * 0.98f, w)
        drawRect(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Ink.copy(alpha = 0.85f)))
        drawRect(grain)
    }
}

private fun grain(): ImageBitmap {
    val n = 128
    val rnd = Random(7)
    val px = IntArray(n * n) { (rnd.nextInt(0, 22) shl 24) or 0xFFFFFF }
    return android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
private fun Progress(pager: PagerState, modifier: Modifier) {
    Row(
        modifier.semantics { contentDescription = "Step ${pager.currentPage + 1} of ${pager.pageCount}" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(pager.pageCount) { i ->
            Box(
                Modifier.weight(1f).height(3.dp).drawBehind {
                    val fill = (pager.currentPage + pager.currentPageOffsetFraction - i + 1).coerceIn(0f, 1f)
                    val r = CornerRadius(size.height)
                    drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = r)
                    drawRoundRect(Color.White, size = Size(size.width * fill, size.height), cornerRadius = r)
                },
            )
        }
    }
}

@Composable
private fun Slice(content: @Composable () -> Unit) {
    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Glass)
            .border(1.dp, Hairline, RoundedCornerShape(24.dp)).padding(Space.m),
    ) { content() }
}

/** A session in miniature: the prompt types itself out, then tool lines tick in. */
@Composable
private fun TerminalSlice() {
    val t by rememberInfiniteTransition(label = "term").animateFloat(0f, 1f, infiniteRepeatable(tween(7_000, easing = LinearEasing)), label = "t")
    val prompt = "refactor the auth module"
    val c = MaterialTheme.colorScheme
    val lines = listOf(
        0.38f to ("✓ read  src/auth/session.ts" to Dim),
        0.50f to ("✓ edit  src/auth/token.ts  +42 −17" to Dim),
        0.62f to ("✓ bash  npm test · 128 passed" to c.primary),
        0.76f to ("● Done. Token refresh is atomic now." to Color.White),
    )
    Slice {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(c.error, c.tertiary, c.primary).forEach { Box(Modifier.size(8.dp).background(it.copy(alpha = 0.8f), CircleShape)) }
            Spacer(Modifier.width(Space.xs))
            Text("opencode · Dev PC", fontFamily = Mono, fontSize = 11.sp, color = Dim)
        }
        Spacer(Modifier.height(Space.m))
        Code("› " + prompt.take((t / 0.3f * prompt.length).toInt().coerceIn(0, prompt.length)), Color.White)
        lines.forEach { (at, line) ->
            Box(Modifier.graphicsLayer { alpha = ((t - at) / 0.05f).coerceIn(0f, 1f); translationY = (1f - alpha) * 12f }) {
                Code(line.first, line.second)
            }
        }
    }
}

/** A destructive approval with the hold-to-confirm bar filling on a loop. */
@Composable
private fun ApprovalSlice() {
    val t by rememberInfiniteTransition(label = "hold").animateFloat(0f, 1f, infiniteRepeatable(tween(3_200, easing = LinearEasing)), label = "t")
    val c = MaterialTheme.colorScheme
    Slice {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "DESTRUCTIVE", fontFamily = Mono, fontSize = 10.sp, letterSpacing = 0.12.em, color = c.onError,
                modifier = Modifier.clip(CircleShape).background(c.error).padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(Space.s))
            Text("Run a shell command", color = Color.White, style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(Space.m))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(12.dp)) {
            Code("$ git push --force origin main", Color.White)
        }
        Spacer(Modifier.height(Space.m))
        Row(
            Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).drawWithContent {
                drawRect(c.error.copy(alpha = 0.55f), size = Size(size.width * (t / 0.75f).coerceIn(0f, 1f), size.height))
                drawContent()
            },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(Lucide.drawable.lucide_ic_fingerprint_pattern), null, Modifier.size(18.dp), tint = Color.White)
            Spacer(Modifier.width(Space.s))
            Text(if (t > 0.75f) "Approved" else "Hold to approve", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The pairing card: a QR-ish code and the bridge it points at. */
@Composable
private fun PairSlice() {
    val c = MaterialTheme.colorScheme
    val cells = remember { Random(42).let { r -> List(21 * 21) { r.nextFloat() < 0.47f } } }
    Slice {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp)) {
                val s = size.width / 21
                fun finder(x: Int, y: Int) {
                    drawRect(Ink, Offset(x * s, y * s), Size(7 * s, 7 * s))
                    drawRect(Color.White, Offset((x + 1) * s, (y + 1) * s), Size(5 * s, 5 * s))
                    drawRect(Ink, Offset((x + 2) * s, (y + 2) * s), Size(3 * s, 3 * s))
                }
                for (y in 0 until 21) for (x in 0 until 21) {
                    val inFinder = (x < 8 && y < 8) || (x > 12 && y < 8) || (x < 8 && y > 12)
                    if (!inFinder && cells[y * 21 + x]) drawRect(Ink, Offset(x * s, y * s), Size(s, s))
                }
                finder(0, 0); finder(14, 0); finder(0, 14)
            }
            Spacer(Modifier.width(Space.m))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Dev PC", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Code("100.64.0.2:8787", Dim)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(c.primary, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("Tailscale · paired", color = c.primary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Spacer(Modifier.height(Space.m))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(Lucide.drawable.lucide_ic_lock), null, Modifier.size(16.dp), tint = Dim)
            Spacer(Modifier.width(Space.s))
            Text("Token sealed in the Android Keystore", color = Dim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Code(text: String, color: Color) = Text(text, fontFamily = Mono, fontSize = 13.sp, lineHeight = 22.sp, color = color, maxLines = 1)

/** The canvas is always dark, so status and nav bar icons must be light while onboarding is up. */
@Composable
private fun LightSystemBars() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val bars = WindowCompat.getInsetsController(window, view)
        val status = bars.isAppearanceLightStatusBars
        val nav = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = status
            bars.isAppearanceLightNavigationBars = nav
        }
    }
}
