package com.laterbox.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Generates device-calibrated Baseline Profiles on Samsung Galaxy A02s (SM-A025F)
 * via `./tools/perf/run_a02s_benchmarks.sh --generate-profile`.
 *
 * Covers the current dock-based navigation architecture and primary user journeys:
 * 1. Cold application startup & Home rendering/scroll
 * 2. Primary-tab navigation (Home -> Inbox -> Watch -> Profile -> Home)
 * 3. Contextual dock expansion/collapse (Inbox Downloads, Watch Downloads & Watchlist)
 * 4. Watch discovery & horizontal/vertical rail scrolling
 * 5. Search -> Title detail -> Back navigation
 * 6. Collections & playback entry when available on device
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        val targetPackage = androidx.test.platform.app.InstrumentationRegistry
            .getArguments()
            .getString("targetAppId")
            ?: "com.laterbox.app"

        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = true
        ) {
            pressHome()
            startActivityAndWait()
            dismissOnboardingIfPresent()
            scrollHomeIfVisible()
            exerciseInboxAndContextualDownloads()
            navigateAndScrollWatch(targetPackage)
            exerciseWatchContextualDestinations()
            openDetailAndReturnIfAvailable()
            visitProfileAndCollectionsIfAvailable()
        }
    }

    private fun MacrobenchmarkScope.dismissOnboardingIfPresent() {
        val skip = device.wait(Until.findObject(By.text("Skip")), 2_000L)
        if (skip != null) {
            skip.click()
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.scrollHomeIfVisible() {
        val homeList = device.wait(Until.findObject(By.res("home_feed_list")), 4_000L)
            ?: device.findObject(By.scrollable(true))
        if (homeList != null) {
            homeList.setGestureMargin(device.displayWidth / 8)
            homeList.fling(Direction.DOWN)
            device.waitForIdle()
            homeList.fling(Direction.UP)
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.exerciseInboxAndContextualDownloads() {
        val inboxTab = device.wait(Until.findObject(By.res("docked_bottom_bar_inbox")), 4_000L)
            ?: return
        inboxTab.click()
        device.waitForIdle()
        val inboxList = device.wait(Until.findObject(By.scrollable(true)), 2_000L)
        if (inboxList != null) {
            inboxList.setGestureMargin(device.displayWidth / 8)
            inboxList.fling(Direction.DOWN)
            device.waitForIdle()
            inboxList.fling(Direction.UP)
            device.waitForIdle()
        }
        val downloadsAction = device.wait(Until.findObject(By.res("docked_bottom_bar_action_downloads")), 2_000L)
        if (downloadsAction != null) {
            downloadsAction.click()
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.navigateAndScrollWatch(targetPackage: String) {
        val watchTab = device.wait(Until.findObject(By.res("docked_bottom_bar_watch")), 4_000L)
        if (watchTab != null) {
            watchTab.click()
            device.waitForIdle()
        } else if (device.findObject(By.res("movies_home_screen")) == null) {
            val intent = Intent().apply {
                setClassName(targetPackage, "com.laterbox.app.MainActivity")
                putExtra("com.laterbox.app.extra.OPEN_DESTINATION", "movies")
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivityAndWait(intent)
        }

        val feedList = device.wait(Until.findObject(By.res("movies_home_list")), 15_000L)
        if (feedList != null) {
            feedList.setGestureMargin(device.displayWidth / 8)
            feedList.fling(Direction.DOWN)
            device.waitForIdle()
            feedList.fling(Direction.UP)
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.exerciseWatchContextualDestinations() {
        val watchlistAction = device.wait(Until.findObject(By.res("docked_bottom_bar_action_watchlist")), 2_000L)
        if (watchlistAction != null) {
            watchlistAction.click()
            device.waitForIdle()
            device.wait(Until.findObject(By.res("docked_bottom_bar_watch")), 2_000L)?.click()
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.openDetailAndReturnIfAvailable() {
        val searchBtn = device.wait(Until.findObject(By.res("movies_search_button")), 5_000L)
            ?: return
        searchBtn.click()
        if (!device.wait(Until.hasObject(By.res("movies_catalogue_screen")), 10_000L)) return
        val firstCard = device.wait(
            Until.findObject(By.res(Pattern.compile("movie_card_.*"))),
            10_000L
        ) ?: return
        firstCard.click()
        if (device.wait(Until.hasObject(By.res("movie_detail_list")), 10_000L)) {
            device.waitForIdle()
            // Exercise primary play CTA when available to compile playback shell paths
            val playBtn = device.findObject(By.res("detail_watch_now_button"))
                ?: device.findObject(By.text("Watch Now"))
            if (playBtn != null) {
                playBtn.click()
                device.waitForIdle()
                device.pressBack()
                device.waitForIdle()
            }
            device.pressBack()
            device.waitForIdle()
        }
        device.pressBack()
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.visitProfileAndCollectionsIfAvailable() {
        val profileTab = device.wait(Until.findObject(By.res("docked_bottom_bar_profile")), 3_000L)
            ?: return
        profileTab.click()
        device.waitForIdle()
        val collectionsBtn = device.wait(Until.findObject(By.text("Collections")), 2_000L)
        if (collectionsBtn != null) {
            collectionsBtn.click()
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
        device.wait(Until.findObject(By.res("docked_bottom_bar_home")), 2_000L)?.click()
        device.waitForIdle()
    }
}
