package dev.pocketcode.bridge

import io.ktor.network.tls.certificates.buildKeyStore
import io.ktor.network.tls.certificates.saveToFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.Base64

/**
 * The bridge's own self-signed certificate, made once and kept, so the pin in the pairing QR stays valid
 * across restarts. Phones trust exactly this key (§13); no CA is involved.
 */
object Tls {
    const val ALIAS = "pocketcode"

    // ponytail: fixed keystore password; the file lives in ~/.pocketcode beside anything that could hold a real one.
    const val PASSWORD = "pocketcode"

    fun keyStore(file: File): KeyStore {
        if (file.exists()) return KeyStore.getInstance("JKS").apply { file.inputStream().use { load(it, PASSWORD.toCharArray()) } }
        return buildKeyStore {
            certificate(ALIAS) {
                password = PASSWORD
                daysValid = 3650
                domains = listOf("localhost")
            }
        }.also { it.saveToFile(file, PASSWORD) }
    }

    /** SHA-256 of the certificate's public key (SPKI), base64url: what goes in the QR as `p=`. */
    fun pin(cert: Certificate): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))
}
