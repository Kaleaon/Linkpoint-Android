package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RlvaLocationGateUiComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.setRlvaEnabled(false)
        host.session.rlva.clearAll()
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun mapInspectorQuickActionsReactivelyDisablesAndReEnablesHomeAndLandmarkUnderShowloc() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val source = UUID.randomUUID()
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(source, "Collar", "@showloc=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val scope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                MapInspectorQuickActionsSection(
                    host = host,
                    uiState = MapUiState(
                        initialViewport = WorldMapViewport(centerGridX = 1000f, centerGridY = 1000f),
                        initialOverlayLayers = WorldMapOverlayLayers(),
                    ),
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    r = RegionInfo(name = "Hidden Cove", access = 13, handle = 11L),
                    teleportHistory = TeleportHistoryState(),
                    scope = scope,
                    snack = snack,
                    onBookmarkNameInputChange = {},
                    onBookmarkPinToFavoritesChange = {},
                )
            }
        }

        composeRule.onNodeWithTag("map_set_home_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("map_create_landmark_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("map_rlva_location_restricted_note").assertIsDisplayed()

        // Reactively clear @showloc=y and verify controls re-enable.
        composeRule.runOnIdle {
            val _ = host.session.rlva.processCommand(source, "Collar", "@showloc=y")
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("map_set_home_button").assertIsEnabled()
        composeRule.onNodeWithTag("map_create_landmark_button").assertIsEnabled()
        composeRule.onNodeWithTag("map_rlva_location_restricted_note").assertDoesNotExist()
    }

    @Test
    fun snapshotProfileFeedAndPostcardSectionsEnforceRlvaLocationRestriction() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val restrictedState = mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val restricted = restrictedState.value
                SnapshotPreviewProfileFeedSection(
                    host = host,
                    caption = "Hello",
                    onCaptionChange = {},
                    includeLocation = !restricted,
                    onIncludeLocationChange = {},
                    locationRestrictedByRlva = restricted,
                    hasProfileFeedSupport = true,
                    isConnected = true,
                    posting = false,
                    enabled = true,
                    inlineStatus = null,
                    inlineStatusIsError = false,
                    onPost = {},
                )
                SnapshotPreviewPostcardSection(
                    host = host,
                    recipientEmail = "friend@example.com",
                    onRecipientEmailChange = {},
                    recipientEmailInvalid = false,
                    senderName = "Resident",
                    onSenderNameChange = {},
                    subject = "Hi",
                    onSubjectChange = {},
                    message = "Greetings",
                    onMessageChange = {},
                    hasSendPostcardCap = true,
                    locationRestrictedByRlva = restricted,
                    isConnected = true,
                    sending = false,
                    enabled = true,
                    inlineStatus = null,
                    inlineStatusIsError = false,
                    onSend = {},
                )
            }
        }

        composeRule.onNodeWithTag("snapshot_preview_profile_include_location")
            .assertIsNotEnabled()
            .assertIsOff()
        composeRule.onNodeWithTag("snapshot_preview_send_postcard").assertIsNotEnabled()
        composeRule.onNodeWithTag("snapshot_preview_postcard_rlva_restricted").assertIsDisplayed()

        // Lifting the restriction re-enables both controls.
        composeRule.runOnIdle { restrictedState.value = false }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("snapshot_preview_profile_include_location").assertIsEnabled()
        composeRule.onNodeWithTag("snapshot_preview_send_postcard").assertIsEnabled()
        composeRule.onNodeWithTag("snapshot_preview_postcard_rlva_restricted").assertDoesNotExist()
    }
}
