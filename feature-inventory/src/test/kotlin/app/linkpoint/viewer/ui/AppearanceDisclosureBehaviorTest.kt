package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AppearanceDisclosureBehaviorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun hoverHeightCollapsedWhenZeroAndExpandedWhenNonZeroOrManuallyToggled() {
        assertFalse(AppearanceDisclosureLogic.isHoverHeightExpanded(0f))
        assertFalse(AppearanceDisclosureLogic.isHoverHeightExpanded(0.003f))
        assertTrue(AppearanceDisclosureLogic.isHoverHeightExpanded(0.05f))
        assertTrue(AppearanceDisclosureLogic.isHoverHeightExpanded(-0.08f))
        assertTrue(AppearanceDisclosureLogic.isHoverHeightExpanded(0f, manualOverride = true))
        assertFalse(AppearanceDisclosureLogic.isHoverHeightExpanded(0.25f, manualOverride = false))
    }

    @Test
    fun categorySectionAutoExpandsOnSearchAndRespectsManualToggleOverride() {
        // Default: active category expanded, inactive collapsed
        assertTrue(
            AppearanceDisclosureLogic.isCategorySectionExpanded(
                sectionId = "shape_body",
                isActiveCategory = true,
                searchQuery = "",
            ),
        )
        assertFalse(
            AppearanceDisclosureLogic.isCategorySectionExpanded(
                sectionId = "shape_head",
                isActiveCategory = false,
                searchQuery = "",
            ),
        )

        // Search auto-expands matching inactive categories
        assertTrue(
            AppearanceDisclosureLogic.isCategorySectionExpanded(
                sectionId = "shape_head",
                isActiveCategory = false,
                searchQuery = "jaw",
                hasMatchingResults = true,
            ),
        )

        // Manual collapse overrides search auto-expand
        val overrides = AppearanceDisclosureLogic.toggleManualOverride(
            currentOverrides = emptyMap(),
            sectionId = "shape_head",
            currentlyExpanded = true,
        )
        assertFalse(
            AppearanceDisclosureLogic.isCategorySectionExpanded(
                sectionId = "shape_head",
                isActiveCategory = false,
                searchQuery = "jaw",
                hasMatchingResults = true,
                manualOverrides = overrides,
            ),
        )
    }

    @Test
    fun secondarySectionsDefaultCollapsedAndToggleCleanly() {
        assertFalse(AppearanceDisclosureLogic.isSecondarySectionExpanded("utilities"))
        assertFalse(AppearanceDisclosureLogic.isSecondarySectionExpanded("wearableTint"))
        assertFalse(AppearanceDisclosureLogic.isSecondarySectionExpanded("textureSlots"))
        assertFalse(AppearanceDisclosureLogic.isSecondarySectionExpanded("detailContents"))

        val expandedOverrides = AppearanceDisclosureLogic.toggleManualOverride(
            currentOverrides = emptyMap(),
            sectionId = "textureSlots",
            currentlyExpanded = false,
        )
        assertTrue(AppearanceDisclosureLogic.isSecondarySectionExpanded("textureSlots", expandedOverrides))
    }

    @Test
    fun countModifiedSlidersCountsOnlyModifiedSpecs() {
        val sampleSpecs = VisualParams.slidersFor(WearableType.SHAPE).take(5)
        val modifiedIds = setOf(sampleSpecs[1].id, sampleSpecs[3].id)
        val count = AppearanceDisclosureLogic.countModifiedSliders(sampleSpecs) { it.id in modifiedIds }
        assertEquals(2, count)
    }
}
