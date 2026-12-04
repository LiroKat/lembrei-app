package br.com.lembrei

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.ui.RoutineEditor
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class RoutineEditorTest {
    @get:Rule val compose=createComposeRule()
    @Test fun editingAnExistingRoutineCannotOfferAnUnsupportedTypeChange() {
        val date=LocalDate.now().plusDays(3)
        val zone=ZoneId.systemDefault()
        val draft=RoutineDraft("Fixture",date.atTime(8,0).atZone(zone).toInstant().toEpochMilli(),
            zone=zone.id,time="08:00",startDate=date.toString())
        compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {RoutineEditor(draft) {}}}
        compose.onNodeWithText("Tipo: medicamento").assertIsNotEnabled()
    }
    @Test fun endBeforeStartCannotReachConfirmationOrSave() {
        var saved:RoutineDraft?=null
        val start=LocalDate.now().plusDays(3)
        compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {RoutineEditor {saved=it}}}
        compose.onNodeWithText("Nome confirmado pela família").performTextInput("Fixture")
        compose.onNodeWithText("Data de início (AAAA-MM-DD)").performTextReplacement(start.toString())
        compose.onNodeWithText("Repetir diariamente: não").performScrollTo().performClick()
        compose.onNodeWithText("Data de fim (opcional)").performScrollTo().performTextInput(start.minusDays(1).toString())
        compose.onNodeWithText("Revisar rotina").performScrollTo().performClick()
        compose.onNodeWithText("Confira datas, horários, fuso e limites antes de continuar.").assertExists()
        compose.onNodeWithText("Confirmar configuração").assertDoesNotExist()
        assertNull(saved)
    }
    @Test fun dailyConfigurationRequiresReviewAndPreservesExplicitDatesZoneAndRepeats() {
        var saved:RoutineDraft?=null
        val start=LocalDate.now(ZoneId.of("America/Sao_Paulo")).plusDays(3)
        compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {RoutineEditor {saved=it}}}
        compose.onNodeWithText("Nome confirmado pela família").performTextInput("Fixture")
        compose.onNodeWithText("Data de início (AAAA-MM-DD)").performTextReplacement(start.toString())
        compose.onNodeWithText("Hora (HH:MM)").performTextReplacement("09:30")
        compose.onNodeWithText("Fuso do local").performTextReplacement("America/Sao_Paulo")
        compose.onNodeWithText("Repetir diariamente: não").performScrollTo().performClick()
        compose.onNodeWithText("Data de fim (opcional)").performScrollTo().performTextInput(start.plusDays(7).toString())
        compose.onNodeWithText("Limite de avisos").performScrollTo().performTextReplacement("4")
        compose.onNodeWithText("Minutos entre avisos").performScrollTo().performTextReplacement("20")
        compose.onNodeWithText("Revisar rotina").performScrollTo().performClick()
        assertNull("Review must not save before explicit confirmation",saved)
        compose.onNodeWithText("Confirmar configuração").performClick()
        compose.runOnIdle {
            val value=checkNotNull(saved)
            assertEquals("Fixture",value.title);assertTrue(value.daily)
            assertEquals(start.toString(),value.startDate)
            assertEquals(start.plusDays(7).toString(),value.endDate)
            assertEquals("America/Sao_Paulo",value.zone)
            assertEquals(start.atTime(9,30).atZone(ZoneId.of(value.zone)).toInstant().toEpochMilli(),value.at)
            assertEquals(4,value.repeatLimit);assertEquals(20,value.repeatMinutes)
        }
    }
}
