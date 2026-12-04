package br.com.lembrei.domain

import java.time.*
import kotlin.test.*

class RoutineDraftTest {
    private fun instant(value:String)=Instant.parse(value).toEpochMilli()
    @Test fun snoozeChoicesAreIndependentAndOnlySupportExplicitPatientIntervals() {
        val draft=RoutineDraft("Fixture",1000,snooze10=false,snooze30=true)
        assertFalse(draft.permitsSnooze(10));assertTrue(draft.permitsSnooze(30));assertFalse(draft.permitsSnooze(20))
        assertFalse(draft.copy(snooze30=false).permitsSnooze(30))
        assertTrue(RoutineDraft("Legacy fixture",1000).permitsSnooze(10))
        assertFalse(draft.copy(kind="APPOINTMENT").permitsSnooze(30))
    }
    @Test fun dailyUsesExplicitZoneAndInclusiveStartEndDates() {
        val draft=RoutineDraft("Fixture",instant("2026-11-01T11:00:00Z"),daily=true,time="08:00",
            startDate="2026-11-10",endDate="2026-11-11")
        assertEquals(instant("2026-11-10T11:00:00Z"),draft.nextAfter(instant("2026-11-04T15:00:00Z")))
        assertEquals(instant("2026-11-11T11:00:00Z"),draft.nextAfter(instant("2026-11-10T11:00:00Z")))
        assertNull(draft.nextAfter(instant("2026-11-11T11:00:00Z")))
        assertTrue(draft.permits(instant("2026-11-12T02:59:59Z")))
        assertFalse(draft.permits(instant("2026-11-12T03:00:00Z")))
    }
    @Test fun oneTimeNeverReschedulesAndInvalidConfigurationsAreRejected() {
        val draft=RoutineDraft("Fixture",1000)
        assertEquals(1000,draft.nextAfter(999))
        assertNull(draft.nextAfter(1000))
        listOf(draft.copy(title=" "),draft.copy(zone="invalid"),draft.copy(repeatMinutes=0),draft.copy(repeatLimit=11),
            draft.copy(startDate="2026-11-12",endDate="2026-11-11"),draft.copy(kind="APPOINTMENT",daily=true),
            draft.copy(kind="MEDICATION",prepareMinutes=10),draft.copy(at=-1),draft.copy(contact="x".repeat(201)))
            .forEach {assertFails {it.validated()}}
    }
    @Test fun daylightSavingGapIsRejectedWhenSelectedAndSkippedByExistingRecurrence() {
        val gap=RoutineDraft("Fixture",instant("2026-03-01T07:30:00Z"),daily=true,time="02:30",zone="America/New_York")
        assertFails {gap.copy(startDate="2026-03-08").validated()}
        assertEquals(instant("2026-03-09T06:30:00Z"),gap.nextAfter(instant("2026-03-08T00:00:00Z")))
        val fold=gap.copy(time="01:30")
        assertEquals(instant("2026-11-01T05:30:00Z"),fold.nextAfter(instant("2026-11-01T00:00:00Z")))
        assertEquals(instant("2026-11-02T06:30:00Z"),fold.nextAfter(instant("2026-11-01T05:30:00Z")))
    }
}
