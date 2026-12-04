package br.com.lembrei

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.security.NetworkSecurityPolicy
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Runs only against the delivered signed non-debug internal APK, with synthetic PCM and exact cleanup. */
class InternalInstallSmokeTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun installedCertificateAndActualMemoryFlowSurviveActivityRecreation():Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        assertEquals("br.com.lembrei.familia.internal",app.packageName)
        assertFalse(BuildConfig.DEBUG)
        assertEquals(0,app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE)
        assertFalse(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("127.0.0.1"))
        assertFalse(app.packageManager.getActivityInfo(ComponentName(app,"androidx.activity.ComponentActivity"),0).exported)
        val expected=checkNotNull(InstrumentationRegistry.getArguments().getString("expectedCertificateSha256"))
        require(expected.matches(Regex("[A-Fa-f0-9]{64}")))
        val signatures=if(Build.VERSION.SDK_INT>=28) {
            app.packageManager.getPackageInfo(app.packageName,PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners
        } else @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName,PackageManager.GET_SIGNATURES).signatures!!
        assertEquals(1,signatures.size)
        val actual=MessageDigest.getInstance("SHA-256").digest(signatures.single().toByteArray()).joinToString("") {"%02X".format(it)}
        assertEquals(expected.uppercase(),actual)
        val priorRole=app.profile.flow.first().role
        val key=UUID.randomUUID().toString()
        val title="Objeto sintético interno $key"
        val transcript="Somente teste de persistência"
        val file=File(File(app.filesDir,"audio").apply {mkdirs()},"$key.pcm")
        val pcm=ByteArray(512) {if(it%2==0) 20 else 0}
        try {
            app.profile.select(DeviceRole.USER)
            compose.waitUntil(8000) {compose.onAllNodesWithText("O que vamos fazer hoje?").fetchSemanticsNodes().isNotEmpty()}
            file.writeBytes(pcm)
            withContext(Dispatchers.Main) {ViewModelProvider(compose.activity)[MainViewModel::class.java].saveMemory(title,transcript,file)}
            fun reopened()=Room.databaseBuilder(app,LembreiDatabase::class.java,"lembrei.db").build()
            val first=reopened().let {db->try {db.records().allMemories().single {it.path==file.name}} finally {db.close()}}
            assertEquals(title,first.title);assertEquals(transcript,first.transcript)
            assertArrayEquals(pcm,file.readBytes())
            compose.onNodeWithText("Entendi").performClick()
            compose.onNodeWithText("Onde guardei?").performScrollTo().performClick()
            compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            compose.activityRule.scenario.recreate()
            compose.waitUntil(8000) {compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
            val persisted=reopened().let {db->try {db.records().allMemories().single {it.id==first.id}} finally {db.close()}}
            assertEquals(first,persisted);assertArrayEquals(pcm,file.readBytes())
        } finally {
            withContext(Dispatchers.IO) {
                app.db.records().allMemories().filter {it.path==file.name}.forEach {app.db.records().deleteMemory(it.id)}
                file.delete()
            }
            if(priorRole==null)app.deviceProfile.edit {it.remove(stringPreferencesKey("role"))} else app.profile.select(priorRole)
        }
    }
}
