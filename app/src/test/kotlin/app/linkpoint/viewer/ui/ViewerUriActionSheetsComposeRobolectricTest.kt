package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.viewer.PendingObjectImInfo
import app.linkpoint.viewer.PendingUriAgentAction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.UriClassifiedInspectorState
import app.linkpoint.viewer.UriEventInspectorState
import app.linkpoint.viewer.UriExperienceInspectorState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LocalAvatarNamesFlow
import app.linkpoint.viewer.ui.components.LocalRequestAgentNames
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ViewerUriActionSheetsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun agentConfirmAndObjectImSheetsKeepFooterActionsVisibleAt360dpAnd2xFontScale() {
        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val objectId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val ownerId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val destination = SlurlDestination("Welcome Hub", 100, 200, 35)
        var showObjectSheet by mutableStateOf(false)
        var confirmed = false
        var objectClosed = false
        var teleportTarget: SlurlDestination? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!showObjectSheet) {
                        UriAgentActionConfirmSheet(
                            prompt = PendingUriAgentAction(
                                agentId = agentId,
                                verb = ViewerAgentVerb.OFFER_TELEPORT,
                                sourceLabel = "Local Chat",
                            ),
                            targetName = "Aria Starlight Vance of Crystal Plaza",
                            currentLocationLabel = "Crystal Plaza Overlook (128, 128, 30)",
                            onDismiss = {},
                            onConfirm = { confirmed = true },
                        )
                    } else {
                        UriObjectImInfoSheet(
                            info = PendingObjectImInfo(
                                objectId = objectId,
                                name = "Aurora Boutique Vendor",
                                ownerId = ownerId,
                                slurl = destination,
                                rawSlurl = "Welcome Hub/100/200/35",
                                groupOwned = true,
                                sourceLabel = "Object IM",
                            ),
                            ownerName = "Aurora Builders Cooperative",
                            onDismiss = { objectClosed = true },
                            onOpenOwner = { _, _ -> },
                            onTeleportToSlurl = { teleportTarget = it },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_agent_confirm_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("uri_agent_confirm_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(confirmed)
        val _ = composeRule.onNodeWithTag("uri_agent_confirm_body").performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle { showObjectSheet = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_object_im_close")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(objectClosed)

        val _ = composeRule.onNodeWithTag("uri_object_im_teleport")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(destination, teleportTarget)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun uriInspectorLoadedSheetsKeepFooterActionsPinnedAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val longDescription = (1..12).joinToString("\n\n") { idx ->
            "Paragraph $idx: Detailed server-authored inspector description that exceeds a compact landscape viewport."
        }
        val closeLabel = app.getString(UiComponentsR.string.uri_dialog_close)
        val teleportLabel = app.getString(WorldToolsR.string.uri_object_im_teleport_cta)

        host.pendingTeleportPrompt.value = null
        host.experienceInspectorState.value = UriExperienceInspectorState.Loaded(
            summary = ExperienceSummary(
                experienceId = UUID.fromString("32345678-1234-1234-1234-1234567890ab"),
                name = "Crystal Horizon Experience",
                description = longDescription,
                ownerName = "Horizon Labs",
                slurl = "secondlife://Crystal%20Horizon/128/128/30",
            ),
        )
        host.classifiedInspectorState.value = null
        host.eventInspectorState.value = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriExperienceInspectorSheetHost(host)
                    UriClassifiedInspectorSheetHost(host)
                    UriEventInspectorSheetHost(host)
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Experience inspector: Close + Teleport pinned and clickable without scrolling.
        val _ = composeRule.onNodeWithText(closeLabel).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText(teleportLabel)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNotNull("Expected experience Teleport to set pendingTeleportPrompt", host.pendingTeleportPrompt.value)

        // 2. Classified inspector: Close + Teleport pinned and clickable without scrolling.
        composeRule.runOnIdle {
            host.pendingTeleportPrompt.value = null
            host.classifiedInspectorState.value = UriClassifiedInspectorState.Loaded(
                detail = AvatarClassifiedDetail(
                    classifiedId = UUID.fromString("42345678-1234-1234-1234-1234567890ab"),
                    creatorId = UUID.fromString("52345678-1234-1234-1234-1234567890ab"),
                    creationDate = 0L,
                    expirationDate = 0L,
                    category = 1,
                    name = "Aurora Sky Gallery",
                    description = longDescription,
                    parcelId = UUID.fromString("62345678-1234-1234-1234-1234567890ab"),
                    parentEstate = 1L,
                    snapshotId = UUID(0L, 0L),
                    simName = "Aurora Sim",
                    posGlobalX = 256100.0,
                    posGlobalY = 256120.0,
                    posGlobalZ = 45.0,
                    parcelName = "Sky Gallery",
                    flags = 0,
                    priceForListing = 50,
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(closeLabel).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText(teleportLabel)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNotNull("Expected classified Teleport to set pendingTeleportPrompt", host.pendingTeleportPrompt.value)

        // 3. Event inspector: Close + Teleport pinned and clickable without scrolling.
        composeRule.runOnIdle {
            host.pendingTeleportPrompt.value = null
            host.eventInspectorState.value = UriEventInspectorState.Loaded(
                info = EventDirectoryInfo(
                    eventId = 445566L,
                    creator = "Aria Vance",
                    name = "Evening Jazz Showcase",
                    category = "Live Music",
                    description = longDescription,
                    date = "Dec 23 20:00 SLT",
                    dateUtc = 0L,
                    durationMinutes = 60L,
                    cover = 0L,
                    amount = 0L,
                    simName = "Jazz Harbor",
                    globalX = 256064.0,
                    globalY = 256096.0,
                    globalZ = 28.0,
                    eventFlags = 0L,
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(closeLabel).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText(teleportLabel)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNotNull("Expected event Teleport to set pendingTeleportPrompt", host.pendingTeleportPrompt.value)
        host.pendingTeleportPrompt.value = null
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun lazyColumnBackedTitledBottomSheetComposesWithScrollableBodyFalse() {
        val rows = (1..25).map { "Resident $it" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Lazy List Sheet",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    modifier = Modifier.testTag("lazy_backed_titled_sheet"),
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .testTag("lazy_backed_titled_list"),
                    ) {
                        items(rows, key = { it }) { label ->
                            Text(text = label, modifier = Modifier.testTag("lazy_row_$label"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lazy_backed_titled_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lazy_backed_titled_list")
            .performScrollToNode(hasTestTag("lazy_row_Resident 25"))
        val _ = composeRule.onNodeWithTag("lazy_row_Resident 25").assertIsDisplayed()
    }
}
