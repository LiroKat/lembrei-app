package br.com.lembrei.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.flow.map
import br.com.lembrei.LembreiApp
import br.com.lembrei.MainViewModel
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.domain.*
import br.com.lembrei.memories.OfflineNarrator
import br.com.lembrei.routine.toDraft
import java.time.*
import java.time.format.DateTimeFormatter

@Composable fun LargeButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick=onClick, enabled=enabled, modifier=Modifier.fillMaxWidth().heightIn(min=64.dp),
        contentPadding=PaddingValues(16.dp)) {
        Text(text,modifier=Modifier.fillMaxWidth(),textAlign=androidx.compose.ui.text.style.TextAlign.Center,
            fontSize=20.sp,lineHeight=28.sp)
    }
}
@Composable fun Field(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value=value, onValueChange=change, label={ Text(label) }, modifier=Modifier.fillMaxWidth())
}
@Composable fun LembreiScreen(vm: MainViewModel, initialId: String?, initialAlert:String?=null, launchSequence:Int=0,
    authenticate: ((Boolean)->Unit)->Unit) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val lifecycle=LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver {_,event->
            if(event==Lifecycle.Event.ON_START) vm.helpForeground(true)
            if(event==Lifecycle.Event.ON_STOP) {
                vm.helpForeground(false);app.foregroundLan.close();app.foregroundRemote.close()
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        if(lifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))vm.helpForeground(true)
        onDispose {lifecycle.lifecycle.removeObserver(observer);vm.helpForeground(false);app.foregroundLan.close();app.foregroundRemote.close()}
    }
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val role=profile?.role
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    val routinePlans by vm.routinePlans.collectAsStateWithLifecycle()
    var editingRoutineId by rememberSaveable {mutableStateOf("")}
    var editingRoutineRevision by rememberSaveable {mutableStateOf(0L)}
    val message by vm.message.collectAsStateWithLifecycle()
    val memoryState=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var screen by rememberSaveable(launchSequence) { mutableStateOf(when {
        initialId==null -> "home"
        initialAlert=="PREPARE" -> "prepare"
        initialAlert=="LEAVE" -> "leave"
        else -> "detail"
    }) }
    var selected by rememberSaveable(launchSequence) { mutableStateOf(initialId ?: "") }
    var detailFrom by rememberSaveable(launchSequence) {mutableStateOf("routine")}
    val unlocked by vm.adminUnlocked.collectAsStateWithLifecycle()
    LaunchedEffect(unlocked) {if(!unlocked && screen in setOf("admin","form"))screen="family"}
    val destination=when {
        profile==null -> "loading"
        role==null -> "profile"
        role==DeviceRole.ADMIN && !unlocked -> "unlock"
        role==DeviceRole.ADMIN && screen !in setOf("admin","family","settings","profile") -> "admin"
        screen in setOf("admin","form") && !unlocked -> "family"
        else -> screen
    }
    val previous=when(destination) {
        "prepare","leave" -> "detail"
        "detail" -> detailFrom
        "routine" -> "home"
        else -> null
    }
    BackHandler(enabled=role==DeviceRole.USER && previous!=null) {previous?.let {screen=it}}
    val narrator=remember { OfflineNarrator(context) }
    DisposableEffect(Unit) { onDispose { narrator.close() } }
    val font=if(prefs.largeText) 26.sp else 22.sp
    val colors=lightColorScheme(primary=Color(0xFF245E50), onPrimary=Color.White, background=Color(0xFFF8F7F1), onBackground=Color(0xFF182D28))
    val typography=Typography(bodyLarge=LocalTextStyle.current.copy(fontSize=font, lineHeight=font*1.4f))
    MaterialTheme(colorScheme=colors, typography=typography) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Text("Lembrei!", style=MaterialTheme.typography.headlineLarge)
                    if(role==DeviceRole.ADMIN && screen=="family") FamilyScreen(vm,authenticate) { screen="admin" }
                    when(destination) {
                        "loading" -> Text("Carregando o perfil deste aparelho…")
                        "profile" -> {
                            Text("Como este aparelho será usado?",style=MaterialTheme.typography.headlineMedium)
                            Text("No aparelho da usuária, o Lembrei! abre sem senha. No aparelho familiar, os dados ficam protegidos pela autenticação do Android. Escolher o perfil não concede acesso a outro aparelho: é preciso pareamento autorizado.")
                            LargeButton("Sou usuária") {
                                if(role==null) { vm.selectRole(DeviceRole.USER);screen="home" }
                                else authenticate { if(it) { vm.selectRole(DeviceRole.USER);screen="home" } }
                            }
                            LargeButton("Sou familiar administrador") {
                                authenticate { if(it) { vm.selectRole(DeviceRole.ADMIN);screen="admin" }
                                    else vm.message.value="Perfil familiar não ativado. Configure um bloqueio seguro no Android e autentique." }
                            }
                        }
                        "unlock" -> {
                            Text("Painel família bloqueado",style=MaterialTheme.typography.headlineMedium)
                            Text("Confirme sua identidade neste aparelho para consultar os dados recebidos e administrar o Lembrei!.")
                            LargeButton("Desbloquear painel família") {
                                authenticate { if(it) { if(screen!="family")screen="admin" } else vm.message.value="Autenticação não concluída. Os dados continuam bloqueados." }
                            }
                        }
                        "home" -> {
                            Text("O que vamos fazer hoje?", style=MaterialTheme.typography.headlineSmall)
                            Text("Seus lembretes de hoje")
                            val today=LocalDate.now()
                            val rows=reminders.filter { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate()==today }
                            if(rows.isEmpty()) Text("Nenhum lembrete cadastrado para hoje.")
                            rows.take(3).forEach { row -> LargeButton("${timeLabel(row.at)} — ${row.title}") { selected=row.id; detailFrom="home";screen="detail" } }
                            LargeButton("Minha rotina") { screen="routine" }
                            LargeButton("Me ajuda a fazer") { screen="tutorials" }
                            LargeButton("Treinar minha memória") { screen="training" }
                            LargeButton("Onde guardei?") { screen="memories" }
                            LargeButton("Preferências") { screen="settings" }
                            LargeButton("Quem pode me ajudar?") { screen="family" }
                        }
                        "routine" -> {
                            Text("Minha rotina", style=MaterialTheme.typography.headlineMedium)
                            if(!vm.scheduler.notifications()) Text("Notificações desativadas. Seus lembretes continuam nesta agenda.")
                            if(!vm.scheduler.precise()) Text("O Android pode atrasar os avisos. Ative alarmes nas preferências.")
                            if(reminders.isEmpty()) Text("Nenhum lembrete cadastrado.")
                            reminders.forEach { row -> LargeButton("${dateLabel(row.at)} — ${row.title}\n${stateLabel(row.state)}") { selected=row.id;detailFrom="routine";screen="detail" } }
                        }
                        "detail","leave" -> {
                            val row=reminders.firstOrNull { it.id==selected }
                            if(row==null) Text("Lembrete indisponível.") else {
                                if(destination=="leave" && row.kind=="APPOINTMENT")Text("Hora de sair",style=MaterialTheme.typography.headlineSmall)
                                Text(row.title, style=MaterialTheme.typography.headlineMedium)
                                val details=if(row.kind=="APPOINTMENT") {
                                    val draft=row.toDraft()
                                    val zone=ZoneId.of(draft.zone)
                                    val formatter=DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zone)
                                    buildList {
                                        add("Consulta: ${formatter.format(Instant.ofEpochMilli(row.at))} (${zone.id})")
                                        draft.leaveMinutes?.let {add("Saída: ${formatter.format(Instant.ofEpochMilli(row.at).minusSeconds(it*60L))}")}
                                        if(draft.location.isNotBlank())add("Local: ${draft.location}")
                                        if(draft.address.isNotBlank())add("Endereço: ${draft.address}")
                                        if(draft.contact.isNotBlank())add("Contato: ${draft.contact}")
                                        if(row.notes.isNotBlank())add(row.notes)
                                    }
                                } else listOf(dateLabel(row.at),row.notes,stateLabel(row.state)).filter {it.isNotBlank()}
                                details.forEach {Text(it)}
                                if(prefs.voice) LargeButton("Ouvir novamente") { if(!narrator.speak((listOf(row.title)+details).joinToString(". "))) vm.message.value="Voz pt-BR offline indisponível. Leia as instruções na tela." }
                                if(row.kind=="MEDICATION") {
                                    Text("A confirmação registra o que você contou. Não comprova que o remédio foi tomado.")
                                    LargeButton("Já tomei", row.state!="REPORTED_TAKEN") { vm.respond(row.id,DoseAction.CONFIRM) }
                                    LargeButton(if(row.state=="REPORTED_TAKEN") "Corrigir: ainda não tomei" else "Ainda não tomei") { vm.respond(row.id,DoseAction.NOT_YET) }
                                    val configuration=row.toDraft()
                                    if(configuration.permitsSnooze(10))LargeButton("Adiar 10 minutos",row.state!="REPORTED_TAKEN") { vm.snooze(row.id,10) }
                                    if(configuration.permitsSnooze(30))LargeButton("Adiar 30 minutos",row.state!="REPORTED_TAKEN") { vm.snooze(row.id,30) }
                                    Text("Se não sabe se tomou ou o que fazer, peça orientação ao profissional de saúde ou farmacêutico.")
                                } else {
                                    LargeButton("Começar a me preparar",row.steps.isNotBlank()) { screen="prepare" }
                                }
                            }
                        }
                        "prepare" -> key(selected) {
                            val row=reminders.firstOrNull { it.id==selected && it.kind=="APPOINTMENT" }
                            val steps=row?.steps?.lines()?.filter { it.isNotBlank() }.orEmpty()
                            val progressKey="prepare:$selected"
                            val progress by remember(progressKey) {app.db.records().observeProgress(progressKey)
                                .map {it?.step ?: 0}}.collectAsStateWithLifecycle(initialValue=-1)
                            if(row==null) Text("Consulta indisponível.")
                            else if(steps.isEmpty()) Text("Nenhuma etapa cadastrada.")
                            else if(progress<0)Text("Carregando seu preparo…") else {
                                Text("Preparar para sair")
                                Text(row.title)
                                val index=progress.coerceIn(0,steps.size)
                                Text(if(index==steps.size) "Você concluiu as etapas." else "Etapa ${index+1} de ${steps.size}: ${steps[index]}")
                                if(index<steps.size) LargeButton("Já fiz, continuar") { vm.setProgress("prepare:$selected",index+1) }
                                if(index>0) LargeButton("Etapa anterior") { vm.setProgress("prepare:$selected",index-1) }
                                if(prefs.voice && index<steps.size) LargeButton("Ouvir de novo") { if(!narrator.speak(steps[index])) vm.message.value="Narração offline indisponível." }
                                LargeButton("Recomeçar") { vm.setProgress("prepare:$selected",0) }
                            }
                        }
                        "memories" -> memoryState.SaveableStateProvider("memory") {MemoryScreen(vm)}
                        "tutorials" -> TutorialScreen(vm,narrator,prefs.voice,prefs.images)
                        "training" -> TrainingScreen(vm)
                        "settings" -> {
                            Text("Preferências")
                            LargeButton(if(prefs.largeText) "Letras: maiores" else "Letras: grandes") { vm.savePreferences(prefs.copy(largeText=!prefs.largeText)) }
                            LargeButton(if(prefs.voice) "Narração: ligada" else "Narração: desligada") { vm.savePreferences(prefs.copy(voice=!prefs.voice)) }
                            LargeButton(if(prefs.images) "Imagens: ligadas" else "Imagens: desligadas") { vm.savePreferences(prefs.copy(images=!prefs.images)) }
                            LargeButton("Testar voz offline") { if(!narrator.speak("Olá! Vamos fazer uma coisa de cada vez.")) vm.message.value="Não encontrei uma voz pt-BR offline instalada." }
                            val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.message.value=if(it) "Permissão concedida; teste os avisos neste aparelho." else "Notificações não autorizadas." }
                            LargeButton("Permitir notificações") {
                                if(Build.VERSION.SDK_INT>=33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            LargeButton("Ajustar alarmes no Android") {
                                if(Build.VERSION.SDK_INT>=31) context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${context.packageName}")))
                            }
                            LargeButton("Alterar perfil deste aparelho") { authenticate { if(it) screen="profile" } }
                        }
                        "family" -> if(role!=DeviceRole.ADMIN) FamilyScreen(vm,authenticate) { screen="admin" }
                        "admin" -> {
                            Text(if(role==DeviceRole.ADMIN) "Painel família" else "Configuração presencial")
                            LocalTutorialReview()
                            if(role==DeviceRole.ADMIN) {
                                Text("Cópia local recebida; pode estar desatualizada. Os dados do aparelho da usuária só mudam após confirmação do comando pela origem.")
                                LargeButton("Conexão, identidade e backups") {screen="family"}
                                LargeButton("Preferências deste aparelho") {screen="settings"}
                                AdminCommandsPanel(vm,authenticate)
                            } else {
                                LargeButton("Cadastrar lembrete") {editingRoutineId="";editingRoutineRevision=0;screen="form"}
                                routinePlans.forEach {plan ->
                                    LargeButton("Editar rotina: ${plan.draft.title}") {editingRoutineId=plan.id;editingRoutineRevision=plan.revision;screen="form"}
                                }
                                HelpTimeoutSettings(vm)
                                LocalMemoryLabelsPanel(vm)
                            }
                            if(role!=DeviceRole.ADMIN && (reminders.any {!it.schedulingEnabled} || routinePlans.any {!it.schedulingEnabled})) {
                                Text("Há avisos restaurados desativados. Confira todos os horários e dados antes de autorizar.")
                                LargeButton("Revisei a agenda: ativar avisos futuros") {vm.enableReviewedAlarms()}
                            }
                            TrainingDashboard(vm)
                            val audit by vm.audit.collectAsStateWithLifecycle()
                            Text("Auditoria local")
                            audit.take(20).forEach { Text("${dateLabel(it.at)} · ${it.actor} · ${it.action}") }
                        }
                        "form" -> {
                            val entry=routinePlans.firstOrNull {it.id==editingRoutineId && it.revision==editingRoutineRevision}
                            if(editingRoutineId.isNotEmpty() && entry==null) {
                                Text("A rotina mudou ou ainda não foi carregada. Volte à configuração para revisar a versão atual.")
                                LargeButton("Voltar à configuração") {screen="admin"}
                            } else key(editingRoutineId,editingRoutineRevision) {
                                RoutineEditor(entry?.draft) {draft->vm.saveRoutine(draft,entry)}
                            }
                        }
                        "help" -> HelpScreen(vm)
                    }
                    if(role==DeviceRole.USER && previous!=null) LargeButton("Voltar") {screen=previous}
                }
                Column(Modifier.padding(horizontal=20.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(role==DeviceRole.USER && destination!="help") LargeButton("Preciso de ajuda") {vm.requestHelp(); screen="help"}
                    if(role==DeviceRole.USER && destination!="home" && destination!="profile") LargeButton("Início") { vm.lockAdmin(); screen="home" }
                    if(role==DeviceRole.ADMIN && unlocked) {
                        if(destination!="admin") LargeButton("Painel família") {screen="admin"}
                        LargeButton("Bloquear painel família") {vm.lockAdmin()}
                    }
                }
            }
        }
        message?.let { text -> AlertDialog(onDismissRequest={vm.message.value=null},text={Text(text)},confirmButton={TextButton(onClick={vm.message.value=null}) {Text("Entendi")}}) }
    }
}

fun timeLabel(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
fun dateLabel(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
fun stateLabel(state: String) = when(state) { "REPORTED_TAKEN" -> "Confirmado por você"; "NOT_YET" -> "Ainda pendente"; "NO_RESPONSE" -> "Sem resposta"; else -> "Pendente" }
