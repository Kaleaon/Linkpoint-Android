package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.ShapeSliderSpec
import kotlin.math.abs

/**
 * Pure disclosure and header-overflow policy for Appearance Editors and Outfits Detail Inspector.
 * Mirrors the canonical `appearanceEditors` block in `declutter-contracts.v1.json`.
 */
object AppearanceDisclosureLogic {

    const val HOVER_HEIGHT_ZERO_EPSILON: Float = 0.004f

    val DEFAULT_EXPANDED_SECTIONS: List<String> = listOf(
        "activeCategory",
        "wornBody",
        "wornClothing",
    )

    val DEFAULT_COLLAPSED_SECTIONS: List<String> = listOf(
        "secondaryCategories",
        "hoverHeightWhenZero",
        "utilities",
        "wornAttachments",
        "wearableTint",
        "textureSlots",
        "detailContents",
    )

    const val HOVER_HEIGHT_EXPANDED_BY_DEFAULT_WHEN_ZERO: Boolean = false
    const val AUTO_EXPAND_ON_SEARCH_QUERY: Boolean = true
    const val MANUAL_TOGGLE_OVERRIDES_SEARCH_AUTO_EXPAND: Boolean = true
    const val SHOW_COUNT_BADGES: Boolean = true
    const val SHOW_MODIFIED_BADGES: Boolean = true

    val BODY_SHAPE_PRIMARY_HEADER_ACTIONS: List<String> = listOf(
        "undo",
        "redo",
        "compare",
        "syncToGrid",
        "revert",
        "overflowMenu",
    )

    val BODY_SHAPE_OVERFLOW_ACTIONS: List<String> = listOf(
        "poseStand",
        "resetNeutral",
        "saveAsNew",
        "exportXml",
        "importXml",
    )

    val OUTFITS_INSPECTOR_PRIMARY_ACTIONS: List<String> = listOf(
        "primaryAction",
        "overflowMenu",
    )

    val OUTFITS_INSPECTOR_OVERFLOW_ACTIONS: List<String> = listOf(
        "addToLook",
        "pin",
        "remove",
        "findOriginal",
        "takeOff",
        "detach",
        "rebake",
    )

    /**
     * Resolves whether a slider category accordion is expanded.
     * Priority: manual toggle override > search auto-expand > active category default.
     */
    fun isCategorySectionExpanded(
        sectionId: String,
        isActiveCategory: Boolean,
        searchQuery: String,
        hasMatchingResults: Boolean = true,
        manualOverrides: Map<String, Boolean> = emptyMap(),
    ): Boolean {
        if (MANUAL_TOGGLE_OVERRIDES_SEARCH_AUTO_EXPAND && sectionId in manualOverrides) {
            return manualOverrides.getValue(sectionId)
        }
        val hasQuery = searchQuery.trim().isNotEmpty()
        if (hasQuery && AUTO_EXPAND_ON_SEARCH_QUERY) {
            return hasMatchingResults
        }
        return if (isActiveCategory) {
            "activeCategory" in DEFAULT_EXPANDED_SECTIONS
        } else {
            false
        }
    }

    /**
     * Resolves whether the Hover Height accordion should be expanded.
     * Collapsed by default when hover height is zero; auto-expanded when non-zero unless manually toggled.
     */
    fun isHoverHeightExpanded(
        hoverHeightMeters: Float,
        manualOverride: Boolean? = null,
    ): Boolean {
        if (manualOverride != null) return manualOverride
        return if (abs(hoverHeightMeters) > HOVER_HEIGHT_ZERO_EPSILON) {
            true
        } else {
            HOVER_HEIGHT_EXPANDED_BY_DEFAULT_WHEN_ZERO
        }
    }

    /**
     * Resolves whether a secondary section (utilities, wearable tint, texture slots, detail contents)
     * is expanded. Collapsed by default unless explicitly expanded or overridden.
     */
    fun isSecondarySectionExpanded(
        sectionId: String,
        manualOverrides: Map<String, Boolean> = emptyMap(),
        defaultExpanded: Boolean = sectionId in DEFAULT_EXPANDED_SECTIONS,
    ): Boolean = manualOverrides[sectionId] ?: defaultExpanded

    /**
     * Records a manual accordion toggle so it overrides default and search auto-expand state.
     */
    fun toggleManualOverride(
        currentOverrides: Map<String, Boolean>,
        sectionId: String,
        currentlyExpanded: Boolean,
    ): Map<String, Boolean> = currentOverrides + (sectionId to !currentlyExpanded)

    /**
     * Counts sliders within [sliders] that have been modified from baseline.
     */
    fun countModifiedSliders(
        sliders: List<ShapeSliderSpec>,
        isModified: (ShapeSliderSpec) -> Boolean,
    ): Int = sliders.count(isModified)
}
