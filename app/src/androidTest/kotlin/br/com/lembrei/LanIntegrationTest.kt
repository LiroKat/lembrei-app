package br.com.lembrei
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.backup.BackupStore
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.util.UUID
class LanIntegrationTest {
    @Test fun receivesAuthenticatedSnapshotOverRealLoopbackSocket():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"lan-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val origin=DeviceIdentity(source);val target=DeviceIdentity(admin)
        FamilyStore(source).grant("Admin sintético",target.publicCode())
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        db.records().saveReminder(Reminder(id="lan",title="Fixture LAN",at=1000))
        LanSession(source,db).use {session->
            val received=LanSession.fetch(admin,"127.0.0.1",session.port,origin.publicCode())
            val files=BackupStore(admin,db).verify(received.readBytes(),origin.publicCode())
            assertTrue(files.getValue("records.json").toString(Charsets.UTF_8).contains("Fixture LAN"))
            val hash=BackupStore(admin,db).hash(received)
            val delivery=db.backupDeliveries().get(hash)
            assertNotNull("Only an authenticated receipt after durable save may mark received",delivery)
            assertNotNull(delivery!!.receivedAt)
            assertEquals(target.id(),delivery.recipient)
        }
        db.close();root.deleteRecursively()
    }
}
