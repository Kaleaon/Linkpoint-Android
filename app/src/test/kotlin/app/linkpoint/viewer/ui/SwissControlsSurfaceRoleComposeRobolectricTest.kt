package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.inspector.WindowInspector
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.SleepTimerChip
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveParcelAudioControlBorder
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

/**
 * Behavioral Robolectric Compose tests verifying Swiss Grid default and High Contrast rendering
 * for [BuyLandModal] ownership selection, [SleepTimerChip], and [AutoPilotFloatingChip].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwissControlsSurfaceRoleComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun fontWeightOf(node: SemanticsNodeInteraction): FontWeight? {
        val semanticsNode = node.fetchSemanticsNode()
        val action = semanticsNode.config[SemanticsActions.GetTextLayoutResult]
        val results = mutableListOf<TextLayoutResult>()
        val _ = action.action?.invoke(results)
        return results.firstOrNull()?.layoutInput?.style?.fontWeight
    }

    private fun captureNodeBitmap(hostView: View, node: SemanticsNodeInteraction): Bitmap {
        val fullBitmap = createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            hostView.draw(Canvas(fullBitmap))
        }
        val rect = node.fetchSemanticsNode().boundsInRoot
        val left = rect.left.toInt().coerceIn(0, fullBitmap.width - 1)
        val top = rect.top.toInt().coerceIn(0, fullBitmap.height - 1)
        val width = rect.width.toInt().coerceIn(1, fullBitmap.width - left)
        val height = rect.height.toInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    private fun captureDialogNodeBitmap(node: SemanticsNodeInteraction): Bitmap {
        val dialogRoot = WindowInspector.getGlobalWindowViews().last()
        return captureNodeBitmap(dialogRoot, node)
    }

    private fun colorMatches(actualArgb: Int, expectedColor: Color, tolerance: Int = 28): Boolean {
        val expectedArgb = expectedColor.toArgb()
        val dr = abs(android.graphics.Color.red(actualArgb) - android.graphics.Color.red(expectedArgb))
        val dg = abs(android.graphics.Color.green(actualArgb) - android.graphics.Color.green(expectedArgb))
        val db = abs(android.graphics.Color.blue(actualArgb) - android.graphics.Color.blue(expectedArgb))
        return dr <= tolerance && dg <= tolerance && db <= tolerance
    }

    private fun countMatchingPixelsInRect(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        expectedColor: Color,
        tolerance: Int = 28,
    ): Int {
        val clampedLeft = left.coerceIn(0, bitmap.width - 1)
        val clampedTop = top.coerceIn(0, bitmap.height - 1)
        val clampedRight = right.coerceIn(clampedLeft + 1, bitmap.width)
        val clampedBottom = bottom.coerceIn(clampedTop + 1, bitmap.height)
        var matches = 0
        for (y in clampedTop until clampedBottom) {
            for (x in clampedLeft until clampedRight) {
                if (colorMatches(bitmap.getPixel(x, y), expectedColor, tolerance)) {
                    matches++
                }
            }
        }
        return matches
    }

    private fun assertFourSidedFrameRendered(
        label: String,
        bitmap: Bitmap,
        expectedBorderColor: Color,
        edgeThicknessPx: Int = 4,
    ) {
        val w = bitmap.width
        val h = bitmap.height
        assertTrue("$label bitmap must be non-empty (${w}x$h)", w >= 16 && h >= 16)

        val topMatches = countMatchingPixelsInRect(
            bitmap = bitmap,
            left = w / 4,
            top = 0,
            right = (w * 3) / 4,
            bottom = edgeThicknessPx,
            expectedColor = expectedBorderColor,
        )
        val bottomMatches = countMatchingPixelsInRect(
            bitmap = bitmap,
            left = w / 4,
            top = h - edgeThicknessPx,
            right = (w * 3) / 4,
            bottom = h,
            expectedColor = expectedBorderColor,
        )
        val leftMatches = countMatchingPixelsInRect(
            bitmap = bitmap,
            left = 0,
            top = h / 4,
            right = edgeThicknessPx,
            bottom = (h * 3) / 4,
            expectedColor = expectedBorderColor,
        )
        val rightMatches = countMatchingPixelsInRect(
            bitmap = bitmap,
            left = w - edgeThicknessPx,
            top = h / 4,
            right = w,
            bottom = (h * 3) / 4,
            expectedColor = expectedBorderColor,
        )

        assertTrue("$label must render top border edge (matches=$topMatches)", topMatches > 0)
        assertTrue("$label must render bottom border edge (matches=$bottomMatches)", bottomMatches > 0)
        assertTrue("$label must render left border edge (matches=$leftMatches)", leftMatches > 0)
        assertTrue("$label must render right border edge (matches=$rightMatches)", rightMatches > 0)
    }

    private fun sampleParcel(): ParcelInfo = ParcelInfo(
        localId = 42,
        name = "Emerald Cove",
        description = "Waterfront parcel",
        areaSqm = 1024,
        ownerId = UUID.randomUUID(),
        maxPrims = 350,
        totalPrims = 12,
        musicUrl = "",
        mediaUrl = "",
        groupId = UUID(0L, 0L),
        salePrice = 12_500,
    )

    private fun verifyBuyLandOwnershipSelectorInSwissGrid(highContrast: Boolean) {
        val lightPalette = Palettes.ALL.first { it.light }
        var resolvedSegStyle: SegStyle? = null
        var primaryColor = Color.Unspecified
        var primaryContainerColor = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette,
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                resolvedSegStyle = LocalLinkpointLook.current.look.seg
                primaryColor = MaterialTheme.colorScheme.primary
                primaryContainerColor = MaterialTheme.colorScheme.primaryContainer
                BuyLandModal(
                    host = testHost(),
                    parcel = sampleParcel(),
                    onDismiss = {},
                    onStatus = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(SegStyle.TEXT, resolvedSegStyle)

        val myselfNode = composeRule.onNodeWithTag("buy_land_mode_myself")
        val groupNode = composeRule.onNodeWithTag("buy_land_mode_group")

        val _ = myselfNode
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        val _ = groupNode
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

        assertEquals(FontWeight.Bold, fontWeightOf(myselfNode))
        assertEquals(FontWeight.Medium, fontWeightOf(groupNode))

        val selectedBitmap = captureDialogNodeBitmap(myselfNode)
        // Verify active underline is drawn along the bottom strip of the selected tab.
        val underlinePixels = countMatchingPixelsInRect(
            bitmap = selectedBitmap,
            left = 4,
            top = (selectedBitmap.height - 5).coerceAtLeast(0),
            right = (selectedBitmap.width - 4).coerceAtLeast(5),
            bottom = selectedBitmap.height,
            expectedColor = primaryColor,
        )
        assertTrue(
            "Swiss Grid (highContrast=$highContrast) BuyLandModal selected tab must draw primary bottom underline (pixels=$underlinePixels)",
            underlinePixels > 0,
        )

        // Verify the top-left interior corner is NOT filled with primaryContainer box fill.
        val topCornerPixel = selectedBitmap.getPixel(4.coerceAtMost(selectedBitmap.width - 1), 4.coerceAtMost(selectedBitmap.height - 1))
        assertFalse(
            "Swiss Grid (highContrast=$highContrast) BuyLandModal tab must not render a filled primaryContainer box",
            colorMatches(topCornerPixel, primaryContainerColor, tolerance = 16),
        )

        val _ = groupNode.performClick()
        composeRule.waitForIdle()

        val _ = groupNode.assertIsSelected()
        val _ = myselfNode.assertIsNotSelected()
        assertEquals(FontWeight.Bold, fontWeightOf(groupNode))
        assertEquals(FontWeight.Medium, fontWeightOf(myselfNode))
        val _ = composeRule.onNodeWithTag("buy_land_no_eligible_groups").assertIsDisplayed()
    }

    @Test
    fun buyLandModalOwnershipSelectorUsesSwissHairlineTextTabsDefault() {
        verifyBuyLandOwnershipSelectorInSwissGrid(highContrast = false)
    }

    @Test
    fun buyLandModalOwnershipSelectorUsesSwissHairlineTextTabsHighContrast() {
        verifyBuyLandOwnershipSelectorInSwissGrid(highContrast = true)
    }

    private fun verifySleepTimerChipInSwissGrid(highContrast: Boolean) {
        val lightPalette = Palettes.ALL.first { it.light }
        var outlineVariantColor = Color.Unspecified
        var surfaceContainerHighColor = Color.Unspecified
        var activeTimer by mutableStateOf(SleepTimerState())
        var clickCount = 0
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = lightPalette,
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                outlineVariantColor = cs.outlineVariant
                surfaceContainerHighColor = cs.surfaceContainerHigh
                Column(
                    modifier = Modifier
                        .width(380.dp)
                        .background(cs.surface)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ParcelAudioBarContent(
                        audioState = ParcelAudioState(
                            activeMusicUrl = "https://stream.example.com/lofi",
                            music = StreamStatus.PLAYING,
                            musicMeta = StreamMeta(nowPlaying = "Night Drift", station = "Lo-Fi Radio"),
                        ),
                        audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                        compact = true,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                        sleepTimerState = activeTimer,
                        onOpenSleepTimer = { clickCount++ },
                    )
                    SleepTimerChip(
                        sleepTimerState = activeTimer,
                        onClick = { clickCount++ },
                        compactInactive = false,
                        modifier = Modifier.testTag("sound_music_sleep_timer_chip"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val compactChip = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
        val expandedChip = composeRule.onNodeWithTag("sound_music_sleep_timer_chip")

        val _ = compactChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertContentDescriptionContains("sleep timer", substring = true, ignoreCase = true)
        val _ = expandedChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertContentDescriptionContains("sleep timer", substring = true, ignoreCase = true)

        val compactBitmap = captureNodeBitmap(hostView, compactChip)
        assertFourSidedFrameRendered(
            label = "SleepTimerChip compactInactive=true (highContrast=$highContrast)",
            bitmap = compactBitmap,
            expectedBorderColor = outlineVariantColor,
        )
        val compactFillMatches = countMatchingPixelsInRect(
            bitmap = compactBitmap,
            left = 4,
            top = 4,
            right = compactBitmap.width - 4,
            bottom = compactBitmap.height - 4,
            expectedColor = surfaceContainerHighColor,
        )
        assertTrue(
            "Compact inactive SleepTimerChip must preserve surfaceContainerHigh fill in Swiss Grid (highContrast=$highContrast, matches=$compactFillMatches)",
            compactFillMatches > 0,
        )

        val expandedBitmap = captureNodeBitmap(hostView, expandedChip)
        assertFourSidedFrameRendered(
            label = "SleepTimerChip compactInactive=false (highContrast=$highContrast)",
            bitmap = expandedBitmap,
            expectedBorderColor = outlineVariantColor,
        )
        val expandedFillMatches = countMatchingPixelsInRect(
            bitmap = expandedBitmap,
            left = 4,
            top = 4,
            right = expandedBitmap.width - 4,
            bottom = expandedBitmap.height - 4,
            expectedColor = surfaceContainerHighColor,
        )
        assertTrue(
            "Expanded inactive SleepTimerChip must preserve surfaceContainerHigh fill in Swiss Grid (highContrast=$highContrast, matches=$expandedFillMatches)",
            expandedFillMatches > 0,
        )

        val _ = compactChip.performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickCount)

        // Transition to active countdown state and verify active content description.
        activeTimer = SleepTimerState(
            isActive = true,
            remainingMs = 15 * 60_000L,
            totalDurationMs = 15 * 60_000L,
            fadeDurationMs = 30_000L,
        )
        composeRule.waitForIdle()

        val _ = compactChip
            .assertIsDisplayed()
            .assertContentDescriptionContains("15:00", substring = true)
        val _ = expandedChip
            .assertIsDisplayed()
            .assertContentDescriptionContains("15:00", substring = true)
    }

    @Test
    fun sleepTimerChipPreservesFourSidedFrameAndInactiveFillInSwissGridDefault() {
        verifySleepTimerChipInSwissGrid(highContrast = false)
    }

    @Test
    fun sleepTimerChipPreservesFourSidedFrameAndInactiveFillInSwissGridHighContrast() {
        verifySleepTimerChipInSwissGrid(highContrast = true)
    }

    @Test
    fun sleepTimerChipPreservesCardStyleTonalBorderSuppression() {
        val tonalPack = LayoutPacks.ALL.first { it.look.card == CardStyle.TONAL }
        var tonalDefaultBorderPresent: Boolean? = null
        var tonalHighContrastBorderPresent: Boolean? = null

        composeRule.setContent {
            Column {
                LinkpointTheme(
                    palette = Palettes.ALL.first { it.light },
                    layout = tonalPack,
                    highContrastOverride = false,
                ) {
                    val look = LocalLinkpointLook.current
                    val border = resolveParcelAudioControlBorder(
                        look = look,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        borderWidth = 1.dp,
                    )
                    tonalDefaultBorderPresent = border != null
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first { it.light },
                    layout = tonalPack,
                    highContrastOverride = true,
                ) {
                    val look = LocalLinkpointLook.current
                    val border = resolveParcelAudioControlBorder(
                        look = look,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        borderWidth = 1.dp,
                    )
                    tonalHighContrastBorderPresent = border != null
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(false, tonalDefaultBorderPresent)
        assertEquals(true, tonalHighContrastBorderPresent)
    }

    private fun verifyAutoPilotFloatingChipInSwissGrid(highContrast: Boolean) {
        val lightPalette = Palettes.ALL.first { it.light }
        var primaryColor = Color.Unspecified
        var bannerContainerColor = Color.Unspecified
        var swissLook: ResolvedLook? = null
        var stopClicks = 0
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = lightPalette,
                layout = LayoutPacks.SWISS,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                primaryColor = cs.primary
                bannerContainerColor = cs.opaqueContainerColors(ContainerTone.SECONDARY).container
                swissLook = LocalLinkpointLook.current
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surface)
                        .padding(12.dp),
                ) {
                    AutoPilotFloatingChip(
                        autoPilot = AutoPilotState.WalkingTo(
                            label = "Welcome Hub",
                            targetX = 128f,
                            targetY = 128f,
                            targetZ = 25f,
                            distanceMeters = 18f,
                        ),
                        onStop = { stopClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val look = checkNotNull(swissLook)
        val explicitBorder = look.borderStroke(color = primaryColor)
        val ruleStyle = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            useDefaultBorder = true,
            border = explicitBorder,
            borderColor = null,
        )
        assertEquals(0.dp, ruleStyle.topRuleWidth)
        assertEquals(0.dp, ruleStyle.bottomRuleWidth)

        val bannerNode = composeRule.onNodeWithTag("autopilot_status_banner")
        val stopButtonNode = composeRule.onNodeWithTag("autopilot_stop_button")

        val _ = bannerNode.assertIsDisplayed()
        val _ = stopButtonNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val expectedBorderColor = look.resolveInteractiveBorderColor(
            color = (explicitBorder.brush as? SolidColor)?.value ?: primaryColor,
            containerColor = bannerContainerColor,
            clampOpaque = true,
        )
        val bannerBitmap = captureNodeBitmap(hostView, bannerNode)
        assertFourSidedFrameRendered(
            label = "AutoPilotFloatingChip (highContrast=$highContrast)",
            bitmap = bannerBitmap,
            expectedBorderColor = expectedBorderColor,
        )

        val _ = stopButtonNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, stopClicks)
    }

    @Test
    fun autoPilotFloatingChipPreservesFourSidedOverlayFrameInSwissGridDefault() {
        verifyAutoPilotFloatingChipInSwissGrid(highContrast = false)
    }

    @Test
    fun autoPilotFloatingChipPreservesFourSidedOverlayFrameInSwissGridHighContrast() {
        verifyAutoPilotFloatingChipInSwissGrid(highContrast = true)
    }
}
