package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose layout tests at `320dp` compact width and `2.0x` font scale
 * verifying [SoundStudioDspChipsRow] chip wrapping and [EstateObjectReturnCard] adaptive reflow
 * with IME focus preservation and minimum input width.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w600dp-h800dp-port")
class PhoneRowsAdaptive320dp2xComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.settings_estate_admin_debug_return_target_label
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertReadableWithinWidth(name: String, bounds: DpRect, maxWidth: Dp) {
        assertTrue("Expected $name width > 0.dp, actual=${bounds.width}", bounds.width > 0.dp)
        assertTrue("Expected $name height > 0.dp, actual=${bounds.height}", bounds.height > 0.dp)
        assertTrue("Expected $name left >= 0.dp, actual=${bounds.left} ($bounds)", bounds.left >= -1.dp)
        assertTrue("Expected $name right <= $maxWidth, actual=${bounds.right} ($bounds)", bounds.right <= maxWidth + 1.dp)
    }

    @Test
    fun soundStudioDspChipsRow_wrapsAndDisplaysAllChipLabelsAt320dpAnd2xFontScale() {
        var fadeIn by mutableStateOf(true)
        var fadeOut by mutableStateOf(true)
        var normalize by mutableStateOf(true)
        val containerWidth = 320.dp

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(containerWidth)
                            .padding(horizontal = 24.dp),
                    ) {
                        SoundStudioDspChipsRow(
                            fadeInEnabled = fadeIn,
                            fadeOutEnabled = fadeOut,
                            normalizeEnabled = normalize,
                            enabled = true,
                            onToggleFadeIn = { fadeIn = !fadeIn },
                            onToggleFadeOut = { fadeOut = !fadeOut },
                            onToggleNormalize = { normalize = !normalize },
                        )
                    }
                }
            }
        }

        val fadeInChip = composeRule.onNodeWithTag("mic_studio_fade_in_chip")
        val fadeOutChip = composeRule.onNodeWithTag("mic_studio_fade_out_chip")
        val normalizeChip = composeRule.onNodeWithTag("mic_studio_normalize_chip")

        val _ = fadeInChip.assertIsDisplayed()
        val _ = fadeOutChip.assertIsDisplayed()
        val _ = normalizeChip.assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Fade In").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Fade Out").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Normalize").assertIsDisplayed()

        val fadeInBounds = fadeInChip.getUnclippedBoundsInRoot()
        val fadeOutBounds = fadeOutChip.getUnclippedBoundsInRoot()
        val normalizeBounds = normalizeChip.getUnclippedBoundsInRoot()

        assertReadableWithinWidth("mic_studio_fade_in_chip", fadeInBounds, containerWidth)
        assertReadableWithinWidth("mic_studio_fade_out_chip", fadeOutBounds, containerWidth)
        assertReadableWithinWidth("mic_studio_normalize_chip", normalizeBounds, containerWidth)

        assertTrue(
            "Expected DSP chips to wrap onto a second line at 320dp/2.0x instead of squeezing into one row",
            normalizeBounds.top >= fadeInBounds.bottom - 1.dp || fadeOutBounds.top >= fadeInBounds.bottom - 1.dp,
        )
        assertFalse("Fade in and Fade out chips must not overlap", rectsOverlap(fadeInBounds, fadeOutBounds))
        assertFalse("Fade out and Normalize chips must not overlap", rectsOverlap(fadeOutBounds, normalizeBounds))

        val _ = normalizeChip.performClick()
        assertFalse("Expected clicking Normalize chip to invoke toggle callback", normalize)
    }

    @Test
    fun estateObjectReturnCard_stacksAndPreservesFocusAndInputWidthAcrossCompactReflow() {
        var containerWidth by mutableStateOf(480.dp)
        var fontScale by mutableFloatStateOf(1.0f)
        var targetInput by mutableStateOf("Governor Linden")
        var chooseClicks = 0
        val worldInput = WorldInputController()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .width(containerWidth)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        EstateObjectReturnCard(
                            targetInput = targetInput,
                            scriptedOnly = false,
                            othersLandOnly = false,
                            allEstateRegions = false,
                            canEdit = true,
                            hasResolvedTarget = true,
                            worldInput = worldInput,
                            onTargetInputChange = { targetInput = it },
                            onChooseResident = { chooseClicks += 1 },
                            onScriptedOnlyChange = {},
                            onOthersLandOnlyChange = {},
                            onAllEstateRegionsChange = {},
                            onReturnClick = {},
                        )
                    }
                }
            }
        }

        // Expand accordion if collapsed by default.
        if (composeRule.onAllNodes(hasTestTag("estate_debug_return_target_input")).fetchSemanticsNodes().isEmpty()) {
            val _ = composeRule.onNodeWithTag("estate_object_return_accordion").performClick()
            composeRule.waitForIdle()
        }

        val inputNode = composeRule.onNodeWithTag("estate_debug_return_target_input")
        val chooseNode = composeRule.onNodeWithTag("estate_debug_return_choose_btn")

        val _ = inputNode.assertIsDisplayed().requestFocus()
        composeRule.waitForIdle()
        val _ = inputNode.assertIsFocused()

        val wideInputBounds = inputNode.getUnclippedBoundsInRoot()
        val wideChooseBounds = chooseNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected wide input (${wideInputBounds.width}) to maintain >= 160.dp width",
            wideInputBounds.width >= 160.dp,
        )
        assertTrue(
            "Expected Choose button (${wideChooseBounds.left}) beside input (${wideInputBounds.right}) on wide viewport",
            wideChooseBounds.left >= wideInputBounds.right - 1.dp,
        )

        // Transition to compact 320.dp and 2.0x font scale while preserving focus.
        containerWidth = 320.dp
        fontScale = 2.0f
        composeRule.waitForIdle()

        val _ = inputNode.assertIsDisplayed().assertIsFocused()
        val _ = chooseNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val compactInputBounds = inputNode.getUnclippedBoundsInRoot()
        val compactChooseBounds = chooseNode.getUnclippedBoundsInRoot()
        assertReadableWithinWidth("estate_debug_return_target_input", compactInputBounds, 320.dp)
        assertReadableWithinWidth("estate_debug_return_choose_btn", compactChooseBounds, 320.dp)
        assertTrue(
            "Expected compact input (${compactInputBounds.width}) to keep >= 160.dp width",
            compactInputBounds.width >= 160.dp,
        )
        assertTrue(
            "Expected Choose button (${compactChooseBounds.top}) to stack below input (${compactInputBounds.bottom})",
            compactChooseBounds.top >= compactInputBounds.bottom - 1.dp,
        )
        assertFalse("Input and Choose button must not overlap", rectsOverlap(compactInputBounds, compactChooseBounds))

        val _ = chooseNode.performClick()
        assertTrue("Expected Choose button callback to fire", chooseClicks == 1)
    }
}
