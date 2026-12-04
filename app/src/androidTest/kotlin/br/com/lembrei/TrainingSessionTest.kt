package br.com.lembrei

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TrainingSessionTest {
    @Test fun reportingAPersonalMemoryAdvancesParticipationWithoutScoringAccuracy():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        try {
            val store=TrainingStore(db) {2000}
            val session=store.start("Pessoal")
            store.advance(session.id,1500)
            store.answer(session.id,true)
            val result=checkNotNull(db.training().session(session.id))
            assertEquals(1,result.round)
            assertEquals(1500L,result.activeMillis)
            assertEquals("A personal account has no objectively correct answer",0,result.correct)
            assertEquals(0,result.errors)
            assertEquals(0,result.streak)
            assertTrue(db.records().allAttempts().isEmpty())
        } finally {db.close()}
    }

    @Test fun pausedSessionSurvivesReopenAndDoesNotCountBackgroundTime():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="training-${UUID.randomUUID()}.db"
        var db=Room.databaseBuilder(context,LembreiDatabase::class.java,name).build()
        try {
            val store=TrainingStore(db) {1000}
            val session=store.start("Cotidiano")
            assertEquals(300_000,session.targetMillis)
            store.advance(session.id,1000)
            store.reveal(session.id)
            store.answer(session.id,false)
            store.pause(session.id)
            db.close()
            db=Room.databaseBuilder(context,LembreiDatabase::class.java,name).build()
            val reopened=TrainingStore(db) {5000}
            repeat(60) {reopened.advance(session.id,1000)}
            val paused=db.training().current()!!
            assertTrue(paused.paused)
            assertEquals(1000,paused.activeMillis)
            assertEquals(1,paused.hints)
            assertEquals(1,paused.errors)
            assertFalse(paused.showing)
            reopened.resume(session.id)
            reopened.advance(session.id,2000)
            reopened.finish(session.id)
            assertNull(db.training().current())
            val ended=db.training().session(session.id)!!
            assertEquals(3000,ended.activeMillis)
            assertEquals(5000L,ended.endedAt)
            assertEquals(1,ended.errors)
            assertEquals(1,db.records().allAttempts().size)
        } finally {db.close();context.deleteDatabase(name)}
    }

    @Test fun attemptsAndDifficultyPersistTogetherAndEndingPreventsMoreAnswers():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        try {
            db.records().saveProgress(Progress("training:Palavras:level",3))
            val store=TrainingStore(db) {2000}
            val session=store.start("Palavras")
            store.answer(session.id,false)
            store.answer(session.id,false)
            store.answer(session.id,false)
            var current=db.training().session(session.id)!!
            assertEquals(2,current.level)
            assertEquals(3,current.errors)
            assertEquals(1,current.round)
            assertEquals(2,db.records().progress("training:Palavras:level")!!.step)
            assertEquals(listOf(0,1,2),db.records().allAttempts().map {it.hints}.sorted())
            store.skip(session.id)
            current=db.training().session(session.id)!!
            assertEquals(3,current.errors)
            assertEquals(2,current.round)
            store.extend(session.id)
            assertEquals(360_000,db.training().session(session.id)!!.targetMillis)
            store.finish(session.id)
            assertTrue(runCatching {store.answer(session.id,true)}.isFailure)
            assertEquals(3,db.records().allAttempts().size)
        } finally {db.close()}
    }
}
