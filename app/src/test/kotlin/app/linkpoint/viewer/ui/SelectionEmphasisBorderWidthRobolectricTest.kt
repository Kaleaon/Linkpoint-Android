package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that all six selection/emphasis borders route
 * through [app.linkpoint.viewer.theme.ResolvedLook.emphasisBorderWidth]:
 * - `1.dp` in `LayoutPacks.BRUTALIST` (wireframe mode)
 * - preserved preferred widths (`1.5.dp`, `2.dp`, `3.dp`) in non-wireframe packs
 */
@RunWith(RobolectricTestRunner::class)
class SelectionEmphasisBorderWidthRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeLayoutInfos(rootLayoutInfo: LayoutInfo): List<LayoutInfo> {
        val nodes = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            nodes += current
            val childrenMethod = generateSequence<Class<*>>(current.javaClass) { it.superclass }
                .mapNotNull { cls ->
                    cls.declaredMethods.firstOrNull { method ->
                        method.parameterCount == 0 &&
                            (method.name == "getChildren" || method.name.startsWith("getChildren$"))
                    }
                }
                .firstOrNull()
            val children = childrenMethod?.let { method ->
                method.isAccessible = true
                runCatching { method.invoke(current) as? List<*> }.getOrNull()
            }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return nodes
    }

    private fun extractBorderWidthsDp(rootLayoutInfo: LayoutInfo): List<Dp> = collectSubtreeLayoutInfos(rootLayoutInfo)
        .flatMap { it.getModifierInfo() }
        .map { it.modifier }
        .mapNotNull { modifier ->
            if (!modifier.javaClass.name.contains("Border")) return@mapNotNull null
            generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                .firstOrNull()
                ?.let { field ->
                    field.isAccessible = true
                    when (val raw = field.get(modifier)) {
                        is Dp -> raw
                        is Float -> raw.dp
                        else -> null
                    }
                }
        }

    @Test
    fun featuredComboChip_uses1dpInBrutalistAnd1_5dpInNonWireframePack() {
        val targetCombo = LayoutPacks.FEATURED_COMBOS.first { combo ->
            LookResolver.previewCardChromeFor(LayoutPacks.byKey(combo.layoutKey)) != PreviewCardChrome.ART_DECO_STEPPED
        }
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                FeaturedDesignCombosStrip(
                    currentLayoutKey = targetCombo.layoutKey,
                    currentPaletteKey = targetCombo.paletteKey,
                    onSelectCombo = {},
                )
            }
        }
        composeRule.waitForIdle()

        val brutalistNode = composeRule.onNodeWithTag("featured_combo_${targetCombo.id}")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistWidths = extractBorderWidthsDp(brutalistNode.layoutInfo)
        assertTrue(
            "Expected 1.dp border on selected featured combo chip in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(1.dp),
        )
        assertFalse(
            "Expected no 1.5.dp border on selected featured combo chip in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(1.5.dp),
        )

        activePack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()

        val nonWireframeNode = composeRule.onNodeWithTag("featured_combo_${targetCombo.id}")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val nonWireframeWidths = extractBorderWidthsDp(nonWireframeNode.layoutInfo)
        assertTrue(
            "Expected 1.5.dp border on selected featured combo chip in Pip-Boy mode, got $nonWireframeWidths",
            nonWireframeWidths.contains(1.5.dp),
        )
    }

    @Test
    fun materialYouPaletteTileBorder_uses1dpInWireframeAnd2dpInNonWireframePack() {
        val palette = Palettes.byKey("ink")

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistLook = LookResolver.resolve(
            LayoutPacks.BRUTALIST,
            brutalistCs,
            buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs),
        )
        val brutalistSelected = requireNotNull(
            resolveMaterialYouPaletteTileBorder(
                look = brutalistLook,
                selected = true,
                colorScheme = brutalistCs,
            ),
        )
        assertEquals(1.dp, brutalistSelected.width)

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalLook = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            terminalCs,
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs),
        )
        val terminalSelected = requireNotNull(
            resolveMaterialYouPaletteTileBorder(
                look = terminalLook,
                selected = true,
                colorScheme = terminalCs,
            ),
        )
        assertEquals(1.dp, terminalSelected.width)

        val pipBoyCs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val pipBoyLook = LookResolver.resolve(
            LayoutPacks.PIP_BOY,
            pipBoyCs,
            buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, pipBoyCs),
        )
        val pipBoySelected = requireNotNull(
            resolveMaterialYouPaletteTileBorder(
                look = pipBoyLook,
                selected = true,
                colorScheme = pipBoyCs,
            ),
        )
        assertEquals(2.dp, pipBoySelected.width)
    }

    @Test
    fun activeHopItineraryCard_uses1dpInBrutalistAnd1_5dpInNonWireframePack() {
        val itinerary = HopItinerary(
            id = "tour-active",
            name = "Active Tour",
            stops = listOf(
                HopItineraryStop(id = "stop-1", title = "Gallery", regionName = "Alpha", status = HopStopStatus.PENDING),
            ),
        )
        val state = HopItineraryUiState(
            itineraries = listOf(itinerary),
            activeItineraryId = itinerary.id,
        )
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    HopItineraryPanel(
                        state = state,
                        canTeleport = true,
                        onCreateItinerary = {},
                        onRenameItinerary = { _, _ -> },
                        onMoveItinerary = { _, _ -> },
                        onDuplicateItinerary = {},
                        onDeleteItinerary = {},
                        onStartItinerary = {},
                        onExitItinerary = {},
                        onToggleStopVisited = { _, _ -> },
                        onMoveStop = { _, _, _ -> },
                        onRemoveStop = { _, _ -> },
                        onTeleportToStop = { _, _ -> },
                        onImportTour = {},
                        onStatusMessage = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val brutalistNode = composeRule.onNodeWithTag("hop_itinerary_card_${itinerary.id}")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistCardWidths = brutalistNode.layoutInfo.getModifierInfo()
            .map { it.modifier }
            .mapNotNull { modifier ->
                if (!modifier.javaClass.name.contains("Border")) return@mapNotNull null
                generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                    .firstOrNull()
                    ?.let { field ->
                        field.isAccessible = true
                        when (val raw = field.get(modifier)) {
                            is Dp -> raw
                            is Float -> raw.dp
                            else -> null
                        }
                    }
            }
        assertTrue(
            "Expected 1.dp border on active HopItineraryCard in Brutalist mode, got $brutalistCardWidths",
            brutalistCardWidths.contains(1.dp),
        )
        assertFalse(
            "Expected no 1.5.dp border on active HopItineraryCard in Brutalist mode, got $brutalistCardWidths",
            brutalistCardWidths.contains(1.5.dp),
        )

        activePack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()

        val nonWireframeNode = composeRule.onNodeWithTag("hop_itinerary_card_${itinerary.id}")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val nonWireframeCardWidths = extractBorderWidthsDp(nonWireframeNode.layoutInfo)
        assertTrue(
            "Expected 1.5.dp border on active HopItineraryCard in Pip-Boy mode, got $nonWireframeCardWidths",
            nonWireframeCardWidths.contains(1.5.dp),
        )
    }

    @Test
    fun activeUploadPipelineStepBadge_uses1dpInBrutalistAnd1_5dpInNonWireframePack() {
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ColladaToGltfPipelineCard(
                    fileName = "crate.dae",
                    rawByteSize = 1024,
                    stage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION,
                    options = ColladaToGltfOptions(),
                    meshInspection = null,
                    onOptionsChanged = {},
                    onRunConversion = {},
                    onExportGlb = {},
                )
            }
        }
        composeRule.waitForIdle()

        val brutalistNode = composeRule.onNodeWithTag("collada_gltf_pipeline_card")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistWidths = extractBorderWidthsDp(brutalistNode.layoutInfo)
        assertTrue(
            "Expected 1.dp borders on ColladaToGltfPipelineCard in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(1.dp),
        )
        assertFalse(
            "Expected no 1.5.dp border on active upload step badge in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(1.5.dp),
        )

        activePack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()

        val nonWireframeNode = composeRule.onNodeWithTag("collada_gltf_pipeline_card")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val nonWireframeWidths = extractBorderWidthsDp(nonWireframeNode.layoutInfo)
        assertTrue(
            "Expected 1.5.dp border on active upload step badge in Pip-Boy mode, got $nonWireframeWidths",
            nonWireframeWidths.contains(1.5.dp),
        )
    }

    @Test
    fun speakingVoiceParticipantBadge_uses1dpInBrutalistAnd2dpInNonWireframePack() {
        val participant = VoiceParticipant(
            agentId = UUID.randomUUID(),
            level = 0.75f,
            speaking = true,
            muted = false,
        )
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ParticipantMixerRow(
                    participant = participant,
                    displayName = "Aria Resident",
                    volume = 1f,
                    onVolumeChange = {},
                    onToggleMute = {},
                    modifier = Modifier.testTag("test_voice_participant_row"),
                )
            }
        }
        composeRule.waitForIdle()

        val brutalistNode = composeRule.onNodeWithTag("test_voice_participant_row")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistWidths = extractBorderWidthsDp(brutalistNode.layoutInfo)
        assertTrue(
            "Expected 1.dp border on speaking participant badge in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(1.dp),
        )
        assertFalse(
            "Expected no 2.dp border on speaking participant badge in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(2.dp),
        )

        activePack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()

        val nonWireframeNode = composeRule.onNodeWithTag("test_voice_participant_row")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val nonWireframeWidths = extractBorderWidthsDp(nonWireframeNode.layoutInfo)
        assertTrue(
            "Expected 2.dp border on speaking participant badge in Pip-Boy mode, got $nonWireframeWidths",
            nonWireframeWidths.contains(2.dp),
        )
    }

    @Test
    fun selectedSketchpadColorSwatch_uses1dpInBrutalistAnd3dpInNonWireframePack() {
        val textureStore = LocalTextureRegistry()
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                LocalTextureSketchpadDialog(
                    textureStore = textureStore,
                    deviceTier = DeviceTier.STANDARD,
                    displayName = "Swatch Test",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = null,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val brutalistSwatch = composeRule.onNodeWithTag("sketchpad_color_0")
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistWidths = extractBorderWidthsDp(brutalistSwatch.layoutInfo)
        assertTrue(
            "Expected 1.dp border on selected sketchpad swatch in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(1.dp),
        )
        assertFalse(
            "Expected no 3.dp border on selected sketchpad swatch in Brutalist mode, got $brutalistWidths",
            brutalistWidths.contains(3.dp),
        )

        activePack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()

        val nonWireframeSwatch = composeRule.onNodeWithTag("sketchpad_color_0")
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val nonWireframeWidths = extractBorderWidthsDp(nonWireframeSwatch.layoutInfo)
        assertTrue(
            "Expected 3.dp border on selected sketchpad swatch in Pip-Boy mode, got $nonWireframeWidths",
            nonWireframeWidths.contains(3.dp),
        )
    }
}
