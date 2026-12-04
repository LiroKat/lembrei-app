package br.com.lembrei

import android.app.Application
import androidx.room.Room
import br.com.lembrei.data.*

class LembreiApp : Application() {
    val db by lazy { Room.databaseBuilder(this, LembreiDatabase::class.java, "lembrei.db").build() }
    val preferences by lazy { PreferenceStore(this, db) }
    val profile by lazy { DeviceProfileStore(this) }
    val foregroundLan by lazy { br.com.lembrei.family.ForegroundLan(this,db) }
    val foregroundRemote by lazy { br.com.lembrei.family.RemoteConnection(this,db) }
}
