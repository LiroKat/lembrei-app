package br.com.lembrei

import android.app.NotificationManager
import android.content.ContextWrapper
import android.os.Bundle
import android.util.AtomicFile
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.family.*
import br.com.lembrei.routine.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Host-orchestrated only: never synthesize BOOT_COMPLETED or force-stop the package. */
class ReminderLifecycleFixtureTest {
    @Test fun orchestratedPhase():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val args=InstrumentationRegistry.getArguments()
        val run=args.getString("engineeringRun")
        assumeTrue("Separate host-orchestrated alarm/reboot gate; not a core-suite result",run!=null)
        require(UUID.fromString(run).toString()==run)
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        check(app.profile.flow.first().role==DeviceRole.USER) {"Use an isolated emulator already configured as USER; this fixture never changes the device profile"}
        val phase=checkNotNull(args.getString("fixturePhase"))
        when(phase) {
            "prepareClosed","prepareReboot" -> {
                check(ReminderScheduler(app).notifications()) {"Authorize notifications normally before the engineering gate"}
                check(ReminderScheduler(app).precise()) {"Authorize exact alarms normally before the timing gate"}
                val label=if(phase=="prepareClosed")"closed" else "reboot"
                val seconds=checkNotNull(args.getString("delaySeconds")).toLong().also {require(it in 30..900)}
                val file=metadata(app.filesDir,run!!,label)
                check(!file.baseFile.exists()) {"Fixture already exists: clean this run before repeating"}
                val planId="engineering-$run-$label"
                val at=System.currentTimeMillis()+seconds*1000
                val before=app.db.records().allReminders().filterNot {it.planId.startsWith("engineering-$run-")}.map {it.id}
                val memories=app.db.records().allMemories().map {it.id}
                val record=JSONObject().put("run",run).put("label",label).put("planId",planId).put("dueAt",at)
                    .put("priorReminders",JSONArray(before)).put("priorMemories",JSONArray(memories))
                write(file,record)
                val time=Instant.ofEpochMilli(at).atZone(ZoneId.of("UTC")).format(DateTimeFormatter.ofPattern("HH:mm"))
                RoutineStore(app,app.db).create(RoutineDraft(title="Lembrete sintético de engenharia",at=at,zone="UTC",time=time,
                    repeatLimit=1,sound=false,vibrate=false),id=planId,actor="ENGINEERING_FIXTURE")
                val row=app.db.records().allReminders().single {it.planId==planId}
                record.put("reminderId",row.id);write(file,record)
                instrumentation.sendStatus(0,Bundle().apply {putString("LEMBREI_DUE_AT_MILLIS",at.toString());putString("LEMBREI_FIXTURE_ID",row.id)})
            }
            "assertClosed","assertReboot" -> {
                val label=if(phase=="assertClosed")"closed" else "reboot"
                val value=JSONObject(metadata(app.filesDir,run!!,label).readFully().toString(Charsets.UTF_8))
                val row=checkNotNull(app.db.records().reminder(value.getString("reminderId")))
                val beforeLaunch=checkNotNull(args.getString("beforeAssertAt")).toLong()
                assertEquals(1,row.alerts)
                assertEquals("NO_RESPONSE",row.state)
                assertNull("Firing a reminder cannot claim a medication was taken",row.confirmedAt)
                assertNotNull(row.lastNotificationAttempt)
                assertTrue(row.lastNotificationAttempt!!>=row.at && row.lastNotificationAttempt!!<beforeLaunch)
                // The host proves active notification presence before instrumentation can restart the target process.
                app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull {it.tag==row.id && it.id==1}?.let {
                    assertTrue(it.postTime>=row.at && it.postTime<beforeLaunch)
                }
                val audit=app.db.records().allAudit().filter {it.entityId==row.id}
                assertEquals(1,audit.count {it.action=="NOTIFICATION_REQUESTED"})
                assertFalse(audit.any {it.action=="CONFIRM"})
                assertOriginalRowsRemain(app,value)
                instrumentation.sendStatus(0,Bundle().apply {putString("LEMBREI_NOTIFICATION_REQUESTED_AT",row.lastNotificationAttempt.toString())})
            }
            "restoreIsolated" -> restoreIsolated(app,run!!)
            "cleanup" -> for(label in listOf("closed","reboot")) {
                val file=metadata(app.filesDir,run!!,label)
                if(!file.baseFile.exists())continue
                val value=JSONObject(file.readFully().toString(Charsets.UTF_8))
                val planId=value.getString("planId")
                check(planId=="engineering-$run-$label")
                val rows=app.db.records().allReminders().filter {it.planId==planId}
                rows.forEach {ReminderScheduler(app).cancel(it.id)}
                app.db.withTransaction {
                    rows.forEach {app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE entityId = ?",arrayOf(it.id))}
                    app.db.openHelper.writableDatabase.execSQL("DELETE FROM Reminder WHERE planId = ?",arrayOf(planId))
                    app.db.openHelper.writableDatabase.execSQL("DELETE FROM RoutinePlan WHERE id = ?",arrayOf(planId))
                    app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE entityId = ?",arrayOf(planId))
                }
                assertOriginalRowsRemain(app,value)
                file.delete()
            }
            else -> error("Unknown fixture phase")
        }
        if(phase=="cleanup")RoutineStore(app,app.db).reconcile()
    }

    private suspend fun assertOriginalRowsRemain(app:LembreiApp,value:JSONObject) {
        val reminderIds=app.db.records().allReminders().map {it.id}.toSet()
        val memories=app.db.records().allMemories().map {it.id}.toSet()
        val before=value.getJSONArray("priorReminders")
        for(i in 0 until before.length())assertTrue("Pre-existing reminder must not be removed",before.getString(i) in reminderIds)
        val priorMemories=value.getJSONArray("priorMemories")
        for(i in 0 until priorMemories.length())assertTrue("Pre-existing memory must not be removed",priorMemories.getString(i) in memories)
    }

    private suspend fun restoreIsolated(app:LembreiApp,run:String) {
        val root=File(app.cacheDir,"engineering-restore-$run").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(app) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val target=isolated("target")
        val sourceDb=Room.inMemoryDatabaseBuilder(app,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(app,LembreiDatabase::class.java).build()
        val plan="engineering-restore-plan-$run"
        try {
            val future=System.currentTimeMillis()+86_400_000
            RoutineStore(source,sourceDb).create(RoutineDraft(title="Plano sintético restaurável",at=future,zone="UTC",repeatLimit=1,sound=false,vibrate=false),plan)
            val original=sourceDb.records().allReminders().single()
            val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"restore-fixture.pcm").apply {writeBytes(byteArrayOf(1,2,3,4))}
            sourceDb.records().saveMemory(MemoryRecord(id="engineering-memory-$run",title="Objeto fictício",path=audio.name))
            sourceDb.records().savePreferences(PortablePreferences(voice=false,images=false,largeText=true))
            val grant=FamilyStore(source).grant("Familiar sintético",DeviceIdentity(target).publicCode())
            val packet=BackupStore(source,sourceDb).createFor(grant).readBytes()
            val restore=BackupStore(target,targetDb)
            restore.restore(packet,DeviceIdentity(source).publicCode(),true)
            assertFalse(targetDb.records().reminder(original.id)!!.schedulingEnabled)
            assertFalse(targetDb.routinePlans().all().single().schedulingEnabled)
            RoutineStore(target,targetDb).reconcile()
            assertFalse("Reconciliation cannot activate restored alarms",targetDb.records().reminder(original.id)!!.schedulingEnabled)
            val memory=targetDb.records().allMemories().single()
            assertArrayEquals(audio.readBytes(),File(File(target.filesDir,"audio"),memory.path).readBytes())
            assertEquals(PortablePreferences(voice=false,images=false,largeText=true),targetDb.records().currentPreferences())
            val corrupted=packet.copyOf().also {it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
            assertTrue(runCatching {restore.restore(corrupted,DeviceIdentity(source).publicCode(),true)}.isFailure)
            assertEquals(original.title,targetDb.records().reminder(original.id)!!.title)
            RoutineStore(target,targetDb).reviewRestoredAlarms()
            assertTrue("Only explicit review activates restored alarms",targetDb.records().reminder(original.id)!!.schedulingEnabled)
            assertTrue(targetDb.routinePlans().all().single().schedulingEnabled)
        } finally {
            sourceDb.records().allReminders().forEach {ReminderScheduler(app).cancel(it.id)}
            targetDb.records().allReminders().forEach {ReminderScheduler(app).cancel(it.id)}
            sourceDb.close();targetDb.close();root.deleteRecursively()
        }
    }
    private fun metadata(root:File,run:String,label:String)=AtomicFile(File(root,"engineering-reminder-$run-$label.json"))
    private fun write(file:AtomicFile,value:JSONObject) {
        val out=file.startWrite()
        try {out.write(value.toString().toByteArray(Charsets.UTF_8));file.finishWrite(out)} catch(error:Exception) {file.failWrite(out);throw error}
    }
}
