package br.com.lembrei.domain

import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.io.*
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

object BackupCrypto {
    private const val MAX_BYTES = 64 * 1024 * 1024
    private val oaep = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
    private fun aad(id: String) = "Lembrei/backup/v1/$id".toByteArray(Charsets.UTF_8)
    fun seal(data: ByteArray, recipient: PublicKey, recipientId: String): ByteArray {
        require(data.size <= MAX_BYTES && recipientId.length in 1..128)
        val random = SecureRandom()
        val key = ByteArray(32).also(random::nextBytes)
        try {
            val nonce = ByteArray(12).also(random::nextBytes)
            val aes = Cipher.getInstance("AES/GCM/NoPadding")
            aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            aes.updateAAD(aad(recipientId))
            val ciphertext = aes.doFinal(data)
            val rsa = Cipher.getInstance("RSA/ECB/OAEPPadding")
            rsa.init(Cipher.ENCRYPT_MODE, recipient, oaep)
            val wrapped = rsa.doFinal(key)
            return ByteArrayOutputStream().also { output ->
                DataOutputStream(output).use { out ->
                    out.writeInt(0x4c4d4231); out.writeInt(wrapped.size); out.write(wrapped)
                    out.write(nonce); out.writeInt(ciphertext.size); out.write(ciphertext)
                }
            }.toByteArray()
        } finally { key.fill(0) }
    }
    fun open(data: ByteArray, recipient: PrivateKey, recipientId: String): ByteArray {
        require(data.size <= MAX_BYTES + 8192 && recipientId.length in 1..128)
        return DataInputStream(ByteArrayInputStream(data)).use { input ->
            require(input.readInt() == 0x4c4d4231) { "Formato incompatível" }
            val keySize = input.readInt(); require(keySize in 256..1024)
            val wrapped = ByteArray(keySize).also(input::readFully)
            val nonce = ByteArray(12).also(input::readFully)
            val length = input.readInt(); require(length in 16..MAX_BYTES + 16 && length == input.available())
            val ciphertext = ByteArray(length).also(input::readFully)
            val rsa = Cipher.getInstance("RSA/ECB/OAEPPadding")
            rsa.init(Cipher.DECRYPT_MODE, recipient, oaep)
            val key = rsa.doFinal(wrapped)
            try {
                require(key.size == 32)
                val aes = Cipher.getInstance("AES/GCM/NoPadding")
                aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                aes.updateAAD(aad(recipientId))
                aes.doFinal(ciphertext)
            } finally { key.fill(0) }
        }
    }
}
