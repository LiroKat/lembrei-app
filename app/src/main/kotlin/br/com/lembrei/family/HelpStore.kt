package br.com.lembrei.family

import android.content.Context
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.data.Audit
import androidx.room.withTransaction
import kotlinx.coroutines.*
import java.util.UUID

class HelpStore(private val context:Context,private val db:LembreiDatabase,private val now:()->Long=System::currentTimeMillis) {
    private val records=db.help()
    private val grants=FamilyStore(context)
    private suspend fun <T> transaction(block:suspend (List<String>)->T):T=withContext(Dispatchers.IO) {
        synchronized(FamilyStore.lock) {
            val active=grants.all().filter {it.revokedAt==null}.map {it.id}
            runBlocking {db.withTransaction {block(active)}}
        }
    }
    private fun authorize(adminId:String,active:List<String>) {check(adminId in active) {"Acesso revogado ou desconhecido"}}
    suspend fun configureTimeout(milliseconds:Long) {
        require(milliseconds in 30_000..900_000)
        db.withTransaction {
            records.save(HelpSettings(timeoutMs=milliseconds,revision=Math.addExact(records.settings()?.revision ?: 1,1)))
        }
    }
    suspend fun create():HelpCall=transaction {admins->
        advanceInside(admins)?.let {if(it.state in setOf("QUEUED","DELIVERED","ACCEPTED"))return@transaction it}
        check(admins.isNotEmpty()) {"Ainda não há familiares conectados"}
        val at=now();val timeout=records.settings()?.timeoutMs ?: 120_000
        val call=HelpCall(UUID.randomUUID().toString(),at,admins.joinToString(","),timeout,deadlineAt=Math.addExact(at,timeout))
        records.save(call);startAttempt(call,at)
        audit("USER","HELP_CREATED",call.id)
        call
    }
    suspend fun advance():HelpCall?=transaction {advanceInside(it)}
    private suspend fun advanceInside(active:List<String>):HelpCall? {
        var call=records.active() ?: return null
        if(call.state=="ACCEPTED") {
            return if(call.acceptedBy !in active) finish(call,"CANCELLED","SYSTEM") else call
        }
        val at=now()
        while(call.currentAdmin() !in active || at>=call.deadlineAt) {
            val timedOut=at>=call.deadlineAt
            finishAttempt(call,if(call.currentAdmin() !in active)"REVOKED" else "TIMEOUT",at)
            if(call.adminIndex+1>=call.admins.split(',').size) {
                call=call.copy(state="UNANSWERED",closedAt=at)
                records.save(call);audit("SYSTEM","HELP_UNANSWERED",call.id)
                return call
            }
            val start=if(timedOut)call.deadlineAt else at
            call=call.copy(adminIndex=call.adminIndex+1,deadlineAt=Math.addExact(start,call.timeoutMs),state="QUEUED")
            records.save(call);startAttempt(call,start);audit("SYSTEM","HELP_ESCALATED",call.id)
        }
        return call
    }
    suspend fun poll(adminId:String):List<HelpCall> = transaction {active->
        authorize(adminId,active);advanceInside(active)
        records.allCalls().filter {it.currentAdmin()==adminId || it.state !in setOf("QUEUED","DELIVERED")}.take(20)
    }
    suspend fun received(id:String,adminId:String):HelpCall=transaction {active->
        authorize(adminId,active);advanceInside(active)
        val call=checkNotNull(records.call(id))
        check(call.currentAdmin()==adminId && call.state in setOf("QUEUED","DELIVERED","ACCEPTED"))
        if(call.state!="QUEUED")return@transaction call
        val at=now();val attempt=records.attempts(id).single {it.attemptIndex==call.adminIndex}
        records.save(attempt.copy(receivedAt=at,result="DELIVERED"))
        val updated=call.copy(state="DELIVERED");records.save(updated);audit(adminId,"HELP_RECEIVED",id)
        updated
    }
    suspend fun accept(id:String,adminId:String):HelpCall=transaction {active->
        authorize(adminId,active);advanceInside(active)
        val call=checkNotNull(records.call(id))
        if(call.state=="ACCEPTED" && call.acceptedBy==adminId)return@transaction call
        check(call.currentAdmin()==adminId && call.state in setOf("QUEUED","DELIVERED")) {"Pedido já atendido ou encerrado"}
        val at=now();val attempt=records.attempts(id).single {it.attemptIndex==call.adminIndex}
        records.save(attempt.copy(receivedAt=attempt.receivedAt ?: at,finishedAt=at,result="ACCEPTED"))
        val accepted=call.copy(state="ACCEPTED",acceptedBy=adminId)
        records.save(accepted);audit(adminId,"HELP_ACCEPTED",id)
        accepted
    }
    suspend fun cancel(id:String):HelpCall=transaction {
        val call=checkNotNull(records.call(id))
        if(call.state !in setOf("QUEUED","DELIVERED","ACCEPTED"))return@transaction call
        finish(call,"CANCELLED","USER")
    }
    suspend fun resolve(id:String,adminId:String):HelpCall=transaction {active->
        authorize(adminId,active)
        val call=checkNotNull(records.call(id))
        check(call.acceptedBy==adminId && call.state in setOf("ACCEPTED","RESOLVED"))
        if(call.state=="RESOLVED")call else finish(call,"RESOLVED",adminId)
    }
    private suspend fun finish(call:HelpCall,state:String,actor:String):HelpCall {
        val at=now();finishAttempt(call,state,at)
        val finished=call.copy(state=state,closedAt=at)
        records.save(finished);audit(actor,"HELP_$state",call.id)
        return finished
    }
    private suspend fun startAttempt(call:HelpCall,at:Long) {
        records.save(HelpAttempt("${call.id}:${call.adminIndex}",call.id,checkNotNull(call.currentAdmin()),call.adminIndex,at,call.deadlineAt))
    }
    private suspend fun finishAttempt(call:HelpCall,result:String,at:Long) {
        val attempt=records.attempts(call.id).single {it.attemptIndex==call.adminIndex}
        records.save(attempt.copy(finishedAt=at,result=result))
    }
    private suspend fun audit(actor:String,action:String,id:String) {db.records().audit(Audit(actor=actor,action=action,entityId=id,at=now()))}
}
