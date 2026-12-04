package br.com.lembrei

import android.os.Build
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class RoutineSnoozeActionTest {
    @Test fun retiredMedicationCannotBeChangedByAStaleSnoozeAction():Unit=rejectedSnooze("MEDICATION",true)
    @Test fun appointmentCannotBeChangedByAMedicationSnoozeAction():Unit=rejectedSnooze("APPOINTMENT",false)

    private fun rejectedSnooze(kind:String,retired:Boolean):Unit=runBlocking {
        assumeTrue(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk"))
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val previousRole=app.profile.flow.first().role
        val id=UUID.randomUUID().toString()
        val now=System.currentTimeMillis()
        val at=if(retired)now-60_000 else now+86_400_000
        val original=Reminder(id=id,title="Fixture",at=at,kind=kind,schedulingEnabled=false,retired=retired,
            state=if(retired)"NOT_YET" else "PENDING",alerts=if(retired)2 else 0,
            snoozeUntil=if(retired)now+60_000 else null,
            configuration=RoutineJson.encode(RoutineDraft("Fixture",at,kind=kind)).toString())
        try {
            app.profile.select(DeviceRole.USER)
            app.db.records().saveReminder(original)
            val vm=withContext(Dispatchers.Main) {MainViewModel(app)}
            withContext(Dispatchers.Main) {vm.snooze(id,30)}.join()
            assertEquals("A stale or incompatible snooze action must preserve the entire occurrence",original,app.db.records().reminder(id))
            assertTrue("Rejected snooze must not fabricate a user action",app.db.records().allAudit().none {it.entityId==id})
        } finally {
            ReminderScheduler(app).cancel(id)
            withContext(Dispatchers.IO) {
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE entityId = ?",arrayOf(id))
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM Reminder WHERE id = ?",arrayOf(id))
            }
            if(previousRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(previousRole)
        }
    }

    @Test fun disabledSnoozeCannotMutateOccurrenceButEnabledChoiceStillWorks():Unit=runBlocking {
        assumeTrue(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk"))
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val previousRole=app.profile.flow.first().role
        val id=UUID.randomUUID().toString()
        val at=System.currentTimeMillis()+86_400_000
        val config=RoutineJson.encode(RoutineDraft("Fixture",at)).put("snooze10",false).put("snooze30",true)
        val original=Reminder(id=id,title="Fixture",at=at,schedulingEnabled=false,configuration=config.toString())
        try {
            app.profile.select(DeviceRole.USER)
            app.db.records().saveReminder(original)
            val vm=withContext(Dispatchers.Main) {MainViewModel(app)}
            withContext(Dispatchers.Main) {vm.snooze(id,10)}.join()
            assertEquals("A disabled choice must not change state, revision or pending snooze",original,app.db.records().reminder(id))
            val before=System.currentTimeMillis()
            withContext(Dispatchers.Main) {vm.snooze(id,30)}.join()
            val changed=checkNotNull(app.db.records().reminder(id))
            assertEquals(original.revision+1,changed.revision)
            assertTrue(checkNotNull(changed.snoozeUntil) in (before+1_800_000)..(System.currentTimeMillis()+1_800_000))
            assertFalse(changed.schedulingEnabled)
        } finally {
            ReminderScheduler(app).cancel(id)
            withContext(Dispatchers.IO) {
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE entityId = ?",arrayOf(id))
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM Reminder WHERE id = ?",arrayOf(id))
            }
            if(previousRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(previousRole)
        }
    }
}
