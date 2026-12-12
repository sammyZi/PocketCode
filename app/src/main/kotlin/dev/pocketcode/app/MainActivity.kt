package dev.pocketcode.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
    data class Pair(val url: String, val token: String) : Pending
    data class Open(val serverId: String, val sessionId: String) : Pending
}

class MainActivity : FragmentActivity() {
    private val pending = MutableStateFlow<Pending?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        preferFastestRefreshRate()
        handle(intent)
        val auth = Auth { reason, onOk -> authenticate(reason, onOk) }
        setContent {
            val prefs by app.store.prefs.collectAsState(initial = Prefs())
            PocketTheme(prefs.theme, prefs.dynamicColor, prefs.palette) {
                CompositionLocalProvider(LocalAuth provides auth) { AppNav(pending) }
            }
        }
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
        if (data?.scheme == "pocketcode" && data.host == "pair") {
            val url = data.getQueryParameter("u")
            val token = data.getQueryParameter("t")
            if (url != null && token != null) pending.value = Pending.Pair(url, token)
        }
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
