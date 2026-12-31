package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.viewer.PendingObjectImInfo
import app.linkpoint.viewer.PendingRoutineTrigger
import app.linkpoint.viewer.PendingUriAgentAction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TriggerSource
import app.linkpoint.viewer.UriClassifiedInspectorState
import app.linkpoint.viewer.UriEventInspectorState
import app.linkpoint.viewer.UriExperienceInspectorState
import app.linkpoint.viewer.UriGroupInspectorState
import app.linkpoint.viewer.UriParcelInspectorState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose tests verifying:
 * - All five URI inspector modals omit raw UUID/ID subtitles in Loading and Error states and offer
 *   >= 48dp Retry + Close buttons that re-trigger lookups.
 * - [UriGroupInspectorDialog] enforces two-step confirmation for paid open-enrollment groups,
 *   displays an inline loader while joining, and surfaces localized errors on `false` return or
 *   disconnection.
 * - [UriAgentActionConfirmSheet] and [UriObjectImInfoSheet] show localized fallback copy instead
 *   of 8-character UUID prefixes when names are absent.
 */
@RunWith(RobolectricTestRunner::class)
class UriInspectorsRecoveryComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun withSessionConnectionState(
        app: TestLinkpointApp,
        targetState: ConnectionState,
        block: () -> Unit,
    ) {
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply {
            isAccessible = true
        }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>
        val original = stateFlow.value
        stateFlow.value = targetState
        try {
            block()
        } finally {
            stateFlow.value = original
        }
    }

    @Test
    fun groupInspectorHidesRawUuidAndRetriesOnError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        host.groupInspectorState.value = UriGroupInspectorState.Loading(groupId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriGroupInspectorDialog(host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_group_inspector_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(groupId.toString(), substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(app.getString(SocialR.string.uri_group_inspector_loading)).assertIsDisplayed()

        composeRule.runOnIdle {
            host.groupInspectorState.value = UriGroupInspectorState.Error(
                groupId = groupId,
                message = "Could not load group.",
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(groupId.toString(), substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("uri_group_inspector_close").assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("uri_group_inspector_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected Retry to keep inspector active", host.groupInspectorState.value)
        host.dismissGroupInspector()
    }

    @Test
    fun parcelInspectorHidesRawUuidAndRetriesOnError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val parcelId = UUID.fromString("22345678-1234-1234-1234-1234567890ab")
        host.parcelInspectorState.value = UriParcelInspectorState.Loading(parcelId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriParcelInspectorDialog(host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_parcel_inspector_dialog").assertIsDisplayed()
        composeRule.onNodeWithText(parcelId.toString(), substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(app.getString(WorldToolsR.string.uri_parcel_inspector_loading)).assertIsDisplayed()

        composeRule.runOnIdle {
            host.parcelInspectorState.value = UriParcelInspectorState.Error(
                parcelId = parcelId,
                message = "Could not load parcel.",
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(parcelId.toString(), substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("uri_parcel_inspector_close").assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("uri_parcel_inspector_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected Retry to keep inspector active", host.parcelInspectorState.value)
        host.dismissParcelInspector()
    }

    @Test
    fun experienceInspectorSheetHidesRawUuidAndRetriesOnError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val experienceId = UUID.fromString("32345678-1234-1234-1234-1234567890ab")
        host.experienceInspectorState.value = UriExperienceInspectorState.Loading(experienceId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriExperienceInspectorSheetHost(host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_experience_inspector_sheet").assertIsDisplayed()
        composeRule.onNodeWithText(experienceId.toString(), substring = true).assertDoesNotExist()

        composeRule.runOnIdle {
            host.experienceInspectorState.value = UriExperienceInspectorState.Error(
                experienceId = experienceId,
                message = "Experience unavailable.",
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(experienceId.toString(), substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("uri_experience_inspector_close").assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("uri_experience_inspector_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected Retry to keep inspector active", host.experienceInspectorState.value)
        host.dismissExperienceInspector()
    }

    @Test
    fun classifiedInspectorSheetHidesRawUuidAndRetriesOnError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val classifiedId = UUID.fromString("42345678-1234-1234-1234-1234567890ab")
        host.classifiedInspectorState.value = UriClassifiedInspectorState.Loading(classifiedId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriClassifiedInspectorSheetHost(host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_classified_inspector_sheet").assertIsDisplayed()
        composeRule.onNodeWithText(classifiedId.toString(), substring = true).assertDoesNotExist()

        composeRule.runOnIdle {
            host.classifiedInspectorState.value = UriClassifiedInspectorState.Error(
                classifiedId = classifiedId,
                message = "Classified unavailable.",
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(classifiedId.toString(), substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("uri_classified_inspector_close").assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("uri_classified_inspector_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected Retry to keep inspector active", host.classifiedInspectorState.value)
        host.dismissClassifiedInspector()
    }

    @Test
    fun eventInspectorSheetHidesRawIdAndRetriesOnError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val eventId = 445566L
        host.eventInspectorState.value = UriEventInspectorState.Loading(eventId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriEventInspectorSheetHost(host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_event_inspector_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("#$eventId", substring = true).assertDoesNotExist()

        composeRule.runOnIdle {
            host.eventInspectorState.value = UriEventInspectorState.Error(
                eventId = eventId,
                message = "Event unavailable.",
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("#$eventId", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("uri_event_inspector_close").assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("uri_event_inspector_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected Retry to keep inspector active", host.eventInspectorState.value)
        host.dismissEventInspector()
    }

    @Test
    fun paidGroupJoinRequiresTwoStepConfirmationShowsInlineLoaderAndSurfacesFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("55555555-6666-7777-8888-999999999999")
        val profile = GroupProfile(
            groupId = groupId,
            name = "Builders Guild",
            charter = "Community building group",
            memberTitle = "Member",
            founderId = Messages.NULL_UUID,
            insigniaId = Messages.NULL_UUID,
            openEnrollment = true,
            membershipFee = 250,
            memberCount = 42,
            roleCount = 3,
        )
        val joinGate = CompletableDeferred<Boolean>()
        var joinCalls = 0

        withSessionConnectionState(app, ConnectionState.CONNECTED) {
            host.groupInspectorState.value = UriGroupInspectorState.Loaded(profile)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriGroupInspectorDialog(
                        host = host,
                        joinGroupAction = {
                            joinCalls++
                            joinGate.await()
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Step 1: Tapping Join opens confirmation instead of calling joinGroup immediately.
            val _ = composeRule
                .onNodeWithTag("uri_group_inspector_join")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            assertEquals("Paid group join must not execute before confirmation", 0, joinCalls)
            val _ = composeRule.onNodeWithTag("uri_group_inspector_fee_notice").assertIsDisplayed()
            val _ = composeRule
                .onNodeWithTag("uri_group_inspector_join_cancel")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.mainClock.autoAdvance = false
            try {
                val _ = composeRule
                    .onNodeWithTag("uri_group_inspector_join_confirm")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
                composeRule.mainClock.advanceTimeBy(100L)

                // Step 2 in-flight: joinGroup was called and inline loader is visible.
                assertEquals(1, joinCalls)
                val _ = composeRule
                    .onNodeWithTag("uri_group_inspector_join_loader", useUnmergedTree = true)
                    .assertIsDisplayed()
                val _ = composeRule
                    .onNodeWithText(app.getString(SocialR.string.commerce_grid_search_joining_group))
                    .assertIsDisplayed()

                // Completing with false keeps dialog open and shows localized error text.
                val _ = joinGate.complete(false)
                composeRule.mainClock.advanceTimeBy(100L)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            composeRule.waitForIdle()

            assertTrue(
                "Dialog must stay open on join failure",
                host.groupInspectorState.value is UriGroupInspectorState.Loaded,
            )
            val _ = composeRule.onNodeWithTag("uri_group_inspector_join_error").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Could not join", substring = true).assertIsDisplayed()
            host.dismissGroupInspector()
        }
    }

    @Test
    fun paidGroupJoinWhenDisconnectedShowsLocalizedDisconnectedError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
        val profile = GroupProfile(
            groupId = groupId,
            name = "Explorers Club",
            charter = "Grid exploration",
            memberTitle = "Explorer",
            founderId = Messages.NULL_UUID,
            insigniaId = Messages.NULL_UUID,
            openEnrollment = true,
            membershipFee = 100,
            memberCount = 15,
            roleCount = 2,
        )
        var joinCalls = 0

        withSessionConnectionState(app, ConnectionState.DISCONNECTED) {
            host.groupInspectorState.value = UriGroupInspectorState.Loaded(profile)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriGroupInspectorDialog(
                        host = host,
                        joinGroupAction = {
                            joinCalls++
                            true
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("uri_group_inspector_join").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("uri_group_inspector_join_confirm").performClick()
            composeRule.waitForIdle()

            assertEquals("Disconnected join must not invoke joinGroup", 0, joinCalls)
            assertTrue(
                "Dialog must remain open when disconnected",
                host.groupInspectorState.value is UriGroupInspectorState.Loaded,
            )
            val _ = composeRule.onNodeWithTag("uri_group_inspector_join_error").assertIsDisplayed()
            val _ = composeRule
                .onNodeWithText(app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable))
                .assertIsDisplayed()
            host.dismissGroupInspector()
        }
    }

    @Test
    fun agentActionConfirmSheetShowsLocalizedFallbackInsteadOfUuidPrefix() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val agentId = UUID.fromString("deadbeef-1234-5678-9abc-def012345678")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriAgentActionConfirmSheet(
                    prompt = PendingUriAgentAction(
                        agentId = agentId,
                        verb = ViewerAgentVerb.PAY,
                        sourceLabel = "Local Chat",
                    ),
                    targetName = app.getString(WorldToolsR.string.uri_agent_confirm_resident_fallback),
                    currentLocationLabel = null,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("deadbeef", substring = true).assertDoesNotExist()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.uri_label_resident_profile))
            .assertIsDisplayed()
    }

    @Test
    fun objectImInfoSheetShowsLocalizedOwnerFallbackInsteadOfUuidPrefix() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objectId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val ownerId = UUID.fromString("cafebabe-1234-5678-9abc-def012345678")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriObjectImInfoSheet(
                    info = PendingObjectImInfo(
                        objectId = objectId,
                        name = "Mystery Vendor",
                        ownerId = ownerId,
                        slurl = null,
                        rawSlurl = null,
                        groupOwned = false,
                        sourceLabel = "Object IM",
                    ),
                    ownerName = null,
                    onDismiss = {},
                    onOpenOwner = { _, _ -> },
                    onTeleportToSlurl = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("cafebabe", substring = true).assertDoesNotExist()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.uri_agent_confirm_resident_fallback))
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun uriInspectorErrorSheetKeepsCloseAndRetryPinnedAt360dpAnd2xFontScale() {
        var retried = false
        var dismissed = false
        val longError = (1..12).joinToString("\n\n") { idx ->
            "Error detail $idx: Simulator capability request failed while loading URI inspector metadata."
        }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriInspectorErrorSheet(
                        title = "Experience Profile",
                        message = longError,
                        fallbackMessage = "Unavailable",
                        onRetry = { retried = true },
                        onDismiss = { dismissed = true },
                        sheetTestTag = "uri_error_landscape_sheet",
                        retryTestTag = "uri_error_landscape_retry",
                        closeTestTag = "uri_error_landscape_close",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("uri_error_landscape_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("uri_error_landscape_close")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(dismissed)

        val _ = composeRule.onNodeWithTag("uri_error_landscape_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(retried)
    }

    @Test
    fun extractedUriDialogsContainNoUngroupedSelectableControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("32345678-1234-1234-1234-1234567890ab")
        val parcelId = UUID.fromString("42345678-1234-1234-1234-1234567890ab")
        val trigger = PendingRoutineTrigger(
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerSource = TriggerSource.Uri,
            routineName = BuiltInRoutines.PHOTO_STUDIO.name,
            routineSummary = BuiltInRoutines.PHOTO_STUDIO.summary,
            stepSummaries = BuiltInRoutines.PHOTO_STUDIO.steps.map { it.label },
            isBuiltIn = true,
        )

        host.pendingTeleportPrompt.value = SlurlDestination(
            region = "Ahern",
            x = 128,
            y = 128,
            z = 25,
        )
        host.groupInspectorState.value = UriGroupInspectorState.Error(
            groupId = groupId,
            message = "Could not load group.",
        )
        host.parcelInspectorState.value = UriParcelInspectorState.Error(
            parcelId = parcelId,
            message = "Could not load parcel.",
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ExternalTeleportConfirmDialog(host)
                    UriRoutineTriggerConfirmDialogContent(
                        trigger = trigger,
                        onDismiss = {},
                        onConfirm = {},
                    )
                    UriGroupInspectorDialog(host)
                    UriParcelInspectorDialog(host)
                }
            }
            composeRule.waitForIdle()

            fun hasSelectableGroupAncestor(node: SemanticsNode): Boolean {
                var current = node.parent
                while (current != null) {
                    if (SemanticsProperties.SelectableGroup in current.config) return true
                    current = current.parent
                }
                return false
            }

            fun collectUngroupedSelectableNodes(
                node: SemanticsNode,
                violations: MutableList<String>,
            ) {
                val role = node.config.getOrNull(SemanticsProperties.Role)
                val isSelectable = SemanticsProperties.Selected in node.config ||
                    role == Role.Tab ||
                    role == Role.RadioButton
                if (isSelectable && !hasSelectableGroupAncestor(node)) {
                    val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: "id=${node.id}"
                    violations += "$tag (role=$role)"
                }
                node.children.forEach { child -> collectUngroupedSelectableNodes(child, violations) }
            }

            fun assertGroupedRoots() {
                val roots = composeRule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue("Expected all four extracted URI dialogs to be mounted in their dialog roots", roots.size >= 4)
                val violations = mutableListOf<String>()
                roots.forEach { root -> collectUngroupedSelectableNodes(root, violations) }
                assertTrue(
                    "Extracted URI dialogs must wrap any tab/radio/selectable controls in selectableGroup(), found ungrouped: $violations",
                    violations.isEmpty(),
                )
            }
            assertGroupedRoots()
            composeRule.runOnIdle {
                host.groupInspectorState.value = UriGroupInspectorState.Loaded(
                    GroupProfile(
                        groupId = groupId,
                        name = "Builders Guild",
                        charter = "Community building group",
                        memberTitle = "Member",
                        founderId = Messages.NULL_UUID,
                        insigniaId = Messages.NULL_UUID,
                        openEnrollment = true,
                        membershipFee = 250,
                        memberCount = 42,
                        roleCount = 3,
                    ),
                )
                host.parcelInspectorState.value = UriParcelInspectorState.Loaded(
                    ParcelDirectoryInfo(
                        parcelId = parcelId,
                        ownerId = Messages.NULL_UUID,
                        name = "Test Plaza",
                        description = "Community sandbox parcel",
                        actualArea = 4096,
                        billableArea = 4096,
                        flags = 0,
                        globalX = 256_040f,
                        globalY = 256_050f,
                        globalZ = 25f,
                        simName = "Sandbox",
                        snapshotId = Messages.NULL_UUID,
                        dwell = 12f,
                        salePrice = 0,
                        auctionId = 0,
                    ),
                )
            }
            composeRule.waitForIdle()
            assertGroupedRoots()
        } finally {
            host.pendingTeleportPrompt.value = null
            host.dismissGroupInspector()
            host.dismissParcelInspector()
        }
    }
}
