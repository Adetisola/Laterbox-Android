package com.laterbox.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures frame timing (P50/P90/P95/P99 & frame overrun) across LaterboxDockedBottomBar
 * primary-tab selection and Watch/Inbox contextual cluster expansion and collapse.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class DockBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun dockTransitionsNoCompilation() = measureDockTransitions(CompilationMode.None())

    @Test
    fun dockTransitionsWithProfile() = measureDockTransitions(CompilationMode.Partial())

    private fun measureDockTransitions(compilationMode: CompilationMode) = benchmarkRule.measureRepeated(
        packageName = BenchmarkNavigationHelper.TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilationMode,
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            BenchmarkNavigationHelper.dismissOnboardingIfPresent(this)
            BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_home")
        }
    ) {
        // Home -> Watch (expands Downloads + Watchlist contextual cluster)
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_watch")
        device.wait(Until.hasObject(By.res("docked_bottom_bar_action_watchlist")), 3_000L)

        // Watch -> Inbox (collapses Watch cluster, expands Inbox Downloads cluster)
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_inbox")
        device.wait(Until.hasObject(By.res("docked_bottom_bar_action_downloads")), 3_000L)

        // Inbox -> Profile (collapses Inbox cluster)
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_profile")

        // Profile -> Home
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_home")
    }
}
