package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.MoreScreen
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class XmbSilkWaveBackdropComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun xmbSilkWaveBackdropDoesNotRecomposeAcrossAnimationFrames() {
        var compositions = 0
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides true,
                ) {
                    SideEffect { compositions++ }
                    XmbSilkWaveBackdrop(animate = true)
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val initialCompositions = compositions
        assertEquals("Expected single initial composition", 1, initialCompositions)

        // Advance through multiple 60fps animation frames (~1 second total)
        repeat(60) {
            composeRule.mainClock.advanceTimeBy(16L)
        }

        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertExists().assertIsDisplayed()
        assertEquals(
            "XmbSilkWaveBackdrop must defer phase reads to draw phase without recomposing per frame",
            initialCompositions,
            compositions,
        )
    }

    @Test
    fun xmbSilkWaveBackdropRendersStaticFallbackWhenPausedOrMotionDisallowed() {
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides false,
                ) {
                    XmbSilkWaveBackdrop(animate = false)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertExists().assertIsDisplayed()
    }

    @Test
    fun moreScreenUnderPspXmbDoesNotMountNestedWaveBackdropAndUsesFrostedChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.PSP_XMB
        val look = LookResolver.resolve(
            pack,
            buildLinkpointColorScheme(palette, pack),
            buildLinkpointExtraColors(palette, pack),
        )

        val frostedConfig = resolveMoreHubChromeConfig(
            layout = pack,
            look = look,
            glassEnabled = true,
        )
        assertEquals(Color.Transparent, frostedConfig.profileSurfaceColor)
        assertNull(frostedConfig.profileAndTileBorder)

        val fallbackConfig = resolveMoreHubChromeConfig(
            layout = pack,
            look = look,
            glassEnabled = false,
        )
        assertEquals(look.cardSurface.copy(alpha = 1f), fallbackConfig.profileSurfaceColor)
        assertEquals(1f, fallbackConfig.profileSurfaceColor.alpha, 0.001f)
        assertEquals(look.cardBorder, fallbackConfig.profileAndTileBorder)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = pack,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = app.host)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("psp_xmb_wave_backdrop").assertCountEquals(0)
    }

    @Test
    fun moreScreenUnderPspXmbWithGlassDisabledRendersProfileWithoutNestedWaveBackdrop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PSP_XMB,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = app.host)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("psp_xmb_wave_backdrop").assertCountEquals(0)
    }

    @Test
    fun xmbSilkWaveBackdropUsesCustomTestTagWhenProvided() {
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides false,
                ) {
                    XmbSilkWaveBackdrop(
                        animate = false,
                        testTag = "custom_xmb_wave_backdrop",
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("custom_xmb_wave_backdrop").assertExists().assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("psp_xmb_wave_backdrop").assertCountEquals(0)
    }

    @Test
    fun liveDesignPreviewCardUnderPspXmbUsesDistinctWaveTagWithoutDuplicateShellTag() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setLayout(LayoutPacks.PSP_XMB.key)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PSP_XMB,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    AppearanceBottomSheet(host = app.host, onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_xmb_wave").assertExists().assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("psp_xmb_wave_backdrop").assertCountEquals(0)
    }
}
