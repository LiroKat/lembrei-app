package br.com.lembrei.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import br.com.lembrei.MainViewModel
import br.com.lembrei.domain.matchesMemory
import br.com.lembrei.memories.OfflineAudio
import kotlinx.coroutines.*
import java.io.File

@Composable fun MemoryScreen(vm: MainViewModel) {
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current
    val audio=remember { OfflineAudio(context) }
    val scope=rememberCoroutineScope()
    val records by vm.memories.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var transcript by rememberSaveable { mutableStateOf("") }
    var path by rememberSaveable { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var searchAudio by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    fun start() {
        try {
            val file=audio.start()
            if(searching) searchAudio=file else path=file.absolutePath
            recording=true; title=""; transcript=""
        }
        catch (_: Exception) { vm.message.value="Não foi possível gravar. Confira microfone e espaço disponível." }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted) start() else vm.message.value="Microfone não autorizado. Você ainda pode consultar a lista."
    }
    fun requestStart(search: Boolean) {
        searching=search
        if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) start()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _, event ->
            if(event==Lifecycle.Event.ON_STOP && recording) {
                runCatching { audio.stop() }; recording=false
                if(searching) {searchAudio?.delete();searchAudio=null;searching=false;vm.message.value="Busca por voz interrompida."}
                else vm.message.value="A gravação parou. Confira o áudio antes de salvar."
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); audio.close(); searchAudio?.delete() }
    }
    Text("Onde guardei?",style=MaterialTheme.typography.headlineMedium)
    if(recording) {
        Text("Gravando. Limite de dois minutos.")
        LargeButton("Parar de gravar") {
            busy=true; recording=false
            scope.launch {
                try {
                    val file=withContext(Dispatchers.IO) { audio.stop() }
                    val text=withContext(Dispatchers.IO) { audio.transcribe(file) }
                    if(searching) query=text
                    else { transcript=text; title=text.take(120) }
                    if(text.isBlank()) vm.message.value="Não reconheci as palavras. Você pode ouvir e escrever um nome."
                } catch (e:CancellationException) {throw e}
                catch (_: Exception) { vm.message.value=if(searching)"Não consegui reconhecer a busca. Digite o nome do objeto." else "Não consegui reconhecer a fala. Ouça o áudio e escreva um nome." }
                finally {
                    if(searching) {searchAudio?.delete();searchAudio=null;searching=false}
                    busy=false
                }
            }
        }
    } else {
        LargeButton("Gravar onde guardei",!busy && path.isEmpty()) {requestStart(false)}
        LargeButton("Procurar falando",!busy && path.isEmpty()) {requestStart(true)}
    }
    if(busy) { CircularProgressIndicator(); Text("Reconhecendo no aparelho. Isso pode levar alguns instantes.") }
    if(path.isNotEmpty() && !recording && !searching && !busy) {
        MemoryDraftEditor(vm,File(path),title,transcript,onTitle={title=it},
            onPlay={runCatching {audio.play(File(path))}.onFailure {vm.message.value="Não consegui reproduzir este áudio."}},
            onDiscard={File(path).delete();path=""},onSaved={path="";title="";transcript=""})
    }
    Field("Procurar pelo nome",query) {query=it}
    if(records.isEmpty()) Text("Você ainda não gravou onde guardou objetos.")
    val filtered=records.filter {query.isBlank() || matchesMemory("${it.title} ${it.transcript}",query)}
    if(records.isNotEmpty() && filtered.isEmpty()) Text("Não encontrei esse objeto. Tente outra palavra ou veja a lista.")
    filtered.forEach { record ->
        Text(record.title)
        LargeButton("Ouvir: ${record.title}") { runCatching {audio.play(File(File(context.filesDir,"audio"),record.path))}.onFailure {vm.message.value="Áudio indisponível ou corrompido."} }
        LargeButton("Excluir: ${record.title}") {deleting=record.id}
    }
    if(query.isNotBlank()) LargeButton("Ver todos os objetos") {query=""}
    deleting?.let { id -> AlertDialog(onDismissRequest={deleting=null},text={Text("Excluir esta gravação deste aparelho?")},
        confirmButton={TextButton(onClick={records.firstOrNull {it.id==id}?.let(vm::deleteMemory); deleting=null}) {Text("Excluir")}},
        dismissButton={TextButton(onClick={deleting=null}) {Text("Manter")}}) }
}

@Composable internal fun MemoryDraftEditor(vm:MainViewModel,file:File,title:String,transcript:String,
    onTitle:(String)->Unit,onPlay:()->Unit,onDiscard:()->Unit,onSaved:()->Unit) {
    val scope=rememberCoroutineScope()
    var saving by remember(file) {mutableStateOf(false)}
    Field("Nome do objeto — confira antes de salvar",title,onTitle)
    if(transcript.isNotBlank()) Text("Texto reconhecido: $transcript")
    LargeButton("Ouvir gravação",onClick=onPlay)
    LargeButton("Salvar gravação",!saving && title.isNotBlank()) {
        if(!saving) {
            saving=true
            scope.launch {
                try {vm.saveMemory(title,transcript,file);onSaved()}
                catch(e:CancellationException) {throw e}
                catch(_:Exception) {vm.message.value="Não consegui salvar. Confira o nome e tente novamente. Sua gravação continua aqui."}
                finally {saving=false}
            }
        }
    }
    LargeButton("Descartar gravação",!saving,onClick=onDiscard)
}
