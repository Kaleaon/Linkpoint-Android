package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AvatarHealthCharacterTestComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionState(app.host.session, ConnectionState.DISCONNECTED)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(
        session: ViewerSession,
        state: ConnectionState,
        inventory: InventoryState? = null,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state

        if (inventory != null) {
            val invField = ViewerSession::class.java.getDeclaredField("_inventory")
            invField.isAccessible = true
            (invField.get(session) as MutableStateFlow<InventoryState>).value = inventory
        }
    }

    @Test
    fun characterTestButtonsHaveAccessibleTouchTargetsAndDisableWhenOffline() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionState(app.host.session, ConnectionState.DISCONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthSheet(
                    host = app.host,
                    onResetSkeleton = {},
                    onClose = {},
                )
            }
        }

        val maleButton = composeRule.onNodeWithTag("avatar_health_character_test_male")
        val femaleButton = composeRule.onNodeWithTag("avatar_health_character_test_female")
        val _ = maleButton.performScrollTo()
        val _ = maleButton.assertIsDisplayed()
        val _ = maleButton.assertHeightIsAtLeast(48.dp)
        val _ = maleButton.assertIsNotEnabled()
        val _ = femaleButton.assertHeightIsAtLeast(48.dp)
        val _ = femaleButton.assertIsNotEnabled()
    }

    @Test
    fun tappingTestFemaleOpensConfirmationDialogWithBackupEnabledByDefaultAndConfirmUpdatesStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val libRootId = UUID.fromString("00000000-0000-4000-8000-00000000c001")
        setSessionState(
            session = app.host.session,
            state = ConnectionState.CONNECTED,
            inventory = InventoryState(
                libraryRootId = libRootId,
                folders = mapOf(
                    libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                ),
                loaded = setOf(libRootId),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthSheet(
                    host = app.host,
                    onResetSkeleton = {},
                    onClose = {},
                )
            }
        }

        val femaleButton = composeRule.onNodeWithTag("avatar_health_character_test_female")
        val _ = femaleButton.performScrollTo()
        val _ = femaleButton.assertIsEnabled()
        val _ = femaleButton.performClick()

        val dialog = composeRule.onNodeWithTag("avatar_health_character_test_dialog")
        val _ = dialog.assertIsDisplayed()
        val backupSwitch = composeRule.onNodeWithTag("avatar_health_character_test_backup_switch")
        val _ = backupSwitch.assertIsOn()

        // Toggle backup off and verify switch updates.
        val _ = backupSwitch.performClick()
        val _ = backupSwitch.assertIsOff()

        // Cancel closes dialog without mutating status.
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("avatar_health_character_test_dialog").assertDoesNotExist()

        // Re-opening resets backup toggle to ON by default, then confirm runs Character Test.
        val _ = femaleButton.performClick()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_backup_switch").assertIsOn()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_confirm").performClick()
        composeRule.waitForIdle()

        // Status banner announces the localized outcome in the polite live region.
        val statusNode = composeRule.onNodeWithTag("avatar_health_status")
        val _ = statusNode.performScrollTo()
        val _ = statusNode.assertIsDisplayed()
        val _ = statusNode.assertTextContains("Offline", substring = true, ignoreCase = true)
    }
}
