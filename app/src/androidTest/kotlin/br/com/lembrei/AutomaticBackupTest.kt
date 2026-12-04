package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.*
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.domain.PacketListener
import br.com.lembrei.domain.SignedPacket
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AutomaticBackupTest {
    @Test fun authorizationChangesDuringAnActiveChunkStopTheOldScheduleBeforeWritingOrAcknowledging():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        for(change in listOf("disable","replace","role")) {
            val root=File(base.cacheDir,"automatic-active-${UUID.randomUUID()}").apply {mkdirs()}
            fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
            val source=isolated("source");val admin=isolated("admin")
            val origin=DeviceIdentity(source);val recipient=DeviceIdentity(admin)
            val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
            val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
            val entered=CountDownLatch(1);val release=CountDownLatch(1)
            val chunks=AtomicInteger();val receipts=AtomicInteger()
            var listener:PacketListener?=null
            try {
                DeviceProfileStore(admin).select(DeviceRole.ADMIN)
                FamilyStore(source).grant("Fixture",recipient.publicCode())
                val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"fixture.pcm")
                audio.writeBytes(kotlin.random.Random(17).nextBytes(90_000))
                db.records().saveMemory(MemoryRecord(title="Fixture",path=audio.name))
                val handler=AuthenticatedPacketHandler(source,db)
                listener=PacketListener("127.0.0.1") {sender,packet ->
                    val command=JSONObject(SignedPacket.open(packet,recipient.keys().public,origin.keys().private,origin.id()).toString(Charsets.UTF_8))
                    val response=handler.handle(sender,packet)
                    when(command.getString("operation")) {
                        "BACKUP_CHUNK" -> if(chunks.incrementAndGet()==1) {entered.countDown();check(release.await(10,TimeUnit.SECONDS))}
                        "BACKUP_RECEIVED" -> receipts.incrementAndGet()
                    }
                    response
                }
                val store=AutomaticBackupStore(admin)
                store.configure(origin.publicCode(),"LAN","127.0.0.1",listener.port)
                val transfer=async(Dispatchers.IO) {AutomaticBackupRunner(admin,targetDb).runOnce()}
                try {
                    assertTrue("Transfer must pause inside an actual socket response",withContext(Dispatchers.IO) {entered.await(10,TimeUnit.SECONDS)})
                    when(change) {
                        "disable" -> store.disable()
                        "replace" -> store.configure(origin.publicCode(),"LAN","127.0.0.1",listener.port)
                        "role" -> DeviceProfileStore(admin).select(DeviceRole.USER)
                    }
                    release.countDown()
                    assertFalse("Old authorization must stop the active transfer: $change",withTimeout(15000) {transfer.await()})
                    assertEquals("No further chunks after $change",1,chunks.get())
                    assertEquals(0,receipts.get())
                    val files=File(admin.filesDir,"received-backups").listFiles().orEmpty()
                    assertFalse(files.any {it.extension=="lmb"})
                    assertTrue("Canceled response must not be appended",files.filter {it.extension=="part"}.all {it.length()==0L})
                    assertNull(store.read()!!.lastVerifiedAt)
                    if(change=="disable")assertEquals("DISABLED",store.read()!!.state)
                    if(change=="replace")assertEquals("PENDING",store.read()!!.state)
                    assertTrue(targetDb.records().allReminders().isEmpty())
                } finally {release.countDown();transfer.cancelAndJoin()}
            } finally {release.countDown();listener?.close();db.close();targetDb.close();DeviceProfileStore(base).select(DeviceRole.USER);root.deleteRecursively()}
        }
    }
    @Test fun invalidConfigurationAndLateResultsCannotReplaceTheAuthorizedSchedule():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"automatic-settings-${UUID.randomUUID()}").apply {mkdirs()}
        val context=object:ContextWrapper(base) {override fun getFilesDir()=root}
        try {
            val code=DeviceIdentity(context).publicCode();val store=AutomaticBackupStore(context)
            val first=store.configure(code,"LAN","127.0.0.1",1234)
            assertTrue(runCatching {store.configure("invalid","LAN","127.0.0.1",1234)}.isFailure)
            assertTrue(runCatching {store.configure(code,"REMOTE",endpoint="http://example.com")}.isFailure)
            assertTrue(runCatching {store.configure(code,"LAN","127.0.0.1",-1)}.isFailure)
            assertEquals(first,store.read())
            val replacement=store.configure(code,"LAN","127.0.0.1",4321)
            assertNull(store.update(first.id,"VERIFIED_LOCAL","a".repeat(64)))
            assertEquals(replacement,store.read())
            assertNull(store.read()!!.lastVerifiedAt)
        } finally {root.deleteRecursively()}
    }
    @Test fun userProfileNeverRunsAnAdministrativeBackupSchedule():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"automatic-role-${UUID.randomUUID()}").apply {mkdirs()}
        val context=object:ContextWrapper(base) {override fun getFilesDir()=root}
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            DeviceProfileStore(context).select(DeviceRole.USER)
            val store=AutomaticBackupStore(context)
            store.configure(DeviceIdentity(context).publicCode(),"LAN","127.0.0.1",1)
            assertTrue(AutomaticBackupRunner(context,db).runOnce())
            assertFalse(store.read()!!.enabled)
            assertEquals("DISABLED",store.read()!!.state)
            assertFalse(File(root,"received-backups").exists())
        } finally {db.close();root.deleteRecursively()}
    }
    @Test fun configuredReceiverDownloadsPrivatelyWithoutRestoringAndKeepsCopyWhenSourceDisconnects():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"automatic-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin");val origin=DeviceIdentity(source);val recipient=DeviceIdentity(admin)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        var listener:LanSession?=null
        try {
            DeviceProfileStore(admin).select(DeviceRole.ADMIN)
            FamilyStore(source).grant("Fixture",recipient.publicCode())
            db.records().saveReminder(Reminder(title="Fixture",at=1000))
            listener=LanSession(source,db)
            val store=AutomaticBackupStore(admin)
            val configured=store.configure(origin.publicCode(),"LAN","127.0.0.1",listener.port)
            assertEquals("PENDING",store.read()!!.state)
            assertTrue(AutomaticBackupRunner(admin,targetDb).runOnce())
            val verified=store.read()!!
            assertEquals(configured.id,verified.id)
            assertEquals("VERIFIED_LOCAL",verified.state)
            assertNotNull(verified.lastVerifiedAt)
            assertTrue("Automatic reception must never replace the live dataset",targetDb.records().allReminders().isEmpty())
            val copy=File(admin.filesDir,"received-backups").listFiles()!!.single {it.extension=="lmb"}
            val bytes=copy.readBytes()
            listener.close();listener=null
            assertFalse(AutomaticBackupRunner(admin,targetDb).runOnce())
            assertEquals("PENDING",store.read()!!.state)
            assertEquals(verified.lastVerifiedAt,store.read()!!.lastVerifiedAt)
            assertArrayEquals(bytes,copy.readBytes())
            store.disable()
            assertFalse(store.read()!!.enabled)
            assertTrue("Disabled schedule is a no-op, not a new transfer",AutomaticBackupRunner(admin,targetDb).runOnce())
            assertArrayEquals(bytes,copy.readBytes())
        } finally {listener?.close();db.close();targetDb.close();DeviceProfileStore(base).select(DeviceRole.USER);root.deleteRecursively()}
    }
}
