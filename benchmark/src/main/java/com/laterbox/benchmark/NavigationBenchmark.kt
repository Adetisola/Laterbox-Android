package com.laterbox.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures frame timing and transition responsiveness across primary tabs,
 * contextual Watch -> Downloads / Watchlist destinations, and deep-link entry.
 */
@OptIn(ExperimentalMetricApi::class)
@LargeTest
@RunWith(AndroidJUnit4::class)
class NavigationBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun primaryAndContextualNavigation() = benchmarkRule.measureRepeated(
        packageName = BenchmarkNavigationHelper.TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            BenchmarkNavigationHelper.dismissOnboardingIfPresent(this)
        }
    ) {
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_inbox")
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_watch")

        device.wait(Until.findObject(By.res("docked_bottom_bar_action_watchlist")), 3_000L)?.click()
        device.waitForIdle()

        device.wait(Until.findObject(By.res("docked_bottom_bar_action_downloads")), 3_000L)?.click()
        device.waitForIdle()

        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_profile")
        BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_home")
    }

    @Test
    fun deepLinkToTitleDetail() = benchmarkRule.measureRepeated(
        packageName = BenchmarkNavigationHelper.TARGET_PACKAGE,
        metrics = listOf(
            FrameTimingMetric(),
            TraceSectionMetric("Laterbox.DeepLinkResolve", TraceSectionMetric.Mode.First)
        ),
        compilationMode = CompilationMode.Partial(),
        startupMode = StartupMode.COLD,
        iterations = 5
    ) {
        pressHome()
        BenchmarkNavigationHelper.launchTitleDeepLink(this)
    }
}
