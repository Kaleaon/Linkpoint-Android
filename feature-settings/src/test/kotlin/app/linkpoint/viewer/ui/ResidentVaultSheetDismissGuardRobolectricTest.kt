package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ResidentStoreGroupSummary
import app.linkpoint.viewer.data.ResidentVaultPreview
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResidentVaultSheetDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun unlockResidentVaultSheet_blocksDismissWhileUnlocking_andAllowsWhenIdle() {
        var unlocking by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UnlockResidentVaultSheet(
                        unlockError = null,
                        unlocking = unlocking,
                        buttonShape = RoundedCornerShape(8.dp),
                        onDismiss = { dismissCount++ },
                        onUnlock = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_backup_vault_unlock_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_backup_restore_unlock_cancel_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        // Swipe-down gesture must be vetoed by the guarded SheetState while unlocking.
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()
        assertEquals("Swipe-down must not dismiss UnlockResidentVaultSheet while unlocking", 0, dismissCount)

        // Back / Escape key must be vetoed while unlocking.
        val _ = composeRule.onNodeWithTag("settings_backup_vault_unlock_sheet").performKeyInput {
            pressKey(Key.Back)
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals("Back/Escape must not dismiss UnlockResidentVaultSheet while unlocking", 0, dismissCount)

        // Once idle, Cancel becomes enabled and dismisses cleanly.
        composeRule.runOnUiThread { unlocking = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_backup_restore_unlock_cancel_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("Cancel must dismiss UnlockResidentVaultSheet once idle", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun restoreResidentVaultSheet_blocksDismissWhileRestoring_andAllowsWhenIdle() {
        var restoring by mutableStateOf(true)
        var dismissCount = 0
        val preview = ResidentVaultPreview(
            exportedAtUtc = "2027-01-01T00:00:00Z",
            appVersion = "1.0.0",
            settingsDocument = null,
            storeGroups = mapOf(
                ResidentStoreGroup.CHAT_SOCIAL to ResidentStoreGroupSummary(
                    group = ResidentStoreGroup.CHAT_SOCIAL,
                    fileCount = 3,
                    totalBytes = 4096L,
                ),
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RestoreResidentVaultSheet(
                        preview = preview,
                        selectedCategories = emptySet<SettingsCategory>(),
                        onSelectedCategoriesChange = {},
                        selectedStoreGroups = setOf(ResidentStoreGroup.CHAT_SOCIAL),
                        onSelectedStoreGroupsChange = {},
                        restoring = restoring,
                        buttonShape = RoundedCornerShape(8.dp),
                        onDismiss = { dismissCount++ },
                        onConfirmRestore = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_backup_restore_preview_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Cancel").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()
        assertEquals("Swipe-down must not dismiss RestoreResidentVaultSheet while restoring", 0, dismissCount)

        val _ = composeRule.onNodeWithTag("settings_backup_restore_preview_sheet").performKeyInput {
            pressKey(Key.Back)
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals("Back/Escape must not dismiss RestoreResidentVaultSheet while restoring", 0, dismissCount)

        composeRule.runOnUiThread { restoring = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Cancel").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("Cancel must dismiss RestoreResidentVaultSheet once idle", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun unlockResidentVaultSheet_remainsReachableAtCompactLandscape2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UnlockResidentVaultSheet(
                        unlockError = null,
                        unlocking = false,
                        buttonShape = RoundedCornerShape(8.dp),
                        onDismiss = {},
                        onUnlock = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val inputBounds = composeRule.onNodeWithTag("settings_backup_restore_passphrase_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected passphrase input to have positive height at 640x360dp 2.0x text scale, got ${inputBounds.height}",
            inputBounds.height > 0.dp,
        )
        val _ = composeRule.onNodeWithTag("settings_backup_restore_unlock_button")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
