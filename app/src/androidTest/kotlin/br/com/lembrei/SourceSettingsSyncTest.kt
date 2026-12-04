package br.com.lembrei

import android.content.ContextWrapper
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import br.com.lembrei.domain.SignedPacket
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.io.File
import java.util.UUID

class SourceSettingsSyncTest {
    @Test fun signedSettingsUseVerifiedSourceRevisionsAndNeverRewriteActiveHelpDeadlines():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val profile=DeviceProfileStore(base);val previousRole=profile.flow.first().role
        val root=File(base.cacheDir,"settings-sync-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val admin=isolated("admin");val origin=DeviceIdentity(source);val sender=DeviceIdentity(admin)
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val adminDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            profile.select(DeviceRole.USER);FamilyStore(source).grant("Fixture",sender.publicCode())
            sourceDb.sync().save(SourceDataset(epoch="settings-epoch"))
            val provenance=CacheSource(sourceCode=origin.publicCode(),epoch="settings-epoch",snapshotAt=1,receivedAt=2)
            val snapshot=SourceSettingsSnapshot(sourceCode=origin.publicCode(),epoch="settings-epoch",snapshotAt=1,
                voice=false,images=true,largeText=false,preferencesRevision=1,helpTimeoutMs=120_000,helpRevision=1)
            adminDb.sync().save(provenance);adminDb.sync().save(snapshot)
            val local=PortablePreferences(voice=false,images=false,largeText=false,revision=12)
            adminDb.records().savePreferences(local)
            val call=HelpCall("fixture-call",100,sender.id(),120_000,deadlineAt=120_100)
            val attempt=HelpAttempt("fixture-attempt",call.id,sender.id(),0,100,120_100)
            sourceDb.help().save(call);sourceDb.help().save(attempt)
            val queue=SyncOutboxStore(admin,adminDb);val coordinator=SyncCoordinator(source,sourceDb)
            val preferences=queue.queueSourcePreferencesUpdate(origin.publicCode(),snapshot,Preferences(true,true,true))
            LanSession(source,sourceDb).use {listener->queue.dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("ACK_APPLIED",adminDb.sync().outgoing(preferences.id)!!.status)
            coordinator.apply(sender.id(),preferences.packet)
            assertEquals(PortablePreferences(voice=true,images=true,largeText=true,revision=2),sourceDb.records().currentPreferences())
            assertEquals(local,adminDb.records().currentPreferences())
            assertEquals(snapshot,adminDb.sync().verifiedSettings().first())
            val stale=queue.queueSourcePreferencesUpdate(origin.publicCode(),snapshot,Preferences())
            LanSession(source,sourceDb).use {listener->queue.dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("CONFLICT",sourceDb.sync().receipt(stale.id)!!.result)
            val timeout=queue.queueHelpTimeoutUpdate(origin.publicCode(),snapshot,45_000)
            LanSession(source,sourceDb).use {listener->queue.dispatch("127.0.0.1",listener.port,origin.publicCode())}
            assertEquals("ACK_APPLIED",adminDb.sync().outgoing(timeout.id)!!.status)
            assertEquals(HelpSettings(timeoutMs=45_000,revision=2),sourceDb.help().settings())
            assertEquals(call,sourceDb.help().call(call.id));assertEquals(listOf(attempt),sourceDb.help().attempts(call.id))
            assertEquals(2,sourceDb.records().allAudit().size)
            adminDb.sync().save(provenance.copy(epoch="new-epoch"))
            val prior=adminDb.sync().outgoing().map {it.id}
            assertTrue(runCatching {queue.queueHelpTimeoutUpdate(origin.publicCode(),snapshot,60_000)}.isFailure)
            assertEquals(prior,adminDb.sync().outgoing().map {it.id})
            fun command()=JSONObject().put("id",UUID.randomUUID().toString()).put("counter",4)
                .put("expiresAt",System.currentTimeMillis()+120_000).put("sourceEpoch","settings-epoch")
                .put("entityId","preferences").put("baseRevision",2).put("operation","UPDATE_SOURCE_PREFERENCES")
                .put("voice",false).put("images",true).put("largeText",false)
            fun seal(value:JSONObject)=SignedPacket.seal(value.toString().toByteArray(),sender.keys().private,origin.keys().public,origin.id())
            val saved=sourceDb.records().currentPreferences()
            for(invalid in listOf(command().put("voice","true"),command().put("baseRevision",2.5),command().put("entityId","other"),command().put("role","ADMIN"))) {
                assertTrue(runCatching {coordinator.apply(sender.id(),seal(invalid))}.isFailure)
                assertNull(sourceDb.sync().receipt(invalid.getString("id")))
                assertEquals(saved,sourceDb.records().currentPreferences())
            }
            profile.select(DeviceRole.ADMIN)
            assertTrue(runCatching {coordinator.apply(sender.id(),seal(command()))}.isFailure)
            profile.select(DeviceRole.USER)
            FamilyStore(source).revoke(sender.id())
            assertTrue(runCatching {coordinator.apply(sender.id(),seal(command()))}.isFailure)
            assertEquals(saved,sourceDb.records().currentPreferences())
            assertEquals(2,sourceDb.records().allAudit().size)
        } finally {
            sourceDb.close();adminDb.close();root.deleteRecursively()
            if(previousRole==null)base.deviceProfile.edit {it.clear()} else profile.select(previousRole)
        }
    }
}
