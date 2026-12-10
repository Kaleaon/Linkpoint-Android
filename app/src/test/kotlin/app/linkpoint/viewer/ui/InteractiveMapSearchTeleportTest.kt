package app.linkpoint.viewer.ui

import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractiveMapSearchTeleportTest {

    private fun readRepoFile(relPath: String): String {
        val candidates = listOf(
            File(relPath),
            File("app", relPath),
            File("..", relPath),
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun worldMapViewportMapsScreenCoordinatesToGridAndBack() {
        val viewport = WorldMapViewport(centerGridX = 1000.5f, centerGridY = 1000.5f, tileSizePx = 100f)
        val width = 400f
        val height = 400f

        // Center of canvas maps back to viewport center
        val (cx, cy) = viewport.screenToGrid(200f, 200f, width, height)
        assertEquals(1000.5f, cx, 0.001f)
        assertEquals(1000.5f, cy, 0.001f)

        // 100px right = +1 grid X (East); 100px up = +1 grid Y (North)
        val (ex, ny) = viewport.screenToGrid(300f, 100f, width, height)
        assertEquals(1001.5f, ex, 0.001f)
        assertEquals(1001.5f, ny, 0.001f)

        val screen = viewport.gridToScreen(1001.5f, 1001.5f, width, height)
        assertEquals(300f, screen.x, 0.001f)
        assertEquals(100f, screen.y, 0.001f)
    }

    @Test
    fun worldMapViewportPanZoomAndVisibleBoundsWorkCorrectly() {
        val start = WorldMapViewport(centerGridX = 1000.5f, centerGridY = 1000.5f, tileSizePx = 100f)
        // Dragging finger right by 100px moves map East content right, so viewport center moves West (-1)
        val panned = start.panByPixels(100f, -50f)
        assertEquals(999.5f, panned.centerGridX, 0.001f)
        assertEquals(1000.0f, panned.centerGridY, 0.001f)

        val stepped = start.panByRegions(dx = 2f, dy = -1f)
        assertEquals(1002.5f, stepped.centerGridX, 0.001f)
        assertEquals(999.5f, stepped.centerGridY, 0.001f)

        val zoomedIn = start.zoomBy(10f)
        assertEquals(WorldMapViewport.MAX_TILE_SIZE_PX, zoomedIn.tileSizePx, 0.001f)
        val zoomedOut = start.zoomBy(0.01f)
        assertEquals(WorldMapViewport.MIN_TILE_SIZE_PX, zoomedOut.tileSizePx, 0.001f)

        val bounds = start.visibleGridBounds(widthPx = 300f, heightPx = 300f, paddingTiles = 1)
        assertEquals(998, bounds.minX)
        assertEquals(1003, bounds.maxX)
        assertEquals(998, bounds.minY)
        assertEquals(1003, bounds.maxY)
    }

    @Test
    fun worldMapViewportBlocksOfflineWaterTapsAndResolvesOnlineRegions() {
        val viewport = WorldMapViewport(centerGridX = 1000.5f, centerGridY = 1000.5f, tileSizePx = 100f)
        val blocks = mapOf(
            (1000 to 1000) to MapBlockInfo(1000, 1000, "Linkpoint Local", access = 13, regionFlags = 0L, waterHeight = 20, agents = 1, mapImageId = app.linkpoint.core.net.Messages.NULL_UUID),
            (1001 to 1000) to MapBlockInfo(1001, 1000, "Neighbor East", access = 21, regionFlags = 0L, waterHeight = 20, agents = 4, mapImageId = app.linkpoint.core.net.Messages.NULL_UUID),
            (999 to 1000) to MapBlockInfo(999, 1000, "Down Sim", access = 254, regionFlags = 0L, waterHeight = 20, agents = 0, mapImageId = app.linkpoint.core.net.Messages.NULL_UUID),
        )

        // Tap center of neighbor East (1001, 1000)
        val eastHit = viewport.resolveTap(
            tapX = 300f,
            tapY = 200f,
            widthPx = 400f,
            heightPx = 400f,
            blocks = blocks,
            currentGridX = 1000,
            currentGridY = 1000,
            currentRegionName = "Linkpoint Local",
            currentAccess = 13,
        )
        assertTrue(eastHit is MapTapResult.OnlineRegion)
        val online = eastHit as MapTapResult.OnlineRegion
        assertEquals(1001, online.gridX)
        assertEquals(1000, online.gridY)
        assertEquals("Neighbor East", online.regionName)
        assertEquals(128f, online.localX, 0.5f)
        assertEquals(128f, online.localY, 0.5f)
        assertEquals(MapTiles.regionHandle(1001, 1000), online.regionHandle)

        // Tap offline region (999, 1000) -> OfflineWater
        val offlineHit = viewport.resolveTap(
            tapX = 100f,
            tapY = 200f,
            widthPx = 400f,
            heightPx = 400f,
            blocks = blocks,
            currentGridX = 1000,
            currentGridY = 1000,
            currentRegionName = "Linkpoint Local",
            currentAccess = 13,
        )
        assertTrue(offlineHit is MapTapResult.OfflineWater)

        // Tap unknown water tile (1000, 1001) -> OfflineWater
        val waterHit = viewport.resolveTap(
            tapX = 200f,
            tapY = 100f,
            widthPx = 400f,
            heightPx = 400f,
            blocks = blocks,
            currentGridX = 1000,
            currentGridY = 1000,
            currentRegionName = "Linkpoint Local",
            currentAccess = 13,
        )
        assertTrue(waterHit is MapTapResult.OfflineWater)
    }

    @Test
    fun mapTileLruCacheEvictsLeastRecentlyUsedEntries() {
        val cache = MapTileBitmapLruCache<String>(maxEntries = 3)
        cache.put("a", "1")
        cache.put("b", "2")
        cache.put("c", "3")
        // Touch "a" so "b" becomes least recently used
        assertEquals("1", cache.get("a"))
        cache.put("d", "4")
        assertEquals(3, cache.size())
        assertNull(cache.get("b"))
        assertEquals("1", cache.get("a"))
        assertEquals("3", cache.get("c"))
        assertEquals("4", cache.get("d"))
    }

    @Test
    fun mapAndRadarNeverHardcodeSecondLifeMapServerHost() {
        val mapTilesSrc = readRepoFile("core/src/main/kotlin/app/linkpoint/core/tools/MapTiles.kt")
        val mapScreenSrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/MapScreen.kt")
        val peopleScreensSrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/PeopleScreens.kt")

        assertFalse("MapTiles.kt must not hardcode map.secondlife.com", mapTilesSrc.contains("map.secondlife.com"))
        assertFalse("MapScreen.kt must not hardcode map.secondlife.com", mapScreenSrc.contains("map.secondlife.com"))
        assertFalse("PeopleScreens.kt must not hardcode map.secondlife.com", peopleScreensSrc.contains("map.secondlife.com"))
    }

    @Test
    fun gridSearchResolvesPlacesEventsAndGroupsThroughProtocolInspectors() {
        val searchSrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/GridSearchScreen.kt")
        assertTrue("Places must resolve ParcelInfoRequest", searchSrc.contains("requestParcelInfo("))
        assertTrue("Events must resolve EventInfoRequest", searchSrc.contains("requestEventInfo("))
        assertTrue("Groups must resolve GroupProfileRequest", searchSrc.contains("requestGroupProfileAsync("))
        assertTrue("Groups must support JoinGroupRequest", searchSrc.contains("joinGroup("))
        assertTrue("Search teleports must use teleportByRegionHandle", searchSrc.contains("teleportByRegionHandle("))
        assertFalse("Places must not teleport using parcel title as region name", searchSrc.contains("session.teleport(p.name)"))
    }

    @Test
    fun slashTeleportCoroutineGuardsFailuresWithRunCatchingAndSystemNotice() {
        val chatBarSrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatBar.kt")
        assertTrue("Slash /tp must guard coroutine with runCatching", chatBarSrc.contains("runCatching {"))
        assertTrue("Slash /tp must log failure via appendSystemMessage", chatBarSrc.contains("session.appendSystemMessage("))
    }
}
