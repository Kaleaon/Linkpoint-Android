package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.voice.VoiceCaptionLayoutMode
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI

@RunWith(RobolectricTestRunner::class)
class OverlaySpeakerIdFlowGatingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun setCaptionState(
        controller: VoiceLiveCaptionController,
        state: VoiceCaptionState,
    ) {
        val field = VoiceLiveCaptionController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(controller) as MutableStateFlow<VoiceCaptionState>
        flow.value = state
    }

    private fun voiceBubbleLabel(
        localId: Long,
        speakerId: UUID?,
        screenX: Float,
        screenY: Float,
    ): ProjectedWorldLabel = ProjectedWorldLabel(
        localId = localId,
        kind = ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE,
        text = "Hello world",
        screenX = screenX,
        screenY = screenY,
        distanceMeters = 8f,
        avatarFullId = speakerId,
        isLiveVoice = true,
    )

    private fun nameplateLabel(
        localId: Long,
        avatarId: UUID,
        screenX: Float,
        screenY: Float,
    ): ProjectedWorldLabel = ProjectedWorldLabel(
        localId = localId,
        kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
        text = "Resident",
        screenX = screenX,
        screenY = screenY,
        distanceMeters = 10f,
        avatarFullId = avatarId,
    )

    private fun voiceBlip(
        speakerId: UUID,
        azimuthRad: Float = (PI / 2.0).toFloat(),
        captionText: String? = "Over here!",
    ): SoundRadarBlip = SoundRadarBlip(
        id = "voice:$speakerId",
        kind = SoundRadarBlipKind.VOICE,
        azimuthRad = azimuthRad,
        elevationRad = 0f,
        distanceMeters = 12f,
        intensity = 0.85f,
        label = "Aria",
        sourceId = speakerId,
        captionText = captionText,
        captionTimestampMs = 10_000L,
        captionIsLive = true,
    )

    @Test
    fun extractOnScreenVoiceSpeakerIdsReturnsEmptySetWithoutAllocationWhenNoVoiceBubblesPresent() {
        val avatarId = UUID.randomUUID()

        assertSame(
            "Empty list should return shared emptySet() singleton",
            emptySet<UUID>(),
            extractOnScreenVoiceSpeakerIds(emptyList()),
        )
        assertSame(
            "Non-voice labels must not allocate a LinkedHashSet",
            emptySet<UUID>(),
            extractOnScreenVoiceSpeakerIds(
                listOf(
                    nameplateLabel(1L, avatarId, 100f, 120f),
                    ProjectedWorldLabel(
                        localId = 2L,
                        kind = ProjectedWorldLabelKind.HOVER_TEXT,
                        text = "Signpost",
                        screenX = 140f,
                        screenY = 160f,
                        distanceMeters = 6f,
                    ),
                ),
            ),
        )
        assertSame(
            "Voice bubble without avatarFullId must not allocate a LinkedHashSet",
            emptySet<UUID>(),
            extractOnScreenVoiceSpeakerIds(
                listOf(voiceBubbleLabel(3L, speakerId = null, screenX = 200f, screenY = 220f)),
            ),
        )

        val speakerA = UUID.randomUUID()
        val speakerB = UUID.randomUUID()
        val extracted = extractOnScreenVoiceSpeakerIds(
            listOf(
                nameplateLabel(1L, avatarId, 100f, 120f),
                voiceBubbleLabel(2L, speakerA, 150f, 180f),
                voiceBubbleLabel(3L, speakerB, 250f, 220f),
                voiceBubbleLabel(4L, speakerA, 155f, 185f),
            ),
        )
        assertEquals(setOf(speakerA, speakerB), extracted)
    }

    @Test
    fun soundRadarOverlaySkipsProjectedWorldLabelsWhenEdgePillsDisabled() {
        val speakerA = UUID.randomUUID()
        val blipsFlow = MutableStateFlow(listOf(voiceBlip(speakerA)))
        val labelsFlow = MutableStateFlow<List<ProjectedWorldLabel>>(emptyList())

        val overlayRecompositions = AtomicInteger(0)
        val contentRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        when (tag) {
                            "SoundRadarOverlay" -> overlayRecompositions.incrementAndGet()
                            "SoundRadarOverlayContent" -> contentRecompositions.incrementAndGet()
                        }
                    },
                ) {
                    Box(modifier = Modifier.size(400.dp, 640.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 48.dp,
                            hudBottomClearance = 96.dp,
                            projectedWorldLabelsFlow = labelsFlow,
                            showRadarRing = true,
                            showEdgeVoiceCaptionPills = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val overlayBaseline = overlayRecompositions.get()
        val contentBaseline = contentRecompositions.get()
        assertTrue("Expected initial SoundRadarOverlay composition", overlayBaseline >= 1)
        assertTrue("Expected initial SoundRadarOverlayContent composition", contentBaseline >= 1)

        // Emit 30 Hz-style projectedWorldLabels updates including voice bubbles entering/leaving.
        for (tick in 1..15) {
            labelsFlow.value = if (tick % 2 == 0) {
                listOf(voiceBubbleLabel(1L, speakerA, 100f + tick * 2f, 200f + tick))
            } else {
                listOf(nameplateLabel(2L, UUID.randomUUID(), 50f + tick * 3f, 80f))
            }
            composeRule.waitForIdle()
        }

        assertEquals(
            "SoundRadarOverlay must not recompose on projectedWorldLabels when edge pills are disabled",
            overlayBaseline,
            overlayRecompositions.get(),
        )
        assertEquals(
            "SoundRadarOverlayContent must not recompose on projectedWorldLabels when edge pills are disabled",
            contentBaseline,
            contentRecompositions.get(),
        )
    }

    @Test
    fun soundRadarOverlaySkipsUnchangedSpeakerSetsAndUpdatesSuppressionOnChange() {
        val speakerA = UUID.randomUUID()
        val speakerB = UUID.randomUUID()
        val bystanderId = UUID.randomUUID()
        val blipsFlow = MutableStateFlow(
            listOf(
                voiceBlip(speakerA, azimuthRad = (PI / 2.0).toFloat(), captionText = "Speaker A"),
                voiceBlip(speakerB, azimuthRad = -(PI / 2.0).toFloat(), captionText = "Speaker B"),
            ),
        )
        val labelsFlow = MutableStateFlow(
            listOf(
                voiceBubbleLabel(1L, speakerA, 120f, 180f),
                nameplateLabel(2L, bystanderId, 240f, 260f),
            ),
        )

        val overlayRecompositions = AtomicInteger(0)
        val contentRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        when (tag) {
                            "SoundRadarOverlay" -> overlayRecompositions.incrementAndGet()
                            "SoundRadarOverlayContent" -> contentRecompositions.incrementAndGet()
                        }
                    },
                ) {
                    Box(modifier = Modifier.size(400.dp, 640.dp)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 48.dp,
                            hudBottomClearance = 96.dp,
                            projectedWorldLabelsFlow = labelsFlow,
                            showRadarRing = false,
                            showEdgeVoiceCaptionPills = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        // Speaker B is off-screen so edge caption pills canvas is rendered.
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()

        val overlayBaseline = overlayRecompositions.get()
        val contentBaseline = contentRecompositions.get()

        // Emit repeated 30 Hz coordinate shifts with the exact same on-screen voice speaker set {speakerA}.
        for (tick in 1..15) {
            labelsFlow.value = listOf(
                voiceBubbleLabel(1L, speakerA, 120f + tick * 4f, 180f - tick * 2f),
                nameplateLabel(2L, bystanderId, 240f + tick * 5f, 260f + tick),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "SoundRadarOverlay must not recompose when on-screen voice speaker set is unchanged",
            overlayBaseline,
            overlayRecompositions.get(),
        )
        assertEquals(
            "SoundRadarOverlayContent must not recompose when on-screen voice speaker set is unchanged",
            contentBaseline,
            contentRecompositions.get(),
        )

        // Now speakerB also appears on screen -> all speaking blips are suppressed, edge pills disappear.
        labelsFlow.value = listOf(
            voiceBubbleLabel(1L, speakerA, 180f, 160f),
            voiceBubbleLabel(3L, speakerB, 220f, 170f),
        )
        composeRule.waitForIdle()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).fetchSemanticsNodes().size,
        )
        assertTrue(
            "SoundRadarOverlayContent should recompose when speaker set changes",
            contentRecompositions.get() > contentBaseline,
        )

        // SpeakerB leaves viewport -> edge pills reappear on the next frame.
        labelsFlow.value = listOf(voiceBubbleLabel(1L, speakerA, 185f, 162f))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun voiceLiveCaptionOverlaySkipsFlowsWhenBothPositioningFlagsDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val speakerA = UUID.randomUUID()
        setCaptionState(
            app.host.voiceLiveCaptions,
            VoiceCaptionState(
                supported = true,
                enabled = true,
                active = true,
                layoutMode = VoiceCaptionLayoutMode.SPATIAL_AND_EDGE,
                segments = listOf(
                    VoiceCaptionSegment(1L, speakerA, "Aria", "Fallback line", 1_000L, isFinal = true),
                ),
            ),
        )
        val labelsFlow = MutableStateFlow<List<ProjectedWorldLabel>>(emptyList())
        val blipsFlow = MutableStateFlow<List<SoundRadarBlip>>(emptyList())

        val overlayRecompositions = AtomicInteger(0)
        val contentRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        when (tag) {
                            "VoiceLiveCaptionOverlay" -> overlayRecompositions.incrementAndGet()
                            "VoiceLiveCaptionOverlayContent" -> contentRecompositions.incrementAndGet()
                        }
                    },
                ) {
                    val positionedSpeakerIds = rememberPositionedVoiceSpeakerIds(
                        projectedWorldLabelsFlow = labelsFlow,
                        radarBlipsFlow = blipsFlow,
                        showVoiceCaptionBubbles = false,
                        showEdgeVoiceCaptionPills = false,
                    )
                    VoiceLiveCaptionOverlay(
                        host = app.host,
                        positionedSpeakerIds = positionedSpeakerIds,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_caption_line_1").assertIsDisplayed()

        val overlayBaseline = overlayRecompositions.get()
        val contentBaseline = contentRecompositions.get()

        for (tick in 1..12) {
            labelsFlow.value = listOf(voiceBubbleLabel(1L, speakerA, 100f + tick * 2f, 150f))
            blipsFlow.value = listOf(voiceBlip(speakerA, azimuthRad = 0.2f * tick))
            composeRule.waitForIdle()
        }

        assertEquals(
            "VoiceLiveCaptionOverlay must not recompose when both positioning flags are false",
            overlayBaseline,
            overlayRecompositions.get(),
        )
        assertEquals(
            "VoiceLiveCaptionOverlayContent must not recompose when both positioning flags are false",
            contentBaseline,
            contentRecompositions.get(),
        )
    }

    @Test
    fun voiceLiveCaptionOverlayGatesIndividualFlowsAndUpdatesSuppressionOnSpeakerChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val speakerA = UUID.randomUUID()
        val speakerB = UUID.randomUUID()
        setCaptionState(
            app.host.voiceLiveCaptions,
            VoiceCaptionState(
                supported = true,
                enabled = true,
                active = true,
                layoutMode = VoiceCaptionLayoutMode.SPATIAL_AND_EDGE,
                segments = listOf(
                    VoiceCaptionSegment(1L, speakerA, "Aria", "Spatial caption", 1_000L, isFinal = true),
                ),
            ),
        )
        val labelsFlow = MutableStateFlow<List<ProjectedWorldLabel>>(emptyList())
        val blipsFlow = MutableStateFlow<List<SoundRadarBlip>>(emptyList())
        var showBubbles by mutableStateOf(true)
        var showEdgePills by mutableStateOf(false)

        val overlayRecompositions = AtomicInteger(0)
        val contentRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        when (tag) {
                            "VoiceLiveCaptionOverlay" -> overlayRecompositions.incrementAndGet()
                            "VoiceLiveCaptionOverlayContent" -> contentRecompositions.incrementAndGet()
                        }
                    },
                ) {
                    val positionedSpeakerIds = rememberPositionedVoiceSpeakerIds(
                        projectedWorldLabelsFlow = labelsFlow,
                        radarBlipsFlow = blipsFlow,
                        showVoiceCaptionBubbles = showBubbles,
                        showEdgeVoiceCaptionPills = showEdgePills,
                    )
                    VoiceLiveCaptionOverlay(
                        host = app.host,
                        positionedSpeakerIds = positionedSpeakerIds,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_caption_line_1").assertIsDisplayed()

        // 1. Only bubbles enabled: radarBlips emissions (even with speakerA) must cause zero recompositions.
        val bubblesOnlyOverlayBaseline = overlayRecompositions.get()
        val bubblesOnlyContentBaseline = contentRecompositions.get()
        for (tick in 1..8) {
            blipsFlow.value = listOf(voiceBlip(speakerA, azimuthRad = 0.1f * tick))
            labelsFlow.value = listOf(nameplateLabel(10L, speakerB, 100f + tick * 3f, 200f))
            composeRule.waitForIdle()
        }
        assertEquals(bubblesOnlyOverlayBaseline, overlayRecompositions.get())
        assertEquals(bubblesOnlyContentBaseline, contentRecompositions.get())

        // Adding speakerA as a voice bubble suppresses fallback line in SPATIAL_AND_EDGE mode.
        labelsFlow.value = listOf(voiceBubbleLabel(1L, speakerA, 150f, 180f))
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("voice_captions_lines").fetchSemanticsNodes().size)

        // Coordinate-only voice bubble updates must cause zero recompositions.
        val bubbleActiveOverlayBaseline = overlayRecompositions.get()
        val bubbleActiveContentBaseline = contentRecompositions.get()
        for (tick in 1..8) {
            labelsFlow.value = listOf(voiceBubbleLabel(1L, speakerA, 150f + tick * 2f, 180f + tick))
            composeRule.waitForIdle()
        }
        assertEquals(bubbleActiveOverlayBaseline, overlayRecompositions.get())
        assertEquals(bubbleActiveContentBaseline, contentRecompositions.get())

        // 2. Switch to only edge pills enabled: projectedWorldLabels emissions must cause zero recompositions.
        composeRule.runOnIdle {
            showBubbles = false
            showEdgePills = true
        }
        composeRule.waitForIdle()
        // speakerA is still in blipsFlow with a caption, so fallback line stays collapsed.
        assertEquals(0, composeRule.onAllNodesWithTag("voice_captions_lines").fetchSemanticsNodes().size)

        val pillsOnlyOverlayBaseline = overlayRecompositions.get()
        val pillsOnlyContentBaseline = contentRecompositions.get()
        for (tick in 1..8) {
            labelsFlow.value = if (tick % 2 == 0) {
                emptyList()
            } else {
                listOf(voiceBubbleLabel(1L, speakerA, 200f + tick, 200f))
            }
            blipsFlow.value = listOf(voiceBlip(speakerA, azimuthRad = -0.2f * tick))
            composeRule.waitForIdle()
        }
        assertEquals(pillsOnlyOverlayBaseline, overlayRecompositions.get())
        assertEquals(pillsOnlyContentBaseline, contentRecompositions.get())

        // Clearing radar blips restores the fallback caption line.
        blipsFlow.value = emptyList()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_caption_line_1").assertIsDisplayed()

        // 3. Both flags enabled: moving speakerA from bubble to edge pill keeps union {speakerA} unchanged.
        labelsFlow.value = listOf(voiceBubbleLabel(1L, speakerA, 160f, 190f))
        composeRule.runOnIdle {
            showBubbles = true
            showEdgePills = true
        }
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("voice_captions_lines").fetchSemanticsNodes().size)

        val bothOverlayBaseline = overlayRecompositions.get()
        val bothContentBaseline = contentRecompositions.get()
        for (tick in 1..6) {
            labelsFlow.value = listOf(voiceBubbleLabel(1L, speakerA, 160f + tick * 2f, 190f))
            blipsFlow.value = listOf(voiceBlip(speakerA, azimuthRad = 0.15f * tick))
            composeRule.waitForIdle()
        }
        // SpeakerA leaves bubble while remaining in edge pill -> combined set stays {speakerA}.
        labelsFlow.value = emptyList()
        composeRule.waitForIdle()
        assertEquals(bothOverlayBaseline, overlayRecompositions.get())
        assertEquals(bothContentBaseline, contentRecompositions.get())

        // SpeakerA leaves edge pill too -> fallback line reappears.
        blipsFlow.value = emptyList()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_caption_line_1").assertIsDisplayed()
    }

    @Test
    fun contentComposablesSkipRecompositionForStructurallyEqualSpeakerIdSetInstances() {
        val speakerA = UUID.randomUUID()
        val blips = listOf(voiceBlip(speakerA))
        val captionState = VoiceCaptionState(
            supported = true,
            enabled = true,
            active = true,
            layoutMode = VoiceCaptionLayoutMode.SPATIAL_AND_EDGE,
            segments = listOf(
                VoiceCaptionSegment(1L, speakerA, "Aria", "Hello", 1_000L, isFinal = true),
            ),
        )
        var parentTick by mutableIntStateOf(0)
        val radarContentRecompositions = AtomicInteger(0)
        val captionContentRecompositions = AtomicInteger(0)
        val observer: (String) -> Unit = { tag ->
            when (tag) {
                "SoundRadarOverlayContent" -> radarContentRecompositions.incrementAndGet()
                "VoiceLiveCaptionOverlayContent" -> captionContentRecompositions.incrementAndGet()
            }
        }
        val noop: () -> Unit = {}

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides observer,
                ) {
                    Box(modifier = Modifier.size(400.dp, 640.dp)) {
                        val tick = parentTick
                        // Allocate a brand-new LinkedHashSet & SpeakerIdSet on every parent recomposition
                        // with structurally identical contents to verify Compose @Immutable strong skipping.
                        val freshSpeakerSet = SpeakerIdSet(LinkedHashSet<UUID>().apply { val _ = add(speakerA) })
                        if (tick >= 0) {
                            SoundRadarOverlayContent(
                                blips = blips,
                                hudTopClearance = 48.dp,
                                hudBottomClearance = 96.dp,
                                onScreenVoiceSpeakerIds = freshSpeakerSet,
                                showRadarRing = false,
                                showEdgeVoiceCaptionPills = true,
                            )
                            VoiceLiveCaptionOverlayContent(
                                state = captionState,
                                onCopyTranscript = noop,
                                onSaveTranscript = noop,
                                onHideCaptions = noop,
                                positionedSpeakerIds = freshSpeakerSet,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val radarBaseline = radarContentRecompositions.get()
        val captionBaseline = captionContentRecompositions.get()
        assertTrue(radarBaseline >= 1)
        assertTrue(captionBaseline >= 1)

        repeat(10) {
            composeRule.runOnIdle { parentTick++ }
            composeRule.waitForIdle()
        }

        assertEquals(
            "SoundRadarOverlayContent must skip recomposition for structurally equal SpeakerIdSet",
            radarBaseline,
            radarContentRecompositions.get(),
        )
        assertEquals(
            "VoiceLiveCaptionOverlayContent must skip recomposition for structurally equal SpeakerIdSet",
            captionBaseline,
            captionContentRecompositions.get(),
        )
    }
}
