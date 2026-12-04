package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import br.com.lembrei.data.Preferences
import br.com.lembrei.family.SourceSettingsSnapshot

@Composable fun SourceSettingsEditor(snapshot:SourceSettingsSnapshot,busy:Boolean,
    onPreferences:(Preferences)->Unit,onHelpTimeout:(Long)->Unit) {
    var voice by rememberSaveable {mutableStateOf(snapshot.voice)}
    var images by rememberSaveable {mutableStateOf(snapshot.images)}
    var large by rememberSaveable {mutableStateOf(snapshot.largeText)}
    var seconds by rememberSaveable {mutableStateOf((snapshot.helpTimeoutMs/1000).toString())}
    var reviewedPreferences by remember {mutableStateOf<Preferences?>(null)}
    var reviewedTimeout by remember {mutableStateOf<Long?>(null)}
    Text("Configurações do aparelho da usuária",style=MaterialTheme.typography.headlineSmall)
    Text("Valores da cópia recebida. Uma nova cópia atualiza este formulário. Alterações aguardam confirmação da origem.")
    LargeButton("Narração na origem: ${if(voice)"ligada" else "desligada"}",!busy) {voice=!voice}
    LargeButton("Imagens na origem: ${if(images)"ligadas" else "desligadas"}",!busy) {images=!images}
    LargeButton("Letras na origem: ${if(large)"maiores" else "grandes"}",!busy) {large=!large}
    LargeButton("Revisar preferências da origem",!busy) {reviewedPreferences=Preferences(voice,images,large)}
    Field("Prazo na origem por familiar em segundos (30 a 900)",seconds) {seconds=it}
    LargeButton("Revisar prazo da origem",!busy && (seconds.toLongOrNull() ?: 0) in 30..900) {reviewedTimeout=seconds.toLong()*1000}
    reviewedPreferences?.let {value->AlertDialog(onDismissRequest={reviewedPreferences=null},title={Text("Conferir preferências da origem")},
        text={Text("Narração: ${if(value.voice)"ligada" else "desligada"}. Imagens: ${if(value.images)"ligadas" else "desligadas"}. Letras: ${if(value.largeText)"maiores" else "grandes"}.")},
        confirmButton={TextButton(enabled=!busy,onClick={reviewedPreferences=null;onPreferences(value)}) {Text("Confirmar preferências")}},
        dismissButton={TextButton(onClick={reviewedPreferences=null}) {Text("Voltar")}})}
    reviewedTimeout?.let {value->AlertDialog(onDismissRequest={reviewedTimeout=null},title={Text("Conferir prazo da origem")},
        text={Text("${value/1000} segundos por familiar nos próximos pedidos. Pedidos em andamento mantêm seus prazos.")},
        confirmButton={TextButton(enabled=!busy,onClick={reviewedTimeout=null;onHelpTimeout(value)}) {Text("Confirmar prazo")}},
        dismissButton={TextButton(onClick={reviewedTimeout=null}) {Text("Voltar")}})}
}
