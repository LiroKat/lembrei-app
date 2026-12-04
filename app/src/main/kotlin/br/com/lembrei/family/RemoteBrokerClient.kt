package br.com.lembrei.family

import java.security.KeyPair
import java.security.Signature
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import br.com.lembrei.BuildConfig
import br.com.lembrei.domain.readBounded

data class RemoteMessage(val id:String,val sender:String,val requestId:String,val response:Boolean,val packet:ByteArray)

class RemoteBrokerClient(private val endpoint:String,private val keys:KeyPair) {
    private val ownId=DeviceIdentity.fingerprint(keys.public)
    private val base=URI(endpoint).also {
        require(it.scheme=="https" || (BuildConfig.DEBUG && it.scheme=="http" && it.host=="127.0.0.1")) {"HTTPS obrigatório"}
        require(!it.host.isNullOrBlank() && it.userInfo==null && it.query==null && it.fragment==null && it.port in -1..65535)
    }.toString().trimEnd('/')

    fun send(recipientCode:String,packet:ByteArray,requestId:String,response:Boolean=false):String {
        require(requestId.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        // shortcut: command/help packets only, large backups require a separately bounded chunk protocol.
        require(packet.size in 8..64*1024 && packet.copyOfRange(0,4).contentEquals(byteArrayOf(76,77,83,49)))
        val recipient=DeviceIdentity.fingerprint(DeviceIdentity.publicKey(recipientCode))
        val payload=JSONObject().put("requestId",requestId).put("response",response).put("packet",DeviceIdentity.b64(packet)).toString()
        val value=envelope(recipient,DeviceIdentity.b64(payload.toByteArray()))
        val result=post("envelopes",value,202)
        require(result.getString("status")=="QUEUED_NOT_DELIVERED")
        return "QUEUED_NOT_DELIVERED"
    }
    fun poll(trustedCodes:Collection<String>):List<RemoteMessage> {
        val trusted=trustedCodes.associateBy {DeviceIdentity.fingerprint(DeviceIdentity.publicKey(it))}
        require(trusted.size<=3)
        val rows=post("poll",envelope(ownId,"POLL"),200).getJSONArray("messages")
        require(rows.length()<=20)
        val messages=mutableListOf<RemoteMessage>()
        for(index in 0 until rows.length()) {
            val value=runCatching {rows.getJSONObject(index)}.getOrNull() ?: continue
            try {
            val sender=value.getString("sender")
            val source=DeviceIdentity.publicKey(checkNotNull(trusted[sender]) {"Origem não pareada"})
            require(value.getString("recipient")==ownId && value.getString("id").matches(Regex("[a-zA-Z0-9-]{1,80}")))
            val expiry=value.getLong("expiresAt");val now=System.currentTimeMillis()
            require(expiry>now && expiry<=now+300_000)
            val payload=value.getString("payload");val signature=value.getString("signature")
            require(payload.length<=131072 && signature.length<=2048)
            require(Signature.getInstance("SHA256withRSA").run {
                initVerify(source);update(signingBytes(value));verify(DeviceIdentity.unb64(signature))
            }) {"Mensagem não autenticada"}
            val decoded=android.util.Base64.decode(payload,android.util.Base64.NO_WRAP)
            require(decoded.size<=96*1024)
            val relay=JSONObject(decoded.toString(Charsets.UTF_8))
            val requestId=relay.getString("requestId");require(requestId.matches(Regex("[a-zA-Z0-9-]{1,80}")))
            require(relay.get("response") is Boolean)
            val encoded=relay.getString("packet");require(encoded.length<=90*1024)
            val packet=android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP)
            require(packet.size in 8..64*1024 && packet.copyOfRange(0,4).contentEquals(byteArrayOf(76,77,83,49)))
            messages+=RemoteMessage(value.getString("id"),sender,requestId,relay.getBoolean("response"),packet)
            } catch(_:Exception) {
                // Reject each envelope independently so a revoked or forged sender cannot block paired peers.
                val sender=value.optString("sender","");val id=value.optString("id","")
                if(value.optString("recipient","")==ownId && sender.matches(Regex("[a-f0-9]{64}")) && id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
                    runCatching {acknowledge(RemoteMessage(id,sender,"",false,byteArrayOf()))}
            }
        }
        return messages
    }
    fun acknowledge(message:RemoteMessage) {
        require(message.sender.matches(Regex("[a-f0-9]{64}")) && message.id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        require(post("ack",envelope(ownId,"${message.sender}:${message.id}"),200).getString("status")=="ACKNOWLEDGED")
    }
    private fun envelope(recipient:String,payload:String):JSONObject {
        val value=JSONObject().put("sender",ownId).put("recipient",recipient).put("id",UUID.randomUUID().toString())
            .put("expiresAt",System.currentTimeMillis()+120_000).put("payload",payload)
        val signature=Signature.getInstance("SHA256withRSA").run {initSign(keys.private);update(signingBytes(value));sign()}
        return value.put("signature",DeviceIdentity.b64(signature))
    }
    private fun signingBytes(value:JSONObject)=JSONArray().put(value.getString("sender")).put(value.getString("recipient"))
        .put(value.getString("id")).put(value.getLong("expiresAt")).put(value.getString("payload")).toString().toByteArray()

    private fun post(path:String,value:JSONObject,expected:Int):JSONObject {
        val bytes=value.toString().toByteArray();require(bytes.size<=150000)
        val connection=URI("$base/$path").toURL().openConnection() as HttpURLConnection
        try {
            connection.requestMethod="POST";connection.connectTimeout=10_000;connection.readTimeout=10_000
            connection.instanceFollowRedirects=false;connection.doOutput=true
            connection.setRequestProperty("Content-Type","application/json")
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use {it.write(bytes)}
            check(connection.responseCode==expected) {"O servidor não confirmou a operação"}
            return connection.inputStream.use {JSONObject(it.readBounded(3*1024*1024).toString(Charsets.UTF_8))}
        } finally {connection.disconnect()}
    }
}
