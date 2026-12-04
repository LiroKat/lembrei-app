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

@Composable fun AdminCommandsPanel(vm:MainViewModel, authenticate:((Boolean)->Unit)->Unit) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val outbox=remember {SyncOutboxStore(context,app.db)}
    val settingsFlow=remember {SourceMetadataStore(context,app.db).verifiedSettings()}
    val sourceSettings by settingsFlow.collectAsStateWithLifecycle(initialValue=null)
    val scope=rememberCoroutineScope()
    val routines by vm.routinePlans.collectAsStateWithLifecycle()
    var sourceCode by rememberSaveable {mutableStateOf("")}
    var host by rememberSaveable {mutableStateOf("")}
    var port by rememberSaveable {mutableStateOf("")}
    var selected by rememberSaveable {mutableStateOf("")}
    var selectedRevision by rememberSaveable {mutableStateOf(0L)}
    var editing by rememberSaveable {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var commands by remember {mutableStateOf<List<SyncOutbox>>(emptyList())}
    var source by remember {mutableStateOf<CacheSource?>(null)}
    suspend fun refresh() {
        commands=withContext(Dispatchers.IO) {app.db.sync().outgoing()}
        source=withContext(Dispatchers.IO) {app.db.sync().cacheSource()}
        if(sourceCode.isBlank())sourceCode=source?.sourceCode ?: ""
    }
    LaunchedEffect(Unit) {refresh()}
    fun work(block:suspend()->Unit) {
        busy=true
        scope.launch {
            try {block()} catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.message.value="Não foi possível confirmar a alteração. Consulte a fila antes de tentar novamente."}
            finally {refresh();busy=false}
        }
    }
    Text("Alterar dados no aparelho da usuária",style=MaterialTheme.typography.headlineMedium)
    Text("Receba primeiro uma cópia da agenda em Conexão e backups. Alterações ficam pendentes até a origem confirmar. Conflitos precisam de nova cópia e revisão.")
    source?.let {Text("Dados da origem em ${dateLabel(it.snapshotAt)} · recebidos em ${dateLabel(it.receivedAt)}. Podem estar desatualizados.")}
    Field("Chave pública da origem conferida pessoalmente",sourceCode) {sourceCode=it}
    val fingerprint=remember(sourceCode) {runCatching {DeviceIdentity.fingerprint(DeviceIdentity.publicKey(sourceCode))}.getOrNull()}
    fingerprint?.let {Text("Confira a identidade da origem: $it")}
    if(routines.isEmpty()) Text("Nenhuma rotina recebida neste aparelho.")
    if(source!=null) LargeButton("Cadastrar rotina na origem",!busy) {selected="";selectedRevision=0;editing=true}
    routines.forEach {row -> LargeButton("Editar ${row.draft.title}",!busy) {
        selected=row.id;selectedRevision=row.revision;editing=true
    }}
    if(editing) {
        val entry=routines.firstOrNull {it.id==selected && it.revision==selectedRevision}
        if(selected.isNotEmpty() && entry==null) Text("A rotina mudou ou ainda não foi carregada. Selecione novamente após receber a agenda.")
        else key(selected,selectedRevision) {
            RoutineEditor(entry?.draft,busy || fingerprint==null || source==null) {draft ->
                val confirmedSource=sourceCode
                authenticate {ok -> if(ok) work {
                    check(vm.adminUnlocked.value && app.profile.flow.first().role==DeviceRole.ADMIN)
                    if(entry==null)outbox.queueRoutineCreate(confirmedSource,draft)
                    else outbox.queueRoutineUpdate(confirmedSource,entry,draft)
                    editing=false;selected=""
                    vm.message.value="Alteração guardada na fila. Ainda não foi aplicada no aparelho da usuária."
                }}
            }
        }
        LargeButton("Fechar edição",!busy) {editing=false}
    }
    Field("IP local da origem",host) {host=it}
    if(source!=null)MemoryLabelsPanel(vm,busy || fingerprint==null) {record,title,done->
        val confirmedSource=sourceCode
        authenticate {ok->if(ok)work {
            check(vm.adminUnlocked.value && app.profile.flow.first().role==DeviceRole.ADMIN)
            outbox.queueMemoryLabelUpdate(confirmedSource,record,title)
            done();vm.message.value="Correção do nome guardada na fila. Aguarde a confirmação da origem."
        }}
    }
    Field("Porta da conexão aberta na origem",port) {port=it}
    val settings=sourceSettings
    if(settings!=null && settings.sourceCode==sourceCode)key(settings) {
        SourceSettingsEditor(settings,busy,onPreferences={value->
            val confirmedSource=sourceCode
            authenticate {ok->if(ok)work {
                check(vm.adminUnlocked.value && app.profile.flow.first().role==DeviceRole.ADMIN)
                outbox.queueSourcePreferencesUpdate(confirmedSource,settings,value)
                vm.message.value="Preferências guardadas na fila. Aguarde a confirmação da origem."
            }}
        },onHelpTimeout={timeout->
            val confirmedSource=sourceCode
            authenticate {ok->if(ok)work {
                check(vm.adminUnlocked.value && app.profile.flow.first().role==DeviceRole.ADMIN)
                outbox.queueHelpTimeoutUpdate(confirmedSource,settings,timeout)
                vm.message.value="Prazo guardado na fila. Aguarde a confirmação da origem."
            }}
        })
    } else if(source!=null)Text("Receba uma cópia atual da origem para editar suas configurações. As preferências deste aparelho são independentes.")
    LargeButton("Enviar pendentes e conferir respostas",!busy && fingerprint!=null && host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535) {
        authenticate {ok -> if(ok) work {outbox.dispatch(host,port.toInt(),sourceCode)}}
    }
    Text("Fila de alterações")
    commands.forEach {command ->
        val state=when(command.status) {
            "ACK_APPLIED" -> "Aplicado na origem; receba nova cópia para atualizar este painel"
            "CONFLICT" -> "Conflito: receba nova cópia e revise antes de refazer"
            "STALE_DATASET" -> "A origem restaurou outra base: receba nova cópia antes de editar"
            "NOT_FOUND" -> "Registro não encontrado na origem"
            "UNSUPPORTED" -> "Operação não aceita pela origem"
            "EXPIRED_UNCONFIRMED" -> "Prazo encerrado sem confirmação; confira a origem antes de refazer"
            else -> "Pendente; aplicação ainda não confirmada"
        }
        Text("${dateLabel(command.createdAt)} · ${command.id.take(8)} · $state")
    }
    if(busy) CircularProgressIndicator()
    AdminHelpPanel(vm,authenticate,sourceCode,host,port)
}
