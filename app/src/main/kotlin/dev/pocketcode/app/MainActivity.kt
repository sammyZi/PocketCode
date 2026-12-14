package dev.pocketcode.app

import dev.pocketcode.protocol.ProtocolJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import dev.pocketcode.app.ui.AppNav
import dev.pocketcode.app.ui.Auth
import dev.pocketcode.app.ui.LocalAuth
import dev.pocketcode.app.ui.PocketTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A notification tap or pairing link the UI still has to act on. */
sealed interface Pending {
    /** From the bridge QR: its https URL, a one-time token, and the pin of its TLS key. */
    /** [direct] = OpenCode 2.x itself, paired with `opencode pair`: [token] is its one-time code, [urls] its addresses. */
    data class Pair(val url: String, val token: String, val pin: String?, val name: String? = null, val direct: Boolean = false, val urls: List<String> = listOf(url), val remote: String? = null) : Pending
    data class Open(val serverId: String, val sessionId: String) : Pending
    /** A session someone shared from their computer: https://<host>/s/<token>. */
    data class Share(val url: String) : Pending
}

class MainActivity : FragmentActivity() {
    private val pending = MutableStateFlow<Pending?>(null)

    // Paired bridges live on the LAN; without this Android 17+ blocks the connection, so ask when there's one to reach.
    private val askLan = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) app.connectAll() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        preferFastestRefreshRate()
        handle(intent)
        if (!hasLocalNetwork()) lifecycleScope.launch { if (app.store.servers.first().isNotEmpty()) askLan.launch(LOCAL_NETWORK) }
        val auth = Auth { reason, onOk -> authenticate(reason, onOk) }
        holdSplash(cold = savedInstanceState == null)
        setContent {
            val prefs by app.store.prefs.collectAsState(initial = Prefs())
            PocketTheme(prefs.theme, prefs.dynamicColor) {
                CompositionLocalProvider(LocalAuth provides auth) { AppNav(pending) }
                FollowMovedBridges()
            }
        }
    }

    /**
     * Keeps the splash up for 0.6 s on a cold start by holding back the first frame (the system splash on Android 12+,
     * the splash window background before that), then swaps the background to a plain colour so the logo can't show
     * through later fades.
     */
    private fun holdSplash(cold: Boolean) {
        val until = android.os.SystemClock.uptimeMillis() + if (cold) 600 else 0
        val content = findViewById<android.view.View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (android.os.SystemClock.uptimeMillis() < until) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                window.setBackgroundDrawableResource(R.color.splash_background)
                return true
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        app.connectAll()
        lifecycleScope.launch { if (app.store.servers.first().isNotEmpty()) ConnectionService.start(this@MainActivity) }
    }

    /** Ask for the display's fastest mode at the current resolution (90/120/144 Hz panels default lower to save power). */
    private fun preferFastestRefreshRate() {
        val display = ContextCompat.getDisplayOrDefault(this)
        val current = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun handle(intent: Intent?) {
        val data: Uri? = intent?.data
        parsePairLink(data?.toString())?.let { pending.value = it }
        dev.pocketcode.app.ui.parseShareLink(data?.toString())?.let { pending.value = Pending.Share(it) }
        val server = intent?.getStringExtra(PocketApp.EXTRA_SERVER)
        val session = intent?.getStringExtra(PocketApp.EXTRA_SESSION)
        if (server != null && session != null) pending.value = Pending.Open(server, session)
    }

    /** Biometric or screen-lock check. Phones with no screen lock can't prove anything, so they pass. */
    private fun authenticate(reason: String, onOk: () -> Unit) {
        val authenticators = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) return onOk()
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Confirm destructive action")
                .setSubtitle(reason)
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }
}

/**
 * `pocketcode://pair?u=<https bridge url>&t=<one-time token>&p=<key pin>`, as the bridge prints it, or from
 * `opencode pair` its link `http(s)://<host>:<port>/auth/connect/<code>` or its QR `{"code":…,"urls":[…]}`
 * (every address the computer has on the network); anything else is null.
 */
fun parsePairLink(text: String?): Pending.Pair? {
    val t = text?.trim() ?: return null
    if (t.startsWith("{")) return runCatching {
        val o = ProtocolJson.parseToJsonElement(t).jsonObject
        val urls = o["urls"]!!.jsonArray.map { it.jsonPrimitive.content.trimEnd('/') }.filter { it.startsWith("http://") || it.startsWith("https://") }
        Pending.Pair(urls.first(), o["code"]!!.jsonPrimitive.content, null, Uri.parse(urls.first()).host, direct = true, urls = urls)
    }.getOrNull()
    val parsed = runCatching { Uri.parse(t) }.getOrNull() ?: return null
    if ((parsed.scheme == "http" || parsed.scheme == "https") && parsed.path.orEmpty().contains("/auth/connect/") && parsed.lastPathSegment != "connect") {
        return Pending.Pair(t.substringBefore("/auth/connect/"), parsed.lastPathSegment!!, null, parsed.host, direct = true)
    }
    val uri = parsed.takeIf { it.scheme == "pocketcode" && it.host == "pair" } ?: return null
    val url = uri.getQueryParameter("u")?.takeIf { it.startsWith("https://") } ?: return null
    val token = uri.getQueryParameter("t")?.takeIf { it.isNotBlank() } ?: return null
    return Pending.Pair(url, token, uri.getQueryParameter("p")?.takeIf { it.isNotBlank() }, remote = uri.getQueryParameter("r")?.takeIf { it.startsWith("https://") })
}
