package br.com.lembrei.domain

import kotlin.test.*
import java.security.KeyPairGenerator

class BackupTest {
    @Test fun eachOfThreeIndependentRecipientsRestoresAndOthersCannot() {
        val keys = List(3) { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
        val original = "agenda sintética; áudio; histórico".toByteArray()
        keys.forEachIndexed { i, key ->
            val encrypted = BackupCrypto.seal(original, key.public, "admin$i")
            assertContentEquals(original, BackupCrypto.open(encrypted, key.private, "admin$i"))
            assertFails { BackupCrypto.open(encrypted, keys[(i+1)%3].private, "admin$i") }
            assertFails { BackupCrypto.open(encrypted, key.private, "outra-identidade") }
        }
    }
    @Test fun tamperingAndTruncationAreRejected() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val encrypted = BackupCrypto.seal(byteArrayOf(1,2,3), key.public, "admin")
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertFails { BackupCrypto.open(encrypted, key.private, "admin") }
        assertFails { BackupCrypto.open(encrypted.copyOf(5), key.private, "admin") }
    }
}
