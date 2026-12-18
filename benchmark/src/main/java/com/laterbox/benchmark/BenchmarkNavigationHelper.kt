package com.laterbox.benchmark

import android.content.Intent
import android.net.Uri
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

internal object BenchmarkNavigationHelper {
    const val TARGET_PACKAGE = "com.laterbox.app"
    const val DEFAULT_TIMEOUT_MS = 15_000L

    fun dismissOnboardingIfPresent(scope: MacrobenchmarkScope) {
        val device = scope.device
        val skip = device.wait(Until.findObject(By.text("Skip")), 2_000L)
        if (skip != null) {
            skip.click()
            device.waitForIdle()
        }
    }

    fun selectDockTab(scope: MacrobenchmarkScope, tag: String) {
        val device = scope.device
        val tab = device.wait(Until.findObject(By.res(tag)), DEFAULT_TIMEOUT_MS)
            ?: error("Dock tab '$tag' not found on screen")
        tab.click()
        device.waitForIdle()
    }

    fun navigateToMoviesHome(scope: MacrobenchmarkScope) {
        val device = scope.device
        dismissOnboardingIfPresent(scope)

        if (device.findObject(By.res("movies_home_screen")) == null) {
            val watchTab = device.wait(Until.findObject(By.res("docked_bottom_bar_watch")), 4_000L)
            if (watchTab != null) {
                watchTab.click()
            } else {
                val intent = Intent().apply {
                    setClassName(TARGET_PACKAGE, "com.laterbox.app.MainActivity")
                    putExtra("com.laterbox.app.extra.OPEN_DESTINATION", "movies")
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                scope.startActivityAndWait(intent)
            }
        }

        device.wait(Until.hasObject(By.res("movies_home_list")), DEFAULT_TIMEOUT_MS)
        device.waitForIdle()
    }

    fun scrollHomeFeed(scope: MacrobenchmarkScope) {
        val device = scope.device
        val feedList = device.wait(Until.findObject(By.res("home_feed_list")), DEFAULT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.scrollable(true)), DEFAULT_TIMEOUT_MS)
            ?: error("home_feed_list not found on Home screen")
        feedList.setGestureMargin(device.displayWidth / 8)
        feedList.fling(Direction.DOWN)
        device.waitForIdle()
        feedList.fling(Direction.UP)
        device.waitForIdle()
    }

    fun scrollInboxFeed(scope: MacrobenchmarkScope) {
        val device = scope.device
        val inboxList = device.wait(Until.findObject(By.scrollable(true)), DEFAULT_TIMEOUT_MS)
            ?: error("Scrollable Inbox list not found")
        inboxList.setGestureMargin(device.displayWidth / 8)
        inboxList.fling(Direction.DOWN)
        device.waitForIdle()
        inboxList.fling(Direction.UP)
        device.waitForIdle()
    }

    fun scrollMoviesHome(scope: MacrobenchmarkScope) {
        val device = scope.device
        val feedList = device.wait(Until.findObject(By.res("movies_home_list")), DEFAULT_TIMEOUT_MS)
            ?: error("movies_home_list not found; ensure Movies & TV feed loaded on target device")
        feedList.setGestureMargin(device.displayWidth / 8)
        feedList.fling(Direction.DOWN)
        device.waitForIdle()
        feedList.fling(Direction.DOWN)
        device.waitForIdle()
        feedList.fling(Direction.UP)
        device.waitForIdle()
    }

    fun openFirstMovieDetailFromSearch(scope: MacrobenchmarkScope) {
        val device = scope.device
        val searchBtn = device.wait(Until.findObject(By.res("movies_search_button")), DEFAULT_TIMEOUT_MS)
            ?: error("movies_search_button not found on Movies home")
        searchBtn.click()

        device.wait(Until.hasObject(By.res("movies_catalogue_screen")), DEFAULT_TIMEOUT_MS)
        val firstCard = device.wait(
            Until.findObject(By.res(Pattern.compile("movie_card_.*"))),
            DEFAULT_TIMEOUT_MS
        ) ?: error("No movie_card_* rendered in search/catalogue grid")
        firstCard.click()

        device.wait(Until.hasObject(By.res("movie_detail_list")), DEFAULT_TIMEOUT_MS)
        device.waitForIdle()
    }

    fun launchTitleDeepLink(scope: MacrobenchmarkScope, titleId: String = "10001") {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://laterbox.xyz/movie/$titleId")).apply {
            setPackage(TARGET_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        scope.startActivityAndWait(intent)
        scope.device.wait(Until.hasObject(By.res("movie_detail_list")), DEFAULT_TIMEOUT_MS)
        scope.device.waitForIdle()
    }
}
