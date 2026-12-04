package br.com.lembrei

import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.family.*
import br.com.lembrei.ui.AdminCommandsPanel
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.time.LocalDate
import java.util.UUID

class AdminRoutineFlowTest {
    @get:Rule val compose=createComposeRule()
    @Test fun creationRequiresNativeAuthenticationBeforeQueueingOrChangingLocalAgenda():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val root=File(app.cacheDir,"routine-admin-ui-${UUID.randomUUID()}").apply {mkdirs()}
        val source=object:ContextWrapper(app) {override fun getFilesDir()=root}
        val prior=app.db.sync().cacheSource()
        val oldCommands=app.db.sync().outgoing().map {it.id}
        val oldRows=app.db.records().allReminders()
        lateinit var vm:MainViewModel
        var prompts=0
        try {
            app.db.sync().save(CacheSource(sourceCode=DeviceIdentity(source).publicCode(),epoch="fixture",snapshotAt=1,receivedAt=2))
            instrumentation.runOnMainSync {vm=MainViewModel(app)}
            compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {
                AdminCommandsPanel(vm) {callback->prompts++;callback(false)}
            }}
            compose.waitUntil(5000) {compose.onAllNodesWithText("Cadastrar rotina na origem").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Cadastrar rotina na origem").performScrollTo().performClick()
            compose.onNodeWithText("Nome confirmado pela família").performScrollTo().performTextInput("Fixture")
            compose.onNodeWithText("Data de início (AAAA-MM-DD)").performScrollTo().performTextReplacement(LocalDate.now().plusDays(3).toString())
            compose.onNodeWithText("Revisar rotina").performScrollTo().performClick()
            assertEquals(0,prompts)
            compose.onNodeWithText("Confirmar configuração").performClick()
            compose.runOnIdle {assertEquals(1,prompts)}
            assertEquals(oldCommands,app.db.sync().outgoing().map {it.id})
            assertEquals(oldRows,app.db.records().allReminders())
        } finally {
            if(prior!=null)app.db.sync().save(prior)
            else withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL("DELETE FROM CacheSource WHERE id=1")}
            root.deleteRecursively()
        }
    }
}
