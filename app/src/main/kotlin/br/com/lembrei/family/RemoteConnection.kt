package br.com.lembrei.family

import android.content.Context
import br.com.lembrei.data.DeviceProfileStore
import br.com.lembrei.data.DeviceProfile
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.data.LembreiDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow

class RemoteConnection(private val context:Context,private val db:LembreiDatabase,
    private val profiles:Flow<DeviceProfile> = DeviceProfileStore(context).flow):AutoCloseable {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var job:Job?=null
    private var generation=0L
    val state=MutableStateFlow("Conexão remota encerrada")
    val active=MutableStateFlow(false)

    // The UI starts this only after native authentication and explicit foreground consent.
    suspend fun open(endpoint:String,durationMillis:Long=300_000,authorize:suspend ()->Unit={}) {
        require(durationMillis in 1..3_600_000)
        val (token,previous)=synchronized(this) {
            val prior=job
            close()
            generation to prior
        }
        check(profiles.first().role==DeviceRole.USER)
        val client=RemoteBrokerClient(endpoint,DeviceIdentity(context).keys())
        previous?.join()
        currentCoroutineContext().ensureActive()
        synchronized(this) {
            check(generation==token) {"A conexão foi encerrada"}
            active.value=true;state.value="Conectando ao serviço configurado; entrega ainda não confirmada"
            job=scope.launch {
            val end=android.os.SystemClock.elapsedRealtime()+durationMillis
            val handler=AuthenticatedPacketHandler(context,db,allowBackup=false)
            try {
                while(isActive && android.os.SystemClock.elapsedRealtime()<end) {
                    check(profiles.first().role==DeviceRole.USER)
                    authorize()
                    try {
                        val trusted=FamilyStore(context).all().filter {it.revokedAt==null}.map {it.publicCode}
                        RemoteSession(client).serveOnce(trusted) {sender,packet->
                            ensureActive()
                            runBlocking {authorize()}
                            handler.handle(sender,packet).also {ensureActive();runBlocking {authorize()}}
                        }
                        updateState(token,"Canal remoto consultado; nenhuma entrega é presumida")
                    } catch(e:CancellationException) {throw e}
                    catch(_:Exception) {updateState(token,"Não foi possível confirmar a conexão remota; tentando novamente")}
                    delay(5000)
                }
            } finally {synchronized(this@RemoteConnection) {if(generation==token) {active.value=false;state.value="Conexão remota encerrada"}}}
            }
        }
    }
    private fun updateState(token:Long,value:String)=synchronized(this) {if(generation==token)state.value=value}
    @Synchronized override fun close() {generation++;job?.cancel();job=null;active.value=false;state.value="Conexão remota encerrada"}
}
