package br.com.lembrei.data

import androidx.room.*
import br.com.lembrei.domain.TrainingState
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity data class TrainingSession(
    @PrimaryKey val id:String=UUID.randomUUID().toString(),
    val category:String,
    val startedAt:Long,
    val endedAt:Long?=null,
    val activeMillis:Long=0,
    val targetMillis:Long=300_000,
    val round:Int=0,
    val level:Int=1,
    val hints:Int=0,
    val streak:Int=0,
    val correct:Int=0,
    val errors:Int=0,
    val showing:Boolean=true,
    val paused:Boolean=false,
    val attemptMillis:Long=0,
    val policy:Int=1
)

@Dao interface TrainingRecords {
    @Query("SELECT * FROM TrainingSession WHERE endedAt IS NULL ORDER BY startedAt DESC LIMIT 1") fun pending():Flow<TrainingSession?>
    @Query("SELECT * FROM TrainingSession WHERE endedAt IS NULL ORDER BY startedAt DESC LIMIT 1") suspend fun current():TrainingSession?
    @Query("SELECT * FROM TrainingSession WHERE id=:id") suspend fun session(id:String):TrainingSession?
    @Query("SELECT * FROM TrainingSession ORDER BY startedAt DESC") fun history():Flow<List<TrainingSession>>
    @Query("SELECT * FROM TrainingSession ORDER BY startedAt") suspend fun all():List<TrainingSession>
    @Upsert suspend fun save(session:TrainingSession)
    @Query("DELETE FROM TrainingSession") suspend fun clear()
}

class TrainingStore(private val db:LembreiDatabase,private val now:()->Long=System::currentTimeMillis) {
    suspend fun start(category:String):TrainingSession=db.withTransaction {
        require(category in listOf("Cotidiano","Palavras","Atenção","Visual","Pessoal"))
        check(db.training().current()==null) {"Retome ou encerre o treino anterior"}
        val state=TrainingState(level=db.records().progress("training:$category:level")?.step ?: 1,
            streak=db.records().progress("training:$category:streak")?.step ?: 0)
        val session=TrainingSession(category=category,startedAt=now(),level=state.level,streak=state.streak)
        db.training().save(session)
        session
    }
    suspend fun advance(id:String,millis:Long) {
        require(millis>=0)
        db.withTransaction {
            val session=db.training().session(id) ?: return@withTransaction
            if(!session.paused && session.endedAt==null) db.training().save(session.copy(
                activeMillis=Math.addExact(session.activeMillis,millis),attemptMillis=Math.addExact(session.attemptMillis,millis)))
        }
    }
    suspend fun pause(id:String) { db.withTransaction {
        db.training().session(id)?.takeIf {it.endedAt==null}?.let {db.training().save(it.copy(paused=true))}
    } }
    suspend fun resume(id:String) { update(id) {it.copy(paused=false)} }
    suspend fun finish(id:String) { update(id) {it.copy(paused=true,endedAt=now().coerceAtLeast(it.startedAt))} }
    suspend fun reveal(id:String) { update(id) {check(!it.paused);it.copy(showing=false,attemptMillis=0)} }
    suspend fun skip(id:String) { update(id) {check(!it.paused);it.copy(round=Math.addExact(it.round,1),showing=true,hints=0,attemptMillis=0)} }
    suspend fun extend(id:String) { update(id) {it.copy(targetMillis=(it.targetMillis+60_000).coerceAtMost(900_000))} }
    suspend fun answer(id:String,correct:Boolean) { db.withTransaction {
        val session=checkNotNull(db.training().session(id))
        check(session.endedAt==null && !session.paused)
        if(session.category=="Pessoal") {
            db.training().save(session.copy(round=Math.addExact(session.round,1),showing=true,attemptMillis=0))
            return@withTransaction
        }
        val state=TrainingState(session.level,session.hints,session.streak).answer(correct)
        db.records().addAttempt(Attempt(category=session.category,level=session.level,correct=correct,hints=session.hints,
            durationMs=session.attemptMillis,at=now(),policy=session.policy,sessionId=id,
            exerciseId="${session.category}:${session.round}:v1"))
        db.records().saveProgress(Progress("training:${session.category}:level",state.level))
        db.records().saveProgress(Progress("training:${session.category}:hints",state.hints))
        db.records().saveProgress(Progress("training:${session.category}:streak",state.streak))
        val nextItem=correct || state.hints==0
        db.training().save(session.copy(level=state.level,hints=state.hints,streak=state.streak,
            correct=session.correct+if(correct)1 else 0,errors=session.errors+if(correct)0 else 1,
            round=session.round+if(nextItem)1 else 0,showing=if(nextItem)true else session.showing,attemptMillis=0))
    } }
    private suspend fun update(id:String,change:(TrainingSession)->TrainingSession) { db.withTransaction {
        val session=checkNotNull(db.training().session(id))
        check(session.endedAt==null)
        db.training().save(change(session))
    } }
}
