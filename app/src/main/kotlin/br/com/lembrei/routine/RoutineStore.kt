package br.com.lembrei.routine

import android.content.Context
import br.com.lembrei.data.*
import br.com.lembrei.domain.RoutineDraft
import br.com.lembrei.domain.DoseState
import androidx.room.withTransaction
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.util.UUID

data class RoutineEntry(val id:String,val revision:Long,val draft:RoutineDraft,val schedulingEnabled:Boolean)
class RoutineStore(private val context:Context,private val db:LembreiDatabase) {
    fun observe():Flow<List<RoutineEntry>> = combine(db.routinePlans().observe(),db.records().reminders(),::routineEntries)
    suspend fun create(draft:RoutineDraft,id:String=UUID.randomUUID().toString(),actor:String="LOCAL_AUTHENTICATED"):RoutineEntry {
        db.withTransaction {check(mutate(id,0,draft,true,actor)=="ACK_APPLIED") {"Plano já cadastrado"}}
        reconcile()
        return checkNotNull(current(id))
    }
    suspend fun update(id:String,baseRevision:Long,draft:RoutineDraft,actor:String="LOCAL_AUTHENTICATED"):RoutineEntry {
        db.withTransaction {check(mutate(id,baseRevision,draft,false,actor)=="ACK_APPLIED") {"O plano mudou; atualize antes de editar"}}
        reconcile()
        return checkNotNull(current(id))
    }
    internal suspend fun current(id:String):RoutineEntry?=routineEntries(db.routinePlans().all(),db.records().allReminders()).firstOrNull {it.id==id}
    internal suspend fun mutate(id:String,baseRevision:Long,input:RoutineDraft,create:Boolean,actor:String):String {
        check(ReminderScheduler(context).sourceDevice()) {"Somente o aparelho principal altera os planos"}
        require(id.length in 1..150 && baseRevision>=0 && actor.length in 1..150)
        val draft=input.validated();val old=current(id)
        if(create && (baseRevision!=0L || old!=null))return "CONFLICT"
        if(!create && old==null)return "NOT_FOUND"
        if(!create && old!!.revision!=baseRevision)return "CONFLICT"
        if(old!=null)require(old.draft.kind==draft.kind) {"Crie outro plano para mudar o tipo de lembrete"}
        val now=System.currentTimeMillis()
        if(create)require(draft.nextAfter(now)!=null) {"Escolha um horário futuro dentro das datas"}
        val revision=if(old==null)1 else Math.addExact(old.revision,1)
        val enabled=old?.schedulingEnabled ?: true
        val scheduleChanged=old!=null && old.draft.scheduleKey()!=draft.scheduleKey()
        val rows=db.records().allReminders().filter {it.planId==id}
        for(row in rows) {
            if(row.retired || row.at<=now || row.state==DoseState.REPORTED_TAKEN.name || row.confirmedAt!=null)continue
            val untouched=row.state==DoseState.PENDING.name && row.alerts==0 && row.snoozeUntil==null
            if(scheduleChanged) {
                if(untouched)db.records().saveReminder(row.copy(retired=true))
            } else {
                val snapshot=draft.occurrence(row.id,id,row.at,row.revision+1,row.schedulingEnabled)
                db.records().saveReminder(snapshot.copy(state=row.state,confirmedAt=row.confirmedAt,alerts=row.alerts,
                    snoozeUntil=row.snoozeUntil,lastNotificationAttempt=row.lastNotificationAttempt))
            }
        }
        db.routinePlans().save(RoutinePlan(id,revision,RoutineJson.encode(draft).toString(),enabled))
        materializeNext(RoutineEntry(id,revision,draft,enabled),now)
        reconcileAppointmentConfiguration(id)
        db.records().audit(Audit(actor=actor,action=if(actor=="LOCAL_AUTHENTICATED")
            (if(create)"CREATE_ROUTINE" else "UPDATE_ROUTINE") else (if(create)"REMOTE_CREATE_ROUTINE" else "REMOTE_UPDATE_ROUTINE"),entityId=id))
        return "ACK_APPLIED"
    }
    internal suspend fun materializeNext(entry:RoutineEntry,after:Long) {
        if(!entry.schedulingEnabled)return
        val at=entry.draft.nextAfter(after) ?: return
        val rows=db.records().allReminders().filter {it.planId==entry.id}
        if(rows.any {it.at==at && !it.retired})return
        val id=UUID.nameUUIDFromBytes("${entry.id}:$at:${entry.revision}".toByteArray()).toString()
        db.records().saveReminder(entry.draft.occurrence(id,entry.id,at,entry.revision,entry.schedulingEnabled))
    }
    private suspend fun reconcileAppointmentConfiguration(planId:String) {
        val store=AppointmentAlertStore(context,db)
        db.records().allReminders().filter {it.planId==planId && it.kind=="APPOINTMENT" && !it.retired}.forEach {row ->
            val d=row.toDraft();store.configure(row.id,d.dayBefore,d.prepareMinutes,d.leaveMinutes)
        }
    }
    suspend fun reconcile() {
        val scheduler=ReminderScheduler(context)
        if(!scheduler.sourceDevice()) {
            db.records().allReminders().forEach {scheduler.cancel(it.id)}
            AppointmentAlertStore(context,db).cancelAll();return
        }
        db.withTransaction {
            val entries=routineEntries(db.routinePlans().all(),db.records().allReminders())
            entries.forEach {entry ->
                if(db.routinePlans().get(entry.id)==null)db.routinePlans().save(RoutinePlan(entry.id,entry.revision,RoutineJson.encode(entry.draft).toString(),entry.schedulingEnabled))
                materializeNext(entry,System.currentTimeMillis())
            }
            val enabled=entries.associate {it.id to it.schedulingEnabled}
            db.records().allReminders().forEach {row ->
                if(row.retired || !row.schedulingEnabled || enabled[row.planId]==false)scheduler.cancel(row.id)
                else scheduler.schedule(row)
            }
            AppointmentAlertStore(context,db).reconcile()
        }
    }
    suspend fun reviewRestoredAlarms() {
        db.withTransaction {
            check(ReminderScheduler(context).sourceDevice()) {"O perfil do aparelho mudou; revise novamente"}
            routineEntries(db.routinePlans().all(),db.records().allReminders()).forEach {entry ->
                db.routinePlans().save(RoutinePlan(entry.id,entry.revision,RoutineJson.encode(entry.draft).toString(),true))
            }
            db.records().allReminders().filter {!it.retired}.forEach {db.records().saveReminder(it.copy(schedulingEnabled=true))}
            db.records().audit(Audit(actor="LOCAL_AUTHENTICATED",action="REVIEWED_RESTORED_ALARMS",entityId="routine"))
        }
        reconcile()
    }
}

private fun RoutineDraft.scheduleKey()=listOf(at,kind,zone,daily,time,startDate,endDate)
internal fun routineEntries(plans:List<RoutinePlan>,rows:List<Reminder>):List<RoutineEntry> {
    val current=plans.map {RoutineEntry(it.id,it.revision,RoutineJson.decode(JSONObject(it.draft)),it.schedulingEnabled)}
    val known=current.map {it.id}.toSet()
    return (current+rows.filter {!it.retired && it.planId !in known}.groupBy {it.planId}.map {(id,group) ->
        val latest=group.maxBy {it.at}
        RoutineEntry(id,group.maxOf {it.revision},latest.toDraft(),group.any {it.schedulingEnabled})
    }).sortedBy {it.draft.at}
}
