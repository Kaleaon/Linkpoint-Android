package app.linkpoint.viewer.ui

/**
 * Visible-action counts for the collapsible secondary sections in [InventoryActionBottomSheet].
 */
data class InventoryActionSheetSectionCounts(
    val create: Int = 0,
    val organize: Int = 0,
    val shareAndLinks: Int = 0,
    val gridAndDualPane: Int = 0,
) {
    val nonEmptyAccordionCount: Int
        get() = listOf(create, organize, shareAndLinks, gridAndDualPane).count { it > 0 }
}

/**
 * Shared progressive-disclosure contract logic for [InventoryActionBottomSheet].
 *
 * Mirrors `inventoryActionSheet` in `app/src/test/resources/navigation/declutter-contracts.v1.json`.
 */
object InventoryActionSheetDeclutterLogic {

    const val SECTION_PRIMARY = "primary"
    const val SECTION_QUICK_ACTIONS = "quickActions"
    const val SECTION_DESTRUCTIVE = "destructive"
    const val SECTION_CREATE = "create"
    const val SECTION_ORGANIZE = "organize"
    const val SECTION_SHARE_AND_LINKS = "shareAndLinks"
    const val SECTION_GRID_AND_DUAL_PANE = "gridAndDualPane"

    const val QUICK_ACTION_PROPERTIES = "properties"
    const val QUICK_ACTION_RENAME = "rename"
    const val QUICK_ACTION_MOVE = "move"
    const val QUICK_ACTION_SHARE = "share"

    const val SHOW_COUNT_BADGES = true
    const val OMIT_EMPTY_SECTIONS = true
    const val SEPARATE_DESTRUCTIVE_ACTIONS = true

    val DEFAULT_EXPANDED_SECTIONS: List<String> = listOf(
        SECTION_PRIMARY,
        SECTION_QUICK_ACTIONS,
        SECTION_DESTRUCTIVE,
    )

    val DEFAULT_COLLAPSED_SECTIONS: List<String> = listOf(
        SECTION_CREATE,
        SECTION_ORGANIZE,
        SECTION_SHARE_AND_LINKS,
        SECTION_GRID_AND_DUAL_PANE,
    )

    val QUICK_ACTIONS: List<String> = listOf(
        QUICK_ACTION_PROPERTIES,
        QUICK_ACTION_RENAME,
        QUICK_ACTION_MOVE,
        QUICK_ACTION_SHARE,
    )

    /**
     * Returns whether [sectionId] should start expanded by default per `declutter-contracts.v1.json`.
     */
    fun isSectionDefaultExpanded(sectionId: String): Boolean {
        if (sectionId in DEFAULT_EXPANDED_SECTIONS) return true
        if (sectionId in DEFAULT_COLLAPSED_SECTIONS) return false
        return false
    }

    /**
     * Computes exact visible-action counts for each collapsible accordion in
     * [InventoryActionBottomSheet]. Any section with count `0` is omitted when
     * [OMIT_EMPTY_SECTIONS] is true.
     */
    fun computeSectionCounts(
        isFolderTarget: Boolean,
        isItemTarget: Boolean,
        canCreateSubfolder: Boolean,
        canCreateMaterial: Boolean,
        canViewProperties: Boolean,
        showCopyAssetUuid: Boolean = false,
        canManageTags: Boolean,
        canEditThumbnail: Boolean,
        canCopyItem: Boolean,
        canCopyToClipboard: Boolean,
        canPasteIntoFolder: Boolean,
        canPasteLinkIntoFolder: Boolean,
        canToggleProtection: Boolean,
        canRename: Boolean,
        canMove: Boolean,
        canUngroupFolder: Boolean,
        showShareRow: Boolean,
        canFindOriginal: Boolean,
        canFindAllLinks: Boolean,
        canReplaceLinks: Boolean,
        canCleanupBrokenLinks: Boolean,
        canCreateLink: Boolean,
        showCopyToSuitcase: Boolean,
        showMoveToSuitcase: Boolean,
        showCopyToMarketplace: Boolean,
        showMoveToMarketplace: Boolean,
        showMoveToOtherPane: Boolean,
        showCopyToOtherPane: Boolean,
        showLinkToOtherPane: Boolean,
    ): InventoryActionSheetSectionCounts {
        val createCount = if (isFolderTarget && canCreateSubfolder) {
            if (canCreateMaterial) 7 else 6
        } else {
            0
        }

        var organizeCount = 0
        if (canViewProperties && isItemTarget) organizeCount++
        if (showCopyAssetUuid) organizeCount++
        if (canManageTags) organizeCount++
        if (canEditThumbnail) organizeCount++
        if (canCopyItem && isItemTarget) organizeCount++
        if (canCopyToClipboard && isItemTarget) organizeCount++
        if (canPasteIntoFolder && isFolderTarget) organizeCount++
        if (canPasteLinkIntoFolder && isFolderTarget) organizeCount++
        if (canCreateSubfolder) organizeCount++
        if (canToggleProtection && isFolderTarget) organizeCount++
        if (canRename) organizeCount++
        if (canMove) organizeCount++
        if (canUngroupFolder && isFolderTarget) organizeCount++

        var shareAndLinksCount = 0
        if (showShareRow) shareAndLinksCount++
        if (canFindOriginal && isItemTarget) shareAndLinksCount++
        if (canFindAllLinks) shareAndLinksCount++
        if (canReplaceLinks && isItemTarget) shareAndLinksCount++
        if (canCleanupBrokenLinks) shareAndLinksCount++
        if (canCreateLink && isItemTarget) shareAndLinksCount++

        var gridAndDualPaneCount = 0
        if (showCopyToSuitcase) gridAndDualPaneCount++
        if (showMoveToSuitcase) gridAndDualPaneCount++
        if (showCopyToMarketplace) gridAndDualPaneCount++
        if (showMoveToMarketplace) gridAndDualPaneCount++
        if (showMoveToOtherPane) gridAndDualPaneCount++
        if (showCopyToOtherPane) gridAndDualPaneCount++
        if (showLinkToOtherPane) gridAndDualPaneCount++

        return InventoryActionSheetSectionCounts(
            create = createCount,
            organize = organizeCount,
            shareAndLinks = shareAndLinksCount,
            gridAndDualPane = gridAndDualPaneCount,
        )
    }
}
