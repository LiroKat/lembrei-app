package br.com.lembrei.family
import androidx.room.*
import kotlinx.coroutines.flow.Flow
@Entity data class SyncReceipt(@PrimaryKey val id:String,val sender:String,val counter:Long,val result:String,val at:Long,
    @ColumnInfo(defaultValue="''") val digest:String="")
@Entity data class SyncCounter(@PrimaryKey val recipient:String,val counter:Long)
@Entity data class SyncOutbox(@PrimaryKey val id:String,val recipient:String,val sourceCode:String,val counter:Long,
    val packet:ByteArray,val digest:String,val expiresAt:Long,val createdAt:Long,val status:String="PENDING",
    @ColumnInfo(defaultValue="''") val sourceEpoch:String="")
@Entity data class SourceDataset(@PrimaryKey val id:Int=1,val epoch:String)
@Entity data class CacheSource(@PrimaryKey val id:Int=1,val sourceCode:String,val epoch:String,val snapshotAt:Long,val receivedAt:Long)
@Entity data class SourceSettingsSnapshot(@PrimaryKey val id:Int=1,val sourceCode:String,val epoch:String,val snapshotAt:Long,
    val voice:Boolean,val images:Boolean,val largeText:Boolean,val preferencesRevision:Long,val helpTimeoutMs:Long,val helpRevision:Long)
@Dao interface SyncRecords {
    @Query("SELECT snapshot.* FROM SourceSettingsSnapshot AS snapshot INNER JOIN CacheSource AS source ON snapshot.sourceCode=source.sourceCode AND snapshot.epoch=source.epoch AND snapshot.snapshotAt=source.snapshotAt WHERE snapshot.id=1 AND source.id=1")
    fun verifiedSettings():Flow<SourceSettingsSnapshot?>
    @Query("SELECT * FROM SourceSettingsSnapshot WHERE id=1") suspend fun currentSettingsSnapshot():SourceSettingsSnapshot?
    @Upsert suspend fun save(snapshot:SourceSettingsSnapshot)
    @Query("DELETE FROM SourceSettingsSnapshot") suspend fun clearSettingsSnapshot()
    @Query("SELECT * FROM SourceDataset WHERE id=1") suspend fun sourceDataset():SourceDataset?
    @Query("SELECT * FROM CacheSource WHERE id=1") suspend fun cacheSource():CacheSource?
    @Upsert suspend fun save(dataset:SourceDataset)
    @Upsert suspend fun save(source:CacheSource)
    @Query("SELECT * FROM SyncReceipt WHERE id=:id") suspend fun receipt(id:String):SyncReceipt?
    @Query("SELECT MAX(counter) FROM SyncReceipt WHERE sender=:sender") suspend fun lastCounter(sender:String):Long?
    @Insert suspend fun insert(receipt:SyncReceipt)
    @Query("SELECT * FROM SyncOutbox WHERE id=:id") suspend fun outgoing(id:String):SyncOutbox?
    @Query("SELECT * FROM SyncOutbox ORDER BY createdAt,counter") suspend fun outgoing():List<SyncOutbox>
    @Query("SELECT * FROM SyncOutbox WHERE recipient=:recipient AND status='PENDING' ORDER BY counter") suspend fun pending(recipient:String):List<SyncOutbox>
    @Upsert suspend fun save(command:SyncOutbox)
    @Query("SELECT counter FROM SyncCounter WHERE recipient=:recipient") suspend fun counter(recipient:String):Long?
    @Upsert suspend fun save(counter:SyncCounter)
}
