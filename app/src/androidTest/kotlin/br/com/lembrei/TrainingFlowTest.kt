package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

class TrainingFlowTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @Before fun controlledUserSession():Unit=runBlocking {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        app.profile.select(DeviceRole.USER)
        app.db.training().clear()
        app.db.records().saveProgress(Progress("training:Palavras:level",1))
        app.db.records().saveProgress(Progress("training:Palavras:streak",0))
    }
    @Test fun leavingAndReturningResumesTheSavedExerciseWithoutLosingPoints() {
        compose.onNodeWithText("Treinar minha memória").performScrollTo().performClick()
        compose.onNodeWithText("Palavras").performScrollTo().performClick()
        compose.waitUntil(5000) {compose.onAllNodesWithText("chave").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("chave").performScrollTo().performClick()
        compose.waitUntil(5000) {compose.onAllNodesWithText("Acertos: 1",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Acertos: 1",substring=true).assertExists()
        compose.onNodeWithText("Início").performClick()
        compose.onNodeWithText("Treinar minha memória").performScrollTo().performClick()
        compose.waitUntil(5000) {compose.onAllNodesWithText("Retomar meu treino").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Retomar meu treino").performScrollTo().performClick()
        compose.onNodeWithText("Acertos: 1",substring=true).assertExists()
        compose.onNodeWithText("Encerrar e guardar resultado").performScrollTo().performClick()
        compose.waitUntil(5000) {compose.onAllNodesWithText("Último treino: Palavras",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Último treino: Palavras",substring=true).assertExists()
        runBlocking {
            val app=compose.activity.application as LembreiApp
            assertNull(app.db.training().current())
            val ended=app.db.training().all().single()
            assertNotNull(ended.endedAt)
            assertEquals(1,ended.correct)
            assertEquals(1,app.db.records().allAttempts().count {it.sessionId==ended.id})
        }
    }
}
