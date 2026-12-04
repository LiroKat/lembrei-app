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

class BackupIntegrationTest {
    @Test fun portablePreferencesAndPhotoLabelRestoreTogether(): Unit = runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"portable-restore-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val destination=isolated("destination")
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val settings=PortablePreferences(voice=true,images=false,largeText=true)
            sourceDb.records().savePreferences(settings)
            sourceDb.training().save(TrainingSession(id="session",category="Palavras",startedAt=1000,activeMillis=2000,correct=1,paused=false))
            sourceDb.help().save(HelpCall(id="help",createdAt=1000,admins="fixture",timeoutMs=120000,deadlineAt=121000))
            sourceDb.help().save(HelpAttempt(id="help:0",requestId="help",adminId="fixture",attemptIndex=0,startedAt=1000,deadlineAt=121000))
            sourceDb.help().save(HelpSettings(timeoutMs=60000))
            sourceDb.records().saveReminder(Reminder(id="appointment",title="Compromisso fictício",kind="APPOINTMENT",at=500000))
            sourceDb.appointmentAlerts().save(AppointmentAlert(id="appointment:START",reminderId="appointment",kind="START",at=500000))
            val photo=File(source.filesDir,"personal-fixture.jpg").apply {writeBytes(byteArrayOf(1,2,3))}
            sourceDb.records().savePhoto(PersonalPhoto(path=photo.name,label="Família na praça"))
            targetDb.records().savePreferences(PortablePreferences())
            sourceDb.sync().save(SourceDataset(epoch="source-epoch"))
            targetDb.sync().save(SourceDataset(epoch="old-destination-epoch"))
            val grant=FamilyStore(source).grant("Fixture",DeviceIdentity(destination).publicCode())
            val packet=BackupStore(source,sourceDb).createFor(grant).readBytes()
            BackupStore(destination,targetDb).restore(packet,DeviceIdentity(source).publicCode(),true)
            assertEquals(settings,targetDb.records().currentPreferences())
            assertEquals("Família na praça",targetDb.records().currentPhoto()!!.label)
            val restored=targetDb.training().session("session")!!
            assertEquals(2000L,restored.activeMillis)
            assertEquals(1,restored.correct)
            assertTrue("Restored sessions require a conscious resume",restored.paused)
            assertEquals("CANCELLED",targetDb.help().call("help")!!.state)
            assertEquals("RESTORED_CANCELLED",targetDb.help().attempts("help").single().result)
            assertEquals(60000L,targetDb.help().settings()!!.timeoutMs)
            assertEquals(500000L,targetDb.appointmentAlerts().get("appointment:START")!!.at)
            assertFalse(targetDb.records().reminder("appointment")!!.schedulingEnabled)
            assertNotEquals("Restore must invalidate commands for the previous destination dataset","old-destination-epoch",targetDb.sync().sourceDataset()!!.epoch)
            assertEquals("source-epoch",targetDb.sync().cacheSource()!!.epoch)
            assertEquals(DeviceIdentity(source).publicCode(),targetDb.sync().cacheSource()!!.sourceCode)
            assertArrayEquals(photo.readBytes(),File(destination.filesDir,targetDb.records().currentPhoto()!!.path).readBytes())
        } finally {sourceDb.close();targetDb.close();root.deleteRecursively()}
    }

    @Test fun invalidAdaptiveStateIsRejectedBeforeReplacingAnyData(): Unit = runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"invalid-training-restore-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val destination=isolated("destination")
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val origin=DeviceIdentity(source);val recipient=DeviceIdentity(destination)
            val archive=BackupStore(source,sourceDb).snapshot()
            val files=br.com.lembrei.domain.SnapshotArchive.unpack(archive)
            targetDb.records().saveReminder(Reminder(id="old",title="Preservado",at=1000))
            for(poisonMode in 0..2) {
                val json=org.json.JSONObject(files.getValue("records.json").toString(Charsets.UTF_8))
                if(poisonMode!=1) {
                    val session=org.json.JSONObject()
                    .put("id","bad").put("category","Palavras").put("startedAt",1).put("endedAt",org.json.JSONObject.NULL)
                    .put("activeMillis",0).put("targetMillis",300000).put("round",0).put("level",1).put("hints",0)
                    .put("streak",3).put("correct",0).put("errors",0).put("showing",true).put("attemptMillis",0).put("policy",1)
                    val sessions=org.json.JSONArray().put(session)
                    if(poisonMode==2) {
                        session.put("streak",0).put("activeMillis",Long.MAX_VALUE).put("endedAt",2)
                        sessions.put(org.json.JSONObject(session.toString()).put("id","bad-second"))
                    }
                    json.put("sessions",sessions)
                }
                else json.put("progress",org.json.JSONArray().put(org.json.JSONObject().put("id","training:Palavras:level").put("step",0)))
                val altered=br.com.lembrei.domain.SnapshotArchive.pack(files+ ("records.json" to json.toString().toByteArray()))
                val packet=br.com.lembrei.domain.SignedPacket.seal(altered,origin.keys().private,recipient.keys().public,recipient.id())
                assertTrue("Invalid adaptive state must be refused before commit",runCatching {BackupStore(destination,targetDb).restore(packet,origin.publicCode(),true)}.isFailure)
                assertEquals("Preservado",targetDb.records().reminder("old")!!.title)
            }
        } finally {sourceDb.close();targetDb.close();root.deleteRecursively()}
    }

    @Test fun photoWriteFailureNeverMixesRestoredRecordsWithOldPhoto(): Unit = runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"photo-restore-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source"); val destination=isolated("destination")
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            sourceDb.records().saveReminder(Reminder(id="new",title="New dataset",at=1000))
            targetDb.records().saveReminder(Reminder(id="old",title="Old dataset",at=1000))
            File(source.filesDir,"training-personal.jpg").writeBytes(byteArrayOf(1,2,3))
            File(destination.filesDir,"training-personal.jpg").writeBytes(byteArrayOf(4,5,6))
            // Block AtomicFile's replacement path without damaging the previous valid photo.
            File(destination.filesDir,"training-personal.jpg.new").apply {mkdirs();resolve("blocker").writeText("fixture")}
            val sourceIdentity=DeviceIdentity(source)
            val grant=FamilyStore(source).grant("Fixture",DeviceIdentity(destination).publicCode())
            val packet=BackupStore(source,sourceDb).createFor(grant).readBytes()
            val store=BackupStore(destination,targetDb)
            val restored=runCatching {store.restore(packet,sourceIdentity.publicCode(),true)}.isSuccess
            if(restored) {
                assertEquals("New dataset",targetDb.records().allReminders().single().title)
                assertArrayEquals(byteArrayOf(1,2,3),br.com.lembrei.domain.SnapshotArchive.unpack(store.snapshot())["personal.jpg"])
            } else {
                assertEquals("A failed photo replacement must preserve the old dataset", "Old dataset",targetDb.records().allReminders().single().title)
                assertArrayEquals(byteArrayOf(4,5,6),File(destination.filesDir,"training-personal.jpg").readBytes())
            }
        } finally {sourceDb.close();targetDb.close();root.deleteRecursively()}
    }

    @Test fun threeIndependentBackupsRestoreAndTamperPreservesData():Unit = runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val testRoot=File(base.cacheDir,"backup-test-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(testRoot,name).apply {mkdirs()}}
        val source=isolated("source")
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val sourceIdentity=DeviceIdentity(source)
        db.records().saveReminder(Reminder(id="synthetic",title="Fixture",at=9999))
        db.records().saveProgress(Progress("guide",2))
        db.records().addAttempt(Attempt(category="Atenção",level=1,correct=true,hints=0,durationMs=100))
        val audio=File(File(source.filesDir,"audio").apply {mkdirs()},"fixture.pcm").apply {writeBytes(byteArrayOf(1,2,3,4))}
        db.records().saveMemory(MemoryRecord(id="memory",title="Fixture de áudio",path=audio.name))
        val backups=BackupStore(source,db)
        repeat(3) {i->
            val admin=isolated("admin$i");val adminIdentity=DeviceIdentity(admin)
            val grant=FamilyStore(source).grant("Familiar sintético $i",adminIdentity.publicCode())
            val packet=backups.createFor(grant).readBytes()
            val target=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
            val restore=BackupStore(admin,target)
            restore.restore(packet,sourceIdentity.publicCode(),true)
            assertEquals("Fixture",target.records().reminder("synthetic")!!.title)
            assertFalse("Restore must persist disabled scheduling across reboot",target.records().reminder("synthetic")!!.schedulingEnabled)
            assertEquals(2,target.records().progress("guide")!!.step)
            assertEquals(1,target.records().allAttempts().size)
            val memory=target.records().allMemories().single()
            assertArrayEquals(audio.readBytes(),File(File(admin.filesDir,"audio"),memory.path).readBytes())
            packet[packet.lastIndex]=(packet.last().toInt() xor 1).toByte()
            var rejected=false
            try {restore.restore(packet,sourceIdentity.publicCode(),true)} catch(_:Exception) {rejected=true}
            assertTrue(rejected)
            assertEquals("Fixture",target.records().reminder("synthetic")!!.title)
            target.close()
        }
        db.close()
        testRoot.deleteRecursively()
    }
}
