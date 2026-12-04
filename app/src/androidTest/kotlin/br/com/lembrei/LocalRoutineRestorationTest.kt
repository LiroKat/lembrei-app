package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.edit
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import android.os.Build
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.*
import br.com.lembrei.ui.LembreiScreen
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

class LocalRoutineRestorationTest {
    @get:Rule val compose=createComposeRule()

    @Test fun disabledPlanWithoutAnActiveOccurrenceStillOffersExplicitAlarmReview():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val previousRole=app.profile.flow.first().role
        val previousRows=app.db.records().allReminders()
        val previousPlans=app.db.routinePlans().all()
        val previousReviewIds=app.db.records().allAudit().filter {
            it.entityId=="routine" && it.action=="REVIEWED_RESTORED_ALARMS"
        }.map {it.id}.toSet()
        val id=UUID.randomUUID().toString()
        val title="Review fixture $id"
        val date=LocalDate.now().plusDays(3)
        val zone=ZoneId.systemDefault()
        val draft=RoutineDraft(title,date.atTime(8,0).atZone(zone).toInstant().toEpochMilli(),
            zone=zone.id,time="08:00",startDate=date.toString())
        lateinit var vm:MainViewModel
        try {
            app.profile.select(DeviceRole.USER)
            app.db.withTransaction {
                app.db.records().clearReminders();app.db.routinePlans().clear()
                app.db.routinePlans().save(RoutinePlan(id,1,RoutineJson.encode(draft).toString(),false))
                app.db.records().saveReminder(Reminder(id="$id-occurrence",title=title,at=draft.at,planId=id,
                    zone=zone.id,time=draft.time,schedulingEnabled=false,configuration=RoutineJson.encode(draft).toString()))
            }
            val changed=draft.copy(at=draft.at+3_600_000,time="09:00")
            RoutineStore(app,app.db).update(id,1,changed)
            assertTrue(app.db.records().reminder("$id-occurrence")!!.retired)
            assertTrue(app.db.records().allReminders().filter {it.planId==id}.all {it.retired})
            assertFalse(app.db.routinePlans().get(id)!!.schedulingEnabled)
            instrumentation.runOnMainSync {vm=MainViewModel(app)}
            compose.setContent {LembreiScreen(vm,null) {callback->vm.authenticateAdmin();callback(true)}}
            compose.waitUntil(5000) {compose.onAllNodesWithText("Quem pode me ajudar?").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Quem pode me ajudar?").performScrollTo().performClick()
            compose.onNodeWithText("Configuração presencial neste aparelho").performScrollTo().performClick()
            compose.onNodeWithText("Concordo").performClick()
            compose.waitUntil(5000) {compose.onAllNodesWithText("Editar rotina: $title").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Revisei a agenda: ativar avisos futuros").assertExists().performScrollTo().performClick()
            compose.waitUntil(8000) {vm.message.value=="Avisos futuros revisados. Os antigos não serão disparados em sequência."}
            assertTrue(app.db.routinePlans().get(id)!!.schedulingEnabled)
            val active=app.db.records().allReminders().filter {it.planId==id && !it.retired}
            assertEquals(listOf(changed.at),active.map {it.at})
            assertTrue(active.all {it.schedulingEnabled})
            assertTrue("Review must not revive the replaced occurrence",app.db.records().reminder("$id-occurrence")!!.retired)
        } finally {
            try {cleanupFixture(app,id,title,previousRole)}
            finally {
                app.db.withTransaction {
                    app.db.records().clearReminders();app.db.routinePlans().clear()
                    previousRows.forEach {app.db.records().saveReminder(it)}
                    previousPlans.forEach {app.db.routinePlans().save(it)}
                }
                withContext(Dispatchers.IO) {
                    app.db.records().allAudit().filter {
                        it.entityId=="routine" && it.action=="REVIEWED_RESTORED_ALARMS" && it.id !in previousReviewIds
                    }.forEach {app.db.openHelper.writableDatabase.execSQL("DELETE FROM Audit WHERE id = ?",arrayOf(it.id))}
                }
            }
        }
    }

    @Test fun restoringAnOpenEditorUpdatesTheSelectedPlanInsteadOfCreatingAnother():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val previousRole=app.profile.flow.first().role
        val id=UUID.randomUUID().toString()
        val title="Restoration fixture $id"
        val revised="$title revised"
        val date=LocalDate.now().plusDays(3)
        val zone=ZoneId.systemDefault()
        val draft=RoutineDraft(title,date.atTime(8,0).atZone(zone).toInstant().toEpochMilli(),
            zone=zone.id,time="08:00",startDate=date.toString())
        lateinit var vm:MainViewModel
        try {
            app.profile.select(DeviceRole.USER)
            app.db.routinePlans().save(RoutinePlan(id,1,RoutineJson.encode(draft).toString(),false))
            instrumentation.runOnMainSync {vm=MainViewModel(app)}
            val restoration=StateRestorationTester(compose)
            restoration.setContent {LembreiScreen(vm,null) {callback->vm.authenticateAdmin();callback(true)}}
            compose.waitUntil(5000) {compose.onAllNodesWithText("Quem pode me ajudar?").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Quem pode me ajudar?").performScrollTo().performClick()
            compose.onNodeWithText("Configuração presencial neste aparelho").performScrollTo().performClick()
            compose.onNodeWithText("Concordo").performClick()
            compose.waitUntil(5000) {compose.onAllNodesWithText("Editar rotina: $title").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Editar rotina: $title").performScrollTo().performClick()
            compose.onNodeWithText("Nome confirmado pela família").performScrollTo().performTextReplacement(revised)
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithText("Revisar rotina").performScrollTo().performClick()
            compose.onNodeWithText("Confirmar configuração").performClick()
            compose.waitUntil(8000) {vm.message.value=="Configuração salva neste aparelho. Os avisos dependem das permissões do Android."}
            val original=checkNotNull(app.db.routinePlans().get(id))
            assertEquals("Restoration must preserve the selected plan identity and base revision",2L,original.revision)
            assertEquals(revised,JSONObject(original.draft).getString("title"))
            assertFalse("Editing a restored, unreviewed plan must preserve its alarm gate",original.schedulingEnabled)
            assertEquals("Restoring the editor must not create a duplicate plan",1,
                app.db.routinePlans().all().count {JSONObject(it.draft).getString("title").startsWith(title)})
        } finally {cleanupFixture(app,id,title,previousRole)}
    }

    private suspend fun cleanupFixture(app:LembreiApp,id:String,title:String,previousRole:DeviceRole?) {
        withContext(Dispatchers.IO) {
            val fixtureIds=app.db.routinePlans().all().filter {
                it.id==id || JSONObject(it.draft).getString("title").startsWith(title)
            }.map {it.id}
            for(planId in fixtureIds) {
                app.db.records().allReminders().filter {it.planId==planId}.forEach {row ->
                    ReminderScheduler(app).cancel(row.id)
                    app.db.appointmentAlerts().forReminder(row.id).forEach {ReminderScheduler(app).cancelAppointmentAlert(it.id)}
                }
                val database=app.db.openHelper.writableDatabase
                database.execSQL("DELETE FROM AppointmentAlert WHERE reminderId IN (SELECT id FROM Reminder WHERE planId = ?)",arrayOf(planId))
                database.execSQL("DELETE FROM Reminder WHERE planId = ?",arrayOf(planId))
                database.execSQL("DELETE FROM Audit WHERE entityId = ?",arrayOf(planId))
                database.execSQL("DELETE FROM RoutinePlan WHERE id = ?",arrayOf(planId))
            }
        }
        if(previousRole==null)app.deviceProfile.edit {it.clear()} else app.profile.select(previousRole)
    }
}
