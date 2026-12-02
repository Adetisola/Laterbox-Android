package com.laterbox.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = UnconfinedTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) {
        var lastError: IllegalStateException? = null
        repeat(6) { attempt ->
            try {
                Dispatchers.setMain(testDispatcher)
                return
            } catch (e: IllegalStateException) {
                lastError = e
                if (attempt < 5) {
                    Thread.sleep(25L)
                }
            }
        }
        throw lastError ?: IllegalStateException("Unable to set Main dispatcher")
    }

    override fun finished(description: Description) {
        try {
            Dispatchers.resetMain()
        } catch (_: IllegalStateException) {
            // Guard against concurrent reset during teardown if background coroutines are still settling
        }
    }
}
