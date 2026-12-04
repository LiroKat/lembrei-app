package br.com.lembrei.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import br.com.lembrei.MainViewModel
import br.com.lembrei.domain.PairingSession
import br.com.lembrei.family.*
import kotlinx.coroutines.*

@Composable fun PairingPanel(vm:MainViewModel,sourceDevice:Boolean,authenticate:((Boolean)->Unit)->Unit,onGranted:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val identity=remember {DeviceIdentity(context)}
    var name by remember {mutableStateOf("")}
    var publicCode by remember {mutableStateOf("")}
    var invitation by remember {mutableStateOf("")}
    var reply by remember {mutableStateOf("")}
    var offer by remember {mutableStateOf("")}
    var response by remember {mutableStateOf("")}
    var session by remember {mutableStateOf<PairingSession?>(null)}
    var pendingName by remember {mutableStateOf("")}
    var pendingCode by remember {mutableStateOf("")}
    var confirm by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    fun work(block:suspend()->Unit) {
        if(busy)return
        busy=true
        scope.launch {
            try {block()} catch(e:CancellationException) {throw e}
            catch(_:Exception) {vm.message.value="Pareamento não concluído. Confira os códigos e o prazo de cinco minutos; gere um novo convite se necessário."}
            finally {busy=false}
        }
    }
    fun copy(label:String,value:String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label,value))
    }
    Text("Pareamento presencial com prova do aparelho")
    Text("Compare pessoalmente os códigos dos dois aparelhos. O convite vale cinco minutos e só pode autorizar um familiar uma vez. Sair desta tela descarta o convite.")
    if(sourceDevice) {
        Field("Nome do familiar",name) {name=it}
        Field("Chave pública copiada do aparelho familiar",publicCode) {publicCode=it}
        LargeButton("Gerar convite para este familiar",!busy && name.trim().length in 1..80 && publicCode.isNotBlank()) {work {
            val frozenName=name.trim();val frozenCode=publicCode
            val prepared=withContext(Dispatchers.IO) {
                val keys=identity.keys()
                val created=PairingSession(keys,DeviceIdentity.publicKey(frozenCode))
                created to (identity.publicCode()+":"+DeviceIdentity.b64(created.challenge()))
            }
            session=prepared.first;invitation=prepared.second;pendingName=frozenName;pendingCode=frozenCode;reply=""
        }}
        if(invitation.isNotEmpty()) {
            Text("Confira no familiar: ${DeviceIdentity.fingerprint(DeviceIdentity.publicKey(pendingCode))}")
            LargeButton("Copiar convite de pareamento",!busy) {copy("Convite Lembrei",invitation)}
            Field("Resposta copiada do aparelho familiar",reply) {reply=it}
            LargeButton("Revisar autorização de $pendingName",!busy && reply.isNotBlank()) {confirm=true}
        }
    } else {
        Field("Convite recebido presencialmente da usuária",offer) {offer=it}
        val origin=remember(offer) {runCatching {
            require(offer.length<=40000)
            val parts=offer.split(':');require(parts.size==2)
            DeviceIdentity.publicKey(parts[0])
        }.getOrNull()}
        origin?.let {Text("Compare este código no aparelho da usuária: ${DeviceIdentity.fingerprint(it)}")}
        LargeButton("Conferi a origem: autenticar e responder",!busy && origin!=null) {
            val frozenOffer=offer
            authenticate {ok->if(ok)work {
                response=withContext(Dispatchers.IO) {
                    val parts=frozenOffer.split(':');require(parts.size==2 && frozenOffer.length<=40000)
                    val packet=DeviceIdentity.unb64(parts[1])
                    DeviceIdentity.b64(PairingSession.respond(packet,DeviceIdentity.publicKey(parts[0]),identity.keys(),System.currentTimeMillis()))
                }
            }}
        }
        if(response.isNotEmpty())LargeButton("Copiar resposta para a usuária",!busy) {copy("Resposta Lembrei",response)}
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Autorizar $pendingName?")},
        text={Text("Este familiar poderá ver lembretes, remédios, áudios e treinos do Lembrei!. A resposta será conferida antes de conceder acesso. Você concorda?")},
        confirmButton={TextButton(onClick={confirm=false;work {
            val proof=reply;val challenge=checkNotNull(session);val frozenName=pendingName;val frozenCode=pendingCode
            withContext(Dispatchers.IO) {
                challenge.consume(DeviceIdentity.unb64(proof))
                FamilyStore(context).grant(frozenName,frozenCode)
            }
            session=null;invitation="";reply="";onGranted()
            vm.message.value="Familiar autorizado após conferir a resposta e seu consentimento."
        }}) {Text("Concordo e conferi os aparelhos")}},
        dismissButton={TextButton(onClick={confirm=false}) {Text("Não permitir")}})
    if(busy)CircularProgressIndicator()
}
