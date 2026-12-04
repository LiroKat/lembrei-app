package br.com.lembrei

import android.content.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.domain.PairingSession
import br.com.lembrei.family.*
import br.com.lembrei.ui.PairingPanel
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.UUID

class PairingFlowTest {
    @get:Rule val compose=createComposeRule()
    @Test fun validProofDoesNotGrantUntilUserExplicitlyConsents() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val base=instrumentation.targetContext
        val root=File(base.cacheDir,"pairing-ui-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=DeviceIdentity(isolated("admin"))
        val family=FamilyStore(source)
        lateinit var model:MainViewModel
        instrumentation.runOnMainSync {model=MainViewModel(base.applicationContext as LembreiApp)}
        try {
            compose.setContent {CompositionLocalProvider(LocalContext provides source) {
                Column(Modifier.verticalScroll(rememberScrollState())) {PairingPanel(model,true,{it(true)},{})}
            }}
            compose.onNodeWithText("Nome do familiar").performTextInput("Fixture familiar")
            compose.onNodeWithText("Chave pública copiada do aparelho familiar").performTextInput(admin.publicCode())
            compose.onNodeWithText("Gerar convite para este familiar").performScrollTo().performClick()
            compose.waitUntil(10000) {compose.onAllNodesWithText("Copiar convite de pareamento").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Copiar convite de pareamento").performScrollTo().performClick()
            val offer=source.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString().split(':')
            val proof=PairingSession.respond(DeviceIdentity.unb64(offer[1]),DeviceIdentity.publicKey(offer[0]),admin.keys(),System.currentTimeMillis())
            compose.onNodeWithText("Resposta copiada do aparelho familiar").performTextInput(DeviceIdentity.b64(proof))
            assertTrue(family.all().isEmpty())
            compose.onNodeWithText("Revisar autorização de Fixture familiar").performScrollTo().performClick()
            assertTrue(family.all().isEmpty())
            compose.onNodeWithText("Concordo e conferi os aparelhos").performClick()
            compose.waitUntil(10000) {family.all().size==1}
            assertEquals(admin.id(),family.all().single().id)
            compose.onNodeWithText("Copiar convite de pareamento").assertDoesNotExist()
        } finally {root.deleteRecursively()}
    }
}
