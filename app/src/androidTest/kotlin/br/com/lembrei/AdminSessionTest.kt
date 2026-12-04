package br.com.lembrei

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AdminSessionTest {
    @Test fun expiresVisibleSessionAndCancelsOldDeadlineAfterRenewal() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LembreiApp
        val model = MainViewModel(app)
        try {
            model.authenticateAdmin()
            runCurrent()
            advanceTimeBy(299_999)
            runCurrent()
            assertTrue(model.adminUnlocked.value)
            advanceTimeBy(1)
            runCurrent()
            assertFalse("Expired session must hide administrative data", model.adminUnlocked.value)
            model.authenticateAdmin()
            runCurrent()
            advanceTimeBy(100_000)
            model.authenticateAdmin()
            runCurrent()
            advanceTimeBy(200_000)
            runCurrent()
            assertTrue("Previous deadline must not lock a renewed session", model.adminUnlocked.value)
            advanceTimeBy(100_000)
            runCurrent()
            assertFalse(model.adminUnlocked.value)
        } finally {
            model.lockAdmin()
            Dispatchers.resetMain()
        }
    }
}
