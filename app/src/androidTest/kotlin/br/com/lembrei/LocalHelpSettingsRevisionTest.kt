package br.com.lembrei

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.ui.HelpTimeoutSettings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class LocalHelpSettingsRevisionTest {
    @get:Rule val compose=createComposeRule()

    @Test fun localEditorCannotOverwriteAHelpTimeoutChangedAfterItLoaded():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val priorRole=app.profile.flow.first().role
        val priorSettings=app.db.help().settings()
        val priorAuditIds=app.db.records().allAudit().map {it.id}.toSet()
        lateinit var vm:MainViewModel
        try {
            app.profile.select(DeviceRole.USER)
            app.db.help().save(HelpSettings(timeoutMs=150000,revision=1))
            withContext(Dispatchers.Main) {vm=MainViewModel(app);vm.authenticateAdmin()}
            compose.setContent {CompositionLocalProvider(LocalContext provides app) {
                Column {HelpTimeoutSettings(vm)}
            }}
            compose.waitUntil(5000) {compose.onAllNodesWithText("150").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Prazo por familiar em segundos (30 a 900)").performTextReplacement("240")
            val changed=SourceMetadataStore(app,app.db).updateHelpTimeout(1,60000)
            val audit=app.db.records().allAudit()
            compose.onNodeWithText("Salvar prazo de ajuda").performClick()
            compose.waitUntil(8000) {vm.message.value!=null}
            assertEquals("The editor must retain the revision it originally loaded",changed,app.db.help().settings())
            assertEquals("A rejected stale edit must not create another audit entry",audit,app.db.records().allAudit())
        } finally {
            withContext(Dispatchers.IO) {
                if(priorSettings!=null)app.db.help().save(priorSettings)
                else app.db.openHelper.writableDatabase.execSQL("DELETE FROM HelpSettings WHERE id=1")
                app.db.records().allAudit().filter {
                    it.id !in priorAuditIds && it.entityId=="help-settings" && it.action=="UPDATE_HELP_TIMEOUT"
                }.forEach {app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE id = ?",arrayOf(it.id))}
            }
            if(priorRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(priorRole)
        }
    }
}
