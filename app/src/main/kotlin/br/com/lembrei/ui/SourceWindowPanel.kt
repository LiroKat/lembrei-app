package br.com.lembrei.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.*
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@Composable fun SourceWindowPanel(vm:MainViewModel,authenticate:((Boolean)->Unit)->Unit) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val scope=rememberCoroutineScope()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val state by SourceConnectionService.state.collectAsStateWithLifecycle()
    var consent by remember {mutableStateOf<String?>(null)}
    var busy by remember {mutableStateOf(false)}
    if(profile?.role!=DeviceRole.USER)return
    fun begin(transport:String) {
        authenticate {ok ->
            if(!ok)vm.message.value="Autenticação não concluída. A janela de backups não foi aberta."
            else {
                busy=true
                scope.launch {
                    try {
                        check(vm.adminUnlocked.value && app.profile.flow.first().role==DeviceRole.USER)
                        check(withContext(Dispatchers.IO) {FamilyStore(context).all().any {it.revokedAt==null}})
                        val endpoint=if(transport=="REMOTE")RemoteSettings(context).flow.first() else ""
                        check(transport!="REMOTE" || endpoint.isNotBlank())
                        app.foregroundLan.close();app.foregroundRemote.close()
                        SourceConnectionService.start(context,transport,endpoint)
                    } catch(e:CancellationException){throw e}
                    catch(_:Exception){vm.message.value="A janela não foi aberta. Confira perfil, autorização e notificações."}
                    finally {busy=false}
                }
            }
        }
    }
    HorizontalDivider()
    Text("Janela de backups e sincronização",style=MaterialTheme.typography.headlineSmall)
    Text("Permite aos familiares já autorizados receber cópias cifradas e sincronizar alterações por até 1 hora, mesmo ao sair desta tela. Uma notificação permanece visível e você pode encerrar a qualquer momento. Não compartilha a tela nem grava áudio.")
    Text(state.message)
    if(state.active) {
        state.port?.let {Text("Porta local da janela: $it")}
        state.until?.let {Text("Encerra até ${dateLabel(it)}; o Android pode interromper antes.")}
        LargeButton("Encerrar janela de backups") {SourceConnectionService.stop(context)}
    } else {
        LargeButton("Permitir backups nesta rede por até 1 hora",!busy) {consent="LAN"}
        LargeButton("Permitir backups pela internet por até 1 hora",!busy) {consent="REMOTE"}
        LargeButton("Conferir notificações do Lembrei!") {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
        }
        Text("Notificações precisam estar habilitadas. Internet usa o serviço autorizado configurado abaixo. A janela não reabre sozinha após encerramento, reinício ou interrupção do sistema; push ainda não está disponível.")
    }
    consent?.let {transport ->
        AlertDialog(onDismissRequest={consent=null},
            text={Text("Permitir aos familiares já autorizados acessar os dados do Lembrei! por ${if(transport=="LAN")"esta rede local" else "internet"} durante até 1 hora? A conexão pode usar dados móveis. A notificação terá um botão para encerrar.")},
            confirmButton={TextButton(onClick={consent=null;begin(transport)}) {Text("Permitir por até 1 hora")}},
            dismissButton={TextButton(onClick={consent=null}) {Text("Agora não")}})
    }
}
