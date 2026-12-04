package br.com.lembrei.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import br.com.lembrei.MainViewModel
import br.com.lembrei.LembreiApp
import br.com.lembrei.data.TrainingStore
import br.com.lembrei.domain.readBounded
import kotlinx.coroutines.*
import java.io.File

@Composable fun TrainingScreen(vm: MainViewModel) {
    val context=LocalContext.current
    val app=context.applicationContext as LembreiApp
    val store=remember {TrainingStore(app.db)}
    val pending=remember {app.db.training().pending()}
    val sessions=remember {app.db.training().history()}
    val session by pending.collectAsStateWithLifecycle(initialValue=null)
    val history by sessions.collectAsStateWithLifecycle(initialValue=emptyList())
    val scope=rememberCoroutineScope()
    val lifecycleOwner=LocalLifecycleOwner.current
    var ready by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    fun work(block:suspend()->Unit) {
        if(busy)return
        busy=true
        scope.launch {
            try {block()} catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.message.value="Não consegui guardar esta etapa do treino. Tente novamente."}
            finally {busy=false}
        }
    }
    LaunchedEffect(Unit) {
        try {
            app.db.training().current()?.let {store.pause(it.id)}
            ready=true
        } catch(e:CancellationException) {throw e}
        catch(_:Exception) {vm.message.value="Não consegui abrir o treino guardado. Volte ao início e tente novamente."}
    }
    DisposableEffect(session?.id,lifecycleOwner) {
        val id=session?.id
        val observer=LifecycleEventObserver {_,event->if(event==Lifecycle.Event.ON_STOP && id!=null)vm.pauseTraining(id)}
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if(id!=null)vm.pauseTraining(id)
        }
    }
    LaunchedEffect(session?.id,session?.paused,ready) {
        val row=session
        if(ready && row!=null && !row.paused) lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                var last=android.os.SystemClock.elapsedRealtime()
                while(isActive) {
                    delay(1000)
                    val current=android.os.SystemClock.elapsedRealtime()
                    store.advance(row.id,current-last)
                    last=current
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.pauseTraining(row.id);vm.message.value="O treino foi pausado porque não consegui guardar o tempo de atividade."}
        }
    }
    var personalName by rememberSaveable { mutableStateOf("") }
    val personalPhoto by vm.personalPhoto.collectAsStateWithLifecycle()
    LaunchedEffect(personalPhoto?.path,personalPhoto?.label) { personalName=personalPhoto?.label ?: "" }
    val photoPath=personalPhoto?.path ?: "training-personal.jpg"
    val photo=File(context.filesDir,photoPath)
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null) runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes=input.readBounded(8*1024*1024)
                require(bytes.size<=8*1024*1024)
                val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                require(bounds.outWidth in 1..12000 && bounds.outHeight in 1..12000)
                val options=BitmapFactory.Options().apply {inSampleSize=maxOf(1,maxOf(bounds.outWidth,bounds.outHeight)/1200)}
                val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,options) ?: error("Imagem inválida")
                val output=File(context.filesDir,"personal-${java.util.UUID.randomUUID()}.jpg")
                try {
                    output.outputStream().use {check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,80,it))}
                    vm.savePersonalPhoto(output)
                } catch(e:Exception) {output.delete();throw e} finally {bitmap.recycle()}
            }
        }.onFailure {vm.message.value="Não consegui guardar a foto. Use uma imagem menor, autorizada pela pessoa."}
    }
    Text("Treinar minha memória",style=MaterialTheme.typography.headlineMedium)
    Text("Faça no seu ritmo. Você pode parar ou pular quando quiser. Cerca de cinco minutos é um começo.")
    if(!ready) {Text("Conferindo seu treino…");return}
    val categories=listOf("Cotidiano", "Palavras", "Atenção", "Visual", "Pessoal")
    val row=session
    if(row==null) {
        history.firstOrNull {it.endedAt!=null}?.let {ended->
            Text("Último treino: ${ended.category} · ${ended.activeMillis/1000}s de atividade.")
            if(ended.category!="Pessoal") Text("Acertos: ${ended.correct} · Tentativas para rever: ${ended.errors} · Pontos: ${ended.correct*10}")
        }
        categories.forEach {name-> LargeButton(name,!busy) {work {store.start(name)}} }
        return
    }
    val category=row.category;val level=row.level;val round=row.round;val showing=row.showing;val hints=row.hints
    if(category=="Pessoal") Text("Memórias pessoais") else {
        Text("$category — nível $level")
        Text("Acertos: ${row.correct} · Tentativas para rever: ${row.errors} · Pontos: ${row.correct*10}")
    }
    if(row.paused) {
        Text("Treino pausado. Seu progresso está guardado. Tempo de atividade: ${row.activeMillis/1000}s.")
        LargeButton("Retomar meu treino",!busy) {work {store.resume(row.id)}}
        LargeButton("Encerrar e guardar resultado",!busy) {work {store.finish(row.id)}}
        return
    }
    if(row.activeMillis>=row.targetMillis) {
        Text("Você já praticou cerca de ${row.targetMillis/60_000} minutos. Quer descansar?")
        LargeButton("Descansar agora",!busy) {work {store.finish(row.id)}}
        LargeButton("Estou confortável: mais um minuto",!busy && row.targetMillis<900_000) {work {store.extend(row.id)}}
    }
    if(category=="Pessoal") {
        Text("Use apenas uma foto com consentimento da pessoa. Ela fica neste aparelho.")
        LargeButton("Escolher foto autorizada") {picker.launch("image/*")}
        Field("Nome ou lembrança da foto",personalName) {personalName=it}
        LargeButton("Guardar nome ou lembrança",personalName.trim().length in 1..120 && personalPhoto!=null) {vm.savePersonalPhotoLabel(personalName)}
        val bitmap=remember(photoPath) { if(photoPath.isNotEmpty() && photo.isFile) BitmapFactory.decodeFile(photo.path) else null }
        if(bitmap!=null) {
            Image(bitmap.asImageBitmap(),contentDescription="Foto pessoal escolhida com consentimento",modifier=Modifier.fillMaxWidth().heightIn(max=250.dp))
            Text("O que esta foto faz você lembrar?")
            LargeButton("Mostrar o nome ou lembrança",personalName.isNotBlank()) {vm.message.value=personalName}
            Text("Nesta categoria, você relata que participou; o aplicativo não avalia sua lembrança.")
            LargeButton("Contei uma lembrança",!busy) {work {store.answer(row.id,true);vm.message.value="Lembrança registrada como atividade relatada. Não é uma avaliação médica."}}
        }
    } else {
        val words=listOf("chave", "bolsa", "documento", "óculos", "água")
        val target=words[round%words.size]
        val prompt=when(category) {
            "Cotidiano" -> if(showing) "Vamos lembrar: $target, ${words[(round+1)%words.size]}." else "Qual era o primeiro objeto?"
            "Palavras" -> "Qual palavra combina com: ${if(target=="chave") "abrir uma porta" else if(target=="bolsa") "carregar objetos" else if(target=="documento") "identificação" else if(target=="óculos") "ajudar a enxergar" else "beber"}?"
            "Atenção" -> "Qual palavra aparece duas vezes? $target · ${words[(round+1)%words.size]} · $target"
            else -> if(showing) "À esquerda: $target. À direita: ${words[(round+1)%words.size]}." else "Qual objeto estava à esquerda?"
        }
        Text(prompt)
        if((category=="Cotidiano" || category=="Visual") && showing) LargeButton("Estou pronta para lembrar",!busy) {work {store.reveal(row.id)}}
        else {
            if(hints>0) Text(if(hints==1) "Uma pista: começa com ${target.first().uppercase()}." else "Vamos juntos: a palavra é $target.")
            words.shuffled(kotlin.random.Random(round)).take(if(level<3)3 else 5).let { choices ->
                val options=if(target in choices) choices else choices.dropLast(1)+target
                options.forEach {option -> LargeButton(option,!busy) {work {store.answer(row.id,option==target)}} }
            }
        }
        LargeButton("Pular esta atividade",!busy) {work {store.skip(row.id)}}
    }
    LargeButton("Pausar sem perder pontos",!busy) {work {store.pause(row.id)}}
    LargeButton("Encerrar e guardar resultado",!busy) {work {store.finish(row.id)}}
    Text("Estes resultados descrevem apenas os exercícios. Não indicam diagnóstico ou melhora clínica.")
}
