package br.com.lembrei.family

import android.content.Context
import android.security.keystore.*
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.security.*
import java.security.spec.*
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import br.com.lembrei.domain.RecoveryCrypto

class DeviceIdentity(private val context: Context) {
    private val file=AtomicFile(File(context.filesDir,"device-identity.enc"))
    private fun wrappingKey(): SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
        val existing=store.getKey("lembrei.identity.wrap",null) as? SecretKey
        if(existing!=null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("lembrei.identity.wrap",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    fun keys(): KeyPair = synchronized(identityLock) {
        if(!file.baseFile.exists()) {
            val pair=KeyPairGenerator.getInstance("RSA").apply {initialize(3072)}.generateKeyPair()
            persist(pair)
        }
        val bytes=file.readFully()
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,wrappingKey(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
        decode(cipher.doFinal(bytes.copyOfRange(12,bytes.size)))
    }
    private fun encode(pair:KeyPair)=JSONObject().put("public",b64(pair.public.encoded)).put("private",b64(pair.private.encoded)).toString().toByteArray()
    private fun decode(bytes:ByteArray):KeyPair {
        val json=JSONObject(bytes.toString(Charsets.UTF_8))
        val factory=KeyFactory.getInstance("RSA")
        return KeyPair(factory.generatePublic(X509EncodedKeySpec(unb64(json.getString("public")))),factory.generatePrivate(PKCS8EncodedKeySpec(unb64(json.getString("private")))))
    }
    private fun persist(pair:KeyPair) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,wrappingKey())
        val plain=encode(pair)
        try {
            val encrypted=cipher.iv+cipher.doFinal(plain)
            val out=file.startWrite()
            try {out.write(encrypted); file.finishWrite(out)} catch(e:Exception) {file.failWrite(out); throw e}
        } finally {plain.fill(0)}
    }
    fun id():String=fingerprint(keys().public)
    fun publicCode():String=b64(keys().public.encoded)
    fun recovery(password:CharArray):ByteArray {
        val plain=encode(keys())
        return try {RecoveryCrypto.seal(plain,password)} finally {plain.fill(0);password.fill('\u0000')}
    }
    fun recover(data:ByteArray,password:CharArray) = synchronized(identityLock) {
        check(!file.baseFile.exists()) {"Recuperação exige instalação limpa"}
        val plain=RecoveryCrypto.open(data,password)
        try {persist(decode(plain))} finally {plain.fill(0);password.fill('\u0000')}
    }
    companion object {
        private val identityLock=Any()
        fun b64(value:ByteArray):String=Base64.encodeToString(value,Base64.NO_WRAP)
        fun unb64(value:String):ByteArray {require(value.length<=16384); return Base64.decode(value,Base64.NO_WRAP)}
        fun publicKey(code:String):PublicKey=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(unb64(code)))
        fun fingerprint(key:PublicKey):String=MessageDigest.getInstance("SHA-256").digest(key.encoded).joinToString("") {"%02x".format(it)}
    }
}
