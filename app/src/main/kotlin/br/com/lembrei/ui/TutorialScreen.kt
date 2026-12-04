package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.MainViewModel
import br.com.lembrei.domain.*
import br.com.lembrei.memories.OfflineNarrator

@Composable fun TutorialScreen(vm: MainViewModel, narrator: OfflineNarrator, voice: Boolean, images: Boolean) {
    var topic by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableStateOf("") }
    var simulation by rememberSaveable { mutableStateOf(false) }
    Text("Me ajuda a fazer", style=MaterialTheme.typography.headlineMedium)
    if(simulation) {
        Text("SIMULAÇÃO — não envia dinheiro", style=MaterialTheme.typography.headlineSmall)
        Text("Exemplo fictício de formato brasileiro: +55 [DDD] [TELEFONE]. Os colchetes indicam onde entrariam os dígitos.")
        Text("O campo já mostra +55. O que você faz?")
        LargeButton("Confiro antes de repetir +55") { vm.message.value="Isso: confira o campo e a informação recebida. Não complete dígitos por suposição." }
        LargeButton("Não conheço o destinatário") { vm.message.value="Pare. Não pague. Confirme com a pessoa por um canal confiável." }
        LargeButton("Falta um número") { vm.message.value="Não adivinhe. Peça a chave completa e confirme com a pessoa." }
        LargeButton("Sair do treino Pix") { simulation=false }
        return
    }
    val guide=tutorials.firstOrNull { it.id==id }
    when {
        guide!=null -> {
            LaunchedEffect(guide.id) { vm.loadProgress("tutorial:${guide.id}:${guide.version}") }
            val progress by vm.progress.collectAsStateWithLifecycle()
            val step=progress.coerceIn(0,guide.steps.lastIndex)
            val reviewed=currentTutorialImage(guide,step)
            val instruction=reviewed?.instruction ?: guide.steps[step]
            Text(guide.title)
            Text("Etapa ${step+1} de ${guide.steps.size}")
            TutorialImageContent(reviewed,images)
            Text(instruction)
            if(voice) LargeButton("Ouvir novamente") { if(!narrator.speak(instruction)) vm.message.value="Voz offline indisponível; use o texto." }
            if(step<guide.steps.lastIndex) LargeButton("Próximo") { vm.setProgress("tutorial:${guide.id}:${guide.version}",step+1) }
            else Text("Fim do roteiro. Isto não confirma nenhuma ação em outro aplicativo.")
            if(step>0) LargeButton("Voltar uma etapa") { vm.setProgress("tutorial:${guide.id}:${guide.version}",step-1) }
            LargeButton("Me perdi — recomeçar") { vm.setProgress("tutorial:${guide.id}:${guide.version}",0) }
            LargeButton("Voltar aos guias") { id="" }
        }
        topic.isNotEmpty() -> {
            tutorials.filter { it.topic==topic }.forEach { tutorial -> LargeButton(tutorial.title) { id=tutorial.id } }
            if(topic=="Pix Banrisul") LargeButton("Treinar Pix sem dinheiro") { simulation=true }
            LargeButton("Voltar aos três temas") { topic="" }
        }
        else -> tutorials.map { it.topic }.distinct().forEach { name -> LargeButton(name) { topic=name } }
    }
}
