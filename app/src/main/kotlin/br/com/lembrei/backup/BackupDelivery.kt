package br.com.lembrei.backup

import androidx.room.*

@Entity data class BackupDelivery(@PrimaryKey val hash:String,val recipient:String,val createdAt:Long,
    val bytes:Long,val receivedAt:Long?=null,@ColumnInfo(defaultValue="''") val path:String="")
@Dao interface BackupDeliveries {
    @Query("SELECT * FROM BackupDelivery WHERE hash=:hash") suspend fun get(hash:String):BackupDelivery?
    @Query("SELECT * FROM BackupDelivery WHERE recipient=:recipient ORDER BY createdAt DESC") suspend fun forRecipient(recipient:String):List<BackupDelivery>
    @Upsert suspend fun save(delivery:BackupDelivery)
}
