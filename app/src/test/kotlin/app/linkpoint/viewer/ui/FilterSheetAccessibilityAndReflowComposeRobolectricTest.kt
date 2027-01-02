package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilterSheetAccessibilityAndReflowComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedSingleSelectChipGroupExposesSelectableGroupAndRadioRoleAcrossChipAndHairlinePacks() {
        val options = listOf("Alpha", "Beta", "Gamma")
        composeRule.setContent {
            var materialSelected by remember { mutableStateOf("Alpha") }
            var metroSelected by remember { mutableStateOf("Beta") }
            Column {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    ThemedSingleSelectChipGroup(
                        options = options,
                        isSelected = { it == materialSelected },
                        onSelect = { materialSelected = it },
                        optionLabel = { Text(it) },
                        optionModifier = { Modifier.testTag("m3_radio_$it") },
                        modifier = Modifier.testTag("m3_radio_group"),
                    )
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.METRO,
                ) {
                    ThemedSingleSelectChipGroup(
                        options = options,
                        isSelected = { it == metroSelected },
                        onSelect = { metroSelected = it },
                        optionLabel = { Text(it) },
                        optionModifier = { Modifier.testTag("metro_radio_$it") },
                        modifier = Modifier.testTag("metro_radio_group"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        for (prefix in listOf("m3_radio", "metro_radio")) {
            val groupNode = composeRule.onNodeWithTag("${prefix}_group").fetchSemanticsNode()
            assertTrue(
                "$prefix group must expose SelectableGroup semantics",
                SemanticsProperties.SelectableGroup in groupNode.config,
            )
            for (option in options) {
                val chipNode = composeRule.onNodeWithTag("${prefix}_$option").fetchSemanticsNode()
                assertEquals(
                    "$prefix chip $option must expose Role.RadioButton",
                    Role.RadioButton,
                    chipNode.config.getOrNull(SemanticsProperties.Role),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("m3_radio_Alpha").assertIsSelected()
        val _ = composeRule.onNodeWithTag("m3_radio_Gamma").assertIsNotSelected().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("m3_radio_Gamma").assertIsSelected()
        val _ = composeRule.onNodeWithTag("m3_radio_Alpha").assertIsNotSelected()

        val _ = composeRule.onNodeWithTag("metro_radio_Beta").assertIsSelected()
        val _ = composeRule.onNodeWithTag("metro_radio_Alpha").assertIsNotSelected().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("metro_radio_Alpha").assertIsSelected()
        val _ = composeRule.onNodeWithTag("metro_radio_Beta").assertIsNotSelected()
    }

    @Test
    fun areaSearchFilterSheetExposesHeadingsRadioGroupsDistinctLabelsAndPoliteConflictStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedRange by mutableStateOf(AreaSearchRange.REGION)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AreaSearchFilterSheet(
                    host = app.host,
                    initialDraft = AreaSearchFilterDraft(),
                    includeObjects = true,
                    includeAvatars = true,
                    onlyHoverText = false,
                    onlyLights = false,
                    freezeOrder = false,
                    selectedRange = selectedRange,
                    onToggleIncludeObjects = {},
                    onToggleIncludeAvatars = {},
                    onToggleOnlyHoverText = {},
                    onToggleOnlyLights = {},
                    onToggleFreezeOrder = {},
                    onSelectRange = { selectedRange = it },
                    onApply = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val expectedHeaders = listOf(
            FeatureWorldToolsR.string.world_area_search_filter_display_header,
            FeatureWorldToolsR.string.world_area_search_filter_range_header,
            FeatureWorldToolsR.string.world_area_search_filter_sort_header,
            FeatureWorldToolsR.string.world_area_search_filter_object_flags_header,
            FeatureWorldToolsR.string.world_build_studio_click_action_section,
            FeatureWorldToolsR.string.world_area_search_filter_distance_header,
            FeatureWorldToolsR.string.world_area_search_filter_exclude_header,
            FeatureWorldToolsR.string.world_area_search_filter_permissions_header,
            FeatureWorldToolsR.string.commerce_area_search_filter_sale_header,
        )
        for (headerRes in expectedHeaders) {
            val headerText = app.getString(headerRes)
            val matchingHeadingNodes = composeRule.onAllNodesWithText(headerText, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .filter { SemanticsProperties.Heading in it.config }
            assertTrue(
                "AreaSearchFilterSheet header '$headerText' must expose SemanticsProperties.Heading",
                matchingHeadingNodes.isNotEmpty(),
            )
        }

        assertSingleSelectGroupAndRadioChildren(
            groupTag = "area_filter_range_group",
            childTags = AreaSearchRange.entries.map { it.testTag },
        )
        assertSingleSelectGroupAndRadioChildren(
            groupTag = "area_filter_sort_group",
            childTags = listOf("area_filter_sort_distance", "area_filter_sort_name"),
        )

        val physicalLabel = app.getString(FeatureWorldToolsR.string.world_build_studio_flag_physical)
        val temporaryLabel = app.getString(FeatureWorldToolsR.string.world_build_studio_flag_temporary)
        val attachmentsLabel = app.getString(FeatureWorldToolsR.string.radar_filter_attachments)
        val includePhysicalCd = app.getString(FeatureWorldToolsR.string.world_area_search_filter_include_flag_cd, physicalLabel)
        val excludePhysicalCd = app.getString(FeatureWorldToolsR.string.world_area_search_filter_exclude_flag_cd, physicalLabel)
        val includeTemporaryCd = app.getString(FeatureWorldToolsR.string.world_area_search_filter_include_flag_cd, temporaryLabel)
        val excludeTemporaryCd = app.getString(FeatureWorldToolsR.string.world_area_search_filter_exclude_flag_cd, temporaryLabel)
        val includeAttachmentsCd = app.getString(FeatureWorldToolsR.string.world_area_search_filter_include_flag_cd, attachmentsLabel)
        val excludeAttachmentsCd = app.getString(FeatureWorldToolsR.string.world_area_search_filter_exclude_flag_cd, attachmentsLabel)

        assertNotEquals(includePhysicalCd, excludePhysicalCd)
        assertNotEquals(includeTemporaryCd, excludeTemporaryCd)
        assertNotEquals(includeAttachmentsCd, excludeAttachmentsCd)

        val _ = composeRule.onNodeWithTag("area_filter_section_object_flags")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("area_filter_section_exclude")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("area_filter_flag_physical").assertContentDescriptionEquals(includePhysicalCd)
        val _ = composeRule.onNodeWithTag("area_filter_exclude_physical").assertContentDescriptionEquals(excludePhysicalCd)
        val _ = composeRule.onNodeWithTag("area_filter_flag_temporary").assertContentDescriptionEquals(includeTemporaryCd)
        val _ = composeRule.onNodeWithTag("area_filter_exclude_temporary").assertContentDescriptionEquals(excludeTemporaryCd)
        val _ = composeRule.onNodeWithTag("area_filter_attachments").assertContentDescriptionEquals(includeAttachmentsCd)
        val _ = composeRule.onNodeWithTag("area_filter_exclude_attachments").assertContentDescriptionEquals(excludeAttachmentsCd)

        // Routine toggle (no opposing flag active) must not emit a conflict status announcement.
        val _ = composeRule.onNodeWithTag("area_filter_flag_physical")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("area_filter_flag_status").assertDoesNotExist()

        // Opposing toggle clears Include Physical and emits a polite live-region status message.
        val _ = composeRule.onNodeWithTag("area_filter_exclude_physical")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("area_filter_flag_physical").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("area_filter_exclude_physical").assertIsSelected()
        val statusNode = composeRule.onNodeWithTag("area_filter_flag_status")
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            statusNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val expectedPhysicalStatus = app.getString(
            FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
            excludePhysicalCd,
            includePhysicalCd,
        )
        assertEquals(
            expectedPhysicalStatus,
            statusNode.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text },
        )

        // Reset clears the conflict status banner.
        val _ = composeRule.onNodeWithTag("area_filter_reset")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("area_filter_flag_status").assertDoesNotExist()
    }

    @Test
    fun inventoryFilterSheetExposesSelectableGroupAndRadioRoleOnAllSixSingleSelectGroups() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryFilterSheet(
                    filterState = InventoryFilterState(),
                    selectedAssetTypes = emptySet(),
                    enabled = true,
                    availableTags = listOf("favorite", "outfit"),
                    onSelectAssetFilter = {},
                    onToggleExtraAssetType = {},
                    onTogglePermissionFilter = {},
                    onToggleIncludeTrash = {},
                    onToggleDemosOnly = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertSingleSelectGroupAndRadioChildren(
            groupTag = "inventory_filter_color_group",
            childTags = InventoryColorLabel.entries.map { "inventory_filter_color_${it.name.lowercase(Locale.ROOT)}" },
        )
        assertSingleSelectGroupAndRadioChildren(
            groupTag = "inventory_filter_tag_group",
            childTags = listOf("inventory_filter_tag_favorite", "inventory_filter_tag_outfit"),
        )
        assertSingleSelectGroupAndRadioChildren(
            groupTag = "inventory_filter_empty_folders_group",
            childTags = EmptyFolderVisibility.entries.map { "inventory_filter_empty_folders_${it.prefValue}" },
        )
        assertSingleSelectGroupAndRadioChildren(
            groupTag = "inventory_filter_date_direction_group",
            childTags = InventoryDateDirection.entries.map { "inventory_filter_date_${it.name.lowercase(Locale.ROOT)}" },
        )
        assertSingleSelectGroupAndRadioChildren(
            groupTag = "inventory_filter_category_group",
            childTags = listOf(
                InventoryAssetFilter.ALL,
                InventoryAssetFilter.CLOTHING,
                InventoryAssetFilter.OBJECTS,
                InventoryAssetFilter.LANDMARKS,
                InventoryAssetFilter.NOTECARDS,
                InventoryAssetFilter.TEXTURES,
                InventoryAssetFilter.ANIMATIONS,
                InventoryAssetFilter.SETTINGS,
            ).map { "inventory_filter_${it.name.lowercase(Locale.ROOT)}" },
        )
        assertSingleSelectGroupAndRadioChildren(
            groupTag = "inventory_filter_link_group",
            childTags = InventoryLinkFilter.entries.map { "inventory_filter_link_${it.name.lowercase(Locale.ROOT)}" },
        )
    }

    @Test
    fun areaSearchFilterSheetStacksDistanceAndSalePriceFieldsAt320dp() {
        assertAreaSearchNumericFieldsStack(qualifiers = "w320dp-h800dp", fontScale = 1.0f)
    }

    @Test
    fun areaSearchFilterSheetStacksDistanceAndSalePriceFieldsAt200PercentFontScale() {
        assertAreaSearchNumericFieldsStack(qualifiers = "w411dp-h891dp", fontScale = 2.0f)
    }

    @Test
    fun inventoryFilterSheetStacksHoursAndDaysFieldsAt320dp() {
        assertInventoryNumericFieldsStack(qualifiers = "w320dp-h800dp", fontScale = 1.0f)
    }

    @Test
    fun inventoryFilterSheetStacksHoursAndDaysFieldsAt200PercentFontScale() {
        assertInventoryNumericFieldsStack(qualifiers = "w411dp-h891dp", fontScale = 2.0f)
    }

    private fun assertAreaSearchNumericFieldsStack(qualifiers: String, fontScale: Float) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scaleState = mutableFloatStateOf(fontScale)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = scaleState.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AreaSearchFilterSheet(
                        host = app.host,
                        initialDraft = AreaSearchFilterDraft(),
                        includeObjects = true,
                        includeAvatars = true,
                        onlyHoverText = false,
                        onlyLights = false,
                        freezeOrder = false,
                        selectedRange = AreaSearchRange.REGION,
                        onToggleIncludeObjects = {},
                        onToggleIncludeAvatars = {},
                        onToggleOnlyHoverText = {},
                        onToggleOnlyLights = {},
                        onToggleFreezeOrder = {},
                        onSelectRange = {},
                        onApply = {},
                        onReset = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("area_filter_section_distance")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("area_filter_section_for_sale")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertStackedWithinSheet(
            sheetTag = "area_search_filter_sheet",
            firstTag = "area_filter_min_distance",
            secondTag = "area_filter_max_distance",
            label = "AreaSearch distance ($qualifiers, ${fontScale}x)",
        )
        assertStackedWithinSheet(
            sheetTag = "area_search_filter_sheet",
            firstTag = "area_filter_min_price",
            secondTag = "area_filter_max_price",
            label = "AreaSearch sale price ($qualifiers, ${fontScale}x)",
        )
    }

    private fun assertInventoryNumericFieldsStack(qualifiers: String, fontScale: Float) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val scaleState = mutableFloatStateOf(fontScale)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = scaleState.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryFilterSheet(
                        filterState = InventoryFilterState(),
                        selectedAssetTypes = emptySet(),
                        enabled = true,
                        onSelectAssetFilter = {},
                        onToggleExtraAssetType = {},
                        onTogglePermissionFilter = {},
                        onToggleIncludeTrash = {},
                        onToggleDemosOnly = {},
                        onReset = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertStackedWithinSheet(
            sheetTag = "inventory_filter_sheet",
            firstTag = "inventory_filter_date_hours",
            secondTag = "inventory_filter_date_days",
            label = "Inventory hours/days ($qualifiers, ${fontScale}x)",
        )
    }

    private fun assertSingleSelectGroupAndRadioChildren(
        groupTag: String,
        childTags: List<String>,
    ) {
        val groupNode = composeRule.onNodeWithTag(groupTag)
            .performScrollTo()
            .fetchSemanticsNode()
        assertTrue(
            "Group '$groupTag' must expose SemanticsProperties.SelectableGroup",
            SemanticsProperties.SelectableGroup in groupNode.config,
        )
        for (childTag in childTags) {
            val childNode = composeRule.onNodeWithTag(childTag).fetchSemanticsNode()
            assertEquals(
                "Child chip '$childTag' inside '$groupTag' must expose Role.RadioButton",
                Role.RadioButton,
                childNode.config.getOrNull(SemanticsProperties.Role),
            )
        }
    }

    private fun assertStackedWithinSheet(
        sheetTag: String,
        firstTag: String,
        secondTag: String,
        label: String,
    ) {
        val sheetBounds = composeRule.onNodeWithTag(sheetTag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        val secondBounds = composeRule.onNodeWithTag(secondTag)
            .performScrollTo()
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val firstBounds = composeRule.onNodeWithTag(firstTag)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "$label: expected vertical stacking (second.top >= first.bottom), got first=$firstBounds, second=$secondBounds",
            secondBounds.top >= firstBounds.bottom - 1f,
        )
        assertTrue(
            "$label: first field ($firstBounds) must stay inside sheet ($sheetBounds)",
            firstBounds.left >= sheetBounds.left - 1f &&
                firstBounds.right <= sheetBounds.right + 1f &&
                firstBounds.width > 0f,
        )
        assertTrue(
            "$label: second field ($secondBounds) must stay inside sheet ($sheetBounds)",
            secondBounds.left >= sheetBounds.left - 1f &&
                secondBounds.right <= sheetBounds.right + 1f &&
                secondBounds.width > 0f,
        )
    }
}
