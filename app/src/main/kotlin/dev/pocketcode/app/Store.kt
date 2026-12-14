package dev.pocketcode.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.pocketcode.protocol.ProtocolJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A paired bridge. The device token is only ever stored encrypted (FR-5.7). */
@Serializable
/** [pin]: SHA-256 of the bridge's TLS public key from the pairing QR; the only key this phone trusts for it. */
/**
 * A paired computer. [direct] = OpenCode 2.x itself (paired with `opencode pair`, token used as its server password);
 * otherwise a PocketCode bridge (bearer device token, TLS pinned by [pin]).
 */
/** [remote]: the bridge's public address (a Cloudflare tunnel) for when [url], on its Wi-Fi, can't be reached. */
data class Server(val id: String, val name: String, val url: String, val tokenEnc: String, val pin: String? = null, val direct: Boolean = false, val remote: String? = null)

private val Context.dataStore by preferencesDataStore("pocketcode")
private val SERVERS = stringPreferencesKey("servers")
private val THEME = stringPreferencesKey("theme")
private val APP_FILTER = stringPreferencesKey("sessions.app")
private val DYNAMIC = booleanPreferencesKey("dynamic")
private val ONBOARDED = booleanPreferencesKey("onboarded")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Prefs(val theme: ThemeMode = ThemeMode.SYSTEM, val dynamicColor: Boolean = false, val onboarded: Boolean = false)

class Store(private val context: Context) {
    val servers: Flow<List<Server>> = context.dataStore.data.map { decode(it[SERVERS]) }

    val prefs: Flow<Prefs> = context.dataStore.data.map { p ->
        Prefs(
            theme = p[THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            dynamicColor = p[DYNAMIC] ?: false,
            onboarded = p[ONBOARDED] ?: false,
        )
    }

    suspend fun setTheme(mode: ThemeMode) { context.dataStore.edit { it[THEME] = mode.name } }
    suspend fun setDynamicColor(on: Boolean) { context.dataStore.edit { it[DYNAMIC] = on } }
    suspend fun setOnboarded(done: Boolean = true) { context.dataStore.edit { it[ONBOARDED] = done } }

    suspend fun add(server: Server) {
        // Pairing the same computer again (its IP changed, or a new code) replaces its entry and keeps the id, so pins,
        // folded folders and cached chats stay; OpenCode (direct) and a bridge on one computer are separate entries.
        context.dataStore.edit { p ->
            val all = decode(p[SERVERS])
            val same = { s: Server -> s.url == server.url || (s.name == server.name && s.direct == server.direct) }
            val keep = all.firstOrNull(same)?.id ?: server.id
            p[SERVERS] = encode(all.filterNot(same) + server.copy(id = keep))
        }
    }

    /** A paired bridge answered at a new address (the computer's IP changed): same entry, same token, new URL. */
    suspend fun moved(id: String, url: String) {
        context.dataStore.edit { p -> p[SERVERS] = encode(decode(p[SERVERS]).map { if (it.id == id) it.copy(url = url) else it }) }
    }

    /** The bridge opened a new public address: kept for next time this phone is away from its Wi-Fi. */
    suspend fun setRemote(id: String, remote: String) {
        context.dataStore.edit { p -> p[SERVERS] = encode(decode(p[SERVERS]).map { if (it.id == id) it.copy(remote = remote) else it }) }
    }

    suspend fun remove(id: String) {
        context.dataStore.edit { p -> p[SERVERS] = encode(decode(p[SERVERS]).filterNot { it.id == id }) }
    }

    /** Marks kept on this phone for sessions: [kind] is pinned, unread or muted; keys are "serverId/sessionId". */
    fun marks(kind: String): Flow<Set<String>> = context.dataStore.data.map { it[stringSetPreferencesKey("marks.$kind")].orEmpty() }

    suspend fun mark(kind: String, key: String, on: Boolean) {
        val k = stringSetPreferencesKey("marks.$kind")
        context.dataStore.edit { p -> p[k] = p[k].orEmpty().let { if (on) it + key else it - key } }
    }

    /** Which app's sessions the Sessions tab shows: "all" or a CodingApp id. Kept across launches. */
    val appFilter: Flow<String> = context.dataStore.data.map { it[APP_FILTER] ?: "all" }

    suspend fun setAppFilter(id: String) { context.dataStore.edit { it[APP_FILTER] = id } }

    private fun decode(s: String?): List<Server> = s?.let { ProtocolJson.decodeFromString<List<Server>>(it) } ?: emptyList()
    private fun encode(list: List<Server>) = ProtocolJson.encodeToString(list)
}

/** AES-GCM with a non-exportable key in the Android Keystore. */
object Vault {
    private const val ALIAS = "pocketcode.tokens"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(enc: String): String {
        val bytes = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        return String(c.doFinal(bytes, 12, bytes.size - 12))
    }
}
