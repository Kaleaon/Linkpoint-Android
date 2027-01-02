package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedSectionTitleMigrationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertTerminalSectionHeading(
        headingNode: SemanticsNodeInteraction,
        expectedTitle: String,
        label: String,
        scrollFirst: Boolean = false,
    ) {
        if (scrollFirst) {
            val _ = headingNode.performScrollTo()
        }
        val _ = headingNode.assertIsDisplayed()
        val semanticsNode = headingNode.fetchSemanticsNode()
        assertTrue(
            "Expected heading semantics on $label",
            semanticsNode.config.contains(SemanticsProperties.Heading),
        )
        val spokenTexts = semanticsNode.config.getOrNull(SemanticsProperties.Text)
            .orEmpty()
            .map { it.text }
        assertEquals("Expected uppercase spoken text for $label", listOf(expectedTitle), spokenTexts)
        assertFalse(
            "Decorative Terminal prompt must not be spoken in $label heading",
            spokenTexts.any { it.contains(">") },
        )
        val layouts = mutableListOf<TextLayoutResult>()
        val action = semanticsNode.config[SemanticsActions.GetTextLayoutResult].action
        assertTrue("Expected GetTextLayoutResult action on $label", action?.invoke(layouts) == true)
        assertTrue("Expected TextLayoutResult on $label", layouts.isNotEmpty())
        val layout = layouts.first()
        assertEquals(
            "Terminal $label header must apply 1.2.sp tracking",
            LayoutPacks.TERMINAL.headerLetterSpacing.sp,
            layout.layoutInput.style.letterSpacing,
        )
    }

    @Test
    fun proxyAndHandoffSectionHeaderUsesThemedSectionTitleUnderTerminal() {
        RuntimeEnvironment.setQualifiers("+en")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeLayout by mutableStateOf(LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activeLayout) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ProxyAndHandoffSettingsPanel(
                        host = app.host,
                        presetGroup = PaletteFamily.entries.first(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val terminalHeading = composeRule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasText("DEVICE HANDOFF (ANDROID 17)") and
                hasAnyAncestor(hasTestTag("settings_android_handoff_section")),
        )
        assertTerminalSectionHeading(
            headingNode = terminalHeading,
            expectedTitle = "DEVICE HANDOFF (ANDROID 17)",
            label = "settings_android_handoff_section",
            scrollFirst = true,
        )

        composeRule.runOnIdle { activeLayout = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasText("Device Handoff (Android 17)") and
                hasAnyAncestor(hasTestTag("settings_android_handoff_section")),
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun scheduledNoticesSectionHeaderUsesThemedSectionTitleUnderTerminal() {
        RuntimeEnvironment.setQualifiers("+en")
        val notices = listOf(
            ScheduledGroupNotice(
                id = "notice-terminal-1",
                accountScope = "agni:aria",
                groupId = UUID.fromString("00000000-0000-4000-8000-000000000801").toString(),
                groupName = "Builders Guild",
                subject = "Maintenance Window",
                body = "Region restart at 08:00 SLT.",
                scheduledAtMs = 1_700_000_000_000L,
                status = ScheduledNoticeStatus.PENDING,
            ),
        )
        var activeLayout by mutableStateOf(LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activeLayout) {
                ScheduledNoticesQueueCard(
                    scheduledNotices = notices,
                    isConnected = true,
                    onSendNow = {},
                    onCancelNotice = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertTerminalSectionHeading(
            headingNode = composeRule.onNodeWithTag("group_scheduled_notices_heading"),
            expectedTitle = "SCHEDULED NOTICES",
            label = "group_scheduled_notices_heading",
        )

        composeRule.runOnIdle { activeLayout = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNode(
            hasTestTag("group_scheduled_notices_heading") and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasText("Scheduled notices"),
        ).assertIsDisplayed()
    }

    @Test
    fun tryOnDiffSectionHeadersUseThemedSectionTitleUnderTerminal() {
        RuntimeEnvironment.setQualifiers("+en")
        val state = TryOnSessionState(
            activeDemoName = "Cyber Jacket Demo",
            triedFolderIds = listOf(UUID.fromString("40000000-0000-4000-8000-000000000001")),
            baseline = TryOnOutfitSnapshot(
                capturedAtMs = 1_000L,
                baseOutfitFolderId = null,
                cofTargetIds = emptySet(),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = emptyMap(),
                attachmentsByItemId = emptyMap(),
                totalArcScore = 42_100,
            ),
            diff = TryOnOutfitDiff(
                attachmentDiffs = listOf(
                    TryOnAttachmentDiffEntry(
                        pointId = 2,
                        pointLabel = "Skull",
                        kind = TryOnAttachmentDiffKind.DISPLACED,
                        addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
                        addedName = "Demo Hair",
                        displacedItemId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
                        displacedName = "Default Hair",
                        arcDelta = 6_200,
                    ),
                ),
                wearableDiffs = listOf(
                    TryOnWearableDiffEntry(
                        slot = WearableType.ALPHA,
                        kind = TryOnWearableDiffKind.ADDED,
                        itemId = UUID.fromString("30000000-0000-4000-8000-000000000002"),
                        itemName = "Demo Torso Alpha",
                        currentLayerIndex = 1,
                    ),
                ),
                complexity = TryOnComplexitySummary(
                    baselineArc = 42_100,
                    currentArc = 56_300,
                    deltaArc = 14_200,
                    percentDelta = 34,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.TERMINAL) {
                TryOnDiffBottomSheet(
                    state = state,
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = {},
                    onToggleWearable = {},
                )
            }
        }
        composeRule.waitForIdle()

        for (expectedTitle in listOf(
            "DISPLACED ATTACHMENTS",
            "WEARABLE & ALPHA LAYERS",
            "COMPLEXITY IMPACT",
        )) {
            val headingNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasText(expectedTitle) and
                    hasAnyAncestor(hasTestTag("try_on_diff_sheet")),
            )
            assertTerminalSectionHeading(
                headingNode = headingNode,
                expectedTitle = expectedTitle,
                label = "try_on_diff_sheet:$expectedTitle",
                scrollFirst = true,
            )
        }
    }

    @Test
    fun bomLayerChannelsHeaderUsesThemedSectionTitleAndPreservesClearChipSpaceOnNarrowScreen() {
        RuntimeEnvironment.setQualifiers("+en")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.TERMINAL) {
                Box(modifier = Modifier.width(360.dp)) {
                    BomLayerManagerTab(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val headingNode = composeRule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasText("BAKES ON MESH CHANNELS (11)"),
        )
        assertTerminalSectionHeading(
            headingNode = headingNode,
            expectedTitle = "BAKES ON MESH CHANNELS (11)",
            label = "bom_layer_channels_title",
        )

        // Select a channel filter chip and confirm Clear filter stays displayed on narrow width.
        val _ = composeRule.onNodeWithTag("bom_channel_${AvatarTextureSlots.UPPER_BAKED}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bom_clear_channel_filter").assertIsDisplayed()
        val _ = headingNode.assertIsDisplayed()
    }

    @Test
    fun buildStudioPbrScannerHeaderUsesThemedSectionTitleUnderTerminal() {
        RuntimeEnvironment.setQualifiers("+en")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val liveObject = SimObject(
            localId = 99L,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000000099"),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.TERMINAL) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BuildStudioPbrScannerCard(
                        host = app.host,
                        liveObject = liveObject,
                        faceIdx = 0,
                        inspectionFaceIdx = 0,
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val headingNode = composeRule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasText("ON-DEVICE PBR SCANNER") and
                hasAnyAncestor(hasTestTag("build_pbr_local_scanner_card")),
        )
        assertTerminalSectionHeading(
            headingNode = headingNode,
            expectedTitle = "ON-DEVICE PBR SCANNER",
            label = "build_pbr_local_scanner_card",
        )
    }
}
