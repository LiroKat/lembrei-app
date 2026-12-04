package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.datastore.preferences.core.edit
import br.com.lembrei.data.*
import br.com.lembrei.family.SourceMetadataStore
import br.com.lembrei.domain.matchesMemory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class SourceMetadataStoreTest {
    @Test fun renamingPreservesRecordingAndTranscriptAndRejectsStaleEdits():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"metadata-${UUID.randomUUID()}").apply {mkdirs()}
        val context=object:ContextWrapper(base) {override fun getFilesDir()=root}
        val profile=DeviceProfileStore(context)
        val previousRole=profile.flow.first().role
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        val audio=File(File(root,"audio").apply {mkdirs()},"fixture.pcm")
        val bytes=byteArrayOf(0,1,2,3,4,5)
        val original=MemoryRecord(title="Nome antigo",path=audio.name,transcript="Transcrição original",createdAt=123)
        try {
            profile.select(DeviceRole.USER);audio.writeBytes(bytes);db.records().saveMemory(original)
            val store=SourceMetadataStore(context,db)
            val changed=store.renameMemory(original.id,1,"  Óculos no armário  ")
            assertEquals(original.copy(title="Óculos no armário",revision=2),changed)
            assertEquals(changed,db.records().memory(original.id))
            assertArrayEquals(bytes,audio.readBytes())
            assertTrue(matchesMemory("${changed.title} ${changed.transcript}","oculos"))
            try {store.renameMemory(original.id,1,"Stale overwrite");fail("Stale revision accepted")}
            catch(_:IllegalStateException) {}
            assertEquals(changed,db.records().memory(original.id))
            assertEquals(1,db.records().allAudit().size)
        } finally {
            db.close();root.deleteRecursively()
            if(previousRole==null)context.deviceProfile.edit {it.clear()} else profile.select(previousRole)
        }
    }
}
