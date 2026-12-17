package dev.pocketcode.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.composables.icons.lucide.ExternalLink
import com.composables.icons.lucide.File
import com.composables.icons.lucide.Lucide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How the file viewer shows a file, by its extension. */
internal enum class FileKind { Text, Markdown, Image, Pdf, Video, Audio, Other }

private val images = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "ico")
private val videos = setOf("mp4", "m4v", "webm", "mkv", "mov", "3gp")
private val audios = setOf("mp3", "wav", "ogg", "oga", "m4a", "aac", "flac", "opus", "mid", "midi")
// Binary formats with no in-app view: handed to another app.
private val others = setOf("zip", "gz", "tgz", "7z", "rar", "jar", "apk", "aab", "exe", "dll", "so", "bin", "class", "dex",
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "ttf", "otf", "woff", "woff2", "psd", "sqlite", "db")

internal fun kindOf(path: String): FileKind = when (val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
    "md", "markdown", "mdx" -> FileKind.Markdown
    "pdf" -> FileKind.Pdf
    in images -> FileKind.Image
    in videos -> FileKind.Video
    in audios -> FileKind.Audio
    in others -> FileKind.Other
    else -> FileKind.Text
}

/** Where a file from the computer is kept while it's viewed: the cache, so Android may clear it. */
internal fun viewerFile(context: Context, path: String) =
    java.io.File(context.cacheDir, "viewer/${Integer.toHexString(path.hashCode())}/${path.substringAfterLast('/')}")

/** Hands [file] to whichever app the user picks, read-only. */
internal fun openWith(context: Context, file: java.io.File) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** A downloaded file, shown the way its kind is: a zoomable image, PDF pages, a player, or an "Open with" card. */
@Composable
internal fun MediaView(kind: FileKind, file: java.io.File, modifier: Modifier = Modifier) = when (kind) {
    FileKind.Image -> ZoomImage(file, modifier)
    FileKind.Pdf -> PdfPages(file, modifier)
    FileKind.Video, FileKind.Audio -> Player(file, modifier)
    else -> OpenElsewhere(file, modifier)
}

@Composable
private fun ZoomImage(file: java.io.File, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { decodeScaled(file, 4096) } }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b == null) Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Image(
            b.asImageBitmap(), file.name,
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 8f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f }) }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            contentScale = ContentScale.Fit,
        )
    }
}

/** Decodes at most [max] px on the long side, so a huge photo can't run the app out of memory. */
private fun decodeScaled(file: java.io.File, max: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > max) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
private fun PdfPages(file: java.io.File, modifier: Modifier) {
    val renderer = remember(file) { runCatching { PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) }.getOrNull() }
    DisposableEffect(renderer) { onDispose { renderer?.close() } }
    if (renderer == null) return OpenElsewhere(file, modifier, "This PDF couldn't be opened here.")
    // PdfRenderer opens one page at a time.
    val lock = remember(renderer) { Mutex() }
    val width = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    LazyColumn(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        items(renderer.pageCount) { i ->
            val page by produceState<Bitmap?>(null, i) {
                value = withContext(Dispatchers.IO) {
                    lock.withLock {
                        renderer.openPage(i).use { p ->
                            Bitmap.createBitmap(width, (width.toFloat() * p.height / p.width).toInt(), Bitmap.Config.ARGB_8888).also { b ->
                                b.eraseColor(android.graphics.Color.WHITE)
                                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            }
            val b = page
            if (b == null) Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(Color.White))
            else Image(b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        }
    }
}

/** Video or audio, in Android's own player with its play, pause and seek bar. */
@Composable
private fun Player(file: java.io.File, modifier: Modifier) {
    val context = LocalContext.current
    val player = remember(file) {
        VideoView(context).apply {
            val controls = MediaController(context)
            controls.setAnchorView(this)
            setMediaController(controls)
            setVideoPath(file.path)
            setOnPreparedListener { start(); controls.show(0) }
            setOnErrorListener { _, _, _ -> openWith(context, file); true }
        }
    }
    DisposableEffect(player) { onDispose { player.stopPlayback() } }
    Box(modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView({ player }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun OpenElsewhere(file: java.io.File, modifier: Modifier, note: String = "PocketCode can't show this kind of file.") {
    val context = LocalContext.current
    Column(modifier.fillMaxSize().padding(Space.l), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterVertically)) {
        Icon(rememberVectorPainter(Lucide.File), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(file.name, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text("$note ${file.length() / 1024} KB.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        FilledTonalButton(onClick = { openWith(context, file) }) {
            Icon(rememberVectorPainter(Lucide.ExternalLink), null, Modifier.size(18.dp))
            Text("Open with…", Modifier.padding(start = Space.s))
        }
        Box(Modifier.height(Space.l))
    }
}
