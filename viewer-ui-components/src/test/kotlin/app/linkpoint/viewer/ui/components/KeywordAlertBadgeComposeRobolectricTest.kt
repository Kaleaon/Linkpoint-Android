package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KeywordAlertBadgeComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun polishedPackUsesBadgePillShapeZeroElevationAndContainerAwareBorder() {
        var capturedBadgeShape: Shape? = null
        var capturedResolvedShape: Shape? = null
        var capturedExtraSmallShape: Shape? = null
        var capturedPolicy: ThemedCardSurfacePolicy? = null
        var capturedStyle: ThemedSurfaceStyle? = null
        var capturedAlertContentColor = androidx.compose.ui.graphics.Color.Unspecified
        var capturedAlertContainerColor = androidx.compose.ui.graphics.Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val alertStyle = KeywordAlertStyleResolver.resolve(
                    style = KeywordHighlightStyle.AMBER,
                    colorScheme = cs,
                    linkpointColors = lp,
                )
                val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = alertStyle.badgeContainer,
                    contentColor = alertStyle.badgeContent,
                    borderColor = alertStyle.badgeBorder,
                )
                capturedBadgeShape = look.badgeShape
                capturedResolvedShape = surfaceStyle.shape
                capturedExtraSmallShape = MaterialTheme.shapes.extraSmall
                capturedStyle = surfaceStyle
                capturedPolicy = surfacePolicy
                capturedAlertContentColor = alertStyle.badgeContent
                capturedAlertContainerColor = alertStyle.badgeContainer

                KeywordAlertBadge(
                    style = alertStyle,
                    modifier = Modifier.testTag("keyword_alert_badge_polished"),
                )
            }
        }

        composeRule.onNodeWithTag("keyword_alert_badge_polished").assertIsDisplayed()
        composeRule.onNodeWithText("Keyword alert").assertIsDisplayed()

        assertEquals(RoundedCornerShape(999.dp), capturedBadgeShape)
        assertEquals(capturedBadgeShape, capturedResolvedShape)
        assertNotEquals(capturedExtraSmallShape, capturedResolvedShape)

        val surfaceStyle = requireNotNull(capturedStyle)
        val surfacePolicy = requireNotNull(capturedPolicy)
        assertEquals(capturedAlertContentColor, surfaceStyle.contentColor)
        assertEquals(0.dp, surfacePolicy.tonalElevation)
        assertEquals(0.dp, surfacePolicy.shadowElevation)
        assertNotNull(surfacePolicy.surfaceBorder)
        assertTrue(
            "Expected WCAG AA text contrast on POLISHED badge container",
            ColorContrast.contrastRatio(capturedAlertContentColor, capturedAlertContainerColor) >=
                ColorContrast.WCAG_AA_TEXT - 0.01,
        )
    }

    @Test
    fun brutalistAndTonalPacksPreserveBorderAndContrastContracts() {
        var layoutPack by mutableStateOf(LayoutPacks.BRUTALIST)
        var highContrast by mutableStateOf(false)
        var capturedStyle: ThemedSurfaceStyle? = null
        var capturedPolicy: ThemedCardSurfacePolicy? = null
        var capturedChromeProfile: ChromeProfile? = null
        var capturedCardStyle: CardStyle? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val alertStyle = KeywordAlertStyleResolver.resolve(
                    style = KeywordHighlightStyle.ERROR,
                    colorScheme = cs,
                    linkpointColors = lp,
                    highContrast = highContrast,
                )
                val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = alertStyle.badgeContainer,
                    contentColor = alertStyle.badgeContent,
                    borderColor = alertStyle.badgeBorder,
                )
                capturedStyle = surfaceStyle
                capturedPolicy = surfacePolicy
                capturedChromeProfile = look.chromeProfile
                capturedCardStyle = look.look.card

                KeywordAlertBadge(
                    style = alertStyle,
                    modifier = Modifier.testTag("keyword_alert_badge_pack"),
                )
            }
        }

        // Brutalist: sharp rectangle badge shape and opaque border stroke
        composeRule.onNodeWithTag("keyword_alert_badge_pack").assertIsDisplayed()
        composeRule.onNodeWithText("Keyword alert").assertIsDisplayed()
        assertEquals(ChromeProfile.BRUTALIST, capturedChromeProfile)
        assertEquals(RectangleShape, requireNotNull(capturedStyle).shape)
        val brutalistBorder = requireNotNull(requireNotNull(capturedPolicy).surfaceBorder)
        val brutalistBrush = brutalistBorder.brush as SolidColor
        assertEquals(1f, brutalistBrush.value.alpha, 0.001f)

        // M3 Expressive (CardStyle.TONAL) standard: border suppressed, contrast preserved
        layoutPack = LayoutPacks.M3_EXPRESSIVE
        highContrast = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("keyword_alert_badge_pack").assertIsDisplayed()
        assertEquals(CardStyle.TONAL, capturedCardStyle)
        assertNull(requireNotNull(capturedPolicy).surfaceBorder)
        assertTrue(
            ColorContrast.contrastRatio(
                requireNotNull(capturedStyle).contentColor,
                requireNotNull(capturedStyle).containerColor,
            ) >= ColorContrast.WCAG_AA_TEXT - 0.01,
        )

        // M3 Expressive high-contrast: border restored, AAA contrast preserved
        highContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("keyword_alert_badge_pack").assertIsDisplayed()
        assertNotNull(requireNotNull(capturedPolicy).surfaceBorder)
        assertTrue(
            ColorContrast.contrastRatio(
                requireNotNull(capturedStyle).contentColor,
                requireNotNull(capturedStyle).containerColor,
            ) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.01,
        )
    }

    @Test
    fun allHighlightStylesResolveBadgeRoleTokensAcrossCanonicalPacks() {
        val packs = listOf(LayoutPacks.POLISHED, LayoutPacks.BRUTALIST, LayoutPacks.M3_EXPRESSIVE)
        val palette = Palettes.ALL.first()
        for (pack in packs) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = highContrast)
                val expectedTextFloor = ColorContrast.textFloor(highContrast)

                for (highlightStyle in KeywordHighlightStyle.entries) {
                    val alertStyle = KeywordAlertStyleResolver.resolve(
                        style = highlightStyle,
                        colorScheme = cs,
                        linkpointColors = extra,
                        highContrast = highContrast,
                    )
                    val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = alertStyle.badgeContainer,
                        contentColor = alertStyle.badgeContent,
                        borderColor = alertStyle.badgeBorder,
                    )
                    assertEquals(
                        "Badge shape mismatch for ${pack.key}/hc=$highContrast/$highlightStyle",
                        look.badgeShape,
                        surfaceStyle.shape,
                    )
                    assertEquals(alertStyle.badgeContent, surfaceStyle.contentColor)
                    assertEquals(0.dp, surfacePolicy.tonalElevation)
                    assertEquals(0.dp, surfacePolicy.shadowElevation)
                    assertTrue(
                        "Badge text contrast below $expectedTextFloor for ${pack.key}/hc=$highContrast/$highlightStyle",
                        ColorContrast.contrastRatio(surfaceStyle.contentColor, surfaceStyle.containerColor) >=
                            expectedTextFloor - 0.01,
                    )
                }
            }
        }
    }
}
