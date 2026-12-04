package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.data.*
import br.com.lembrei.domain.SnapshotCapacityException
import br.com.lembrei.family.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

class BackupCapacityTest {
    @Test fun overCapacityPreservesLastDeliveryAndAbortsRestoreBeforeReplacingData():Unit = runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"capacity-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val owner=isolated("owner");val other=isolated("other")
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val otherDb=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val store=BackupStore(owner,db)
            val peer=FamilyStore(owner).grant("Familiar fictício",DeviceIdentity(other).publicCode())
            db.records().saveReminder(Reminder(id="before",title="Lembrete local",at=1000))
            val last=store.createFor(peer)
            val previousHash=store.hash(last)
            val deliveries=db.backupDeliveries().forRecipient(peer.id)
            val back=FamilyStore(other).grant("Origem fictícia",DeviceIdentity(owner).publicCode())
            val incoming=BackupStore(other,otherDb).createFor(back).readBytes()
            val dir=File(owner.filesDir,"audio").apply {mkdirs()}
            for(n in 1..14) {
                val file=File(dir,"f$n.pcm")
                RandomAccessFile(file,"rw").use {it.setLength(3_840_000L);it.write(n)}
                db.records().saveMemory(MemoryRecord(id="m$n",title="Objeto fictício $n",path=file.name))
            }
            val oldRows=db.records().allMemories()
            assertTrue(runCatching {store.createFor(peer)}.exceptionOrNull() is SnapshotCapacityException)
            assertTrue(runCatching {store.restore(incoming,DeviceIdentity(other).publicCode(),true)}.exceptionOrNull() is SnapshotCapacityException)
            assertEquals(deliveries,db.backupDeliveries().forRecipient(peer.id))
            assertEquals(listOf(last.name),last.parentFile!!.listFiles()!!.map {it.name})
            assertEquals(previousHash,store.hash(last))
            assertEquals(oldRows,db.records().allMemories())
            assertEquals("before",db.records().allReminders().single().id)
            for(n in 1..14) {
                val file=File(dir,"f$n.pcm")
                assertEquals(3_840_000L,file.length())
                assertEquals(n,file.inputStream().use {it.read()})
            }
        } finally {db.close();otherDb.close();root.deleteRecursively()}
    }
}
