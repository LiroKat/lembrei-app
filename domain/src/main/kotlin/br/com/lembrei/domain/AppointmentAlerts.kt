package br.com.lembrei.domain

import java.time.ZoneId
import java.time.Instant

fun appointmentAlertTimes(at:Long,zone:ZoneId,dayBefore:Boolean,prepareMinutes:Int?,leaveMinutes:Int?):Map<String,Long> {
    listOfNotNull(prepareMinutes,leaveMinutes).forEach {require(it in 1..10080)}
    return linkedMapOf<String,Long>().apply {
        if(dayBefore)put("DAY_BEFORE",Instant.ofEpochMilli(at).atZone(zone).minusDays(1).toInstant().toEpochMilli())
        prepareMinutes?.let {put("PREPARE",Math.subtractExact(at,it*60_000L))}
        leaveMinutes?.let {put("LEAVE",Math.subtractExact(at,it*60_000L))}
        put("START",at)
    }
}
