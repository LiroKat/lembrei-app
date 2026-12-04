package br.com.lembrei

import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.family.*
import br.com.lembrei.ui.SourceWindowPanel
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.UUID

class SourceWindowPanelTest {
    @get:Rule val compose=createComposeRule()
    @Test fun explicitConsentStillRequiresNativeAuthenticationAndCurrentSourceRole():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val base=instrumentation.targetContext
        val app=base.applicationContext as LembreiApp
        val root=File(base.cacheDir,"source-window-ui-${UUID.randomUUID()}").apply {mkdirs()}
        val context=object:ContextWrapper(base) {override fun getFilesDir()=root}
        lateinit var vm:MainViewModel
        var nativeCallback:((Boolean)->Unit)?=null
        try {
            app.profile.select(DeviceRole.USER)
            FamilyStore(context).grant("Fixture",DeviceIdentity(context).publicCode())
            instrumentation.runOnMainSync {vm=MainViewModel(app)}
            compose.setContent {CompositionLocalProvider(LocalContext provides context) {
                Column(Modifier.verticalScroll(rememberScrollState())) {SourceWindowPanel(vm) {nativeCallback=it}}
            }}
            compose.waitUntil(10000) {compose.onAllNodesWithText("Permitir backups nesta rede por até 1 hora").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Permitir backups nesta rede por até 1 hora").performScrollTo().performClick()
            assertNull("Consent dialog must precede native prompt",nativeCallback)
            compose.onNodeWithText("Permitir por até 1 hora").performClick()
            compose.waitUntil(10000) {nativeCallback!=null}
            compose.runOnIdle {nativeCallback!!(false)}
            compose.waitUntil(10000) {vm.message.value=="Autenticação não concluída. A janela de backups não foi aberta."}
            assertFalse(SourceConnectionService.state.value.active)
            nativeCallback=null
            compose.onNodeWithText("Permitir backups nesta rede por até 1 hora").performScrollTo().performClick()
            compose.onNodeWithText("Permitir por até 1 hora").performClick()
            compose.waitUntil(10000) {nativeCallback!=null}
            app.profile.select(DeviceRole.ADMIN)
            compose.runOnIdle {vm.authenticateAdmin();nativeCallback!!(true)}
            compose.waitUntil(10000) {vm.message.value=="A janela não foi aberta. Confira perfil, autorização e notificações."}
            assertFalse(SourceConnectionService.state.value.active)
        } finally {app.profile.select(DeviceRole.USER);root.deleteRecursively()}
    }
}
