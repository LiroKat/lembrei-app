package br.com.lembrei.data

import androidx.room.*

@Entity data class AppointmentAlert(@PrimaryKey val id:String,val reminderId:String,val kind:String,val at:Long,
    val state:String="PENDING",val attemptedAt:Long?=null,val notificationRequestedAt:Long?=null)
@Dao interface AppointmentAlerts {
    @Query("SELECT * FROM AppointmentAlert ORDER BY at") suspend fun all():List<AppointmentAlert>
    @Query("SELECT * FROM AppointmentAlert WHERE reminderId=:reminderId ORDER BY at") suspend fun forReminder(reminderId:String):List<AppointmentAlert>
    @Query("SELECT * FROM AppointmentAlert WHERE id=:id") suspend fun get(id:String):AppointmentAlert?
    @Upsert suspend fun save(alert:AppointmentAlert)
    @Query("DELETE FROM AppointmentAlert WHERE reminderId=:reminderId") suspend fun deleteFor(reminderId:String)
    @Query("DELETE FROM AppointmentAlert") suspend fun clear()
}
