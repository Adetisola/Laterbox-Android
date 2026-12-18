package com.laterbox.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@LargeTest
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartupNoCompilation() = startup(CompilationMode.None(), StartupMode.COLD)

    @Test
    fun coldStartupBaselineProfile() = startup(
        CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
        StartupMode.COLD
    )

    @Test
    fun warmStartupBaselineProfile() = startup(
        CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require),
        StartupMode.WARM
    )

    private fun startup(
        compilationMode: CompilationMode,
        startupMode: StartupMode
    ) = benchmarkRule.measureRepeated(
        packageName = BenchmarkNavigationHelper.TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilationMode,
        startupMode = startupMode,
        iterations = 5
    ) {
        pressHome()
        startActivityAndWait()
        BenchmarkNavigationHelper.dismissOnboardingIfPresent(this)
    }
}
