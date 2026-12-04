package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.data.DeviceProfileStore
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.After
import br.com.lembrei.family.*
import androidx.room.withTransaction
import java.io.File

class OfflineFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private var previousGrants:ByteArray?=null
    private var previousCalls=emptyList<HelpCall>()
    private var previousAttempts=emptyList<HelpAttempt>()
    @Before fun userTestDevice() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db=(context.applicationContext as LembreiApp).db
        synchronized(FamilyStore.lock) {
            val grants=File(context.filesDir,"family-grants.json")
            previousGrants=grants.takeIf {it.exists()}?.readBytes();grants.delete()
            runBlocking {db.withTransaction {
                previousCalls=db.help().allCalls();previousAttempts=db.help().allAttempts()
                db.help().clearAttempts();db.help().clearCalls()
            }}
        }
        compose.waitUntil(5000) {compose.onAllNodesWithText("Minha rotina").fetchSemanticsNodes().isNotEmpty()}
    }
    @After fun restoreHelpFixture():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=(context.applicationContext as LembreiApp).db
        synchronized(FamilyStore.lock) {
            runBlocking {db.withTransaction {
                db.help().clearAttempts();db.help().clearCalls()
                previousCalls.forEach {db.help().save(it)}
                previousAttempts.forEach {db.help().save(it)}
            }}
            val grants=File(context.filesDir,"family-grants.json")
            previousGrants?.let {grants.writeBytes(it)} ?: grants.delete()
        }
    }
    @Test fun homeHasAccessibleDestinationsAndHonestEmptyState() {
        compose.onNodeWithText("Minha rotina").assertHasClickAction().assertHeightIsAtLeast(64.dp).performClick()
        compose.onNodeWithText("Nenhum lembrete cadastrado.").assertExists()
        compose.onNodeWithText("Início").performClick()
        compose.onNodeWithText("Onde guardei?").performClick()
        compose.onNodeWithText("Você ainda não gravou onde guardou objetos.").assertExists()
    }
    @Test fun offlineHelpNeverClaimsDelivery() {
        compose.onNodeWithText("Preciso de ajuda").performClick()
        compose.onNodeWithText("Não consegui avisar a família pelo aplicativo.").assertExists()
        compose.onNodeWithText("Abrir telefone").assertHasClickAction()
        compose.onNodeWithText("Tentar avisar novamente").assertHasClickAction()
    }
}
