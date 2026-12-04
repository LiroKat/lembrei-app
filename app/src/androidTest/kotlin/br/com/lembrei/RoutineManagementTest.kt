package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.domain.*
import br.com.lembrei.routine.*
import br.com.lembrei.family.*
import br.com.lembrei.backup.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.*
import java.util.UUID

class RoutineManagementTest {
    @Test fun signedConfigurationNeverAcceptsResponseFieldsOrAnAdministrativeReceiver():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"routine-fields-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin");val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            DeviceProfileStore(base).select(DeviceRole.USER)
            FamilyStore(source).grant("Fixture",sender.publicCode())
            db.sync().save(SourceDataset(epoch="field-epoch"))
            val draft=RoutineDraft("Fixture",System.currentTimeMillis()+3*86_400_000)
            fun command()=org.json.JSONObject().put("id",UUID.randomUUID().toString()).put("counter",1).put("expiresAt",System.currentTimeMillis()+120_000)
                .put("sourceEpoch","field-epoch").put("entityId","field-plan").put("baseRevision",0).put("operation","CREATE_ROUTINE")
                .put("draft",RoutineJson.encode(draft))
            fun seal(json:org.json.JSONObject)=SignedPacket.seal(json.toString().toByteArray(),sender.keys().private,origin.keys().public,origin.id())
            val coordinator=SyncCoordinator(source,db)
            val commands=listOf(command().put("state","REPORTED_TAKEN"),
                command().apply {getJSONObject("draft").put("confirmedAt",1234)},
                command().apply {getJSONObject("draft").put("repeatMinutes",1.5)},
                command().apply {getJSONObject("draft").put("repeatLimit","3")})
            for(command in commands) {
                assertTrue("Invalid schedule fields must fail before a receipt or mutation",runCatching {coordinator.apply(sender.id(),seal(command))}.isFailure)
                assertNull(db.sync().receipt(command.getString("id")))
                assertTrue(db.records().allReminders().isEmpty());assertTrue(db.routinePlans().all().isEmpty());assertTrue(db.records().allAudit().isEmpty())
            }
            val valid=command()
            DeviceProfileStore(base).select(DeviceRole.ADMIN)
            assertTrue(runCatching {coordinator.apply(sender.id(),seal(valid))}.isFailure)
            assertTrue(db.records().allReminders().isEmpty());assertTrue(db.routinePlans().all().isEmpty())
            DeviceProfileStore(base).select(DeviceRole.USER)
            coordinator.apply(sender.id(),seal(valid))
            assertEquals("PENDING",db.records().allReminders().single().state)
            assertNull(db.records().allReminders().single().confirmedAt)
            assertEquals("ACK_APPLIED",db.sync().receipt(valid.getString("id"))!!.result)
        } finally {
            db.records().allReminders().forEach {ReminderScheduler(source).cancel(it.id)}
            db.close();root.deleteRecursively();DeviceProfileStore(base).select(DeviceRole.USER)
        }
    }
    @Test fun changingDailyPlanKeepsDeclarationsAndNeverRegeneratesOldTimes():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        val tomorrow=LocalDate.now(ZoneId.of("America/Sao_Paulo")).plusDays(2)
        val at=tomorrow.atTime(8,0).atZone(ZoneId.of("America/Sao_Paulo")).toInstant().toEpochMilli()
        val store=RoutineStore(context,db)
        try {
            val entry=store.create(RoutineDraft("Original",at,daily=true,time="08:00",startDate=tomorrow.toString()),"routine-fixture")
            val current=db.records().allReminders().single()
            val history=current.copy(at=at-3*86_400_000,state="REPORTED_TAKEN",confirmedAt=at-3*86_400_000,alerts=2,revision=2)
            db.records().saveReminder(history)
            db.records().saveReminder(current.copy(id="precreated-fixture",at=at))
            val updated=store.update(entry.id,entry.revision,entry.draft.copy(title="New",time="10:00",at=at+7_200_000))
            store.reconcile()
            assertEquals(history,db.records().reminder(history.id))
            assertTrue(db.records().reminder("precreated-fixture")!!.retired)
            val active=db.records().allReminders().filter {!it.retired && it.state=="PENDING" && it.at>System.currentTimeMillis()}
            assertEquals(listOf(at+7_200_000),active.map {it.at})
            assertEquals(2L,updated.revision)
            assertTrue(runCatching {store.update(entry.id,1,entry.draft)}.isFailure)
        } finally {
            db.records().allReminders().forEach {ReminderScheduler(context).cancel(it.id)}
            db.close()
        }
    }
    @Test fun signedCreateAndScheduleUpdateAreIdempotentAndBoundToTheVerifiedDataset():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(base).select(DeviceRole.USER)
        val root=File(base.cacheDir,"routine-sync-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin");val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val adminDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            FamilyStore(source).grant("Fixture",sender.publicCode())
            sourceDb.sync().save(SourceDataset(epoch="routine-epoch"))
            adminDb.sync().save(CacheSource(sourceCode=origin.publicCode(),epoch="routine-epoch",snapshotAt=1,receivedAt=2))
            val outbox=SyncOutboxStore(admin,adminDb)
            val draft=RoutineDraft("Fixture",System.currentTimeMillis()+3*86_400_000,repeatLimit=7,repeatMinutes=30,sound=false,vibrate=false)
            val create=outbox.queueRoutineCreate(origin.publicCode(),draft,"signed-routine")
            val coordinator=SyncCoordinator(source,sourceDb)
            repeat(2) {coordinator.apply(sender.id(),create.packet)}
            assertEquals(1,sourceDb.routinePlans().all().size)
            assertEquals(1,sourceDb.records().allReminders().size)
            assertEquals(1,sourceDb.records().allAudit().count {it.action=="REMOTE_CREATE_ROUTINE"})
            val entry=RoutineEntry("signed-routine",1,draft,true)
            val update=outbox.queueRoutineUpdate(origin.publicCode(),entry,draft.copy(repeatLimit=2,repeatMinutes=15,sound=true))
            LanSession(source,sourceDb).use {listener ->outbox.dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("ACK_APPLIED",adminDb.sync().outgoing(update.id)!!.status)
            val row=sourceDb.records().allReminders().single()
            assertEquals(2,row.repeatLimit);assertEquals(15,row.repeatMinutes);assertTrue(row.toDraft().sound)
            assertEquals("PENDING",row.state);assertNull(row.confirmedAt)
            val legacy=outbox.queueReminderUpdate(origin.publicCode(),row,"Compatible name","Compatible notes")
            coordinator.apply(sender.id(),legacy.packet)
            assertEquals("Compatible name",RoutineJson.decode(org.json.JSONObject(sourceDb.routinePlans().get(entry.id)!!.draft)).title)
            val stale=outbox.queueRoutineUpdate(origin.publicCode(),entry.copy(revision=2),draft.copy(title="Stale overwrite"))
            coordinator.apply(sender.id(),stale.packet)
            assertEquals("CONFLICT",sourceDb.sync().receipt(stale.id)!!.result)
            assertEquals("Compatible name",RoutineJson.decode(org.json.JSONObject(sourceDb.routinePlans().get(entry.id)!!.draft)).title)
            sourceDb.sync().save(SourceDataset(epoch="replaced"))
            coordinator.apply(sender.id(),update.packet)
            assertEquals(3L,sourceDb.routinePlans().get(entry.id)!!.revision)
            FamilyStore(source).revoke(sender.id())
            assertTrue(runCatching {coordinator.apply(sender.id(),update.packet)}.isFailure)
        } finally {
            sourceDb.records().allReminders().forEach {ReminderScheduler(source).cancel(it.id)}
            sourceDb.close();adminDb.close();root.deleteRecursively()
        }
    }
}
