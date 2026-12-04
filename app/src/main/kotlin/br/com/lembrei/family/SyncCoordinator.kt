package br.com.lembrei.family

import android.content.Context
import androidx.room.withTransaction
import br.com.lembrei.data.*
import br.com.lembrei.domain.SignedPacket
import kotlinx.coroutines.*
import org.json.JSONObject
import java.security.MessageDigest
import br.com.lembrei.routine.*

class SyncCoordinator(private val context:Context,private val db:LembreiDatabase) {
    private val identity=DeviceIdentity(context)
    private val grants=FamilyStore(context)
    suspend fun apply(sender:String,packet:ByteArray):ByteArray = withContext(Dispatchers.IO) {
        require(packet.size<=128*1024)
        val grant=grants.all().firstOrNull {it.id==sender && it.revokedAt==null} ?: error("Não autorizado")
        val plain=SignedPacket.open(packet,DeviceIdentity.publicKey(grant.publicCode),identity.keys().private,identity.id())
        val command=JSONObject(plain.toString(Charsets.UTF_8))
        val digest=commandDigest(plain)
        val id=command.getString("id");val counter=command.getLong("counter");val expiry=command.getLong("expiresAt")
        val sourceEpoch=command.optString("sourceEpoch","")
        require(sourceEpoch.length<=100)
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")) && counter>0)
        require(expiry>System.currentTimeMillis() && expiry<=System.currentTimeMillis()+300_000)
        val result=synchronized(FamilyStore.lock) {
            check(grants.all().any {it.id==sender && it.revokedAt==null})
            runBlocking {
                db.withTransaction {
                    val dataset=db.sync().sourceDataset() ?: SourceDataset(epoch=java.util.UUID.randomUUID().toString()).also {db.sync().save(it)}
                    val prior=db.sync().receipt(id)
                    if(prior!=null) {
                        check(prior.sender==sender && prior.counter==counter && prior.digest==digest)
                        return@withTransaction if(sourceEpoch==dataset.epoch)prior.result else "STALE_DATASET"
                    }
                    require(counter>(db.sync().lastCounter(sender) ?: 0)) {"Replay"}
                    val entity=command.getString("entityId")
                    val row=db.records().reminder(entity)
                    val status=when {
                        sourceEpoch!=dataset.epoch -> "STALE_DATASET"
                        command.getString("operation")=="UPDATE_SOURCE_PREFERENCES" -> {
                            require(entity=="preferences")
                            require(command.keys().asSequence().all {it in setOf("id","counter","expiresAt","sourceEpoch","entityId","baseRevision","operation","voice","images","largeText")})
                            require(command.get("baseRevision") is Int || command.get("baseRevision") is Long)
                            listOf("voice","images","largeText").forEach {require(command.get(it) is Boolean)}
                            SourceMetadataStore(context,db).mutatePreferences(command.getLong("baseRevision"),
                                Preferences(command.getBoolean("voice"),command.getBoolean("images"),command.getBoolean("largeText")),sender)
                        }
                        command.getString("operation")=="UPDATE_HELP_TIMEOUT" -> {
                            require(entity=="help-settings")
                            require(command.keys().asSequence().all {it in setOf("id","counter","expiresAt","sourceEpoch","entityId","baseRevision","operation","timeoutMs")})
                            listOf("baseRevision","timeoutMs").forEach {require(command.get(it) is Int || command.get(it) is Long)}
                            SourceMetadataStore(context,db).mutateHelpTimeout(command.getLong("baseRevision"),command.getLong("timeoutMs"),sender)
                        }
                        command.getString("operation")=="UPDATE_MEMORY_LABEL" -> {
                            require(command.keys().asSequence().all {it in setOf("id","counter","expiresAt","sourceEpoch","entityId","baseRevision","operation","title")})
                            require(command.get("title") is String)
                            require(command.get("baseRevision") is Int || command.get("baseRevision") is Long)
                            SourceMetadataStore(context,db).mutateMemory(entity,command.getLong("baseRevision"),command.getString("title"),sender)
                        }
                        command.getString("operation") in setOf("CREATE_ROUTINE","UPDATE_ROUTINE") -> {
                            require(command.keys().asSequence().all {it in setOf("id","counter","expiresAt","sourceEpoch","entityId","baseRevision","operation","draft")})
                            RoutineStore(context,db).mutate(entity,command.getLong("baseRevision"),RoutineJson.decode(command.getJSONObject("draft")),
                                command.getString("operation")=="CREATE_ROUTINE",sender)
                        }
                        command.getString("operation")!="UPDATE_REMINDER" -> "UNSUPPORTED"
                        row==null -> "NOT_FOUND"
                        row.revision!=command.getLong("baseRevision") -> "CONFLICT"
                        else -> {
                            require(command.keys().asSequence().all {it in setOf("id","counter","expiresAt","sourceEpoch","entityId","baseRevision","operation","title","notes")})
                            val title=command.getString("title");val notes=command.getString("notes")
                            require(title.length in 1..120 && notes.length<=2000)
                            if(db.routinePlans().get(row.planId)!=null) {
                                val routines=RoutineStore(context,db);val plan=checkNotNull(routines.current(row.planId))
                                check(routines.mutate(plan.id,plan.revision,plan.draft.copy(title=title,notes=notes),false,sender)=="ACK_APPLIED")
                            }
                            db.records().saveReminder(row.copy(title=title,notes=notes,revision=row.revision+1))
                            db.records().audit(Audit(actor=sender,action="REMOTE_UPDATE",entityId=entity))
                            "ACK_APPLIED"
                        }
                    }
                    db.sync().insert(SyncReceipt(id,sender,counter,status,System.currentTimeMillis(),digest))
                    status
                }
            }
        }
        if(result=="ACK_APPLIED")RoutineStore(context,db).reconcile()
        val response=JSONObject().put("id",id).put("counter",counter).put("digest",digest).put("sourceEpoch",sourceEpoch).put("result",result).toString().toByteArray()
        SignedPacket.seal(response,identity.keys().private,DeviceIdentity.publicKey(grant.publicCode),sender)
    }
}

internal fun commandDigest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
