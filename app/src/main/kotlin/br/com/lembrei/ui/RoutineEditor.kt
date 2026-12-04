package br.com.lembrei.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import br.com.lembrei.domain.RoutineDraft
import java.time.*

@Composable fun RoutineEditor(initial:RoutineDraft?=null,busy:Boolean=false,onSave:(RoutineDraft)->Unit) {
    val initialZone=runCatching {ZoneId.of(initial?.zone ?: ZoneId.systemDefault().id)}.getOrDefault(ZoneId.systemDefault())
    var title by rememberSaveable(initial) {mutableStateOf(initial?.title ?: "")}
    var notes by rememberSaveable(initial) {mutableStateOf(initial?.notes ?: "")}
    var date by rememberSaveable(initial) {mutableStateOf(initial?.startDate ?: initial?.let {Instant.ofEpochMilli(it.at).atZone(initialZone).toLocalDate().toString()} ?: LocalDate.now(initialZone).toString())}
    var time by rememberSaveable(initial) {mutableStateOf(initial?.time ?: "08:00")}
    var zone by rememberSaveable(initial) {mutableStateOf(initialZone.id)}
    var medication by rememberSaveable(initial) {mutableStateOf(initial?.kind!="APPOINTMENT")}
    var daily by rememberSaveable(initial) {mutableStateOf(initial?.daily ?: false)}
    var end by rememberSaveable(initial) {mutableStateOf(initial?.endDate ?: "")}
    var limit by rememberSaveable(initial) {mutableStateOf((initial?.repeatLimit ?: 3).toString())}
    var minutes by rememberSaveable(initial) {mutableStateOf((initial?.repeatMinutes ?: 10).toString())}
    var sound by rememberSaveable(initial) {mutableStateOf(initial?.sound ?: true)}
    var vibrate by rememberSaveable(initial) {mutableStateOf(initial?.vibrate ?: true)}
    var snooze10 by rememberSaveable(initial) {mutableStateOf(initial?.snooze10 ?: true)}
    var snooze30 by rememberSaveable(initial) {mutableStateOf(initial?.snooze30 ?: true)}
    var location by rememberSaveable(initial) {mutableStateOf(initial?.location ?: "")}
    var address by rememberSaveable(initial) {mutableStateOf(initial?.address ?: "")}
    var contact by rememberSaveable(initial) {mutableStateOf(initial?.contact ?: "")}
    var steps by rememberSaveable(initial) {mutableStateOf(initial?.steps ?: "")}
    var dayBefore by rememberSaveable(initial) {mutableStateOf(initial?.dayBefore ?: false)}
    var prepare by rememberSaveable(initial) {mutableStateOf(initial?.prepareMinutes?.toString() ?: "")}
    var leave by rememberSaveable(initial) {mutableStateOf(initial?.leaveMinutes?.toString() ?: "")}
    var error by remember {mutableStateOf(false)}
    var review by remember {mutableStateOf<RoutineDraft?>(null)}
    Text(if(initial==null)"Cadastrar rotina" else "Editar rotina",style=MaterialTheme.typography.headlineMedium)
    LargeButton(if(medication)"Tipo: medicamento" else "Tipo: compromisso",!busy && initial==null) {medication=!medication}
    if(initial!=null)Text("Para outro tipo de rotina, cadastre uma nova e preserve o histórico desta.")
    Field("Nome confirmado pela família",title) {title=it}
    Field("Instruções informadas — não sugerimos doses",notes) {notes=it}
    Field("Data de início (AAAA-MM-DD)",date) {date=it}
    Field("Hora (HH:MM)",time) {time=it}
    Field("Fuso do local",zone) {zone=it}
    Text("Exemplo de fuso: America/Sao_Paulo. Confira o horário do local do compromisso.")
    if(medication) {
        LargeButton(if(daily)"Repetir diariamente: sim" else "Repetir diariamente: não",!busy) {daily=!daily}
        if(daily)Field("Data de fim (opcional)",end) {end=it}
        Field("Limite de avisos",limit) {limit=it}
        Field("Minutos entre avisos",minutes) {minutes=it}
        Text("Limite: 1 a 10 avisos. Intervalo: 1 a 1440 minutos; o Android pode adiar a entrega.")
        LargeButton("Permitir adiar 10 minutos: ${if(snooze10)"sim" else "não"}",!busy) {snooze10=!snooze10}
        LargeButton("Permitir adiar 30 minutos: ${if(snooze30)"sim" else "não"}",!busy) {snooze30=!snooze30}
        if(initial!=null)Text("As novas opções valem para lembretes futuros. Os que já chegaram ao horário mantêm as opções anteriores e os adiamentos registrados.")
    } else {
        Field("Local (opcional)",location) {location=it}
        Field("Endereço (opcional)",address) {address=it}
        Field("Contato (opcional)",contact) {contact=it}
        Field("Preparação: uma etapa por linha",steps) {steps=it}
        LargeButton(if(dayBefore)"Avisar no dia anterior: sim" else "Avisar no dia anterior: não",!busy) {dayBefore=!dayBefore}
        Field("Preparar: minutos antes (opcional)",prepare) {prepare=it}
        Field("Sair: minutos antes (opcional)",leave) {leave=it}
        Text("Defina a saída manualmente; não estimamos o trajeto. Antecedência opcional: 1 a 10080 minutos.")
    }
    LargeButton(if(sound)"Som solicitado: sim" else "Som solicitado: não",!busy) {sound=!sound}
    LargeButton(if(vibrate)"Vibração solicitada: sim" else "Vibração solicitada: não",!busy) {vibrate=!vibrate}
    Text("As permissões e configurações do Android podem limitar os avisos. A configuração não registra tomada de medicamento.")
    if(error)Text("Confira datas, horários, fuso e limites antes de continuar.")
    LargeButton("Revisar rotina",!busy) {
        review=runCatching {
            val local=LocalDate.parse(date).atTime(LocalTime.parse(time));val tz=ZoneId.of(zone)
            val offsets=tz.rules.getValidOffsets(local);require(offsets.isNotEmpty())
            val at=local.toInstant(offsets.first()).toEpochMilli()
            fun optional(value:String)=value.trim().takeIf {it.isNotEmpty()}?.toInt()
            RoutineDraft(title.trim(),at,if(medication)"MEDICATION" else "APPOINTMENT",notes,zone,
                medication&&daily,time,if(medication)"" else steps,date,
                if(medication&&daily)end.takeIf {it.isNotBlank()} else null,
                if(medication)limit.toInt() else 1,if(medication)minutes.toInt() else 10,sound,vibrate,
                if(medication)"" else location,if(medication)"" else address,if(medication)"" else contact,
                !medication&&dayBefore,if(medication)null else optional(prepare),if(medication)null else optional(leave),
                snooze10=snooze10,snooze30=snooze30).validated()
        }.getOrNull()
        error=review==null
    }
    review?.let {draft ->
        val whenText=Instant.ofEpochMilli(draft.at).atZone(ZoneId.of(draft.zone)).toString()
        val summary=buildString {
            appendLine(draft.title);appendLine(whenText)
            appendLine(if(draft.daily)"Diariamente até ${draft.endDate ?: "sem data final"}" else "Ocorrência única")
            if(draft.notes.isNotBlank())appendLine(draft.notes)
            if(draft.kind=="MEDICATION") {
                appendLine("Até ${draft.repeatLimit} avisos, intervalo de ${draft.repeatMinutes} minutos.")
                appendLine("Adiar 10 minutos: ${if(draft.snooze10)"permitido" else "desativado"}; 30 minutos: ${if(draft.snooze30)"permitido" else "desativado"}.")
            }
            else {
                listOf(draft.location,draft.address,draft.contact).filter {it.isNotBlank()}.forEach {appendLine(it)}
                if(draft.dayBefore)appendLine("Avisar no dia anterior.")
                draft.prepareMinutes?.let {appendLine("Preparar $it minutos antes.")}
                draft.leaveMinutes?.let {appendLine("Sair $it minutos antes.")}
                if(draft.steps.isNotBlank())appendLine(draft.steps)
            }
            appendLine("Som solicitado: ${if(draft.sound)"sim" else "não"}; vibração: ${if(draft.vibrate)"sim" else "não"}.")
            append("Em horário duplicado pela mudança de fuso, usamos o primeiro deslocamento. Confira antes de confirmar.")
        }
        AlertDialog(onDismissRequest={review=null},title={Text("Conferir configuração")},
            text={Text(summary,Modifier.verticalScroll(rememberScrollState()))},
            confirmButton={TextButton(enabled=!busy,onClick={review=null;onSave(draft)}) {Text("Confirmar configuração")}},
            dismissButton={TextButton(onClick={review=null}) {Text("Voltar e corrigir")}})
    }
}
