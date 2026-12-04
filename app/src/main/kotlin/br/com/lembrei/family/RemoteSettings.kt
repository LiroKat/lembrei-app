package br.com.lembrei.family

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import java.net.URI
import br.com.lembrei.BuildConfig

private val Context.remoteSettings by preferencesDataStore("remote-connection")

class RemoteSettings(private val context:Context) {
    private val endpoint=stringPreferencesKey("endpoint")
    val flow=context.remoteSettings.data.map {it[endpoint] ?: ""}
    suspend fun save(value:String) {
        val uri=URI(value.trim())
        require(uri.scheme=="https" || (BuildConfig.DEBUG && uri.scheme=="http" && uri.host=="127.0.0.1"))
        require(!uri.host.isNullOrBlank() && uri.userInfo==null && uri.query==null && uri.fragment==null)
        context.remoteSettings.edit {it[endpoint]=value.trim().trimEnd('/')}
    }
}
