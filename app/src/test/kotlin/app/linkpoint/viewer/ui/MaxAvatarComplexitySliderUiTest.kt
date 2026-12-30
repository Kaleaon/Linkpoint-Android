package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class MaxAvatarComplexitySliderUiTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun sliderMappingRoundTripsNumericAndUnlimitedStops() {
        assertEquals(
            MAX_AVATAR_COMPLEXITY_SLIDER_MAX,
            maxAvatarComplexityToSliderValue(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED),
            0f,
        )
        assertEquals(15_000f, maxAvatarComplexityToSliderValue(15_000), 0f)
        assertEquals(20_000f, maxAvatarComplexityToSliderValue(20_000), 0f)
        assertEquals(120_000f, maxAvatarComplexityToSliderValue(120_000), 0f)
        assertEquals(350_000f, maxAvatarComplexityToSliderValue(350_000), 0f)

        // Out-of-range persisted values clamp through RenderSettingBounds.
        assertEquals(MAX_AVATAR_COMPLEXITY_SLIDER_MAX, maxAvatarComplexityToSliderValue(-1), 0f)
        assertEquals(MAX_AVATAR_COMPLEXITY_SLIDER_MAX, maxAvatarComplexityToSliderValue(-50_000), 0f)
        assertEquals(15_000f, maxAvatarComplexityToSliderValue(1), 0f)
        assertEquals(15_000f, maxAvatarComplexityToSliderValue(14_999), 0f)
        assertEquals(350_000f, maxAvatarComplexityToSliderValue(500_000), 0f)

        // Reverse mapping: slider stops back to persisted ARC values.
        assertEquals(
            RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED,
            sliderValueToMaxAvatarComplexity(MAX_AVATAR_COMPLEXITY_SLIDER_MAX),
        )
        assertEquals(
            RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED,
            sliderValueToMaxAvatarComplexity(352_500f),
        )
        assertEquals(
            RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED,
            sliderValueToMaxAvatarComplexity(500_000f),
        )
        assertEquals(
            RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED,
            sliderValueToMaxAvatarComplexity(Float.POSITIVE_INFINITY),
        )
        assertEquals(350_000, sliderValueToMaxAvatarComplexity(352_499f))
        assertEquals(350_000, sliderValueToMaxAvatarComplexity(350_000f))
        assertEquals(120_000, sliderValueToMaxAvatarComplexity(120_000f))
        assertEquals(15_000, sliderValueToMaxAvatarComplexity(15_000f))
        assertEquals(15_000, sliderValueToMaxAvatarComplexity(14_999f))
        assertEquals(15_000, sliderValueToMaxAvatarComplexity(0f))
        assertEquals(15_000, sliderValueToMaxAvatarComplexity(-5_000f))
        assertEquals(15_000, sliderValueToMaxAvatarComplexity(Float.NEGATIVE_INFINITY))
        assertEquals(15_000, sliderValueToMaxAvatarComplexity(Float.NaN))
    }

    @Test
    fun complexityFormattersDisplayUnlimitedForZeroAndNumericForPositiveCaps() {
        assertEquals("Unlimited", formatMaxAvatarComplexityLabel(0, "Unlimited"))
        assertEquals("Unlimited", formatMaxAvatarComplexityLabel(-10, "Unlimited"))
        assertEquals("15000 ARC", formatMaxAvatarComplexityLabel(15_000, "Unlimited"))
        assertEquals("15000 ARC", formatMaxAvatarComplexityLabel(1_000, "Unlimited"))
        assertEquals("350000 ARC", formatMaxAvatarComplexityLabel(350_000, "Unlimited"))
        assertEquals("350000 ARC", formatMaxAvatarComplexityLabel(500_000, "Unlimited"))

        assertEquals("Unlimited", formatMaxAvatarComplexityCompactLabel(0, "Unlimited", Locale.US))
        assertEquals("Unlimited", formatMaxAvatarComplexityCompactLabel(-1, "Unlimited", Locale.US))
        assertEquals("15k ARC", formatMaxAvatarComplexityCompactLabel(15_000, "Unlimited", Locale.US))
        assertEquals("200k ARC", formatMaxAvatarComplexityCompactLabel(200_000, "Unlimited", Locale.US))
        assertEquals("350k ARC", formatMaxAvatarComplexityCompactLabel(350_000, "Unlimited", Locale.US))
    }

    @Test
    fun quickPrefsCatalogMaxAvatarComplexityUsesSharedBoundsAndFormatsDefaultAndCustomRanges() {
        val entry = QuickPrefsCatalog.findByPrefKey("max_avatar_complexity")
        assertNotNull(entry)
        val spec = entry!!.control as QuickPrefsControlSpec.Slider
        assertEquals(MAX_AVATAR_COMPLEXITY_SLIDER_MIN, spec.defaultMin, 0f)
        assertEquals(MAX_AVATAR_COMPLEXITY_SLIDER_MAX, spec.defaultMax, 0f)
        assertEquals(MAX_AVATAR_COMPLEXITY_SLIDER_STEP, spec.defaultStep, 0f)

        assertEquals("Unlimited", spec.valueFormatter(MAX_AVATAR_COMPLEXITY_SLIDER_MAX, Locale.US))
        assertEquals("15k ARC", spec.valueFormatter(15_000f, Locale.US))
        assertEquals("350k ARC", spec.valueFormatter(350_000f, Locale.US))

        assertEquals(
            "15k ARC–Unlimited",
            spec.rangeFormatter(spec.defaultMin, spec.defaultMax, Locale.US),
        )

        val narrowedBounds = QuickPrefsPinnedControl(
            id = "max_avatar_complexity",
            prefKey = "max_avatar_complexity",
            customMin = 25_000f,
            customMax = 250_000f,
        ).resolveSliderBounds(
            defaultMin = spec.defaultMin,
            defaultMax = spec.defaultMax,
            defaultStep = spec.defaultStep,
        )
        assertEquals(25_000f, narrowedBounds.min, 0f)
        assertEquals(250_000f, narrowedBounds.max, 0f)
        assertEquals(
            "25k–250k ARC",
            spec.rangeFormatter(narrowedBounds.min, narrowedBounds.max, Locale.US),
        )
        assertEquals(
            "15k–350k ARC",
            spec.rangeFormatter(15_000f, 350_000f, Locale.US),
        )
        assertTrue(narrowedBounds.max < MAX_AVATAR_COMPLEXITY_SLIDER_MAX)
    }
}
