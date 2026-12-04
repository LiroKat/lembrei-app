package br.com.lembrei

import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.datastore.preferences.core.edit
import br.com.lembrei.data.MemoryRecord
import br.com.lembrei.data.DeviceRole
import br.com.lembrei.data.deviceProfile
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

class AdminMemoryLabelFlowTest {
    @get:Rule val compose=createComposeRule()

    @Test fun refusingAuthenticationLeavesMemoryAndOutgoingCommandsUnchanged():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val id=UUID.randomUUID().toString()
        val root=File(app.cacheDir,"label-ui-$id").apply {mkdirs()}
        val source=object:ContextWrapper(app) {override fun getFilesDir()=root}
        val sourceIdentity=DeviceIdentity(source)
        val previousRole=app.profile.flow.first().role
        val priorSource=app.db.sync().cacheSource()
        val priorCommands=app.db.sync().outgoing()
        val record=MemoryRecord(id=id,title="Fixture $id",path="$id.pcm",transcript="Original fixture",createdAt=123)
        var prompts=0
        try {
            app.profile.select(DeviceRole.ADMIN)
            app.db.records().saveMemory(record)
            app.db.sync().save(CacheSource(sourceCode=sourceIdentity.publicCode(),epoch="fixture",snapshotAt=1,receivedAt=2))
            val vm=withContext(Dispatchers.Main) {MainViewModel(app)}
            compose.setContent {Column(Modifier.verticalScroll(rememberScrollState())) {
                AdminCommandsPanel(vm) {callback->prompts++;callback(false)}
            }}
            compose.waitUntil(5000) {compose.onAllNodesWithText("Corrigir nome: ${record.title}").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Corrigir nome: ${record.title}").performScrollTo().performClick()
            compose.onNodeWithText("Nome corrigido do objeto").performScrollTo().performTextReplacement("Nome revisado")
            compose.onNodeWithText("Revisar nome").performScrollTo().performClick()
            assertEquals(0,prompts)
            compose.onNodeWithText("Confirmar nome").performClick()
            compose.runOnIdle {assertEquals(1,prompts)}
            assertEquals(record,app.db.records().allMemories().single {it.id==id})
            val afterCommands=app.db.sync().outgoing()
            assertEquals(priorCommands.map {it.id},afterCommands.map {it.id})
            priorCommands.zip(afterCommands).forEach {(before,after)->
                assertEquals(before,after.copy(packet=before.packet))
                assertArrayEquals(before.packet,after.packet)
            }
        } finally {
            app.db.records().deleteMemory(id)
            if(priorSource!=null)app.db.sync().save(priorSource)
            else withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL("DELETE FROM CacheSource WHERE id=1")}
            withContext(Dispatchers.IO) {
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM SyncOutbox WHERE recipient = ?",arrayOf(sourceIdentity.id()))
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM SyncCounter WHERE recipient = ?",arrayOf(sourceIdentity.id()))
            }
            if(previousRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(previousRole)
            root.deleteRecursively()
        }
    }
}
