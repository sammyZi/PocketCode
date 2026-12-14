package dev.pocketcode.bridge

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PairingTest {
    @Test
    fun fiveWrongCodesLockCodesButNotTheQr() {
        val p = Pairing(Files.createTempDirectory("pair").resolve("bridge.json").toFile())
        repeat(5) { assertNull(p.pair(if (p.code == "000000") "111111" else "000000", "guesser")) }
        // Locked for a minute: even the right code is turned away.
        assertNull(p.pair(p.code, "guesser"))
        // The QR's token still pairs, and the link carries the public address.
        val link = p.link("https://192.168.1.2:8787", "PIN", "https://a-b.trycloudflare.com")
        assertTrue(link.endsWith("&r=https%3A%2F%2Fa-b.trycloudflare.com"))
        val token = link.substringAfter("&t=").substringBefore("&")
        assertNotNull(p.pair(token, "phone"))
    }
}
