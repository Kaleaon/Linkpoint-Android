package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsMultilineTextFieldShapeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun resolveLook(pack: app.linkpoint.viewer.theme.LayoutPack = LayoutPacks.LCARS) = run {
        val palette = Palettes.byKey("lcars_tng")
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        LookResolver.resolve(pack, scheme, extra)
    }

    @Test
    fun resolveThemedTextFieldShapeRoutesMultilineToBoundedLcarsShapeAndKeepsSingleLinePill() {
        val lcarsLook = resolveLook(LayoutPacks.LCARS)
        assertEquals(lcarsLook.lcars.inputShape, lcarsLook.inputShape)
        assertEquals(LcarsChromeTokens.Default.multilineInputShape, lcarsLook.multilineInputShape)
        assertNotEquals(lcarsLook.inputShape, lcarsLook.multilineInputShape)

        // Single-line configurations preserve the 999dp pill cap.
        assertEquals(
            lcarsLook.inputShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = true,
                minLines = 1,
                maxLines = 1,
            ),
        )
        assertEquals(
            lcarsLook.inputShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = false,
                minLines = 1,
                maxLines = 1,
            ),
        )

        // Multi-line configurations route to multilineInputShape.
        assertEquals(
            lcarsLook.multilineInputShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = false,
                minLines = 8,
                maxLines = 14,
            ),
        )
        assertEquals(
            lcarsLook.multilineInputShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = false,
                minLines = 6,
                maxLines = 12,
            ),
        )
        assertEquals(
            lcarsLook.multilineInputShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = false,
                minLines = 1,
                maxLines = Int.MAX_VALUE,
            ),
        )

        // Explicit caller shape overrides (e.g. ChatComposer) always win.
        assertEquals(
            lcarsLook.inputShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = lcarsLook.inputShape,
                singleLine = false,
                minLines = 1,
                maxLines = 4,
            ),
        )
        assertEquals(
            RectangleShape,
            resolveThemedTextFieldShape(
                look = lcarsLook,
                explicitShape = RectangleShape,
                singleLine = false,
                minLines = 6,
                maxLines = 12,
            ),
        )
    }

    @Test
    fun resolveLinkpointInlineTextFieldShapeRoutesMultilineToBoundedLcarsShape() {
        val lcarsLook = resolveLook(LayoutPacks.LCARS)
        assertEquals(
            lcarsLook.inputShape,
            resolveLinkpointInlineTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = true,
            ),
        )
        assertEquals(
            lcarsLook.multilineInputShape,
            resolveLinkpointInlineTextFieldShape(
                look = lcarsLook,
                explicitShape = null,
                singleLine = false,
            ),
        )
        val customShape = RoundedCornerShape(4.dp)
        assertEquals(
            customShape,
            resolveLinkpointInlineTextFieldShape(
                look = lcarsLook,
                explicitShape = customShape,
                singleLine = false,
            ),
        )
    }

    @Test
    fun resolveTranscriptSearchInputEndPaddingAppliesLcarsClearanceOnlyWhenEmptyUnderCapStyle() {
        val lcarsLook = resolveLook(LayoutPacks.LCARS)
        val emptyPadding = resolveTranscriptSearchInputEndPadding(look = lcarsLook, isQueryEmpty = true)
        assertEquals(lcarsLook.lcars.pillInputEndClearance, emptyPadding)
        assertTrue("LCARS empty search end padding must be >= 12.dp", emptyPadding >= 12.dp)
        assertEquals(2.dp, resolveTranscriptSearchInputEndPadding(look = lcarsLook, isQueryEmpty = false))

        for (pack in LayoutPacks.ALL.filter { it.look.card != CardStyle.CAP }) {
            val look = resolveLook(pack)
            assertEquals(
                "${pack.key} empty search end padding must remain 2.dp",
                2.dp,
                resolveTranscriptSearchInputEndPadding(look = look, isQueryEmpty = true),
            )
            assertEquals(
                "${pack.key} non-empty search end padding must remain 2.dp",
                2.dp,
                resolveTranscriptSearchInputEndPadding(look = look, isQueryEmpty = false),
            )
        }
    }

    @Test
    fun lcarsMultilineThemedTextFieldsKeepBoundedTrailingCornersWhileSingleLineKeepsPillCap() {
        val lcarsPalette = Palettes.byKey("lcars_tng")
        var fontScale by mutableStateOf(1.0f)
        val backdropColor = Color(0xFF1A2433)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(palette = lcarsPalette, layout = LayoutPacks.LCARS) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(backdropColor)
                            .padding(8.dp),
                    ) {
                        ThemedTextField(
                            value = "Single-line input",
                            onValueChange = {},
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lcars_single_line_field"),
                        )
                        ThemedTextField(
                            value = "default {\n    state_entry() {\n        llSay(0, \"LCARS script editor\");\n    }\n}",
                            onValueChange = {},
                            minLines = 8,
                            maxLines = 14,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lcars_multiline_script_field"),
                        )
                        ThemedTextField(
                            value = TextFieldValue("LCARS notecard line 1\nline 2\nline 3"),
                            onValueChange = {},
                            minLines = 6,
                            maxLines = 12,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lcars_multiline_notecard_field"),
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 2.0f)) {
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()

            val bgArgb = backdropColor.toArgbInt()

            // Single-line field retains the 999dp pill cap: top-right corner at (w - 9, 2) is clipped to background.
            val singleLineBitmap = captureNodeBitmap(rootView, "lcars_single_line_field")
            assertTrue("Single-line field must be wide enough", singleLineBitmap.width >= 64)
            val singleEndPixels = (0..2).map { y -> singleLineBitmap.getPixel(singleLineBitmap.width - 1 - 8, y) }
            val singleLineEndClipped = singleEndPixels.all { it == bgArgb }
            assertTrue(
                "LCARS single-line ThemedTextField at ${scale}x must retain 999dp trailing pill cap " +
                    "(size=${singleLineBitmap.width}x${singleLineBitmap.height}, bg=${Integer.toHexString(bgArgb)}, " +
                    "pixels=${singleEndPixels.map { Integer.toHexString(it) }})",
                singleLineEndClipped,
            )

            // Multi-line String (8..14 lines) and TextFieldValue (6..12 lines) fields use bounded 12dp trailing corners:
            // at y = 14px (below the 12dp topEnd arc), the right edge at x = w - 2 must be inside the field surface/border,
            // proving right-edge chord inset never intrudes into the 16dp Material 3 text padding.
            for (tag in listOf("lcars_multiline_script_field", "lcars_multiline_notecard_field")) {
                val multiBitmap = captureNodeBitmap(rootView, tag)
                assertTrue("$tag must be tall enough for multi-line layout", multiBitmap.height >= 120)
                val insideBelow12dpArc = multiBitmap.getPixel(multiBitmap.width - 1 - 14, 2) != bgArgb
                val rightEdgeAtY14 = (multiBitmap.width - 3 until multiBitmap.width).any { x ->
                    multiBitmap.getPixel(x, 14) != bgArgb
                }
                assertTrue(
                    "$tag at ${scale}x must NOT clip top edge at x=w-15 (bounded 12dp trailing corner)",
                    insideBelow12dpArc,
                )
                assertTrue(
                    "$tag at ${scale}x must reach the right border by y=14px (<=12dp corner radius, clear of 16dp text padding)",
                    rightEdgeAtY14,
                )
            }
        }
    }

    @Test
    fun lcarsLinkpointInlineTextFieldUsesBoundedTrailingCornersWhenMultilineAndPillWhenSingleLine() {
        val lcarsPalette = Palettes.byKey("lcars_tng")
        val backdropColor = Color(0xFF1A2433)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(palette = lcarsPalette, layout = LayoutPacks.LCARS) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(backdropColor)
                            .padding(8.dp),
                    ) {
                        LinkpointInlineTextField(
                            value = "Single-line inline",
                            onValueChange = {},
                            fieldLabel = "Single line",
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lcars_inline_single"),
                        )
                        LinkpointInlineTextField(
                            value = "Line 1\nLine 2\nLine 3\nLine 4",
                            onValueChange = {},
                            fieldLabel = "Multi line",
                            singleLine = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lcars_inline_multi"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bgArgb = backdropColor.toArgbInt()

        val singleBitmap = captureNodeBitmap(rootView, "lcars_inline_single")
        val singleEndPixels = (0..2).map { y -> singleBitmap.getPixel(singleBitmap.width - 1 - 8, y) }
        val singleEndClipped = singleEndPixels.all { it == bgArgb }
        assertTrue(
            "LCARS single-line LinkpointInlineTextField must retain 999dp pill cap " +
                "(size=${singleBitmap.width}x${singleBitmap.height}, bg=${Integer.toHexString(bgArgb)}, " +
                "pixels=${singleEndPixels.map { Integer.toHexString(it) }})",
            singleEndClipped,
        )

        val multiBitmap = captureNodeBitmap(rootView, "lcars_inline_multi")
        val multiNotClippedAt14 = multiBitmap.getPixel(multiBitmap.width - 1 - 14, 2) != bgArgb
        assertTrue(
            "LCARS multi-line LinkpointInlineTextField must use bounded 12dp trailing corners",
            multiNotClippedAt14,
        )
    }

    @Test
    fun resolveThemedDropdownSelectorShapeRoutesLabeledToMultilineAndKeepsUnlabeledPill() {
        val lcarsLook = resolveLook(LayoutPacks.LCARS)
        assertEquals(
            lcarsLook.multilineInputShape,
            resolveThemedDropdownSelectorShape(
                look = lcarsLook,
                showLabel = true,
                label = "Category",
            ),
        )
        assertEquals(
            lcarsLook.inputShape,
            resolveThemedDropdownSelectorShape(
                look = lcarsLook,
                showLabel = false,
                label = "Category",
            ),
        )
        assertEquals(
            lcarsLook.inputShape,
            resolveThemedDropdownSelectorShape(
                look = lcarsLook,
                showLabel = true,
                label = "   ",
            ),
        )
        assertEquals(
            lcarsLook.inputShape,
            resolveThemedDropdownSelectorShape(
                look = lcarsLook,
                showLabel = true,
                label = "",
            ),
        )

        for (pack in LayoutPacks.ALL.filter { it.look.card != CardStyle.CAP }) {
            val look = resolveLook(pack)
            assertEquals(
                "${pack.key} labeled dropdown shape must stay inputShape",
                look.inputShape,
                resolveThemedDropdownSelectorShape(look = look, showLabel = true, label = "Category"),
            )
            assertEquals(
                "${pack.key} unlabeled dropdown shape must stay inputShape",
                look.inputShape,
                resolveThemedDropdownSelectorShape(look = look, showLabel = false, label = "Category"),
            )
        }
    }

    @Test
    fun lcarsDateTimePickerTriggerCardAndLabeledDropdownKeepBoundedTrailingCorners() {
        val lcarsPalette = Palettes.byKey("lcars_tng")
        val backdropColor = Color(0xFF1A2433)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(palette = lcarsPalette, layout = LayoutPacks.LCARS) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(backdropColor)
                            .padding(8.dp),
                    ) {
                        ThemedDateTimePickerRow(
                            dateTime = LocalDateTime.of(2026, 11, 5, 19, 30),
                            onDateTimeChange = {},
                            dateTestTag = "lcars_date_trigger",
                            timeTestTag = "lcars_time_trigger",
                        )
                        ThemedDropdownSelector(
                            label = "Parcel Category",
                            selectedValue = "Residential & Waterfront Estates",
                            expanded = false,
                            onExpandedChange = {},
                            showLabel = true,
                            modifier = Modifier.testTag("lcars_dropdown_labeled"),
                        ) {}
                        ThemedDropdownSelector(
                            label = "Parcel Category",
                            selectedValue = "Residential",
                            expanded = false,
                            onExpandedChange = {},
                            showLabel = false,
                            modifier = Modifier.testTag("lcars_dropdown_unlabeled"),
                        ) {}
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bgArgb = backdropColor.toArgbInt()

        for (tag in listOf("lcars_date_trigger", "lcars_time_trigger", "lcars_dropdown_labeled")) {
            val bitmap = captureNodeBitmap(rootView, tag)
            assertTrue("$tag must be wide enough", bitmap.width >= 48)
            assertTrue("$tag must be tall enough", bitmap.height >= 48)
            val insideBelow12dpArc = bitmap.getPixel(bitmap.width - 1 - 14, 2) != bgArgb
            val rightEdgeAtY14 = (bitmap.width - 3 until bitmap.width).any { x ->
                bitmap.getPixel(x, 14) != bgArgb
            }
            assertTrue(
                "$tag must NOT clip top edge at x=w-15 (bounded 12dp trailing corner)",
                insideBelow12dpArc,
            )
            assertTrue(
                "$tag must reach the right border by y=14px (bounded 12dp trailing corner)",
                rightEdgeAtY14,
            )
        }

        val unlabeledBitmap = captureNodeBitmap(rootView, "lcars_dropdown_unlabeled")
        val unlabeledEndPixels = (0..2).map { y -> unlabeledBitmap.getPixel(unlabeledBitmap.width - 1 - 8, y) }
        val unlabeledEndClipped = unlabeledEndPixels.all { it == bgArgb }
        assertTrue(
            "LCARS unlabeled ThemedDropdownSelector must retain 999dp trailing pill cap " +
                "(size=${unlabeledBitmap.width}x${unlabeledBitmap.height}, bg=${Integer.toHexString(bgArgb)}, " +
                "pixels=${unlabeledEndPixels.map { Integer.toHexString(it) }})",
            unlabeledEndClipped,
        )
    }

    private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
        (alpha * 255f).roundToInt(),
        (red * 255f).roundToInt(),
        (green * 255f).roundToInt(),
        (blue * 255f).roundToInt(),
    )

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val right = bounds.right.roundToInt().coerceIn(left + 1, fullBitmap.width)
        val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, fullBitmap.height)
        return Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
    }
}
