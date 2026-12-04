package br.com.lembrei.routine

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import br.com.lembrei.*
import br.com.lembrei.data.*
import br.com.lembrei.domain.*
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.time.*

class ReminderScheduler(internal val context: Context) {
    private fun appointmentIntent(id:String)=PendingIntent.getBroadcast(context,0,
        Intent(context,AlarmReceiver::class.java).setData(Uri.parse("lembrei://appointment-alert/${Uri.encode(id)}")).putExtra("appointmentAlertId",id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun cancelAppointmentAlert(id:String) {alarms.cancel(appointmentIntent(id))}
    fun scheduleAppointmentAlert(alert:AppointmentAlert) {
        if(alert.state!="PENDING" || alert.at<=System.currentTimeMillis())return
        try {
            if(precise())alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,alert.at,appointmentIntent(alert.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,alert.at,appointmentIntent(alert.id))
        } catch(_:SecurityException) {alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,alert.at,appointmentIntent(alert.id))}
    }
    private val alarms = context.getSystemService(AlarmManager::class.java)
    fun precise() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    fun notifications() = NotificationManagerCompat.from(context).areNotificationsEnabled()
    internal suspend fun sourceDevice() = DeviceProfileStore(context).flow.first().role == DeviceRole.USER
    private fun intent(id: String) = PendingIntent.getBroadcast(context, 0,
        Intent(context, AlarmReceiver::class.java).setData(Uri.parse("lembrei://reminder/$id")).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun cancel(id: String) { alarms.cancel(intent(id)); NotificationManagerCompat.from(context).cancel(id, 1) }
    fun schedule(reminder: Reminder) {
        if(reminder.retired) {cancel(reminder.id);return}
        if(reminder.kind=="APPOINTMENT" && !reminder.daily) {cancel(reminder.id);return}
        if (!reminder.schedulingEnabled) { cancel(reminder.id); return }
        if (reminder.state == DoseState.REPORTED_TAKEN.name) { cancel(reminder.id); return }
        if (reminder.alerts >= reminder.repeatLimit) { alarms.cancel(intent(reminder.id)); return }
        val at = reminder.snoozeUntil ?: reminder.at
        if (at <= System.currentTimeMillis() || !reminder.toDraft().permits(at)) {cancel(reminder.id);return}
        try {
            if (precise()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(reminder.id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(reminder.id))
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(reminder.id))
        }
    }
    fun notify(reminder: Reminder, appointmentKind: String? = null): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if(reminder.retired)return false
        val draft=reminder.toDraft()
        val channel="routine-${reminder.kind.lowercase()}-${if(draft.sound)1 else 0}-${if(draft.vibrate)1 else 0}"
        manager.createNotificationChannel(NotificationChannel(channel,if(reminder.kind=="MEDICATION")"Medicamentos" else "Compromissos", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(draft.vibrate)
            if(!draft.sound)setSound(null,null)
        })
        if (!notifications()) return false
        if(manager.getNotificationChannel(channel)?.importance==NotificationManager.IMPORTANCE_NONE)return false
        val route=Uri.Builder().scheme("lembrei").authority("reminder").appendPath(reminder.id)
        if(appointmentKind!=null)route.appendPath(appointmentKind)
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).setData(route.build()).putExtra("reminderId", reminder.id)
                .putExtra("appointmentKind",appointmentKind).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title=when(appointmentKind) {
            "PREPARE" -> "Hora de se preparar"
            "LEAVE" -> "Hora de sair"
            "DAY_BEFORE" -> "Compromisso amanhã"
            "START" -> "Horário do compromisso"
            else -> "Você tem um lembrete"
        }
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(title)
            .setContentText("Toque para ver seu lembrete no Lembrei!").setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        return try { manager.notify(reminder.id, appointmentNotificationId(appointmentKind), notification); true } catch (_: SecurityException) { false }
    }
    private fun appointmentNotificationId(kind:String?)=when(kind) {"PREPARE"->2;"LEAVE"->3;"DAY_BEFORE"->4;"START"->5;else->1}
    fun cancelPostedAppointment(alert:AppointmentAlert) {
        NotificationManagerCompat.from(context).cancel(alert.reminderId,appointmentNotificationId(alert.kind))
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val db = (context.applicationContext as LembreiApp).db
                val scheduler = ReminderScheduler(context)
                intent.getStringExtra("appointmentAlertId")?.let {AppointmentAlertStore(context,db).process(it);return@launch}
                val id = intent.getStringExtra("id") ?: return@launch
                var updated: Reminder? = null
                db.withTransaction {
                    if(!scheduler.sourceDevice()) {scheduler.cancel(id);return@withTransaction}
                    val record = db.records().reminder(id) ?: return@withTransaction
                    if(record.kind=="APPOINTMENT" && !record.daily) {scheduler.cancel(id);return@withTransaction}
                    val now = System.currentTimeMillis()
                    val due = record.snoozeUntil ?: record.at
                    if (record.retired || !record.schedulingEnabled || !record.toDraft().permits(now) || due > now || record.state == DoseState.REPORTED_TAKEN.name || record.alerts >= record.repeatLimit) return@withTransaction
                    val attempted = scheduler.notify(record)
                    val state = record.toOccurrence().alerted(record.repeatLimit)
                    updated = record.copy(state=state.state.name, alerts=state.alertCount,
                        snoozeUntil=if (state.alertCount < record.repeatLimit) now + record.repeatMinutes * 60_000L else null,
                        lastNotificationAttempt=if (attempted) now else record.lastNotificationAttempt)
                    db.records().saveReminder(updated!!)
                    db.records().audit(Audit(actor="SYSTEM", action=if(attempted) "NOTIFICATION_REQUESTED" else "NOTIFICATION_UNAVAILABLE", entityId=id))
                    ensureNext(db, record, now, scheduler)
                    updated?.let(scheduler::schedule)
                }
            } finally { pending.finish() }
        }
    }
}

internal suspend fun ensureNext(db: LembreiDatabase, record: Reminder, now: Long, scheduler: ReminderScheduler) {
    db.withTransaction {
        if(!scheduler.sourceDevice()) return@withTransaction
        // A restore may have replaced or suspended the row since the caller read it.
        val current = db.records().reminder(record.id) ?: return@withTransaction
        if(current.retired || !current.daily || !current.schedulingEnabled)return@withTransaction
        val routine=RoutineStore(scheduler.context,db)
        val plan=routine.current(current.planId)
        if(plan!=null) {
            routine.materializeNext(plan,maxOf(now,current.at))
            db.records().allReminders().filter {it.planId==plan.id && !it.retired && it.at>now}.forEach {scheduler.schedule(it)}
            return@withTransaction
        }
        val at = current.toDraft().nextAfter(maxOf(now,current.at)) ?: return@withTransaction
        val id = "${current.planId}@$at"
        val next = db.records().reminder(id) ?: current.copy(id=id, at=at, state="PENDING", confirmedAt=null, alerts=0, snoozeUntil=null, lastNotificationAttempt=null)
        db.records().saveReminder(next)
        scheduler.schedule(next)
    }
}

class ReconcileReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val db = (context.applicationContext as LembreiApp).db
                RoutineStore(context,db).reconcile()
            } finally { pending.finish() }
        }
    }
}
fun Reminder.toOccurrence() = Occurrence(id, at, DoseState.valueOf(state), confirmedAt, alerts, snoozeUntil)
