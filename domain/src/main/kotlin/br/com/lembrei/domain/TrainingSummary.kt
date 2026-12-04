package br.com.lembrei.domain

import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant

data class TrainingActivity(val startedAt:Long,val activeMillis:Long,val ended:Boolean,val paused:Boolean)
data class TrainingSummary(val sessions:Int,val activeDays:Int,val activeMillis:Long,val ended:Int,val paused:Int,val ongoing:Int)

fun trainingSummary(rows:List<TrainingActivity>,from:LocalDate,until:LocalDate,zone:ZoneId):TrainingSummary {
    require(from<until)
    val selected=rows.filter {Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate().let {day->day>=from && day<until}}
    require(selected.all {it.activeMillis>=0})
    val days=selected.filter {it.activeMillis>0}.map {Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate()}.toSet().size
    val active=selected.fold(0L) {total,row->Math.addExact(total,row.activeMillis)}
    return TrainingSummary(selected.size,days,active,selected.count {it.ended},selected.count {!it.ended && it.paused},selected.count {!it.ended && !it.paused})
}
