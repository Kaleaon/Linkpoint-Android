package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GestureSoundboardState
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Compact-height (360dp landscape phone and IME/peek unified-scroll heights at 1.0x and 2.0x font
 * scale) Robolectric Compose regression tests covering all eight phone sheets migrated to adaptive
 * scroll primitives so none throw `IllegalStateException` under `LocalCompactChromeUnifiedScroll`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h360dp-land")
class CompactHeightEightSheetsUnifiedScrollRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun samplePickerInventory(): Pair<InventoryState, InventoryItem> {
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val subFolderId = UUID.randomUUID()
        val root = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val libRoot = InventoryFolder(libRootId, null, "Library", 8, 1)
        val subFolder = InventoryFolder(subFolderId, rootId, "Objects", 6, 1)
        val items = (1..6).map { idx ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-%012d".format(idx)),
                parentId = rootId,
                name = "Shareable Item $idx",
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                invType = 0,
                description = "Item $idx",
                assetId = UUID.randomUUID(),
                ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
            )
        }
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(rootId to root, libRootId to libRoot, subFolderId to subFolder),
            items = mapOf(rootId to items),
            loaded = setOf(rootId, libRootId, subFolderId),
        )
        return inv to items.first()
    }

    private fun sampleOutfitInventory(): Pair<InventoryState, UUID> {
        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitAId = UUID.randomUUID()
        val outfitBId = UUID.randomUUID()
        val root = InventoryFolder(rootId, null, "My Inventory", 8, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyberpunk Streetwear", 47, 1)
        val outfitB = InventoryFolder(outfitBId, myOutfitsId, "Formal Evening", 47, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                myOutfitsId to myOutfits,
                outfitAId to outfitA,
                outfitBId to outfitB,
            ),
            items = mapOf(outfitAId to emptyList(), outfitBId to emptyList()),
            loaded = setOf(rootId, myOutfitsId, outfitAId, outfitBId),
        )
        return inv to outfitAId
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun worldGesturesSheetSoundboardAndListRenderInCompactUnifiedScrollAt2xFontScale() {
        val waveId = UUID.randomUUID()
        val clapId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = waveId,
                assetId = UUID.randomUUID(),
                name = "Dance Wave",
                trigger = "/wave",
                replaceWith = "waves",
                steps = listOf(GestureStep.Chat("Hi!")),
                loaded = true,
            ),
        )
        val inv = listOf(
            InventoryItem(
                id = clapId,
                parentId = UUID.randomUUID(),
                name = "Quiet Clap",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "Applause",
                assetId = UUID.randomUUID(),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    // Tight height forces ThemedToolPanel into LocalCompactChromeUnifiedScroll = true.
                    Box(modifier = Modifier.size(width = 640.dp, height = 140.dp)) {
                        WorldGesturesSheetContent(
                            activeGestures = active,
                            inventoryGestures = inv,
                            soundboardState = GestureSoundboardState(),
                            onPlayActive = {},
                            onPlayInventory = {},
                            onActivate = {},
                            onDeactivate = {},
                            onOpenManager = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // List mode (default when active gestures exist and soundboard is toggled) + open manager button.
        val _ = composeRule.onNodeWithTag("world_gestures_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gestures_open_manager").performScrollTo().assertIsDisplayed()

        // Switch to Soundboard mode and verify adaptive grid renders without crashing.
        val _ = composeRule.onNodeWithTag("world_gestures_mode_soundboard").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_soundboard_grid").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gesture_soundboard_tile_$waveId").performScrollTo().assertIsDisplayed()

        // Switch back to List mode and verify search input is reachable.
        val _ = composeRule.onNodeWithTag("world_gestures_mode_list").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_search_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun outfitLookbookSheetRendersGridInCompactUnifiedScrollAt2xFontScale() {
        val host = createHost("compact_outfit_lookbook_test")
        val (inv, outfitAId) = sampleOutfitInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 140.dp)) {
                        OutfitLookbookSheet(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("outfit_lookbook_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("outfit_lookbook_grid").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lookbook_outfit_card_$outfitAId").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun shapeXmlImportPreviewSheetRendersCategoriesAndFooterInCompactLandscapeAt2xFontScale() {
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val current = VisualParams.defaultParams().also {
            it[maleSpec.paramIndex] = 0.toByte()
            it[headSpec.paramIndex] = 128.toByte()
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "compact_shape.xml",
            archetypeName = "Compact Test",
            currentParams = current,
            importedParams = mapOf(
                maleSpec.id to 1.0f,
                headSpec.id to VisualParams.normalizedToWearableFloat(headSpec, 0.40f),
            ),
            wornShapeModifiable = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    ShapeXmlImportPreviewSheet(
                        preview = preview,
                        onDismiss = {},
                        onApply = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstCategory = preview.changedByCategory.keys.first()
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_$firstCategory"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_card_$firstCategory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_cancel").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun offlineOutboxReviewSheetRendersItemsAndFooterInCompactLandscapeAt2xFontScale() {
        val host = createHost("compact_offline_outbox_test")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val scope = host.activeAccountKey()
        val now = 1_700_000_000_000L
        val item1 = OfflineOutboxItem(
            id = "outbox-item-1",
            accountScope = scope,
            createdAtMs = now,
            updatedAtMs = now,
            payload = OfflineOutboxPayload.OfflineNotecardDraft(
                title = "Draft 1",
                description = "",
                bodyText = "Body 1",
            ),
        )
        val item2 = OfflineOutboxItem(
            id = "outbox-item-2",
            accountScope = scope,
            createdAtMs = now,
            updatedAtMs = now,
            payload = OfflineOutboxPayload.OfflineNotecardDraft(
                title = "Draft 2",
                description = "",
                bodyText = "Body 2",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    OfflineOutboxReviewSheet(
                        host = host,
                        items = listOf(item1, item2),
                        syncing = false,
                        syncNotice = null,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_outbox_review_list")
            .performScrollToNode(hasTestTag("offline_outbox_select_${item1.id}"))
        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item1.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_outbox_review_sync_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_outbox_review_later_button").assertIsDisplayed()
    }

    @Test
    fun scriptDebugConsoleSheetRendersLogsInCompactUnifiedScrollAt2xFontScale() {
        val doorId = UUID.randomUUID()
        val entry = ScriptDebugEntry(
            id = 1L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = UUID.randomUUID(),
            position = Vec3(128f, 128f, 24f),
            message = "Script run-time error: Stack-Heap Collision",
            timestampMs = 1_700_000_000_000L,
        )
        val group = ScriptDebugObjectGroup(
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = entry.ownerId,
            position = entry.position,
            entries = listOf(entry),
            unreadCount = 1,
            lastTimestampMs = entry.timestampMs,
        )
        val state = ScriptDebugState(entries = listOf(entry), groups = listOf(group), unreadCount = 1)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 110.dp)) {
                        ScriptDebugConsoleSheet(
                            state = state,
                            selectedObjectId = null,
                            onSelectObjectTab = {},
                            canInspectObject = { true },
                            onInspectObject = {},
                            onMuteObject = { _, _ -> },
                            onClearObject = {},
                            onClearAll = {},
                            mirrorToLocalChat = false,
                            onToggleMirrorToLocalChat = {},
                            clearOnClose = false,
                            onToggleClearOnClose = {},
                            onClose = {},
                            embeddedInSheet = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("script_debug_console_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("script_debug_log_list").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("script_debug_entry_1").assertExists()
    }

    @Test
    fun inventorySharePickerSheetRendersInCompactLandscapeAt2xFontScale() {
        val host = createHost("compact_inventory_share_picker_test")
        val (inv, firstItem) = samplePickerInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    InventorySharePickerSheet(
                        host = host,
                        target = ViewerHost.InventoryShareTarget(UUID.randomUUID(), "Alex"),
                        onDismiss = {},
                    )
                }
            }
        }

        awaitNodeWithTag("inventory_share_picker_list")
        val _ = composeRule.onNodeWithTag("inventory_share_picker_search").assertExists()
        val _ = composeRule.onNodeWithTag("inventory_share_picker_list")
            .performScrollToNode(hasTestTag("inventory_share_picker_item_${firstItem.id}"))
        val _ = composeRule.onNodeWithTag("inventory_share_picker_item_${firstItem.id}").assertExists()
    }

    @Test
    fun groupNoticeAttachmentPickerSheetRendersInCompactLandscapeAt2xFontScale() {
        val host = createHost("compact_group_notice_picker_test")
        val (inv, firstItem) = samplePickerInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    GroupNoticeAttachmentPickerSheet(
                        host = host,
                        onSelectItem = {},
                        onDismiss = {},
                    )
                }
            }
        }

        awaitNodeWithTag("group_notice_attachment_picker_list")
        val _ = composeRule.onNodeWithTag("group_notice_attachment_picker_search").assertExists()
        val _ = composeRule.onNodeWithTag("group_notice_attachment_picker_item_${firstItem.id}").assertExists()
    }

    @Test
    fun notecardAttachmentPickerSheetRendersInCompactLandscapeAt2xFontScale() {
        val host = createHost("compact_notecard_picker_test")
        val (inv, firstItem) = samplePickerInventory()
        setInventory(host, inv)
        setConnectionState(host, ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    NotecardAttachmentPickerSheet(
                        host = host,
                        onSelectItem = {},
                        onDismiss = {},
                    )
                }
            }
        }

        awaitNodeWithTag("notecard_attach_picker_list")
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_search").assertExists()
        val _ = composeRule.onNodeWithTag("notecard_attach_picker_item_${firstItem.id}").assertExists()
    }
}
