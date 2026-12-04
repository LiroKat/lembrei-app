package br.com.lembrei

import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.ui.AdminCommandsPanel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class AdminSourceSettingsFlowTest {
    @get:Rule val compose=createComposeRule()
    @Test fun sourceEditorUsesVerifiedSnapshotAndRefusedAuthenticationChangesNothing():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val root=File(app.cacheDir,"settings-ui-${UUID.randomUUID()}").apply {mkdirs()}
        val source=object:ContextWrapper(app) {override fun getFilesDir()=root}
        val identity=DeviceIdentity(source)
        val previousRole=app.profile.flow.first().role
        val previousSource=app.db.sync().cacheSource();val previousSnapshot=app.db.sync().currentSettingsSnapshot()
        val previousPreferences=app.db.records().currentPreferences()
        val oldCommands=app.db.sync().outgoing().map {it.id}
        val local=PortablePreferences(voice=true,images=false,largeText=true,revision=9)
        val imported=SourceSettingsSnapshot(sourceCode=identity.publicCode(),epoch="fixture",snapshotAt=1,
            voice=false,images=true,largeText=false,preferencesRevision=2,helpTimeoutMs=120_000,helpRevision=3)
        var prompts=0
        try {
            app.profile.select(DeviceRole.ADMIN)
            app.db.records().savePreferences(local)
            app.db.sync().save(CacheSource(sourceCode=identity.publicCode(),epoch="fixture",snapshotAt=1,receivedAt=2))
            app.db.sync().save(imported)
            val vm=withContext(Dispatchers.Main) {MainViewModel(app)}
            compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {
                AdminCommandsPanel(vm) {callback->prompts++;callback(false)}
            }}
            compose.waitUntil(5000) {compose.onAllNodesWithText("Narração na origem: desligada").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Narração na origem: desligada").performScrollTo().performClick()
            compose.onNodeWithText("Revisar preferências da origem").performScrollTo().performClick()
            assertEquals(0,prompts)
            compose.onNodeWithText("Confirmar preferências").performClick()
            compose.runOnIdle {assertEquals(1,prompts)}
            assertEquals(local,app.db.records().currentPreferences())
            assertEquals(imported,app.db.sync().currentSettingsSnapshot())
            assertEquals(oldCommands,app.db.sync().outgoing().map {it.id})
        } finally {
            if(previousSource!=null)app.db.sync().save(previousSource)
            else withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL("DELETE FROM CacheSource WHERE id=1")}
            app.db.sync().clearSettingsSnapshot();previousSnapshot?.let {app.db.sync().save(it)}
            if(previousPreferences!=null)app.db.records().savePreferences(previousPreferences)
            else withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL("DELETE FROM PortablePreferences WHERE id=1")}
            withContext(Dispatchers.IO) {
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM SyncOutbox WHERE recipient = ?",arrayOf(identity.id()))
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM SyncCounter WHERE recipient = ?",arrayOf(identity.id()))
            }
            if(previousRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(previousRole)
            root.deleteRecursively()
        }
    }
}
