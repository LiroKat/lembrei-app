package br.com.lembrei

import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.backup.BackupStore
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.family.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class BackupReceiptTest {
    @Test fun creationIsNotReceiptAndOnlyItsUnrevokedRecipientCanAcknowledge():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"receipt-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val a=DeviceIdentity(isolated("a"));val b=DeviceIdentity(isolated("b"))
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        try {
            val family=FamilyStore(source);val grant=family.grant("Fixture A",a.publicCode());family.grant("Fixture B",b.publicCode())
            val store=BackupStore(source,db);val file=store.createFor(grant);val hash=store.hash(file)
            assertNull(db.backupDeliveries().get(hash)!!.receivedAt)
            assertTrue(runCatching {store.acknowledgeReceipt(b.id(),hash)}.isFailure)
            assertTrue(runCatching {store.acknowledgeReceipt(a.id(),"0".repeat(64))}.isFailure)
            assertNull(db.backupDeliveries().get(hash)!!.receivedAt)
            val receipt=store.acknowledgeReceipt(a.id(),hash)
            assertNotNull(receipt.receivedAt)
            assertEquals(receipt,store.acknowledgeReceipt(a.id(),hash))
            assertEquals(1,db.records().allAudit().count {it.action=="BACKUP_RECEIPT_VERIFIED"})
            family.revoke(a.id())
            assertTrue(runCatching {store.acknowledgeReceipt(a.id(),hash)}.isFailure)
        } finally {db.close();root.deleteRecursively()}
    }
}
