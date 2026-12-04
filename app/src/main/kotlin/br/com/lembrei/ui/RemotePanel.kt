package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.*
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable fun RemotePanel(vm:MainViewModel,authenticate:((Boolean)->Unit)->Unit) {
    val app=LocalContext.current.applicationContext as LembreiApp
    val settings=remember {RemoteSettings(app)}
    val scope=rememberCoroutineScope()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val active by app.foregroundRemote.active.collectAsStateWithLifecycle()
    val sourceWindow by SourceConnectionService.state.collectAsStateWithLifecycle()
    val state by app.foregroundRemote.state.collectAsStateWithLifecycle()
    var endpoint by rememberSaveable {mutableStateOf("")}
    var sourceCode by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    var commands by remember {mutableStateOf<List<SyncOutbox>>(emptyList())}
    var calls by remember {mutableStateOf<List<HelpCall>>(emptyList())}
    LaunchedEffect(Unit) {endpoint=settings.flow.first();sourceCode=app.db.sync().cacheSource()?.sourceCode ?: "";commands=app.db.sync().outgoing()}
    fun work(block:suspend()->Unit) {
        if(busy)return
        busy=true
        scope.launch {
            try {withContext(Dispatchers.IO) {block()}}
            catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.message.value="Conexão remota não confirmada. Confira o serviço e tente novamente. Alterações permanecem na fila até confirmação da origem."}
            finally {commands=app.db.sync().outgoing();busy=false}
        }
    }
    HorizontalDivider()
    Text("Conexão pela internet")
    Text("Configure somente um serviço autorizado, com as identidades públicas dos quatro aparelhos cadastradas. Nenhum serviço foi provisionado pelo Lembrei!. A conexão curta abaixo exige o aplicativo aberto. A seção Janela de backups permite uma sessão visível mais longa no aparelho principal; push ainda não está disponível.")
    Field("Endereço HTTPS do serviço autorizado",endpoint) {endpoint=it}
    LargeButton("Guardar endereço do serviço",!busy && endpoint.isNotBlank()) {authenticate {if(it)work {settings.save(endpoint)}}}
    if(profile?.role==DeviceRole.USER) {
        Text(state)
        if(active) LargeButton("Encerrar conexão remota") {app.foregroundRemote.close()}
        else LargeButton("Permitir conexão remota por até 5 minutos",!busy && endpoint.isNotBlank() && !sourceWindow.active) {
            authenticate {if(it)work {settings.save(endpoint);app.foregroundRemote.open(endpoint)}}
        }
        Text("Somente familiares já autorizados podem enviar comandos. Sair do aplicativo encerra a conexão. Compartilhamento de tela não é ativado por este botão.")
    } else if(profile?.role==DeviceRole.ADMIN) {
        LargeButton("Atualizar vínculo e fila recebidos",!busy) {work {sourceCode=app.db.sync().cacheSource()?.sourceCode ?: ""}}
        if(sourceCode.isBlank()) Text("Receba primeiro um backup autenticado da usuária para vincular esta conexão à origem.")
        else {
            Text("Origem do cache conferido: ${DeviceIdentity.fingerprint(DeviceIdentity.publicKey(sourceCode)).take(16)}")
            LargeButton("Enviar alterações pendentes pela internet",!busy && endpoint.isNotBlank()) {
                authenticate {if(it)work {SyncOutboxStore(app,app.db).sendRemote(endpoint,sourceCode);vm.message.value="Solicitado ao serviço de entrega. A aplicação na origem ainda não foi confirmada."}}
            }
            LargeButton("Conferir respostas da origem",!busy && endpoint.isNotBlank()) {
                authenticate {if(it)work {SyncOutboxStore(app,app.db).checkRemote(endpoint,sourceCode)}}
            }
            commands.forEach {Text("${it.id.take(8)}: ${when(it.status) {"ACK_APPLIED"->"Aplicado na origem";"PENDING"->"Pendente de confirmação";"EXPIRED_UNCONFIRMED"->"Prazo encerrado sem confirmação; confira a origem";"STALE_DATASET"->"Origem restaurada; receba uma cópia atual";"CONFLICT"->"Conflito: receba uma cópia atual e revise";"NOT_FOUND"->"Registro não encontrado na origem";else->"Operação não aceita pela origem"}}")}
            Text("Ajuda familiar pela internet")
            LargeButton("Consultar pedidos de ajuda na origem",!busy && endpoint.isNotBlank()) {
                authenticate {if(it)work {calls=RemoteHelpClient(app,endpoint).poll(sourceCode)}}
            }
            calls.forEach {call ->
                Text("${dateLabel(call.createdAt)} · ${when(call.state) {"QUEUED"->"Aguardando recebimento";"DELIVERED"->"Recebimento confirmado";"ACCEPTED"->"Em atendimento";"RESOLVED"->"Atendimento concluído";"CANCELLED"->"Pedido cancelado";else->"Sem atendimento confirmado"}}")
                if(call.state in setOf("QUEUED","DELIVERED")) {
                    LargeButton("Confirmar recebimento deste pedido",!busy) {authenticate {if(it)work {
                        val updated=RemoteHelpClient(app,endpoint).received(sourceCode,call.id);calls=calls.map {if(it.id==updated.id)updated else it}
                    }}}
                    LargeButton("Aceitar este pedido pela internet",!busy) {authenticate {if(it)work {
                        val updated=RemoteHelpClient(app,endpoint).accept(sourceCode,call.id);calls=calls.map {if(it.id==updated.id)updated else it}
                    }}}
                }
                if(call.state=="ACCEPTED" && call.acceptedBy==DeviceIdentity(app).id()) LargeButton("Concluir atendimento pela internet",!busy) {authenticate {if(it)work {
                    val updated=RemoteHelpClient(app,endpoint).resolve(sourceCode,call.id);calls=calls.map {if(it.id==updated.id)updated else it}
                }}}
            }
            Text("Se a resposta demorar ou falhar, o resultado permanece incerto. Consulte a origem novamente antes de repetir um atendimento.")
        }
    }
    if(busy) CircularProgressIndicator()
}
