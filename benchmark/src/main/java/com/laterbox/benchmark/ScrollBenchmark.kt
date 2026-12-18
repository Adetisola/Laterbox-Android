package com.laterbox.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@LargeTest
@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun scrollHomeFeed() = benchmarkRule.measureRepeated(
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
        BenchmarkNavigationHelper.scrollHomeFeed(this)
    }

    @Test
    fun scrollInboxFeed() = benchmarkRule.measureRepeated(
        packageName = BenchmarkNavigationHelper.TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            BenchmarkNavigationHelper.dismissOnboardingIfPresent(this)
            BenchmarkNavigationHelper.selectDockTab(this, "docked_bottom_bar_inbox")
        }
    ) {
        BenchmarkNavigationHelper.scrollInboxFeed(this)
    }

    @Test
    fun scrollMoviesHomeFeedNoCompilation() = scrollMoviesFeed(CompilationMode.None())

    @Test
    fun scrollMoviesHomeFeed() = scrollMoviesFeed(CompilationMode.Partial())

    private fun scrollMoviesFeed(compilationMode: CompilationMode) = benchmarkRule.measureRepeated(
        packageName = BenchmarkNavigationHelper.TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilationMode,
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            BenchmarkNavigationHelper.navigateToMoviesHome(this)
        }
    ) {
        BenchmarkNavigationHelper.scrollMoviesHome(this)
    }
}
