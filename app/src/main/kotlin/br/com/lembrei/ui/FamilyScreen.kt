package br.com.lembrei.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.lembrei.*
import br.com.lembrei.family.*
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.backup.BackupDelivery
import br.com.lembrei.backup.BackupTransfers
import br.com.lembrei.domain.readBounded
import br.com.lembrei.domain.SnapshotCapacityException
import br.com.lembrei.data.DeviceRole
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File

@Composable fun FamilyScreen(vm:MainViewModel,authenticate:((Boolean)->Unit)->Unit,openAdmin:()->Unit) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val profile by vm.profile.collectAsStateWithLifecycle()
    val unlocked by vm.adminUnlocked.collectAsStateWithLifecycle()
    val sourceDevice=profile?.role==DeviceRole.USER
    val store=remember {FamilyStore(context)}
    val identity=remember {DeviceIdentity(context)}
    val backups=remember {BackupStore(context,app.db)}
    val scope=rememberCoroutineScope()
    var grants by remember {mutableStateOf(store.all())}
    var busy by remember {mutableStateOf(false)}
    var deliveries by remember {mutableStateOf<List<BackupDelivery>>(emptyList())}
    var receivedBackup by remember {mutableStateOf<File?>(null)}
    var receivedEndpoint by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(grants,busy) {
        if(!busy) deliveries=withContext(Dispatchers.IO) {grants.flatMap {app.db.backupDeliveries().forRecipient(it.id)}}
    }
    var ownCode by remember {mutableStateOf("")}
    var exportFile by remember {mutableStateOf<File?>(null)}
    var localConsent by remember {mutableStateOf(false)}
    var revoke by remember {mutableStateOf<FamilyGrant?>(null)}
    var sourceCode by rememberSaveable {mutableStateOf("")}
    var restorePacket by remember {mutableStateOf<ByteArray?>(null)}
    val lanPort by app.foregroundLan.port.collectAsStateWithLifecycle()
    val sourceWindow by SourceConnectionService.state.collectAsStateWithLifecycle()
    var host by rememberSaveable {mutableStateOf("")}
    var port by rememberSaveable {mutableStateOf("")}
    var recoveryPassword by remember {mutableStateOf("")}
    var recoveryBytes by remember {mutableStateOf<ByteArray?>(null)}
    fun work(block:suspend()->Unit) {busy=true;scope.launch {try {block()} catch(e:SnapshotCapacityException) {vm.message.value=e.message} catch(_:Exception) {vm.message.value="Operação não concluída. Confira identidade, autorização, arquivo e espaço disponível."} finally {busy=false}}}
    fun authenticatedWork(block:suspend()->Unit) {
        authenticate {ok->if(ok)work(block) else vm.message.value="Autenticação não concluída. O arquivo não foi importado nem exportado."}
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {uri->
        val file=exportFile
        if(uri!=null && file!=null) authenticatedWork {
            withContext(Dispatchers.IO) {context.contentResolver.openOutputStream(uri)?.use {out->file.inputStream().use {it.copyTo(out)}} ?: error("Destino indisponível")}
            vm.message.value="Pacote cifrado exportado. Isso não comprova recebimento nem restauração no celular familiar."
        }
    }
    val import=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {uri->
        if(uri!=null) authenticatedWork {
            val data=withContext(Dispatchers.IO) {context.contentResolver.openInputStream(uri)?.use {it.readBounded(65*1024*1024)} ?: error("Arquivo indisponível")}
            backups.verify(data,sourceCode)
            restorePacket=data
        }
    }
    val exportRecovery=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {uri->
        val data=recoveryBytes
        if(uri!=null && data!=null)authenticatedWork {
            withContext(Dispatchers.IO) {context.contentResolver.openOutputStream(uri)?.use {it.write(data)} ?: error("Destino indisponível")}
            recoveryBytes=null;recoveryPassword="";vm.message.value="Chave de recuperação cifrada exportada. Guarde a frase separadamente e teste a recuperação numa instalação isolada."
        }
    }
    val importRecovery=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {uri->
        if(uri!=null)authenticatedWork {
            withContext(Dispatchers.IO) {val bytes=context.contentResolver.openInputStream(uri)?.use {it.readBounded(20000)} ?: error("Arquivo indisponível");identity.recover(bytes,recoveryPassword.toCharArray())}
            recoveryPassword="";vm.message.value="Identidade recuperada neste aparelho. Confira a impressão da chave antes de abrir backups."
        }
    }
    if(profile?.role==DeviceRole.ADMIN && !unlocked) return
    Text("Quem pode me ajudar?",style=MaterialTheme.typography.headlineMedium)
    Text("Estas pessoas poderão ver lembretes, remédios, áudios e treinos. O compartilhamento de tela é separado e está indisponível nesta versão.")
    if(grants.none {it.revokedAt==null}) Text("Ainda não há familiares pareados. Nenhum dado foi enviado.")
    if(sourceDevice && grants.any {it.revokedAt==null}) Text("Cada backup comporta até 48 MiB antes da compactação e até 1.000 arquivos.")
    grants.forEach {grant->
        Text("${grant.name}: ${if(grant.revokedAt==null) "acesso autorizado" else "acesso revogado"}")
        Text("Identidade: ${grant.id.take(16)}")
        val latest=deliveries.filter {it.recipient==grant.id}.maxByOrNull {it.createdAt}
        val received=deliveries.filter {it.recipient==grant.id && it.receivedAt!=null}.maxByOrNull {it.receivedAt!!}
        if(received==null) Text("Nenhum recebimento confirmado por este aparelho familiar.")
        else Text("Arquivo cifrado recebido e conferido em ${dateLabel(received.receivedAt!!)}. Restauração de teste é uma verificação separada.")
        if(latest!=null && latest.receivedAt==null) Text("Cópia criada em ${dateLabel(latest.createdAt)}; recebimento ainda não confirmado.")
        if(sourceDevice && grant.revokedAt==null) {
            LargeButton("Revogar ${grant.name}",!busy) {revoke=grant}
            LargeButton("Preparar backup para ${grant.name}",!busy) {
                authenticate {ok->if(ok)work {exportFile=backups.createFor(grant);export.launch("lembrei-${grant.id.take(8)}.lmb")} }
            }
        }
    }
    LargeButton("Mostrar identidade deste aparelho",!busy) {work {ownCode=withContext(Dispatchers.IO) {identity.publicCode()}}}
    if(ownCode.isNotEmpty()) {
        Text("Compare este código pessoalmente: ${DeviceIdentity.fingerprint(DeviceIdentity.publicKey(ownCode))}")
        LargeButton("Copiar chave pública de pareamento") {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Identidade pública Lembrei",ownCode))
        }
    }
    PairingPanel(vm,sourceDevice,authenticate) {grants=store.all()}
    if(sourceDevice) {
        LargeButton("Configuração presencial neste aparelho",!busy) {localConsent=true}
    }
    HorizontalDivider()
    Text("Restaurar backup cifrado")
    Text("Confira pessoalmente a chave pública da origem. A identidade destinatária precisa ser a deste aparelho. Não restaure dados reais durante os testes.")
    Field("Chave pública da origem confiável",sourceCode) {sourceCode=it}
    if(sourceCode.isNotBlank()) runCatching {DeviceIdentity.fingerprint(DeviceIdentity.publicKey(sourceCode))}.getOrNull()?.let {Text("Código da origem a conferir: $it")}
    LargeButton("Selecionar backup para conferir",!busy && sourceCode.isNotBlank()) {authenticate {if(it)import.launch("application/octet-stream")}}
    HorizontalDivider()
    Text("Conexão local autorizada")
    if(lanPort==null && sourceDevice) LargeButton("Abrir conexão local por até 5 minutos",!busy && !sourceWindow.active) {authenticate {if(it)vm.openLocalConnection()}}
    else if(lanPort!=null) {Text("Conexão local aberta na porta $lanPort. Somente familiares pareados. Encerra após 5 minutos ou ao sair do aplicativo; pode continuar ao navegar no Lembrei!.");LargeButton("Encerrar conexão local") {app.foregroundLan.close()}}
    Field("IP local do aparelho de origem",host) {host=it}
    Field("Porta exibida na origem",port) {port=it}
    LargeButton("Receber backup cifrado pela rede local",!busy && sourceCode.isNotBlank()) {
        authenticate {if(it)work {
            val file=BackupTransfers.local(context,app.db,host,port.toInt(),sourceCode)
            receivedBackup=file;receivedEndpoint=null
            val packet=withContext(Dispatchers.IO) {file.readBytes()}
            backups.verify(packet,sourceCode)
            restorePacket=packet
        }}
    }
    LargeButton("Receber ou retomar backup pela internet",!busy && sourceCode.isNotBlank()) {
        authenticate {if(it)work {
            val endpoint=RemoteSettings(context).flow.first();require(endpoint.isNotBlank())
            val file=BackupTransfers.remote(context,app.db,endpoint,sourceCode)
            receivedBackup=file;receivedEndpoint=endpoint
            val packet=withContext(Dispatchers.IO) {file.readBytes()}
            backups.verify(packet,sourceCode);restorePacket=packet
        }}
    }
    receivedBackup?.let {file ->
        LargeButton("Reenviar confirmação do backup recebido",!busy && sourceCode.isNotBlank()) {
            authenticate {if(it)work {
                BackupTransfers.confirmReceipt(context,app.db,sourceCode,file,receivedEndpoint,host,port)
                vm.message.value="A origem confirmou o recibo do arquivo. Isso não comprova restauração em outro aparelho."
            }}
        }
    }
    HorizontalDivider()
    Text("Recuperação da identidade deste aparelho")
    OutlinedTextField(value=recoveryPassword,onValueChange={recoveryPassword=it},label={Text("Frase de recuperação — pelo menos 16 caracteres")},visualTransformation=PasswordVisualTransformation())
    LargeButton("Exportar chave de recuperação cifrada",!busy && recoveryPassword.length>=16) {authenticate {if(it)work {recoveryBytes=withContext(Dispatchers.IO) {identity.recovery(recoveryPassword.toCharArray())};exportRecovery.launch("lembrei-identidade-recuperacao.enc")}}}
    LargeButton("Recuperar identidade em instalação limpa",!busy && recoveryPassword.length>=16) {authenticate {if(it)importRecovery.launch("application/octet-stream")}}
    SourceWindowPanel(vm,authenticate)
    AutomaticBackupPanel(vm,authenticate,sourceCode,host,port)
    RemotePanel(vm,authenticate)
    Text("Push e cópias automáticas em segundo plano ainda não estão integrados. Preparar/exportar não significa backup entregue.")
    if(busy) CircularProgressIndicator()
    if(localConsent) AlertDialog(onDismissRequest={localConsent=false},text={Text("Permitir que a pessoa ao seu lado configure dados neste aparelho agora?")},
        confirmButton={TextButton(onClick={localConsent=false;authenticate {if(it)openAdmin()}}) {Text("Concordo")}},dismissButton={TextButton(onClick={localConsent=false}) {Text("Agora não")}})
    revoke?.let {grant->AlertDialog(onDismissRequest={revoke=null},text={Text("Interromper novos acessos de ${grant.name}? Cópias já recebidas não podem ser apagadas com garantia.")},
        confirmButton={TextButton(onClick={store.revoke(grant.id);grants=store.all();revoke=null}) {Text("Revogar")}},dismissButton={TextButton(onClick={revoke=null}) {Text("Manter")}})}
    restorePacket?.let {packet->AlertDialog(onDismissRequest={restorePacket=null},text={Text("Assinatura e conteúdo conferidos. Substituir agenda, áudios e treinos deste aparelho? Será preservada uma cópia cifrada anterior. Alarmes não serão ativados automaticamente.")},
        confirmButton={TextButton(onClick={restorePacket=null;authenticate {if(it)work {backups.restore(packet,sourceCode,true);vm.message.value="Dados restaurados. Confira a agenda antes de ativar qualquer aviso."}}}) {Text("Confirmar restauração")}},
        dismissButton={TextButton(onClick={restorePacket=null}) {Text("Cancelar")}})}
}
