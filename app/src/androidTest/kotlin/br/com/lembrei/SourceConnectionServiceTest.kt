package br.com.lembrei

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.*
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.domain.PacketTransport
import br.com.lembrei.domain.SignedPacket
import org.json.JSONObject
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SourceConnectionServiceTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun sourceGuardDeniesNewPacketsWithoutReplacingTheLastVerifiedCopy():Unit=runBlocking {guardedTransferRejected(false)}
    @Test fun sourceGuardRechecksBeforeReturningAnInFlightResponse():Unit=runBlocking {guardedTransferRejected(true)}

    private suspend fun guardedTransferRejected(duringHandler:Boolean):Unit=coroutineScope {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"source-guard-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin")
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val target=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val stage=AtomicReference("ALLOW");val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val authorize:suspend ()->Unit={
            check(stage.get()!="DENY") {"Connection authorization ended"}
            if(stage.get()=="HOLD") {entered.countDown();check(release.await(5,TimeUnit.SECONDS))}
        }
        try {
            FamilyStore(source).grant("Fixture",DeviceIdentity(admin).publicCode())
            db.records().saveReminder(Reminder(title="Fixture",at=1000,schedulingEnabled=false))
            LanSession(source,db,authorize=authorize).use {listener ->
                val code=DeviceIdentity(source).publicCode()
                val previous=BackupTransfers.local(admin,target,"127.0.0.1",listener.port,code)
                val bytes=previous.readBytes()
                val recipient=DeviceIdentity(admin);val origin=DeviceIdentity(source)
                val command=JSONObject().put("id",UUID.randomUUID().toString()).put("operation","BACKUP_DESCRIBE")
                    .put("expiresAt",System.currentTimeMillis()+120_000)
                val packet=SignedPacket.seal(command.toString().toByteArray(),recipient.keys().private,origin.keys().public,origin.id())
                stage.set(if(duringHandler)"HOLD" else "DENY")
                val transfer=async(Dispatchers.IO) {runCatching {PacketTransport.exchange("127.0.0.1",listener.port,recipient.id(),packet)}}
                try {
                    if(duringHandler) {
                        assertTrue("Source guard must run before the real handler",withContext(Dispatchers.IO) {entered.await(5,TimeUnit.SECONDS)})
                        stage.set("DENY");release.countDown()
                    }
                    assertTrue("Ended source authorization must reject the response",withTimeout(10000) {transfer.await()}.isFailure)
                    assertArrayEquals(bytes,previous.readBytes())
                    assertEquals(1,File(admin.filesDir,"received-backups").listFiles()!!.count {it.extension=="lmb"})
                    assertTrue(target.records().allReminders().isEmpty())
                } finally {release.countDown();transfer.cancelAndJoin()}
            }
        } finally {release.countDown();db.close();target.close();root.deleteRecursively()}
    }

    private suspend fun notificationsAllowed() {
        if(Build.VERSION.SDK_INT<33 || compose.activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)return
        compose.runOnUiThread {compose.activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),904)}
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        withTimeout(5000) {
            while(compose.activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
                val root=automation.rootInActiveWindow
                val button=listOf("Allow","Permitir").flatMap {root?.findAccessibilityNodeInfosByText(it).orEmpty()}.firstOrNull {it.isClickable}
                button?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                delay(100)
            }
        }
    }
    private suspend fun awaitState(condition:(SourceConnectionState)->Boolean):SourceConnectionState=withTimeout(8000) {
        while(!condition(SourceConnectionService.state.value))delay(50)
        SourceConnectionService.state.value
    }

    @Test fun administrativeRoleMissingGrantAndLaterRevocationCannotKeepAWindowOpen():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val app=compose.activity.application as LembreiApp
        val grantFile=File(app.filesDir,"family-grants.json")
        val prior=grantFile.takeIf {it.exists()}?.readBytes()
        val root=File(app.cacheDir,"source-guards-${UUID.randomUUID()}").apply {mkdirs()}
        val admin=object:ContextWrapper(app) {override fun getFilesDir()=root}
        try {
            SourceConnectionService.stop(app);app.foregroundLan.close();app.foregroundRemote.close()
            grantFile.delete();notificationsAllowed()
            app.profile.select(DeviceRole.ADMIN)
            SourceConnectionService.start(app,"LAN")
            awaitState {!it.active && it.message.contains("principal")}
            app.profile.select(DeviceRole.USER)
            SourceConnectionService.start(app,"LAN")
            awaitState {!it.active && it.message.contains("familiar")}
            val grant=FamilyStore(app).grant("Fixture",DeviceIdentity(admin).publicCode())
            SourceConnectionService.start(app,"LAN")
            val first=awaitState {it.active};val port=checkNotNull(first.port)
            app.profile.select(DeviceRole.ADMIN)
            awaitState {!it.active && it.message.contains("principal")}
            assertTrue(runCatching {Socket("127.0.0.1",port).close()}.isFailure)
            app.profile.select(DeviceRole.USER)
            SourceConnectionService.start(app,"LAN")
            awaitState {it.active}
            FamilyStore(app).revoke(grant.id)
            awaitState {!it.active && it.message.contains("familiar")}
            assertTrue(runCatching {Socket("127.0.0.1",port).close()}.isFailure)
            assertFalse(SourceConnectionService.state.value.active)
            app.startService(Intent(app,SourceConnectionService::class.java))
            delay(200)
            assertFalse("An intent without explicit START must never reopen",SourceConnectionService.state.value.active)
        } finally {
            SourceConnectionService.stop(app)
            if(prior==null)grantFile.delete() else grantFile.writeBytes(prior)
            root.deleteRecursively();app.profile.select(DeviceRole.USER)
        }
    }

    @Test fun explicitWindowKeepsSignedBackupAvailableInBackgroundAndNotificationStopClosesIt():Unit=runBlocking {
        assumeTrue(Build.MODEL.contains("sdk",ignoreCase=true))
        val app=compose.activity.application as LembreiApp
        val grantFile=File(app.filesDir,"family-grants.json")
        val prior=grantFile.takeIf {it.exists()}?.readBytes()
        val root=File(app.cacheDir,"source-window-${UUID.randomUUID()}").apply {mkdirs()}
        val admin=object:ContextWrapper(app) {override fun getFilesDir()=root}
        val target=Room.inMemoryDatabaseBuilder(app,LembreiDatabase::class.java).build()
        var recipientId:String?=null
        try {
            SourceConnectionService.stop(app);app.foregroundLan.close();app.foregroundRemote.close()
            grantFile.delete()
            val recipient=DeviceIdentity(admin)
            recipientId=recipient.id()
            FamilyStore(app).grant("Fixture",recipient.publicCode())
            app.profile.select(DeviceRole.USER)
            notificationsAllowed()
            SourceConnectionService.start(app,"LAN")
            val active=awaitState {it.active}
            val port=checkNotNull(active.port)
            assertTrue(checkNotNull(active.until)>System.currentTimeMillis()+3_500_000)
            val notification=app.getSystemService(NotificationManager::class.java).activeNotifications.single {it.id==SourceConnectionService.NOTIFICATION_ID}.notification
            assertTrue(notification.flags and Notification.FLAG_FOREGROUND_SERVICE!=0)
            assertEquals("Encerrar",notification.actions.single().title.toString())
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            val copy=BackupTransfers.local(admin,target,"127.0.0.1",port,DeviceIdentity(app).publicCode())
            assertTrue(copy.isFile)
            assertTrue(BackupStore(admin,target).verify(copy.readBytes(),DeviceIdentity(app).publicCode()).containsKey("records.json"))
            assertTrue(target.records().allReminders().isEmpty())
            notification.actions.single().actionIntent.send()
            awaitState {!it.active}
            assertTrue(runCatching {Socket("127.0.0.1",port).close()}.isFailure)
            withTimeout(3000) {while(app.getSystemService(NotificationManager::class.java).activeNotifications.any {it.id==SourceConnectionService.NOTIFICATION_ID})delay(50)}
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertFalse(SourceConnectionService.state.value.active)
            SourceConnectionService.start(app,"LAN")
            val reopened=awaitState {it.active}
            val dismiss=app.getSystemService(NotificationManager::class.java).activeNotifications.single {it.id==SourceConnectionService.NOTIFICATION_ID}.notification.deleteIntent
            assertNotNull("Dismissing the ongoing notification must also stop its connection",dismiss)
            dismiss.send()
            awaitState {!it.active}
            assertTrue(runCatching {Socket("127.0.0.1",checkNotNull(reopened.port)).close()}.isFailure)
        } finally {
            SourceConnectionService.stop(app)
            recipientId?.let {id ->withContext(Dispatchers.IO) {
                val issuedRoot=File(app.filesDir,"backups").canonicalFile
                app.db.backupDeliveries().forRecipient(id).forEach {delivery ->
                    val issued=File(issuedRoot,delivery.path)
                    check(delivery.path.matches(Regex("[a-f0-9]{16}-[a-zA-Z0-9-]{1,80}\\.lmb")) && issued.canonicalFile.parentFile==issuedRoot)
                    issued.delete()
                }
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM BackupDelivery WHERE recipient = ?",arrayOf(id))
                app.db.openHelper.writableDatabase.execSQL("DELETE FROM SyncReceipt WHERE sender = ?",arrayOf(id))
            }}
            if(prior==null)grantFile.delete() else grantFile.writeBytes(prior)
            target.close();root.deleteRecursively();app.profile.select(DeviceRole.USER)
        }
    }
}
