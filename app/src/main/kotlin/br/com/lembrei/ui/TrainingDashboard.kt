package br.com.lembrei.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.lembrei.*
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.domain.*
import br.com.lembrei.family.CacheSource
import java.time.*

@Composable fun TrainingDashboard(vm:MainViewModel) {
    val app=LocalContext.current.applicationContext as LembreiApp
    val sessions by remember {app.db.training().history()}.collectAsStateWithLifecycle(initialValue=emptyList())
    val attempts by vm.attempts.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    var source by remember {mutableStateOf<CacheSource?>(null)}
    LaunchedEffect(sessions,attempts) {source=app.db.sync().cacheSource()}
    val zone=ZoneId.systemDefault()
    val today=LocalDate.now(zone)
    val from=today.minusDays(29)
    val until=today.plusDays(1)
    val summary=trainingSummary(sessions.map {TrainingActivity(it.startedAt,it.activeMillis,it.endedAt!=null,it.paused)},from,until,zone)
    Text("Histórico de exercícios neste aparelho",style=MaterialTheme.typography.headlineMedium)
    if(profile?.role==DeviceRole.ADMIN) {
        val cached=source
        if(cached==null)Text("Nenhuma data de cópia recebida foi confirmada. Não considere este painel atualizado com o aparelho da usuária.")
        else Text("Dados da origem em ${dateLabel(cached.snapshotAt)}; cópia recebida em ${dateLabel(cached.receivedAt)}. Pode haver atividades posteriores ainda não recebidas.")
    } else Text("Dados locais deste aparelho.")
    Text("Últimos 30 dias: $from a $today. Fuso: ${zone.id}.")
    Text("${summary.activeDays} dias com início de sessão e tempo ativo registrado em 30 dias; ${summary.sessions} sessões iniciadas.")
    Text("Tempo ativo registrado: ${summary.activeMillis/60_000} min ${summary.activeMillis/1_000%60}s. Tempo em pausa não entra na duração.")
    Text("Sessões encerradas: ${summary.ended}; pausadas e ainda abertas: ${summary.paused}; abertas sem pausa registrada: ${summary.ongoing}.")
    if(sessions.isEmpty() && attempts.isEmpty())Text("Nenhuma atividade registrada.")
    val comparable=attempts.filter {it.category!="Pessoal" && Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().let {day->day>=from && day<until}}
    Text("Respostas por categoria, nível e versão de política")
    if(comparable.isEmpty())Text("Nenhuma resposta com acerto verificável neste período.")
    comparable.groupBy {Triple(it.category,it.level,it.policy)}.toSortedMap(compareBy<Triple<String,Int,Int>> {it.first}.thenBy {it.second}.thenBy {it.third}).forEach {(group,rows)->
        Text("${group.first} · nível ${group.second} · política ${group.third}: ${rows.count {it.correct}} acertos e ${rows.count {!it.correct}} respostas sem acerto em ${rows.size} respostas; ${rows.sumOf {it.hints}} dicas utilizadas; ${rows.count {it.hints>0}} de ${rows.size} respostas com dicas.")
    }
    Text("As respostas podem incluir novas tentativas do mesmo exercício. Não são pessoas, sessões ou tarefas distintas. Categorias, níveis e políticas diferentes não são somados para inferir melhora ou dificuldade clínica.")
    Text("Sessões recentes — horário de início, categoria e tempo ativo")
    var visible by remember {mutableIntStateOf(10)}
    sessions.take(visible).forEach {row->
        val state=when {row.endedAt!=null -> "encerrada";row.paused -> "pausada, pode retomar";else -> "aberta; estado registrado nesta cópia"}
        val result=if(row.category=="Pessoal") "atividade de memória pessoal" else "${row.correct} acertos e ${row.errors} respostas sem acerto"
        Text("${dateLabel(row.startedAt)} · ${row.category} · ${row.activeMillis/60_000} min ${row.activeMillis/1_000%60}s · $state · $result.")
    }
    if(sessions.size>visible)LargeButton("Ver mais sessões") {visible+=10}
    Text("Resultados de exercícios, sem diagnóstico ou conclusão médica. Este painel não comprova melhora da memória.")
}
