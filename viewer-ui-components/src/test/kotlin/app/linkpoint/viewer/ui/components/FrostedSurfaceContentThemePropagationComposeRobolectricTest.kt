package app.linkpoint.viewer.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FrostedSurfaceContentThemePropagationComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun frostedSurfaceContentThemePropagatesOnAccentAndRoleMatchedOnContainerTokens() {
        val palette = Palettes.ALL.first { it.key == "liquid_glass_dark" }
        var expectedSpec: FrostedSurfaceTreatmentSpec? = null
        var rawPrimaryContainer = Color.Unspecified
        var rawSecondaryContainer = Color.Unspecified
        var rawTertiaryContainer = Color.Unspecified
        var rawErrorContainer = Color.Unspecified
        var observedMaterialOnPrimary = Color.Unspecified
        var observedMaterialOnSecondary = Color.Unspecified
        var observedMaterialOnTertiary = Color.Unspecified
        var observedMaterialOnError = Color.Unspecified
        var observedMaterialOnPrimaryContainer = Color.Unspecified
        var observedMaterialOnSecondaryContainer = Color.Unspecified
        var observedMaterialOnTertiaryContainer = Color.Unspecified
        var observedMaterialOnErrorContainer = Color.Unspecified
        var observedMaterialPrimaryContainer = Color.Unspecified
        var observedMaterialSecondaryContainer = Color.Unspecified
        var observedMaterialTertiaryContainer = Color.Unspecified
        var observedMaterialErrorContainer = Color.Unspecified
        var observedLinkpointOnPrimary = Color.Unspecified
        var observedLinkpointOnSecondary = Color.Unspecified
        var observedLinkpointOnTertiary = Color.Unspecified
        var observedLinkpointOnError = Color.Unspecified
        var observedLinkpointOnPrimaryContainer = Color.Unspecified
        var observedLinkpointOnSecondaryContainer = Color.Unspecified
        var observedLinkpointOnTertiaryContainer = Color.Unspecified
        var observedLinkpointOnErrorContainer = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val rawCs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                rawPrimaryContainer = rawCs.primaryContainer
                rawSecondaryContainer = rawCs.secondaryContainer
                rawTertiaryContainer = rawCs.tertiaryContainer
                rawErrorContainer = rawCs.errorContainer
                val spec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = rawCs.primaryContainer,
                    isLight = lp.isLight,
                    colorScheme = rawCs,
                    rawContentColor = rawCs.onPrimaryContainer,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    linkpointColors = lp,
                    highContrast = look.highContrast,
                )
                expectedSpec = spec
                FrostedSurfaceContentTheme(frostedSpec = spec, colorScheme = rawCs) {
                    val innerMaterial = MaterialTheme.colorScheme
                    val innerLinkpoint = LocalLinkpointColorScheme.current
                    observedMaterialOnPrimary = innerMaterial.onPrimary
                    observedMaterialOnSecondary = innerMaterial.onSecondary
                    observedMaterialOnTertiary = innerMaterial.onTertiary
                    observedMaterialOnError = innerMaterial.onError
                    observedMaterialOnPrimaryContainer = innerMaterial.onPrimaryContainer
                    observedMaterialOnSecondaryContainer = innerMaterial.onSecondaryContainer
                    observedMaterialOnTertiaryContainer = innerMaterial.onTertiaryContainer
                    observedMaterialOnErrorContainer = innerMaterial.onErrorContainer
                    observedMaterialPrimaryContainer = innerMaterial.primaryContainer
                    observedMaterialSecondaryContainer = innerMaterial.secondaryContainer
                    observedMaterialTertiaryContainer = innerMaterial.tertiaryContainer
                    observedMaterialErrorContainer = innerMaterial.errorContainer
                    observedLinkpointOnPrimary = innerLinkpoint.onPrimary
                    observedLinkpointOnSecondary = innerLinkpoint.onSecondary
                    observedLinkpointOnTertiary = innerLinkpoint.onTertiary
                    observedLinkpointOnError = innerLinkpoint.onError
                    observedLinkpointOnPrimaryContainer = innerLinkpoint.onPrimaryContainer
                    observedLinkpointOnSecondaryContainer = innerLinkpoint.onSecondaryContainer
                    observedLinkpointOnTertiaryContainer = innerLinkpoint.onTertiaryContainer
                    observedLinkpointOnErrorContainer = innerLinkpoint.onErrorContainer
                }
            }
        }

        val spec = requireNotNull(expectedSpec)
        assertEquals(spec.onPrimary, observedMaterialOnPrimary)
        assertEquals(spec.onSecondary, observedMaterialOnSecondary)
        assertEquals(spec.onTertiary, observedMaterialOnTertiary)
        assertEquals(spec.onError, observedMaterialOnError)
        assertEquals(spec.onPrimaryContainer, observedMaterialOnPrimaryContainer)
        assertEquals(spec.onSecondaryContainer, observedMaterialOnSecondaryContainer)
        assertEquals(spec.onTertiaryContainer, observedMaterialOnTertiaryContainer)
        assertEquals(spec.onErrorContainer, observedMaterialOnErrorContainer)

        assertEquals(spec.onPrimary, observedLinkpointOnPrimary)
        assertEquals(spec.onSecondary, observedLinkpointOnSecondary)
        assertEquals(spec.onTertiary, observedLinkpointOnTertiary)
        assertEquals(spec.onError, observedLinkpointOnError)
        assertEquals(spec.onPrimaryContainer, observedLinkpointOnPrimaryContainer)
        assertEquals(spec.onSecondaryContainer, observedLinkpointOnSecondaryContainer)
        assertEquals(spec.onTertiaryContainer, observedLinkpointOnTertiaryContainer)
        assertEquals(spec.onErrorContainer, observedLinkpointOnErrorContainer)

        // Semantic container fills must remain unaltered.
        assertEquals(rawPrimaryContainer, observedMaterialPrimaryContainer)
        assertEquals(rawSecondaryContainer, observedMaterialSecondaryContainer)
        assertEquals(rawTertiaryContainer, observedMaterialTertiaryContainer)
        assertEquals(rawErrorContainer, observedMaterialErrorContainer)

        // Every stop in the frosted primaryContainer envelope must satisfy WCAG AA >= 4.5:1.
        spec.compositeEnvelope.forEachIndexed { idx, bg ->
            val ratio = ColorContrast.contrastRatio(observedMaterialOnPrimaryContainer, bg)
            assertTrue(
                "liquid_glass_dark primaryContainer env[$idx] contrast ${"%.2f".format(ratio)}:1 < 4.5:1",
                ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }
    }
}
