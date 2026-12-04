package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.MainViewModel
import br.com.lembrei.data.MemoryRecord
import kotlinx.coroutines.*

@Composable fun MemoryLabelsPanel(vm:MainViewModel,busy:Boolean=false,onSave:(MemoryRecord,String,()->Unit)->Unit) {
    val records by vm.memories.collectAsStateWithLifecycle()
    var selected by rememberSaveable {mutableStateOf("")}
    var revision by rememberSaveable {mutableStateOf(0L)}
    Text("Nomes dos objetos gravados",style=MaterialTheme.typography.headlineSmall)
    if(records.isEmpty())Text("Nenhum objeto gravado nesta lista.")
    records.forEach {record->LargeButton("Corrigir nome: ${record.title}",!busy) {selected=record.id;revision=record.revision}}
    if(selected.isNotEmpty()) {
        val record=records.firstOrNull {it.id==selected && it.revision==revision}
        if(record==null)Text("O registro mudou ou não está disponível. Atualize a lista e selecione novamente.")
        else key(selected,revision) {MemoryLabelEditor(record.title,busy) {title->onSave(record,title) {selected=""}}}
        LargeButton("Fechar correção do nome",!busy) {selected=""}
    }
}

@Composable fun MemoryLabelEditor(initial:String,busy:Boolean=false,onSave:(String)->Unit) {
    var title by rememberSaveable(initial) {mutableStateOf(initial)}
    var reviewed by remember {mutableStateOf<String?>(null)}
    Field("Nome corrigido do objeto",title) {title=it}
    Text("A gravação e o texto originalmente reconhecido serão preservados.")
    LargeButton("Revisar nome",!busy && title.trim().length in 1..200 && title.length<=200) {reviewed=title.trim()}
    reviewed?.let {label->AlertDialog(onDismissRequest={reviewed=null},title={Text("Conferir nome do objeto")},
        text={Text(label)},confirmButton={TextButton(enabled=!busy,onClick={reviewed=null;onSave(label)}) {Text("Confirmar nome")}},
        dismissButton={TextButton(onClick={reviewed=null}) {Text("Voltar")}})}
}

@Composable fun LocalMemoryLabelsPanel(vm:MainViewModel) {
    val scope=rememberCoroutineScope()
    var busy by remember {mutableStateOf(false)}
    MemoryLabelsPanel(vm,busy) {record,title,done->
        busy=true
        scope.launch {
            try {vm.renameMemory(record,title);done()}
            catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.message.value="Não foi possível corrigir o nome. Confira o registro e autentique novamente."}
            finally {busy=false}
        }
    }
}
