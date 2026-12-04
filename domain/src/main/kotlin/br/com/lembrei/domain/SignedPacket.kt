package br.com.lembrei.domain
import java.security.*
import java.io.*
import javax.crypto.*
import javax.crypto.spec.*
object SignedPacket {
    fun seal(data:ByteArray,sender:PrivateKey,recipient:PublicKey,id:String):ByteArray {
        val ciphertext=BackupCrypto.seal(data,recipient,id)
        val signature=Signature.getInstance("SHA256withRSA").run { initSign(sender); update(ciphertext); sign() }
        return ByteArrayOutputStream().also { buffer -> DataOutputStream(buffer).use { out ->
            out.writeInt(0x4c4d5331); out.writeInt(signature.size); out.write(signature); out.write(ciphertext)
        } }.toByteArray()
    }
    fun open(data:ByteArray,sender:PublicKey,recipient:PrivateKey,id:String):ByteArray {
        require(data.size in 1..(64*1024*1024+16384))
        return DataInputStream(ByteArrayInputStream(data)).use { input ->
            require(input.readInt()==0x4c4d5331)
            val size=input.readInt(); require(size in 256..1024)
            val signature=ByteArray(size).also(input::readFully)
            val ciphertext=input.readBytes()
            val valid=Signature.getInstance("SHA256withRSA").run { initVerify(sender); update(ciphertext); verify(signature) }
            require(valid) { "Origem não autenticada" }
            BackupCrypto.open(ciphertext,recipient,id)
        }
    }
}
object RecoveryCrypto {
    private fun key(password:CharArray,salt:ByteArray):ByteArray {
        val spec=PBEKeySpec(password,salt,600_000,256)
        return try {SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded} finally {spec.clearPassword()}
    }
    fun seal(data:ByteArray,password:CharArray):ByteArray {
        require(password.size>=16 && data.size<=16384)
        val salt=ByteArray(16).also(SecureRandom()::nextBytes)
        val nonce=ByteArray(12).also(SecureRandom()::nextBytes)
        val key=key(password,salt)
        try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce))
            cipher.updateAAD("Lembrei/recovery/v1".toByteArray())
            return byteArrayOf(76,82,67,49)+salt+nonce+cipher.doFinal(data)
        } finally {key.fill(0)}
    }
    fun open(data:ByteArray,password:CharArray):ByteArray {
        require(data.size in 48..16432 && data.copyOfRange(0,4).contentEquals(byteArrayOf(76,82,67,49)))
        val key=key(password,data.copyOfRange(4,20))
        try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,data.copyOfRange(20,32)))
            cipher.updateAAD("Lembrei/recovery/v1".toByteArray())
            return cipher.doFinal(data.copyOfRange(32,data.size))
        } finally {key.fill(0)}
    }
}
