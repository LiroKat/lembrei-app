package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class HelpIntegrationTest {
    @Test fun authenticatedLanPollingNeedsReceiptAndAcceptanceIsAuthoritative():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"help-lan-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val grant=FamilyStore(source).grant("Fixture",DeviceIdentity(admin).publicCode())
        val identity=DeviceIdentity(source)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val call=HelpStore(source,db).create()
            LanSession(source,db).use {listener->
                val polled=LanSession.pollHelp(admin,"127.0.0.1",listener.port,identity.publicCode()).single()
                assertEquals(call.id,polled.id)
                assertEquals("QUEUED",db.help().call(call.id)!!.state)
                assertEquals("DELIVERED",LanSession.acknowledgeHelp(admin,"127.0.0.1",listener.port,identity.publicCode(),call.id).state)
                val accepted=LanSession.acceptHelp(admin,"127.0.0.1",listener.port,identity.publicCode(),call.id)
                assertEquals("ACCEPTED",accepted.state)
                assertEquals(grant.id,accepted.acceptedBy)
                assertEquals(grant.id,LanSession.acceptHelp(admin,"127.0.0.1",listener.port,identity.publicCode(),call.id).acceptedBy)
                assertEquals("RESOLVED",LanSession.resolveHelp(admin,"127.0.0.1",listener.port,identity.publicCode(),call.id).state)
                FamilyStore(source).revoke(grant.id)
                assertTrue(runCatching {LanSession.pollHelp(admin,"127.0.0.1",listener.port,identity.publicCode())}.isFailure)
            }
        } finally {db.close();root.deleteRecursively()}
    }

    @Test fun escalationSurvivesRestartAndOnlyAnExplicitReceiptMeansDelivered():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"help-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source")
        val admins=(0..2).map {FamilyStore(source).grant("Fixture $it",DeviceIdentity(isolated("admin$it")).publicCode()).id}
        val name="help-${UUID.randomUUID()}.db"
        var db=Room.databaseBuilder(base,LembreiDatabase::class.java,name).build()
        var now=1000L
        try {
            val store=HelpStore(source,db) {now}
            store.configureTimeout(30_000)
            val call=store.create()
            assertEquals(call.id,store.create().id)
            assertEquals("QUEUED",call.state)
            assertEquals(admins[0],call.currentAdmin())
            assertTrue(store.poll(admins[1]).isEmpty())
            assertEquals(call.id,store.poll(admins[0]).single().id)
            assertEquals("QUEUED",db.help().call(call.id)!!.state)
            assertNull(db.help().attempts(call.id).single().receivedAt)
            store.received(call.id,admins[0])
            assertEquals("DELIVERED",db.help().call(call.id)!!.state)
            now=31_000
            db.close();db=Room.databaseBuilder(base,LembreiDatabase::class.java,name).build()
            val restarted=HelpStore(source,db) {now}
            val next=restarted.advance()!!
            assertEquals(1,next.adminIndex)
            assertEquals("QUEUED",next.state)
            assertEquals(admins[1],next.currentAdmin())
            assertEquals("TIMEOUT",db.help().attempts(call.id).first().result)
            assertTrue(runCatching {restarted.accept(call.id,admins[0])}.isFailure)
            FamilyStore(source).revoke(admins[1])
            assertEquals(admins[2],restarted.advance()!!.currentAdmin())
            assertTrue(runCatching {restarted.received(call.id,admins[1])}.isFailure)
            now=121_000
            assertEquals("UNANSWERED",restarted.advance()!!.state)
            assertTrue(db.help().attempts(call.id).drop(1).all {it.receivedAt==null})
        } finally {db.close();base.deleteDatabase(name);root.deleteRecursively()}
    }

    @Test fun concurrentAcceptanceHasOneWinnerAndCancelStopsFutureActions():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"help-cas-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source")
        val admin=FamilyStore(source).grant("Fixture",DeviceIdentity(isolated("admin")).publicCode()).id
        val other=FamilyStore(source).grant("Other fixture",DeviceIdentity(isolated("other")).publicCode()).id
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val store=HelpStore(source,db) {1000}
            val call=store.create()
            val results=listOf(admin,other).map {id->async(Dispatchers.Default) {runCatching {HelpStore(source,db) {1000}.accept(call.id,id)}}}.awaitAll()
            assertEquals(1,results.count {it.isSuccess})
            assertEquals(admin,results.single {it.isSuccess}.getOrThrow().acceptedBy)
            assertEquals(admin,store.accept(call.id,admin).acceptedBy)
            assertEquals(1,db.records().allAudit().count {it.action=="HELP_ACCEPTED"})
            assertEquals("RESOLVED",store.resolve(call.id,admin).state)
            val next=store.create()
            assertEquals("CANCELLED",store.cancel(next.id).state)
            assertTrue(runCatching {store.accept(next.id,admin)}.isFailure)
            assertEquals(2,db.help().allCalls().size)
        } finally {db.close();root.deleteRecursively()}
    }
}
