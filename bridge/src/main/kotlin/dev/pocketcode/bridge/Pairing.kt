package dev.pocketcode.bridge

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.pocketcode.protocol.ProtocolJson
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

@Serializable
data class Device(val name: String, val tokenHash: String, val pairedAt: String)

@Serializable
data class BridgeState(val devices: List<Device> = emptyList())

/**
 * One-time pairing token (shown as a QR) exchanged for a long-lived device token.
 * Only SHA-256 hashes of device tokens are stored on disk.
 */
class Pairing(private val file: File) {
    @Volatile private var state: BridgeState =
        if (file.exists()) ProtocolJson.decodeFromString(BridgeState.serializer(), file.readText()) else BridgeState()

    @Volatile var pairToken: String = newToken(); private set
    /** Six digits for phones that found the bridge on the network instead of scanning the QR. */
    @Volatile var code: String = newCode(); private set
    @Volatile private var pairTokenIssuedAt = System.currentTimeMillis()
    private var wrongCodes = 0
    /** After five wrong codes, codes aren't accepted for a minute: with the computer on the internet, guessing stays hopeless. */
    private var codesLockedUntil = 0L

    val devices get() = state.devices
    /** When the current QR and code were made: they work for 10 minutes. */
    val issuedAt get() = pairTokenIssuedAt

    fun rotatePairToken() {
        pairToken = newToken()
        code = newCode()
        wrongCodes = 0
        pairTokenIssuedAt = System.currentTimeMillis()
    }

    /**
     * Returns a device token, or null if the QR token / six-digit code is wrong or older than 10 minutes.
     * Five wrong codes burn the code (a new one is printed), so guessing 1 in 10^6 isn't practical.
     */
    @Synchronized
    fun pair(token: String, deviceName: String): String? {
        val fresh = System.currentTimeMillis() - pairTokenIssuedAt < 10 * 60_000
        val qr = MessageDigest.isEqual(token.toByteArray(), pairToken.toByteArray())
        val digits = token.filter(Char::isDigit)
        val locked = System.currentTimeMillis() < codesLockedUntil
        val byCode = !locked && digits.length == 6 && MessageDigest.isEqual(digits.toByteArray(), code.toByteArray())
        if (!qr && !locked && digits.length == 6 && !byCode && ++wrongCodes >= 5) {
            code = newCode(); wrongCodes = 0; codesLockedUntil = System.currentTimeMillis() + 60_000
            event(Style.bad("✗") + " Too many wrong codes. New code: " + Style.code(spaced(code)))
        }
        if (!fresh || !(qr || byCode)) return null
        rotatePairToken() // one-time
        val deviceToken = newToken()
        state = state.copy(devices = state.devices + Device(deviceName.take(64), hash(deviceToken), java.time.Instant.now().toString()))
        save()
        return deviceToken
    }

    fun isAuthorized(deviceToken: String?): Boolean {
        if (deviceToken.isNullOrBlank()) return false
        val h = hash(deviceToken)
        return state.devices.any { MessageDigest.isEqual(it.tokenHash.toByteArray(), h.toByteArray()) }
    }

    @Synchronized
    fun revoke(name: String): Boolean {
        val before = state.devices.size
        state = state.copy(devices = state.devices.filterNot { it.name == name })
        save()
        return state.devices.size < before
    }

    /** The QR payload: bridge URL, one-time token, and the pin of the bridge's TLS key. */
    fun link(baseUrl: String, pin: String, remote: String? = null): String =
        "pocketcode://pair?u=${URLEncoder.encode(baseUrl, Charsets.UTF_8)}&t=$pairToken&p=$pin" + (remote?.let { "&r=" + URLEncoder.encode(it, Charsets.UTF_8) } ?: "")

    private fun save() {
        file.parentFile.mkdirs()
        file.writeText(ProtocolJson.encodeToString(BridgeState.serializer(), state))
    }

    companion object {
        private val random = SecureRandom()

        fun newCode(): String = random.nextInt(1_000_000).toString().padStart(6, '0')

        fun spaced(code: String) = code.chunked(3).joinToString(" ")

        fun newToken(): String = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

        fun hash(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Renders a QR code with half-block characters, two modules per text row. */
        fun qr(text: String): String {
            val m = QRCodeWriter().encode(
                text,
                BarcodeFormat.QR_CODE,
                0,
                0,
                mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L),
            )
            return buildString {
                for (y in 0 until m.height step 2) {
                    for (x in 0 until m.width) {
                        val top = m[x, y]
                        val bottom = y + 1 < m.height && m[x, y + 1]
                        // Light modules print as blocks so the code reads on dark terminals.
                        append(
                            when {
                                !top && !bottom -> '█'
                                !top -> '▀'
                                !bottom -> '▄'
                                else -> ' '
                            },
                        )
                    }
                    append('\n')
                }
            }
        }
    }
}
