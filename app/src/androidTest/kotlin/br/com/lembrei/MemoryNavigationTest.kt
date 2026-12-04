package br.com.lembrei

import android.Manifest
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class MemoryNavigationTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun goingHomeWhileRecordingKeepsTheDraftAvailable():Unit=runBlocking {
        val app=compose.activity.application as LembreiApp
        val priorRole=app.profile.flow.first().role
        val audio=File(app.filesDir,"audio")
        val before=audio.listFiles().orEmpty().toSet()
        var recorded:File?=null
        try {
            app.profile.select(DeviceRole.USER)
            compose.waitUntil(8000) {compose.onAllNodesWithText("Onde guardei?").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Onde guardei?").performScrollTo().performClick()
            compose.onNodeWithText("Gravar onde guardei").performScrollTo().performClick()
            if(app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
                val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
                compose.waitUntil(8000) {
                    val button=automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(
                        "com.android.permissioncontroller:id/permission_allow_foreground_only_button")?.firstOrNull()
                    button?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true ||
                        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
                }
            }
            compose.waitUntil(8000) {
                recorded=audio.listFiles().orEmpty().singleOrNull {it !in before && it.extension=="pcm" && it.length()>0}
                recorded!=null
            }
            compose.onNodeWithText("Início").assertIsDisplayed().performClick()
            compose.onNodeWithText("Onde guardei?").performScrollTo().performClick()
            compose.onNodeWithText("Descartar gravação").assertExists()
            assertTrue(checkNotNull(recorded).length()>0)
            compose.onNodeWithText("Descartar gravação").performScrollTo().performClick()
            assertFalse(checkNotNull(recorded).exists())
        } finally {
            recorded?.delete()
            if(priorRole!=null)app.profile.select(priorRole) else app.deviceProfile.edit {it.remove(stringPreferencesKey("role"))}
        }
    }
}
