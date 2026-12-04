package br.com.lembrei.backup

import android.content.Context
import br.com.lembrei.data.LembreiDatabase
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import android.util.AtomicFile
import br.com.lembrei.domain.SignedPacket
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction

class BackupChunks(private val context:Context,private val db:LembreiDatabase) {
    private fun grant(sender:String)=FamilyStore(context).all().firstOrNull {it.id==sender && it.revokedAt==null} ?: error("Acesso revogado")
    private fun file(delivery:BackupDelivery):File {
        require(delivery.path.matches(Regex("[a-f0-9]{16}-[a-zA-Z0-9-]{1,80}\\.lmb")))
        val root=File(context.filesDir,"backups").canonicalFile
        return File(root,delivery.path).also {require(it.canonicalFile.parentFile==root && it.isFile && it.length()==delivery.bytes && delivery.bytes in 1..MAX_BYTES)}
    }
    suspend fun describe(sender:String,resumeHash:String?,requestId:String,digest:String):JSONObject=withContext(Dispatchers.IO) {issuance.withLock {
        val authorized=grant(sender)
        val receipt=db.sync().receipt(requestId)
        if(receipt!=null) {
            require(receipt.sender==sender && receipt.counter==0L && receipt.digest==digest && receipt.result.startsWith("BACKUP_META:"))
            val issued=checkNotNull(db.backupDeliveries().get(receipt.result.removePrefix("BACKUP_META:")))
            require(issued.recipient==sender)
            return@withLock description(issued)
        }
        val prior=resumeHash?.let {hash ->
            require(hash.matches(Regex("[a-f0-9]{64}")))
            db.backupDeliveries().get(hash)?.takeIf {it.recipient==sender && runCatching {file(it)}.isSuccess}
        }
        val delivery=prior ?: BackupStore(context,db).let {store ->
            val created=store.createFor(authorized)
            checkNotNull(db.backupDeliveries().get(store.hash(created)))
        }
        grant(sender)
        db.withTransaction {
            check(db.sync().receipt(requestId)==null)
            db.sync().insert(SyncReceipt(requestId,sender,0,"BACKUP_META:${delivery.hash}",System.currentTimeMillis(),digest))
        }
        description(delivery)
    }}
    private fun description(delivery:BackupDelivery)=JSONObject().put("hash",delivery.hash).put("bytes",delivery.bytes)
        .put("createdAt",delivery.createdAt).put("chunkSize",CHUNK_SIZE)
    suspend fun read(sender:String,hash:String,offset:Long):ByteArray=withContext(Dispatchers.IO) {
        require(hash.matches(Regex("[a-f0-9]{64}")) && offset>=0 && offset%CHUNK_SIZE==0L)
        grant(sender)
        val delivery=checkNotNull(db.backupDeliveries().get(hash))
        require(delivery.recipient==sender && offset<delivery.bytes)
        val bytes=ByteArray(minOf(CHUNK_SIZE.toLong(),delivery.bytes-offset).toInt())
        RandomAccessFile(file(delivery),"r").use {input ->input.seek(offset);input.readFully(bytes)}
        grant(sender)
        bytes
    }
    companion object {const val CHUNK_SIZE=32*1024;const val MAX_BYTES=65*1024*1024L;private val issuance=Mutex()}
}

class ResumableBackup(private val context:Context,private val db:LembreiDatabase,private val sourceCode:String,
    private val exchange:suspend (String,ByteArray)->ByteArray) {
    private val identity=DeviceIdentity(context)
    private val source=DeviceIdentity.publicKey(sourceCode)
    private val sourceId=DeviceIdentity.fingerprint(source)
    private val root=File(context.filesDir,"received-backups").apply {mkdirs()}
    private suspend fun request(operation:String,fields:JSONObject=JSONObject()):JSONObject {
        val id=UUID.randomUUID().toString()
        val command=fields.put("id",id).put("operation",operation).put("expiresAt",System.currentTimeMillis()+120_000)
        val packet=SignedPacket.seal(command.toString().toByteArray(),identity.keys().private,source,sourceId)
        val response=exchange(id,packet)
        require(response.size<=64*1024)
        val plain=SignedPacket.open(response,source,identity.keys().private,identity.id());require(plain.size<=48*1024)
        return JSONObject(plain.toString(Charsets.UTF_8)).also {require(it.getString("id")==id)}
    }
    suspend fun receive():File=withContext(Dispatchers.IO) {lock.withLock {
        val metadata=AtomicFile(File(root,"$sourceId-transfer.json"))
        val previous=runCatching {JSONObject(metadata.readFully().toString(Charsets.UTF_8)).getString("hash")}
            .getOrNull()?.takeIf {it.matches(Regex("[a-f0-9]{64}"))}
        val description=request("BACKUP_DESCRIBE",JSONObject().apply {previous?.let {put("hash",it)}}).getJSONObject("backup")
        val hash=description.getString("hash");val size=description.getLong("bytes")
        require(hash.matches(Regex("[a-f0-9]{64}")) && size in 1..BackupChunks.MAX_BYTES && description.getInt("chunkSize")==BackupChunks.CHUNK_SIZE)
        require(description.getLong("createdAt")>=0)
        val part=File(root,"$sourceId-$hash.part")
        val destination=File(root,"$sourceId-$hash.lmb")
        if(previous!=null && previous!=hash)File(root,"$sourceId-$previous.part").delete()
        val output=metadata.startWrite()
        try {output.write(description.toString().toByteArray());metadata.finishWrite(output)} catch(e:Exception){metadata.failWrite(output);throw e}
        if(!destination.isFile) {
            var offset=part.length()
            require(offset<=size)
            if(offset!=size && offset%BackupChunks.CHUNK_SIZE!=0L) {
                offset-=offset%BackupChunks.CHUNK_SIZE
                RandomAccessFile(part,"rw").use {it.setLength(offset)}
            }
            check(root.usableSpace>size-offset+1024*1024) {"Espaço insuficiente"}
            while(offset<size) {
                currentCoroutineContext().ensureActive()
                val chunk=request("BACKUP_CHUNK",JSONObject().put("hash",hash).put("offset",offset)).getJSONObject("backup")
                require(chunk.getString("hash")==hash && chunk.getLong("offset")==offset)
                val encoded=chunk.getString("chunk");require(encoded.length<=44*1024)
                val bytes=android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP)
                require(bytes.size==minOf(BackupChunks.CHUNK_SIZE.toLong(),size-offset).toInt())
                FileOutputStream(part,true).use {it.write(bytes);it.fd.sync()}
                offset+=bytes.size
            }
            try {verify(part,hash,size)} catch(e:Exception) {part.delete();metadata.delete();throw e}
            check(part.renameTo(destination)) {"Não consegui confirmar o arquivo privado"}
        } else verify(destination,hash,size)
        // Losing this acknowledgement never discards the verified package or invents source receipt.
        try {
            acknowledge(hash)
        } catch(e:CancellationException){throw e} catch(_:Exception) {return@withLock destination}
        metadata.delete()
        root.listFiles {f->f.name.startsWith("$sourceId-") && f.extension=="lmb"}
            ?.sortedByDescending {it.lastModified()}?.drop(3)?.forEach {it.delete()}
        destination
    }}
    suspend fun confirmReceipt(file:File)=withContext(Dispatchers.IO) {
        require(file.canonicalFile.parentFile==root.canonicalFile && file.name.startsWith("$sourceId-") && file.extension=="lmb")
        val hash=file.name.removePrefix("$sourceId-").removeSuffix(".lmb")
        require(hash.matches(Regex("[a-f0-9]{64}")) && file.length() in 1..BackupChunks.MAX_BYTES)
        verify(file,hash,file.length())
        acknowledge(hash)
    }
    private suspend fun acknowledge(hash:String) {
        val receipt=request("BACKUP_RECEIVED",JSONObject().put("hash",hash))
        require(receipt.getString("hash")==hash && receipt.getString("status")=="VERIFIED_RECEIVED")
    }
    private suspend fun verify(file:File,hash:String,size:Long) {
        require(file.length()==size)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use {input ->val buffer=ByteArray(8192);while(true){val read=input.read(buffer);if(read<0)break;digest.update(buffer,0,read)}}
        require(digest.digest().joinToString("") {"%02x".format(it)}==hash)
        // Content authentication and archive validation precede every receipt, including resumed files.
        BackupStore(context,db).verify(file.readBytes(),sourceCode)
    }
    companion object {private val lock=Mutex()}
}
