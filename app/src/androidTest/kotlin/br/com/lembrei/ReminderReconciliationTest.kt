package br.com.lembrei

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.routine.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReminderReconciliationTest {
    @Test fun staleDailyReadCannotReactivateRestoredOrDeletedPlan(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceProfileStore(context).select(DeviceRole.USER)
        val db = Room.inMemoryDatabaseBuilder(context, LembreiDatabase::class.java).build()
        val scheduler = ReminderScheduler(context)
        val beforeRestore = Reminder(id="stale-test", title="Fixture", at=1_000, daily=true)
        try {
            db.records().saveReminder(beforeRestore)
            val stale = db.records().allReminders().single()
            db.records().saveReminder(stale.copy(schedulingEnabled=false))
            ensureNext(db, stale, System.currentTimeMillis(), scheduler)
            assertEquals("Restore must not gain a successor from a stale read", 1, db.records().allReminders().size)
            assertFalse(db.records().allReminders().single().schedulingEnabled)
            db.records().clearReminders()
            ensureNext(db, stale, System.currentTimeMillis(), scheduler)
            assertTrue("Deleted plan must stay deleted", db.records().allReminders().isEmpty())
        } finally {
            db.records().allReminders().forEach { scheduler.cancel(it.id) }
            db.close()
        }
    }
}
