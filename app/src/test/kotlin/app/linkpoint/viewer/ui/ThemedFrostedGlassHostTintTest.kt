package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedCompositeEnvelope
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedFrostedGlassHost
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedFrostedGlassHostTintTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedFrostedGlassHostForwardsNormalizedResolvedTintToGlassModifierAndBackdropScope() {
        val pack = LayoutPacks.LIQUID_GLASS
        val palette = Palettes.ALL.first()
        val rawScheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, rawScheme, extra, palette.effects)
        val glassAlpha = 0.80f
        val refractionStrength = 0.9f
        val customContainerTint = Color(0xFF1A3A5C)
        val explicitOverrideTint = Color(0xFF5C2A1A)

        fun expectedEnvelopeFor(tint: Color): List<Color> = resolveFrostedSurfaceTreatment(
            resolvedContainer = tint,
            isLight = extra.isLight,
            colorScheme = rawScheme,
            rawContentColor = rawScheme.onSurface,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            alpha = glassAlpha,
            refractionStrength = refractionStrength,
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
            linkpointColors = extra,
            highContrast = look.highContrast,
        ).compositeEnvelope

        var customTintEnvelope: List<Color> = emptyList()
        var explicitOverrideEnvelope: List<Color> = emptyList()
        var unspecifiedTintEnvelope: List<Color> = emptyList()
        var transparentTintEnvelope: List<Color> = emptyList()

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Column {
                        ThemedFrostedGlassHost(
                            active = true,
                            cornerRadius = 16.dp,
                            glassAlpha = glassAlpha,
                            refractionStrength = refractionStrength,
                            containerTint = customContainerTint,
                            modifier = Modifier.testTag("frosted_host_custom_container_tint"),
                        ) {
                            customTintEnvelope = LocalFrostedCompositeEnvelope.current
                            Text("Custom container tint")
                        }
                        ThemedFrostedGlassHost(
                            active = true,
                            cornerRadius = 16.dp,
                            glassAlpha = glassAlpha,
                            refractionStrength = refractionStrength,
                            containerTint = customContainerTint,
                            tintOverride = explicitOverrideTint,
                            modifier = Modifier.testTag("frosted_host_explicit_override_tint"),
                        ) {
                            explicitOverrideEnvelope = LocalFrostedCompositeEnvelope.current
                            Text("Explicit override tint")
                        }
                        ThemedFrostedGlassHost(
                            active = true,
                            cornerRadius = 16.dp,
                            glassAlpha = glassAlpha,
                            refractionStrength = refractionStrength,
                            containerTint = Color.Unspecified,
                            modifier = Modifier.testTag("frosted_host_unspecified_tint"),
                        ) {
                            unspecifiedTintEnvelope = LocalFrostedCompositeEnvelope.current
                            Text("Unspecified tint")
                        }
                        ThemedFrostedGlassHost(
                            active = true,
                            cornerRadius = 16.dp,
                            glassAlpha = glassAlpha,
                            refractionStrength = refractionStrength,
                            containerTint = Color.Transparent,
                            modifier = Modifier.testTag("frosted_host_transparent_tint"),
                        ) {
                            transparentTintEnvelope = LocalFrostedCompositeEnvelope.current
                            Text("Transparent tint")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        fun findGlassElement(tag: String): ThemedLiquidGlassElement {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val elements = node.layoutInfo.getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
            assertEquals("Host $tag must attach exactly 1 ThemedLiquidGlassElement", 1, elements.size)
            return elements.single()
        }

        val customElement = findGlassElement("frosted_host_custom_container_tint")
        val overrideElement = findGlassElement("frosted_host_explicit_override_tint")
        val unspecifiedElement = findGlassElement("frosted_host_unspecified_tint")
        val transparentElement = findGlassElement("frosted_host_transparent_tint")

        val expectedDefaultEnvelope = expectedEnvelopeFor(rawScheme.surfaceContainerHigh)
        val expectedCustomEnvelope = expectedEnvelopeFor(customContainerTint)
        val expectedOverrideEnvelope = expectedEnvelopeFor(explicitOverrideTint)

        assertEquals(
            "Custom containerTint without tintOverride must flow to ThemedLiquidGlassElement.tintOverride",
            customContainerTint,
            customElement.tintOverride,
        )
        assertEquals(
            "Custom containerTint without tintOverride must calibrate FrostedBackdropScope against containerTint",
            expectedCustomEnvelope,
            customTintEnvelope,
        )
        assertNotEquals(
            "Custom containerTint envelope must differ from default surfaceContainerHigh envelope",
            expectedDefaultEnvelope,
            customTintEnvelope,
        )

        assertEquals(
            "Explicit tintOverride must override containerTint on ThemedLiquidGlassElement",
            explicitOverrideTint,
            overrideElement.tintOverride,
        )
        assertEquals(
            "Explicit tintOverride must override containerTint in FrostedBackdropScope",
            expectedOverrideEnvelope,
            explicitOverrideEnvelope,
        )

        assertEquals(
            "Color.Unspecified containerTint must normalize to null for ThemedLiquidGlassElement.tintOverride",
            null,
            unspecifiedElement.tintOverride,
        )
        assertEquals(
            "Color.Unspecified containerTint must fall back to surfaceContainerHigh in FrostedBackdropScope",
            expectedDefaultEnvelope,
            unspecifiedTintEnvelope,
        )

        assertEquals(
            "Color.Transparent containerTint must normalize to null for ThemedLiquidGlassElement.tintOverride",
            null,
            transparentElement.tintOverride,
        )
        assertEquals(
            "Color.Transparent containerTint must fall back to surfaceContainerHigh in FrostedBackdropScope",
            expectedDefaultEnvelope,
            transparentTintEnvelope,
        )
    }
}
