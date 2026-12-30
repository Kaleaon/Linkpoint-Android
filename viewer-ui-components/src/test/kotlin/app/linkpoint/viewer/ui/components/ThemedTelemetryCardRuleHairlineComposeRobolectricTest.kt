package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.hudOverlaySurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedTelemetryCardRuleHairlineComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun artDecoTelemetryCardRendersRuleHairlinesWithZeroCornerCardShapeAndPreservesBadgeTile() {
        var highContrast by mutableStateOf(false)
        var capturedCardShape: Shape? = null
        var capturedRuleStyle: ThemedCardRuleStyle? = null
        var capturedSurfaceBorderNull = false
        var capturedBadgeBorderNonNull = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val hudBackdrop = cs.hudOverlaySurface(look)
                capturedCardShape = look.cardShape

                val cardChrome = resolveThemedTelemetryCardChromeSpec(
                    pack = LayoutPacks.RULE_RAIL,
                    look = look,
                    colorScheme = cs,
                    useBadgeShape = false,
                    containerColor = cs.surfaceContainerLow,
                    accentColor = cs.primary,
                    borderColor = null,
                    showBorder = true,
                    backdropColor = hudBackdrop,
                    highContrast = highContrast,
                )
                val (cardStyle, cardPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = cs.surfaceContainerLow,
                    contentColor = cs.onSurface,
                    border = cardChrome.border,
                    useDefaultBorder = cardChrome.useDefaultBorder,
                    allowSurfaceTreatment = false,
                    allowRuleBorderRouting = cardChrome.allowRuleBorderRouting,
                )
                capturedSurfaceBorderNull = cardPolicy.surfaceBorder == null
                capturedRuleStyle = resolveThemedSurfaceRuleStyle(
                    look = look,
                    role = ThemedSurfaceRole.CARD,
                    useDefaultBorder = cardChrome.useDefaultBorder,
                    border = cardChrome.border,
                    borderColor = null,
                    containerColor = cardStyle.containerColor,
                    colorScheme = cs,
                    allowRuleBorderRouting = cardChrome.allowRuleBorderRouting,
                    hostBackdropColor = hudBackdrop,
                )

                val badgeChrome = resolveThemedTelemetryCardChromeSpec(
                    pack = LayoutPacks.RULE_RAIL,
                    look = look,
                    colorScheme = cs,
                    useBadgeShape = true,
                    containerColor = cs.errorContainer,
                    accentColor = cs.error,
                    borderColor = cs.error,
                    showBorder = true,
                    backdropColor = cs.surfaceContainerLow,
                    highContrast = highContrast,
                )
                capturedBadgeBorderNonNull = badgeChrome.border != null

                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    ThemedTelemetryCard(
                        containerColor = cs.surfaceContainerLow,
                        backdropColor = hudBackdrop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("art_deco_telemetry_card"),
                    ) {
                        Text(text = "Region telemetry", modifier = Modifier.padding(8.dp))
                    }
                    ThemedTelemetryCard(
                        containerColor = cs.errorContainer,
                        borderColor = cs.error,
                        backdropColor = hudBackdrop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("art_deco_tinted_telemetry_card"),
                    ) {
                        Text(text = "Critical lag cause", modifier = Modifier.padding(8.dp))
                    }
                    ThemedTelemetryCard(
                        useBadgeShape = true,
                        containerColor = cs.errorContainer,
                        borderColor = cs.error,
                        showBorder = true,
                        backdropColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("art_deco_badge_tile"),
                    ) {
                        Text(text = "Bottleneck tile", modifier = Modifier.padding(6.dp))
                    }
                    ThemedTelemetryCard(
                        containerColor = cs.surfaceContainerLow,
                        showBorder = false,
                        backdropColor = hudBackdrop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("art_deco_borderless_card"),
                    ) {
                        Text(text = "Borderless telemetry", modifier = Modifier.padding(8.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("art_deco_telemetry_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_tinted_telemetry_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_badge_tile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("art_deco_borderless_card").assertIsDisplayed()

        assertEquals(RectangleShape, capturedCardShape)
        assertTrue(capturedSurfaceBorderNull)
        assertTrue(capturedBadgeBorderNonNull)
        assertNotNull(capturedRuleStyle)
        assertEquals(1.dp, capturedRuleStyle?.topRuleWidth)

        // Toggle High-Contrast and verify top hairline widens to 2.dp while keeping null box border
        highContrast = true
        composeRule.waitForIdle()
        assertTrue(capturedSurfaceBorderNull)
        assertEquals(2.dp, capturedRuleStyle?.topRuleWidth)
    }

    @Test
    fun pipBoyAndCyberpunkTelemetryCardsContinueToRenderUnchanged() {
        var activePack by mutableStateOf(LayoutPacks.PIP_BOY)
        var capturedPipBoyBorder: Color? = null
        var capturedCyberpunkColors: CyberpunkTelemetryCardColors? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val chrome = resolveThemedTelemetryCardChromeSpec(
                    pack = activePack,
                    look = look,
                    colorScheme = cs,
                    useBadgeShape = false,
                    containerColor = cs.surfaceContainerLow,
                    accentColor = cs.primary,
                    borderColor = null,
                    showBorder = true,
                    backdropColor = look.cardContrastSurface,
                    highContrast = false,
                )
                capturedPipBoyBorder = chrome.pipBoyBorderColor
                capturedCyberpunkColors = chrome.cyberpunkCardColors

                ThemedTelemetryCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tactical_telemetry_card"),
                ) {
                    Text(text = "Tactical telemetry", modifier = Modifier.padding(8.dp))
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tactical_telemetry_card").assertIsDisplayed()
        assertNotNull(capturedPipBoyBorder)
        assertNull(capturedCyberpunkColors)

        activePack = LayoutPacks.CYBERPUNK
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tactical_telemetry_card").assertIsDisplayed()
        assertNull(capturedPipBoyBorder)
        assertNotNull(capturedCyberpunkColors)
    }

    @Test
    fun cyberpunkTelemetryCardAlignsCardAndBadgeCutSizesAndClampsHighContrastTickStroke() {
        var highContrast by mutableStateOf(false)
        var capturedCardSpec: ThemedTelemetryCardChromeSpec? = null
        var capturedBadgeSpec: ThemedTelemetryCardChromeSpec? = null
        var capturedCardShape: Shape? = null
        var capturedBadgeShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedCardShape = look.cardShape
                capturedBadgeShape = look.badgeShape
                capturedCardSpec = resolveThemedTelemetryCardChromeSpec(
                    pack = LayoutPacks.CYBERPUNK,
                    look = look,
                    colorScheme = cs,
                    useBadgeShape = false,
                    containerColor = cs.surfaceContainerLow,
                    accentColor = cs.primary,
                    borderColor = null,
                    showBorder = true,
                    backdropColor = look.cardContrastSurface,
                    highContrast = highContrast,
                )
                capturedBadgeSpec = resolveThemedTelemetryCardChromeSpec(
                    pack = LayoutPacks.CYBERPUNK,
                    look = look,
                    colorScheme = cs,
                    useBadgeShape = true,
                    containerColor = cs.surfaceContainer,
                    accentColor = cs.primary,
                    borderColor = null,
                    showBorder = true,
                    backdropColor = cs.surfaceContainerLow,
                    highContrast = highContrast,
                )

                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    ThemedTelemetryCard(
                        useBadgeShape = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cyberpunk_telemetry_card"),
                    ) {
                        Text(text = "Region telemetry", modifier = Modifier.padding(8.dp))
                    }
                    ThemedTelemetryCard(
                        useBadgeShape = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cyberpunk_telemetry_badge"),
                    ) {
                        Text(text = "Client 8 ms", modifier = Modifier.padding(4.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("cyberpunk_telemetry_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_telemetry_badge").assertIsDisplayed()

        val density = Density(1f)
        val sampleSize = Size(100f, 100f)
        val cardCutShape = capturedCardShape as CutCornerShape
        val badgeCutShape = capturedBadgeShape as CutCornerShape
        assertEquals(8.dp, capturedCardSpec?.cyberpunkTickCutSize)
        assertEquals(8f, cardCutShape.topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(4.dp, capturedBadgeSpec?.cyberpunkTickCutSize)
        assertEquals(4f, badgeCutShape.topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(1.dp, capturedCardSpec?.cyberpunkTickStrokeWidth)
        assertEquals(1.dp, capturedBadgeSpec?.cyberpunkTickStrokeWidth)

        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("cyberpunk_telemetry_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_telemetry_badge").assertIsDisplayed()
        assertEquals(2.dp, capturedCardSpec?.cyberpunkTickStrokeWidth)
        assertEquals(2.dp, capturedBadgeSpec?.cyberpunkTickStrokeWidth)
    }
}
