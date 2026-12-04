package br.com.lembrei.domain

import java.time.*
import kotlin.test.*

class AppointmentAlertsTest {
    @Test fun calendarDayBeforePreservesLocalTimeAcrossDstAndManualOffsetsAreExact() {
        val zone=ZoneId.of("America/New_York")
        val at=ZonedDateTime.of(2026,3,8,10,0,0,0,zone).toInstant().toEpochMilli()
        val times=appointmentAlertTimes(at,zone,true,90,30)
        assertEquals(setOf("DAY_BEFORE","PREPARE","LEAVE","START"),times.keys)
        assertEquals(10,Instant.ofEpochMilli(times.getValue("DAY_BEFORE")).atZone(zone).hour)
        assertEquals(23*3_600_000L,at-times.getValue("DAY_BEFORE"))
        assertEquals(at-90*60_000,times.getValue("PREPARE"))
        assertEquals(at-30*60_000,times.getValue("LEAVE"))
        assertEquals(at,times.getValue("START"))
    }
    @Test fun omittedAlertsStayAbsentAndInvalidOffsetsAreRejected() {
        assertEquals(mapOf("START" to 1000L),appointmentAlertTimes(1000,ZoneId.of("UTC"),false,null,null))
        for(offset in listOf(-1,0,10081)) {
            assertTrue(runCatching {appointmentAlertTimes(1000,ZoneId.of("UTC"),false,offset,null)}.isFailure)
        }
    }
}
