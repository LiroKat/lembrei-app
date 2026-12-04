package br.com.lembrei.domain

import java.time.*

data class RoutineDraft(val title:String,val at:Long,val kind:String="MEDICATION",val notes:String="",
    val zone:String="America/Sao_Paulo",val daily:Boolean=false,val time:String="08:00",val steps:String="",
    val startDate:String?=null,val endDate:String?=null,val repeatLimit:Int=3,val repeatMinutes:Int=10,
    val sound:Boolean=true,val vibrate:Boolean=true,val location:String="",val address:String="",val contact:String="",
    val dayBefore:Boolean=false,val prepareMinutes:Int?=null,val leaveMinutes:Int?=null,val snooze10:Boolean=true,val snooze30:Boolean=true) {
    fun permitsSnooze(minutes:Int):Boolean=kind=="MEDICATION" && when(minutes) {10->snooze10;30->snooze30;else->false}
    fun validated():RoutineDraft {
        require(title.trim().length in 1..120 && notes.length<=2000 && steps.length<=4000)
        require(kind in setOf("MEDICATION","APPOINTMENT") && (!daily || kind=="MEDICATION"))
        require(at>=0 && zone.length<=80 && repeatLimit in 1..10 && repeatMinutes in 1..1440)
        require(location.length<=200 && address.length<=500 && contact.length<=200)
        val zoneId=ZoneId.of(zone);val localTime=LocalTime.parse(time)
        require(localTime.second==0 && localTime.nano==0)
        val start=startDate?.let(LocalDate::parse);val end=endDate?.let(LocalDate::parse)
        require(start==null || end==null || end>=start)
        val selected=(start ?: Instant.ofEpochMilli(at).atZone(zoneId).toLocalDate()).atTime(localTime)
        require(zoneId.rules.getValidOffsets(selected).isNotEmpty()) {"Esse horário não existe no fuso escolhido"}
        if(kind=="MEDICATION")require(!dayBefore && prepareMinutes==null && leaveMinutes==null)
        listOfNotNull(prepareMinutes,leaveMinutes).forEach {require(it in 1..10080)}
        if(kind=="APPOINTMENT")appointmentAlertTimes(at,zoneId,dayBefore,prepareMinutes,leaveMinutes)
        return copy(title=title.trim())
    }
    fun nextAfter(now:Long):Long? {
        validated()
        if(!daily)return at.takeIf {it>now && permits(it)}
        val zoneId=ZoneId.of(zone);val localTime=LocalTime.parse(time)
        var date=maxOf(Instant.ofEpochMilli(now).atZone(zoneId).toLocalDate(),
            startDate?.let(LocalDate::parse) ?: Instant.ofEpochMilli(at).atZone(zoneId).toLocalDate())
        val end=endDate?.let(LocalDate::parse)
        while(end==null || date<=end) {
            val local=date.atTime(localTime)
            // Missing wall times are skipped; overlaps always use the earlier offset, once per date.
            val offset=zoneId.rules.getValidOffsets(local).firstOrNull()
            if(offset!=null) {
                val candidate=local.toInstant(offset).toEpochMilli()
                if(candidate>now)return candidate
            }
            date=date.plusDays(1)
        }
        return null
    }
    fun permits(at:Long):Boolean {
        val date=Instant.ofEpochMilli(at).atZone(ZoneId.of(zone)).toLocalDate()
        return (startDate==null || date>=LocalDate.parse(startDate)) && (endDate==null || date<=LocalDate.parse(endDate))
    }
}
