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
import org.json.JSONObject
import java.io.File
import java.util.UUID

class RoutinePersistenceTest {
    @Test fun metadataChangesPreserveSnoozesAndAppointmentNotificationHistory():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        val store=RoutineStore(context,db);val at=System.currentTimeMillis()+3*86_400_000
        try {
            val med=store.create(RoutineDraft("Fixture",at),"snoozed-plan")
            val occurrence=db.records().allReminders().single()
            db.records().saveReminder(occurrence.copy(state="NOT_YET",alerts=2,snoozeUntil=at+600_000,lastNotificationAttempt=123))
            store.update(med.id,med.revision,med.draft.copy(notes="Changed",repeatLimit=5,snooze10=false,snooze30=true))
            val preserved=db.records().reminder(occurrence.id)!!
            assertEquals("NOT_YET",preserved.state);assertEquals(2,preserved.alerts)
            assertEquals(at+600_000,preserved.snoozeUntil);assertEquals(123L,preserved.lastNotificationAttempt)
            assertFalse(preserved.toDraft().permitsSnooze(10));assertTrue(preserved.toDraft().permitsSnooze(30))
            val appointment=store.create(RoutineDraft("Appointment",at,kind="APPOINTMENT",location="Local",address="Address",contact="Contact",
                dayBefore=true,prepareMinutes=120,leaveMinutes=30),"appointment-plan")
            val row=db.records().allReminders().single {it.planId==appointment.id}
            val children=db.appointmentAlerts().forReminder(row.id)
            val sent=children.single {it.kind=="DAY_BEFORE"}.copy(state="REQUESTED",attemptedAt=100,notificationRequestedAt=100)
            db.appointmentAlerts().save(sent)
            val edited=store.update(appointment.id,appointment.revision,appointment.draft.copy(notes="New notes"))
            assertEquals(sent,db.appointmentAlerts().get(sent.id))
            store.update(appointment.id,edited.revision,edited.draft.copy(prepareMinutes=60,leaveMinutes=15))
            assertEquals(sent,db.appointmentAlerts().get(sent.id))
            assertEquals("CANCELLED",db.appointmentAlerts().get(children.single {it.kind=="PREPARE"}.id)!!.state)
            assertEquals(1,db.appointmentAlerts().forReminder(row.id).count {it.kind=="PREPARE" && it.state=="PENDING"})
            assertEquals("Address",db.records().reminder(row.id)!!.toDraft().address)
        } finally {
            db.records().allReminders().forEach {ReminderScheduler(context).cancel(it.id)}
            db.appointmentAlerts().all().forEach {ReminderScheduler(context).cancelAppointmentAlert(it.id)}
            db.close()
        }
    }
    @Test fun backupPreservesCanonicalConfigurationAndRetirementButNeverActivatesRestoredSchedules():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(base).select(DeviceRole.USER)
        val root=File(base.cacheDir,"routine-backup-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val restored=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val store=RoutineStore(source,db);val at=System.currentTimeMillis()+3*86_400_000
            val original=store.create(RoutineDraft("Appointment",at,kind="APPOINTMENT",sound=false,vibrate=false,location="Local",address="Address",contact="Contact",prepareMinutes=90,snooze10=false,snooze30=true),"backup-plan")
            store.update(original.id,1,original.draft.copy(at=at+3_600_000))
            val grant=FamilyStore(source).grant("Fixture",DeviceIdentity(admin).publicCode())
            val packet=BackupStore(source,db).createFor(grant).readBytes()
            BackupStore(admin,restored).restore(packet,DeviceIdentity(source).publicCode(),true)
            val plan=restored.routinePlans().get(original.id)!!
            assertFalse(plan.schedulingEnabled)
            val draft=RoutineJson.decode(JSONObject(plan.draft))
            assertFalse(draft.sound);assertFalse(draft.vibrate);assertEquals("Address",draft.address);assertEquals(90,draft.prepareMinutes)
            assertFalse(draft.snooze10);assertTrue(draft.snooze30)
            assertTrue(restored.records().allReminders().all {!it.schedulingEnabled})
            assertEquals(1,restored.records().allReminders().count {it.retired})
            RoutineStore(admin,restored).reviewRestoredAlarms()
            val active=restored.records().allReminders().filter {!it.retired && it.schedulingEnabled}
            assertEquals(listOf(at+3_600_000),active.map {it.at})
            assertTrue(restored.records().allReminders().filter {it.retired}.all {!it.schedulingEnabled})
        } finally {
            for(pair in listOf(source to db,admin to restored)) {
                pair.second.records().allReminders().forEach {ReminderScheduler(pair.first).cancel(it.id)}
                pair.second.appointmentAlerts().all().forEach {ReminderScheduler(pair.first).cancelAppointmentAlert(it.id)}
                pair.second.close()
            }
            root.deleteRecursively()
        }
    }
    @Test fun migrationTwelvePreservesHistoryAndDefaultsNewConfiguration():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation();val context=instrumentation.targetContext
        val name="routine-migration-${UUID.randomUUID()}.db"
        val schema=JSONObject(instrumentation.context.assets.open("br.com.lembrei.data.LembreiDatabase/12.json").bufferedReader().use {it.readText()}).getJSONObject("database")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name),null).use {old ->
            val entities=schema.getJSONArray("entities")
            for(index in 0 until entities.length()) {
                val entity=entities.getJSONObject(index);old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}",entity.getString("tableName")))
            }
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table VALUES(42,?)",arrayOf(schema.getString("identityHash")))
            old.execSQL("INSERT INTO Reminder (id,title,at,kind,notes,zone,daily,time,steps,state,confirmedAt,alerts,revision,repeatLimit,repeatMinutes,planId,schedulingEnabled) VALUES('history','Preserved',1000,'MEDICATION','','America/Sao_Paulo',0,'08:00','','REPORTED_TAKEN',1500,2,7,3,10,'history',0)")
            old.version=12
        }
        val db=Room.databaseBuilder(context,LembreiDatabase::class.java,name).build()
        try {
            val row=db.records().reminder("history")!!
            assertEquals("REPORTED_TAKEN",row.state);assertEquals(1500L,row.confirmedAt);assertEquals(7L,row.revision)
            assertEquals("",row.configuration);assertFalse(row.retired);assertFalse(row.schedulingEnabled)
            assertTrue(row.toDraft().sound);assertTrue(row.toDraft().vibrate)
            assertTrue(row.toDraft().snooze10);assertTrue(row.toDraft().snooze30)
            assertTrue(db.routinePlans().all().isEmpty())
        } finally {db.close();context.deleteDatabase(name)}
    }
}
