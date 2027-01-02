package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.EmojiCategory
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.LinkMatch
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.data.placesLayoutMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BedtimeWindDownSheetContent
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGrid
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveGridSection
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.resolveAdaptiveGridMinCellSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h533dp")
class FontScaledAdaptiveGridAndCompactRowsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveAdaptiveGridMinCellSizeScalesProportionallyAndClampsBounds() {
        assertEquals(136.dp, resolveAdaptiveGridMinCellSize(136.dp, 1.0f))
        assertEquals(204.dp, resolveAdaptiveGridMinCellSize(136.dp, 1.5f))
        assertEquals(272.dp, resolveAdaptiveGridMinCellSize(136.dp, 2.0f))

        assertEquals(156.dp, resolveAdaptiveGridMinCellSize(156.dp, 0.85f))
        assertEquals(312.dp, resolveAdaptiveGridMinCellSize(156.dp, 2.5f))
        assertEquals(160.dp, resolveAdaptiveGridMinCellSize(160.dp, Float.NaN))
    }

    @Test
    fun rememberPlacesTileViewStateDisablesWideTileViewOnLandscapeCompactHeightPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousLayoutMode = host.prefs.placesLayoutMode
        host.prefs.placesLayoutMode = InventoryLayoutMode.GRID.prefValue
        try {
            val landscapePhone = classifyLinkpointWindowClass(widthDp = 640f, heightDp = 360f)
            assertFalse(landscapePhone.isCompactPhone)
            assertTrue(landscapePhone.isCompactHeight)
            assertFalse(
                resolvePlacesWideTileViewActive(
                    isEffectiveTileViewActive = true,
                    windowClass = landscapePhone,
                ),
            )

            val tablet = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 768f)
            assertFalse(tablet.isCompactPhone)
            assertFalse(tablet.isCompactHeight)
            assertTrue(
                resolvePlacesWideTileViewActive(
                    isEffectiveTileViewActive = true,
                    windowClass = tablet,
                ),
            )

            var landscapeState: PlacesTileViewState? = null
            var tabletState: PlacesTileViewState? = null
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalLinkpointWindowClass provides landscapePhone) {
                        landscapeState = rememberPlacesTileViewState(
                            host = host,
                            effectiveTab = PlacesTab.LANDMARKS,
                            favoritesReorderMode = false,
                        )
                    }
                    CompositionLocalProvider(LocalLinkpointWindowClass provides tablet) {
                        tabletState = rememberPlacesTileViewState(
                            host = host,
                            effectiveTab = PlacesTab.LANDMARKS,
                            favoritesReorderMode = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            assertFalse(
                "640x360dp landscape phone must not activate wide tile view",
                landscapeState?.isWideTileViewActive == true,
            )
            assertTrue(
                "1024x768dp tablet must keep wide tile view active",
                tabletState?.isWideTileViewActive == true,
            )
        } finally {
            host.prefs.placesLayoutMode = previousLayoutMode
        }
    }

    @Test
    fun compactChromeAdaptiveGridReducesColumnsAsFontScaleGrows() {
        val items = listOf("a", "b", "c", "d")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.width(320.dp)) {
                    CompositionLocalProvider(
                        LocalCompactChromeUnifiedScroll provides true,
                        LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                            widthDp = 320f,
                            heightDp = 533f,
                            fontScale = 1.0f,
                        ),
                    ) {
                        CompactChromeAdaptiveGrid(
                            sections = listOf(
                                CompactChromeAdaptiveGridSection(
                                    id = "s1",
                                    items = items,
                                    key = { it },
                                ),
                            ),
                            minCellSize = 140.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) { id ->
                            Box(modifier = Modifier.fillMaxWidth().testTag("grid_1x_$id"))
                        }
                    }
                    CompositionLocalProvider(
                        LocalCompactChromeUnifiedScroll provides true,
                        LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                            widthDp = 320f,
                            heightDp = 533f,
                            fontScale = 2.0f,
                        ),
                    ) {
                        CompactChromeAdaptiveGrid(
                            sections = listOf(
                                CompactChromeAdaptiveGridSection(
                                    id = "s2",
                                    items = items,
                                    key = { it },
                                ),
                            ),
                            minCellSize = 140.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) { id ->
                            Box(modifier = Modifier.fillMaxWidth().testTag("grid_2x_$id"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds1xA = composeRule.onNodeWithTag("grid_1x_a").getUnclippedBoundsInRoot()
        val bounds1xB = composeRule.onNodeWithTag("grid_1x_b").getUnclippedBoundsInRoot()
        assertTrue(
            "At 1.0x font scale, 140dp cells should sit side by side in 2 columns: a=$bounds1xA, b=$bounds1xB",
            bounds1xB.left > bounds1xA.left,
        )

        val bounds2xA = composeRule.onNodeWithTag("grid_2x_a").getUnclippedBoundsInRoot()
        val bounds2xB = composeRule.onNodeWithTag("grid_2x_b").getUnclippedBoundsInRoot()
        assertTrue(
            "At 2.0x font scale, scaled 280dp cells must collapse to 1 column: a=$bounds2xA, b=$bounds2xB",
            bounds2xB.top >= bounds2xA.bottom,
        )
    }

    @Test
    fun findLinkAndBrokenLinkRowsKeepLabelsReadableAt320dpAnd2xFontScale() {
        val linkId = UUID.fromString("30000000-0000-4000-8000-000000000101")
        val brokenId = UUID.fromString("30000000-0000-4000-8000-000000000102")
        val parentId = UUID.fromString("00000000-0000-4000-8000-000000000103")
        val targetId = UUID.fromString("10000000-0000-4000-8000-000000000104")

        val match = LinkMatch(
            linkItem = InventoryItem(
                id = linkId,
                parentId = parentId,
                name = "Maitreya LaraX Body v5.3",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                description = "",
                assetId = targetId,
            ),
            parentFolderId = parentId,
            parentFolderName = "Summer Gala",
            folderBreadcrumb = "My Outfits / Summer Gala",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            preservesWearableLayerOrder = false,
        )
        val broken = BrokenLinkEntry(
            linkItem = InventoryItem(
                id = brokenId,
                parentId = parentId,
                name = "Purged Gala Gown Link",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                description = "",
                assetId = UUID(0L, 0L),
            ),
            missingTargetId = UUID(0L, 0L),
            isFolderLink = false,
            parentFolderId = parentId,
            parentFolderName = "Summer Gala",
            folderBreadcrumb = "My Outfits / Summer Gala",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            reason = BrokenLinkReason.TARGET_MISSING,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2.0f),
                LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                    widthDp = 320f,
                    heightDp = 533f,
                    fontScale = 2.0f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.width(320.dp)) {
                        FindLinkRow(
                            match = match,
                            selected = false,
                            enabled = true,
                            onToggleSelect = {},
                            onJump = {},
                        )
                        BrokenLinkRow(
                            entry = broken,
                            selected = false,
                            enabled = true,
                            onToggleSelect = {},
                            onReplaceSource = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val matchTitleBounds = composeRule.onNodeWithText("Maitreya LaraX Body v5.3")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val jumpBounds = composeRule.onNodeWithTag("link_manager_jump_$linkId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "FindLinkRow title must retain positive readable width at 320dp/2.0x: $matchTitleBounds",
            matchTitleBounds.width > 0.dp,
        )
        assertTrue(
            "FindLinkRow Jump button must wrap below title at 320dp/2.0x: title=$matchTitleBounds, jump=$jumpBounds",
            jumpBounds.top >= matchTitleBounds.bottom,
        )

        val brokenTitleBounds = composeRule.onNodeWithText("Purged Gala Gown Link")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val replaceBounds = composeRule.onNodeWithTag("link_manager_replace_source_$brokenId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "BrokenLinkRow title must retain positive readable width at 320dp/2.0x: $brokenTitleBounds",
            brokenTitleBounds.width > 0.dp,
        )
        assertTrue(
            "BrokenLinkRow Replace Source button must wrap below title at 320dp/2.0x: title=$brokenTitleBounds, replace=$replaceBounds",
            replaceBounds.top >= brokenTitleBounds.bottom,
        )
    }

    @Test
    fun brokenLinkRowAndHudAnchorsStayReadableAt320dpAnd15xFontScale() {
        val brokenId = UUID.fromString("30000000-0000-4000-8000-000000000105")
        val parentId = UUID.fromString("00000000-0000-4000-8000-000000000106")
        val broken = BrokenLinkEntry(
            linkItem = InventoryItem(
                id = brokenId,
                parentId = parentId,
                name = "Purged Dress Link 1.5x",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 18,
                description = "",
                assetId = UUID(0L, 0L),
            ),
            missingTargetId = UUID(0L, 0L),
            isFolderLink = false,
            parentFolderId = parentId,
            parentFolderName = "Summer",
            folderBreadcrumb = "My Outfits / Summer",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            reason = BrokenLinkReason.TARGET_MISSING,
        )
        val slots = AttachmentPoint.ALL.map { pt ->
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = pt.name,
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = emptyList(),
            )
        }
        val snapshot = AttachmentOccupancySnapshot(
            totalWorn = 0,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = emptyList(),
        )
        val screenLabel = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(R.string.outfits_hud_anchors_screen_label)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                    widthDp = 320f,
                    heightDp = 533f,
                    fontScale = 1.5f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        BrokenLinkRow(
                            entry = broken,
                            selected = false,
                            enabled = true,
                            onToggleSelect = {},
                            onReplaceSource = {},
                        )
                        AttachmentSlotsOccupancySection(
                            snapshot = snapshot,
                            canMutate = true,
                            onMoveItemToFreeSlot = {},
                            onDetachItem = { _, _ -> },
                            onInspectItem = null,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Purged Dress Link 1.5x")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val replaceBounds = composeRule.onNodeWithTag("link_manager_replace_source_$brokenId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "BrokenLinkRow title must keep positive readable width at 320dp/1.5x: $titleBounds",
            titleBounds.width > 0.dp,
        )
        assertTrue(
            "BrokenLinkRow Replace Source button must wrap below title at 320dp/1.5x: title=$titleBounds, replace=$replaceBounds",
            replaceBounds.top >= titleBounds.bottom,
        )
        val screenBounds = composeRule.onNodeWithText(screenLabel)
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "HUD Screen label must keep positive readable width at 320dp/1.5x: $screenBounds",
            screenBounds.width > 0.dp,
        )
        val topLeftBounds = composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_LEFT}")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "HUD anchor cells must widen above cramped 3-column 70dp floor at 320dp/1.5x: $topLeftBounds",
            topLeftBounds.width >= 120.dp,
        )
    }

    @Test
    fun bedtimeWindDownSheetWrapsPresetsAndStacksCustomRowAt320dpAnd2xFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2.0f),
                LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                    widthDp = 320f,
                    heightDp = 533f,
                    fontScale = 2.0f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        BedtimeWindDownSheetContent(
                            sleepTimerState = SleepTimerState(),
                            audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                            onStartPreset = {},
                            onFadeSecondsChange = {},
                            onPostFadeActionChange = {},
                            onExtend15m = {},
                            onCancelTimer = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val p15 = composeRule.onNodeWithTag("bedtime_preset_15m").assertIsDisplayed().getUnclippedBoundsInRoot()
        val p30 = composeRule.onNodeWithTag("bedtime_preset_30m").assertIsDisplayed().getUnclippedBoundsInRoot()
        val p45 = composeRule.onNodeWithTag("bedtime_preset_45m").assertIsDisplayed().getUnclippedBoundsInRoot()
        val p60 = composeRule.onNodeWithTag("bedtime_preset_60m").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue("15m and 30m pills should share top row: p15=$p15, p30=$p30", p30.left > p15.left)
        assertTrue("45m pill must wrap to second row: p15=$p15, p45=$p45", p45.top >= p15.bottom)
        assertTrue("45m and 60m pills should share second row: p45=$p45, p60=$p60", p60.left > p45.left)
        assertTrue("Each wrapped pill must have generous width at 320dp: p15=$p15", p15.width >= 100.dp)

        val _ = composeRule.onNodeWithTag("bedtime_preset_custom_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val inputBounds = composeRule.onNodeWithTag("bedtime_custom_minutes_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val startBounds = composeRule.onNodeWithTag("bedtime_custom_minutes_start")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Custom Start button must stack below minutes input at 320dp/2.0x: input=$inputBounds, start=$startBounds",
            startBounds.top >= inputBounds.bottom,
        )

        val previewBounds = composeRule.onNodeWithTag("bedtime_notification_preview")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Notification preview must stay within 320dp width at 2.0x font scale: $previewBounds",
            previewBounds.right <= 321.dp,
        )
        val previewStatusBounds = composeRule.onNodeWithTag("bedtime_notification_preview_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val previewActionsBounds = composeRule.onNodeWithTag("bedtime_notification_preview_actions", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Notification preview actions must stack below status row at 320dp/2.0x: status=$previewStatusBounds, actions=$previewActionsBounds",
            previewActionsBounds.top >= previewStatusBounds.bottom,
        )
        assertTrue(
            "Notification preview status row must stay within 320dp width: $previewStatusBounds",
            previewStatusBounds.right <= 321.dp,
        )
        assertTrue(
            "Notification preview actions row must stay within 320dp width: $previewActionsBounds",
            previewActionsBounds.right <= 321.dp,
        )
    }

    @Test
    fun hudAnchorsGridCardPreservesScreenLabelAndReducesColumnsAt320dpAnd2x() {
        val hudItem = OccupiedAttachmentEntry(
            itemId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            name = "AO Hud",
        )
        val slots = AttachmentPoint.ALL.map { pt ->
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = pt.name,
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = if (pt.id == AttachmentPoint.HUD_TOP_LEFT) listOf(hudItem) else emptyList(),
            )
        }
        val snapshot = AttachmentOccupancySnapshot(
            totalWorn = 1,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = emptyList(),
        )
        val screenLabel = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(R.string.outfits_hud_anchors_screen_label)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2.0f),
                LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                    widthDp = 320f,
                    heightDp = 533f,
                    fontScale = 2.0f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        AttachmentSlotsOccupancySection(
                            snapshot = snapshot,
                            canMutate = true,
                            onMoveItemToFreeSlot = {},
                            onDetachItem = { _, _ -> },
                            onInspectItem = null,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val screenLabelBounds = composeRule.onNodeWithText(screenLabel)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Screen label must keep positive readable width at 320dp/2.0x: $screenLabelBounds",
            screenLabelBounds.width > 0.dp,
        )

        val topLeftBounds = composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP_LEFT}")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val topCenterBounds = composeRule.onNodeWithTag("hud_anchor_cell_${AttachmentPoint.HUD_TOP}")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "HUD anchor cells must collapse below 3 columns at 320dp/2.0x so labels stay readable: topLeft=$topLeftBounds, top=$topCenterBounds",
            topCenterBounds.top >= topLeftBounds.bottom && topLeftBounds.width >= 200.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compactChromeAdaptiveGridCollapsesToSingleColumnAt1_5xFontScaleOnLookbookAndSoundboardInBothModes() {
        val items = listOf("a", "b", "c", "d")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    for (unified in listOf(false, true)) {
                        val mode = if (unified) "unified" else "pinned"
                        CompositionLocalProvider(
                            LocalCompactChromeUnifiedScroll provides unified,
                            LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                                widthDp = 1024f,
                                heightDp = 768f,
                                fontScale = 1.5f,
                            ),
                        ) {
                            // 688dp lookbook drawer width with 156dp cells
                            CompactChromeAdaptiveGrid(
                                sections = listOf(CompactChromeAdaptiveGridSection("lookbook_$mode", items, { it })),
                                minCellSize = 156.dp,
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 8.dp,
                                modifier = Modifier
                                    .width(688.dp)
                                    .height(120.dp),
                            ) { id ->
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp).testTag("lb_${mode}_$id"))
                            }

                            // 379dp phone soundboard width with 112dp cells and maxColumns = 3
                            CompactChromeAdaptiveGrid(
                                sections = listOf(CompactChromeAdaptiveGridSection("sb379_$mode", items, { it })),
                                minCellSize = 112.dp,
                                maxColumns = 3,
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 8.dp,
                                modifier = Modifier
                                    .width(379.dp)
                                    .height(120.dp),
                            ) { id ->
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp).testTag("sb379_${mode}_$id"))
                            }

                            // 640dp wide soundboard sheet width with 112dp cells and maxColumns = 3
                            CompactChromeAdaptiveGrid(
                                sections = listOf(CompactChromeAdaptiveGridSection("sb640_$mode", items, { it })),
                                minCellSize = 112.dp,
                                maxColumns = 3,
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 8.dp,
                                modifier = Modifier
                                    .width(640.dp)
                                    .height(120.dp),
                            ) { id ->
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp).testTag("sb640_${mode}_$id"))
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (mode in listOf("pinned", "unified")) {
            for (prefix in listOf("lb", "sb379", "sb640")) {
                val a = composeRule.onNodeWithTag("${prefix}_${mode}_a").getUnclippedBoundsInRoot()
                val b = composeRule.onNodeWithTag("${prefix}_${mode}_b").getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected $prefix in $mode mode to collapse to 1 column at 1.5x font scale: a=$a, b=$b",
                    b.top >= a.bottom,
                )
                assertEquals(
                    "Expected $prefix in $mode mode to align tiles vertically at 1.5x font scale",
                    a.left.value,
                    b.left.value,
                    1f,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compactChromeAdaptiveGridCapsLookbookAt4ColumnsAndSoundboardAt3ColumnsOnWideSheets() {
        val items = (1..6).map { "i$it" }
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    for (unified in listOf(false, true)) {
                        val mode = if (unified) "unified" else "pinned"
                        CompositionLocalProvider(
                            LocalCompactChromeUnifiedScroll provides unified,
                            LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                                widthDp = 1024f,
                                heightDp = 768f,
                                fontScale = 1.0f,
                            ),
                        ) {
                            // Wide 900dp lookbook drawer (156dp cells would fit 5 columns without cap) -> caps at 4
                            CompactChromeAdaptiveGrid(
                                sections = listOf(CompactChromeAdaptiveGridSection("wide_lb_$mode", items, { it })),
                                minCellSize = 156.dp,
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 8.dp,
                                modifier = Modifier
                                    .width(900.dp)
                                    .height(140.dp),
                            ) { id ->
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp).testTag("wide_lb_${mode}_$id"))
                            }

                            // Wide 640dp soundboard sheet (112dp cells would fit 5 columns without cap) -> caps at 3
                            CompactChromeAdaptiveGrid(
                                sections = listOf(CompactChromeAdaptiveGridSection("wide_sb_$mode", items, { it })),
                                minCellSize = 112.dp,
                                maxColumns = 3,
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 8.dp,
                                modifier = Modifier
                                    .width(640.dp)
                                    .height(140.dp),
                            ) { id ->
                                Box(modifier = Modifier.fillMaxWidth().height(40.dp).testTag("wide_sb_${mode}_$id"))
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (mode in listOf("pinned", "unified")) {
            val lb1 = composeRule.onNodeWithTag("wide_lb_${mode}_i1").getUnclippedBoundsInRoot()
            val lb4 = composeRule.onNodeWithTag("wide_lb_${mode}_i4").getUnclippedBoundsInRoot()
            val lb5 = composeRule.onNodeWithTag("wide_lb_${mode}_i5").getUnclippedBoundsInRoot()
            assertEquals("Lookbook items 1 and 4 should share row 1 in $mode mode", lb1.top.value, lb4.top.value, 1f)
            assertTrue("Lookbook item 5 should wrap to row 2 at maxColumns = 4 in $mode mode: i1=$lb1, i5=$lb5", lb5.top >= lb1.bottom)

            val sb1 = composeRule.onNodeWithTag("wide_sb_${mode}_i1").getUnclippedBoundsInRoot()
            val sb3 = composeRule.onNodeWithTag("wide_sb_${mode}_i3").getUnclippedBoundsInRoot()
            val sb4 = composeRule.onNodeWithTag("wide_sb_${mode}_i4").getUnclippedBoundsInRoot()
            assertEquals("Soundboard items 1 and 3 should share row 1 in $mode mode", sb1.top.value, sb3.top.value, 1f)
            assertTrue("Soundboard item 4 should wrap to row 2 at maxColumns = 3 in $mode mode: i1=$sb1, i4=$sb4", sb4.top >= sb1.bottom)
        }
    }

    @Test
    fun chatEmojiPickerSheetRetainsMultiColumnIconLayoutAtLargeFontScaleOnPhone() {
        val smileys = EmojiDictionary.entriesForCategory(EmojiCategory.SMILEYS)
        val first = smileys[0]
        val second = smileys[1]
        val third = smileys[2]

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                    widthDp = 320f,
                    heightDp = 533f,
                    fontScale = 1.5f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ChatEmojiPickerSheet(
                        recentShortcodes = emptyList(),
                        onSelectEmoji = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstBounds = composeRule.onNodeWithTag("chat_emoji_cell_${first.shortcode}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondBounds = composeRule.onNodeWithTag("chat_emoji_cell_${second.shortcode}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val thirdBounds = composeRule.onNodeWithTag("chat_emoji_cell_${third.shortcode}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertEquals(
            "ChatEmojiPickerSheet must keep emoji icons side-by-side at 1.5x font scale",
            firstBounds.top.value,
            secondBounds.top.value,
            1f,
        )
        assertTrue(
            "Second emoji icon must sit to the right of the first at 1.5x font scale: first=$firstBounds, second=$secondBounds",
            secondBounds.left > firstBounds.left,
        )
        assertTrue(
            "Third emoji icon must sit to the right of the second at 1.5x font scale: second=$secondBounds, third=$thirdBounds",
            thirdBounds.left > secondBounds.left,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun chatEmojiPickerSheetRetainsMultiColumnIconLayoutAtLargeFontScaleOnTablet() {
        val smileys = EmojiDictionary.entriesForCategory(EmojiCategory.SMILEYS)
        val first = smileys[0]
        val fifth = smileys[4]

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalLinkpointWindowClass provides classifyLinkpointWindowClass(
                    widthDp = 1024f,
                    heightDp = 768f,
                    fontScale = 1.5f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ChatEmojiPickerSheet(
                        recentShortcodes = emptyList(),
                        onSelectEmoji = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstBounds = composeRule.onNodeWithTag("chat_emoji_cell_${first.shortcode}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val fifthBounds = composeRule.onNodeWithTag("chat_emoji_cell_${fifth.shortcode}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertEquals(
            "ChatEmojiPickerSheet must keep 5+ emoji icons per row on tablet at 1.5x font scale",
            firstBounds.top.value,
            fifthBounds.top.value,
            1f,
        )
        assertTrue(
            "Fifth emoji icon must sit to the right of the first on tablet at 1.5x font scale: first=$firstBounds, fifth=$fifthBounds",
            fifthBounds.left > firstBounds.left,
        )
    }
}
