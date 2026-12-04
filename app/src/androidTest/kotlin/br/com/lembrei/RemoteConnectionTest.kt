package br.com.lembrei

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.family.RemoteConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class RemoteConnectionTest {
    @Test fun stoppingWhileProfileLoadsCannotReopenRemoteConnection():Unit=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=Room.inMemoryDatabaseBuilder(context,LembreiDatabase::class.java).build()
        val profiles=MutableSharedFlow<DeviceProfile>()
        val connection=RemoteConnection(context,db,profiles)
        try {
            // No request may be sent: HTTPS preserves this race's precondition in non-debug builds too.
            val opening=async {runCatching {connection.open("https://127.0.0.1:18787")}}
            withTimeout(5000) {profiles.subscriptionCount.first {it>0}}
            connection.close()
            profiles.emit(DeviceProfile(DeviceRole.USER))
            val result=opening.await()
            assertTrue("A stopped app must reject the late open completion",result.isFailure)
            assertFalse(connection.active.value)
        } finally {connection.close();db.close()}
    }
}
