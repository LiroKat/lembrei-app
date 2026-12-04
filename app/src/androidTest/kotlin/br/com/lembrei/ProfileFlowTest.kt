package br.com.lembrei

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.preferences.core.edit
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.data.deviceProfile
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ProfileFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun unconfiguredTestDevice(): Unit = runBlocking {
        InstrumentationRegistry.getInstrumentation().targetContext.deviceProfile.edit { it.clear() }
    }

    @Test fun firstLaunchAsksRoleAndUserChoiceSurvivesActivityRecreation() {
        compose.onNodeWithText("Como este aparelho será usado?").assertExists()
        compose.onNodeWithText("Sou usuária").performClick()
        compose.onNodeWithText("Minha rotina").assertExists()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Minha rotina").assertExists()
        compose.onNodeWithText("Como este aparelho será usado?").assertDoesNotExist()
    }
}
