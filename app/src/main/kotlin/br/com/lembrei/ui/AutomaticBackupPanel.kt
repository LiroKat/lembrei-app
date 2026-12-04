package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.*
import br.com.lembrei.backup.*
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable fun AutomaticBackupPanel(vm:MainViewModel,authenticate:((Boolean)->Unit)->Unit,sourceCode:String,host:String,port:String) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val profile by vm.profile.collectAsStateWithLifecycle()
    if(profile?.role!=DeviceRole.ADMIN)return
    val store=remember {AutomaticBackupStore(context)}
    val scope=rememberCoroutineScope()
    var config by remember {mutableStateOf<AutomaticBackup?>(null)}
    var busy by remember {mutableStateOf(false)}
    LaunchedEffect(Unit) {while(isActive){config=withContext(Dispatchers.IO){store.read()};delay(2000)}}
    fun work(block:suspend()->Unit) {
        if(busy)return
        busy=true
        scope.launch {
            try {
                check(vm.adminUnlocked.value && app.profile.flow.first().role==DeviceRole.ADMIN)
                withContext(Dispatchers.IO) {block()}
            } catch(e:CancellationException){throw e}
            catch(_:Exception){vm.message.value="Não consegui concluir a configuração das cópias. Confira origem, conexão e espaço disponível."}
            finally {config=withContext(Dispatchers.IO){store.read()};busy=false}
        }
    }
    fun enable(remote:Boolean) {
        val pinnedSource=sourceCode;val localHost=host;val localPort=port
        authenticate {ok->if(ok)work {
            if(remote)store.configure(pinnedSource,"REMOTE",endpoint=RemoteSettings(context).flow.first())
            else store.configure(pinnedSource,"LAN",localHost,localPort.toInt())
            if(!AutomaticBackupScheduler.schedule(context)) {store.disable();error("Agendamento não confirmado")}
            vm.message.value="Cópias automáticas autorizadas neste aparelho. O Android decide quando tentar; a origem precisa estar conectada."
        }}
    }
    HorizontalDivider()
    Text("Cópias automáticas neste familiar",style=MaterialTheme.typography.headlineSmall)
    Text("Cada familiar autoriza a própria cópia cifrada. Pode usar Wi-Fi ou dados móveis. A origem precisa manter uma conexão autorizada disponível. O Android pode adiar as tentativas; não há garantia de horário.")
    Text("Receber cópia não substitui a agenda deste aparelho nem ativa avisos. O painel familiar conserva a data da última atualização recebida separadamente.")
    val current=config
    if(current?.enabled==true) {
        Text("Autorizado por ${if(current.transport=="LAN")"rede local" else "internet"}.")
        Text(when(current.state) {
            "VERIFIED_LOCAL" -> "Último arquivo recebido e verificado neste aparelho."
            "RUNNING" -> "Há uma tentativa iniciada; o recebimento ainda não está confirmado."
            else -> "Aguardando nova tentativa. Confira autorização, conexão da origem e espaço."
        })
        current.lastVerifiedAt?.let {Text("Última cópia verificada aqui: ${dateLabel(it)}. Não comprova restauração nem cópia mais recente na origem.")}
        LargeButton("Tentar receber cópia agora",!busy) {authenticate {ok->if(ok)work {AutomaticBackupRunner(context,app.db).runOnce()}}}
        LargeButton("Desativar cópias automáticas",!busy) {work {AutomaticBackupScheduler.cancel(context)}}
    } else Text("Cópias automáticas desativadas neste aparelho.")
    val validSource=runCatching {DeviceIdentity.publicKey(sourceCode)}.isSuccess
    LargeButton("Autorizar cópias nesta rede local",!busy && validSource && host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535) {enable(false)}
    LargeButton("Autorizar cópias pela internet",!busy && validSource) {enable(true)}
    Text("Configuração de internet usa o serviço autorizado abaixo. O agendamento periódico começa em intervalos de pelo menos15min; isso não é prazo garantido de entrega.")
    if(busy)CircularProgressIndicator()
}
