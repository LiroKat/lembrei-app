package br.com.lembrei.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

internal val Context.deviceProfile by preferencesDataStore("device-profile")

enum class DeviceRole { USER, ADMIN }
data class DeviceProfile(val role: DeviceRole? = null)

class DeviceProfileStore(private val context: Context) {
    private val role = stringPreferencesKey("role")
    val flow = context.deviceProfile.data.map { values ->
        // Unknown persisted roles must not expose cached family data through unprotected onboarding.
        DeviceProfile(values[role]?.let { runCatching { DeviceRole.valueOf(it) }.getOrDefault(DeviceRole.ADMIN) })
    }
    suspend fun select(value: DeviceRole) { context.deviceProfile.edit { it[role] = value.name } }
}
