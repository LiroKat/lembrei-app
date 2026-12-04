package br.com.lembrei

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.routine.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AdminRoleAlarmTest {
    @Test fun switchingToAdminSuspendsFutureAndOverduePlansWithoutDeletingThem():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val prefix="role-${UUID.randomUUID()}"
        val rows=listOf(
            Reminder(id="$prefix-future",title="Future fixture",at=System.currentTimeMillis()+3_600_000),
            Reminder(id="$prefix-past",title="Past fixture",at=1_000,daily=true))
        var model:MainViewModel?=null
        try {
            app.profile.select(DeviceRole.USER)
            rows.forEach {app.db.records().saveReminder(it)}
            instrumentation.runOnMainSync {model=MainViewModel(app);model!!.authenticateAdmin()}
            model!!.profile.first {it?.role==DeviceRole.USER}
            lateinit var switched:Job
            instrumentation.runOnMainSync {switched=model!!.selectRole(DeviceRole.ADMIN)}
            switched.join()
            assertEquals(DeviceRole.ADMIN,app.profile.flow.first().role)
            rows.forEach {row->
                val saved=checkNotNull(app.db.records().reminder(row.id))
                assertFalse("Changing to ADMIN must suspend ${row.id}",saved.schedulingEnabled)
                assertEquals(row.title,saved.title)
            }
        } finally {model?.lockAdmin();clean(app,rows.map {it.id});app.profile.select(DeviceRole.USER)}
    }

    @Test fun staleAlarmCannotMutateAnAdminCache():Unit=runBlocking {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val row=Reminder(id="role-${UUID.randomUUID()}",title="Stale alarm fixture",at=1_000,daily=true)
        try {
            app.profile.select(DeviceRole.ADMIN)
            app.db.records().saveReminder(row)
            deliver(app,Intent(app,AlarmReceiver::class.java).putExtra("id",row.id))
            val saved=checkNotNull(app.db.records().reminder(row.id))
            assertEquals("ADMIN must never consume an occurrence or claim notification",0,saved.alerts)
            assertNull(saved.lastNotificationAttempt)
            assertFalse(app.db.records().allReminders().any {it.planId==row.id && it.id!=row.id})
        } finally {clean(app,listOf(row.id));app.profile.select(DeviceRole.USER)}
    }

    @Test fun bootReconciliationDoesNotCreateSuccessorsInAdminCache():Unit=runBlocking {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val row=Reminder(id="role-${UUID.randomUUID()}",title="Daily cache fixture",at=1_000,daily=true)
        try {
            app.profile.select(DeviceRole.ADMIN)
            app.db.records().saveReminder(row)
            deliver(app,Intent(app,ReconcileReceiver::class.java).setAction("br.com.lembrei.TEST_RECONCILE"))
            assertFalse("ADMIN cache must not generate tomorrow's dose",app.db.records().allReminders().any {it.planId==row.id && it.id!=row.id})
        } finally {clean(app,listOf(row.id));app.profile.select(DeviceRole.USER)}
    }

    private fun deliver(context:Context,intent:Intent) {
        val completed=CountDownLatch(1)
        context.sendOrderedBroadcast(intent,null,object:BroadcastReceiver() {
            override fun onReceive(context:Context,intent:Intent) {completed.countDown()}
        },Handler(Looper.getMainLooper()),Activity.RESULT_OK,null,null)
        assertTrue("Receiver did not finish its asynchronous work",completed.await(15,TimeUnit.SECONDS))
    }

    private suspend fun clean(app:LembreiApp,plans:List<String>) {
        plans.forEach {plan->
            app.db.records().allReminders().filter {it.planId==plan}.forEach {ReminderScheduler(app).cancel(it.id)}
            app.db.openHelper.writableDatabase.execSQL("DELETE FROM Reminder WHERE planId=?",arrayOf(plan))
            app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE entityId=?",arrayOf(plan))
            ReminderScheduler(app).cancel(plan)
        }
    }
}
