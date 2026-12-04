package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import br.com.lembrei.MainViewModel
import br.com.lembrei.family.*
import kotlinx.coroutines.*

@Composable fun AdminHelpPanel(vm:MainViewModel,authenticate:((Boolean)->Unit)->Unit,sourceCode:String,host:String,port:String) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var calls by remember {mutableStateOf<List<HelpCall>>(emptyList())}
    var receivedAt by remember {mutableStateOf<Long?>(null)}
    var busy by remember {mutableStateOf(false)}
    val ready=host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535 && runCatching {DeviceIdentity.publicKey(sourceCode)}.isSuccess
    fun work(operation:()->List<HelpCall>) {
        authenticate {ok->if(ok) {
            busy=true
            scope.launch {
                try {
                    val updated=withContext(Dispatchers.IO) {operation()}
                    if(vm.adminUnlocked.value) {calls=updated;receivedAt=System.currentTimeMillis()}
                } catch(e:CancellationException) {throw e}
                catch(_:Exception) {vm.message.value="Não foi possível confirmar o atendimento. Confira a conexão e consulte os pedidos novamente."}
                finally {busy=false}
            }
        }}
    }
    fun refresh()=LanSession.pollHelp(context,host,port.toInt(),sourceCode)
    Text("Pedidos de ajuda",style=MaterialTheme.typography.headlineMedium)
    Text("Consulta manual pela conexão local aberta na origem. Não há aviso automático em segundo plano.")
    receivedAt?.let {Text("Consultado em ${dateLabel(it)}; esta lista pode estar desatualizada.")}
    LargeButton("Consultar pedidos de ajuda",ready && !busy) {work {refresh()}}
    calls.forEach {call->
        val status=when(call.state) {
            "QUEUED" -> "Aguardando confirmação de recebimento"
            "DELIVERED" -> "Recebimento confirmado; aguardando atendimento"
            "ACCEPTED" -> "Atendimento aceito"
            "RESOLVED" -> "Atendimento encerrado"
            "CANCELLED" -> "Pedido cancelado"
            else -> "Prazo encerrado sem atendimento"
        }
        Text("${dateLabel(call.createdAt)} · $status")
        if(call.state=="QUEUED") LargeButton("Confirmar que recebi o pedido",!busy && ready) {work {
            LanSession.acknowledgeHelp(context,host,port.toInt(),sourceCode,call.id);refresh()
        }}
        if(call.state in setOf("QUEUED","DELIVERED")) LargeButton("Atender pedido",!busy && ready) {work {
            LanSession.acceptHelp(context,host,port.toInt(),sourceCode,call.id);refresh()
        }}
        if(call.state=="ACCEPTED") LargeButton("Encerrar atendimento",!busy && ready) {work {
            LanSession.resolveHelp(context,host,port.toInt(),sourceCode,call.id);refresh()
        }}
    }
    if(busy) CircularProgressIndicator()
}
