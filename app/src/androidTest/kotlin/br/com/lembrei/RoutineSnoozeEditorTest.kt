package br.com.lembrei

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.RoutineJson
import br.com.lembrei.ui.RoutineEditor
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class RoutineSnoozeEditorTest {
    @get:Rule val compose=createComposeRule()

    @Test fun familyCanDisableTenMinuteSnoozeWithoutDisablingThirtyMinutes() {
        var saved:RoutineDraft?=null
        compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {RoutineEditor {saved=it}}}
        compose.onNodeWithText("Nome confirmado pela família").performTextInput("Fixture")
        compose.onNodeWithText("Data de início (AAAA-MM-DD)").performTextReplacement(LocalDate.now().plusDays(3).toString())
        compose.onNodeWithText("Permitir adiar 10 minutos: sim").performScrollTo().performClick()
        compose.onNodeWithText("Permitir adiar 10 minutos: não").assertExists()
        compose.onNodeWithText("Permitir adiar 30 minutos: sim").assertExists()
        compose.onNodeWithText("Revisar rotina").performScrollTo().performClick()
        assertNull(saved)
        compose.onNodeWithText("Confirmar configuração").performClick()
        compose.runOnIdle {
            val payload=RoutineJson.encode(checkNotNull(saved))
            assertFalse(payload.getBoolean("snooze10"))
            assertTrue(payload.getBoolean("snooze30"))
        }
    }
}
