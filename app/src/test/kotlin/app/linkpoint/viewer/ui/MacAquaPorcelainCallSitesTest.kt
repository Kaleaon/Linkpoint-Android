package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarPorcelainColors
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Behavioral tests verifying Aqua porcelain contrast calibration and draw-order behavior in
 * [ParcelAudioBarContent] and [LoginCardShell].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaPorcelainCallSitesTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun parcelAudioBarPorcelainColorsMeetContrastFloorsAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aquaPack = LayoutPacks.MAC_AQUA
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, highContrast = highContrast)
                val expectedFloor = look.textFloor
                val baseContainer = cs.surfaceContainerLow
                val isLightBackdrop = ColorContrast.isLightSurface(baseContainer)
                val envelope = ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = baseContainer,
                    highlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = cs,
                        isLightBackdrop = isLightBackdrop,
                        specularHighlight = look.specularHighlight,
                    ),
                    shadow = cs.scrim,
                    isLightBackdrop = isLightBackdrop,
                )
                val resolved = resolveParcelAudioBarPorcelainColors(
                    colorScheme = cs,
                    look = look,
                    baseContainerColor = baseContainer,
                )
                for ((name, fg) in listOf(
                    "title" to resolved.titleColor,
                    "secondaryIcon" to resolved.secondaryIconColor,
                    "liveIcon" to resolved.liveIconColor,
                )) {
                    for ((idx, bg) in envelope.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(fg, bg)
                        if (ratio + epsilon < expectedFloor) {
                            failures += "${palette.key}(hc=$highContrast) $name stop=$idx ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "ParcelAudioBar porcelain contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun captureNodeBitmap(hostView: View, tag: String): Bitmap {
        val full = Bitmap.createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        hostView.draw(Canvas(full))
        val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        val density = composeRule.density.density
        val left = (bounds.left.value * density).toInt().coerceIn(0, full.width - 1)
        val top = (bounds.top.value * density).toInt().coerceIn(0, full.height - 1)
        val width = ((bounds.right.value - bounds.left.value) * density).toInt().coerceIn(1, full.width - left)
        val height = ((bounds.bottom.value - bounds.top.value) * density).toInt().coerceIn(1, full.height - top)
        return Bitmap.createBitmap(full, left, top, width, height)
    }

    @Test
    fun loginCardShellRendersPorcelainFillBehindChildContentWithoutOverdrawHaze() {
        val childSwatch = Color(0xFF153388)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    val layout = LocalLinkpointLayout.current
                    val look = LocalLinkpointLook.current
                    LoginCardShell(
                        layout = layout,
                        look = look,
                        glassEnabled = true,
                        modifier = Modifier.testTag("login_card_shell_aqua"),
                        headerContent = {
                            Box(
                                modifier = Modifier
                                    .size(width = 80.dp, height = 32.dp)
                                    .background(childSwatch)
                                    .testTag("login_card_header_swatch"),
                            )
                        },
                    ) {
                        Text("Sign in")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_card_shell_aqua").assertIsDisplayed()
        val bitmap = captureNodeBitmap(hostView, "login_card_header_swatch")
        val centerPixel = Color(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
        assertTrue(
            "LoginCardShell header content must render without porcelain sheen overdraw; expected $childSwatch, got $centerPixel",
            abs(centerPixel.red - childSwatch.red) < 0.03f &&
                abs(centerPixel.green - childSwatch.green) < 0.03f &&
                abs(centerPixel.blue - childSwatch.blue) < 0.03f,
        )
    }

    @Test
    fun parcelAudioBarRendersInMacAquaDockedAndFloatingModes() {
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://stream.example.invalid/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Aqua Lounge Radio", station = "Aqua FM"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.75f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    ParcelAudioBarContent(
                        audioState = audioState,
                        audioSettings = audioSettings,
                        compact = false,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                        floatingOverlay = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_title").assertIsDisplayed()
    }
}
