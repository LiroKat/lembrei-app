package br.com.lembrei.domain
import java.security.KeyPairGenerator
import kotlin.test.*
class SignedPacketTest {
    @Test fun encryptedPacketAlsoRequiresTrustedOriginSignature() {
        val gen=KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val sender=gen.generateKeyPair(); val recipient=gen.generateKeyPair(); val attacker=gen.generateKeyPair()
        val plain="snapshot sintético".toByteArray()
        val packet=SignedPacket.seal(plain,sender.private,recipient.public,"admin1")
        assertContentEquals(plain,SignedPacket.open(packet,sender.public,recipient.private,"admin1"))
        val forged=SignedPacket.seal(plain,attacker.private,recipient.public,"admin1")
        assertFails {SignedPacket.open(forged,sender.public,recipient.private,"admin1")}
    }
    @Test fun passwordRecoveryRejectsWrongPasswordAndPreservesOriginal() {
        val key="private-key-fixture".toByteArray()
        val password="fixture-only-long-password".toCharArray()
        val sealed=RecoveryCrypto.seal(key,password)
        assertContentEquals(key,RecoveryCrypto.open(sealed,password))
        assertFails {RecoveryCrypto.open(sealed,"wrong".toCharArray())}
    }
}
