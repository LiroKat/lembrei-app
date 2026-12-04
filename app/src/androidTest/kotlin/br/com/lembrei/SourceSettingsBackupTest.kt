package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.data.*
import br.com.lembrei.domain.*
import br.com.lembrei.family.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class SourceSettingsBackupTest {
    @Test fun verifiedImportPreservesSourceVersionsSeparatelyAndLegacyImportClearsSnapshot():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"settings-backup-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val target=isolated("target")
        val sourceDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val targetDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val origin=DeviceIdentity(source);val receiver=DeviceIdentity(target)
        try {
            val preferences=PortablePreferences(voice=true,images=false,largeText=true,revision=7)
            val help=HelpSettings(timeoutMs=45_000,revision=9)
            sourceDb.records().savePreferences(preferences);sourceDb.help().save(help)
            val archive=BackupStore(source,sourceDb).snapshot()
            fun seal(bytes:ByteArray)=SignedPacket.seal(bytes,origin.keys().private,receiver.keys().public,receiver.id())
            BackupStore(target,targetDb).restore(seal(archive),origin.publicCode(),true)
            val snapshot=checkNotNull(targetDb.sync().verifiedSettings().first()) {"Verified source settings missing after current backup import"}
            assertEquals(7L,snapshot.preferencesRevision);assertEquals(9L,snapshot.helpRevision)
            assertTrue(snapshot.voice);assertFalse(snapshot.images);assertTrue(snapshot.largeText)
            assertEquals(45_000L,snapshot.helpTimeoutMs)
            assertEquals(preferences,targetDb.records().currentPreferences())
            assertEquals(help,targetDb.help().settings())
            PreferenceStore(target,targetDb).save(Preferences(voice=false,images=true,largeText=false))
            assertEquals(snapshot,targetDb.sync().verifiedSettings().first())
            val files=SnapshotArchive.unpack(archive)
            val legacy=JSONObject(files.getValue("records.json").toString(Charsets.UTF_8)).put("schema",3)
            legacy.getJSONObject("preferences").remove("revision");legacy.getJSONObject("help").remove("revision")
            val oldArchive=SnapshotArchive.pack(files+("records.json" to legacy.toString().toByteArray()))
            BackupStore(target,targetDb).restore(seal(oldArchive),origin.publicCode(),true)
            assertNull("Legacy import must not retain a snapshot from a newer backup",targetDb.sync().verifiedSettings().first())
            assertEquals(1L,targetDb.records().currentPreferences()!!.revision)
            assertEquals(1L,targetDb.help().settings()!!.revision)
        } finally {sourceDb.close();targetDb.close();root.deleteRecursively()}
    }
}
