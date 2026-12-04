package br.com.lembrei

import android.content.ContextWrapper
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.domain.SignedPacket
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class SourceMetadataSyncTest {
    @Test fun signedLabelCommandsRejectExtraFieldsAndCoercionsAndPreserveConflictHistory():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val previousRole=DeviceProfileStore(base).flow.first().role
        val root=File(base.cacheDir,"label-sync-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val adminDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val original=MemoryRecord(title="Original",path="fixture.pcm",transcript="Original words",createdAt=123)
        val audio=File(File(source.filesDir,"audio").apply {mkdirs()},original.path)
        val bytes=byteArrayOf(1,2,3,4)
        try {
            DeviceProfileStore(base).select(DeviceRole.USER)
            FamilyStore(source).grant("Fixture",sender.publicCode())
            db.sync().save(SourceDataset(epoch="fixture-epoch"));db.records().saveMemory(original);audio.writeBytes(bytes)
            val coordinator=SyncCoordinator(source,db)
            fun command(counter:Long=1)=JSONObject().put("id",UUID.randomUUID().toString()).put("counter",counter)
                .put("expiresAt",System.currentTimeMillis()+120_000).put("sourceEpoch","fixture-epoch")
                .put("entityId",original.id).put("baseRevision",1).put("operation","UPDATE_MEMORY_LABEL").put("title","Corrected")
            fun seal(json:JSONObject)=SignedPacket.seal(json.toString().toByteArray(),sender.keys().private,origin.keys().public,origin.id())
            for(invalid in listOf(command().put("path","other.pcm"),command().put("title",123),command().put("baseRevision",1.5))) {
                assertTrue("Malformed command accepted: $invalid",runCatching {coordinator.apply(sender.id(),seal(invalid))}.isFailure)
                assertEquals(original,db.records().memory(original.id))
                assertNull(db.sync().receipt(invalid.getString("id")))
            }
            adminDb.sync().save(CacheSource(sourceCode=origin.publicCode(),epoch="fixture-epoch",snapshotAt=1,receivedAt=2))
            val queue=SyncOutboxStore(admin,adminDb)
            val queued=queue.queueMemoryLabelUpdate(origin.publicCode(),original,"Corrected")
            LanSession(source,db).use {listener->queue.dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("ACK_APPLIED",adminDb.sync().outgoing(queued.id)!!.status)
            coordinator.apply(sender.id(),queued.packet)
            assertEquals(original.copy(title="Corrected",revision=2),db.records().memory(original.id))
            assertEquals(1,db.records().allAudit().size)
            val stale=command(2)
            coordinator.apply(sender.id(),seal(stale))
            assertEquals("CONFLICT",db.sync().receipt(stale.getString("id"))!!.result)
            assertEquals(1,db.records().allAudit().size)
            db.records().deleteMemory(original.id)
            val deleted=command(3).put("baseRevision",2)
            coordinator.apply(sender.id(),seal(deleted))
            assertEquals("NOT_FOUND",db.sync().receipt(deleted.getString("id"))!!.result)
            assertNull(db.records().memory(original.id));assertArrayEquals(bytes,audio.readBytes())
        } finally {
            db.close();adminDb.close();root.deleteRecursively()
            if(previousRole==null)base.deviceProfile.edit {it.clear()} else DeviceProfileStore(base).select(previousRole)
        }
    }
}
