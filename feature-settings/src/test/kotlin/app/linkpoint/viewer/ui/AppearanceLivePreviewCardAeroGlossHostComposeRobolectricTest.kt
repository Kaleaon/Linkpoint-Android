package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class AppearanceLivePreviewCardAeroGlossHostComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun liveDesignPreviewCardRendersFrutigerAeroPreviewInsideActiveAeroGlossHost() {
        val aeroPalette = Palettes.byKey("aero")
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        var outerHostInAeroGloss = false

        composeRule.setContent {
            LinkpointTheme(
                palette = aeroPalette,
                layout = aeroPack,
            ) {
                ThemedSurface {
                    outerHostInAeroGloss = LocalAeroGlossHost.current
                    CompositionLocalProvider(LocalAeroGlossHost provides true) {
                        LiveDesignPreviewCard(
                            activePalette = aeroPalette,
                            activeLayout = aeroPack,
                            glassEffectsEnabled = true,
                            crtEffectsEnabled = false,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Outer Settings surface must establish LocalAeroGlossHost = true", outerHostInAeroGloss)
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()

        // Confirm why resetting LocalAeroGlossHost at the preview boundary restores Aero gloss:
        // with inAeroGlossHost = false, inner preview surfaces receive the shader backdrop instead
        // of degrading to nested inset transparency.
        val cs = buildLinkpointColorScheme(aeroPalette, aeroPack)
        val extra = buildLinkpointExtraColors(aeroPalette, aeroPack, cs)
        val look = LookResolver.resolve(aeroPack, cs, extra)
        val resetPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.GLOSS,
            colorScheme = cs,
            glassEnabled = true,
            resolvedContainerColor = look.cardSurface,
            defaultBorder = look.cardBorder,
            inAeroGlossHost = false,
        )
        val leakedPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.GLOSS,
            colorScheme = cs,
            glassEnabled = true,
            resolvedContainerColor = look.cardSurface,
            defaultBorder = look.cardBorder,
            inAeroGlossHost = true,
        )
        assertTrue("Reset preview boundary must enable Aero gloss shader backdrop", resetPolicy.useShaderBackdrop)
        assertFalse("Leaked inAeroGlossHost = true would suppress Aero gloss shader backdrop", leakedPolicy.useShaderBackdrop)
    }

    @Test
    fun liveDesignPreviewCardPropagatesAeroGlossHostToInnerCardAndChipsWhenGlassEnabled() {
        val aeroPalette = Palettes.byKey("aero")
        val aeroPack = LayoutPacks.FRUTIGER_AERO

        composeRule.setContent {
            LinkpointTheme(
                palette = aeroPalette,
                layout = aeroPack,
                glassEffectsEnabled = true,
            ) {
                LiveDesignPreviewCard(
                    activePalette = aeroPalette,
                    activeLayout = aeroPack,
                    glassEffectsEnabled = true,
                    crtEffectsEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_inner_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, true))
        val _ = composeRule.onNodeWithTag("appearance_preview_chips")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, true))
        val _ = composeRule.onNodeWithTag("appearance_v3_profile_summary")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
    }

    @Test
    fun liveDesignPreviewCardPropagatesAeroGlossHostToInnerCardAndChipsWhenGlassDisabled() {
        val aeroPalette = Palettes.byKey("aero")
        val aeroPack = LayoutPacks.FRUTIGER_AERO

        composeRule.setContent {
            LinkpointTheme(
                palette = aeroPalette,
                layout = aeroPack,
                glassEffectsEnabled = false,
            ) {
                LiveDesignPreviewCard(
                    activePalette = aeroPalette,
                    activeLayout = aeroPack,
                    glassEffectsEnabled = false,
                    crtEffectsEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_inner_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, true))
        val _ = composeRule.onNodeWithTag("appearance_preview_chips")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, true))
        val _ = composeRule.onNodeWithTag("appearance_v3_profile_summary")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
    }

    @Test
    fun liveDesignPreviewCardDisablesAeroGlossHostInHighContrastMode() {
        val aeroPalette = Palettes.byKey("aero")
        val aeroPack = LayoutPacks.FRUTIGER_AERO

        composeRule.setContent {
            LinkpointTheme(
                palette = aeroPalette,
                layout = aeroPack,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                LiveDesignPreviewCard(
                    activePalette = aeroPalette,
                    activeLayout = aeroPack,
                    glassEffectsEnabled = true,
                    crtEffectsEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_inner_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
        val _ = composeRule.onNodeWithTag("appearance_preview_chips")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
        val _ = composeRule.onNodeWithTag("appearance_v3_profile_summary")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
    }

    @Test
    fun liveDesignPreviewCardKeepsAeroGlossHostFalseForNonAeroPacksEvenInsideAeroHost() {
        val palette = Palettes.byKey("ink")
        val nonAeroPack = LayoutPacks.LIQUID_GLASS

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.FRUTIGER_AERO,
                glassEffectsEnabled = true,
            ) {
                CompositionLocalProvider(LocalAeroGlossHost provides true) {
                    LiveDesignPreviewCard(
                        activePalette = palette,
                        activeLayout = nonAeroPack,
                        glassEffectsEnabled = true,
                        crtEffectsEnabled = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_inner_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
        if (nonAeroPack.look.chips) {
            val _ = composeRule.onNodeWithTag("appearance_preview_chips")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
        }
        val _ = composeRule.onNodeWithTag("appearance_v3_profile_summary")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(PreviewAeroGlossHostActiveKey, false))
    }
}
