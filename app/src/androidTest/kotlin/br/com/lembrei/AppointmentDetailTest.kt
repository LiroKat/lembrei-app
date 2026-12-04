package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.RoutineJson
import br.com.lembrei.ui.LembreiScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AppointmentDetailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun preparationAndDepartureNotificationsOpenDistinctActions(): Unit = runBlocking {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val db=androidx.room.Room.inMemoryDatabaseBuilder(app,LembreiDatabase::class.java).build()
        val manager=app.getSystemService(android.app.NotificationManager::class.java)
        val previousRole=app.profile.flow.first().role
        val now=System.currentTimeMillis()
        val row=Reminder(id=UUID.randomUUID().toString(),title="Consulta fictícia",kind="APPOINTMENT",at=now+60000)
        val store=br.com.lembrei.routine.AppointmentAlertStore(app,db,{now})
        val posted=mutableListOf<android.service.notification.StatusBarNotification>()
        try {
            app.profile.select(DeviceRole.USER)
            db.records().saveReminder(row)
            val actions=listOf("PREPARE","LEAVE").map { kind ->
                val alert=AppointmentAlert("${row.id}:$kind",row.id,kind,now)
                db.appointmentAlerts().save(alert)
                store.process(alert.id)
                org.junit.Assert.assertEquals("REQUESTED",db.appointmentAlerts().get(alert.id)?.state)
                val entry=kotlinx.coroutines.withTimeout(5000) {
                    var found:android.service.notification.StatusBarNotification?
                    do {
                        found=manager.activeNotifications.firstOrNull {it.tag?.startsWith(row.id)==true}
                        if(found==null)kotlinx.coroutines.delay(25)
                    } while(found==null)
                    checkNotNull(found)
                }
                posted+=entry
                manager.cancel(entry.tag,entry.id)
                kotlinx.coroutines.withTimeout(5000) {
                    while(manager.activeNotifications.any {it.key==entry.key})kotlinx.coroutines.delay(25)
                }
                checkNotNull(entry.notification.contentIntent)
            }
            org.junit.Assert.assertNotEquals("Preparation and departure must open distinct actions",actions[0],actions[1])
        } finally {
            posted.forEach {manager.cancel(it.tag,it.id)}
            db.close()
            if(previousRole!=null)app.profile.select(previousRole)
            else app.deviceProfile.edit {it.remove(stringPreferencesKey("role"))}
        }
    }

    @Test fun openingAnAppointmentShowsItsRegisteredDestinationAndContact(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as LembreiApp
        val previousRole = app.profile.flow.first().role
        val id = UUID.randomUUID().toString()
        val draft = RoutineDraft("Consulta de teste", System.currentTimeMillis() + 86_400_000L,
            kind = "APPOINTMENT", location = "Consultório fictício", address = "Rua de teste, 123",
            contact = "Recepção de teste")
        try {
            app.profile.select(DeviceRole.USER)
            app.db.records().saveReminder(Reminder(id = id, title = draft.title, at = draft.at, kind = draft.kind,
                schedulingEnabled = false, configuration = RoutineJson.encode(draft).toString()))
            lateinit var vm: MainViewModel
            instrumentation.runOnMainSync { vm = MainViewModel(app) }
            compose.setContent { LembreiScreen(vm, id) { callback -> callback(false) } }
            compose.waitUntil(5_000) { compose.onAllNodesWithText(draft.title).fetchSemanticsNodes().isNotEmpty() }
            for (value in listOf(draft.location, draft.address, draft.contact)) {
                compose.onNodeWithText(value, substring = true).assertExists()
            }
        } finally {
            app.db.openHelper.writableDatabase.execSQL("DELETE FROM Reminder WHERE id = ?", arrayOf(id))
            if (previousRole != null) app.profile.select(previousRole)
            else app.deviceProfile.edit { it.remove(stringPreferencesKey("role")) }
        }
    }
}
