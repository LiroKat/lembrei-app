package br.com.lembrei

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.domain.tutorials
import br.com.lembrei.ui.TutorialImageContent
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

class TutorialImageContentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changingVersionRemovesPreviousImageAndShowsManualHelp() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val drawable = context.resources.getIdentifier("tutorial_fixture", "drawable", context.packageName)
        assertNotEquals(0, drawable)
        val guide = tutorials.first { it.id == "find" }
        val approved = ReviewedTutorialImage(guide.id, guide.version, 0, guide.externalPackage, 42, drawable,
            "Figura sintética de teste", "Passo de teste")
        var build by mutableLongStateOf(42)
        var images by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                TutorialImageContent(guide.reviewedImage(0, guide.externalPackage, build, listOf(approved)), images)
            }
        }
        compose.onNodeWithContentDescription(approved.description).assertIsDisplayed()
        compose.runOnIdle { images = false }
        compose.onNodeWithContentDescription(approved.description).assertDoesNotExist()
        compose.runOnIdle { images = true; build++ }
        compose.onNodeWithContentDescription(approved.description).assertDoesNotExist()
        compose.onNodeWithText("precisa de revisão", substring = true).assertIsDisplayed()
    }
}
