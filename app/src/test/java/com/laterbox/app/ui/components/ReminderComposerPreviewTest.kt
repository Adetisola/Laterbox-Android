package com.laterbox.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.laterbox.app.data.preferences.UserPreferences
import com.laterbox.app.ui.settings.RemindersAiSettingsScreen
import com.laterbox.app.ui.settings.SettingsScreen
import com.laterbox.app.ui.theme.LaterboxTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31], qualifiers = "w360dp-h800dp-xhdpi")
class ReminderComposerPreviewTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Suppress("UNCHECKED_CAST")
    private fun findTopRootView(): View {
        return try {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wmg = wmgClass.getMethod("getInstance").invoke(null)
            val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
            val views = viewsField.get(wmg) as? List<View>
            views?.lastOrNull { it.width > 0 && it.height > 0 } ?: composeTestRule.activity.window.decorView
        } catch (_: Exception) {
            composeTestRule.activity.window.decorView
        }
    }

    private fun maybeSaveVisual(name: String) {
        if (System.getProperty("laterbox.captureVisuals") != "true") return
        val outDir = File("/home/antigravity/.gemini/jetski/brain/v1/default/jetski_remote_agents_3p_devbox/4e556fd7-5b95-4027-bf0b-11f52a4223dc/scratch/visual_f")
        outDir.mkdirs()
        composeTestRule.waitForIdle()
        val view = findTopRootView()
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        FileOutputStream(File(outDir, "$name.png")).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
    }

    @Test
    fun customReminderPickerDialog_updatesLiveNotificationPreviewAcrossPresetsAndContexts() {
        var contextType by mutableStateOf(ReminderContext.LINK)
        var itemTitle by mutableStateOf<String?>("Compose Performance Deep Dive")

        composeTestRule.setContent {
            LaterboxTheme {
                CustomReminderPickerDialog(
                    initialTimestamp = null,
                    contextType = contextType,
                    itemTitle = itemTitle,
                    onDismissRequest = {},
                    onConfirm = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("reminder_notification_preview").assertIsDisplayed()
        composeTestRule.onNodeWithText("Compose Performance Deep Dive").assertIsDisplayed()
        composeTestRule.onNodeWithText("Laterbox ·", substring = true).assertIsDisplayed()

        composeTestRule.onNodeWithText("Tomorrow").performClick()
        composeTestRule.onNodeWithText("9:00 AM").performClick()
        composeTestRule.onNodeWithTag("reminder_scheduled_summary")
            .assertIsDisplayed()
            .assertTextContains("9:00 AM", substring = true)
        maybeSaveVisual("reminder_composer_link_a02s")

        composeTestRule.onNodeWithText("8:00 PM").performClick()
        composeTestRule.onNodeWithTag("reminder_scheduled_summary")
            .assertIsDisplayed()
            .assertTextContains("8:00 PM", substring = true)

        composeTestRule.runOnIdle {
            contextType = ReminderContext.MOVIE
            itemTitle = null
        }
        composeTestRule.onNodeWithText("Time to watch your saved movie").assertIsDisplayed()
    }

    @Test
    fun customReminderPickerDialog_handlesLargeFontScaleWithoutClipping() {
        composeTestRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                LaterboxTheme {
                    CustomReminderPickerDialog(
                        initialTimestamp = null,
                        contextType = ReminderContext.TV_SERIES,
                        itemTitle = "Severance Season 2 Premiere",
                        onDismissRequest = {},
                        onConfirm = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("reminder_notification_preview").assertIsDisplayed()
        composeTestRule.onNodeWithText("Severance Season 2 Premiere").assertIsDisplayed()
        composeTestRule.onNodeWithText("Set Reminder").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
        maybeSaveVisual("reminder_composer_font15_a02s")
    }

    @Test
    fun remindersSettings_andStarterGuide_exposeUpdatedAssistantCopyAndEntryPoint() {
        var starterGuideClicked = false
        var showSettingsHome by mutableStateOf(false)

        composeTestRule.setContent {
            LaterboxTheme {
                if (!showSettingsHome) {
                    RemindersAiSettingsScreen(
                        preferences = UserPreferences(smartRemindersEnabled = true, assistantEnabled = true),
                        onSmartRemindersEnabledChange = {},
                        onMorningEveningEnabledChange = {},
                        onMorningTimeChange = { _, _ -> },
                        onEveningTimeChange = { _, _ -> },
                        onWeekendRoundupEnabledChange = {},
                        onWeekendRoundupTimeChange = { _, _ -> },
                        onDailyDigestEnabledChange = {},
                        onDailyDigestTimeChange = { _, _ -> },
                        onDailyDigestWeekdaysOnlyChange = {},
                        onCustomScheduleEnabledChange = {},
                        onCustomScheduleDaysChange = {},
                        onCustomScheduleTimeChange = { _, _ -> },
                        onSmartReminderPersistenceChange = {},
                        aiConnectionStatus = null,
                        onTestAiConnection = {},
                        onSendTestSmartDigest = { true },
                        onBackClick = {}
                    )
                } else {
                    SettingsScreen(
                        preferences = UserPreferences(),
                        onThemeModeChange = {},
                        onNavigateToAppearanceProfile = {},
                        onNavigateToRemindersAi = {},
                        onNavigateToCaptureShortcuts = {},
                        onNavigateToReadingBehavior = {},
                        onNavigateToMediaDownloads = {},
                        onNavigateToDataStorage = {},
                        onBackClick = {},
                        onOpenStarterGuide = { starterGuideClicked = true }
                    )
                }
            }
        }

        composeTestRule.onNodeWithText(
            "Enable conversational Assistant access from the dock bar, articles, movies & shows, collections, and transcripts"
        ).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("floating Message bar", substring = true).assertDoesNotExist()
        maybeSaveVisual("reminders_ai_settings_a02s")

        composeTestRule.runOnIdle { showSettingsHome = true }
        composeTestRule.onNodeWithTag("settings_category_starter_guide")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(starterGuideClicked)
    }
}
