package br.com.lembrei.family

import android.content.Context
import androidx.room.withTransaction
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.data.Reminder
import br.com.lembrei.data.MemoryRecord
import br.com.lembrei.data.Preferences
import br.com.lembrei.domain.PacketTransport
import br.com.lembrei.domain.SignedPacket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.*

class SyncOutboxStore(private val context:Context,private val db:LembreiDatabase) {
    suspend fun queueSourcePreferencesUpdate(sourceCode:String,snapshot:SourceSettingsSnapshot,value:Preferences):SyncOutbox {
        require(snapshot.preferencesRevision>0)
        return queueMutation(sourceCode,"preferences",snapshot.preferencesRevision,"UPDATE_SOURCE_PREFERENCES",
            JSONObject().put("voice",value.voice).put("images",value.images).put("largeText",value.largeText),snapshot)
    }
    suspend fun queueHelpTimeoutUpdate(sourceCode:String,snapshot:SourceSettingsSnapshot,timeoutMs:Long):SyncOutbox {
        require(snapshot.helpRevision>0 && timeoutMs in 30_000..900_000)
        return queueMutation(sourceCode,"help-settings",snapshot.helpRevision,"UPDATE_HELP_TIMEOUT",JSONObject().put("timeoutMs",timeoutMs),snapshot)
    }
    suspend fun queueRoutineCreate(sourceCode:String,draft:RoutineDraft,entityId:String=UUID.randomUUID().toString()):SyncOutbox=
        queueRoutine(sourceCode,entityId,0,draft,"CREATE_ROUTINE")
    suspend fun queueRoutineUpdate(sourceCode:String,entry:RoutineEntry,draft:RoutineDraft):SyncOutbox=
        queueRoutine(sourceCode,entry.id,entry.revision,draft,"UPDATE_ROUTINE")
    suspend fun queueMemoryLabelUpdate(sourceCode:String,row:MemoryRecord,title:String):SyncOutbox {
        require(title.trim().length in 1..200 && title.length<=200 && row.revision>0)
        return queueMutation(sourceCode,row.id,row.revision,"UPDATE_MEMORY_LABEL",JSONObject().put("title",title.trim()))
    }
    private suspend fun queueRoutine(sourceCode:String,entityId:String,revision:Long,input:RoutineDraft,operation:String):SyncOutbox=
        queueMutation(sourceCode,entityId,revision,operation,JSONObject().put("draft",RoutineJson.encode(input.validated())))
    private suspend fun queueMutation(sourceCode:String,entityId:String,revision:Long,operation:String,payload:JSONObject,settings:SourceSettingsSnapshot?=null):SyncOutbox=withContext(Dispatchers.IO) {
        require(entityId.length in 1..150 && revision>=0)
        val source=DeviceIdentity.publicKey(sourceCode)
        require((source as java.security.interfaces.RSAPublicKey).modulus.bitLength()>=2048)
        val recipient=DeviceIdentity.fingerprint(source)
        db.withTransaction {
            val provenance=checkNotNull(db.sync().cacheSource()) {"Receba um backup autenticado da origem antes de editar"}
            check(provenance.sourceCode==sourceCode && provenance.epoch.length in 1..100) {"Origem não corresponde ao cache verificado"}
            settings?.let {
                check(it==db.sync().currentSettingsSnapshot() && it.sourceCode==provenance.sourceCode && it.epoch==provenance.epoch && it.snapshotAt==provenance.snapshotAt) {
                    "As configurações recebidas mudaram. Atualize e revise novamente."
                }
            }
            val counter=Math.addExact(db.sync().counter(recipient) ?: 0,1)
            val now=System.currentTimeMillis();val expiresAt=now+300_000;val id=UUID.randomUUID().toString()
            val envelope=JSONObject().put("id",id).put("counter",counter).put("expiresAt",expiresAt).put("sourceEpoch",provenance.epoch)
                .put("entityId",entityId).put("baseRevision",revision).put("operation",operation)
            payload.keys().forEach {key->envelope.put(key,payload.get(key))}
            val plain=envelope.toString().toByteArray()
            val command=SyncOutbox(id,recipient,sourceCode,counter,SignedPacket.seal(plain,identity.keys().private,source,recipient),
                commandDigest(plain),expiresAt,now,sourceEpoch=provenance.epoch)
            db.sync().save(SyncCounter(recipient,counter));db.sync().save(command);command
        }
    }
    private val identity=DeviceIdentity(context)
    suspend fun sendRemote(endpoint:String,sourceCode:String)=withContext(Dispatchers.IO) {
        deliveryLock.withLock {
            val recipient=DeviceIdentity.fingerprint(DeviceIdentity.publicKey(sourceCode))
            val session=RemoteSession(RemoteBrokerClient(endpoint,identity.keys()))
            for(command in db.sync().pending(recipient)) {
                check(command.sourceCode==sourceCode)
                if(command.expiresAt<=System.currentTimeMillis()) db.sync().save(command.copy(status="EXPIRED_UNCONFIRMED"))
                else session.sendRequest(sourceCode,command.packet,command.id)
            }
        }
    }
    suspend fun checkRemote(endpoint:String,sourceCode:String)=withContext(Dispatchers.IO) {
        deliveryLock.withLock {
            val recipient=DeviceIdentity.fingerprint(DeviceIdentity.publicKey(sourceCode))
            val session=RemoteSession(RemoteBrokerClient(endpoint,identity.keys()))
            for(command in db.sync().pending(recipient)) {
                check(command.sourceCode==sourceCode)
                val response=session.peekResponse(sourceCode,command.id)
                if(response!=null) {
                    acceptAcknowledgement(command,sourceCode,response.packet)
                    // An interrupted broker ACK may duplicate a response, but can never lose a committed application status.
                    session.acknowledgeResponse(response)
                } else if(command.expiresAt<=System.currentTimeMillis()) db.sync().save(command.copy(status="EXPIRED_UNCONFIRMED"))
            }
        }
    }

    // Callers must hold the native administrator session before queuing a signed mutation.
    suspend fun queueReminderUpdate(sourceCode:String,row:Reminder,title:String,notes:String):SyncOutbox = withContext(Dispatchers.IO) {
        require(title.trim().length in 1..120 && notes.length<=2000 && row.revision>0 && row.id.length in 1..150)
        val source=DeviceIdentity.publicKey(sourceCode)
        require((source as java.security.interfaces.RSAPublicKey).modulus.bitLength()>=2048)
        val recipient=DeviceIdentity.fingerprint(source)
        db.withTransaction {
            val provenance=checkNotNull(db.sync().cacheSource()) {"Receba um backup autenticado da origem antes de editar"}
            check(provenance.sourceCode==sourceCode && provenance.epoch.isNotBlank() && provenance.epoch.length<=100) {"Origem não corresponde ao cache verificado"}
            val counter=Math.addExact(db.sync().counter(recipient) ?: 0,1)
            val now=System.currentTimeMillis();val expiresAt=now+300_000
            val id=UUID.randomUUID().toString()
            val plain=JSONObject().put("id",id).put("counter",counter).put("expiresAt",expiresAt)
                .put("sourceEpoch",provenance.epoch)
                .put("entityId",row.id).put("baseRevision",row.revision).put("operation","UPDATE_REMINDER")
                .put("title",title.trim()).put("notes",notes).toString().toByteArray()
            val command=SyncOutbox(id,recipient,sourceCode,counter,
                SignedPacket.seal(plain,identity.keys().private,source,recipient),commandDigest(plain),expiresAt,now,sourceEpoch=provenance.epoch)
            db.sync().save(SyncCounter(recipient,counter))
            db.sync().save(command)
            command
        }
    }

    suspend fun dispatch(host:String,port:Int,sourceCode:String) = withContext(Dispatchers.IO) {
        deliveryLock.withLock {
            val source=DeviceIdentity.publicKey(sourceCode)
            val recipient=DeviceIdentity.fingerprint(source)
            for(command in db.sync().pending(recipient)) {
                check(command.sourceCode==sourceCode)
                if(command.expiresAt<=System.currentTimeMillis()) {
                    // shortcut: expired commands need manual reconciliation, never reissue a possibly applied mutation automatically.
                    db.sync().save(command.copy(status="EXPIRED_UNCONFIRMED"))
                    continue
                }
                val response=PacketTransport.exchange(host,port,identity.id(),command.packet)
                acceptAcknowledgement(command,sourceCode,response)
            }
        }
    }

    private suspend fun acceptAcknowledgement(command:SyncOutbox,sourceCode:String,response:ByteArray) {
        val plain=SignedPacket.open(response,DeviceIdentity.publicKey(sourceCode),identity.keys().private,identity.id())
        require(plain.size<=4096)
        val ack=JSONObject(plain.toString(Charsets.UTF_8))
        require(ack.getString("id")==command.id && ack.getLong("counter")==command.counter && ack.getString("digest")==command.digest && ack.getString("sourceEpoch")==command.sourceEpoch)
        val result=ack.getString("result")
        require(result in setOf("ACK_APPLIED","CONFLICT","NOT_FOUND","UNSUPPORTED","STALE_DATASET"))
        db.sync().save(command.copy(status=result))
    }

    companion object {private val deliveryLock=Mutex()}
}
