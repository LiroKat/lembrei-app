package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.domain.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class SyncOutboxTest {
    @Test fun queuedCommandFromBeforeDatasetReplacementNeverEditsRestoredRevision():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"outbox-epoch-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val identity=DeviceIdentity(source)
        FamilyStore(source).grant("Fixture",DeviceIdentity(admin).publicCode())
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val adminDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val row=Reminder(id="fixture",title="Restored content",at=1000,revision=1)
            sourceDb.records().saveReminder(row)
            sourceDb.sync().save(SourceDataset(epoch="new-epoch"))
            adminDb.sync().save(CacheSource(sourceCode=identity.publicCode(),epoch="old-epoch",snapshotAt=1,receivedAt=2))
            val store=SyncOutboxStore(admin,adminDb)
            val queued=store.queueReminderUpdate(identity.publicCode(),row,"Stale edit","")
            LanSession(source,sourceDb).use {listener->store.dispatch("127.0.0.1",listener.port,identity.publicCode())}
            assertEquals("STALE_DATASET",adminDb.sync().outgoing(queued.id)!!.status)
            assertEquals("Restored content",sourceDb.records().reminder(row.id)!!.title)
            assertEquals(1L,sourceDb.records().reminder(row.id)!!.revision)
            assertTrue(sourceDb.records().allAudit().none {it.action=="REMOTE_UPDATE"})
        } finally {sourceDb.close();adminDb.close();root.deleteRecursively()}
    }

    @Test fun queueRefusesAnUnrelatedOrUnverifiedSource():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"outbox-source-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=DeviceIdentity(isolated("source"));val other=DeviceIdentity(isolated("other"));val admin=isolated("admin")
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val row=Reminder(id="fixture",title="Original",at=1000)
            val store=SyncOutboxStore(admin,db)
            assertTrue("No verified cache source",runCatching {store.queueReminderUpdate(source.publicCode(),row,"Edit","")}.isFailure)
            db.sync().save(CacheSource(sourceCode=source.publicCode(),epoch="epoch-fixture",snapshotAt=1,receivedAt=2))
            assertTrue("Cannot redirect cache content to an unrelated source",runCatching {store.queueReminderUpdate(other.publicCode(),row,"Edit","")}.isFailure)
            assertTrue(db.sync().outgoing().isEmpty())
        } finally {db.close();root.deleteRecursively()}
    }

    @Test fun expiredOutgoingCommandIsUnconfirmedAndNeverResigned():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"outbox-expired-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=DeviceIdentity(isolated("source"));val admin=isolated("admin")
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            db.sync().save(CacheSource(sourceCode=source.publicCode(),epoch="epoch-fixture",snapshotAt=1,receivedAt=2))
            val store=SyncOutboxStore(admin,db)
            val queued=store.queueReminderUpdate(source.publicCode(),Reminder(id="fixture",title="Original",at=1000),"Alterado","")
            db.sync().save(queued.copy(expiresAt=1))
            // No listener is present: an expired command must not even attempt a connection.
            store.dispatch("127.0.0.1",1,source.publicCode())
            val expired=db.sync().outgoing(queued.id)!!
            assertEquals("EXPIRED_UNCONFIRMED",expired.status)
            assertArrayEquals(queued.packet,expired.packet)
            assertEquals(queued.counter,expired.counter)
            assertTrue(db.sync().pending(queued.recipient).isEmpty())
        } finally {db.close();root.deleteRecursively()}
    }

    @Test fun lostAcknowledgementRetriesDurablyWithoutApplyingTwice():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"outbox-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        FamilyStore(source).grant("Fixture",sender.publicCode())
        val name="outbox-${UUID.randomUUID()}.db"
        val sourceName="source-${UUID.randomUUID()}.db"
        var adminDb=Room.databaseBuilder(base,LembreiDatabase::class.java,name).build()
        var sourceDb=Room.databaseBuilder(base,LembreiDatabase::class.java,sourceName).build()
        try {
            sourceDb.sync().save(SourceDataset(epoch="epoch-fixture"))
            adminDb.sync().save(CacheSource(sourceCode=origin.publicCode(),epoch="epoch-fixture",snapshotAt=1,receivedAt=2))
            val row=Reminder(id="fixture",title="Original",at=1000)
            sourceDb.records().saveReminder(row)
            val queued=SyncOutboxStore(admin,adminDb).queueReminderUpdate(origin.publicCode(),row,"Alterado","")
            assertEquals("PENDING",adminDb.sync().outgoing(queued.id)!!.status)
            val receiver=SyncCoordinator(source,sourceDb)
            PacketListener("127.0.0.1") {id,packet->runBlocking {receiver.apply(id,packet)};error("Lost ACK")}.use {listener->
                assertTrue(runCatching {SyncOutboxStore(admin,adminDb).dispatch("127.0.0.1",listener.port,origin.publicCode())}.isFailure)
            }
            assertEquals("PENDING",adminDb.sync().outgoing(queued.id)!!.status)
            adminDb.close()
            adminDb=Room.databaseBuilder(base,LembreiDatabase::class.java,name).build()
            sourceDb.close()
            sourceDb=Room.databaseBuilder(base,LembreiDatabase::class.java,sourceName).build()
            LanSession(source,sourceDb).use {listener->SyncOutboxStore(admin,adminDb).dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("ACK_APPLIED",adminDb.sync().outgoing(queued.id)!!.status)
            assertEquals("Alterado",sourceDb.records().reminder(row.id)!!.title)
            assertEquals(2L,sourceDb.records().reminder(row.id)!!.revision)
            assertEquals(1,sourceDb.records().allAudit().count {it.action=="REMOTE_UPDATE"})
            val conflict=SyncOutboxStore(admin,adminDb).queueReminderUpdate(origin.publicCode(),row,"Conflito","")
            assertTrue(conflict.counter>queued.counter)
            LanSession(source,sourceDb).use {listener->SyncOutboxStore(admin,adminDb).dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("CONFLICT",adminDb.sync().outgoing(conflict.id)!!.status)
            assertEquals("Alterado",sourceDb.records().reminder(row.id)!!.title)
        } finally {adminDb.close();sourceDb.close();base.deleteDatabase(name);base.deleteDatabase(sourceName);root.deleteRecursively()}
    }

    @Test fun incorrectAuthenticatedAcknowledgementNeverMarksApplied():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"outbox-forged-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=DeviceIdentity(isolated("source"));val admin=isolated("admin");val identity=DeviceIdentity(admin)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            db.sync().save(CacheSource(sourceCode=source.publicCode(),epoch="epoch-fixture",snapshotAt=1,receivedAt=2))
            val queued=SyncOutboxStore(admin,db).queueReminderUpdate(source.publicCode(),Reminder(id="fixture",title="Original",at=1000),"Alterado","")
            PacketListener("127.0.0.1") {_,_->
                val wrong=JSONObject().put("id",queued.id).put("counter",queued.counter).put("digest","wrong").put("result","ACK_APPLIED")
                SignedPacket.seal(wrong.toString().toByteArray(),source.keys().private,identity.keys().public,identity.id())
            }.use {listener->assertTrue(runCatching {SyncOutboxStore(admin,db).dispatch("127.0.0.1",listener.port,source.publicCode())}.isFailure)}
            assertEquals("PENDING",db.sync().outgoing(queued.id)!!.status)
        } finally {db.close();root.deleteRecursively()}
    }
}
