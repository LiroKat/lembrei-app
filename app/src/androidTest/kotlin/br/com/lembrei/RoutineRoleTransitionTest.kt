package br.com.lembrei

import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class RoutineRoleTransitionTest {
    @Test fun returningToUserRoleCannotGenerateEnabledDailyOccurrencesBeforeExplicitReview():Unit=verifyRoleReturn(false)
    @Test fun persistedAdministratorRoleWithUnsuspendedPlansStillRequiresReviewOnUserReturn():Unit=verifyRoleReturn(true)

    private fun verifyRoleReturn(crashBeforeSuspension:Boolean):Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val previousRole=app.profile.flow.first().role
        val previousRows=app.db.records().allReminders()
        val previousPlans=app.db.routinePlans().all()
        val previousReviewIds=app.db.records().allAudit().filter {
            it.entityId=="routine" && it.action=="REVIEWED_RESTORED_ALARMS"
        }.map {it.id}.toSet()
        val id=UUID.randomUUID().toString()
        val now=Instant.now().atZone(ZoneId.of("America/Sao_Paulo"))
        val time=now.toLocalTime().plusHours(6).withSecond(0).withNano(0)
        val start=now.toLocalDate().minusDays(1)
        val at=start.atTime(time).atZone(now.zone).toInstant().toEpochMilli()
        val draft=RoutineDraft("Role fixture $id",at,zone=now.zone.id,daily=true,time=time.toString(),startDate=start.toString())
        val history=Reminder(id="$id-history",title=draft.title,at=at,zone=draft.zone,daily=true,time=draft.time,
            state="REPORTED_TAKEN",confirmedAt=at+60_000,alerts=1,planId=id,configuration=RoutineJson.encode(draft).toString())
        try {
            val initialRole=if(crashBeforeSuspension)DeviceRole.ADMIN else DeviceRole.USER
            app.profile.select(initialRole)
            app.db.withTransaction {
                app.db.records().clearReminders();app.db.routinePlans().clear()
                app.db.routinePlans().save(RoutinePlan(id,1,RoutineJson.encode(draft).toString(),true))
                app.db.records().saveReminder(history)
            }
            val vm=withContext(Dispatchers.Main) {MainViewModel(app)}
            withTimeout(5000) {vm.profile.first {it?.role==initialRole}}
            withContext(Dispatchers.Main) {vm.authenticateAdmin()}
            if(crashBeforeSuspension) {
                assertTrue("Crash fixture must retain the enabled canonical plan",app.db.routinePlans().get(id)!!.schedulingEnabled)
                assertEquals(history,app.db.records().reminder(history.id))
            } else {
                withContext(Dispatchers.Main) {vm.selectRole(DeviceRole.ADMIN)}.join()
                assertEquals(DeviceRole.ADMIN,app.profile.flow.first().role)
                assertFalse(app.db.records().reminder(history.id)!!.schedulingEnabled)
            }
            withContext(Dispatchers.Main) {vm.selectRole(DeviceRole.USER)}.join()
            assertEquals(DeviceRole.USER,app.profile.flow.first().role)
            withContext(Dispatchers.Main) {vm.reconcileRoutineOnEntry()}.join()
            assertTrue("Role return must not bypass explicit alarm review through the canonical daily plan",
                app.db.records().allReminders().none {it.planId==id && !it.retired && it.schedulingEnabled && it.at>System.currentTimeMillis()})
            assertFalse(app.db.routinePlans().get(id)!!.schedulingEnabled)
            assertEquals(history.copy(schedulingEnabled=false),app.db.records().reminder(history.id))
            withContext(Dispatchers.Main) {vm.authenticateAdmin();vm.enableReviewedAlarms()}.join()
            assertTrue(app.db.routinePlans().get(id)!!.schedulingEnabled)
            val active=app.db.records().allReminders().filter {it.planId==id && !it.retired && it.schedulingEnabled && it.at>System.currentTimeMillis()}
            assertEquals("Explicit review should materialize one current daily occurrence",1,active.size)
            assertEquals(draft.time,active.single().time)
            assertEquals(history.state,app.db.records().reminder(history.id)!!.state)
            assertEquals(history.confirmedAt,app.db.records().reminder(history.id)!!.confirmedAt)
        } finally {
            app.db.records().allReminders().filter {it.planId==id}.forEach {ReminderScheduler(app).cancel(it.id)}
            withContext(Dispatchers.IO) {
                val database=app.db.openHelper.writableDatabase
                database.execSQL("DELETE FROM Audit WHERE entityId = ?",arrayOf(id))
                app.db.records().allAudit().filter {
                    it.entityId=="routine" && it.action=="REVIEWED_RESTORED_ALARMS" && it.id !in previousReviewIds
                }.forEach {database.execSQL("DELETE FROM Audit WHERE id = ?",arrayOf(it.id))}
            }
            app.db.withTransaction {
                app.db.records().clearReminders();app.db.routinePlans().clear()
                previousRows.forEach {app.db.records().saveReminder(it)}
                previousPlans.forEach {app.db.routinePlans().save(it)}
            }
            if(previousRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(previousRole)
        }
    }
}
