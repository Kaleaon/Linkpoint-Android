package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.world.SavedMediaStoreSnapshot
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests verifying that migrated modal containers inside
 * [CommandPaletteSheetContent], [ProtectedFoldersSheet], [InventoryLandmarkInspectorSheet],
 * [SaveOutfitDialog], and [WorldMapPhotoMemorySheet] step away from the `surfaceContainerHigh`
 * modal host under Material 3 Expressive, preserve pack borders under High Contrast and
 * Brutalist packs, and retain all existing `testTag` nodes.
 */
@RunWith(RobolectricTestRunner::class)
class ModalThemedSurfaceSteppingRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000105")
    private val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000106")
    private val protectedFolderId = UUID.fromString("00000000-0000-4000-8000-0000000001a1")
    private val landmarkItemId = UUID.fromString("10000000-0000-4000-8000-000000000111")
    private val landmarkAssetId = UUID.fromString("20000000-0000-4000-8000-000000000111")
    private val parcelId = UUID.fromString("30000000-0000-4000-8000-000000000111")

    @Suppress("UNCHECKED_CAST")
    private fun setStateFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun modalHostsPublishHighTierAndThemedSurfaceStepsBadgeAndCardColors() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        var activePalette by mutableStateOf(lightPalette)

        var sheetTier: TonalSurfaceTier? = null
        var dialogTier: TonalSurfaceTier? = null
        var sheetBadgeColor: Color? = null
        var sheetCardColor: Color? = null
        var dialogCardColor: Color? = null
        var hostHighColor: Color? = null
        var expectedBadgeColor: Color? = null
        var expectedCardColor: Color? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = activePalette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Modal Tier Sheet",
                    ) {
                        val look = LocalLinkpointLook.current
                        val cs = MaterialTheme.colorScheme
                        val tier = LocalTonalContainerTier.current
                        assertEquals(CardStyle.TONAL, look.look.card)
                        sheetTier = tier
                        hostHighColor = cs.surfaceContainerHigh
                        expectedBadgeColor = look.sectionSurface
                        expectedCardColor = cs.surfaceContainer
                        sheetBadgeColor = resolveThemedSurfaceContainerColor(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = null,
                            parentTonalTier = tier,
                        )
                        sheetCardColor = resolveThemedSurfaceContainerColor(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = null,
                            parentTonalTier = tier,
                        )
                    }
                    ThemedDialog(
                        title = "Modal Tier Check",
                        onDismissRequest = {},
                        confirmButton = {},
                    ) {
                        val look = LocalLinkpointLook.current
                        val cs = MaterialTheme.colorScheme
                        val tier = LocalTonalContainerTier.current
                        dialogTier = tier
                        dialogCardColor = resolveThemedSurfaceContainerColor(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = null,
                            parentTonalTier = tier,
                        )
                    }
                }
            }
        }

        for (palette in listOf(lightPalette, darkPalette)) {
            activePalette = palette
            composeRule.waitForIdle()

            assertEquals("ThemedBottomSheet must publish HIGH tier", TonalSurfaceTier.HIGH, sheetTier)
            assertEquals("ThemedDialog must publish HIGH tier", TonalSurfaceTier.HIGH, dialogTier)
            assertEquals("BADGE role must step to look.sectionSurface (surfaceContainerLow)", expectedBadgeColor, sheetBadgeColor)
            assertEquals("CARD role in sheet must step to surfaceContainer", expectedCardColor, sheetCardColor)
            assertEquals("CARD role in dialog must step to surfaceContainer", expectedCardColor, dialogCardColor)

            val host = hostHighColor!!
            assertNotEquals("BADGE color must differ from surfaceContainerHigh host", host, sheetBadgeColor)
            assertNotEquals("CARD color must differ from surfaceContainerHigh host", host, sheetCardColor)
            assertTrue(
                "BADGE contrast against modal host must exceed 1.00:1",
                ColorContrast.contrastRatio(sheetBadgeColor!!, host) > 1.0,
            )
            assertTrue(
                "CARD contrast against modal host must exceed 1.00:1",
                ColorContrast.contrastRatio(sheetCardColor!!, host) > 1.0,
            )
        }
    }

    @Test
    fun highContrastAndBrutalistPacksProvideBordersForBadgeAndCardRoles() {
        val palette = Palettes.ALL.first { !it.light }
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeHighContrast by mutableStateOf(true)
        var badgeHasBorder = false
        var cardHasBorder = false

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
                highContrastOverride = activeHighContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val (_, badgePolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.BADGE,
                    parentTonalTier = TonalSurfaceTier.HIGH,
                )
                val (_, cardPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    parentTonalTier = TonalSurfaceTier.HIGH,
                )
                badgeHasBorder = badgePolicy.surfaceBorder != null
                cardHasBorder = cardPolicy.surfaceBorder != null
            }
        }

        val configs = listOf(
            LayoutPacks.M3_EXPRESSIVE to true,
            LayoutPacks.BRUTALIST to false,
        )
        for ((layoutPack, highContrast) in configs) {
            activePack = layoutPack
            activeHighContrast = highContrast
            composeRule.waitForIdle()

            assertTrue("${layoutPack.key} (highContrast=$highContrast) BADGE must provide border", badgeHasBorder)
            assertTrue("${layoutPack.key} (highContrast=$highContrast) CARD must provide border", cardHasBorder)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun commandPaletteSheet_preservesRoutineAndActionRowTestTagsAcrossPacks() {
        val routineId = BuiltInRoutines.ALL.first().id
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { !it.light },
                    layout = activePack,
                    highContrastOverride = activeHighContrast,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Command Palette",
                        scrollableBody = false,
                    ) {
                        CommandPaletteSheetContent(
                            routines = BuiltInRoutines.ALL.take(1),
                            toolPermissions = emptyMap(),
                            killSwitchEngaged = false,
                            pendingApprovals = emptyList(),
                            recentIds = listOf("tool:set_weather"),
                            canUndo = false,
                            dictationController = null,
                            onExecuteTool = { _, _ -> error("not invoked") },
                            onStartRoutine = { QuickRoutineStartResult.Started },
                            onDispatchShortcut = {},
                            onRecordRecent = {},
                            onResolveApproval = { _, _ -> },
                            onUndo = {},
                            onDismissSheet = {},
                        )
                    }
                }
            }
        }

        forEachTestTheme { layoutPack, highContrast ->
            activePack = layoutPack
            activeHighContrast = highContrast
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("command_palette_row_tool:set_weather").assertIsDisplayed()
            composeRule.onNodeWithTag("command_palette_row_routine:$routineId").assertIsDisplayed()
            composeRule.onNodeWithTag("command_palette_run_routine:$routineId", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun protectedFoldersSheet_preservesRowAndUnprotectTestTagsAcrossPacks() {
        val inv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                bodyPartsId to InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                protectedFolderId to InventoryFolder(protectedFolderId, bodyPartsId, "Mesh Bodies", -1, 1),
            ),
            loaded = setOf(rootId, bodyPartsId, protectedFolderId),
            userProtectedFolderIds = setOf(protectedFolderId),
        )
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { !it.light },
                    layout = activePack,
                    highContrastOverride = activeHighContrast,
                ) {
                    ProtectedFoldersSheet(
                        inv = inv,
                        onOpenFolder = {},
                        onUnprotectFolder = {},
                        onDismiss = {},
                    )
                }
            }
        }

        forEachTestTheme { layoutPack, highContrast ->
            activePack = layoutPack
            activeHighContrast = highContrast
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("protected_folder_row_$protectedFolderId").assertIsDisplayed()
            composeRule.onNodeWithTag("protected_folder_unprotect_$protectedFolderId").assertIsDisplayed()
        }
    }

    @Test
    fun inventoryLandmarkInspectorSheet_preservesSnapshotCardPlaceholderAndMaturityBadgeAcrossPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val landmarkItem = InventoryItem(
            id = landmarkItemId,
            parentId = landmarksFolderId,
            name = "Caledon Oxbridge",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = "Orientation courtyard",
            assetId = landmarkAssetId,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
            ),
            items = mapOf(landmarksFolderId to listOf(landmarkItem)),
            loaded = setOf(rootId, landmarksFolderId),
        )
        val resolved = ResolvedLandmark(
            itemId = landmarkItemId,
            assetId = landmarkAssetId,
            name = landmarkItem.name,
            description = landmarkItem.description,
            isFavorite = false,
            regionHandle = MapTiles.regionHandle(1000, 1001),
            regionName = "Caledon Oxbridge",
            gridX = 1000,
            gridY = 1001,
            localX = 128f,
            localY = 128f,
            localZ = 26f,
            status = ResolvedLandmark.Status.RESOLVED,
        )
        val parcelInfo = ParcelDirectoryInfo(
            parcelId = parcelId,
            ownerId = Messages.NULL_UUID,
            name = "Caledon Oxbridge Courtyard",
            description = "Campus landing point",
            actualArea = 16_384,
            billableArea = 16_384,
            flags = 0,
            globalX = 1000f * 256f + 128f,
            globalY = 1001f * 256f + 128f,
            globalZ = 26f,
            simName = "Caledon Oxbridge",
            snapshotId = Messages.NULL_UUID,
            dwell = 0f,
            salePrice = 0,
            auctionId = 0,
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolved))

        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { !it.light },
                    layout = activePack,
                    highContrastOverride = activeHighContrast,
                ) {
                    InventoryLandmarkInspectorSheet(
                        landmark = landmarkItem,
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        fetchLandmarkAssetOverride = { null },
                        resolveRemoteParcelIdOverride = { _, _, _, _, _ -> parcelId },
                        requestParcelInfoOverride = { parcelInfo },
                    )
                }
            }
        }

        forEachTestTheme { layoutPack, highContrast ->
            activePack = layoutPack
            activeHighContrast = highContrast
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_card").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_placeholder").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_landmark_inspector_maturity_badge").assertIsDisplayed()
        }
    }

    @Test
    fun saveOutfitDialog_preservesThumbnailPreviewAndFallbackTestTagsAcrossPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { !it.light },
                    layout = activePack,
                    highContrastOverride = activeHighContrast,
                ) {
                    SaveOutfitDialog(
                        host = host,
                        onDismiss = {},
                        onSave = { _, _ -> },
                        candidateThumbnail = null,
                    )
                }
            }
        }

        forEachTestTheme { layoutPack, highContrast ->
            activePack = layoutPack
            activeHighContrast = highContrast
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_outfit_thumbnail_preview").assertIsDisplayed()
            composeRule.onNodeWithTag("save_outfit_thumbnail_fallback").assertIsDisplayed()
        }
    }

    @Test
    fun worldMapPhotoMemorySheet_preservesPreviewBoxAndFallbackIconTestTagsAcrossPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val store = SnapshotJournalStore(app.filesDir.resolve("test_modal_stepping_photo_memory"))
        val _ = store.clearAllGrids()
        val scope = "agni_modal_stepping_photo_memory"
        val entry = store.recordSnapshotWithThumbnailBytes(
            accountScope = scope,
            saved = SavedMediaStoreSnapshot("snap.jpg", Uri.parse("content://media/external/images/media/777")),
            format = SnapshotFormat.JPEG,
            is360Panorama = false,
            metadata = SnapshotMetadata(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 26,
                gridX = 1000,
                gridY = 1000,
                includeLocation = true,
                capturedAt = Instant.ofEpochMilli(1_700_000_000_000L),
            ),
            thumbnailWebpBytes = null,
        )
        val pin = WorldMapPhotoMemoryLogic.groupByRegion(listOf(entry)).single()
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeHighContrast by mutableStateOf(false)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first { !it.light },
                        layout = activePack,
                        highContrastOverride = activeHighContrast,
                    ) {
                        WorldMapPhotoMemorySheet(
                            pin = pin,
                            accountScope = scope,
                            journalStore = store,
                            onTeleport = {},
                            onCopySlurl = {},
                            onRemoveEntry = {},
                            onDismiss = {},
                        )
                    }
                }
            }

            forEachTestTheme { layoutPack, highContrast ->
                activePack = layoutPack
                activeHighContrast = highContrast
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("world_map_photo_memory_preview_box").assertIsDisplayed()
                composeRule.onNodeWithTag("world_map_photo_memory_fallback_icon").assertIsDisplayed()
            }
        } finally {
            val _ = store.clearAllGrids()
        }
    }

    private fun forEachTestTheme(block: (LayoutPack, Boolean) -> Unit) {
        block(LayoutPacks.M3_EXPRESSIVE, false)
        block(LayoutPacks.M3_EXPRESSIVE, true)
        block(LayoutPacks.BRUTALIST, false)
    }
}
