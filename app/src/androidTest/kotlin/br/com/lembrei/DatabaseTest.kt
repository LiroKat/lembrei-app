package br.com.lembrei

import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import br.com.lembrei.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*

class DatabaseTest {
    @Test fun migrationFromVersionFourPreservesDataAndInitializesOnlyNewFields():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val name="migration-four-${java.util.UUID.randomUUID()}.db"
        val schema=org.json.JSONObject(instrumentation.context.assets.open("br.com.lembrei.data.LembreiDatabase/4.json").bufferedReader().use {it.readText()}).getJSONObject("database")
        val file=context.getDatabasePath(name).apply {parentFile!!.mkdirs()}
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use {old->
            val entities=schema.getJSONArray("entities")
            for(i in 0 until entities.length()) {
                val entity=entities.getJSONObject(i)
                old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}",entity.getString("tableName")))
            }
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table VALUES(42,?)",arrayOf(schema.getString("identityHash")))
            old.execSQL("INSERT INTO Reminder (id,title,at,kind,notes,zone,daily,time,steps,state,alerts,revision,repeatLimit,repeatMinutes,planId,schedulingEnabled) VALUES('fixture','Preservado',1000,'MEDICATION','','America/Sao_Paulo',0,'08:00','','PENDING',0,7,3,10,'fixture',0)")
            old.execSQL("INSERT INTO PersonalPhoto VALUES(1,'photo.jpg')")
            old.execSQL("INSERT INTO SyncReceipt VALUES('legacy','sender',9,'ACK_APPLIED',1000)")
            old.version=4
        }
        val db=Room.databaseBuilder(context,LembreiDatabase::class.java,name).build()
        try {
            val reminder=db.records().reminder("fixture")!!
            assertEquals("Preservado",reminder.title)
            assertEquals(7L,reminder.revision)
            assertFalse(reminder.schedulingEnabled)
            assertEquals("photo.jpg",db.records().currentPhoto()!!.path)
            assertEquals("",db.records().currentPhoto()!!.label)
            assertNull("No Room preferences must mask the legacy DataStore after migration",db.records().currentPreferences())
            val receipt=db.sync().receipt("legacy")!!
            assertEquals(9L,receipt.counter)
            assertEquals("",receipt.digest)
            assertTrue(db.sync().outgoing().isEmpty())
            assertNull(db.sync().counter("sender"))
            assertNull(db.sync().sourceDataset())
            assertNull(db.sync().cacheSource())
        } finally {db.close();context.deleteDatabase(name)}
    }

    @Test fun migrationFromVersionThreePreservesRowsAndAddsPhotoPointer(): Unit = runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val name="migration-${java.util.UUID.randomUUID()}.db"
        val schema=org.json.JSONObject(instrumentation.context.assets.open("br.com.lembrei.data.LembreiDatabase/3.json").bufferedReader().use {it.readText()}).getJSONObject("database")
        val file=context.getDatabasePath(name).apply {parentFile!!.mkdirs()}
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use {old->
            val entities=schema.getJSONArray("entities")
            for(i in 0 until entities.length()) {
                val entity=entities.getJSONObject(i)
                old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}",entity.getString("tableName")))
            }
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table VALUES(42,?)",arrayOf(schema.getString("identityHash")))
            old.execSQL("INSERT INTO Progress VALUES('prepare:fixture',2)")
            old.version=3
        }
        val db=Room.databaseBuilder(context,LembreiDatabase::class.java,name).build()
        try {
            assertEquals(2,db.records().progress("prepare:fixture")!!.step)
            assertNull(db.records().currentPhoto())
            db.records().savePhoto(PersonalPhoto(path="fixture.jpg"))
            assertEquals("fixture.jpg",db.records().currentPhoto()!!.path)
        } finally {db.close();context.deleteDatabase(name)}
    }

    @Test fun reminderAndProgressSurviveReopen(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "isolated-test.db"
        context.deleteDatabase(name)
        var db = Room.databaseBuilder(context, LembreiDatabase::class.java, name).build()
        db.records().saveReminder(Reminder(id="test", title="Registro sintético", at=1234))
        db.records().saveProgress(Progress("guide", 2))
        db.close()
        db = Room.databaseBuilder(context, LembreiDatabase::class.java, name).build()
        assertEquals("Registro sintético", db.records().reminder("test")!!.title)
        assertEquals(2, db.records().progress("guide")!!.step)
        db.close()
        context.deleteDatabase(name)
    }
}
