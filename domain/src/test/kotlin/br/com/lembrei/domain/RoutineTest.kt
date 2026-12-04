package br.com.lembrei.domain

import kotlin.test.*
import java.time.*

class RoutineTest {
    @Test fun earlyConfirmationSchedulesFollowingDayNotSameDose() {
        val now=Instant.parse("2026-11-04T09:00:00Z")
        val scheduled=Instant.parse("2026-11-04T11:00:00Z")
        assertEquals(Instant.parse("2026-11-05T11:00:00Z"),nextOccurrence(LocalTime.of(8,0),ZoneId.of("America/Sao_Paulo"),now,scheduled))
    }
    @Test fun dismissalNeverConfirmsMedication() {
        val occurrence = Occurrence("dose", 1000)
        assertEquals(DoseState.PENDING, occurrence.respond(DoseAction.DISMISS, 2000).state)
        assertNull(occurrence.respond(DoseAction.DISMISS, 2000).confirmedAt)
    }
    @Test fun onlyExplicitReportConfirms() {
        val original = Occurrence("dose", 1000)
        val pending = original.respond(DoseAction.NOT_YET, 2000)
        assertEquals(DoseState.NOT_YET, pending.state)
        assertEquals(3000, pending.respond(DoseAction.CONFIRM, 3000).confirmedAt)
    }
    @Test fun boundedRetriesNeverInventConfirmation() {
        var state = Occurrence("dose", 1000)
        repeat(3) { state = state.alerted(3) }
        assertEquals(DoseState.NO_RESPONSE, state.state)
        assertNull(state.confirmedAt)
        assertEquals(state, state.alerted(3))
    }
    @Test fun snoozingConfirmedDoseIsRejected() {
        val state = Occurrence("dose", 1000).respond(DoseAction.CONFIRM, 2000)
        assertFailsWith<IllegalArgumentException> { state.snooze(3000, 10) }
    }
    @Test fun schedulesFutureWithoutBacklogAndRespectsZone() {
        val now = Instant.parse("2026-11-04T12:00:00Z")
        assertEquals(Instant.parse("2026-11-05T11:00:00Z"), nextDaily(LocalTime.of(8,0), ZoneId.of("America/Sao_Paulo"), now))
    }
    @Test fun searchIgnoresAccentsAndQuestionWords() {
        assertTrue(matchesMemory("Óculos na gaveta", "Onde estão meus oculos?"))
        assertFalse(matchesMemory("Óculos na gaveta", "chaves"))
        assertFalse(matchesMemory("Óculos na gaveta", "onde estão"))
    }
}
