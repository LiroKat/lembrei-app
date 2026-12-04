package br.com.lembrei

import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.HelpSettings
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class MetadataMigrationTest {
    @Test fun genuineSchemaThirteenPreservesAudioAndDefaultsMetadataRevisions():Unit=checkMigration(13,1)
    @Test fun genuineSchemaFourteenPreservesExistingLabelRevisionThroughSettingsMigration():Unit=checkMigration(14,7)

    private fun checkMigration(version:Int,labelRevision:Long):Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val base=instrumentation.targetContext
        val token=UUID.randomUUID().toString()
        val name="metadata-migration-$token.db"
        val root=File(base.cacheDir,"metadata-migration-$token").apply {mkdirs()}
        val context=object:ContextWrapper(base) {override fun getFilesDir()=root}
        val audio=File(File(context.filesDir,"audio").apply {mkdirs()},"$token.pcm")
        val bytes=byteArrayOf(0,1,2,3,4,5,6,7)
        audio.writeBytes(bytes)
        val expectedHash=hash(bytes)
        val original=MemoryRecord(id="fixture",title="Óculos na gaveta",path=audio.name,
            transcript="Transcrição original preservada",createdAt=123456,revision=labelRevision)
        val schema=JSONObject(instrumentation.context.assets.open("br.com.lembrei.data.LembreiDatabase/$version.json")
            .bufferedReader().use {it.readText()}).getJSONObject("database")
        var db:LembreiDatabase?=null
        try {
            base.getDatabasePath(name).parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(base.getDatabasePath(name),null).use {old ->
                val entities=schema.getJSONArray("entities")
                for(index in 0 until entities.length()) {
                    val entity=entities.getJSONObject(index)
                    val table=entity.getString("tableName")
                    old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}",table))
                    entity.optJSONArray("indices")?.let {indexes ->
                        for(position in 0 until indexes.length())old.execSQL(indexes.getJSONObject(position).getString("createSql").replace("\${TABLE_NAME}",table))
                    }
                }
                old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                old.execSQL("INSERT INTO room_master_table VALUES(42,?)",arrayOf(schema.getString("identityHash")))
                if(version==13)old.execSQL("INSERT INTO MemoryRecord (id,title,path,transcript,createdAt) VALUES(?,?,?,?,?)",
                    arrayOf(original.id,original.title,original.path,original.transcript,original.createdAt))
                else old.execSQL("INSERT INTO MemoryRecord (id,title,path,transcript,createdAt,revision) VALUES(?,?,?,?,?,?)",
                    arrayOf(original.id,original.title,original.path,original.transcript,original.createdAt,original.revision))
                old.execSQL("INSERT INTO PortablePreferences (id,voice,images,largeText) VALUES(1,1,0,1)")
                old.execSQL("INSERT INTO HelpSettings (id,timeoutMs) VALUES(1,45000)")
                old.version=version
            }
            val migrated=Room.databaseBuilder(context,LembreiDatabase::class.java,name).build()
            db=migrated
            assertEquals(original,migrated.records().memory(original.id))
            assertEquals(PortablePreferences(voice=true,images=false,largeText=true,revision=1),migrated.records().currentPreferences())
            assertEquals(HelpSettings(timeoutMs=45000,revision=1),migrated.help().settings())
            assertNull("Migration must not invent a verified source-settings snapshot",migrated.sync().currentSettingsSnapshot())
            assertEquals(15,migrated.openHelper.readableDatabase.version)
            val referenced=File(File(context.filesDir,"audio"),migrated.records().memory(original.id)!!.path)
            assertEquals(audio.canonicalFile,referenced.canonicalFile)
            assertEquals(expectedHash,hash(referenced.readBytes()))
        } finally {db?.close();base.deleteDatabase(name);root.deleteRecursively()}
    }

    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
}
