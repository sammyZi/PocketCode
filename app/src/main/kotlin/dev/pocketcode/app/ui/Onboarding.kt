package dev.pocketcode.app.ui

import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowRight
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Laptop
import dev.pocketcode.app.R
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin

// The app's parchment and ink. Light: parchment paper, off-black ink. Dark: warm near-black, parchment ink.
private val LocalDark = staticCompositionLocalOf { false }
private val Paper @Composable get() = if (LocalDark.current) Color(0xFF161514) else Color(0xFFF6F3F1)
private val Ink @Composable get() = if (LocalDark.current) Color(0xFFF6F3F1) else Color(0xFF242424)
private val Muted @Composable get() = if (LocalDark.current) Color(0xFFA7A4A3) else Color(0xFF4E4D4D)

private data class Page(
    val eyebrow: String,
    val title: String,
    val body: String,
    val accent: Color,
    @DrawableRes val ink: Int,
    @DrawableRes val accentLayer: Int,
)

private val pages = listOf(
    Page("REMOTE", "Your agent,\nin your pocket.", "Start a task in OpenCode, walk away, and keep steering it from the couch. Replies, tools and diffs stream in live.",
        Color(0xFFA0B5EB), R.drawable.doodle_pocket_ink, R.drawable.doodle_pocket_accent),
    Page("APPROVALS", "Nothing runs\nwithout you.", "Shell commands and edits wait for your yes. Risky ones need a hold and your fingerprint.",
        Color(0xFFFF9473), R.drawable.doodle_calm_ink, R.drawable.doodle_calm_accent),
    Page("PRIVATE", "Straight to\nyour machine.", "Run pocketcode on your computer, then scan its QR or pick it from your Wi-Fi. No account, no cloud relay.",
        Color(0xFF8EE3B5), R.drawable.doodle_setup_ink, R.drawable.doodle_setup_accent),
)

/**
 * Illustrated onboarding in the app's parchment palette, light or dark with the app: an Open Doodles character (CC0) tinted with the page's accent, on a
 * slowly breathing blob, with a small card cut from the real UI so each promise has something concrete next to it.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { pages.size }
    val last = pager.currentPage == pages.lastIndex

    // Always light ink: the pages sit on a dark, grainy gradient whatever the app's theme.
    CompositionLocalProvider(LocalDark provides true) { Pages(pager, last, onDone) }
}

@Composable
private fun Pages(pager: PagerState, last: Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().drawBehind { grainyGradient() }) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.s, top = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Progress(pager, Modifier.weight(1f))
                Text(
                    "Skip",
                    fontFamily = Mono,
                    fontSize = 13.sp,
                    color = Muted,
                    modifier = Modifier.graphicsLayer { alpha = if (last) 0f else 1f }.clip(CircleShape)
                        .clickable(enabled = !last, role = Role.Button, onClick = onDone).padding(horizontal = Space.m, vertical = 12.dp),
                )
            }
            HorizontalPager(pager, Modifier.weight(1f)) { i -> PageView(pages[i], pager, i) }
            val source = remember { MutableInteractionSource() }
            Row(
                Modifier.padding(horizontal = Space.l).padding(bottom = Space.l).widthIn(max = 480.dp).fillMaxWidth().height(60.dp)
                    .pressScale(source).clip(CircleShape).background(Ink)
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
                ) { isLast -> Text(if (isLast) "Get started" else "Continue", color = Paper, style = MaterialTheme.typography.titleMedium) }
                Spacer(Modifier.width(Space.s))
                Icon(rememberVectorPainter(Lucide.ArrowRight), null, Modifier.size(20.dp), tint = Paper)
            }
        }
    }
}

@Composable
private fun PageView(p: Page, pager: PagerState, index: Int) {
    fun offset() = (pager.currentPage - index) + pager.currentPageOffsetFraction
    Column(Modifier.fillMaxSize().padding(horizontal = Space.l)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Illustration(p, Modifier.graphicsLayer {
                // The art moves faster than the text, so the page has depth as you swipe.
                translationX = offset() * size.width * 0.35f
                alpha = 1f - offset().absoluteValue.coerceAtMost(1f) * 0.7f
            })
        }
        // A few lines from the real UI, straight on the paper under the art.
        Snippet(
            modifier = Modifier.graphicsLayer { translationX = offset() * size.width * 0.15f },
            lines = when (index) { 0 -> doneLines(p.accent); 1 -> approveLines(p.accent); else -> pairedLines(p.accent) },
        )
        Spacer(Modifier.height(Space.l))
        Text(
            "0${index + 1} — ${p.eyebrow}", fontFamily = Mono, fontSize = 12.sp, letterSpacing = 0.18.em,
            color = lerp(p.accent, Ink, 0.45f),
        )
        Spacer(Modifier.height(Space.m))
        Text(p.title, color = Ink, fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.04).em)
        Spacer(Modifier.height(Space.m))
        Text(p.body, style = MaterialTheme.typography.bodyLarge, color = Muted, modifier = Modifier.widthIn(max = 480.dp))
        Spacer(Modifier.height(36.dp))
    }
}

/** Fine random speckle, tiled over the gradient like paint grain. */
private val grain: androidx.compose.ui.graphics.ImageBitmap by lazy {
    val n = 256
    val rnd = java.util.Random(7)
    val px = IntArray(n * n) { val v = rnd.nextInt(256); (rnd.nextInt(14, 52) shl 24) or (v shl 16) or (v shl 8) or v }
    android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Lake blue into coral across the top, sinking into black lower down, with grain over all of it. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.grainyGradient() {
    drawRect(Brush.linearGradient(listOf(Color(0xFF2B59D1), Color(0xFF5A6FD3), Color(0xFFC2502B)), Offset.Zero, Offset(size.width, size.height * 0.35f)))
    drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.15f), 0.4f to Color.Black.copy(alpha = 0.7f), 0.7f to Color.Black, 1f to Color.Black))
    drawRect(ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated)))
}

/** The doodle in two tinted layers over a soft blob; the accent drifts a little against the ink so it feels alive. */
@Composable
private fun Illustration(p: Page, modifier: Modifier) {
    val t by rememberInfiniteTransition(label = "doodle").animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(9_000, easing = LinearEasing)), label = "t")
    Box(modifier.widthIn(max = 440.dp).fillMaxWidth().aspectRatio(1.05f)) {
        Canvas(Modifier.fillMaxSize()) {
            // A circle whose radius wobbles on two frequencies reads as an organic, slowly breathing shape.
            val c = Offset(size.width / 2, size.height * 0.46f)
            val r = size.minDimension * 0.42f
            val blob = Path()
            for (i in 0..72) {
                val a = i / 72f * 2 * PI.toFloat()
                val k = 1f + 0.06f * sin(3 * a + t) + 0.04f * cos(5 * a - t)
                val pt = Offset(c.x + cos(a) * r * k, c.y + sin(a) * r * k)
                if (i == 0) blob.moveTo(pt.x, pt.y) else blob.lineTo(pt.x, pt.y)
            }
            blob.close()
            drawPath(blob, p.accent.copy(alpha = 0.28f))
        }
        val art = Modifier.fillMaxWidth().align(Alignment.Center).padding(bottom = 24.dp)
        Image(
            painterResource(p.accentLayer), null, art.graphicsLayer { translationX = sin(t) * 6.dp.toPx(); translationY = cos(t) * 4.dp.toPx() },
            contentScale = ContentScale.FillWidth, colorFilter = ColorFilter.tint(p.accent),
        )
        Image(painterResource(p.ink), null, art, contentScale = ContentScale.FillWidth, colorFilter = ColorFilter.tint(Ink))
    }
}

@Composable
private fun Progress(pager: PagerState, modifier: Modifier) {
    val ink = Ink
    Row(
        modifier.semantics { contentDescription = "Step ${pager.currentPage + 1} of ${pager.pageCount}" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(pager.pageCount) { i ->
            Box(
                Modifier.weight(1f).height(3.dp).drawBehind {
                    val fill = (pager.currentPage + pager.currentPageOffsetFraction - i + 1).coerceIn(0f, 1f)
                    val r = CornerRadius(size.height)
                    drawRoundRect(ink.copy(alpha = 0.12f), cornerRadius = r)
                    drawRoundRect(ink, size = Size(size.width * fill, size.height), cornerRadius = r)
                },
            )
        }
    }
}

/** Lines from the real UI set straight on the paper, no box, all shown at once. */
@Composable
private fun Snippet(modifier: Modifier, lines: List<@Composable () -> Unit>) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) { lines.forEach { it() } }

// Mint and coral: deeper shades to read on parchment, the pastels on dark.
private val Added @Composable get() = if (LocalDark.current) Color(0xFF8EE3B5) else Color(0xFF2E7D55)
private val Removed @Composable get() = if (LocalDark.current) Color(0xFFFF9473) else Color(0xFFB3261E)
private val Frost @Composable get() = if (LocalDark.current) Color(0xFFA0B5EB) else Color(0xFF2B59D1)

/** A tool that finished: a small filled check, the tool's name, what it touched, then its result. */
@Composable
private fun Step(tool: String, target: String, accent: Color, tail: @Composable () -> Unit = {}) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(18.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
        Icon(rememberVectorPainter(Lucide.Check), null, Modifier.size(11.dp), tint = Paper)
    }
    Spacer(Modifier.width(10.dp))
    Text(tool, fontFamily = Mono, fontSize = 13.sp, color = Muted)
    Spacer(Modifier.width(8.dp))
    Text(target, fontFamily = Mono, fontSize = 13.sp, color = Ink, fontWeight = FontWeight.Medium)
    Spacer(Modifier.width(8.dp))
    tail()
}

@Composable
private fun Count(text: String, color: Color) = Text(
    text, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color,
    modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.13f)).padding(horizontal = 7.dp, vertical = 1.dp),
)

@Composable
private fun Code(text: String, color: Color = Ink) = Text(text, fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp, color = color, maxLines = 1)

private fun doneLines(accent: Color): List<@Composable () -> Unit> = listOf(
    { Step("edit", "token.ts", Added) { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Count("+42", Added); Count("−17", Removed) } } },
    { Step("bash", "npm test", Frost) { Text("128 passed", fontFamily = Mono, fontSize = 13.sp, color = Frost) } },
    { Text("Done. Token refresh is atomic now.", color = Ink, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 28.dp)) },
)

private fun approveLines(accent: Color): List<@Composable () -> Unit> = listOf(
    { Text("Run a shell command?", color = Ink, style = MaterialTheme.typography.titleSmall) },
    { Code("$ git push origin main", Muted) },
    {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Deny", color = Ink, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.clip(CircleShape).background(Ink.copy(alpha = 0.08f)).padding(horizontal = 14.dp, vertical = 6.dp))
            Text("Approve", color = Paper, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.clip(CircleShape).background(Ink).padding(horizontal = 14.dp, vertical = 6.dp))
        }
    },
)

private fun pairedLines(accent: Color): List<@Composable () -> Unit> = listOf(
    {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(rememberVectorPainter(Lucide.Laptop), null, Modifier.size(16.dp), tint = Ink)
            Spacer(Modifier.width(8.dp))
            Text("Dev PC", color = Ink, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(Space.s))
            Box(Modifier.size(7.dp).background(Added, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text("12 ms", fontFamily = Mono, fontSize = 12.sp, color = Added)
        }
    },
    { Code("10.0.0.24:4096 · Local network", Muted) },
)
