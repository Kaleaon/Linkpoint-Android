package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.LiveDesignPreviewCardForTest
import app.linkpoint.viewer.ui.MoreScreen
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class XmbSilkWaveBackdropComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private fun renderNodeToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liveDesignPreviewCardForTestRendersStaticXmbSilkWaveBackdrop() {
        var capturedView: View? = null
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PSP_XMB,
            ) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides true,
                ) {
                    LiveDesignPreviewCardForTest(
                        activeLayout = LayoutPacks.PSP_XMB,
                        activePalette = Palettes.ALL.first(),
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = true,
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_xmb_wave").assertExists().assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("psp_xmb_wave_backdrop").assertCountEquals(0)

        val rootView = requireNotNull(capturedView)
        val initialBitmap = renderNodeToBitmap(rootView, "appearance_live_preview_xmb_wave")
        try {
            // Advance a quarter of the 12s XMB wave period so any active animation would visibly shift.
            composeRule.mainClock.advanceTimeBy(3_000L)
            composeRule.mainClock.advanceTimeByFrame()
            val laterBitmap = renderNodeToBitmap(rootView, "appearance_live_preview_xmb_wave")
            try {
                assertTrue(
                    "LiveDesignPreviewCard must render a static XmbSilkWaveBackdrop (animate = false)",
                    initialBitmap.sameAs(laterBitmap),
                )
            } finally {
                laterBitmap.recycle()
            }
        } finally {
            initialBitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun animatedXmbSilkWaveBackdropChangesPixelsAcrossAnimationClock() {
        var capturedView: View? = null
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PSP_XMB,
            ) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides true,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        XmbSilkWaveBackdrop(animate = true)
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertExists().assertIsDisplayed()

        val rootView = requireNotNull(capturedView)
        val initialBitmap = renderNodeToBitmap(rootView, "psp_xmb_wave_backdrop")
        try {
            composeRule.mainClock.advanceTimeBy(3_000L)
            composeRule.mainClock.advanceTimeByFrame()
            val laterBitmap = renderNodeToBitmap(rootView, "psp_xmb_wave_backdrop")
            try {
                assertFalse(
                    "Animated XmbSilkWaveBackdrop must advance its wave pixels across the animation clock",
                    initialBitmap.sameAs(laterBitmap),
                )
            } finally {
                laterBitmap.recycle()
            }
        } finally {
            initialBitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun highContrastXmbSilkWaveBackdropRendersSolidBackgroundAndStaysStatic() {
        var capturedView: View? = null
        var expectedBackgroundArgb = 0
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PSP_XMB,
                highContrastOverride = true,
            ) {
                expectedBackgroundArgb = MaterialTheme.colorScheme.background.toArgb()
                CompositionLocalProvider(
                    LocalHighContrastEnabled provides true,
                    LocalGlassEffectsEnabled provides true,
                    LocalDecorativeMotionAllowed provides true,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        XmbSilkWaveBackdrop(animate = true)
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertExists().assertIsDisplayed()

        val rootView = requireNotNull(capturedView)
        val initialBitmap = renderNodeToBitmap(rootView, "psp_xmb_wave_backdrop")
        try {
            val width = initialBitmap.width
            val height = initialBitmap.height
            assertTrue("Expected non-empty backdrop bitmap", width > 0 && height > 0)
            val pixels = IntArray(width * height)
            initialBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            for (i in pixels.indices) {
                assertEquals(
                    "High Contrast XmbSilkWaveBackdrop pixel[$i] must match solid cs.background without waves or gradient",
                    expectedBackgroundArgb,
                    pixels[i],
                )
            }

            composeRule.mainClock.advanceTimeBy(3_000L)
            composeRule.mainClock.advanceTimeByFrame()
            val laterBitmap = renderNodeToBitmap(rootView, "psp_xmb_wave_backdrop")
            try {
                assertTrue(
                    "High Contrast XmbSilkWaveBackdrop must remain static across the animation clock",
                    initialBitmap.sameAs(laterBitmap),
                )
            } finally {
                laterBitmap.recycle()
            }
        } finally {
            initialBitmap.recycle()
        }
    }
}
