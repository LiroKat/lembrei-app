package br.com.lembrei.data

import android.content.Context
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import androidx.room.withTransaction
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

private val Context.preferences by preferencesDataStore("accessibility")
data class Preferences(val voice: Boolean = false, val images: Boolean = true, val largeText: Boolean = false)
@Entity data class PortablePreferences(@PrimaryKey val id: Int = 1, val voice: Boolean = false,
    val images: Boolean = true, val largeText: Boolean = false,@ColumnInfo(defaultValue="1") val revision:Long=1)
class PreferenceStore(private val context: Context, private val db: LembreiDatabase) {
    private val voice = booleanPreferencesKey("voice")
    private val images = booleanPreferencesKey("images")
    private val large = booleanPreferencesKey("large")
    // Keep the existing DataStore as a fallback for upgrades until a Room value is saved.
    val flow = combine(context.preferences.data, db.records().portablePreferences()) { legacy, row ->
        if (row == null) Preferences(legacy[voice] ?: false, legacy[images] ?: true, legacy[large] ?: false)
        else Preferences(row.voice, row.images, row.largeText)
    }
    suspend fun save(value: Preferences) {
        db.withTransaction {
            val revision=Math.addExact(db.records().currentPreferences()?.revision ?: 1,1)
            db.records().savePreferences(PortablePreferences(voice=value.voice, images=value.images, largeText=value.largeText,revision=revision))
        }
    }
    suspend fun current():PortablePreferences {
        db.records().currentPreferences()?.let {return it}
        val legacy=context.preferences.data.first()
        return PortablePreferences(voice=legacy[voice] ?: false,images=legacy[images] ?: true,largeText=legacy[large] ?: false)
    }
}
