package br.com.lembrei.domain

import java.security.KeyPair
import java.security.PublicKey
import java.security.MessageDigest
import java.security.SecureRandom
import java.io.*

class PairingSession(private val source:KeyPair,private val admin:PublicKey,private val now:()->Long=System::currentTimeMillis) {
    private val issuedAt=now()
    private val expiresAt=Math.addExact(issuedAt,300_000)
    private val nonce=ByteArray(32).also(SecureRandom()::nextBytes)
    private var consumed=false
    private val payload=ByteArrayOutputStream().also {buffer -> DataOutputStream(buffer).use {out ->
        out.writeInt(1);out.writeUTF(fingerprint(source.public));out.writeUTF(fingerprint(admin))
        out.writeLong(issuedAt);out.writeLong(expiresAt);out.write(nonce)
    }}.toByteArray()
    @Synchronized fun challenge():ByteArray {
        check(!consumed && now() in issuedAt until expiresAt)
        return SignedPacket.seal(payload,source.private,admin,fingerprint(admin))
    }
    @Synchronized fun consume(response:ByteArray) {
        check(!consumed && now() in issuedAt until expiresAt)
        require(response.size<=16384)
        val proof=SignedPacket.open(response,admin,source.private,fingerprint(source.public))
        require(MessageDigest.isEqual(payload,proof)) {"Resposta de outro convite"}
        consumed=true
    }
    companion object {
        private fun fingerprint(key:PublicKey)=MessageDigest.getInstance("SHA-256").digest(key.encoded).joinToString("") {"%02x".format(it)}
        fun respond(challenge:ByteArray,source:PublicKey,admin:KeyPair,now:Long):ByteArray {
            require(challenge.size<=16384)
            val plain=SignedPacket.open(challenge,source,admin.private,fingerprint(admin.public))
            require(plain.size<=512)
            DataInputStream(ByteArrayInputStream(plain)).use {input ->
                require(input.readInt()==1 && input.readUTF()==fingerprint(source) && input.readUTF()==fingerprint(admin.public))
                val issued=input.readLong();val expires=input.readLong()
                require(issued>=0 && expires==Math.addExact(issued,300_000) && now in issued until expires)
                ByteArray(32).also(input::readFully)
                require(input.read()==-1)
            }
            return SignedPacket.seal(plain,admin.private,source,fingerprint(source))
        }
    }
}
