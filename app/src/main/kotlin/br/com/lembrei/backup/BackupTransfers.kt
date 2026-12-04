package br.com.lembrei.backup

import android.content.Context
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.domain.*
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File

object BackupTransfers {
    suspend fun confirmReceipt(context:Context,db:LembreiDatabase,sourceCode:String,file:File,remoteEndpoint:String?,host:String,port:String) {
        withContext(Dispatchers.IO) {
            if(remoteEndpoint==null)LanSession.confirmBackupReceipt(context,host,port.toInt(),sourceCode,file)
            else ResumableBackup(context,db,sourceCode,remoteChannel(context,remoteEndpoint,sourceCode)).confirmReceipt(file)
        }
    }
    suspend fun local(context:Context,db:LembreiDatabase,host:String,port:Int,sourceCode:String,authorize:suspend ()->Unit={}):File {
        val identity=DeviceIdentity(context)
        return ResumableBackup(context,db,sourceCode) {_,packet ->
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive();authorize()
                val response=PacketTransport.exchange(host,port,identity.id(),packet)
                currentCoroutineContext().ensureActive();authorize()
                response
            }
        }.receive()
    }
    suspend fun remote(context:Context,db:LembreiDatabase,endpoint:String,sourceCode:String,authorize:suspend ()->Unit={}):File=withContext(Dispatchers.IO) {
        ResumableBackup(context,db,sourceCode,remoteChannel(context,endpoint,sourceCode,authorize)).receive()
    }
    private fun remoteChannel(context:Context,endpoint:String,sourceCode:String,authorize:suspend ()->Unit={}):suspend (String,ByteArray)->ByteArray {
        val identity=DeviceIdentity(context);val source=DeviceIdentity.publicKey(sourceCode)
        val session=RemoteSession(RemoteBrokerClient(endpoint,identity.keys()))
        return {id,packet ->
            withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive();authorize()
            session.sendRequest(sourceCode,packet,id)
            val deadline=android.os.SystemClock.elapsedRealtime()+30_000
            var result:ByteArray?=null
            while(result==null && android.os.SystemClock.elapsedRealtime()<deadline) {
                currentCoroutineContext().ensureActive();authorize()
                val response=session.peekResponse(sourceCode,id)
                if(response==null) delay(250) else {
                    currentCoroutineContext().ensureActive();authorize()
                    require(response.packet.size<=64*1024)
                    val plain=SignedPacket.open(response.packet,source,identity.keys().private,identity.id())
                    require(plain.size<=48*1024 && JSONObject(plain.toString(Charsets.UTF_8)).getString("id")==id)
                    // Reads are repeatable by hash/offset if the process stops after acknowledging this envelope.
                    session.acknowledgeResponse(response);result=response.packet
                }
            }
            currentCoroutineContext().ensureActive();authorize()
            checkNotNull(result) {"Transferência interrompida; retome quando a origem estiver conectada"}
            }
        }
    }
}
