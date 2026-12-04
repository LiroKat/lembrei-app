package br.com.lembrei

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import br.com.lembrei.ui.MemoryDraftEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class MemoryDraftSaveTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun retryingCommittedAudioDoesNotDuplicateIt():Unit=withAudio {vm,file ->
        repeat(2) {vm.saveMemory("Objeto fictício","",file)}
        assertEquals(1,(compose.activity.application as LembreiApp).db.records().allMemories().count {it.path==file.name})
    }

    @Test fun removingOneLegacyReferenceKeepsAudioOfTheOther():Unit=withAudio {vm,file ->
        val records=(compose.activity.application as LembreiApp).db.records()
        val first=br.com.lembrei.data.MemoryRecord(title="Primeiro",transcript="",path=file.name)
        val second=first.copy(id=UUID.randomUUID().toString())
        records.saveMemory(first);records.saveMemory(second)
        vm.deleteMemory(first).join()
        assertTrue(records.allMemories().any {it.id==second.id})
        assertArrayEquals(byteArrayOf(12,0,34,0),file.readBytes())
    }

    private fun withAudio(block:suspend(MainViewModel,File)->Unit):Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        val root=File(app.filesDir,"audio").apply {mkdirs()}
        val file=File(root,"${UUID.randomUUID()}.pcm")
        lateinit var vm:MainViewModel
        compose.runOnUiThread {vm=ViewModelProvider(compose.activity)[MainViewModel::class.java]}
        try {
            file.writeBytes(byteArrayOf(12,0,34,0))
            block(vm,file)
        } finally {
            app.db.records().allMemories().filter {it.path==file.name}.forEach {app.db.records().deleteMemory(it.id)}
            file.delete()
        }
    }

    @Test fun failedDatabaseWriteKeepsTheSameDraftAvailableForRetry():Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        val key=UUID.randomUUID().toString().replace("-","")
        val file=File(File(app.filesDir,"audio").apply {mkdirs()},"$key.pcm")
        val pcm=byteArrayOf(12,0,34,0,56,0,78,0)
        val label="Óculos de teste $key"
        val transcript="Óculos na gaveta de teste"
        val trigger="draft_failure_$key"
        val records=app.db.records()
        lateinit var vm:MainViewModel
        try {
            file.writeBytes(pcm)
            // Only this test's filename is rejected. Other records remain writable.
            withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER $trigger BEFORE INSERT ON MemoryRecord WHEN NEW.path = '$key.pcm' BEGIN SELECT RAISE(ABORT, 'synthetic draft write failure'); END")}
            compose.runOnUiThread {
                vm=ViewModelProvider(compose.activity)[MainViewModel::class.java]
                vm.message.value=null
                compose.activity.setContent {
                    MaterialTheme {Column {
                        var editing by remember {mutableStateOf(true)}
                        var title by remember {mutableStateOf(label)}
                        if(editing) MemoryDraftEditor(vm,file,title,transcript,onTitle={title=it},
                            onPlay={},onDiscard={error("Unexpected discard")},onSaved={editing=false})
                    }}
                }
            }
            compose.onNodeWithText("Salvar gravação").performClick()
            compose.waitUntil(5000) {vm.message.value!=null}
            assertTrue(records.allMemories().none {it.path==file.name})
            assertArrayEquals(pcm,file.readBytes())
            compose.onNodeWithText("Salvar gravação").assertExists()
            compose.onNodeWithText(label).assertExists()
            compose.onNodeWithText("Texto reconhecido: $transcript").assertExists()

            withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL("DROP TRIGGER $trigger")}
            compose.onNodeWithText("Salvar gravação").performClick()
            compose.waitUntil(5000) {compose.onAllNodesWithText("Salvar gravação").fetchSemanticsNodes().isEmpty()}
            val saved=records.allMemories().single {it.path==file.name}
            assertEquals(label,saved.title);assertEquals(transcript,saved.transcript)
            assertArrayEquals(pcm,file.readBytes())
        } finally {
            withContext(Dispatchers.IO) {app.db.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS $trigger")}
            records.allMemories().filter {it.path==file.name}.forEach {records.deleteMemory(it.id)}
            file.delete()
        }
    }
}
