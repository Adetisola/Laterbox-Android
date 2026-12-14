package com.laterbox.app.festive

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.laterbox.app.ui.components.DockedNavDestination
import com.laterbox.app.ui.components.LaterboxBrandedTopBar
import com.laterbox.app.ui.components.LaterboxDockedBottomBar
import com.laterbox.app.ui.components.LaterboxIconButton
import com.laterbox.app.ui.components.LaterboxIcons
import com.laterbox.app.ui.components.LaterboxPrimaryTopBar
import com.laterbox.app.ui.inbox.InboxScreen
import com.laterbox.app.ui.inbox.InboxUiState
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34])
class FestiveChromeRefinementTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun activeChristmasState(): FestiveExperienceState = FestiveExperienceState(
        isFestiveActive = true,
        isWinterAtmosphereActive = true,
        isSnowEnabled = true,
        snowIntensity = 35,
        isFrostedHeaderEnabled = true,
        isFrostedDockEnabled = true,
        isSantaHatEnabled = true,
        isChristmasGreetingActive = true,
    )

    @Test
    fun topHeader_blocksBackgroundTaps_whilePreservingNestedActionButtons() {
        var backgroundClicks = 0
        var settingsClicks = 0
        var assistantClicks = 0

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides activeChristmasState(),
                    LocalFestiveSurfaceActive provides true,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Full-size clickable surface directly behind the floating top header
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("underlying_header_target")
                                .clickable { backgroundClicks++ }
                        )
                        LaterboxPrimaryTopBar(
                            title = "Home",
                            translucent = true,
                            onAssistantClick = { assistantClicks++ },
                            onSettingsClick = { settingsClicks++ },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .testTag("test_primary_top_bar")
                        )
                    }
                }
            }
        }

        // Tap an empty region in the center of the top header -> must NOT reach background target
        composeRule.onNodeWithTag("test_primary_top_bar").performTouchInput {
            click(Offset(width * 0.48f, height * 0.5f))
        }
        composeRule.waitForIdle()
        assertEquals("Empty header tap must not leak through to underlying content", 0, backgroundClicks)

        // Nested header action buttons must still receive clicks cleanly
        composeRule.onNodeWithTag("top_bar_assistant_button").performClick()
        composeRule.onNodeWithTag("top_bar_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, assistantClicks)
        assertEquals(1, settingsClicks)
        assertEquals(0, backgroundClicks)
    }

    @Test
    fun brandedTopBar_blocksBackgroundTaps_andPreservesCustomActions() {
        var backgroundClicks = 0
        var searchClicks = 0

        composeRule.setContent {
            LaterboxTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides activeChristmasState(),
                    LocalFestiveSurfaceActive provides true,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { backgroundClicks++ }
                        )
                        LaterboxBrandedTopBar(
                            translucent = true,
                            modifier = Modifier.align(Alignment.TopCenter),
                        ) {
                            LaterboxIconButton(
                                iconRes = LaterboxIcons.Search,
                                contentDescription = "Search Watch",
                                onClick = { searchClicks++ },
                                modifier = Modifier.testTag("branded_search_action")
                            )
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("laterbox_branded_top_bar").performTouchInput {
            click(Offset(width * 0.52f, height * 0.5f))
        }
        composeRule.waitForIdle()
        assertEquals(0, backgroundClicks)

        composeRule.onNodeWithTag("branded_search_action").performClick()
        composeRule.waitForIdle()
        assertEquals(1, searchClicks)
        assertEquals(0, backgroundClicks)
    }

    @Test
    fun bottomDock_blocksBackgroundTaps_whilePreservingNavigationItems() {
        var backgroundClicks = 0
        var selectedDestination by mutableStateOf(DockedNavDestination.HOME)

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides activeChristmasState(),
                    LocalFestiveSurfaceActive provides true,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Clickable card positioned directly behind the bottom dock
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("underlying_dock_target")
                                .clickable { backgroundClicks++ }
                        )
                        LaterboxDockedBottomBar(
                            currentDestination = selectedDestination,
                            onDestinationSelected = { selectedDestination = it },
                            ownNavigationBarInsets = false,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        // Tap the outer padding strip / edge of the dock -> must NOT activate underlying target
        composeRule.onNodeWithTag("laterbox_docked_bottom_bar").performTouchInput {
            click(Offset(2f, height * 0.5f))
        }
        composeRule.waitForIdle()
        assertEquals("Empty dock tap must not leak through to underlying content", 0, backgroundClicks)

        // Tap a real dock navigation item -> must still navigate normally
        composeRule.onNodeWithContentDescription("Inbox").performClick()
        composeRule.waitForIdle()
        assertEquals(DockedNavDestination.INBOX, selectedDestination)
        assertEquals(0, backgroundClicks)
    }

    @Test
    fun christmasHat_isPositionedOnUpperLeftOfBrandMark_withLeftLeaningPlacement() {
        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides activeChristmasState(),
                    LocalFestiveSurfaceActive provides true,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        FestiveLaterboxBrandMark(
                            markSize = 40.dp,
                            cornerRadius = 10.dp,
                        )
                    }
                }
            }
        }

        val markBounds = composeRule.onNodeWithTag("laterbox_brand_mark").getUnclippedBoundsInRoot()
        val hatBounds = composeRule.onNodeWithTag("festive_christmas_hat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val markCenterX = (markBounds.left + markBounds.right) / 2
        val hatCenterX = (hatBounds.left + hatBounds.right) / 2

        assertTrue(
            "Hat should sit on the upper-left side (hatLeft=${hatBounds.left}, markLeft=${markBounds.left})",
            hatBounds.left <= markBounds.left
        )
        assertTrue(
            "Hat center should lean left of logo center (hatCenterX=$hatCenterX, markCenterX=$markCenterX)",
            hatCenterX < markCenterX
        )
        assertTrue(
            "Hat should sit above the top edge of the logo (hatTop=${hatBounds.top}, markTop=${markBounds.top})",
            hatBounds.top < markBounds.top
        )
    }

    @Test
    fun snowParticlePool_isDeterministic_andHasSubtleNaturalShapeVariation() {
        val poolA = buildDeterministicSnowPool()
        val poolB = buildDeterministicSnowPool()
        assertEquals(78, poolA.size)
        assertEquals(poolA, poolB)

        val circleCount = poolA.count { it.shape == SnowParticleShape.CIRCLE }
        val ovalCount = poolA.count { it.shape == SnowParticleShape.OVAL }
        val blobCount = poolA.count { it.shape == SnowParticleShape.SOFT_BLOB }

        assertTrue("Most snow particles should remain circular (circles=$circleCount)", circleCount >= 40)
        assertTrue("A minority of particles should be subtle ovals (ovals=$ovalCount)", ovalCount in 6..28)
        assertTrue("A small minority should be soft organic blobs (blobs=$blobCount)", blobCount in 3..20)
        assertEquals(poolA.size, circleCount + ovalCount + blobCount)
    }

    @Test
    fun lightAndDarkThemes_renderFestiveHeaderDockSnowAndToggleCleanly() {
        var isDark by mutableStateOf(true)
        var festiveActive by mutableStateOf(true)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LaterboxTheme(darkTheme = isDark) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides if (festiveActive) activeChristmasState() else FestiveExperienceState(),
                    LocalFestiveSurfaceActive provides festiveActive,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FestiveSnowfallLayer(intensity = if (festiveActive) 35 else 0)
                        LaterboxBrandedTopBar(
                            translucent = true,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                        LaterboxDockedBottomBar(
                            currentDestination = DockedNavDestination.HOME,
                            onDestinationSelected = {},
                            ownNavigationBarInsets = false,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        // Dark + Festive ON (advance multiple animation frames to exercise snowfall drawing)
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.onNodeWithTag("festive_snowfall_layer").assertIsDisplayed()
        composeRule.onNodeWithTag("festive_christmas_hat").assertIsDisplayed()
        composeRule.onNodeWithTag("laterbox_branded_top_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("laterbox_docked_bottom_bar").assertIsDisplayed()

        // Light + Festive ON
        isDark = false
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.onNodeWithTag("festive_snowfall_layer").assertIsDisplayed()
        composeRule.onNodeWithTag("festive_christmas_hat").assertIsDisplayed()

        // Light + Festive OFF -> cleanly removes snowfall and hat without modifier/layout crash
        festiveActive = false
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.onNodeWithTag("laterbox_branded_top_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("laterbox_docked_bottom_bar").assertIsDisplayed()

        // Dark + Festive ON again
        isDark = true
        festiveActive = true
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.onNodeWithTag("festive_christmas_hat").assertIsDisplayed()
    }

    @Test
    fun inboxHeader_appliesFestiveFrost_andPreservesSearchAndArchiveActions() {
        var archiveClicks = 0

        composeRule.setContent {
            LaterboxTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalFestiveExperienceState provides activeChristmasState(),
                    LocalFestiveSurfaceActive provides true,
                ) {
                    InboxScreen(
                        uiState = InboxUiState(
                            links = emptyList(),
                            isLoading = false,
                            hasCompletedOnboarding = true,
                        ),
                        onSearchQueryChange = {},
                        onClearSearch = {},
                        onFilterContentType = {},
                        onFilterDateRange = {},
                        onLinkClick = {},
                        onQuickOpenClick = {},
                        onAddLinkClick = {},
                        onSettingsClick = {},
                        onToggleViewMode = {},
                        onRefresh = {},
                        onCompleteOnboarding = {},
                        onToggleRead = {},
                        onArchive = {},
                        onDelete = {},
                        onMenuClick = {},
                        onOpenArchive = { archiveClicks++ },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("inbox_frosted_header").assertIsDisplayed()
        composeRule.onNodeWithTag("festive_christmas_hat").assertIsDisplayed()

        // Tap empty area of Inbox floating frosted header -> should not crash or trigger archive
        composeRule.onNodeWithTag("inbox_frosted_header").performTouchInput {
            click(Offset(width * 0.55f, height * 0.5f))
        }
        composeRule.waitForIdle()
        assertEquals(0, archiveClicks)

        // Search toggle & Archive action inside Inbox frosted header must remain clickable
        composeRule.onNodeWithTag("inbox_header_search_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_header_archive_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, archiveClicks)
    }
}
