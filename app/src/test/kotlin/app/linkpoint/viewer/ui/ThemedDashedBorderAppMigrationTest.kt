package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ThemedDashedBorderAppMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun readAppUiSource(fileName: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
        )
        return candidates.first { it.isFile }.readText()
    }

    @Test
    fun teleportRecoveryAndSystemDialogMetadataUseThemedDashedBorderWithoutHardcodedOneDpStrokes() {
        val teleportSource = readAppUiSource("TeleportRecoverySheet.kt")
        assertTrue(
            "TeleportRecoverySheet.kt must use Modifier.themedDashedBorder for target pill",
            teleportSource.contains(".themedDashedBorder("),
        )
        assertFalse(
            "TeleportRecoverySheet.kt must not hardcode 1.dp.toPx() target pill stroke",
            teleportSource.contains("val strokePx = 1.dp.toPx()"),
        )

        val dialogSource = readAppUiSource("SystemDialogSheetHost.kt")
        assertTrue(
            "SystemDialogSheetHost.kt must use Modifier.themedDashedBorder for SystemDialogMetadataBox",
            dialogSource.contains(".themedDashedBorder("),
        )
        assertFalse(
            "SystemDialogSheetHost.kt must not hardcode 1.dp.toPx() metadata box stroke",
            dialogSource.contains("val strokeWidthPx = 1.dp.toPx()"),
        )
    }

    @Test
    fun teleportRecoverySheetAndSystemDialogMetadataBoxComposeInTerminalHighContrast() {
        val failedTeleport = TeleportSessionState(
            phase = TeleportPhase.FAILED,
            destination = "Ahern (128, 128, 24)",
            regionName = "Ahern",
            reasonCode = "TRANSFER_TIMEOUT",
            error = "Region did not respond.",
            attemptId = 1L,
        )
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = true,
            ) {
                TeleportRecoverySheet(
                    teleport = failedTeleport,
                    accountMaturity = AccountMaturityState(),
                    hideLocation = false,
                    canSkipAndRetryLater = false,
                    onRetry = {},
                    onTeleportHome = {},
                    onDismiss = {},
                    onCancelAutoRetry = {},
                    onRaiseMaturityAndRetry = {},
                    onOpenMaturitySettings = {},
                    onSkipAndRetryLater = {},
                )
                SystemDialogMetadataBox(text = "Owner: Governor Linden\nRegion: Ahern")
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_recovery_target").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("system_dialog_metadata_box").assertIsDisplayed()
    }
}
