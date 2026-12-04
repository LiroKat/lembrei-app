package br.com.lembrei.data

import androidx.room.*
import br.com.lembrei.backup.BackupDelivery
import br.com.lembrei.backup.BackupDeliveries
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import br.com.lembrei.family.SyncReceipt
import br.com.lembrei.family.SyncRecords
import br.com.lembrei.family.SyncCounter
import br.com.lembrei.family.SyncOutbox
import br.com.lembrei.family.HelpCall
import br.com.lembrei.family.HelpAttempt
import br.com.lembrei.family.HelpSettings
import br.com.lembrei.family.HelpRecords
import br.com.lembrei.family.SourceDataset
import br.com.lembrei.family.CacheSource
import br.com.lembrei.family.SourceSettingsSnapshot

@Entity data class Reminder(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String, val at: Long, val kind: String = "MEDICATION",
    val notes: String = "", val zone: String = "America/Sao_Paulo",
    val daily: Boolean = false, val time: String = "08:00", val steps: String = "",
    val state: String = "PENDING", val confirmedAt: Long? = null,
    val alerts: Int = 0, val snoozeUntil: Long? = null, val revision: Long = 1,
    val repeatLimit: Int = 3, val repeatMinutes: Int = 10,
    val lastNotificationAttempt: Long? = null, val planId: String = id,
    @ColumnInfo(defaultValue="1") val schedulingEnabled: Boolean = true,
    @ColumnInfo(defaultValue="''") val configuration:String="",
    @ColumnInfo(defaultValue="0") val retired:Boolean=false
)
@Entity data class Progress(@PrimaryKey val id: String, val step: Int)
@Entity data class PersonalPhoto(@PrimaryKey val id: Int = 1, val path: String,
    @ColumnInfo(defaultValue="''") val label:String="")
@Entity data class MemoryRecord(@PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String, val path: String, val transcript: String = "", val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue="1") val revision:Long=1)
@Entity data class Attempt(@PrimaryKey val id: String = UUID.randomUUID().toString(),
    val category: String, val level: Int, val correct: Boolean, val hints: Int,
    val durationMs: Long, val at: Long = System.currentTimeMillis(), val policy: Int = 1,
    @ColumnInfo(defaultValue="''") val sessionId:String="",
    @ColumnInfo(defaultValue="''") val exerciseId:String="")
@Entity data class Audit(@PrimaryKey val id: String = UUID.randomUUID().toString(),
    val actor: String, val action: String, val entityId: String, val at: Long = System.currentTimeMillis())

@Dao interface Records {
    @Query("SELECT * FROM PortablePreferences WHERE id=1") fun portablePreferences(): Flow<PortablePreferences?>
    @Query("SELECT * FROM PortablePreferences WHERE id=1") suspend fun currentPreferences(): PortablePreferences?
    @Upsert suspend fun savePreferences(preferences: PortablePreferences)
    @Query("SELECT * FROM PersonalPhoto WHERE id=1") fun personalPhoto(): Flow<PersonalPhoto?>
    @Query("SELECT * FROM PersonalPhoto WHERE id=1") suspend fun currentPhoto(): PersonalPhoto?
    @Upsert suspend fun savePhoto(photo: PersonalPhoto)
    @Query("SELECT * FROM Reminder ORDER BY at") fun reminders(): Flow<List<Reminder>>
    @Query("SELECT * FROM Reminder ORDER BY at") suspend fun allReminders(): List<Reminder>
    @Query("SELECT * FROM Reminder WHERE id=:id") suspend fun reminder(id: String): Reminder?
    @Upsert suspend fun saveReminder(reminder: Reminder)
    @Query("SELECT * FROM Progress WHERE id=:id") suspend fun progress(id: String): Progress?
    @Query("SELECT * FROM Progress WHERE id=:id") fun observeProgress(id: String): Flow<Progress?>
    @Upsert suspend fun saveProgress(progress: Progress)
    @Query("SELECT * FROM MemoryRecord ORDER BY createdAt DESC") fun memories(): Flow<List<MemoryRecord>>
    @Query("SELECT * FROM MemoryRecord ORDER BY createdAt") suspend fun allMemories(): List<MemoryRecord>
    @Query("SELECT * FROM MemoryRecord WHERE id=:id") suspend fun memory(id:String):MemoryRecord?
    @Query("SELECT EXISTS(SELECT 1 FROM MemoryRecord WHERE path=:name)") suspend fun referencesAudio(name:String):Boolean
    @Upsert suspend fun saveMemory(memory: MemoryRecord)
    @Query("DELETE FROM MemoryRecord WHERE id=:id") suspend fun deleteMemory(id: String)
    @Query("SELECT * FROM Attempt ORDER BY at DESC") fun attempts(): Flow<List<Attempt>>
    @Query("SELECT * FROM Attempt ORDER BY at") suspend fun allAttempts(): List<Attempt>
    @Insert suspend fun addAttempt(attempt: Attempt)
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun audit(audit: Audit)
    @Query("SELECT * FROM Audit ORDER BY at DESC") fun auditEvents(): Flow<List<Audit>>
    @Query("SELECT * FROM Progress") suspend fun allProgress(): List<Progress>
    @Query("SELECT * FROM Audit ORDER BY at") suspend fun allAudit(): List<Audit>
    @Query("DELETE FROM Reminder") suspend fun clearReminders()
    @Query("DELETE FROM Progress") suspend fun clearProgress()
    @Query("DELETE FROM MemoryRecord") suspend fun clearMemories()
    @Query("DELETE FROM Attempt") suspend fun clearAttempts()
}
@Database(entities=[Reminder::class, Progress::class, PersonalPhoto::class, MemoryRecord::class, Attempt::class, Audit::class,SyncReceipt::class,
    SyncCounter::class,SyncOutbox::class,PortablePreferences::class,TrainingSession::class,
    HelpCall::class,HelpAttempt::class,HelpSettings::class,SourceDataset::class,CacheSource::class,SourceSettingsSnapshot::class,AppointmentAlert::class,BackupDelivery::class,RoutinePlan::class], version=15, exportSchema=true,
    autoMigrations=[AutoMigration(from=1,to=2),AutoMigration(from=2,to=3),AutoMigration(from=3,to=4),AutoMigration(from=4,to=5),AutoMigration(from=5,to=6),AutoMigration(from=6,to=7),AutoMigration(from=7,to=8),AutoMigration(from=8,to=9),AutoMigration(from=9,to=10),AutoMigration(from=10,to=11),AutoMigration(from=11,to=12),AutoMigration(from=12,to=13),AutoMigration(from=13,to=14),AutoMigration(from=14,to=15)])
abstract class LembreiDatabase : RoomDatabase() { abstract fun records(): Records; abstract fun sync():SyncRecords; abstract fun training():TrainingRecords; abstract fun help():HelpRecords; abstract fun appointmentAlerts():AppointmentAlerts; abstract fun backupDeliveries():BackupDeliveries; abstract fun routinePlans():RoutinePlans }
