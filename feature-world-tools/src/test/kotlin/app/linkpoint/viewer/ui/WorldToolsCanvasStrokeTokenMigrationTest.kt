package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.SoundChunkPlan
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.theme.resolveThemedDashedBorderSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorldToolsCanvasStrokeTokenMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldToolsCanvasStrokeTokensObeyTerminalAndHighContrastContracts() {
        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)

        assertEquals(termStdCs.primary, termStdLook.wireframeInactiveBorderColor(termStdCs))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.2.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.25.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.5.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 2.dp))

        val termStdDashedSpec = resolveThemedDashedBorderSpec(
            look = termStdLook,
            colorScheme = termStdCs,
            color = termStdCs.primary.copy(alpha = 0.72f),
            width = resolveThemedCanvasStrokeWidth(termStdLook, 1.25.dp),
            dashLength = 5.dp,
            gapLength = 3.dp,
            enforceContrast = false,
        )
        assertFalse("Terminal edit outline should convert dashed strokes to solid", termStdDashedSpec.dashed)
        assertEquals(1.dp, termStdDashedSpec.strokeWidth)

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)

        assertEquals(termHcCs.primary, termHcLook.wireframeInactiveBorderColor(termHcCs))
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.2.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.25.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.5.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 2.dp) >= 2.dp)

        val termHcDashedSpec = resolveThemedDashedBorderSpec(
            look = termHcLook,
            colorScheme = termHcCs,
            color = termHcCs.primary.copy(alpha = 0.72f),
            width = resolveThemedCanvasStrokeWidth(termHcLook, 1.25.dp),
            dashLength = 5.dp,
            gapLength = 3.dp,
            enforceContrast = false,
        )
        assertFalse("Terminal HC edit outline should convert dashed strokes to solid", termHcDashedSpec.dashed)
        assertTrue(termHcDashedSpec.strokeWidth >= 2.dp)

        val stdCs = buildLinkpointColorScheme(ink, LayoutPacks.POLISHED, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(ink, LayoutPacks.POLISHED, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.POLISHED, stdCs, stdExtra, highContrast = false)
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.dp))
        assertEquals(1.25.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.25.dp))
        assertEquals(1.5.dp, resolveThemedCanvasStrokeWidth(stdLook, 1.5.dp))
        val stdDashedSpec = resolveThemedDashedBorderSpec(
            look = stdLook,
            colorScheme = stdCs,
            color = stdCs.primary.copy(alpha = 0.72f),
            width = resolveThemedCanvasStrokeWidth(stdLook, 1.25.dp),
            dashLength = 5.dp,
            gapLength = 3.dp,
            enforceContrast = false,
        )
        assertTrue("Standard non-wireframe edit outline stays dashed", stdDashedSpec.dashed)
        assertEquals(1.25.dp, stdDashedSpec.strokeWidth)
    }

    @Test
    fun hud2dEditOutlineSpecUsesOpaqueSolidWireframeInBrutalistAndTerminalAndPreservesDefaultDashed() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL)) {
            val stdCs = buildLinkpointColorScheme(ink, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(ink, pack, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

            val idleSpec = resolveHud2dEditOutlineSpec(stdLook, stdCs, isDragging = false)
            assertEquals("${pack.key} idle edit outline must be opaque", 1f, idleSpec.color.alpha, 0.001f)
            assertFalse("${pack.key} idle edit outline must be solid", idleSpec.dashed)
            assertEquals("${pack.key} idle edit outline must be 1.dp", 1.dp, idleSpec.strokeWidth)

            val draggingSpec = resolveHud2dEditOutlineSpec(stdLook, stdCs, isDragging = true)
            assertEquals("${pack.key} dragging edit outline must be opaque", 1f, draggingSpec.color.alpha, 0.001f)
            assertFalse("${pack.key} dragging edit outline must be solid", draggingSpec.dashed)
            assertEquals("${pack.key} dragging edit outline must be 1.dp", 1.dp, draggingSpec.strokeWidth)

            val hcCs = buildLinkpointColorScheme(ink, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(ink, pack, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)

            val hcIdleSpec = resolveHud2dEditOutlineSpec(hcLook, hcCs, isDragging = false)
            assertEquals("${pack.key} HC idle edit outline must be opaque", 1f, hcIdleSpec.color.alpha, 0.001f)
            assertFalse("${pack.key} HC idle edit outline must be solid", hcIdleSpec.dashed)
            assertTrue("${pack.key} HC idle edit outline must be >= 2.dp", hcIdleSpec.strokeWidth >= 2.dp)
        }

        val defaultCs = buildLinkpointColorScheme(ink, LayoutPacks.DEFAULT, highContrast = false)
        val defaultExtra = buildLinkpointExtraColors(ink, LayoutPacks.DEFAULT, highContrast = false)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = false)
        val defaultIdleSpec = resolveHud2dEditOutlineSpec(defaultLook, defaultCs, isDragging = false)
        assertEquals(
            "Default idle edit outline preserves 0.72f alpha",
            defaultCs.primary.copy(alpha = 0.72f),
            defaultIdleSpec.color,
        )
        assertTrue("Default idle edit outline stays dashed", defaultIdleSpec.dashed)
        assertEquals(1.25.dp, defaultIdleSpec.strokeWidth)
    }

    @Test
    fun soundStudioWaveformComposesInTerminalHighContrastMode() {
        val peaks = FloatArray(32) { i -> ((i % 8) + 1) / 8f }
        val chunks = listOf(
            SoundChunkPlan(
                index = 0,
                totalChunks = 2,
                startSample = 0,
                endSample = 44_100,
                durationSec = 25f,
                suggestedName = "clip_01",
            ),
            SoundChunkPlan(
                index = 1,
                totalChunks = 2,
                startSample = 44_100,
                endSample = 88_200,
                durationSec = 25f,
                suggestedName = "clip_02",
            ),
        )
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = true,
            ) {
                SoundStudioWaveformScrubber(
                    waveformPeaks = peaks,
                    totalDurationSec = 50f,
                    trimStartFraction = 0.1f,
                    trimEndFraction = 0.9f,
                    playbackProgress = 0.5f,
                    isPlaying = true,
                    chunkPlans = chunks,
                    enabled = true,
                    onTrimStartChange = {},
                    onTrimEndChange = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mic_studio_chunk_strip").assertIsDisplayed()
    }
}
