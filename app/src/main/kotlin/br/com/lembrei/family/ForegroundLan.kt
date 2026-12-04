package br.com.lembrei.family

import android.content.Context
import br.com.lembrei.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class ForegroundLan(private val context:Context,private val db:LembreiDatabase):AutoCloseable {
    private var session:LanSession?=null
    private var expiry:Job?=null
    private var generation=0L
    private val currentPort=MutableStateFlow<Int?>(null)
    val port:StateFlow<Int?> = currentPort.asStateFlow()
    suspend fun open(scope:CoroutineScope,durationMillis:Long=300_000,authorize:suspend ()->Unit={}) {
        require(durationMillis in 1..3_600_000)
        close()
        val token=synchronized(this) {generation}
        check(DeviceProfileStore(context).flow.first().role==DeviceRole.USER)
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO) {
            synchronized(this@ForegroundLan) {
                check(token==generation) {"A conexão foi encerrada"}
                val preferences=context.getSharedPreferences("source-lan",Context.MODE_PRIVATE)
                val savedPort=preferences.getInt("port",0)
                val opened=LanSession(context,db,savedPort,authorize)
                try {
                    if(savedPort==0) check(preferences.edit().putInt("port",opened.port).commit()) {"Não foi possível guardar a conexão"}
                } catch(e:Exception) {opened.close();throw e}
                session=opened;currentPort.value=opened.port
                expiry=scope.launch {delay(durationMillis);close()}
            }
        }
    }
    @Synchronized override fun close() {
        generation++
        expiry?.cancel();expiry=null
        session?.close();session=null;currentPort.value=null
    }
}
