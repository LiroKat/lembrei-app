package br.com.lembrei.routine

import android.content.Context
import br.com.lembrei.data.*
import br.com.lembrei.domain.*
import androidx.room.withTransaction
import java.time.ZoneId

class AppointmentAlertStore(private val context:Context,private val db:LembreiDatabase,
    private val now:()->Long=System::currentTimeMillis,
    private val notify:((Reminder)->Boolean)?=null) {
    private val scheduler=ReminderScheduler(context)
    suspend fun configure(reminderId:String,dayBefore:Boolean=false,prepareMinutes:Int?=null,leaveMinutes:Int?=null) {
        db.withTransaction {
            check(scheduler.sourceDevice())
            val row=checkNotNull(db.records().reminder(reminderId))
            require(row.kind=="APPOINTMENT" && !row.daily)
            val times=appointmentAlertTimes(row.at,ZoneId.of(row.zone),dayBefore,prepareMinutes,leaveMinutes)
            val existing=db.appointmentAlerts().forReminder(reminderId)
            existing.filter {it.state=="PENDING" && times[it.kind]!=it.at}.forEach {db.appointmentAlerts().save(it.copy(state="CANCELLED"))}
            times.forEach {(kind,at)->
                if(existing.none {it.kind==kind && it.at==at && it.state!="CANCELLED"}) {
                    val id=if(existing.none {it.id=="$reminderId:$kind"})"$reminderId:$kind" else
                        java.util.UUID.nameUUIDFromBytes("$reminderId:$kind:$at:${row.revision}".toByteArray()).toString()
                    db.appointmentAlerts().save(AppointmentAlert(id,reminderId,kind,at))
                }
            }
            val draft=row.toDraft().copy(dayBefore=dayBefore,prepareMinutes=prepareMinutes,leaveMinutes=leaveMinutes)
            db.records().saveReminder(row.copy(configuration=RoutineJson.encode(draft).toString()))
        }
    }
    suspend fun reconcile() {
        db.withTransaction {
            if(!scheduler.sourceDevice()) {cancelAll();return@withTransaction}
            db.records().allReminders().filter {it.kind=="APPOINTMENT" && !it.daily && !it.retired}.forEach {row->
                scheduler.cancel(row.id)
                if(db.appointmentAlerts().forReminder(row.id).isEmpty()) {
                    val draft=row.toDraft();configure(row.id,draft.dayBefore,draft.prepareMinutes,draft.leaveMinutes)
                }
            }
            for(alert in db.appointmentAlerts().all()) {
                val row=db.records().reminder(alert.reminderId)
                if(row==null || row.retired || !row.schedulingEnabled || row.kind!="APPOINTMENT" || alert.state!="PENDING") {
                    if(row==null || row.retired || !row.schedulingEnabled || row.kind!="APPOINTMENT")scheduler.cancelPostedAppointment(alert)
                    scheduler.cancelAppointmentAlert(alert.id);continue
                }
                if(alert.at<=now()) {
                    db.appointmentAlerts().save(alert.copy(state="MISSED"));scheduler.cancelAppointmentAlert(alert.id)
                } else scheduler.scheduleAppointmentAlert(alert)
            }
        }
    }
    suspend fun process(id:String) {
        db.withTransaction {
            val alert=db.appointmentAlerts().get(id) ?: return@withTransaction
            if(!scheduler.sourceDevice()) {scheduler.cancelAppointmentAlert(id);return@withTransaction}
            val row=db.records().reminder(alert.reminderId) ?: return@withTransaction
            if(row.retired || !row.schedulingEnabled || row.kind!="APPOINTMENT" || alert.state!="PENDING" || alert.at>now())return@withTransaction
            val at=now()
            val requested=notify?.invoke(row) ?: scheduler.notify(row,alert.kind)
            db.appointmentAlerts().save(alert.copy(state=if(requested)"REQUESTED" else "UNAVAILABLE",attemptedAt=at,
                notificationRequestedAt=if(requested)at else null))
            db.records().audit(Audit(actor="SYSTEM",action=if(requested)"APPOINTMENT_NOTIFICATION_REQUESTED" else "APPOINTMENT_NOTIFICATION_UNAVAILABLE",entityId=alert.id,at=at))
            scheduler.cancelAppointmentAlert(id)
        }
    }
    suspend fun cancelAll() {db.appointmentAlerts().all().forEach {scheduler.cancelAppointmentAlert(it.id);scheduler.cancelPostedAppointment(it)}}
}
