package br.com.lembrei

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.routine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AppointmentAlertsTest {
    @Test fun fourAlertsBelongToOneAppointmentAndMissedOnesNeverBurst():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        var now=System.currentTimeMillis();var notifications=0
        val store=AppointmentAlertStore(context,db,{now}) {notifications++;true}
        val row=Reminder(id=UUID.randomUUID().toString(),title="Fixture",at=now+3*86_400_000,kind="APPOINTMENT")
        try {
            db.records().saveReminder(row);store.configure(row.id,true,120,30)
            val alerts=db.appointmentAlerts().forReminder(row.id)
            assertEquals(4,alerts.size);assertEquals(1,db.records().allReminders().size)
            assertEquals(4,alerts.map {it.id}.distinct().size)
            store.reconcile();assertTrue(db.appointmentAlerts().all().all {it.state=="PENDING"})
            alerts.forEach {store.process(it.id)}
            assertEquals("Early receiver invocations must not request notifications",0,notifications)
            assertTrue(db.appointmentAlerts().all().all {it.attemptedAt==null})
            now=row.at+60_000;store.reconcile()
            assertTrue(db.appointmentAlerts().all().all {it.state=="MISSED"})
            alerts.forEach {store.process(it.id)}
            assertEquals(0,notifications)
        } finally {db.appointmentAlerts().all().forEach {runCatching {ReminderScheduler(context).cancelAppointmentAlert(it.id)}};db.close()}
    }
    @Test fun dueAlertIsIdempotentAndDeniedNotificationsDoNotClaimDelivery():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        val now=System.currentTimeMillis();var notified=0
        val store=AppointmentAlertStore(context,db,{now}) {notified++;false}
        val row=Reminder(id=UUID.randomUUID().toString(),title="Fixture",at=now,kind="APPOINTMENT")
        val alert=AppointmentAlert("${row.id}:START",row.id,"START",now)
        try {
            db.records().saveReminder(row);db.appointmentAlerts().save(alert)
            repeat(2) {store.process(alert.id)}
            val result=db.appointmentAlerts().get(alert.id)!!
            assertEquals(1,notified);assertEquals("UNAVAILABLE",result.state)
            assertEquals(now,result.attemptedAt);assertNull(result.notificationRequestedAt)
            assertEquals(0,db.records().reminder(row.id)!!.alerts)
        } finally {runCatching {ReminderScheduler(context).cancelAppointmentAlert(alert.id)};db.close()}
    }
    @Test fun restoredSchedulingGateAndAdminRoleBlockAlertAttempts():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        val now=System.currentTimeMillis();var notified=0
        val store=AppointmentAlertStore(context,db,{now}) {notified++;true}
        val row=Reminder(id=UUID.randomUUID().toString(),title="Fixture",at=now,kind="APPOINTMENT",schedulingEnabled=false)
        val alert=AppointmentAlert("${row.id}:START",row.id,"START",now)
        try {
            db.records().saveReminder(row);db.appointmentAlerts().save(alert)
            store.process(alert.id);assertEquals("PENDING",db.appointmentAlerts().get(alert.id)!!.state)
            db.records().saveReminder(row.copy(schedulingEnabled=true))
            DeviceProfileStore(context).select(DeviceRole.ADMIN)
            store.process(alert.id);store.reconcile();assertEquals(0,notified)
            assertNull(db.appointmentAlerts().get(alert.id)!!.attemptedAt)
            DeviceProfileStore(context).select(DeviceRole.USER)
            store.process(alert.id);assertEquals(1,notified)
            assertEquals("REQUESTED",db.appointmentAlerts().get(alert.id)!!.state)
        } finally {DeviceProfileStore(context).select(DeviceRole.USER);runCatching {ReminderScheduler(context).cancelAppointmentAlert(alert.id)};db.close()}
    }
}

