package br.com.lembrei.domain

import kotlin.test.*
import java.time.*

class TrainingSummaryTest {
    @Test fun thirtyDaySummaryUsesActiveTimeAndLocalDaysWithoutCountingEmptyStarts() {
        val zone=ZoneId.of("America/Sao_Paulo")
        val start=LocalDate.of(2026,10,1)
        fun at(day:Int)=start.plusDays(day.toLong()).atTime(10,0).atZone(zone).toInstant().toEpochMilli()
        val rows=(0 until 30).map {TrainingActivity(at(it),60_000,true,true)} + listOf(
            TrainingActivity(at(0)+1_000,120_000,false,true),
            TrainingActivity(at(1)+1_000,30_000,false,false),
            TrainingActivity(at(2)+1_000,0,false,true),
            TrainingActivity(at(-1),900_000,true,true),
            TrainingActivity(at(30),900_000,true,true))
        val summary=trainingSummary(rows,start,start.plusDays(30),zone)
        assertEquals(33,summary.sessions)
        assertEquals(30,summary.activeDays)
        assertEquals(1_950_000L,summary.activeMillis)
        assertEquals(30,summary.ended)
        assertEquals(2,summary.paused)
        assertEquals(1,summary.ongoing)
    }

    @Test fun midnightUsesChosenTimezoneAndNoActivityIsNotAnActiveDay() {
        val rows=listOf(
            TrainingActivity(Instant.parse("2026-10-02T01:00:00Z").toEpochMilli(),1_000,true,true),
            TrainingActivity(Instant.parse("2026-10-02T10:00:00Z").toEpochMilli(),0,false,true))
        val summary=trainingSummary(rows,LocalDate.parse("2026-10-01"),LocalDate.parse("2026-10-02"),ZoneId.of("America/Sao_Paulo"))
        assertEquals(1,summary.sessions)
        assertEquals(1,summary.activeDays)
        assertEquals(1_000L,summary.activeMillis)
        val empty=trainingSummary(emptyList(),LocalDate.parse("2026-10-01"),LocalDate.parse("2026-10-31"),ZoneOffset.UTC)
        assertEquals(0,empty.activeDays)
        assertEquals(0L,empty.activeMillis)
    }
}
