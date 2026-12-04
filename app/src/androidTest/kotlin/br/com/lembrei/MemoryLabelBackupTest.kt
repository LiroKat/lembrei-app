package br.com.lembrei

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.data.*
import br.com.lembrei.domain.SignedPacket
import br.com.lembrei.domain.SnapshotArchive
import br.com.lembrei.family.DeviceIdentity
import br.com.lembrei.family.SourceDataset
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class MemoryLabelBackupTest {
    @Test fun malformedPresentRevisionIsRejectedBeforeReplacingAnyExistingData():Unit=runBlocking {
        Fixture().use {fixture ->
            fixture.populate()
            val prior=MemoryRecord(id="prior",title="Preservado",path="prior.pcm",transcript="Texto anterior",createdAt=99,revision=3)
            val priorAudio=File(File(fixture.target.filesDir,"audio").apply {mkdirs()},prior.path).apply {writeBytes(byteArrayOf(8,7,6,5))}
            fixture.targetDb.records().saveMemory(prior)
            fixture.targetDb.sync().save(SourceDataset(epoch="prior-target-epoch"))
            val priorHash=hash(priorAudio)
            for(invalid in listOf<Any>("invalid",JSONObject.NULL,1.5,true,0,-1,"7")) {
                val packet=fixture.packet {it.put("revision",invalid)}
                assertTrue("Present invalid revision must not become a legacy default: $invalid",
                    runCatching {BackupStore(fixture.target,fixture.targetDb).restore(packet,fixture.origin.publicCode(),true)}.isFailure)
                assertEquals(listOf(prior),fixture.targetDb.records().allMemories())
                assertEquals("prior-target-epoch",fixture.targetDb.sync().sourceDataset()!!.epoch)
                assertNull(fixture.targetDb.sync().cacheSource())
                assertTrue(fixture.targetDb.records().allAudit().isEmpty())
                assertEquals(priorHash,hash(priorAudio))
                assertEquals(fixture.originalHash,hash(fixture.audio))
            }
        }
    }

    @Test fun absentLegacyRevisionDefaultsToOneWithoutChangingRecordingOrTranscript():Unit=runBlocking {
        Fixture().use {fixture ->
            fixture.populate()
            val packet=fixture.packet {it.remove("revision")}
            BackupStore(fixture.target,fixture.targetDb).restore(packet,fixture.origin.publicCode(),true)
            val restored=fixture.targetDb.records().allMemories().single()
            assertEquals(fixture.original.copy(path=restored.path,revision=1),restored)
            assertEquals(fixture.originalHash,hash(File(File(fixture.target.filesDir,"audio"),restored.path)))
            assertEquals(fixture.originalHash,hash(fixture.audio))
        }
    }

    @Test fun currentRevisionAndOriginalRecordingSurviveSignedBackupRestore():Unit=runBlocking {
        Fixture().use {fixture ->
            fixture.populate()
            BackupStore(fixture.target,fixture.targetDb).restore(fixture.packet(),fixture.origin.publicCode(),true)
            val restored=fixture.targetDb.records().allMemories().single()
            assertEquals(fixture.original.copy(path=restored.path),restored)
            assertEquals(fixture.originalHash,hash(File(File(fixture.target.filesDir,"audio"),restored.path)))
            assertEquals(fixture.originalHash,hash(fixture.audio))
        }
    }

    private class Fixture:AutoCloseable {
        private val base=InstrumentationRegistry.getInstrumentation().targetContext
        private val root=File(base.cacheDir,"memory-backup-${UUID.randomUUID()}").apply {mkdirs()}
        private fun isolated(name:String):Context=object:ContextWrapper(base) {
            override fun getFilesDir()=File(root,name).apply {mkdirs()}
        }
        val source=isolated("source")
        val target=isolated("target")
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val origin=DeviceIdentity(source)
        private val recipient=DeviceIdentity(target)
        val original=MemoryRecord(id="fixture",title="Óculos no armário",path="fixture.pcm",transcript="Transcrição original",createdAt=123,revision=7)
        val audio=File(File(source.filesDir,"audio").apply {mkdirs()},original.path)
        val originalHash:String get()=MessageDigest.getInstance("SHA-256").digest(byteArrayOf(0,1,2,3,4,5,6,7)).joinToString("") {"%02x".format(it)}
        suspend fun populate() {
            audio.writeBytes(byteArrayOf(0,1,2,3,4,5,6,7))
            sourceDb.records().saveMemory(original)
        }
        suspend fun packet(edit:(JSONObject)->Unit={}):ByteArray {
            val files=SnapshotArchive.unpack(BackupStore(source,sourceDb).snapshot())
            val json=JSONObject(files.getValue("records.json").toString(Charsets.UTF_8))
            edit(json.getJSONArray("memories").getJSONObject(0))
            val archive=SnapshotArchive.pack(files+("records.json" to json.toString().toByteArray()))
            return SignedPacket.seal(archive,origin.keys().private,recipient.keys().public,recipient.id())
        }
        override fun close() {sourceDb.close();targetDb.close();root.deleteRecursively()}
    }

    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") {"%02x".format(it)}
}
