package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that migrated adaptive sheets, picker dialogs,
 * and wide tablet grids expand past legacy phone caps on 1024x768dp and 1280x800dp tablet
 * viewports.
 */
@RunWith(RobolectricTestRunner::class)
class TabletAdaptiveSizingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFriends(session: ViewerSession, friends: List<Friend>) {
        val field = ViewerSession::class.java.getDeclaredField("_friends")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<Friend>>).value = friends
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    private fun sampleFriends(count: Int = 24): List<Friend> = (1..count).map { idx ->
        Friend(
            id = UUID.fromString("00000000-0000-4000-8000-%012d".format(idx)),
            name = "Resident %02d".format(idx),
            rightsGiven = 0,
            rightsHas = 0,
            online = idx % 2 == 0,
        )
    }

    private fun sampleInventoryWithOutfitsAndStarters(): InventoryState {
        val rootId = UUID.fromString("00000000-0000-4000-8100-000000000001")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8100-000000000002")
        val cofId = UUID.fromString("00000000-0000-4000-8100-000000000003")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8100-000000000004")
        val libraryClothingId = UUID.fromString("00000000-0000-4000-8100-000000000005")
        val initialOutfitsId = UUID.fromString("00000000-0000-4000-8100-000000000006")

        val savedOutfits = (1..10).map { idx ->
            InventoryFolder(
                id = UUID.fromString("00000000-0000-4000-8200-%012d".format(idx)),
                parentId = myOutfitsId,
                name = "Saved Outfit %02d".format(idx),
                typeDefault = -1,
                version = 1,
            )
        }
        val starterOutfits = (1..10).map { idx ->
            InventoryFolder(
                id = UUID.fromString("00000000-0000-4000-8300-%012d".format(idx)),
                parentId = initialOutfitsId,
                name = "Starter Avatar %02d".format(idx),
                typeDefault = -1,
                version = 1,
            )
        }
        val rootItems = (1..12).map { idx ->
            val id = UUID.fromString("00000000-0000-4000-8400-%012d".format(idx))
            InventoryItem(
                id = id,
                parentId = rootId,
                name = "Inventory Item %02d".format(idx),
                assetType = 6,
                invType = 6,
                description = "",
                assetId = id,
            )
        }
        val folders = buildMap {
            put(rootId, InventoryFolder(rootId, null, "My Inventory", 8, 1))
            put(myOutfitsId, InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1))
            put(cofId, InventoryFolder(cofId, rootId, "Current Outfit", 46, 1))
            put(libraryRootId, InventoryFolder(libraryRootId, null, "Library", 8, 1))
            put(libraryClothingId, InventoryFolder(libraryClothingId, libraryRootId, "Clothing", 5, 1))
            put(initialOutfitsId, InventoryFolder(initialOutfitsId, libraryClothingId, "Initial Outfits", -1, 1))
            savedOutfits.forEach { put(it.id, it) }
            starterOutfits.forEach { put(it.id, it) }
        }
        return InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(rootId to rootItems),
            loaded = setOf(rootId, myOutfitsId, cofId, libraryRootId, libraryClothingId, initialOutfitsId) +
                savedOutfits.map { it.id } +
                starterOutfits.map { it.id },
        )
    }

    @Test
    fun languagePickerSheetFillsTabletSideSheetHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LanguagePickerSheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("language_picker_sheet")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected LanguagePickerSheet to fill tablet modal height (>= 650dp, past legacy 0.72f cap), got ${bounds.height}",
            bounds.height >= 650.dp,
        )
    }

    @Test
    fun quickPrefsCatalogListExpandsPast380dpOnTablet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                QuickPrefsAddSettingSheet(
                    pinnedPrefKeys = emptySet(),
                    onPinSetting = {},
                    onUnpinSetting = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule
            .onNodeWithTag("quick_prefs_catalog_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected quick_prefs_catalog_list to expand past legacy 380dp cap on 1280x800dp tablet, got ${listBounds.height}",
            listBounds.height > 380.dp,
        )
    }

    @Test
    fun textureConsoleListExpandsPast460dpOnTablet() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        val entries = (1..24).map { idx ->
            TextureConsoleEntry(
                id = UUID.fromString("a4f9c2e1-0000-0000-0000-%012d".format(idx)),
                width = 512,
                height = 512,
                targetMaxDimension = 1024,
                streamState = TextureConsoleStreamState.POOLED_FULL,
                priorityTier = TextureConsoleEntry.TIER_WORLD_NEAR,
                distanceMeters = idx.toFloat(),
                isPreviewMip = false,
                residentGpuBytes = 1024L * 1024L,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TextureConsoleSheet(
                    snapshot = TextureConsoleSnapshot(entries = entries, totalTrackedCount = entries.size),
                    trackedGpuMb = 64,
                    vramBudgetMb = 512,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule
            .onNodeWithTag("texture_console_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected texture_console_list to expand past legacy 460dp cap on tablet side sheet, got ${listBounds.height}",
            listBounds.height > 520.dp,
        )
    }

    @Test
    fun contactSetsEditMembersListExpandsPast320dpOnTablet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val targetSet = ContactSet(
            id = "set_1",
            name = "VIP Friends",
            colorArgb = 0xFF1565C0L,
            memberIds = emptyList(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ContactSetsManagerSheet(
                    sets = listOf(targetSet),
                    friends = sampleFriends(24),
                    onCreateSet = { _, _, _, _ -> },
                    onUpdateSet = { _, _, _, _, _ -> },
                    onDeleteSet = {},
                    onSetMembers = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("contact_set_members_btn_set_1")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val listBounds = composeRule
            .onNodeWithTag("contact_set_members_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected EditMembers list to expand past legacy 320dp cap on 1280x800dp tablet, got ${listBounds.height}",
            listBounds.height > 400.dp,
        )
    }

    @Test
    fun worldTargetPickerListExpandsPast360dpOnTabletSideSheet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val entries = (1..24).map { idx ->
            TargetPickerEntry(
                localId = idx.toLong(),
                fullId = UUID.fromString("00000000-0000-4000-8500-%012d".format(idx)),
                displayName = "Nearby Target %02d".format(idx),
                isAvatar = idx % 2 == 0,
                distanceMeters = idx * 1.5f,
                worldPos = Vec3(128f, 128f, 25f),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                        maxWidth = 480.dp,
                    ),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldTargetPickerSheetContent(
                            entries = entries,
                            selectedFilter = TargetPickerFilter.ALL,
                            onSelectFilter = {},
                            onSelectEntry = {},
                            onOpenAreaSearch = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule
            .onNodeWithTag("world_target_picker_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected world_target_picker_list to expand past legacy 360dp cap on tablet side sheet, got ${listBounds.height}",
            listBounds.height > 420.dp,
        )
    }

    @Test
    fun personaOptionPickerDialogExpandsPast360dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val options = (1..30).map { idx -> "opt_$idx" to "Persona Option %02d".format(idx) }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                PersonaOptionPickerDialog(
                    title = "Pick Outfit",
                    options = options,
                    selectedId = null,
                    worldInput = app.host.worldInput,
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    dialogTestTag = "persona_outfit_picker_dialog",
                    searchTestTag = "persona_outfit_picker_search",
                    listTestTag = "persona_outfit_picker_list",
                    noneOptionTestTag = "persona_outfit_picker_none",
                    optionTestTagPrefix = "persona_outfit_picker_option_",
                    emptySearchTestTag = "persona_outfit_picker_empty",
                )
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule
            .onNodeWithTag("persona_outfit_picker_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected PersonaOptionPickerDialog list to exceed legacy 360dp cap on 1280x800dp tablet, got ${listBounds.height}",
            listBounds.height > 400.dp,
        )
    }

    @Test
    fun inventoryResidentPickerDialogExpandsPast260dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        setSessionFriends(app.host.session, sampleFriends(24))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = false,
                    host = app.host,
                    onDismiss = {},
                    onConfirmShare = { _, _ -> },
                    dialogTitleOverride = "Share Item",
                )
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule
            .onNodeWithTag("inventory_share_recipient_list")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected inventory_share_recipient_list to exceed legacy 260dp cap on 1280x800dp tablet, got ${listBounds.height}",
            listBounds.height > 260.dp,
        )
    }

    @Test
    fun outfitsStartersAndInventoryGridsExceed840dpOnWideTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val inv = sampleInventoryWithOutfitsAndStarters()
        setSessionInventory(host.session, inv)

        // 1. Outfits saved grid exceeds 840dp
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OutfitsAppearanceScreen(host = host)
            }
        }
        composeRule.waitForIdle()
        val outfitsBounds = composeRule
            .onNodeWithTag("outfits_content_grid")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected outfits_content_grid to exceed 840dp on 1280dp tablet, got ${outfitsBounds.width}",
            outfitsBounds.width > 960.dp,
        )
    }

    @Test
    fun startersGridExceeds840dpOnWideTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val inv = sampleInventoryWithOutfitsAndStarters()
        setSessionInventory(host.session, inv)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OutfitsAppearanceScreen(host = host)
            }
        }
        composeRule.waitForIdle()
        val startersBounds = composeRule
            .onNodeWithTag("starters_content_grid")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected starters_content_grid to exceed 840dp on 1024dp tablet, got ${startersBounds.width}",
            startersBounds.width > 900.dp,
        )
    }

    @Test
    fun inventoryGridExceeds840dpOnWideTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val inv = sampleInventoryWithOutfitsAndStarters()
        setSessionInventory(host.session, inv)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()
        val inventoryBounds = composeRule
            .onNodeWithTag("inventory_content_grid")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_content_grid to exceed 840dp on 1280dp tablet, got ${inventoryBounds.width}",
            inventoryBounds.width > 960.dp,
        )
    }

    private fun assertOutfitsSingleColumnSubviewsRespectReadingMeasure(qualifiers: String) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryWithOutfitsAndStarters()
        setSessionInventory(host.session, inv)
        RuntimeEnvironment.setQualifiers(qualifiers)
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                OutfitsAppearanceScreen(host = host)
            }
        }

        val packCaps = listOf(
            LayoutPacks.DEFAULT to 760.dp,
            LayoutPacks.PRESS to 520.dp,
        )

        for ((pack, maxCapDp) in packCaps) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()

            // 1. OutfitsWornSubView
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            }
            composeRule.waitForIdle()
            val wornWidth = composeRule
                .onNodeWithTag("outfits_content_grid", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected OutfitsWornSubView width ($wornWidth) <= $maxCapDp for ${pack.key} at $qualifiers",
                wornWidth > 0.dp && wornWidth <= maxCapDp + 1.5.dp,
            )

            // 2. BomLayerManagerTab (opened from Worn hero card)
            composeRule
                .onNodeWithTag("outfits_tab_layers", useUnmergedTree = true)
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val bomContainerWidth = composeRule
                .onNodeWithTag("outfits_screen_content", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected BomLayerManagerTab container width ($bomContainerWidth) <= $maxCapDp for ${pack.key} at $qualifiers",
                bomContainerWidth > 0.dp && bomContainerWidth <= maxCapDp + 1.5.dp,
            )
            composeRule
                .onNodeWithTag("bom_back_to_outfits_button", useUnmergedTree = true)
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            // 3. AppearanceEditorTab
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
            }
            composeRule.waitForIdle()
            val appearanceWidth = composeRule
                .onNodeWithTag("appearance_editor_list", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected AppearanceEditorTab width ($appearanceWidth) <= $maxCapDp for ${pack.key} at $qualifiers",
                appearanceWidth > 0.dp && appearanceWidth <= maxCapDp + 1.5.dp,
            )

            // 4. FavoriteWearablesTab
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "favorites")
            }
            composeRule.waitForIdle()
            val favoritesWidth = composeRule
                .onNodeWithTag("outfits_favorites_list", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected FavoriteWearablesTab width ($favoritesWidth) <= $maxCapDp for ${pack.key} at $qualifiers",
                favoritesWidth > 0.dp && favoritesWidth <= maxCapDp + 1.5.dp,
            )
        }
    }

    @Test
    fun outfitsSingleColumnSubviewsRespectReadingMeasureOn1024dpTablet() {
        assertOutfitsSingleColumnSubviewsRespectReadingMeasure("w1024dp-h768dp-land")
    }

    @Test
    fun outfitsSingleColumnSubviewsRespectReadingMeasureOn1280dpTablet() {
        assertOutfitsSingleColumnSubviewsRespectReadingMeasure("w1280dp-h800dp-land")
    }

    private fun assertMarketplaceInGridModeRespectsReadingMeasure(qualifiers: String) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryWithOutfitsAndStarters()
        setSessionInventory(host.session, inv)
        val previousMode = host.prefs.inventoryLayoutMode
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")
        RuntimeEnvironment.setQualifiers(qualifiers)
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    InventoryScreen(host = host)
                }
            }

            for ((pack, maxCapDp) in listOf(LayoutPacks.DEFAULT to 760.dp, LayoutPacks.PRESS to 520.dp)) {
                composeRule.runOnIdle { activePack = pack }
                composeRule.waitForIdle()

                val marketplaceWidth = composeRule
                    .onNodeWithTag("marketplace_listings_view", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                    .width
                assertTrue(
                    "Expected MarketplaceListingsView in grid mode ($marketplaceWidth) <= $maxCapDp for ${pack.key} at $qualifiers",
                    marketplaceWidth > 0.dp && marketplaceWidth <= maxCapDp + 1.5.dp,
                )
            }
        } finally {
            host.prefs.inventoryLayoutMode = previousMode
        }
    }

    @Test
    fun marketplaceInGridModeRespectsReadingMeasureOn1024dpTablet() {
        assertMarketplaceInGridModeRespectsReadingMeasure("w1024dp-h768dp-land")
    }

    @Test
    fun marketplaceInGridModeRespectsReadingMeasureOn1280dpTablet() {
        assertMarketplaceInGridModeRespectsReadingMeasure("w1280dp-h800dp-land")
    }

    private fun assertAreaSearchWorkspaceHostUsesWideGrid(qualifiers: String) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers(qualifiers)
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                AreaSearchWorkspaceHost(
                    host = host,
                    useDefaultPaddingWithoutShellOverlay = true,
                )
            }
        }

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.PRESS)) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()

            val panelWidth = composeRule
                .onNodeWithTag("area_search_panel", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected AreaSearchWorkspaceHost panel ($panelWidth) > 520.dp and >= 600.dp for ${pack.key} at $qualifiers",
                panelWidth > 520.dp && panelWidth >= 600.dp,
            )
        }
    }

    @Test
    fun areaSearchWorkspaceHostUsesWideGridOn1024dpTablet() {
        assertAreaSearchWorkspaceHostUsesWideGrid("w1024dp-h768dp-land")
    }

    @Test
    fun areaSearchWorkspaceHostUsesWideGridOn1280dpTablet() {
        assertAreaSearchWorkspaceHostUsesWideGrid("w1280dp-h800dp-land")
    }

    private fun assertDiagnosticsHostUsesTwoColumnBreakdownOnTablet(
        qualifiers: String,
        widthDp: Float,
        heightDp: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers(qualifiers)
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp, heightDp, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    DiagnosticsAndBugReportsContent(host = host)
                }
            }
        }

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.PRESS)) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithTag("diagnostics_bug_list", useUnmergedTree = true)
                .performScrollToKey("diagnostics_subsystem_breakdown")
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithTag("diagnostics_breakdown_two_column", useUnmergedTree = true)
                .assertIsDisplayed()
        }
    }

    @Test
    fun diagnosticsHostRendersTwoColumnBreakdownOn1024dpTablet() {
        assertDiagnosticsHostUsesTwoColumnBreakdownOnTablet(
            qualifiers = "w1024dp-h768dp-land",
            widthDp = 1024f,
            heightDp = 768f,
        )
    }

    @Test
    fun diagnosticsHostRendersTwoColumnBreakdownOn1280dpTablet() {
        assertDiagnosticsHostUsesTwoColumnBreakdownOnTablet(
            qualifiers = "w1280dp-h800dp-land",
            widthDp = 1280f,
            heightDp = 800f,
        )
    }

    @Test
    fun diagnosticsHostStacksSingleColumnOnCompactPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(360f, 800f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    DiagnosticsAndBugReportsContent(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("diagnostics_bug_list", useUnmergedTree = true)
            .performScrollToKey("diagnostics_subsystem_breakdown")
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("diagnostics_breakdown_single_column", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule
            .onNodeWithTag("diagnostics_breakdown_two_column", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    private fun assertControlsSettingsScreenGivesControllerDiagramWideWidthOnTablet(
        qualifiers: String,
        widthDp: Float,
        heightDp: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        RuntimeEnvironment.setQualifiers(qualifiers)
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp, heightDp, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    ControlsSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("controls_tab_controller", useUnmergedTree = true)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule
            .onNode(hasScrollToKeyAction(), useUnmergedTree = true)
            .performScrollToKey("controls_visual_gamepad")
        composeRule.waitForIdle()

        val pressDiagramWidth = composeRule
            .onNodeWithTag("visual_controller_diagram", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected visual_controller_diagram width ($pressDiagramWidth) >= 520.dp under Press at $qualifiers",
            pressDiagramWidth >= 520.dp,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultDiagramWidth = composeRule
            .onNodeWithTag("visual_controller_diagram", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected visual_controller_diagram width ($defaultDiagramWidth) > 760.dp under Default at $qualifiers",
            defaultDiagramWidth > 760.dp,
        )
    }

    @Test
    fun controlsSettingsScreenGivesControllerDiagramWideWidthOn1024dpTablet() {
        assertControlsSettingsScreenGivesControllerDiagramWideWidthOnTablet(
            qualifiers = "w1024dp-h768dp-land",
            widthDp = 1024f,
            heightDp = 768f,
        )
    }

    @Test
    fun controlsSettingsScreenGivesControllerDiagramWideWidthOn1280dpTablet() {
        assertControlsSettingsScreenGivesControllerDiagramWideWidthOnTablet(
            qualifiers = "w1280dp-h800dp-land",
            widthDp = 1280f,
            heightDp = 800f,
        )
    }
}
