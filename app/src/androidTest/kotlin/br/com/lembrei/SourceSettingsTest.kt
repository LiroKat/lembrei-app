package br.com.lembrei

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class SourceSettingsTest {
    @Test fun localPreferenceWritesAdvanceRevisionAndInvalidateStaleSettingEdits():Unit=runBlocking {
        withFixture {context,db ->
            db.records().savePreferences(PortablePreferences())
            val store=SourceMetadataStore(context,db)
            assertEquals(1L,store.currentPreferences().revision)
            PreferenceStore(context,db).save(Preferences(voice=true,images=false,largeText=true))
            val changed=store.currentPreferences()
            assertEquals("Every local writer must advance the source version",2L,changed.revision)
            assertTrue(changed.voice);assertFalse(changed.images);assertTrue(changed.largeText)
            val audit=db.records().allAudit()
            try {store.updatePreferences(1,Preferences());fail("Stale settings overwrite accepted")}
            catch(_:IllegalStateException) {}
            assertEquals(changed,store.currentPreferences())
            assertEquals(audit,db.records().allAudit())
            store.updatePreferences(2,Preferences(voice=false,images=true,largeText=false))
            assertEquals(PortablePreferences(voice=false,images=true,largeText=false,revision=3),store.currentPreferences())
        }
    }

    @Test fun helpTimeoutChangesAdvanceRevisionWithoutRewritingAnExistingAttempt():Unit=runBlocking {
        withFixture {context,db ->
            val admin="a".repeat(64)
            val call=HelpCall(id="fixture",createdAt=1000,admins=admin,timeoutMs=120000,deadlineAt=121000)
            val attempt=HelpAttempt(id="fixture:0",requestId=call.id,adminId=admin,attemptIndex=0,startedAt=1000,deadlineAt=121000)
            db.help().save(HelpSettings());db.help().save(call);db.help().save(attempt)
            val store=SourceMetadataStore(context,db)
            assertEquals(1L,store.currentHelpSettings().revision)
            HelpStore(context,db).configureTimeout(60000)
            val changed=store.currentHelpSettings()
            assertEquals("The existing local timeout writer must advance its version",2L,changed.revision)
            assertEquals(60000L,changed.timeoutMs)
            assertEquals(call,db.help().call(call.id));assertEquals(listOf(attempt),db.help().attempts(call.id))
            val audit=db.records().allAudit()
            try {store.updateHelpTimeout(1,90000);fail("Stale timeout overwrite accepted")}
            catch(_:IllegalStateException) {}
            assertEquals(changed,store.currentHelpSettings());assertEquals(audit,db.records().allAudit())
            store.updateHelpTimeout(2,90000)
            assertEquals(HelpSettings(timeoutMs=90000,revision=3),store.currentHelpSettings())
            assertEquals(call,db.help().call(call.id));assertEquals(listOf(attempt),db.help().attempts(call.id))
        }
    }

    @Test fun verifiedOriginSnapshotSurvivesAdminLocalPreferencesAndObservesProvenanceChanges():Unit=runBlocking {
        withFixture {context,db ->
            val sourceCode=DeviceIdentity(context).publicCode()
            val cache=CacheSource(sourceCode=sourceCode,epoch="fixture-epoch",snapshotAt=100,receivedAt=200)
            val snapshot=SourceSettingsSnapshot(sourceCode=sourceCode,epoch=cache.epoch,snapshotAt=cache.snapshotAt,
                voice=false,images=true,largeText=false,preferencesRevision=5,helpTimeoutMs=60000,helpRevision=8)
            db.sync().save(cache);db.sync().save(snapshot)
            db.records().savePreferences(PortablePreferences())
            DeviceProfileStore(context).select(DeviceRole.ADMIN)
            val store=SourceMetadataStore(context,db)
            val observed=MutableStateFlow<SourceSettingsSnapshot?>(null)
            val collector=launch(Dispatchers.IO) {store.verifiedSettings().collect {observed.value=it}}
            try {
                withTimeout(5000) {observed.first {it==snapshot}}
                PreferenceStore(context,db).save(Preferences(voice=true,images=false,largeText=true))
                assertEquals(snapshot,store.verifiedSettings().first())
                assertTrue(db.records().currentPreferences()!!.voice)
                assertFalse(db.records().currentPreferences()!!.images)
                assertTrue(db.records().currentPreferences()!!.largeText)
                db.sync().save(cache.copy(epoch="different-dataset"))
                withTimeout(5000) {observed.first {it==null}}
                db.sync().save(cache)
                withTimeout(5000) {observed.first {it==snapshot}}
                db.sync().save(cache.copy(sourceCode="different-origin"))
                withTimeout(5000) {observed.first {it==null}}
                assertEquals(snapshot,db.sync().run {save(cache);verifiedSettings().first()})
            } finally {collector.cancelAndJoin()}
        }
    }

    private suspend fun withFixture(block:suspend (Context,LembreiDatabase)->Unit) {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val previousRole=DeviceProfileStore(base).flow.first().role
        val root=File(base.cacheDir,"source-settings-${UUID.randomUUID()}").apply {mkdirs()}
        val context=object:ContextWrapper(base) {override fun getFilesDir()=root}
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {DeviceProfileStore(base).select(DeviceRole.USER);block(context,db)}
        finally {
            db.close();root.deleteRecursively()
            if(previousRole==null)base.deviceProfile.edit {it.clear()} else DeviceProfileStore(base).select(previousRole)
        }
    }
}
