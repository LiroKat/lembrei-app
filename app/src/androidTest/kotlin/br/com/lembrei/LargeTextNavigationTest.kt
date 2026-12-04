package br.com.lembrei

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.*
import br.com.lembrei.ui.LembreiScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LargeTextNavigationTest {
    @get:Rule val compose=createComposeRule()

    @Test fun largeFontWithShortViewportKeepsHomeActionsReadableAndReachable():Unit=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val app=instrumentation.targetContext.applicationContext as LembreiApp
        val previous=app.profile.flow.first().role
        val models=androidx.lifecycle.ViewModelStore()
        try {
            app.profile.select(DeviceRole.USER)
            lateinit var vm:MainViewModel
            instrumentation.runOnMainSync {
                vm=androidx.lifecycle.ViewModelProvider(models,
                    androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(app))[MainViewModel::class.java]
            }
            compose.setContent {
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,1.6f)) {
                    Box(Modifier.height(320.dp)) {LembreiScreen(vm,null) {it(false)}}
                }
            }
            compose.waitUntil(8000) {compose.onAllNodesWithText("Minha rotina").fetchSemanticsNodes().isNotEmpty()}
            for(label in listOf("Minha rotina","Treinar minha memória","Quem pode me ajudar?")) {
                compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(64.dp)
                val layouts=mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label,useUnmergedTree=true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {it(layouts)}
                assertTrue("O rótulo precisa caber inteiro: $label; medidas=" + layouts.map {
                    "${it.size}, linhas=${it.lineCount}, altura=${it.didOverflowHeight}, largura=${it.didOverflowWidth}"
                },layouts.isNotEmpty() && layouts.none {it.hasVisualOverflow})
            }
            compose.onNodeWithText("Minha rotina").performScrollTo().performClick()
            compose.onNodeWithText("Início").assertIsDisplayed().performClick()
            compose.onNodeWithText("Minha rotina").performScrollTo().assertIsDisplayed()
        } finally {
            instrumentation.runOnMainSync {models.clear()}
            if(previous!=null)app.profile.select(previous) else app.deviceProfile.edit {it.remove(stringPreferencesKey("role"))}
        }
    }
}
