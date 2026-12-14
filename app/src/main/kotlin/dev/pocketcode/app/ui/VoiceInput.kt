package dev.pocketcode.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.telephony.TelephonyManager
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ArrowUp
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Trash2
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private const val BARS = 36
private const val RATE = 16_000

/**
 * The microphone, held by the app for the whole note (Android 13+): 16 kHz mono PCM piped into the speech recogniser,
 * so the recogniser never opens and closes the mic itself (no beeps, nothing lost between phrases) and the level bars
 * come from this audio, steady whatever the recogniser is doing.
 */
private class Mic private constructor(private val rec: AudioRecord, val source: ParcelFileDescriptor, private val out: java.io.OutputStream) {
    @Volatile private var on = true

    /**
     * Stops recording; closing the pipe tells the recogniser the note is over. Our copy of the read end stays open
     * while recording: the recogniser receives it later than startListening returns, and again on each restart.
     * It's closed a moment after, which also frees a write blocked on a recogniser that stopped reading.
     */
    fun close() {
        on = false
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { source.close() } }, 1_000)
    }

    private fun pump(level: (Float) -> Unit) {
        val buf = ShortArray(RATE / 50) // 20 ms
        val bytes = ByteArray(buf.size * 2)
        var n = 0
        var sum = 0.0
        try {
            while (on) {
                val got = rec.read(buf, 0, buf.size)
                if (got <= 0) continue
                for (i in 0 until got) {
                    val v = buf[i].toInt()
                    bytes[2 * i] = v.toByte(); bytes[2 * i + 1] = (v shr 8).toByte()
                    sum += v.toDouble() * v
                }
                out.write(bytes, 0, got * 2)
                n += got
                if (n >= RATE / 10) { // a bar every 100 ms
                    val db = 20 * kotlin.math.log10(kotlin.math.sqrt(sum / n).coerceAtLeast(1.0))
                    level(((db - 35) / 35).toFloat().coerceIn(0.06f, 1f))
                    n = 0; sum = 0.0
                }
            }
        } catch (_: java.io.IOException) {
            // The recogniser closed its end.
        } finally {
            runCatching { rec.stop() }
            rec.release()
            runCatching { out.close() }
        }
    }

    companion object {
        /** Null when the mic can't be opened here; the recogniser then uses the mic itself. */
        @SuppressLint("MissingPermission") // asked for before the recorder is shown
        fun start(level: (Float) -> Unit): Mic? = runCatching {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return null }
            val (read, write) = ParcelFileDescriptor.createPipe()
            val mic = Mic(rec, read, ParcelFileDescriptor.AutoCloseOutputStream(write))
            rec.startRecording()
            kotlin.concurrent.thread(name = "mic") { mic.pump(level) }
            mic
        }.getOrNull()
    }
}

/**
 * Voice typing in the composer, like a voice note: level bars that move with your voice, the words as they're
 * recognised, and it keeps listening through pauses until you stop. [onDone] gets the text and whether to send it now.
 */
@Composable
internal fun VoiceRecorder(onCancel: () -> Unit, onDone: (text: String, send: Boolean) -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val sr = remember { SpeechRecognizer.createSpeechRecognizer(context) }
    var said by remember { mutableStateOf("") } // phrases the recogniser has settled
    var partial by remember { mutableStateOf("") } // the phrase being spoken right now
    var error by remember { mutableStateOf<String?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf<Boolean?>(null) } // null = still listening, else: send when finished?
    val levels = remember { mutableStateListOf<Float>().apply { repeat(BARS) { add(0f) } } }
    fun join(a: String, b: String) = listOf(a, b).filter { it.isNotBlank() }.joinToString(" ")
    var delivered by remember { mutableStateOf(false) }
    val mic = remember { arrayOfNulls<Mic>(1) } // the app's own mic, while it pipes audio to the recogniser
    fun deliver(text: String) { if (!delivered) { delivered = true; onDone(text.trim(), finishing == true) } }

    LaunchedEffect(Unit) { while (true) { delay(1_000); seconds++ } }
    // The final pass on the last phrase normally lands well inside this; don't hang if it never comes.
    LaunchedEffect(finishing) { if (finishing != null) { delay(2_500); deliver(join(said, partial)) } }

    DisposableEffect(sr) {
        var live = true
        // The speaker's accent: the phone's language in the SIM's country (en-IN for an Indian SIM on an en-US phone).
        val country = context.getSystemService(TelephonyManager::class.java)?.simCountryIso?.uppercase().orEmpty()
        var language = if (country.length == 2) Locale(Locale.getDefault().language, country).toLanguageTag() else Locale.getDefault().toLanguageTag()
        // Android 13+: one continuous session that hands back a segment at each pause. Restarting after every
        // pause instead replays the "mic on" sound and drops whatever is said while it restarts.
        val segmented = Build.VERSION.SDK_INT >= 33
        val main = Handler(Looper.getMainLooper())
        fun bar(l: Float) { levels.removeAt(0); levels.add(l) }
        if (segmented) mic[0] = Mic.start { l -> main.post { if (live) bar(l) } }
        fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .apply {
                val own = mic[0]
                if (segmented && own != null) {
                    // One session that lasts exactly as long as the piped audio: it ends when the app closes the mic.
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, own.source)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
                    putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
                } else if (segmented) {
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15 * 60_000L) // until you stop it
                    // Punctuation and capitals, tuned for accuracy over speed.
                    putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
                } else {
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
                }
            }
        // A failing speech service must not be retried in a tight loop: each try reconnects the mic and stalls the
        // app. Reset it, wait longer each time, and give up after a few tries in a row with nothing heard.
        var failures = 0
        fun restart(after: Long = 0) = scope.launch {
            delay(after)
            if (live && finishing == null) { sr.cancel(); sr.startListening(intent()) }
        }
        fun retry() {
            if (++failures > 4) { error = "The phone's speech service keeps failing. Try again in a moment."; return }
            restart(500L shl failures)
        }
        fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { error = null }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { if (mic[0] == null) bar(((rmsdB + 2f) / 12f).coerceIn(0.06f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) { best(partialResults).takeIf { it.isNotBlank() }?.let { partial = it; failures = 0 } }
            override fun onResults(results: Bundle?) {
                said = join(said, best(results).ifBlank { partial })
                partial = ""
                if (finishing != null) deliver(said) else restart() // before Android 13: a pause ends a phrase, not the note
            }
            override fun onSegmentResults(segmentResults: Bundle) {
                said = join(said, best(segmentResults).ifBlank { partial })
                partial = ""
            }
            override fun onEndOfSegmentedSession() {
                if (finishing != null) deliver(join(said, partial)) else restart()
            }
            override fun onError(code: Int) {
                // The recogniser wouldn't take the app's audio: hand it the mic the old way.
                if (mic[0] != null && finishing == null && code != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    mic[0]?.close(); mic[0] = null
                    return restart(300).let { }
                }
                when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        if (finishing != null) deliver(join(said, partial)) else retry()
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> if (finishing != null) deliver(join(said, partial)) else retry()
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        // No model for the regional accent on this phone: fall back to the phone's own language once.
                        if (language != Locale.getDefault().toLanguageTag()) { language = Locale.getDefault().toLanguageTag(); restart(200) }
                        else error = "Speech recognition isn't available for ${Locale.getDefault().displayLanguage}"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> error = "Microphone access is off for PocketCode"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                        error = "The phone's speech service isn't reachable"
                    else -> error = "Couldn't hear that. Try again."
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        sr.startListening(intent())
        onDispose { live = false; mic[0]?.close(); sr.destroy() }
    }

    fun finish(send: Boolean) {
        finishing = send
        val own = mic[0]
        when {
            own != null -> own.close() // the pipe closes; the recogniser settles the rest and ends the session
            partial.isBlank() -> deliver(said)
            else -> sr.stopListening() // let the recogniser settle the last phrase
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(bottom = 6.dp), contentAlignment = Alignment.CenterStart) {
            when {
                error != null -> Text(error!!, style = MaterialTheme.typography.bodyLarge, color = c.error)
                said.isBlank() && partial.isBlank() -> Text("Listening…", style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                else -> Text(
                    buildAnnotatedString {
                        append(said)
                        if (partial.isNotBlank()) withStyle(SpanStyle(color = c.onSurfaceVariant)) { append(if (said.isBlank()) partial else " $partial") }
                    },
                    style = MaterialTheme.typography.bodyLarge, color = c.onSurface, maxLines = 6,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onCancel, modifier = Modifier.size(40.dp)) {
                Icon(rememberVectorPainter(Lucide.Trash2), "Discard", Modifier.size(20.dp), tint = c.error)
            }
            val pulse by rememberInfiniteTransition(label = "rec").animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dot")
            Box(Modifier.size(8.dp).alpha(pulse).background(c.error, CircleShape))
            Text("%d:%02d".format(seconds / 60, seconds % 60), fontFamily = Mono, style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            val bar = c.primary
            Canvas(Modifier.weight(1f).height(32.dp)) {
                // Newest level on the right, older ones scroll left, like a voice note being recorded.
                val step = size.width / BARS
                val w = (step * 0.55f).coerceAtMost(4.dp.toPx())
                levels.forEachIndexed { i, l ->
                    val h = (size.height * l).coerceAtLeast(w)
                    drawRoundRect(bar.copy(alpha = 0.35f + 0.65f * l), Offset(i * step + (step - w) / 2, (size.height - h) / 2), Size(w, h), CornerRadius(w / 2))
                }
            }
            IconButton(onClick = { finish(send = false) }, enabled = finishing == null, modifier = Modifier.size(40.dp)) {
                Icon(rememberVectorPainter(Lucide.Check), "Put the text in the box", Modifier.size(20.dp), tint = c.onSurfaceVariant)
            }
            FilledIconButton(onClick = { finish(send = true) }, enabled = finishing == null, modifier = Modifier.size(44.dp)) {
                Icon(rememberVectorPainter(Lucide.ArrowUp), "Send", Modifier.size(22.dp))
            }
        }
    }
}
