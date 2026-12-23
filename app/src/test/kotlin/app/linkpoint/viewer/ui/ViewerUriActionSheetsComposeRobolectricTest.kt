package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.viewer.PendingObjectImInfo
import app.linkpoint.viewer.PendingUriAgentAction
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocalAvatarNamesFlow
import app.linkpoint.viewer.ui.components.LocalRequestAgentNames
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewerUriActionSheetsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkifiedMessageTextResolvesReactiveAvatarNamesCustomLabelsAndRequestsUncachedIds() {
        val cachedId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val uncachedId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
        val namesFlow =
            MutableStateFlow(
                mapOf(
                    cachedId to
                        AvatarName(
                            agentId = cachedId,
                            username = "aria.vance",
                            displayName = "Aria Starlight",
                            legacyFirstName = "Aria",
                            legacyLastName = "Vance",
                        ),
                ),
            )
        val requestedIds = mutableSetOf<UUID>()

        val rawMessage =
            "Meet secondlife:///app/agent/$uncachedId/completename and " +
                "secondlife:///app/agent/$cachedId/displayname or " +
                "[secondlife:///app/agent/$cachedId/offerteleport Invite Aria]"

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalAvatarNamesFlow provides namesFlow,
                    LocalRequestAgentNames provides { ids -> requestedIds.addAll(ids) },
                ) {
                    LinkifiedMessageText(
                        messageId = "msg-1",
                        rawText = rawMessage,
                        onLinkClick = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Expected uncached UUID to be requested", requestedIds.contains(uncachedId))
        assertFalse("Cached UUID should not be re-requested", requestedIds.contains(cachedId))
        val _ = composeRule.onNodeWithText("Aria Starlight", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Invite Aria", substring = true).assertIsDisplayed()

        // Emit resolved name for uncachedId and verify reactive recomposition
        composeRule.runOnIdle {
            namesFlow.value =
                namesFlow.value + (
                    uncachedId to
                        AvatarName(
                            agentId = uncachedId,
                            username = "kai.vance",
                            displayName = "Kai",
                            legacyFirstName = "Kai",
                            legacyLastName = "Vance",
                            isDisplayNameDefault = false,
                        )
                    )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Kai (kai.vance)", substring = true).assertIsDisplayed()
    }

    @Test
    fun agentActionConfirmSheetDisplaysTargetDetailsAndInvokesCallbacks() {
        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        var confirmed = false
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriAgentActionConfirmSheet(
                    prompt =
                    PendingUriAgentAction(
                        agentId = agentId,
                        verb = ViewerAgentVerb.OFFER_TELEPORT,
                        sourceLabel = "Local Chat",
                    ),
                    targetName = "Aria Vance",
                    currentLocationLabel = "Crystal Plaza (128, 128, 30)",
                    onDismiss = { dismissed = true },
                    onConfirm = { confirmed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("uri_agent_action_confirm_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("uri_agent_confirm_target_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Aria Vance").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("AV").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Crystal Plaza (128, 128, 30)", substring = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("uri_agent_confirm_action").performClick()
        assertTrue(confirmed)

        val _ = composeRule.onNodeWithTag("uri_agent_confirm_cancel").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun objectImInfoSheetDisplaysObjectDetailsAndDispatchesOwnerAndTeleport() {
        val objectId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val ownerId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val destination = SlurlDestination("Welcome Hub", 100, 200, 35)
        var openedOwner: Pair<UUID, Boolean>? = null
        var teleportTarget: SlurlDestination? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriObjectImInfoSheet(
                    info =
                    PendingObjectImInfo(
                        objectId = objectId,
                        name = "Aurora Boutique Vendor",
                        ownerId = ownerId,
                        slurl = destination,
                        rawSlurl = "Welcome Hub/100/200/35",
                        groupOwned = true,
                        sourceLabel = "Object IM",
                    ),
                    ownerName = "Aurora Builders",
                    onDismiss = {},
                    onOpenOwner = { id, groupOwned -> openedOwner = id to groupOwned },
                    onTeleportToSlurl = { dest -> teleportTarget = dest },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("uri_object_im_info_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Aurora Boutique Vendor").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("uri_object_im_group_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Aurora Builders").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("uri_object_im_open_owner").performClick()
        assertEquals(ownerId to true, openedOwner)

        val _ = composeRule.onNodeWithTag("uri_object_im_teleport").performClick()
        assertEquals(destination, teleportTarget)
    }
}
