package br.com.lembrei
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.family.DeviceIdentity
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
class IdentityRecoveryTest {
    @Test fun parallelInitializersAndFreshInstallRecoveryKeepIdentity() {
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"identity-${UUID.randomUUID()}").apply {mkdirs()}
        fun isolated(name:String)=object:ContextWrapper(base) {override fun getFilesDir()=File(root,name).apply {mkdirs()}}
        val source=isolated("source");val pool=Executors.newFixedThreadPool(4)
        try {
            val jobs=(1..8).map {pool.submit<String> {DeviceIdentity(source).id()}}
            val fingerprints=jobs.map {it.get()}
            assertEquals(1,fingerprints.toSet().size)
            val packet=DeviceIdentity(source).recovery("synthetic passphrase only 2026".toCharArray())
            val fresh=DeviceIdentity(isolated("fresh"))
            fresh.recover(packet,"synthetic passphrase only 2026".toCharArray())
            assertEquals(fingerprints.first(),fresh.id())
        } finally {pool.shutdownNow();root.deleteRecursively()}
    }
}
