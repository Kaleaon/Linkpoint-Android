package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.voice.VoiceCaptionLayoutMode
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import kotlin.math.PI

@RunWith(RobolectricTestRunner::class)
class VoiceCaptionSpatialOverlayRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun voiceBubbleStacksAboveBothNameplateAndTextChatBubble() {
        val topWithoutPeers = computeVoiceBubbleStackedTop(
            anchorScreenY = 600f,
            nameplateTop = null,
            chatBubbleTop = null,
            bubbleHeightPx = 60f,
            pointerHeightPx = 10f,
            stackGapPx = 6f,
            minTopPx = 20f,
            maxTopPx = 900f,
        )
        val topAboveNameplate = computeVoiceBubbleStackedTop(
            anchorScreenY = 600f,
            nameplateTop = 540f,
            chatBubbleTop = null,
            bubbleHeightPx = 60f,
            pointerHeightPx = 10f,
            stackGapPx = 6f,
            minTopPx = 20f,
            maxTopPx = 900f,
        )
        val topAboveChatBubble = computeVoiceBubbleStackedTop(
            anchorScreenY = 600f,
            nameplateTop = 540f,
            chatBubbleTop = 440f,
            bubbleHeightPx = 60f,
            pointerHeightPx = 10f,
            stackGapPx = 6f,
            minTopPx = 20f,
            maxTopPx = 900f,
        )
        assertTrue(topAboveNameplate < topWithoutPeers)
        assertTrue(topAboveChatBubble < topAboveNameplate)
        // Pointer tip must sit strictly above chatBubbleTop by stackGapPx.
        assertEquals(440f - 6f, topAboveChatBubble + 60f + 10f, 0.5f)
    }

    @Test
    fun projectedWorldLabelOverlayRendersVoiceBubbleWithZeroTalkBackNodes() {
        val speakerId = UUID.randomUUID()
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 101L,
                    kind = ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE,
                    text = "See you at the plaza!",
                    textColorArgb = 0xFFFFFFFF.toInt(),
                    screenX = 180f,
                    screenY = 200f,
                    distanceMeters = 8f,
                    avatarFullId = speakerId,
                    isLiveVoice = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        allowChatBubbles = true,
                        allowVoiceCaptionBubbles = true,
                    )
                }
            }
        }

        val overlayNode = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        val semantics = overlayNode.fetchSemanticsNode()
        assertFalse(SemanticsProperties.Text in semantics.config)
        assertFalse(SemanticsProperties.ContentDescription in semantics.config)
    }

    @Test
    fun selectOffScreenVoiceCaptionPillsSuppressesOnScreenSpeakersCapsAtThreeAndRedactsNames() {
        val onScreenId = UUID.randomUUID()
        val offScreenIds = List(4) { UUID.randomUUID() }
        val blips = listOf(
            SoundRadarBlip(
                id = "voice:$onScreenId",
                kind = SoundRadarBlipKind.VOICE,
                azimuthRad = 0.2f,
                elevationRad = 0f,
                distanceMeters = 5f,
                intensity = 1.0f,
                label = "On Screen Speaker",
                sourceId = onScreenId,
                captionText = "I am visible in 3D",
                captionTimestampMs = 9_000L,
                captionIsLive = true,
            ),
        ) + offScreenIds.mapIndexed { idx, id ->
            SoundRadarBlip(
                id = "voice:$id",
                kind = SoundRadarBlipKind.VOICE,
                azimuthRad = if (idx % 2 == 0) (PI / 2.0).toFloat() else -(PI / 2.0).toFloat(),
                elevationRad = 0f,
                distanceMeters = 10f + idx,
                intensity = 0.2f + idx * 0.2f,
                label = "OffScreen $idx",
                sourceId = id,
                captionText = "Caption $idx",
                captionTimestampMs = 5_000L + idx * 1_000L,
                captionIsLive = idx >= 2,
            )
        }

        val pills = selectOffScreenVoiceCaptionPills(
            blips = blips,
            onScreenVoiceSpeakerIds = setOf(onScreenId),
            allowSpeakerNames = true,
            allowVoiceCaptions = true,
            redactedSpeakerLabel = "Speaker",
        )
        assertEquals(MAX_SOUND_RADAR_CAPTION_PILLS, pills.size)
        assertTrue(pills.none { it.speakerId == onScreenId })
        // Highest live + intensity speaker comes first.
        assertEquals(offScreenIds[3], pills.first().speakerId)
        assertEquals("OffScreen 3", pills.first().speakerName)

        // When @shownames=n / Privacy Shield disables names, speaker name is redacted.
        val redacted = selectOffScreenVoiceCaptionPills(
            blips = blips,
            onScreenVoiceSpeakerIds = setOf(onScreenId),
            allowSpeakerNames = false,
            allowVoiceCaptions = true,
            redactedSpeakerLabel = "Speaker",
        )
        assertTrue(redacted.all { it.speakerName == "Speaker" })
    }

    @Test
    fun soundRadarOverlayRendersEdgePillsWithTouchPassthroughAndWcagContrast() {
        var viewportClicks = 0
        val offScreenId = UUID.randomUUID()
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:$offScreenId",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 14f,
                    intensity = 0.9f,
                    label = "Alex",
                    sourceId = offScreenId,
                    captionText = "Over by the archway!",
                    captionTimestampMs = 8_000L,
                    captionIsLive = true,
                ),
            ),
        )

        val resolvedPillColors = mutableListOf<SoundRadarCaptionPillContrastColors>()
        val samplePalettes = listOfNotNull(
            Palettes.ALL.firstOrNull { !it.light },
            Palettes.ALL.firstOrNull { it.light },
        )

        composeRule.setContent {
            for (palette in samplePalettes) {
                LinkpointTheme(palette = palette) {
                    val colors = resolveSoundRadarCaptionPillContrastColors(
                        colorScheme = MaterialTheme.colorScheme,
                        extra = LocalLinkpoint.current,
                        look = LocalLinkpointLook.current,
                    )
                    val _ = resolvedPillColors.add(colors)
                }
            }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 640.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_viewport_touch_target")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 48.dp,
                        hudBottomClearance = 96.dp,
                        showRadarRing = false,
                        showEdgeVoiceCaptionPills = true,
                    )
                }
            }
        }

        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag(SOUND_RADAR_CANVAS_TEST_TAG).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("world_viewport_touch_target").performClick()
        assertEquals(1, viewportClicks)

        // Verify WCAG 2.1 AA contrast across dark and light palettes.
        assertTrue(resolvedPillColors.size >= 2)
        for (colors in resolvedPillColors) {
            val fillOpaque = colors.fill.copy(alpha = 1f)
            assertTrue(ColorContrast.contrastRatio(colors.speakerText, fillOpaque) >= ColorContrast.WCAG_AA_TEXT)
            assertTrue(ColorContrast.contrastRatio(colors.captionText, fillOpaque) >= ColorContrast.WCAG_AA_TEXT)
            assertTrue(ColorContrast.contrastRatio(colors.borderLive, fillOpaque) >= ColorContrast.WCAG_AA_CHROME)
        }
    }

    @Test
    fun captionOverlayLayoutChipCyclesAndSpatialModeCollapsesPositionedLines() {
        val positionedId = UUID.randomUUID()
        val unpositionedId = UUID.randomUUID()
        var layoutMode by mutableStateOf(VoiceCaptionLayoutMode.BOTH)
        var positionedIds by mutableStateOf(SpeakerIdSet(setOf(positionedId)))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = VoiceCaptionState(
                        supported = true,
                        enabled = true,
                        active = true,
                        layoutMode = layoutMode,
                        segments = listOf(
                            VoiceCaptionSegment(1L, positionedId, "Aria", "Positioned line", 1_000L, isFinal = true),
                        ),
                    ),
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onHideCaptions = {},
                    onSelectLayoutMode = { layoutMode = it },
                    positionedSpeakerIds = positionedIds,
                )
            }
        }

        // In BOTH mode, 2D caption line is visible and layout chip meets 48dp touch target.
        composeRule.onNodeWithTag("voice_caption_line_1").assertIsDisplayed()
        val chip = composeRule.onNodeWithTag("voice_captions_layout_mode_chip")
        chip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Cycle BOTH -> BAR_ONLY -> SPATIAL_AND_EDGE.
        chip.performClick()
        composeRule.waitForIdle()
        assertEquals(VoiceCaptionLayoutMode.BAR_ONLY, layoutMode)

        chip.performClick()
        composeRule.waitForIdle()
        assertEquals(VoiceCaptionLayoutMode.SPATIAL_AND_EDGE, layoutMode)

        // In SPATIAL_AND_EDGE mode, positioned speaker's line collapses from the 2D bar.
        assertEquals(0, composeRule.onAllNodesWithTag("voice_captions_lines").fetchSemanticsNodes().size)

        // When speaker is NOT positioned (e.g. off-region / no 3D position), fallback line reappears.
        composeRule.runOnIdle { positionedIds = SpeakerIdSet(setOf(unpositionedId)) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice_caption_line_1").assertIsDisplayed()
    }

    @Test
    fun edgeVoiceCaptionPillsHideWhenSuppressedAndPassTouchesThroughWithHudObstacles() {
        var viewportClicks = 0
        var suppressed by mutableStateOf(false)
        val offScreenId = UUID.randomUUID()
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:$offScreenId",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = (PI / 2.0).toFloat(),
                    elevationRad = 0f,
                    distanceMeters = 12f,
                    intensity = 0.85f,
                    label = "Riley",
                    sourceId = offScreenId,
                    captionText = "Check the stage!",
                    captionTimestampMs = 12_000L,
                    captionIsLive = true,
                ),
            ),
        )
        val hudObstacles = listOf(
            HudRect(left = 640f, top = 230f, right = 792f, bottom = 344f), // Action Cluster
            HudRect(left = 640f, top = 66f, right = 792f, bottom = 120f), // Minimap pill
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(800.dp, 360.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("voice_caption_obstacle_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = !suppressed,
                        hudTopClearance = 66.dp,
                        hudBottomClearance = 70.dp,
                        showRadarRing = false,
                        showEdgeVoiceCaptionPills = true,
                        obstacleRects = hudObstacles,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("voice_caption_obstacle_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnIdle {
            suppressed = resolveSoundRadarOverlaySuppressed(
                zenMode = false,
                capturing360 = false,
                dockedViewportHostActive = false,
                hud2dEditLayoutMode = false,
                showArPassthroughHud = false,
                imeVisible = true,
                anyOverlayOpen = false,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertDoesNotExist()
    }
}
