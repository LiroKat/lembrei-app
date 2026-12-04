package br.com.lembrei.family

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity data class HelpCall(@PrimaryKey val id:String,val createdAt:Long,val admins:String,val timeoutMs:Long,
    val adminIndex:Int=0,val deadlineAt:Long,val state:String="QUEUED",val acceptedBy:String?=null,val closedAt:Long?=null) {
    fun currentAdmin():String?=admins.split(',').getOrNull(adminIndex)
}
@Entity data class HelpAttempt(@PrimaryKey val id:String,val requestId:String,val adminId:String,val attemptIndex:Int,
    val startedAt:Long,val deadlineAt:Long,val receivedAt:Long?=null,val finishedAt:Long?=null,val result:String="QUEUED")
@Entity data class HelpSettings(@PrimaryKey val id:Int=1,val timeoutMs:Long=120_000,@ColumnInfo(defaultValue="1") val revision:Long=1)

@Dao interface HelpRecords {
    @Query("SELECT * FROM HelpCall ORDER BY createdAt DESC") fun observeCalls():Flow<List<HelpCall>>
    @Query("SELECT * FROM HelpCall ORDER BY createdAt DESC") suspend fun allCalls():List<HelpCall>
    @Query("SELECT * FROM HelpCall WHERE id=:id") suspend fun call(id:String):HelpCall?
    @Query("SELECT * FROM HelpCall WHERE state IN ('QUEUED','DELIVERED','ACCEPTED') LIMIT 1") suspend fun active():HelpCall?
    @Upsert suspend fun save(call:HelpCall)
    @Query("SELECT * FROM HelpAttempt WHERE requestId=:id ORDER BY attemptIndex") suspend fun attempts(id:String):List<HelpAttempt>
    @Query("SELECT * FROM HelpAttempt ORDER BY startedAt,attemptIndex") suspend fun allAttempts():List<HelpAttempt>
    @Upsert suspend fun save(attempt:HelpAttempt)
    @Query("SELECT * FROM HelpSettings WHERE id=1") suspend fun settings():HelpSettings?
    @Upsert suspend fun save(settings:HelpSettings)
    @Query("DELETE FROM HelpCall") suspend fun clearCalls()
    @Query("DELETE FROM HelpAttempt") suspend fun clearAttempts()
}
