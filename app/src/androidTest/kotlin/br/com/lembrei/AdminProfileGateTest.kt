package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.data.deviceProfile
import br.com.lembrei.ui.LembreiScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class AdminProfileGateTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var model: MainViewModel
    private var authenticationAllowed=false
    private lateinit var picker: PickerRegistry

    @Before fun configureIsolatedProfile() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        runBlocking { app.deviceProfile.edit { it.clear() } }
        instrumentation.runOnMainSync { model=MainViewModel(app) }
        picker=PickerRegistry()
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides object:ActivityResultRegistryOwner {
                override val activityResultRegistry=picker
            }) {
                LembreiScreen(model,null) { done ->
                    if(authenticationAllowed) model.authenticateAdmin()
                    done(authenticationAllowed)
                }
            }
        }
    }

    @After fun lockSession() { compose.runOnIdle { model.lockAdmin() } }

    @Test fun deniedAuthenticationCannotEnableAdminAndLockImmediatelyHidesItsData() {
        compose.onNodeWithText("Sou familiar administrador").performClick()
        compose.onNodeWithText("Entendi").performClick()
        compose.onNodeWithText("Como este aparelho será usado?").assertExists()
        assertNull(runBlocking { model.profile.first { it!=null } }?.role)
        authenticationAllowed=true
        compose.onNodeWithText("Sou familiar administrador").performClick()
        compose.waitUntil(10_000) {model.profile.value?.role==DeviceRole.ADMIN}
        compose.onNodeWithText("Histórico de exercícios neste aparelho").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Minha rotina").assertDoesNotExist()
        assertEquals(DeviceRole.ADMIN,runBlocking { model.profile.first { it?.role==DeviceRole.ADMIN } }?.role)
        compose.onNodeWithText("Bloquear painel família").performClick()
        compose.onNodeWithText("Painel família bloqueado").assertExists()
        compose.onNodeWithText("Histórico de exercícios neste aparelho").assertDoesNotExist()
        compose.onNodeWithText("Auditoria local").assertDoesNotExist()
        compose.onNodeWithText("Minha rotina").assertDoesNotExist()
    }

    @Test fun unknownStoredRoleFailsClosedInsteadOfOfferingUnprotectedUserProfile() {
        runBlocking {
            InstrumentationRegistry.getInstrumentation().targetContext.deviceProfile.edit {
                it[stringPreferencesKey("role")]="ROLE_FROM_NEWER_OR_DAMAGED_DATA"
            }
        }
        compose.onNodeWithText("Painel família bloqueado").assertExists()
        compose.onNodeWithText("Sou usuária").assertDoesNotExist()
        compose.onNodeWithText("Minha rotina").assertDoesNotExist()
    }

    @Test fun authorizedSourceConnectionSurvivesNavigationToTheUserHelpScreen() {
        compose.onNodeWithText("Sou usuária").performClick()
        compose.waitUntil(10_000) {model.profile.value?.role==DeviceRole.USER}
        compose.onNodeWithText("Quem pode me ajudar?").performScrollTo().performClick()
        authenticationAllowed=true
        compose.onNodeWithText("Abrir conexão local por até 5 minutos").performScrollTo().performClick()
        compose.waitUntil(10_000) {compose.onAllNodesWithText("Encerrar conexão local").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Início").performClick()
        compose.onNodeWithText("Preciso de ajuda").performClick()
        compose.onNodeWithText("Início").performClick()
        compose.onNodeWithText("Quem pode me ajudar?").performScrollTo().performClick()
        compose.onNodeWithText("Encerrar conexão local").assertExists()
        compose.onNodeWithText("Encerrar conexão local").performScrollTo().performClick()
    }

    @Test fun lockingFamilyHidesDataButPreservesPendingConnectionScreenOnReturn() {
        authenticationAllowed=true
        compose.onNodeWithText("Sou familiar administrador").performClick()
        compose.waitUntil(10_000) {model.profile.value?.role==DeviceRole.ADMIN}
        compose.onNodeWithText("Conexão, identidade e backups").performClick()
        compose.onNodeWithText("Mostrar identidade deste aparelho").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Copiar chave pública de pareamento").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Bloquear painel família").performClick()
        compose.onNodeWithText("Copiar chave pública de pareamento").assertDoesNotExist()
        compose.onNodeWithText("Painel família bloqueado").assertExists()
        compose.onNodeWithText("Desbloquear painel família").performClick()
        compose.onNodeWithText("Copiar chave pública de pareamento").assertExists()
    }

    @Test fun pickerReturnRequiresFreshAuthenticationBeforeWritingRecoveryFile() {
        authenticationAllowed=true
        compose.onNodeWithText("Sou familiar administrador").performClick()
        compose.waitUntil(10_000) {model.profile.value?.role==DeviceRole.ADMIN}
        compose.onNodeWithText("Conexão, identidade e backups").performClick()
        compose.onNodeWithText("Frase de recuperação — pelo menos 16 caracteres")
            .performScrollTo().performTextInput("frase-sintetica-somente-teste-2026")
        compose.onNodeWithText("Exportar chave de recuperação cifrada").performScrollTo().performClick()
        compose.waitUntil(20_000) {picker.launchCount==1}
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val output=File(context.cacheDir,"recovery-result-${UUID.randomUUID()}.enc")
        try {
            compose.runOnIdle {model.lockAdmin();authenticationAllowed=false;picker.returnUri(Uri.fromFile(output))}
            compose.onNodeWithText("Autenticação não concluída. O arquivo não foi importado nem exportado.").assertExists()
            assertFalse("Denied authentication must not write the selected recovery destination",output.exists())
            compose.onNodeWithText("Entendi").performClick()
            authenticationAllowed=true
            compose.onNodeWithText("Desbloquear painel família").performClick()
            compose.onNodeWithText("Exportar chave de recuperação cifrada").performScrollTo().performClick()
            compose.waitUntil(20_000) {picker.launchCount==2}
            compose.runOnIdle {model.lockAdmin();picker.returnUri(Uri.fromFile(output))}
            compose.waitUntil(10_000) {output.isFile && output.length()>0}
            compose.onNodeWithText("Chave de recuperação cifrada exportada. Guarde a frase separadamente e teste a recuperação numa instalação isolada.").assertExists()
        } finally {output.delete()}
    }

    private class PickerRegistry:ActivityResultRegistry() {
        private var launchedCode:Int?=null
        @Volatile var launchCount=0
        override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?) {
            launchedCode=requestCode;launchCount++
        }
        fun returnUri(uri:Uri) { dispatchResult(checkNotNull(launchedCode),uri) }
    }
}
