package br.com.lembrei.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity data class RoutinePlan(@PrimaryKey val id:String,val revision:Long,val draft:String,val schedulingEnabled:Boolean=true)
@Dao interface RoutinePlans {
    @Query("SELECT * FROM RoutinePlan") fun observe():Flow<List<RoutinePlan>>
    @Query("SELECT * FROM RoutinePlan") suspend fun all():List<RoutinePlan>
    @Query("SELECT * FROM RoutinePlan WHERE id=:id") suspend fun get(id:String):RoutinePlan?
    @Upsert suspend fun save(plan:RoutinePlan)
    @Query("DELETE FROM RoutinePlan") suspend fun clear()
}
