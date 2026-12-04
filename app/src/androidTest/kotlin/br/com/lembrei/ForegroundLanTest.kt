package br.com.lembrei

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import br.com.lembrei.data.DeviceRole
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.net.Socket
import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.DeviceProfileStore
import br.com.lembrei.data.LembreiDatabase
import br.com.lembrei.family.ForegroundLan
import java.io.File
import java.net.ServerSocket
import java.util.UUID

class ForegroundLanTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun explicitReopenKeepsTheSavedEndpointAndRejectsAnOccupiedPort():Unit=runBlocking {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val fixture="lan-endpoint-${UUID.randomUUID()}"
        val root=File(base.cacheDir,fixture).apply {mkdirs()}
        val context=object:ContextWrapper(base) {
            override fun getFilesDir()=root
            override fun getSharedPreferences(name:String,mode:Int)=base.getSharedPreferences("$fixture-$name",mode)
        }
        val db=Room.inMemoryDatabaseBuilder(base,LembreiDatabase::class.java).build()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
        val first=ForegroundLan(context,db);val reopened=ForegroundLan(context,db)
        try {
            DeviceProfileStore(context).select(DeviceRole.USER)
            first.open(scope)
            val savedPort=checkNotNull(first.port.value)
            first.close()
            repeat(24) {
                reopened.open(scope)
                assertEquals("A new controller must reuse the authorized endpoint",savedPort,reopened.port.value)
                reopened.close()
            }
            ServerSocket(0).use {occupied->
                assertTrue(context.getSharedPreferences("source-lan",Context.MODE_PRIVATE).edit().putInt("port",occupied.localPort).commit())
                assertTrue("An occupied saved endpoint must fail rather than silently move",runCatching {reopened.open(scope)}.isFailure)
                assertNull(reopened.port.value)
            }
        } finally {
            first.close();reopened.close();scope.cancel();db.close()
            base.getSharedPreferences("$fixture-source-lan",Context.MODE_PRIVATE).edit().clear().commit()
            root.deleteRecursively()
        }
    }

    @Test fun backgroundClosesTheListenerAndResumeDoesNotReopenIt():Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
        try {
            app.profile.select(DeviceRole.USER)
            withContext(Dispatchers.Main) {app.foregroundLan.open(scope)}
            val port=checkNotNull(app.foregroundLan.port.value)
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            assertNull(app.foregroundLan.port.value)
            assertTrue("A background app must not keep accepting sockets",runCatching {Socket("127.0.0.1",port).close()}.isFailure)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            assertNull("Returning must require a new explicit connection",app.foregroundLan.port.value)
        } finally {app.foregroundLan.close();scope.cancel()}
    }
}
