package app.linkpoint.viewer.ui

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class PlacesDrawerLocationPrivacyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.setRlvaEnabled(false)
        host.session.rlva.clearAll()
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    private fun awaitGridCacheIdle(host: ViewerHost) {
        val idle = CompletableDeferred<Unit>()
        val scope = liveIoTestScope()
        try {
            val _ = scope.launch {
                host.awaitGridCacheIdle()
                val _ = idle.complete(Unit)
            }
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                shadowOf(Looper.getMainLooper()).idle()
                idle.isCompleted
            }
        } finally {
            scope.cancel()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun seedLocationAndHistory(host: ViewerHost): TeleportHistoryEntry {
        awaitGridCacheIdle(host)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Hidden Harbor", access = 13, handle = 11L))
        setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(145.0f, 77.0f, 32.0f))
        val entry = TeleportHistoryEntry(
            regionName = "Recent Sanctuary",
            regionHandle = 22L,
            x = 200f,
            y = 110f,
            z = 45f,
            timestampMs = System.currentTimeMillis() - 5_000L,
        )
        host.recentTeleportLocations.value = listOf(entry)
        return entry
    }

    @Test
    fun rlvaShowLocRestrictionHidesCurrentLocationHeaderActionsAndHistoryAndRestoresOnRelease() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        val historyEntry = seedLocationAndHistory(host)
        val rowKey = "${historyEntry.regionName}_${historyEntry.timestampMs}"
        val controllerId = UUID.randomUUID()

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(controllerId, "Collar", "@showloc=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Home bar masks current region and coordinates, while keeping Teleport Home available.
        val _ = composeRule.onNodeWithTag("places_home_current_location").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(UiComponentsR.string.shell_root_location_hidden),
            substring = true,
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Hidden Harbor", substring = true, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("145", substring = true, useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_teleport_home_button").assertIsDisplayed().assertIsEnabled()

        // Header landmark creation and current QR share actions are hidden.
        composeRule.onNodeWithTag("places_create_landmark_here").assertDoesNotExist()
        composeRule.onNodeWithTag("places_share_current_qr").assertDoesNotExist()

        // Switch to History tab: privacy-hidden state replaces search and history rows/actions.
        val _ = composeRule.onNodeWithTag("places_tab_strip")
            .performScrollToNode(hasTestTag("places_tab_history"))
        val _ = composeRule.onNodeWithTag("places_tab_history")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_history_hidden_state").assertIsDisplayed()
        composeRule.onNodeWithTag("places_history_search").assertDoesNotExist()
        composeRule.onNodeWithTag("places_history_row_$rowKey").assertDoesNotExist()
        composeRule.onNodeWithTag("places_history_copy_slurl_$rowKey").assertDoesNotExist()
        composeRule.onNodeWithTag("places_history_save_landmark_$rowKey").assertDoesNotExist()
        composeRule.onNodeWithText("Recent Sanctuary", substring = true, useUnmergedTree = true).assertDoesNotExist()

        // Release RLVa @showloc=n restriction -> location, header actions, and history restore immediately.
        composeRule.runOnIdle {
            host.session.rlva.clearAll()
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_home_current_location").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hidden Harbor (145, 77, 32)", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_create_landmark_here").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_share_current_qr").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("places_history_hidden_state").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_history_search").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_history_row_$rowKey").assertIsDisplayed()
    }

    @Test
    fun privacyShieldHidesPlacesDrawerLocationAndHistoryAndDismissesOpenCreateLandmarkDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.session.rlva.clearAll()
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        host.setPrivacyShieldManualEnabled(false)
        val historyEntry = seedLocationAndHistory(host)
        val rowKey = "${historyEntry.regionName}_${historyEntry.timestampMs}"

        host.openPlacesDrawer(PlacesTab.HISTORY)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Open Create Landmark dialog while location is visible.
        val _ = composeRule.onNodeWithTag("places_create_landmark_here").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_create_landmark_dialog").assertIsDisplayed()

        // Enabling Privacy Shield immediately dismisses the dialog and hides location + history.
        composeRule.runOnIdle {
            host.setPrivacyShieldManualEnabled(true)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("places_create_landmark_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_home_current_location").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(UiComponentsR.string.shell_root_location_hidden),
            substring = true,
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Hidden Harbor", substring = true, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("places_create_landmark_here").assertDoesNotExist()
        composeRule.onNodeWithTag("places_share_current_qr").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_history_hidden_state").assertIsDisplayed()
        composeRule.onNodeWithTag("places_history_row_$rowKey").assertDoesNotExist()

        // Disabling Privacy Shield restores normal location and history display immediately.
        composeRule.runOnIdle {
            host.setPrivacyShieldManualEnabled(false)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_home_current_location").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hidden Harbor (145, 77, 32)", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_create_landmark_here").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_share_current_qr").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("places_history_hidden_state").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("places_history_row_$rowKey").assertIsDisplayed()
    }
}
