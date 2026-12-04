package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.room.withTransaction
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.ReminderScheduler
import br.com.lembrei.routine.RoutineStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

class MedicationConfirmationFlowTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun explicitConfirmationPersistsWithOnePendingNextOccurrenceAfterReopening():Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        val priorRole=app.profile.flow.first().role
        val id=UUID.randomUUID().toString()
        val title="Medicamento fictício $id"
        val local=LocalDateTime.now(ZoneOffset.UTC).plusMinutes(15).withSecond(0).withNano(0)
        val due=local.toInstant(ZoneOffset.UTC).toEpochMilli()
        val nextDue=local.plusDays(1).toInstant(ZoneOffset.UTC).toEpochMilli()
        val draft=RoutineDraft(title=title,at=due,kind="MEDICATION",daily=true,zone="UTC",time=local.toLocalTime().toString())
        fun awaitText(text:String) {compose.waitUntil(8000) {compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
        try {
            app.profile.select(DeviceRole.USER)
            awaitText("O que vamos fazer hoje?")
            RoutineStore(app,app.db).create(draft,id)
            val row=app.db.records().allReminders().single {it.planId==id}
            assertEquals(due,row.at)
            assertEquals("PENDING",row.state)
            compose.onNodeWithText("Minha rotina").performScrollTo().performClick()
            compose.onNode(hasText(title,substring=true) and hasClickAction()).performScrollTo().performClick()
            awaitText("Já tomei")
            assertEquals(listOf(row),app.db.records().allReminders().filter {it.planId==id})
            compose.onNodeWithText("Já tomei").performScrollTo().assertIsEnabled().performClick()
            awaitText("Confirmado por você")
            compose.onNodeWithText("Já tomei").assertIsNotEnabled()
            val afterTap=app.db.records().allReminders().filter {it.planId==id}
            assertEquals(2,afterTap.size)
            val nextAfterTap=afterTap.single {it.id!=row.id}
            assertEquals(nextDue,nextAfterTap.at)
            assertEquals("PENDING",nextAfterTap.state)
            compose.activityRule.scenario.recreate()
            awaitText("Confirmado por você")
            compose.onNodeWithText("Já tomei").assertIsNotEnabled()
            val reopened=Room.databaseBuilder(app,LembreiDatabase::class.java,"lembrei.db").build()
            try {
                val rows=reopened.records().allReminders().filter {it.planId==id}
                assertEquals(afterTap,rows)
                val confirmed=rows.single {it.id==row.id}
                assertEquals("REPORTED_TAKEN",confirmed.state)
                assertNotNull(confirmed.confirmedAt)
                val next=rows.single {it.id!=row.id}
                assertEquals(nextDue,next.at)
                assertEquals("PENDING",next.state)
                assertNull(next.confirmedAt)
                assertEquals(1,reopened.records().allAudit().count {it.entityId==row.id && it.actor=="USER" && it.action=="CONFIRM"})
            } finally {reopened.close()}
        } finally {
            app.db.withTransaction {
                val scheduler=ReminderScheduler(app)
                app.db.records().allReminders().filter {it.planId==id}.forEach {scheduler.cancel(it.id)}
                val db=app.db.openHelper.writableDatabase
                db.execSQL("DELETE FROM Audit WHERE entityId IN (SELECT id FROM Reminder WHERE planId=?)",arrayOf(id))
                db.execSQL("DELETE FROM Reminder WHERE planId=?",arrayOf(id))
                db.execSQL("DELETE FROM RoutinePlan WHERE id=?",arrayOf(id))
                db.execSQL("DELETE FROM Audit WHERE entityId=?",arrayOf(id))
            }
            if(priorRole==null)app.deviceProfile.edit {it.remove(stringPreferencesKey("role"))} else app.profile.select(priorRole)
        }
    }
}
