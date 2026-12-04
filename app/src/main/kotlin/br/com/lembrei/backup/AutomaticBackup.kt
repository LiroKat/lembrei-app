package br.com.lembrei.backup

import android.content.Context
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.data.DeviceProfileStore
import br.com.lembrei.family.DeviceIdentity
import br.com.lembrei.domain.readBounded
import br.com.lembrei.BuildConfig
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

data class AutomaticBackup(val id:String,val sourceCode:String,val transport:String,val host:String="",val port:Int=0,
    val endpoint:String="",val enabled:Boolean=true,val state:String="PENDING",val lastAttemptAt:Long?=null,
    val lastVerifiedAt:Long?=null,val lastHash:String?=null)

class AutomaticBackupStore(private val context:Context) {
    private val file=AtomicFile(File(context.filesDir,"automatic-backup.json"))
    fun configure(sourceCode:String,transport:String,host:String="",port:Int=0,endpoint:String=""):AutomaticBackup=synchronized(lock) {
        val value=AutomaticBackup(UUID.randomUUID().toString(),sourceCode,transport,host,port,endpoint)
        validate(value);write(value);value
    }
    fun read():AutomaticBackup?=synchronized(lock) {
        if(!file.baseFile.exists())return null
        runCatching {
            val json=file.openRead().use {JSONObject(it.readBounded(24*1024).toString(Charsets.UTF_8))}
            AutomaticBackup(id=json.getString("id"),sourceCode=json.getString("sourceCode"),transport=json.getString("transport"),
                host=json.getString("host"),port=json.getInt("port"),endpoint=json.getString("endpoint"),enabled=json.getBoolean("enabled"),
                state=json.getString("state"),lastAttemptAt=if(json.isNull("lastAttemptAt"))null else json.getLong("lastAttemptAt"),
                lastVerifiedAt=if(json.isNull("lastVerifiedAt"))null else json.getLong("lastVerifiedAt"),
                lastHash=if(json.isNull("lastHash"))null else json.getString("lastHash")).also(::validate)
        }.getOrNull()
    }
    fun disable()=synchronized(lock) {read()?.let {write(it.copy(enabled=false,state="DISABLED"))};Unit}
    fun update(id:String,state:String,verifiedHash:String?=null):AutomaticBackup?=synchronized(lock) {
        val current=read() ?: return null
        if(current.id!=id || !current.enabled)return null
        val now=System.currentTimeMillis()
        val next=current.copy(state=state,lastAttemptAt=if(state=="RUNNING")now else current.lastAttemptAt,
            lastVerifiedAt=if(verifiedHash!=null)now else current.lastVerifiedAt,lastHash=verifiedHash ?: current.lastHash)
        validate(next);write(next);next
    }
    private fun validate(value:AutomaticBackup) {
        require(value.id.matches(Regex("[a-zA-Z0-9-]{1,80}")) && value.sourceCode.length<=16384)
        require((DeviceIdentity.publicKey(value.sourceCode) as java.security.interfaces.RSAPublicKey).modulus.bitLength()>=2048)
        require(value.state in setOf("PENDING","RUNNING","VERIFIED_LOCAL","DISABLED"))
        require(value.lastHash==null || value.lastHash.matches(Regex("[a-f0-9]{64}")))
        require(value.lastAttemptAt==null || value.lastAttemptAt>=0)
        require(value.lastVerifiedAt==null || value.lastVerifiedAt>=0)
        when(value.transport) {
            "LAN" -> require(value.host.isNotBlank() && value.host.length<=253 && value.port in 1..65535)
            "REMOTE" -> {
                require(value.endpoint.length in 1..2048)
                val uri=URI(value.endpoint)
                require(uri.scheme=="https" || (BuildConfig.DEBUG && uri.scheme=="http" && uri.host=="127.0.0.1"))
                require(!uri.host.isNullOrBlank() && uri.userInfo==null && uri.query==null && uri.fragment==null && uri.port in -1..65535)
            }
            else -> error("Transporte desconhecido")
        }
    }
    private fun write(value:AutomaticBackup) {
        val json=JSONObject().put("id",value.id).put("sourceCode",value.sourceCode).put("transport",value.transport)
            .put("host",value.host).put("port",value.port).put("endpoint",value.endpoint).put("enabled",value.enabled)
            .put("state",value.state).put("lastAttemptAt",value.lastAttemptAt ?: JSONObject.NULL)
            .put("lastVerifiedAt",value.lastVerifiedAt ?: JSONObject.NULL).put("lastHash",value.lastHash ?: JSONObject.NULL)
        val stream=file.startWrite()
        try {stream.write(json.toString().toByteArray());file.finishWrite(stream)}catch(e:Exception){file.failWrite(stream);throw e}
    }
    companion object {private val lock=Any()}
}

class AutomaticBackupRunner(private val context:Context,private val db:LembreiDatabase) {
    suspend fun runOnce():Boolean=withContext(Dispatchers.IO) {
        val store=AutomaticBackupStore(context)
        val config=store.read() ?: return@withContext true
        if(!config.enabled)return@withContext true
        if(DeviceProfileStore(context).flow.first().role!=DeviceRole.ADMIN) {store.disable();return@withContext true}
        if(store.update(config.id,"RUNNING")==null)return@withContext false
        val authorize:suspend ()->Unit={
            currentCoroutineContext().ensureActive()
            check(store.read()?.let {it.id==config.id && it.enabled}==true) {"Agendamento alterado ou desativado"}
            check(DeviceProfileStore(context).flow.first().role==DeviceRole.ADMIN) {"Perfil administrativo encerrado"}
        }
        try {
            val file=when(config.transport) {
                "LAN" -> BackupTransfers.local(context,db,config.host,config.port,config.sourceCode,authorize)
                "REMOTE" -> BackupTransfers.remote(context,db,config.endpoint,config.sourceCode,authorize)
                else -> error("Transporte desconhecido")
            }
            authorize()
            store.update(config.id,"VERIFIED_LOCAL",BackupStore(context,db).hash(file))!=null
        } catch(e:CancellationException) {
            withContext(NonCancellable) {store.update(config.id,"PENDING")}
            throw e
        } catch(_:Exception) {store.update(config.id,"PENDING");false}
    }
}
