package br.com.lembrei

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.ui.TrainingDashboard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class TrainingDashboardLegacyTest {
    @get:Rule val compose=createComposeRule()

    @Test fun olderPersonalScoresAppearOnlyAsParticipationAndObjectiveResultsRemain():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val models=ViewModelStore()
        val now=System.currentTimeMillis()
        val session=TrainingSession(category="Pessoal",startedAt=now-65_000,endedAt=now,activeMillis=61_000,
            correct=3,errors=2,round=3,paused=true)
        val legacy=Attempt(id=UUID.randomUUID().toString(),category="Pessoal",level=3,correct=true,hints=0,
            durationMs=12_000,at=now,sessionId=session.id,exerciseId="Pessoal:0:v1")
        val objective=legacy.copy(id=UUID.randomUUID().toString(),category="Visual",level=4,sessionId="",exerciseId="Visual:0:v1")
        try {
            app.db.training().save(session)
            app.db.records().addAttempt(legacy)
            app.db.records().addAttempt(objective)
            lateinit var vm:MainViewModel
            instrumentation.runOnMainSync {vm=ViewModelProvider(models,
                ViewModelProvider.AndroidViewModelFactory.getInstance(app))[MainViewModel::class.java]}
            compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {TrainingDashboard(vm)}}
            compose.waitUntil(8000) {compose.onAllNodesWithText("Visual · nível 4",substring=true).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Pessoal · 1 min 1s",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Pessoal · nível",substring=true).assertDoesNotExist()
            compose.onNodeWithText("Pessoal · 1 min 1s · encerrada · 3 acertos",substring=true).assertDoesNotExist()
            compose.onNodeWithText("Pessoal · 1 min 1s · encerrada",substring=true).assertExists()
            assertEquals(legacy,app.db.records().allAttempts().single {it.id==legacy.id})
            assertEquals(session,app.db.training().session(session.id))
        } finally {
            instrumentation.runOnMainSync {models.clear()}
            val db=app.db.openHelper.writableDatabase
            db.execSQL("DELETE FROM Attempt WHERE id IN (?,?)",arrayOf(legacy.id,objective.id))
            db.execSQL("DELETE FROM TrainingSession WHERE id=?",arrayOf(session.id))
        }
    }
}
