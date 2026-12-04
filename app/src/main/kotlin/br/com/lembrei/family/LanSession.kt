package br.com.lembrei.family
import android.content.Context
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.domain.*
import br.com.lembrei.backup.BackupStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import android.util.AtomicFile
import androidx.room.withTransaction

class LanSession(context:Context,db:LembreiDatabase,preferredPort:Int=0,authorize:suspend ()->Unit={}):AutoCloseable {
    private val handler=AuthenticatedPacketHandler(context,db)
    private val listener=PacketListener("0.0.0.0",preferredPort) {sender,packet->
        runBlocking {authorize()}
        handler.handle(sender,packet).also {runBlocking {authorize()}}
    }
    val port get()=listener.port
    override fun close()=listener.close()
    companion object {
        fun pollHelp(context:Context,host:String,port:Int,sourceCode:String):List<HelpCall> {
            val rows=helpExchange(context,host,port,sourceCode,"HELP_POLL",null).getJSONArray("calls")
            require(rows.length()<=20)
            return (0 until rows.length()).map {helpCall(rows.getJSONObject(it))}
        }
        fun acknowledgeHelp(context:Context,host:String,port:Int,sourceCode:String,id:String):HelpCall =
            helpCall(helpExchange(context,host,port,sourceCode,"HELP_RECEIVED",id))
        fun acceptHelp(context:Context,host:String,port:Int,sourceCode:String,id:String):HelpCall =
            helpCall(helpExchange(context,host,port,sourceCode,"HELP_ACCEPT",id))
        fun resolveHelp(context:Context,host:String,port:Int,sourceCode:String,id:String):HelpCall =
            helpCall(helpExchange(context,host,port,sourceCode,"HELP_RESOLVE",id))
        private fun helpExchange(context:Context,host:String,port:Int,sourceCode:String,operation:String,requestId:String?):JSONObject {
            requestId?.let {require(it.matches(Regex("[a-zA-Z0-9-]{1,80}")))}
            val identity=DeviceIdentity(context);val source=DeviceIdentity.publicKey(sourceCode)
            val id=java.util.UUID.randomUUID().toString()
            val command=JSONObject().put("id",id).put("expiresAt",System.currentTimeMillis()+120_000).put("operation",operation)
            requestId?.let {command.put("requestId",it)}
            val packet=SignedPacket.seal(command.toString().toByteArray(),identity.keys().private,source,DeviceIdentity.fingerprint(source))
            val response=PacketTransport.exchange(host,port,identity.id(),packet)
            val plain=SignedPacket.open(response,source,identity.keys().private,identity.id());require(plain.size<=32*1024)
            val json=JSONObject(plain.toString(Charsets.UTF_8));require(json.getString("id")==id)
            return json.getJSONObject("help")
        }
        fun fetch(context:Context,host:String,port:Int,sourceCode:String):File {
            val identity=DeviceIdentity(context);val source=DeviceIdentity.publicKey(sourceCode)
            val id=java.util.UUID.randomUUID().toString()
            val command=JSONObject().put("id",id).put("expiresAt",System.currentTimeMillis()+120000).put("operation","FETCH_BACKUP")
            val packet=SignedPacket.seal(command.toString().toByteArray(),identity.keys().private,source,DeviceIdentity.fingerprint(source))
            val response=PacketTransport.exchange(host,port,identity.id(),packet)
            val json=JSONObject(SignedPacket.open(response,source,identity.keys().private,identity.id()).toString(Charsets.UTF_8))
            require(json.getString("id")==id)
            val encoded=json.getString("backup");require(encoded.length<=64*1024*1024)
            val bytes=android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP)
            SnapshotArchive.unpack(SignedPacket.open(bytes,source,identity.keys().private,identity.id()))
            val root=File(context.filesDir,"received-backups").apply {mkdirs()}
            val target=AtomicFile(File(root,"$id.lmb"));val out=target.startWrite()
            try {out.write(bytes);target.finishWrite(out)} catch(e:Exception){target.failWrite(out);throw e}
            root.listFiles {file->file.extension=="lmb"}?.sortedByDescending {it.lastModified()}?.drop(3)?.forEach {it.delete()}
            // Receipt failure does not discard the valid private package or imply source confirmation.
            runCatching {confirmBackupReceipt(context,host,port,sourceCode,target.baseFile)}
            return target.baseFile
        }
        fun confirmBackupReceipt(context:Context,host:String,port:Int,sourceCode:String,file:File) {
            val root=File(context.filesDir,"received-backups").canonicalFile
            require(file.canonicalFile.parentFile==root && file.isFile && file.length()<=65*1024*1024)
            val source=DeviceIdentity.publicKey(sourceCode);val identity=DeviceIdentity(context)
            val bytes=file.readBytes()
            SnapshotArchive.unpack(SignedPacket.open(bytes,source,identity.keys().private,identity.id()))
            val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
            val id=java.util.UUID.randomUUID().toString()
            val command=JSONObject().put("id",id).put("expiresAt",System.currentTimeMillis()+120_000).put("operation","BACKUP_RECEIVED").put("hash",hash)
            val packet=SignedPacket.seal(command.toString().toByteArray(),identity.keys().private,source,DeviceIdentity.fingerprint(source))
            val response=PacketTransport.exchange(host,port,identity.id(),packet)
            val result=JSONObject(SignedPacket.open(response,source,identity.keys().private,identity.id()).toString(Charsets.UTF_8))
            require(result.getString("id")==id && result.getString("hash")==hash && result.getString("status")=="VERIFIED_RECEIVED")
        }
    }
}

internal fun HelpCall.toJson():JSONObject=JSONObject().put("id",id).put("createdAt",createdAt).put("admins",admins)
    .put("timeoutMs",timeoutMs).put("adminIndex",adminIndex).put("deadlineAt",deadlineAt).put("state",state)
    .put("acceptedBy",acceptedBy ?: JSONObject.NULL).put("closedAt",closedAt ?: JSONObject.NULL)

internal fun helpCall(json:JSONObject):HelpCall {
    val call=HelpCall(json.getString("id"),json.getLong("createdAt"),json.getString("admins"),json.getLong("timeoutMs"),
        json.getInt("adminIndex"),json.getLong("deadlineAt"),json.getString("state"),
        if(json.isNull("acceptedBy"))null else json.getString("acceptedBy"),if(json.isNull("closedAt"))null else json.getLong("closedAt"))
    require(call.id.matches(Regex("[a-zA-Z0-9-]{1,80}")) && call.timeoutMs in 30_000..900_000 && call.adminIndex in 0..2)
    val admins=call.admins.split(',');require(admins.size in 1..3 && admins.distinct().size==admins.size && admins.all {it.matches(Regex("[a-f0-9]{64}"))})
    require(call.adminIndex<admins.size && (call.acceptedBy==null || call.acceptedBy in admins))
    require(call.state in setOf("QUEUED","DELIVERED","ACCEPTED","CANCELLED","RESOLVED","UNANSWERED"))
    return call
}
