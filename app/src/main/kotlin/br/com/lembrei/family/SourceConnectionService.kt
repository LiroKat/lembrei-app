package br.com.lembrei.family

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import br.com.lembrei.LembreiApp
import br.com.lembrei.data.DeviceProfileStore
import br.com.lembrei.data.DeviceRole
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

data class SourceConnectionState(val active:Boolean=false,val port:Int?=null,val until:Long?=null,val message:String="Conexão encerrada")

class SourceConnectionService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var work:Job?=null
    private var generation=0L
    private val lan by lazy {ForegroundLan(this,(application as LembreiApp).db)}
    private val remote by lazy {RemoteConnection(this,(application as LembreiApp).db)}
    override fun onCreate() {super.onCreate();live=this}
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action!=START) {shutdown("Conexão encerrada");return START_NOT_STICKY}
        closeConnections("Preparando conexão")
        val token=synchronized(this) {generation}
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Conexão autorizada",NotificationManager.IMPORTANCE_LOW))
        try {
            // Android requires foreground promotion before asynchronous role/consent checks.
            startForeground(NOTIFICATION_ID,notification())
            check(intent.getLongExtra("request",-1)==requests.get()) {"Conexão encerrada antes de iniciar"}
            check(notificationsVisible()) {"Ative as notificações para manter uma conexão visível"}
            val transport=intent.getStringExtra("transport")
            require(transport in setOf("LAN","REMOTE")) {"Tipo de conexão inválido"}
            val endpoint=intent.getStringExtra("endpoint").orEmpty()
            work=scope.launch {
                try {
                    authorized()
                    val end=SystemClock.elapsedRealtime()+DURATION
                    val until=System.currentTimeMillis()+DURATION
                    val guard:suspend ()->Unit={
                        check(current(token) && SystemClock.elapsedRealtime()<end) {"Conexão encerrada ou tempo esgotado"}
                        authorized()
                        check(current(token) && SystemClock.elapsedRealtime()<end) {"Conexão encerrada ou tempo esgotado"}
                    }
                    val app=application as LembreiApp
                    app.foregroundLan.close();app.foregroundRemote.close()
                    when(transport) {
                        "LAN" -> lan.open(scope,DURATION,guard)
                        "REMOTE" -> remote.open(endpoint,DURATION,guard)
                    }
                    synchronized(this@SourceConnectionService) {
                        check(generation==token) {"Conexão encerrada"}
                        currentState.value=SourceConnectionState(true,lan.port.value,until,
                            if(transport=="LAN")"Conexão local disponível durante esta janela" else "Canal remoto autorizado; entrega depende da conexão")
                    }
                    while(isActive && SystemClock.elapsedRealtime()<end) {
                        authorized()
                        check(if(transport=="LAN")lan.port.value!=null else remote.active.value) {"A conexão foi interrompida"}
                        delay(1000)
                    }
                    if(current(token))shutdown("Tempo da conexão encerrado")
                } catch(e:CancellationException) {throw e}
                catch(e:Exception) {if(current(token))shutdown(e.message ?: "Não foi possível manter a conexão")}
            }
        } catch(e:Exception) {shutdown(e.message ?: "Não foi possível iniciar a conexão")}
        return START_NOT_STICKY
    }
    private suspend fun authorized() {
        check(DeviceProfileStore(this).flow.first().role==DeviceRole.USER) {"Somente o aparelho principal pode manter esta conexão"}
        check(withContext(Dispatchers.IO) {FamilyStore(this@SourceConnectionService).all().any {it.revokedAt==null}}) {"É necessário um familiar autorizado"}
        check(notificationsVisible()) {"As notificações da conexão foram desativadas"}
    }
    private fun notificationsVisible():Boolean=NotificationManagerCompat.from(this).areNotificationsEnabled() &&
        getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
    private fun notification():Notification {
        val stop=PendingIntent.getService(this,0,Intent(this,SourceConnectionService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Lembrei! — conexão autorizada").setContentText("Janela de até 1 hora. Você pode encerrar agora.")
            .setOngoing(true).setShowWhen(false).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setDeleteIntent(stop)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,"Encerrar",stop).build()
    }
    @Synchronized private fun current(token:Long)=generation==token
    @Synchronized private fun closeConnections(message:String) {
        generation++;work?.cancel();work=null
        lan.close();remote.close()
        currentState.value=SourceConnectionState(message=message)
    }
    private fun shutdown(message:String) {closeConnections(message);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
    override fun onTimeout(startId:Int,fgsType:Int) {shutdown("O Android encerrou o tempo disponível para a conexão")}
    override fun onDestroy() {
        closeConnections(currentState.value.message);scope.cancel()
        if(live===this)live=null
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
    companion object {
        const val CHANNEL="source-connection"
        const val NOTIFICATION_ID=24012
        private const val START="br.com.lembrei.source.START"
        private const val STOP="br.com.lembrei.source.STOP"
        private const val DURATION=3_600_000L
        @Volatile private var live:SourceConnectionService?=null
        private val requests=java.util.concurrent.atomic.AtomicLong()
        private val currentState=MutableStateFlow(SourceConnectionState())
        val state=currentState.asStateFlow()
        fun start(context:Context,transport:String,endpoint:String="") {
            androidx.core.content.ContextCompat.startForegroundService(context,Intent(context,SourceConnectionService::class.java)
                .setAction(START).putExtra("request",requests.incrementAndGet()).putExtra("transport",transport).putExtra("endpoint",endpoint))
        }
        fun stop(context:Context) {
            requests.incrementAndGet()
            live?.closeConnections("Conexão encerrada")
            context.stopService(Intent(context,SourceConnectionService::class.java))
        }
    }
}
