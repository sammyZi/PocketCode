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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as Lucide
import dev.pocketcode.app.R
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin

// Nord, light: Snow Storm paper, Polar Night ink, one Frost/Aurora accent per page.
private val Paper = Color(0xFFECEFF4)
private val Ink = Color(0xFF2E3440)
private val Muted = Color(0xFF4C566A)
private val Card = Color(0xFFFFFFFF)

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
        Color(0xFF88C0D0), R.drawable.doodle_pocket_ink, R.drawable.doodle_pocket_accent),
    Page("APPROVALS", "Nothing runs\nwithout you.", "Shell commands and edits wait for your yes. Risky ones need a hold and your fingerprint.",
        Color(0xFFB48EAD), R.drawable.doodle_calm_ink, R.drawable.doodle_calm_accent),
    Page("PRIVATE", "Straight to\nyour machine.", "Run pocketcode on your computer, then scan its QR or pick it from your Wi-Fi. No account, no cloud relay.",
        Color(0xFFA3BE8C), R.drawable.doodle_setup_ink, R.drawable.doodle_setup_accent),
)

/**
 * Light, illustrated onboarding in Nord: an Open Doodles character (CC0) tinted with the page's accent, on a
 * slowly breathing blob, with a small card cut from the real UI so each promise has something concrete next to it.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex

    Box(Modifier.fillMaxSize().background(Paper)) {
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
                Icon(painterResource(Lucide.drawable.lucide_ic_arrow_right), null, Modifier.size(20.dp), tint = Paper)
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
            }) {
                when (index) {
                    0 -> DoneCard()
                    1 -> ApproveCard()
                    else -> PairedCard()
                }
            }
        }
        Text(
            "0${index + 1} — ${p.eyebrow}", fontFamily = Mono, fontSize = 12.sp, letterSpacing = 0.18.em,
            color = lerp(p.accent, Ink, 0.45f),
        )
        Spacer(Modifier.height(Space.m))
        Text(p.title, color = Ink, fontFamily = Sans, fontWeight = FontWeight.Bold, fontSize = 38.sp, lineHeight = 42.sp, letterSpacing = (-0.02).em)
        Spacer(Modifier.height(Space.m))
        Text(p.body, style = MaterialTheme.typography.bodyLarge, color = Muted, modifier = Modifier.widthIn(max = 480.dp))
        Spacer(Modifier.height(36.dp))
    }
}

/** The doodle in two tinted layers over a soft blob; the accent drifts a little against the ink so it feels alive. */
@Composable
private fun Illustration(p: Page, modifier: Modifier, card: @Composable BoxScope.() -> Unit) {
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
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 4.dp).graphicsLayer { rotationZ = -3f; translationY = sin(t + 1f) * 3.dp.toPx() }, content = card)
    }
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
                    drawRoundRect(Ink.copy(alpha = 0.12f), cornerRadius = r)
                    drawRoundRect(Ink, size = Size(size.width * fill, size.height), cornerRadius = r)
                },
            )
        }
    }
}

/** A small white card from the real UI, like a sticker on the illustration. */
@Composable
private fun Sticker(content: @Composable () -> Unit) = Column(
    Modifier.shadow(12.dp, RoundedCornerShape(16.dp), ambientColor = Ink, spotColor = Ink).clip(RoundedCornerShape(16.dp))
        .background(Card).padding(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) { content() }

@Composable
private fun Code(text: String, color: Color = Ink) = Text(text, fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp, color = color, maxLines = 1)

@Composable
private fun DoneCard() = Sticker {
    Code("✓ edit  token.ts  +42 −17", Muted)
    Code("✓ bash  npm test · 128 passed", Color(0xFF5E81AC))
    Text("Done. Token refresh is atomic now.", color = Ink, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun ApproveCard() = Sticker {
    Text("Run a shell command?", color = Ink, style = MaterialTheme.typography.labelLarge)
    Code("$ git push origin main", Muted)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Deny", color = Ink, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.clip(CircleShape).background(Paper).padding(horizontal = 14.dp, vertical = 6.dp))
        Text("Approve", color = Paper, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.clip(CircleShape).background(Ink).padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

@Composable
private fun PairedCard() = Sticker {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(Lucide.drawable.lucide_ic_laptop), null, Modifier.size(16.dp), tint = Ink)
        Spacer(Modifier.width(6.dp))
        Text("Dev PC", color = Ink, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(Space.s))
        Box(Modifier.size(7.dp).background(Color(0xFFA3BE8C), CircleShape))
    }
    Code("code 941 629 · key -7pXPL2g", Muted)
}
