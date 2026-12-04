package br.com.lembrei.domain

import kotlin.test.*

class TrainingTest {
    @Test fun errorsGiveHintsBeforeLoweringNextItem() {
        val first = TrainingState(level = 3).answer(false)
        assertEquals(1, first.hints)
        assertEquals(3, first.level)
        val next = first.answer(false).answer(false)
        assertEquals(2, next.level)
        assertEquals(0, next.hints)
    }
    @Test fun easyStreakIncreasesOnlyWithinBounds() {
        var state = TrainingState()
        repeat(100) { state = state.answer(true) }
        assertEquals(5, state.level)
    }
    @Test fun failuresNeverGoBelowOne() {
        var state = TrainingState()
        repeat(100) { state = state.answer(false) }
        assertEquals(1, state.level)
    }
    @Test fun assistanceHasSingleWinnerAndEscalates() {
        val help = HelpRequest("h", deadline = 100)
        assertEquals(1, help.tick(101, 100).adminIndex)
        val accepted = help.accept("admin1")
        assertFailsWith<IllegalStateException> { accepted.accept("admin2") }
        assertEquals(accepted, accepted.tick(1000, 100))
    }
}
