package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkeuomorphLinearProgressComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun darkPalette() = Palettes.ALL.first { !it.light }

    private fun collectRoundedBevels(node: SemanticsNode): List<RoundedTactileBevelElement> {
        val out = mutableListOf<RoundedTactileBevelElement>()
        fun walk(current: SemanticsNode) {
            current.layoutInfo.getModifierInfo().forEach { info ->
                val mod = info.modifier
                if (mod is RoundedTactileBevelElement) {
                    out += mod
                }
            }
        }
        walk(node)
        if (out.isEmpty()) {
            node.parent?.let(::walk)
        }
        return out
    }

    @Test
    fun skeuomorphFillSheenResolvesLightDarkAndHighContrastColors() {
        val surfaceLowest = Color(0xFFFFFFFF)
        val darkSpecular = Color(0xFF1C2430)
        val scrim = Color(0xFF000000)

        val lightSheen = resolveSkeuomorphFillSheenColors(
            isLight = true,
            scrim = scrim,
            surfaceContainerLowest = surfaceLowest,
            specularHighlight = darkSpecular,
            highContrast = false,
        )
        assertEquals(surfaceLowest.copy(alpha = 0.32f), lightSheen.topHighlightColor)
        assertEquals(scrim.copy(alpha = 0.14f), lightSheen.bottomShadowColor)
        assertNotNull(
            skeuomorphFillSheenBrush(
                isLight = true,
                scrim = scrim,
                surfaceContainerLowest = surfaceLowest,
                specularHighlight = darkSpecular,
                highContrast = false,
            ),
        )

        val darkSheen = resolveSkeuomorphFillSheenColors(
            isLight = false,
            scrim = scrim,
            surfaceContainerLowest = surfaceLowest,
            specularHighlight = darkSpecular,
            highContrast = false,
        )
        assertEquals(darkSpecular.copy(alpha = 0.20f), darkSheen.topHighlightColor)
        assertEquals(scrim.copy(alpha = 0.22f), darkSheen.bottomShadowColor)
        assertNotNull(
            skeuomorphFillSheenBrush(
                isLight = false,
                scrim = scrim,
                surfaceContainerLowest = surfaceLowest,
                specularHighlight = darkSpecular,
                highContrast = false,
            ),
        )

        val hcSheen = resolveSkeuomorphFillSheenColors(
            isLight = true,
            scrim = scrim,
            surfaceContainerLowest = surfaceLowest,
            specularHighlight = darkSpecular,
            highContrast = true,
        )
        assertEquals(Color.Transparent, hcSheen.topHighlightColor)
        assertEquals(Color.Transparent, hcSheen.bottomShadowColor)
        assertNull(
            skeuomorphFillSheenBrush(
                isLight = true,
                scrim = scrim,
                surfaceContainerLowest = surfaceLowest,
                specularHighlight = darkSpecular,
                highContrast = true,
            ),
        )
    }

    @Test
    fun skeuomorphLinearProgressFillBoundsHandlesDeterminateIndeterminateRtlAndReducedMotion() {
        val ltrHalf = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = 0.5f,
            indeterminatePhase = 0f,
            reducedMotion = false,
            isRtl = false,
        )
        assertEquals(0f, ltrHalf.leftPx, 0.01f)
        assertEquals(100f, ltrHalf.widthPx, 0.01f)

        val rtlHalf = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = 0.5f,
            indeterminatePhase = 0f,
            reducedMotion = false,
            isRtl = true,
        )
        assertEquals(100f, rtlHalf.leftPx, 0.01f)
        assertEquals(100f, rtlHalf.widthPx, 0.01f)

        val nanProgress = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = Float.NaN,
            indeterminatePhase = 0f,
            reducedMotion = false,
            isRtl = false,
        )
        assertEquals(0f, nanProgress.widthPx, 0.01f)

        val overflowProgress = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = 1.8f,
            indeterminatePhase = 0f,
            reducedMotion = false,
            isRtl = false,
        )
        assertEquals(200f, overflowProgress.widthPx, 0.01f)

        val reducedLtr = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = null,
            indeterminatePhase = 0.1f,
            reducedMotion = true,
            isRtl = false,
        )
        val reducedRtl = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = null,
            indeterminatePhase = 0.9f,
            reducedMotion = true,
            isRtl = true,
        )
        assertEquals(66f, reducedLtr.leftPx, 0.01f)
        assertEquals(68f, reducedLtr.widthPx, 0.01f)
        assertEquals(reducedLtr, reducedRtl)

        val sweepLtrEarly = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = null,
            indeterminatePhase = 0.25f,
            reducedMotion = false,
            isRtl = false,
        )
        val sweepRtlEarly = resolveSkeuomorphLinearProgressFillBounds(
            trackWidthPx = 200f,
            clampedProgress = null,
            indeterminatePhase = 0.25f,
            reducedMotion = false,
            isRtl = true,
        )
        assertTrue(
            "RTL indeterminate sweep at early phase must start to the right of LTR sweep",
            sweepRtlEarly.leftPx > sweepLtrEarly.leftPx,
        )
        assertEquals(
            200f,
            (sweepLtrEarly.leftPx + sweepLtrEarly.widthPx) + sweepRtlEarly.leftPx,
            0.01f,
        )
    }

    @Test
    fun skeuomorphLinearProgressRendersDeterminateIndeterminateAcrossLightDarkHighContrastReducedMotionAndRtl() {
        var useLight by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)
        var layoutDir by mutableStateOf(LayoutDirection.Ltr)
        var progressValue by mutableFloatStateOf(0.65f)
        var capturedLook: ResolvedLook? = null
        var capturedHighContrast = false

        composeRule.setContent {
            val palette = if (useLight) lightPalette() else darkPalette()
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedHighContrast = LocalHighContrastEnabled.current
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reducedMotion,
                    LocalLayoutDirection provides layoutDir,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThemedLinearProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.fillMaxWidth().testTag("skeuo_linear_det"),
                        )
                        ThemedLinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().testTag("skeuo_linear_indet"),
                        )
                    }
                }
            }
        }

        for (light in listOf(true, false)) {
            composeRule.runOnUiThread {
                useLight = light
                highContrast = false
                reducedMotion = false
                layoutDir = LayoutDirection.Ltr
                progressValue = 0.65f
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(SKEUOMORPH_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
                .assertCountEquals(2)

            val detNode = composeRule.onNodeWithTag("skeuo_linear_det").fetchSemanticsNode()
            val indetNode = composeRule.onNodeWithTag("skeuo_linear_indet").fetchSemanticsNode()

            assertEquals(
                ProgressBarRangeInfo(current = 0.65f, range = 0f..1f),
                detNode.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertEquals(
                ProgressBarRangeInfo.Indeterminate,
                indetNode.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
            )
            assertTrue(
                "Determinate Skeuomorph linear progress must apply recessed bevel (light=$light)",
                collectRoundedBevels(detNode).any { !it.raised && !it.drawRim },
            )
            assertTrue(
                "Indeterminate Skeuomorph linear progress must apply recessed bevel (light=$light)",
                collectRoundedBevels(indetNode).any { !it.raised && !it.drawRim },
            )
        }

        // Clamping: NaN -> 0f, > 1f -> 1f
        composeRule.runOnUiThread { progressValue = Float.NaN }
        composeRule.waitForIdle()
        assertEquals(
            ProgressBarRangeInfo(current = 0f, range = 0f..1f),
            composeRule.onNodeWithTag("skeuo_linear_det").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        composeRule.runOnUiThread { progressValue = 1.75f }
        composeRule.waitForIdle()
        assertEquals(
            ProgressBarRangeInfo(current = 1f, range = 0f..1f),
            composeRule.onNodeWithTag("skeuo_linear_det").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )

        // High contrast + reduced motion + RTL disables decorative bevels while keeping renderer mounted
        composeRule.runOnUiThread {
            highContrast = true
            reducedMotion = true
            layoutDir = LayoutDirection.Rtl
            progressValue = 0.42f
        }
        composeRule.waitForIdle()

        assertTrue("Expected highContrastOverride to propagate", capturedHighContrast)
        assertTrue(
            "Expected usesSkeuomorphTactileBevel() to stay true in high contrast",
            requireNotNull(capturedLook).usesSkeuomorphTactileBevel(),
        )
        composeRule.onAllNodesWithTag(SKEUOMORPH_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(2)
        val hcDetNode = composeRule.onNodeWithTag("skeuo_linear_det").fetchSemanticsNode()
        val hcIndetNode = composeRule.onNodeWithTag("skeuo_linear_indet").fetchSemanticsNode()
        assertTrue(
            "High contrast must disable decorative RoundedTactileBevelElement on determinate bar",
            collectRoundedBevels(hcDetNode).isEmpty(),
        )
        assertTrue(
            "High contrast must disable decorative RoundedTactileBevelElement on indeterminate bar",
            collectRoundedBevels(hcIndetNode).isEmpty(),
        )
        assertEquals(
            ProgressBarRangeInfo(current = 0.42f, range = 0f..1f),
            hcDetNode.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(
            ProgressBarRangeInfo.Indeterminate,
            hcIndetNode.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        val _ = composeRule.onNodeWithTag("skeuo_linear_det").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skeuo_linear_indet").assertIsDisplayed()
    }

    @Test
    fun nonSkeuomorphPacksDoNotMountSkeuomorphLinearProgressRenderer() {
        var pack by mutableStateOf<LayoutPack>(LayoutPacks.DEFAULT)

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette(), layout = pack) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedLinearProgressIndicator(
                        progress = { 0.5f },
                        modifier = Modifier.fillMaxWidth().testTag("non_skeuo_det"),
                    )
                    ThemedLinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().testTag("non_skeuo_indet"),
                    )
                }
            }
        }

        for (candidate in listOf(LayoutPacks.DEFAULT, LayoutPacks.M3_EXPRESSIVE)) {
            composeRule.runOnUiThread { pack = candidate }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(SKEUOMORPH_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
                .assertCountEquals(0)
            assertTrue(
                "Non-Skeuomorph determinate bar must not install RoundedTactileBevelElement (pack=${candidate.key})",
                collectRoundedBevels(composeRule.onNodeWithTag("non_skeuo_det").fetchSemanticsNode()).isEmpty(),
            )
            assertTrue(
                "Non-Skeuomorph indeterminate bar must not install RoundedTactileBevelElement (pack=${candidate.key})",
                collectRoundedBevels(composeRule.onNodeWithTag("non_skeuo_indet").fetchSemanticsNode()).isEmpty(),
            )
            val _ = composeRule.onNodeWithTag("non_skeuo_det").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_skeuo_indet").assertIsDisplayed()
        }
    }
}
