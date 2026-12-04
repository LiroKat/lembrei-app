package br.com.lembrei
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.domain.SignedPacket
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.util.UUID
class SyncIntegrationTest {
    @Test fun reusedCommandIdWithDifferentPayloadIsRejected():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"sync-digest-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        val grant=FamilyStore(source).grant("Admin fixture",sender.publicCode())
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            db.sync().save(SourceDataset(epoch="epoch-fixture"))
            db.records().saveReminder(Reminder(id="fixture",title="Original",at=1000))
            val command=JSONObject().put("id","same-id").put("counter",1).put("expiresAt",System.currentTimeMillis()+120000)
                .put("sourceEpoch","epoch-fixture")
                .put("entityId","fixture").put("baseRevision",1).put("operation","UPDATE_REMINDER").put("title","Primeira edição").put("notes","")
            fun seal()=SignedPacket.seal(command.toString().toByteArray(),sender.keys().private,origin.keys().public,origin.id())
            SyncCoordinator(source,db).apply(grant.id,seal())
            command.put("title","Conteúdo substituído")
            assertTrue("Same ID with different authenticated content must be rejected",runCatching {SyncCoordinator(source,db).apply(grant.id,seal())}.isFailure)
            assertEquals("Primeira edição",db.records().reminder("fixture")!!.title)
            assertEquals(2L,db.records().reminder("fixture")!!.revision)
        } finally {db.close();root.deleteRecursively()}
    }

    @Test fun authenticatedCommandIsIdempotentAndRevocationSurvivesReplay():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"sync-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        val grant=FamilyStore(source).grant("Admin fixture",sender.publicCode())
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        db.sync().save(SourceDataset(epoch="epoch-fixture"))
        db.records().saveReminder(Reminder(id="fixture",title="Original",at=1000))
        val command=JSONObject().put("id","command1").put("counter",1).put("expiresAt",System.currentTimeMillis()+120000)
            .put("sourceEpoch","epoch-fixture")
            .put("entityId","fixture").put("baseRevision",1).put("operation","UPDATE_REMINDER").put("title","Editado").put("notes","")
        val packet=SignedPacket.seal(command.toString().toByteArray(),sender.keys().private,origin.keys().public,origin.id())
        val coordinator=SyncCoordinator(source,db)
        repeat(2) {coordinator.apply(grant.id,packet)}
        assertEquals(2L,db.records().reminder("fixture")!!.revision)
        assertEquals("Editado",db.records().reminder("fixture")!!.title)
        db.sync().save(SourceDataset(epoch="replacement-epoch"))
        val stale=coordinator.apply(grant.id,packet)
        val staleAck=JSONObject(SignedPacket.open(stale,origin.keys().public,sender.keys().private,sender.id()).toString(Charsets.UTF_8))
        assertEquals("A prior applied receipt must not claim the restored dataset includes that edit","STALE_DATASET",staleAck.getString("result"))
        FamilyStore(source).revoke(grant.id)
        var rejected=false;try {coordinator.apply(grant.id,packet)} catch(_:Exception){rejected=true}
        assertTrue(rejected);assertEquals(2L,db.records().reminder("fixture")!!.revision)
        db.close();root.deleteRecursively()
    }
}
