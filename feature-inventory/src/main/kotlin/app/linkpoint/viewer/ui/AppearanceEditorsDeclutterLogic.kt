package app.linkpoint.viewer.ui

import kotlin.math.abs

/**
 * Primary and overflow action identifiers for an appearance editor header or inspector bar.
 */
data class AppearanceHeaderActions(
    val primary: List<String>,
    val overflow: List<String>,
)

/**
 * Shared progressive-disclosure and action-bar contract logic for Body Shape Studio,
 * Appearance Editor, Worn Outfits, and Outfit Detail Inspector.
 *
 * Mirrors `appearanceEditors` in `docs/declutter-contracts.v1.json` and
 * `docs/react/src/theme/declutterContracts.js` from `Kaleaon/linkpoint-design`.
 */
object AppearanceEditorsDeclutterLogic {

    const val SECTION_ACTIVE_CATEGORY = "activeCategory"
    const val SECTION_SECONDARY_CATEGORIES = "secondaryCategories"
    const val SECTION_HOVER_HEIGHT = "hoverHeight"
    const val SECTION_HOVER_HEIGHT_WHEN_ZERO = "hoverHeightWhenZero"
    const val SECTION_UTILITIES = "utilities"
    const val SECTION_WORN_BODY = "wornBody"
    const val SECTION_WORN_CLOTHING = "wornClothing"
    const val SECTION_WORN_ATTACHMENTS = "wornAttachments"
    const val SECTION_WEARABLE_TINT = "wearableTint"
    const val SECTION_TEXTURE_SLOTS = "textureSlots"
    const val SECTION_DETAIL_CONTENTS = "detailContents"

    const val WORN_GROUP_KEY_BODY = "body"
    const val WORN_GROUP_KEY_CLOTHING = "clothing"
    const val WORN_GROUP_KEY_ATTACHMENTS = "attachments"

    const val HOVER_HEIGHT_EXPANDED_BY_DEFAULT_WHEN_ZERO = false
    const val AUTO_EXPAND_ON_SEARCH_QUERY = true
    const val MANUAL_TOGGLE_OVERRIDES_SEARCH_AUTO_EXPAND = true
    const val SHOW_COUNT_BADGES = true
    const val SHOW_MODIFIED_BADGES = true

    private const val HOVER_HEIGHT_EPSILON_METERS = 0.004f

    val DEFAULT_EXPANDED_SECTIONS: List<String> = listOf(
        SECTION_ACTIVE_CATEGORY,
        SECTION_WORN_BODY,
        SECTION_WORN_CLOTHING,
    )

    val DEFAULT_COLLAPSED_SECTIONS: List<String> = listOf(
        SECTION_SECONDARY_CATEGORIES,
        SECTION_HOVER_HEIGHT_WHEN_ZERO,
        SECTION_UTILITIES,
        SECTION_WORN_ATTACHMENTS,
        SECTION_WEARABLE_TINT,
        SECTION_TEXTURE_SLOTS,
        SECTION_DETAIL_CONTENTS,
    )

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

    private val WORN_GROUP_KEY_TO_SECTION: Map<String, String> = mapOf(
        WORN_GROUP_KEY_BODY to SECTION_WORN_BODY,
        WORN_GROUP_KEY_CLOTHING to SECTION_WORN_CLOTHING,
        WORN_GROUP_KEY_ATTACHMENTS to SECTION_WORN_ATTACHMENTS,
    )

    /**
     * Resolves whether an Appearance Editor, Body Shape Studio, or Outfits accordion section
     * is expanded given active category, hover height, search query, and manual overrides.
     */
    fun isAppearanceSectionExpanded(
        sectionId: String,
        isActiveCategory: Boolean = false,
        hasMatchingSearchResults: Boolean = false,
        searchQuery: String = "",
        hoverHeightMeters: Float = 0f,
        manualOverrides: Map<String, Boolean> = emptyMap(),
    ): Boolean {
        if (MANUAL_TOGGLE_OVERRIDES_SEARCH_AUTO_EXPAND && sectionId in manualOverrides) {
            return manualOverrides.getValue(sectionId)
        }
        val hasQuery = searchQuery.trim().isNotEmpty()
        if (hasQuery && AUTO_EXPAND_ON_SEARCH_QUERY) {
            return hasMatchingSearchResults
        }
        if (sectionId == SECTION_HOVER_HEIGHT) {
            if (abs(hoverHeightMeters) > HOVER_HEIGHT_EPSILON_METERS) return true
            return HOVER_HEIGHT_EXPANDED_BY_DEFAULT_WHEN_ZERO
        }
        if (isActiveCategory) {
            return SECTION_ACTIVE_CATEGORY in DEFAULT_EXPANDED_SECTIONS
        }
        if (sectionId in DEFAULT_EXPANDED_SECTIONS) return true
        if (sectionId in DEFAULT_COLLAPSED_SECTIONS) return false
        return false
    }

    /**
     * Returns the default expanded state for Outfits WORN accordion groups (`"body"`,
     * `"clothing"`, `"attachments"`, or canonical section IDs).
     */
    fun isOutfitsWornGroupDefaultExpanded(groupKey: String): Boolean {
        val sectionId = WORN_GROUP_KEY_TO_SECTION[groupKey] ?: groupKey
        return isAppearanceSectionExpanded(sectionId = sectionId)
    }

    /**
     * Returns canonical primary vs overflow header action lists for Body Shape Studio.
     */
    fun bodyShapeHeaderActions(): AppearanceHeaderActions = AppearanceHeaderActions(
        primary = BODY_SHAPE_PRIMARY_HEADER_ACTIONS,
        overflow = BODY_SHAPE_OVERFLOW_ACTIONS,
    )

    /**
     * Returns canonical primary vs overflow action lists for Outfits Detail Inspector.
     */
    fun outfitsInspectorActions(): AppearanceHeaderActions = AppearanceHeaderActions(
        primary = OUTFITS_INSPECTOR_PRIMARY_ACTIONS,
        overflow = OUTFITS_INSPECTOR_OVERFLOW_ACTIONS,
    )
}
