package br.com.lembrei

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.Reminder
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.ReminderScheduler
import br.com.lembrei.routine.RoutineJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class LastReminderNotificationTest {
    @Test fun repeatLimitCancelsOnlyFutureAlarmAndExplicitCancelStillRemovesNotification():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val scheduler=ReminderScheduler(context)
        val manager=context.getSystemService(NotificationManager::class.java)
        check(scheduler.notifications()) {"The isolated engineering emulator must authorize notifications normally"}
        val id="engineering-last-alert-${UUID.randomUUID()}"
        val draft=RoutineDraft(title="Aviso sintético",at=System.currentTimeMillis()+3_600_000,
            repeatLimit=1,sound=false,vibrate=false)
        val row=Reminder(id=id,title=draft.title,at=draft.at,repeatLimit=1,configuration=RoutineJson.encode(draft).toString())
        val sentinel=row.copy(id="$id-marker",planId="$id-marker")
        val secondSentinel=row.copy(id="$id-marker2",planId="$id-marker2")
        suspend fun awaitPosted(tag:String) {withTimeout(5000) {while(manager.activeNotifications.none {it.tag==tag && it.id==1})delay(20)}}
        try {
            scheduler.schedule(row)
            assertTrue(scheduler.notify(row))
            awaitPosted(id)
            scheduler.schedule(row.copy(alerts=1,state="NO_RESPONSE"))
            // A later notification on the system queue establishes that the preceding cancellation was processed.
            assertTrue(scheduler.notify(sentinel));awaitPosted(sentinel.id)
            assertTrue("Reaching the repeat limit must leave the last reminder visible",manager.activeNotifications.any {it.tag==id && it.id==1})
            scheduler.cancel(id)
            assertTrue(scheduler.notify(secondSentinel));awaitPosted(secondSentinel.id)
            assertFalse("Explicit cancellation must still remove the visible notification",manager.activeNotifications.any {it.tag==id && it.id==1})
        } finally {listOf(row,sentinel,secondSentinel).forEach {scheduler.cancel(it.id)}}
    }
}
