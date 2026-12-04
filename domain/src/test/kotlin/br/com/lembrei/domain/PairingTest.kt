package br.com.lembrei.domain

import java.security.KeyPairGenerator
import kotlin.test.*

class PairingTest {
    private fun keys()=KeyPairGenerator.getInstance("RSA").apply {initialize(2048)}.generateKeyPair()
    @Test fun proofIsBoundToBothDevicesAndCanOnlyBeConsumedOnce() {
        val source=keys();val admin=keys();val stranger=keys()
        val session=PairingSession(source,admin.public) {1000}
        val challenge=session.challenge()
        assertFails {PairingSession.respond(challenge,source.public,stranger,1000)}
        assertFails {PairingSession.respond(challenge,stranger.public,admin,1000)}
        val proof=PairingSession.respond(challenge,source.public,admin,1000)
        assertFails {session.consume(proof.copyOf().also {it[it.lastIndex]=(it.last().toInt() xor 1).toByte()})}
        val other=PairingSession(source,admin.public) {1000}
        assertFails {other.consume(proof)}
        session.consume(proof)
        assertFails {session.consume(proof)}
    }
    @Test fun expiredOrDelayedConsentCannotAuthorizeAccess() {
        val source=keys();val admin=keys();var now=1000L
        val session=PairingSession(source,admin.public) {now}
        val challenge=session.challenge()
        val proof=PairingSession.respond(challenge,source.public,admin,now)
        assertFails {PairingSession.respond(challenge,source.public,admin,301000)}
        now=301000
        assertFails {session.consume(proof)}
    }
}
