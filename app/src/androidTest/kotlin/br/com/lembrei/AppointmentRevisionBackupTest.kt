package br.com.lembrei

import android.content.ContextWrapper
import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.family.*
import br.com.lembrei.routine.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

class AppointmentRevisionBackupTest {
    @Test fun editedPreparationOffsetBacksUpCanceledHistoryAndRestoresNewAlertWithoutActivatingIt():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val previousRole=DeviceProfileStore(base).flow.first().role
        val root=File(base.cacheDir,"appointment-revision-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val target=isolated("target")
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            DeviceProfileStore(base).select(DeviceRole.USER)
            val zone=ZoneId.of("America/Sao_Paulo")
            val date=LocalDate.now(zone).plusDays(3)
            val at=date.atTime(10,0).atZone(zone).toInstant().toEpochMilli()
            val draft=RoutineDraft("Consulta fictícia",at,kind="APPOINTMENT",zone=zone.id,time="10:00",
                startDate=date.toString(),prepareMinutes=90)
            val routines=RoutineStore(source,sourceDb)
            val entry=routines.create(draft,UUID.randomUUID().toString())
            val occurrence=sourceDb.records().allReminders().single()
            val original=sourceDb.appointmentAlerts().forReminder(occurrence.id).single {it.kind=="PREPARE"}
            routines.update(entry.id,entry.revision,draft.copy(prepareMinutes=60))
            val history=sourceDb.appointmentAlerts().forReminder(occurrence.id).sortedBy {it.id}
            assertEquals(original.copy(state="CANCELLED"),history.single {it.id==original.id})
            val revised=history.single {it.kind=="PREPARE" && it.state=="PENDING"}
            assertEquals(at-60*60_000L,revised.at)
            assertNotEquals("The regression requires the actual generated revision identifier",original.id,revised.id)
            assertEquals(revised.id,UUID.fromString(revised.id).toString())
            val origin=DeviceIdentity(source)
            val grant=FamilyStore(source).grant("Fixture",DeviceIdentity(target).publicCode())
            val packet=BackupStore(source,sourceDb).createFor(grant).readBytes()
            val backups=BackupStore(target,targetDb)
            assertTrue(backups.verify(packet,origin.publicCode()).containsKey("records.json"))
            backups.restore(packet,origin.publicCode(),true)
            assertEquals(history,targetDb.appointmentAlerts().forReminder(occurrence.id).sortedBy {it.id})
            assertFalse(targetDb.records().reminder(occurrence.id)!!.schedulingEnabled)
            assertFalse(targetDb.routinePlans().get(entry.id)!!.schedulingEnabled)
            var notifications=0
            AppointmentAlertStore(target,targetDb,{at+1000}) {notifications++;true}.process(revised.id)
            assertEquals("Restored revised alerts need explicit review before any notification",0,notifications)
            assertEquals(revised,targetDb.appointmentAlerts().get(revised.id))
        } finally {
            sourceDb.records().allReminders().forEach {ReminderScheduler(source).cancel(it.id)}
            sourceDb.appointmentAlerts().all().forEach {ReminderScheduler(source).cancelAppointmentAlert(it.id)}
            targetDb.records().allReminders().forEach {ReminderScheduler(target).cancel(it.id)}
            targetDb.appointmentAlerts().all().forEach {ReminderScheduler(target).cancelAppointmentAlert(it.id)}
            sourceDb.close();targetDb.close();root.deleteRecursively()
            if(previousRole==null)base.deviceProfile.edit {it.clear()} else DeviceProfileStore(base).select(previousRole)
        }
    }
}
