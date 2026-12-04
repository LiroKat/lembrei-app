package br.com.lembrei.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.*
import br.com.lembrei.family.FamilyStore
import br.com.lembrei.family.SourceMetadataStore
import kotlinx.coroutines.*

@Composable fun HelpScreen(vm:MainViewModel) {
    val context=LocalContext.current
    val calls by vm.helpCalls.collectAsStateWithLifecycle()
    val call=calls.firstOrNull()
    val grants=remember {FamilyStore(context)}.all()
    val family=grants.firstOrNull {it.id==(call?.acceptedBy ?: call?.currentAdmin())}?.name ?: "seu familiar"
    Text("Preciso de ajuda",style=MaterialTheme.typography.headlineMedium)
    when(call?.state) {
        "QUEUED" -> {
            Text("Pedido guardado. Ainda não há confirmação de recebimento por $family.")
            Text("Se precisar falar agora, use o telefone. A fila não garante que alguém esteja conectado.")
        }
        "DELIVERED" -> Text("$family recebeu seu pedido. Aguardando alguém aceitar o atendimento.")
        "ACCEPTED" -> Text("$family aceitou ajudar. Você pode ligar para conversar.")
        "RESOLVED" -> Text("Atendimento encerrado pela família.")
        "CANCELLED" -> Text("Pedido cancelado.")
        "UNANSWERED" -> Text("Ninguém aceitou o pedido no prazo. Você pode ligar para a família.")
        else -> Text("Não consegui avisar a família pelo aplicativo.")
    }
    if(call?.state in setOf("QUEUED","DELIVERED","ACCEPTED")) {
        LargeButton("Cancelar pedido") {vm.cancelHelp(checkNotNull(call).id)}
    } else LargeButton("Tentar avisar novamente") {vm.requestHelp()}
    LargeButton("Abrir telefone") {context.startActivity(Intent(Intent.ACTION_DIAL))}
    HorizontalDivider()
    Text("Emergência médica é separada da ajuda familiar.")
    LargeButton("Abrir telefone para SAMU 192") {context.startActivity(Intent(Intent.ACTION_DIAL,Uri.parse("tel:192")))}
    Text("Compartilhamento e controle de outros aplicativos estão indisponíveis nesta versão.")
}

@Composable fun HelpTimeoutSettings(vm:MainViewModel) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val scope=rememberCoroutineScope()
    var seconds by rememberSaveable {mutableStateOf("120")}
    var revision by rememberSaveable {mutableStateOf(0L)}
    var busy by remember {mutableStateOf(false)}
    LaunchedEffect(revision) {
        if(revision==0L) {
            val configured=SourceMetadataStore(app,app.db).currentHelpSettings()
            seconds=(configured.timeoutMs/1_000).toString();revision=configured.revision
        }
    }
    Text("Tempo para chamar o próximo familiar")
    Field("Prazo por familiar em segundos (30 a 900)",seconds) {seconds=it}
    LargeButton("Salvar prazo de ajuda",!busy && revision>0 && (seconds.toIntOrNull() ?: 0) in 30..900) {
        val selectedSeconds=checkNotNull(seconds.toIntOrNull());val selectedRevision=revision
        busy=true
        scope.launch {
            try {revision=vm.configureHelpTimeout(selectedSeconds,selectedRevision).revision}
            catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.message.value="Não foi possível salvar. Recarregue o prazo e autentique novamente antes de revisar."}
            finally {busy=false}
        }
    }
    LargeButton("Recarregar prazo salvo",!busy) {revision=0}
}
