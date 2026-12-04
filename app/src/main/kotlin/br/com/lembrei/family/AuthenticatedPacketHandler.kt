package br.com.lembrei.family
import android.content.Context
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.domain.*
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.backup.BackupChunks
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import android.util.AtomicFile
import androidx.room.withTransaction

class AuthenticatedPacketHandler(context:Context,private val db:LembreiDatabase,private val allowBackup:Boolean=true) {
    private val identity=DeviceIdentity(context)
    private val grants=FamilyStore(context)
    private val backup=BackupStore(context,db)
    private val sync=SyncCoordinator(context,db)
    private val help=HelpStore(context,db)
    private val chunks=BackupChunks(context,db)
    fun handle(sender:String,packet:ByteArray):ByteArray {
        require(packet.size<=128*1024)
        val grant=grants.all().firstOrNull {it.id==sender && it.revokedAt==null} ?: error("Não autorizado")
        val plain=SignedPacket.open(packet,DeviceIdentity.publicKey(grant.publicCode),identity.keys().private,identity.id())
        val command=JSONObject(plain.toString(Charsets.UTF_8))
        val expiry=command.getLong("expiresAt")
        require(expiry>System.currentTimeMillis() && expiry<=System.currentTimeMillis()+300000)
        return if(command.getString("operation") in setOf("BACKUP_DESCRIBE","BACKUP_CHUNK")) {
            val id=command.getString("id");require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
            val payload=runBlocking {
                if(command.getString("operation")=="BACKUP_DESCRIBE") chunks.describe(sender,command.optString("hash","").ifEmpty {null},id,commandDigest(plain))
                else JSONObject().put("hash",command.getString("hash")).put("offset",command.getLong("offset"))
                    .put("chunk",DeviceIdentity.b64(chunks.read(sender,command.getString("hash"),command.getLong("offset"))))
            }
            check(grants.all().any {it.id==sender && it.revokedAt==null})
            SignedPacket.seal(JSONObject().put("id",id).put("backup",payload).toString().toByteArray(),identity.keys().private,DeviceIdentity.publicKey(grant.publicCode),sender)
        } else if(command.getString("operation") in setOf("HELP_POLL","HELP_RECEIVED","HELP_ACCEPT","HELP_RESOLVE")) {
            val requestId=command.getString("id");require(requestId.matches(Regex("[a-zA-Z0-9-]{1,80}")))
            val payload=runBlocking {
                when(command.getString("operation")) {
                    "HELP_POLL" -> JSONObject().put("calls",JSONArray().also {array->help.poll(sender).forEach {array.put(it.toJson())}})
                    "HELP_RECEIVED" -> help.received(command.getString("requestId"),sender).toJson()
                    "HELP_ACCEPT" -> help.accept(command.getString("requestId"),sender).toJson()
                    else -> help.resolve(command.getString("requestId"),sender).toJson()
                }
            }
            check(grants.all().any {it.id==sender && it.revokedAt==null})
            val response=JSONObject().put("id",requestId).put("help",payload).toString().toByteArray()
            SignedPacket.seal(response,identity.keys().private,DeviceIdentity.publicKey(grant.publicCode),sender)
        } else if(command.getString("operation")=="BACKUP_RECEIVED") {
            val id=command.getString("id");require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
            val receipt=runBlocking {backup.acknowledgeReceipt(sender,command.getString("hash"))}
            val response=JSONObject().put("id",id).put("hash",receipt.hash).put("status","VERIFIED_RECEIVED")
            SignedPacket.seal(response.toString().toByteArray(),identity.keys().private,DeviceIdentity.publicKey(grant.publicCode),sender)
        } else if(command.getString("operation")=="FETCH_BACKUP") {
            check(allowBackup) {"Use a conexão local para backups completos"}
            val requestId=command.getString("id");require(requestId.length in 1..80)
            synchronized(FamilyStore.lock) {
                check(grants.all().any {it.id==sender && it.revokedAt==null})
                runBlocking {db.withTransaction {
                    require(db.sync().receipt(requestId)==null) {"Replay"}
                    db.sync().insert(SyncReceipt(requestId,sender,0,"BACKUP_REQUESTED",System.currentTimeMillis()))
                }}
            }
            val file=runBlocking {backup.createFor(grant)}
            val response=JSONObject().put("id",requestId).put("backup",DeviceIdentity.b64(file.readBytes())).toString().toByteArray()
            check(grants.all().any {it.id==sender && it.revokedAt==null})
            SignedPacket.seal(response,identity.keys().private,DeviceIdentity.publicKey(grant.publicCode),sender)
        } else runBlocking {sync.apply(sender,packet)}
    }
}
