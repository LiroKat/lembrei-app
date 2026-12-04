package br.com.lembrei

import android.app.job.JobScheduler
import android.app.job.JobInfo
import android.content.ContextWrapper
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.*
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class AutomaticBackupJobTest {
    @Test fun persistedSystemJobReceivesOnlyAFileAndCanBeCancelled():Unit=runBlocking {
        assumeTrue("Engineering test may schedule jobs only inside an emulator",Build.MODEL.contains("sdk",ignoreCase=true))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val root=File(app.cacheDir,"job-source-${UUID.randomUUID()}").apply {mkdirs()}
        val source=object:ContextWrapper(app) {override fun getFilesDir()=root}
        val origin=DeviceIdentity(source)
        val sourceDb=Room.inMemoryDatabaseBuilder(app,LembreiDatabase::class.java).build()
        val store=AutomaticBackupStore(app)
        var listener:LanSession?=null
        try {
            DeviceProfileStore(app).select(DeviceRole.ADMIN)
            FamilyStore(source).grant("Fixture",DeviceIdentity(app).publicCode())
            sourceDb.records().saveReminder(Reminder(title="Synthetic background backup",at=1000))
            val previous=app.db.records().allReminders()
            listener=LanSession(source,sourceDb)
            store.configure(origin.publicCode(),"LAN","127.0.0.1",listener.port)
            assertTrue(AutomaticBackupScheduler.schedule(app))
            val scheduler=app.getSystemService(JobScheduler::class.java)
            val registered=scheduler.getPendingJob(AutomaticBackupScheduler.JOB_ID)!!
            assertTrue(registered.isPersisted)
            assertEquals(JobInfo.NETWORK_TYPE_ANY,registered.networkType)
            assertTrue(registered.intervalMillis>=15*60_000L)
            val descriptor=instrumentation.uiAutomation.executeShellCommand("cmd jobscheduler run -f ${app.packageName} ${AutomaticBackupScheduler.JOB_ID}")
            val output=ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use {it.readText()}
            assertTrue("System must accept the controlled test run: $output",output.contains("Running job"))
            val deadline=android.os.SystemClock.elapsedRealtime()+15_000
            while(store.read()?.lastVerifiedAt==null && android.os.SystemClock.elapsedRealtime()<deadline)delay(50)
            assertEquals("VERIFIED_LOCAL",store.read()!!.state)
            assertEquals(previous,app.db.records().allReminders())
            assertNotNull(sourceDb.backupDeliveries().forRecipient(DeviceIdentity(app).id()).single().receivedAt)
            AutomaticBackupScheduler.cancel(app)
            assertNull(scheduler.getPendingJob(AutomaticBackupScheduler.JOB_ID))
            assertFalse(store.read()!!.enabled)
        } finally {
            runCatching {AutomaticBackupScheduler.cancel(app)}
            listener?.close();sourceDb.close();DeviceProfileStore(app).select(DeviceRole.USER)
            File(app.filesDir,"received-backups").listFiles()?.filter {it.name.startsWith("${origin.id()}-")}?.forEach {it.delete()}
            root.deleteRecursively()
        }
    }
}
