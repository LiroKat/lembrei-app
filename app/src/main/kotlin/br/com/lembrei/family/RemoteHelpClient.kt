package br.com.lembrei.family

import android.content.Context
import br.com.lembrei.domain.SignedPacket
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

class RemoteHelpClient(private val context:Context,private val endpoint:String) {
    suspend fun poll(sourceCode:String):List<HelpCall> {
        val rows=exchange(sourceCode,"HELP_POLL",null).getJSONArray("calls")
        require(rows.length()<=20)
        return (0 until rows.length()).map {helpCall(rows.getJSONObject(it))}
    }
    suspend fun received(sourceCode:String,id:String):HelpCall=helpCall(exchange(sourceCode,"HELP_RECEIVED",id))
    suspend fun accept(sourceCode:String,id:String):HelpCall=helpCall(exchange(sourceCode,"HELP_ACCEPT",id))
    suspend fun resolve(sourceCode:String,id:String):HelpCall=helpCall(exchange(sourceCode,"HELP_RESOLVE",id))

    private suspend fun exchange(sourceCode:String,operation:String,requestId:String?):JSONObject=withContext(Dispatchers.IO) {
        requestId?.let {require(it.matches(Regex("[a-zA-Z0-9-]{1,80}")))}
        val identity=DeviceIdentity(context);val source=DeviceIdentity.publicKey(sourceCode)
        val id=UUID.randomUUID().toString()
        val command=JSONObject().put("id",id).put("expiresAt",System.currentTimeMillis()+120_000).put("operation",operation)
        requestId?.let {command.put("requestId",it)}
        val packet=SignedPacket.seal(command.toString().toByteArray(),identity.keys().private,source,DeviceIdentity.fingerprint(source))
        val session=RemoteSession(RemoteBrokerClient(endpoint,identity.keys()))
        session.sendRequest(sourceCode,packet,id)
        val deadline=android.os.SystemClock.elapsedRealtime()+30_000
        while(android.os.SystemClock.elapsedRealtime()<deadline) {
            currentCoroutineContext().ensureActive()
            val response=session.peekResponse(sourceCode,id)
            if(response!=null) {
                val plain=SignedPacket.open(response.packet,source,identity.keys().private,identity.id());require(plain.size<=32*1024)
                val value=JSONObject(plain.toString(Charsets.UTF_8));require(value.getString("id")==id)
                val result=value.getJSONObject("help")
                // Validate the authoritative state before consuming its broker response.
                if(operation=="HELP_POLL") {
                    val rows=result.getJSONArray("calls");require(rows.length()<=20)
                    for(index in 0 until rows.length())helpCall(rows.getJSONObject(index))
                } else helpCall(result)
                session.acknowledgeResponse(response)
                return@withContext result
            }
            delay(1000)
        }
        error("Resultado ainda não confirmado; consulte novamente antes de repetir a ação")
    }
}
