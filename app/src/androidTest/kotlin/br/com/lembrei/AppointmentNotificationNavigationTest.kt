package br.com.lembrei

import android.app.NotificationManager
import android.app.PendingIntent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.withTransaction
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.routine.ReminderScheduler
import br.com.lembrei.routine.AppointmentAlertStore
import br.com.lembrei.routine.RoutineJson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AppointmentNotificationNavigationTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun postedActionsResumeOwnPreparationAndShowDepartureOnTheRunningActivity():Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        val manager=app.getSystemService(NotificationManager::class.java)
        val previous=app.profile.flow.first().role
        val id=UUID.randomUUID().toString()
        val key="prepare:$id"
        val draft=RoutineDraft("Consulta fictícia $id",System.currentTimeMillis()+86_400_000L,
            kind="APPOINTMENT",steps="Separar documentos\nPegar a bolsa\nPegar as chaves",
            address="Rua de teste 47",prepareMinutes=45,leaveMinutes=30)
        val row=Reminder(id=id,title=draft.title,at=draft.at,kind=draft.kind,steps=draft.steps,
            configuration=RoutineJson.encode(draft).toString())
        val store=AppointmentAlertStore(app,app.db,{row.at})
        fun awaitText(text:String) {compose.waitUntil(8000) {compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
        fun back() {compose.runOnUiThread {compose.activity.onBackPressedDispatcher.onBackPressed()}}
        suspend fun notification(kind:String,title:String):PendingIntent {
            val alert=app.db.appointmentAlerts().forReminder(id).single {it.kind==kind}
            store.process(alert.id)
            assertEquals("REQUESTED",app.db.appointmentAlerts().get(alert.id)?.state)
            return withTimeout(5000) {
                var result:PendingIntent?=null
                while(result==null) {
                    result=manager.activeNotifications.firstOrNull {it.tag==id &&
                        it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString()==title
                    }?.notification?.contentIntent
                    if(result==null)delay(25)
                }
                checkNotNull(result)
            }
        }
        try {
            app.profile.select(DeviceRole.USER)
            app.db.records().saveReminder(row)
            store.configure(id,prepareMinutes=draft.prepareMinutes,leaveMinutes=draft.leaveMinutes)
            app.db.records().saveProgress(Progress(key,1))
            awaitText("O que vamos fazer hoje?")
            val prepare=notification("PREPARE","Hora de se preparar")
            val leave=notification("LEAVE","Hora de sair")
            prepare.send()
            awaitText("Etapa 2 de 3: Pegar a bolsa")
            back()
            awaitText("Começar a me preparar")
            compose.onNodeWithText("Começar a me preparar").performScrollTo().performClick()
            awaitText("Etapa 2 de 3: Pegar a bolsa")
            compose.onNodeWithText("Já fiz, continuar").performScrollTo().performClick()
            awaitText("Etapa 3 de 3: Pegar as chaves")
            compose.activityRule.scenario.recreate()
            awaitText("Etapa 3 de 3: Pegar as chaves")
            compose.onNodeWithText("Início").assertIsDisplayed().performClick()
            awaitText("O que vamos fazer hoje?")
            leave.send()
            awaitText("Hora de sair")
            compose.onNodeWithText("Endereço: ${draft.address}").performScrollTo().assertIsDisplayed()
            back()
            awaitText(draft.title)
            compose.onNodeWithText("Hora de sair").assertDoesNotExist()
            compose.onNodeWithText("Voltar").performScrollTo().performClick()
            awaitText("Minha rotina")
        } finally {
            manager.activeNotifications.filter {it.tag==id}.forEach {manager.cancel(it.tag,it.id)}
            app.db.withTransaction {
                val scheduler=ReminderScheduler(app)
                app.db.appointmentAlerts().forReminder(id).forEach {scheduler.cancelAppointmentAlert(it.id)}
                scheduler.cancel(id)
                val db=app.db.openHelper.writableDatabase
                db.execSQL("DELETE FROM AppointmentAlert WHERE reminderId=?",arrayOf(id))
                db.execSQL("DELETE FROM Progress WHERE id=?",arrayOf(key))
                db.execSQL("DELETE FROM Reminder WHERE planId=?",arrayOf(id))
                db.execSQL("DELETE FROM RoutinePlan WHERE id=?",arrayOf(id))
                db.execSQL("DELETE FROM Audit WHERE entityId IN (?,?,?)",arrayOf(id,"$id:PREPARE","$id:LEAVE"))
            }
            if(previous==null)app.deviceProfile.edit {it.remove(stringPreferencesKey("role"))} else app.profile.select(previous)
        }
    }
}
