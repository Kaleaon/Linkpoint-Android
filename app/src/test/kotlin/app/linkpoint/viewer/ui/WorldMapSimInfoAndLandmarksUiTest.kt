package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.net.MapItemType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionFlagKind
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class WorldMapSimInfoAndLandmarksUiTest {

    @Test
    fun densityAwareMinimumTileSizeEnforcesAtLeast24DpAndFloorPx() {
        // Low/medium density never drops below MIN_TILE_SIZE_PX (48f)
        assertEquals(WorldMapViewport.MIN_TILE_SIZE_PX, WorldMapViewport.minTileSizePxForDensity(1f), 0.01f)
        assertEquals(WorldMapViewport.MIN_TILE_SIZE_PX, WorldMapViewport.minTileSizePxForDensity(1.5f), 0.01f)
        assertEquals(WorldMapViewport.MIN_TILE_SIZE_PX, WorldMapViewport.minTileSizePxForDensity(2f), 0.01f)

        // High density (3x / 4x) scales with 24.dp so tiles remain >= 24.dp
        assertEquals(72f, WorldMapViewport.minTileSizePxForDensity(3f), 0.01f)
        assertEquals(96f, WorldMapViewport.minTileSizePxForDensity(4f), 0.01f)

        val vp = WorldMapViewport(1000.5f, 1000.5f, tileSizePx = 112f)
        val zoomedOut = vp.zoomBy(0.1f, minTileSizePx = WorldMapViewport.minTileSizePxForDensity(3f))
        assertEquals(72f, zoomedOut.tileSizePx, 0.01f)
    }

    @Test
    fun simInfoFormatterAggregatesRegionMetadataFlagsAndMapItems() {
        val currentHandle = MapTiles.regionHandle(1000, 1000)
        val remoteHandle = MapTiles.regionHandle(1005, 1002)
        val currentRegion = RegionInfo(
            name = "Home Sim",
            access = 13,
            handle = currentHandle,
            waterHeight = 20f,
        )
        val remoteBlock = MapBlockInfo(
            x = 1005,
            y = 1002,
            name = "Caledon Oxbridge",
            access = 21,
            regionFlags = 0x00000002L or 0x00020000L or 0x02000000L, // Allow Landmark, Direct TP, Voice
            waterHeight = 22,
            agents = 7,
            mapImageId = Messages.NULL_UUID,
        )
        val selected = MapTapResult.OnlineRegion(
            gridX = 1005,
            gridY = 1002,
            localX = 64f,
            localY = 192f,
            regionName = "Caledon Oxbridge",
            access = 21,
            regionHandle = remoteHandle,
        )
        val mapItems = mapOf(
            remoteHandle to mapOf(
                MapItemType.AGENT_LOCATIONS to listOf(
                    MapItemInfo(MapItemType.AGENT_LOCATIONS, 1005L * 256L + 50L, 1002L * 256L + 50L, UUID.randomUUID(), 5, 0, ""),
                    MapItemInfo(MapItemType.AGENT_LOCATIONS, 1005L * 256L + 80L, 1002L * 256L + 90L, UUID.randomUUID(), 4, 0, ""),
                ),
                MapItemType.TELEHUB to listOf(
                    MapItemInfo(MapItemType.TELEHUB, 1005L * 256L + 128L, 1002L * 256L + 128L, UUID.randomUUID(), 0, 0, "Oxbridge Hub"),
                ),
                MapItemType.PG_EVENT to listOf(
                    MapItemInfo(MapItemType.PG_EVENT, 1005L * 256L + 200L, 1002L * 256L + 100L, UUID.randomUUID(), 1700000000, 0, "Orientation"),
                ),
            ),
        )

        val snapshot = WorldMapSimInfoFormatter.buildSnapshot(
            selectedTarget = selected,
            currentRegion = currentRegion,
            agentLocalX = 128f,
            agentLocalY = 128f,
            agentLocalZ = 30f,
            nearbyCount = 2,
            mapBlocks = mapOf((1005 to 1002) to remoteBlock),
            mapItemsByRegion = mapItems,
        )

        assertEquals("Caledon Oxbridge", snapshot.regionName)
        assertEquals(1005, snapshot.gridX)
        assertEquals(1002, snapshot.gridY)
        assertFalse(snapshot.isCurrentRegion)
        assertTrue(snapshot.isOnline)
        assertEquals(RegionRatingKind.MODERATE, snapshot.maturityKind)
        // Agent dot count (5 + 4 = 9) > block.agents (7)
        assertEquals(9, snapshot.residentCount)
        assertEquals("22 m", snapshot.waterHeightLabel)
        assertTrue(RegionFlagKind.ALLOW_LANDMARK in snapshot.regionFlags)
        assertTrue(RegionFlagKind.DIRECT_TP in snapshot.regionFlags)
        assertTrue(RegionFlagKind.VOICE in snapshot.regionFlags)
        assertEquals(2, snapshot.agentDots.size)
        assertEquals(2, snapshot.mapItems.size)
        assertEquals(
            "secondlife://Caledon%20Oxbridge/64/192/30",
            WorldMapSimInfoFormatter.formatSlurl(snapshot),
        )
    }

    @Test
    fun landmarksLogicSortsFavoritesFirstFiltersAndProjectsVisiblePins() {
        val folderId = UUID.randomUUID()
        val favId = UUID.randomUUID()
        val regularId = UUID.randomUUID()
        val offscreenId = UUID.randomUUID()

        val favItem = InventoryItem(
            id = favId,
            parentId = folderId,
            name = "Zeta Club",
            assetType = 3,
            invType = 3,
            description = "Favorite spot",
            assetId = UUID.randomUUID(),
        )
        val regularItem = InventoryItem(
            id = regularId,
            parentId = folderId,
            name = "Alpha Plaza",
            assetType = 3,
            invType = 3,
            description = "Main square",
            assetId = UUID.randomUUID(),
        )
        val offscreenItem = InventoryItem(
            id = offscreenId,
            parentId = folderId,
            name = "Far Island",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val resolvedMap = mapOf(
            favId to ResolvedLandmark(
                itemId = favId,
                assetId = favItem.assetId,
                name = favItem.name,
                description = favItem.description,
                isFavorite = true,
                regionHandle = MapTiles.regionHandle(1000, 1000),
                regionName = "Ahern",
                gridX = 1000,
                gridY = 1000,
                localX = 128f,
                localY = 128f,
                localZ = 25f,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
            offscreenId to ResolvedLandmark(
                itemId = offscreenId,
                assetId = offscreenItem.assetId,
                name = offscreenItem.name,
                description = offscreenItem.description,
                isFavorite = false,
                regionHandle = MapTiles.regionHandle(5000, 5000),
                regionName = "Faraway",
                gridX = 5000,
                gridY = 5000,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
        )

        val display = WorldMapLandmarksLogic.buildDisplayList(
            resolved = resolvedMap,
            favorites = listOf(favItem),
            allLandmarks = listOf(regularItem, favItem, offscreenItem),
            inv = InventoryState(),
        )
        assertEquals(3, display.size)
        // Favorite ("Zeta Club") sorts before non-favorite ("Alpha Plaza")
        assertEquals(favId, display[0].itemId)
        assertEquals(regularId, display[1].itemId)
        assertEquals(ResolvedLandmark.Status.PENDING, display[1].status)

        val favOnly = WorldMapLandmarksLogic.filterLandmarks(display, query = "", favoritesOnly = true)
        assertEquals(1, favOnly.size)
        assertEquals(favId, favOnly.first().itemId)

        val byRegion = WorldMapLandmarksLogic.filterLandmarks(display, query = "ahern", favoritesOnly = false)
        assertEquals(1, byRegion.size)
        assertEquals(favId, byRegion.first().itemId)

        val visiblePins = WorldMapLandmarksLogic.visibleLandmarkPins(
            landmarks = display,
            bounds = GridBounds(minX = 995, maxX = 1005, minY = 995, maxY = 1005),
        )
        assertEquals(1, visiblePins.size)
        assertEquals(favId, visiblePins.first().itemId)
    }

    @Test
    fun buildDisplayListReflectsLiveRenamesAndDropsTrashedEntriesImmediately() {
        val folderId = UUID.randomUUID()
        val keptId = UUID.randomUUID()
        val deletedId = UUID.randomUUID()
        val keptAsset = UUID.randomUUID()

        val staleResolved = mapOf(
            keptId to ResolvedLandmark(
                itemId = keptId,
                assetId = keptAsset,
                name = "Old Name",
                description = "Old Description",
                isFavorite = false,
                regionHandle = MapTiles.regionHandle(1000, 1002),
                regionName = "Ahern",
                gridX = 1000,
                gridY = 1002,
                localX = 64f,
                localY = 96f,
                localZ = 28f,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
            deletedId to ResolvedLandmark(
                itemId = deletedId,
                assetId = UUID.randomUUID(),
                name = "Trashed Spot",
                description = "Should disappear",
                isFavorite = false,
                regionHandle = MapTiles.regionHandle(1001, 1001),
                regionName = "Morris",
                gridX = 1001,
                gridY = 1001,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
        )

        val renamedItem = InventoryItem(
            id = keptId,
            parentId = folderId,
            name = "Renamed Plaza",
            assetType = 3,
            invType = 3,
            description = "Updated description",
            assetId = keptAsset,
        )

        val display = WorldMapLandmarksLogic.buildDisplayList(
            resolved = staleResolved,
            favorites = emptyList(),
            allLandmarks = listOf(renamedItem),
            inv = InventoryState(),
        )

        assertEquals(1, display.size)
        val entry = display.single()
        assertEquals(keptId, entry.itemId)
        assertEquals("Renamed Plaza", entry.name)
        assertEquals("Updated description", entry.description)
        assertEquals("Ahern", entry.regionName)
        assertEquals(1000, entry.gridX)
        assertEquals(1002, entry.gridY)
        assertEquals(ResolvedLandmark.Status.RESOLVED, entry.status)
    }

    @Test
    fun mapRefreshBlocksButtonEnforces48DpTouchTargetWithCompactIcon() {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/MapScreen.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/MapScreen.kt"),
        )
        val mapScreenFile = candidates.first { it.exists() }
        val source = mapScreenFile.readText()
        val hudSection = source
            .substringAfter(""".testTag("map_grid_hud")""")
            .substringBefore(""".testTag("map_zoom_in")""")

        assertTrue(
            "map_refresh_blocks_button must enforce 48dp minWidth and minHeight",
            Regex(
                """\.defaultMinSize\(\s*minWidth\s*=\s*48\.dp,\s*minHeight\s*=\s*48\.dp,?\s*\)\s*\.testTag\("map_refresh_blocks_button"\)""",
            ).containsMatchIn(hudSection),
        )
        assertFalse(
            "map_refresh_blocks_button must not shrink IconButton touch target to 32.dp",
            Regex("""\.size\(32\.dp\)\s*\.testTag\("map_refresh_blocks_button"\)""").containsMatchIn(hudSection),
        )
        assertTrue(
            "map_refresh_blocks_button should keep its inner Refresh icon compact (16.dp)",
            hudSection.contains("LinkpointIcons.Action.Refresh") && hudSection.contains("Modifier.size(16.dp)"),
        )
    }

    @Test
    fun simInfoFormatterRespectsActiveOverlayLayersAndShowsLandForSale() {
        val handle = MapTiles.regionHandle(1005, 1002)
        val region = RegionInfo(name = "Caledon", access = 21, handle = handle, waterHeight = 20f)
        val mapItems = mapOf(
            handle to mapOf(
                MapItemType.INFOHUB to listOf(
                    MapItemInfo(MapItemType.INFOHUB, 1005L * 256L + 128L, 1002L * 256L + 128L, UUID.randomUUID(), 0, 0, "Caledon Hub"),
                ),
                MapItemType.LAND_FOR_SALE to listOf(
                    MapItemInfo(MapItemType.LAND_FOR_SALE, 1005L * 256L + 96L, 1002L * 256L + 160L, UUID.randomUUID(), 512, 1500, "Waterfront Parcel"),
                ),
                MapItemType.ADULT_LAND_FOR_SALE to listOf(
                    MapItemInfo(MapItemType.ADULT_LAND_FOR_SALE, 1005L * 256L + 64L, 1002L * 256L + 64L, UUID.randomUUID(), 1024, 3000, "Private Estate"),
                ),
                MapItemType.PG_EVENT to listOf(
                    MapItemInfo(MapItemType.PG_EVENT, 1005L * 256L + 200L, 1002L * 256L + 100L, UUID.randomUUID(), 1700000000, 0, "Tea Party"),
                ),
                MapItemType.MATURE_EVENT to listOf(
                    MapItemInfo(MapItemType.MATURE_EVENT, 1005L * 256L + 180L, 1002L * 256L + 120L, UUID.randomUUID(), 1700003600, 0, "Jazz Night"),
                ),
                MapItemType.ADULT_EVENT to listOf(
                    MapItemInfo(MapItemType.ADULT_EVENT, 1005L * 256L + 40L, 1002L * 256L + 40L, UUID.randomUUID(), 1700007200, 0, "Late Lounge"),
                ),
            ),
        )

        // Default layers: Infohub, Land for Sale, Adult Land for Sale, General Event, Moderate Event shown; Adult Event omitted
        val defaultSnapshot = WorldMapSimInfoFormatter.buildSnapshot(
            selectedTarget = null,
            currentRegion = region,
            agentLocalX = 128f,
            agentLocalY = 128f,
            agentLocalZ = 25f,
            nearbyCount = 0,
            mapBlocks = emptyMap(),
            mapItemsByRegion = mapItems,
            overlayLayers = WorldMapOverlayLayers.DEFAULT,
        )
        val defaultTypes = defaultSnapshot.mapItems.map { it.itemType }.toSet()
        assertTrue(MapItemType.INFOHUB in defaultTypes)
        assertTrue(MapItemType.LAND_FOR_SALE in defaultTypes)
        assertTrue(MapItemType.ADULT_LAND_FOR_SALE in defaultTypes)
        assertTrue(MapItemType.PG_EVENT in defaultTypes)
        assertTrue(MapItemType.MATURE_EVENT in defaultTypes)
        assertFalse("Adult events should be omitted by default", MapItemType.ADULT_EVENT in defaultTypes)

        // Land-for-sale only filter omits hubs and events while keeping land listings
        val landOnlyLayers = WorldMapOverlayLayers(
            showPeople = false,
            showInfohubs = false,
            showLandForSale = true,
            showGeneralEvents = false,
            showModerateEvents = false,
            showAdultEvents = false,
        )
        val landOnlySnapshot = WorldMapSimInfoFormatter.buildSnapshot(
            selectedTarget = null,
            currentRegion = region,
            agentLocalX = 128f,
            agentLocalY = 128f,
            agentLocalZ = 25f,
            nearbyCount = 0,
            mapBlocks = emptyMap(),
            mapItemsByRegion = mapItems,
            overlayLayers = landOnlyLayers,
        )
        assertEquals(
            setOf(MapItemType.LAND_FOR_SALE, MapItemType.ADULT_LAND_FOR_SALE),
            landOnlySnapshot.mapItems.map { it.itemType }.toSet(),
        )
    }

    @Test
    fun allSixWorldMapOverlayLayerKeysAreRegisteredUnderGridsNavigationInPrefsKeyRegistry() {
        val keys = listOf(
            Prefs.KEY_WORLD_MAP_SHOW_PEOPLE,
            Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS,
            Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE,
            Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS,
            Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS,
            Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS,
        )
        for (key in keys) {
            assertFalse("Key '$key' must not be excluded", PrefsKeyRegistry.isExcludedKey(key))
            val resolved = PrefsKeyRegistry.resolve(key)
            assertNotNull("Key '$key' must be registered in PrefsKeyRegistry", resolved)
            assertEquals(SettingsCategory.GRIDS_NAVIGATION, resolved!!.category)
            assertEquals(PrefValueType.BOOLEAN, resolved.valueType)
        }
    }

    @Test
    fun worldMapSimInfoCardAndBadgeResolveAeroCardAndChipShapesWithoutHardcodedBorderOverride() {
        val aero = LayoutPacks.FRUTIGER_AERO
        val palette = Palettes.ALL.first { it.key == "aero" }
        val cs = buildLinkpointColorScheme(palette, aero)
        val extra = buildLinkpointExtraColors(palette, aero)
        val look = LookResolver.resolve(aero, cs, extra)

        assertEquals(SurfaceTreatment.GLOSS, look.surfaceTreatment)

        val (cardStyle, cardPolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = true,
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainer,
            contentColor = null,
            border = null,
            borderColor = null,
            useDefaultBorder = true,
            tonalElevation = null,
            shadowElevation = null,
            allowSurfaceTreatment = true,
        )
        assertEquals(look.cardShape, cardStyle.shape)
        assertTrue(
            "WorldMapSimInfoCard under Frutiger Aero should use shader backdrop when glass is enabled",
            cardPolicy.useShaderBackdrop,
        )

        val (badgeStyle, badgePolicy) = resolveThemedSurfacePolicy(
            look = look,
            colorScheme = cs,
            glassEnabled = true,
            role = ThemedSurfaceRole.BADGE,
            shape = look.chipShape,
            containerColor = cs.secondaryContainer,
            contentColor = cs.onSecondaryContainer,
            border = null,
            borderColor = null,
            useDefaultBorder = false,
            tonalElevation = null,
            shadowElevation = null,
            allowSurfaceTreatment = true,
        )
        assertEquals(look.chipShape, badgeStyle.shape)
        assertEquals(null, badgePolicy.surfaceBorder)
    }

    @Test
    fun buildDisplayListWithDanglingFavoriteLinkLeavesItemIndexUninitializedAndPreservesOrderAndDedup() {
        val rootId = UUID(0L, 1L)
        val landmarksFolderId = UUID(0L, 2L)
        val favoritesFolderId = UUID(0L, 3L)
        val libraryRootId = UUID(0L, 4L)
        val libraryLandmarksId = UUID(0L, 5L)
        val clutterFolderId = UUID(0L, 6L)

        val directAlpha = InventoryItem(
            id = UUID(1L, 1L),
            parentId = landmarksFolderId,
            name = "Alpha Bay",
            assetType = 3,
            invType = 3,
            description = "Alpha",
            assetId = UUID(2L, 1L),
        )
        val directBeta = InventoryItem(
            id = UUID(1L, 2L),
            parentId = landmarksFolderId,
            name = "Beta Harbor",
            assetType = 3,
            invType = 3,
            description = "Beta",
            assetId = UUID(2L, 2L),
        )
        val libraryLm = InventoryItem(
            id = UUID(1L, 3L),
            parentId = libraryLandmarksId,
            name = "Library Welcome",
            assetType = 3,
            invType = 3,
            description = "Read-only",
            assetId = UUID(2L, 3L),
        )
        val resolvedFavLink = InventoryItem(
            id = UUID(3L, 1L),
            parentId = favoritesFolderId,
            name = "Zeta Favorite Link",
            assetType = 24,
            invType = 3,
            description = "Linked to Beta",
            assetId = directBeta.id,
        )
        val danglingFavLink = InventoryItem(
            id = UUID(3L, 2L),
            parentId = favoritesFolderId,
            name = "Aardvark Dangling Link",
            assetType = 24,
            invType = 3,
            description = "Unloaded target",
            assetId = UUID(999L, 999L),
        )
        val nonLandmarks = (1..5_000).map { idx ->
            InventoryItem(
                id = UUID(10L, idx.toLong()),
                parentId = clutterFolderId,
                name = "Clutter $idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID(20L, idx.toLong()),
            )
        }

        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
                favoritesFolderId to InventoryFolder(favoritesFolderId, rootId, "Favorites", 23, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                libraryLandmarksId to InventoryFolder(libraryLandmarksId, libraryRootId, "Library Landmarks", 3, 1),
                clutterFolderId to InventoryFolder(clutterFolderId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(
                landmarksFolderId to listOf(directAlpha, directBeta),
                favoritesFolderId to listOf(resolvedFavLink, danglingFavLink),
                libraryLandmarksId to listOf(libraryLm),
                clutterFolderId to nonLandmarks,
            ),
            loaded = setOf(rootId, landmarksFolderId, favoritesFolderId, libraryRootId, libraryLandmarksId, clutterFolderId),
        )

        val resolvedMap = mapOf(
            directBeta.id to ResolvedLandmark(
                itemId = directBeta.id,
                assetId = directBeta.assetId,
                name = directBeta.name,
                description = directBeta.description,
                isFavorite = false,
                regionHandle = MapTiles.regionHandle(1000, 1000),
                regionName = "Ahern",
                gridX = 1000,
                gridY = 1000,
                status = ResolvedLandmark.Status.RESOLVED,
            ),
        )

        val display = WorldMapLandmarksLogic.buildDisplayList(
            resolved = resolvedMap,
            favorites = listOf(resolvedFavLink, danglingFavLink),
            // Include duplicates of resolvedFavLink and danglingFavLink in allLandmarks to verify dedup
            allLandmarks = listOf(directBeta, libraryLm, resolvedFavLink, directAlpha, danglingFavLink),
            inv = inv,
        )

        assertFalse(
            "buildDisplayList with dangling favorite AT_LINK must leave InventoryState.itemById uninitialized",
            inv.isItemByIdInitialized(),
        )
        assertEquals(5, display.size)
        // Favorites sort first in locale order, followed by non-favorites in locale order
        assertEquals(
            listOf(
                danglingFavLink.id,
                resolvedFavLink.id,
                directAlpha.id,
                directBeta.id,
                libraryLm.id,
            ),
            display.map { it.itemId },
        )
        assertTrue(display[0].isFavorite)
        assertTrue(display[1].isFavorite)
        assertFalse(display[2].isFavorite)
        assertEquals(ResolvedLandmark.Status.RESOLVED, display[1].status)
        assertEquals(directBeta.assetId, display[1].assetId)
        assertEquals(ResolvedLandmark.Status.PENDING, display[0].status)

        // Landmark lookups and mutability checks must also leave itemById uninitialized
        assertEquals(danglingFavLink, inv.findLandmarkItem(danglingFavLink.id))
        assertEquals(libraryLm, inv.findLandmarkItem(libraryLm.id))
        assertTrue(PlacesUiLogic.canMutateLandmark(danglingFavLink, inv))
        assertTrue(PlacesUiLogic.canMutateLandmark(resolvedFavLink, inv))
        assertFalse(PlacesUiLogic.canMutateLandmark(libraryLm, inv))
        assertFalse(
            "findLandmarkItem and PlacesUiLogic.canMutateLandmark must leave InventoryState.itemById uninitialized",
            inv.isItemByIdInitialized(),
        )
    }
}
