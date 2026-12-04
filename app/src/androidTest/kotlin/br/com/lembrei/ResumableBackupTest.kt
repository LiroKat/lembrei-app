package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.*
import br.com.lembrei.data.*
import br.com.lembrei.domain.SignedPacket
import br.com.lembrei.family.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class ResumableBackupTest {
    @Test fun wrongOffsetOrCorruptedContentNeverAcknowledgesOrReplacesThePreviousCopy():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"chunks-corrupt-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin");val origin=DeviceIdentity(source);val recipient=DeviceIdentity(admin)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            FamilyStore(source).grant("Fixture",recipient.publicCode())
            val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"fixture.pcm")
            audio.writeBytes(kotlin.random.Random(7).nextBytes(70_000))
            db.records().saveMemory(MemoryRecord(title="Fixture",path=audio.name))
            val handler=AuthenticatedPacketHandler(source,db)
            var mode="valid"
            val exchange:suspend (String,ByteArray)->ByteArray={_,request ->
                val response=handler.handle(recipient.id(),request)
                val json=JSONObject(SignedPacket.open(response,origin.keys().public,recipient.keys().private,recipient.id()).toString(Charsets.UTF_8))
                val chunk=json.optJSONObject("backup")
                if(mode!="valid" && chunk?.has("chunk")==true) {
                    if(mode=="offset")chunk.put("offset",chunk.getLong("offset")+1)
                    else {
                        val bytes=android.util.Base64.decode(chunk.getString("chunk"),android.util.Base64.NO_WRAP)
                        bytes[0]=(bytes[0].toInt() xor 1).toByte();chunk.put("chunk",DeviceIdentity.b64(bytes))
                    }
                    SignedPacket.seal(json.toString().toByteArray(),origin.keys().private,recipient.keys().public,recipient.id())
                } else response
            }
            val previous=ResumableBackup(admin,db,origin.publicCode(),exchange).receive()
            val previousBytes=previous.readBytes()
            for(invalid in listOf("offset","content")) {
                mode=invalid
                assertTrue(runCatching {ResumableBackup(admin,db,origin.publicCode(),exchange).receive()}.isFailure)
                assertArrayEquals(previousBytes,previous.readBytes())
                assertEquals(1,db.backupDeliveries().forRecipient(recipient.id()).count {it.receivedAt!=null})
            }
        } finally {db.close();root.deleteRecursively()}
    }
    @Test fun replayedDescribeCannotRotateOutTheSnapshotStillBeingDownloaded():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"chunks-replay-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=DeviceIdentity(isolated("admin"));val origin=DeviceIdentity(source)
        val databaseName="describe-replay-${UUID.randomUUID()}.db"
        var db=Room.databaseBuilder(base,LembreiDatabase::class.java,databaseName).build()
        try {
            FamilyStore(source).grant("Fixture",admin.publicCode())
            val command=JSONObject().put("id",UUID.randomUUID().toString()).put("operation","BACKUP_DESCRIBE").put("expiresAt",System.currentTimeMillis()+120000)
            val packet=SignedPacket.seal(command.toString().toByteArray(),admin.keys().private,origin.keys().public,origin.id())
            val hashes=(0..3).map {index ->
                if(index==1) {db.close();db=Room.databaseBuilder(base,LembreiDatabase::class.java,databaseName).build()}
                val response=AuthenticatedPacketHandler(source,db).handle(admin.id(),packet)
                JSONObject(SignedPacket.open(response,origin.keys().public,admin.keys().private,admin.id()).toString(Charsets.UTF_8)).getJSONObject("backup").getString("hash")
            }
            assertEquals("Replaying a request must return the original immutable snapshot",1,hashes.toSet().size)
            assertEquals(1,db.backupDeliveries().forRecipient(admin.id()).size)
            assertTrue(BackupChunks(source,db).read(admin.id(),hashes.first(),0).isNotEmpty())
        } finally {db.close();base.deleteDatabase(databaseName);root.deleteRecursively()}
    }
    @Test fun interruptionResumesSameSnapshotAndReceiptFollowsFullVerification():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"chunks-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val origin=DeviceIdentity(source);val target=DeviceIdentity(admin)
        val family=FamilyStore(source);family.grant("Fixture",target.publicCode())
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"fixture.pcm")
            audio.writeBytes(kotlin.random.Random(42).nextBytes(150_000))
            db.records().saveMemory(MemoryRecord(title="Fixture",path=audio.name))
            val handler=AuthenticatedPacketHandler(source,db,allowBackup=false)
            var chunks=0;var interrupted=true;val offsets=mutableListOf<Long>()
            val exchange:suspend (String,ByteArray)->ByteArray={_,packet ->
                val request=JSONObject(SignedPacket.open(packet,target.keys().public,origin.keys().private,origin.id()).toString(Charsets.UTF_8))
                if(request.getString("operation")=="BACKUP_CHUNK") {
                    val offset=request.getLong("offset");offsets+=offset;chunks++
                    if(interrupted && chunks==2)error("Synthetic disconnect")
                }
                handler.handle(target.id(),packet)
            }
            assertTrue(runCatching {ResumableBackup(admin,db,origin.publicCode(),exchange).receive()}.isFailure)
            assertEquals("The first request must issue a durable snapshot before the connection interruption",1,db.backupDeliveries().forRecipient(target.id()).size)
            val delivery=db.backupDeliveries().forRecipient(target.id()).single()
            assertNull(delivery.receivedAt)
            interrupted=false;offsets.clear()
            val file=ResumableBackup(admin,db,origin.publicCode(),exchange).receive()
            assertTrue("Resume must not download the first committed chunk again",offsets.first()>0)
            assertEquals(1,db.backupDeliveries().forRecipient(target.id()).size)
            assertNotNull(db.backupDeliveries().get(delivery.hash)!!.receivedAt)
            val files=BackupStore(admin,db).verify(file.readBytes(),origin.publicCode())
            assertArrayEquals(audio.readBytes(),files["audio/fixture.pcm"])
            for(offset in listOf(-1L,1L,delivery.bytes))assertTrue(runCatching {BackupChunks(source,db).read(target.id(),delivery.hash,offset)}.isFailure)
            db.backupDeliveries().save(delivery.copy(path="../private.lmb"))
            assertTrue(runCatching {BackupChunks(source,db).read(target.id(),delivery.hash,0)}.isFailure)
            db.backupDeliveries().save(delivery)
            family.revoke(target.id())
            assertTrue(runCatching {BackupChunks(source,db).read(target.id(),delivery.hash,0)}.isFailure)
        } finally {db.close();root.deleteRecursively()}
    }
    @Test fun threeRecipientCopiesTravelOverRealSocketAndRemainIndependentlyRestorable():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"chunks-lan-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val origin=DeviceIdentity(source)
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"fixture.pcm")
            audio.writeBytes(kotlin.random.Random(4).nextBytes(70_000))
            db.records().saveMemory(MemoryRecord(title="Fixture",path=audio.name))
            LanSession(source,db).use {listener -> repeat(3) {index ->
                val admin=isolated("admin$index");val target=DeviceIdentity(admin)
                FamilyStore(source).grant("Fixture $index",target.publicCode())
                val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
                try {
                    val packet=BackupTransfers.local(admin,targetDb,"127.0.0.1",listener.port,origin.publicCode())
                    val delivery=db.backupDeliveries().forRecipient(target.id()).single()
                    assertNotNull(delivery.receivedAt)
                    BackupStore(admin,targetDb).restore(packet.readBytes(),origin.publicCode(),true)
                    val record=targetDb.records().allMemories().single()
                    assertArrayEquals(audio.readBytes(),File(File(admin.filesDir,"audio"),record.path).readBytes())
                } finally {targetDb.close()}
            }}
        } finally {db.close();root.deleteRecursively()}
    }
}
