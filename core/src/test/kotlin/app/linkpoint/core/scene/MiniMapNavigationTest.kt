package app.linkpoint.core.scene

import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelOverlayFlags
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.net.GridServerLimits
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.UUID
import kotlin.math.PI

class MiniMapNavigationTest {

    @Test
    fun resolveChatRangesUsesDefaultsWhenLimitsMissingOrInvalid() {
        val defaultRanges = MiniMapNavigation.resolveChatRanges(null)
        assertEquals(10f, defaultRanges.whisperMeters, 1e-4f)
        assertEquals(20f, defaultRanges.sayMeters, 1e-4f)
        assertEquals(100f, defaultRanges.shoutMeters, 1e-4f)

        val invalidRanges = MiniMapNavigation.resolveChatRanges(
            GridServerLimits(
                whisperRange = 0f,
                sayRange = -5f,
                shoutRange = Float.NaN,
            ),
        )
        assertEquals(10f, invalidRanges.whisperMeters, 1e-4f)
        assertEquals(20f, invalidRanges.sayMeters, 1e-4f)
        assertEquals(100f, invalidRanges.shoutMeters, 1e-4f)
    }

    @Test
    fun resolveChatRangesAndMetersToPixelsScaleAccuratelyAcrossZooms() {
        val customRanges = MiniMapNavigation.resolveChatRanges(
            GridServerLimits(
                whisperRange = 12f,
                sayRange = 30f,
                shoutRange = 120f,
            ),
        )
        assertEquals(12f, customRanges.whisperMeters, 1e-4f)
        assertEquals(30f, customRanges.sayMeters, 1e-4f)
        assertEquals(120f, customRanges.shoutMeters, 1e-4f)

        val canvasPx = 160f
        // CLOSE_48M (48m span): 12m -> 40px, 30m -> 100px, 120m -> 400px
        assertEquals(40f, MiniMapNavigation.metersToPixels(customRanges.whisperMeters, canvasPx, MiniMapZoom.CLOSE_48M), 1e-3f)
        assertEquals(100f, MiniMapNavigation.metersToPixels(customRanges.sayMeters, canvasPx, MiniMapZoom.CLOSE_48M), 1e-3f)
        assertEquals(400f, MiniMapNavigation.metersToPixels(customRanges.shoutMeters, canvasPx, MiniMapZoom.CLOSE_48M), 1e-3f)

        // STANDARD_128M (128m span): 10m -> 12.5px, 20m -> 25px, 100m -> 125px
        assertEquals(12.5f, MiniMapNavigation.metersToPixels(10f, canvasPx, MiniMapZoom.STANDARD_128M), 1e-3f)
        assertEquals(25f, MiniMapNavigation.metersToPixels(20f, canvasPx, MiniMapZoom.STANDARD_128M), 1e-3f)
        assertEquals(125f, MiniMapNavigation.metersToPixels(100f, canvasPx, MiniMapZoom.STANDARD_128M), 1e-3f)

        // REGION_256M (256m span): 10m -> 6.25px, 20m -> 12.5px, 100m -> 62.5px
        assertEquals(6.25f, MiniMapNavigation.metersToPixels(10f, canvasPx, MiniMapZoom.REGION_256M), 1e-3f)
        assertEquals(12.5f, MiniMapNavigation.metersToPixels(20f, canvasPx, MiniMapZoom.REGION_256M), 1e-3f)
        assertEquals(62.5f, MiniMapNavigation.metersToPixels(100f, canvasPx, MiniMapZoom.REGION_256M), 1e-3f)
    }

    @Test
    fun applyDragPanMovesViewportInLockstepForNorthUpAndRotatedCameraModes() {
        val self = Vec3(128f, 128f, 25f)
        val canvasPx = 160f

        // North-up: dragging right by 40px (quarter of 128m = 32m) pulls map East so center moves West (-32m)
        val (panXNorth, panYNorth) = MiniMapNavigation.applyDragPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            dragDeltaPxX = 40f,
            dragDeltaPxY = 20f,
            canvasWidthPx = canvasPx,
            canvasHeightPx = canvasPx,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(-32f, panXNorth, 1e-3f)
        assertEquals(16f, panYNorth, 1e-3f)

        // Camera-up facing East (yaw = 0): forward is +X (East), right is -Y (South).
        // Dragging down by 40px (+32m along forward) shifts viewport center +32m East (+X).
        // Dragging right by 40px (-32m along right) shifts viewport center +32m North (+Y).
        val (panXEast, panYEast) = MiniMapNavigation.applyDragPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            dragDeltaPxX = 40f,
            dragDeltaPxY = 40f,
            canvasWidthPx = canvasPx,
            canvasHeightPx = canvasPx,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = 0f,
        )
        assertEquals(32f, panXEast, 1e-3f)
        assertEquals(32f, panYEast, 1e-3f)

        // Verify lockstep: a world point dragged by (dragDeltaPxX, dragDeltaPxY) shifts on screen by exact delta!
        val yaw = (PI / 3.0).toFloat()
        val worldPtX = 140f
        val worldPtY = 115f
        val (u0, v0) = MiniMapNavigation.projectToNormalized(
            worldX = worldPtX,
            worldY = worldPtY,
            centerX = self.x,
            centerY = self.y,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        val dragX = 24f
        val dragY = -16f
        val (panXRot, panYRot) = MiniMapNavigation.applyDragPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            dragDeltaPxX = dragX,
            dragDeltaPxY = dragY,
            canvasWidthPx = canvasPx,
            canvasHeightPx = canvasPx,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        val (vcX, vcY) = MiniMapNavigation.viewportCenter(self, panXRot, panYRot)
        val (u1, v1) = MiniMapNavigation.projectToNormalized(
            worldX = worldPtX,
            worldY = worldPtY,
            centerX = vcX,
            centerY = vcY,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        assertEquals(dragX, (u1 - u0) * canvasPx, 1e-2f)
        assertEquals(dragY, (v1 - v0) * canvasPx, 1e-2f)
    }

    @Test
    fun applyDragPanAndViewportCenterClampToRegionBounds() {
        val self = Vec3(240f, 12f, 25f)
        val (panXMax, panYMin) = MiniMapNavigation.applyDragPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            dragDeltaPxX = -500f,
            dragDeltaPxY = -500f,
            canvasWidthPx = 160f,
            canvasHeightPx = 160f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        val (clampedX, clampedY) = MiniMapNavigation.viewportCenter(self, panXMax, panYMin)
        assertEquals(256f, clampedX, 1e-4f)
        assertEquals(0f, clampedY, 1e-4f)
        assertEquals(16f, panXMax, 1e-4f)
        assertEquals(-12f, panYMin, 1e-4f)
    }

    @Test
    fun applyStepPanStepsByQuarterSpanAcrossZoomsAndRotatesWithCamera() {
        val self = Vec3(128f, 128f, 25f)

        // North-up: 25% of spanMeters per step (48m -> 12m, 128m -> 32m, 256m -> 64m)
        val (closeX, closeY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            stepRight = 0f,
            stepUp = 1f,
            zoom = MiniMapZoom.CLOSE_48M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(0f, closeX, 1e-4f)
        assertEquals(12f, closeY, 1e-4f)

        val (stdEastX, stdEastY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = closeX,
            currentPanOffsetY = closeY,
            stepRight = 1f,
            stepUp = 0f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(32f, stdEastX, 1e-4f)
        assertEquals(12f, stdEastY, 1e-4f)

        val (regionWestX, regionWestY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            stepRight = -1f,
            stepUp = 0f,
            zoom = MiniMapZoom.REGION_256M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(-64f, regionWestX, 1e-4f)
        assertEquals(0f, regionWestY, 1e-4f)

        // Camera-up facing East (yaw = 0): screen-up is +X (East), screen-right is -Y (South).
        val (camUpX, camUpY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            stepRight = 0f,
            stepUp = 1f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = 0f,
        )
        assertEquals(32f, camUpX, 1e-3f)
        assertEquals(0f, camUpY, 1e-3f)

        val (camRightX, camRightY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            stepRight = 1f,
            stepUp = 0f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = 0f,
        )
        assertEquals(0f, camRightX, 1e-3f)
        assertEquals(-32f, camRightY, 1e-3f)

        // Arbitrary yaw lockstep: stepping screen-up by 25% moves a projected world point screen-down (+v) by 0.25 with 0 horizontal drift.
        val yaw = (PI / 3.0).toFloat()
        val worldPtX = 140f
        val worldPtY = 115f
        val (u0, v0) = MiniMapNavigation.projectToNormalized(
            worldX = worldPtX,
            worldY = worldPtY,
            centerX = self.x,
            centerY = self.y,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        val (rotPanX, rotPanY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            stepRight = 0f,
            stepUp = 1f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        val (vcX, vcY) = MiniMapNavigation.viewportCenter(self, rotPanX, rotPanY)
        val (u1, v1) = MiniMapNavigation.projectToNormalized(
            worldX = worldPtX,
            worldY = worldPtY,
            centerX = vcX,
            centerY = vcY,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        assertEquals(0f, u1 - u0, 1e-3f)
        assertEquals(MiniMapNavigation.DEFAULT_STEP_PAN_FRACTION, v1 - v0, 1e-3f)
    }

    @Test
    fun applyStepPanClampsAtRegionBoundsAndGuardsNonFiniteInputs() {
        val nearEdge = Vec3(244f, 10f, 25f)
        val (clampedEastX, clampedSouthY) = MiniMapNavigation.applyStepPan(
            selfPos = nearEdge,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            stepRight = 1f,
            stepUp = -1f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        val (centerX, centerY) = MiniMapNavigation.viewportCenter(nearEdge, clampedEastX, clampedSouthY)
        assertEquals(256f, centerX, 1e-4f)
        assertEquals(0f, centerY, 1e-4f)
        assertEquals(12f, clampedEastX, 1e-4f)
        assertEquals(-10f, clampedSouthY, 1e-4f)

        // Non-finite current pan offsets are sanitized to 0f before stepping.
        val self = Vec3(128f, 128f, 25f)
        val (sanitizedX, sanitizedY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = Float.NaN,
            currentPanOffsetY = Float.POSITIVE_INFINITY,
            stepRight = 1f,
            stepUp = 0f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(32f, sanitizedX, 1e-4f)
        assertEquals(0f, sanitizedY, 1e-4f)

        // Non-finite step or yaw leaves valid offsets unchanged.
        val (unchangedX, unchangedY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 16f,
            currentPanOffsetY = -8f,
            stepRight = Float.NaN,
            stepUp = 1f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(16f, unchangedX, 1e-4f)
        assertEquals(-8f, unchangedY, 1e-4f)

        val (badYawX, badYawY) = MiniMapNavigation.applyStepPan(
            selfPos = self,
            currentPanOffsetX = 16f,
            currentPanOffsetY = -8f,
            stepRight = 0f,
            stepUp = 1f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = Float.NaN,
        )
        assertEquals(16f, badYawX, 1e-4f)
        assertEquals(-8f, badYawY, 1e-4f)
    }

    @Test
    fun parcelOverlayBitmaskDecodingAndGeometryBuildMergesBordersAndFindsForSaleCells() {
        val q0 = ByteArray(ParcelOverlayGrid.QUADRANT_SIZE)
        // Row y=2 (8m..12m), cells x=3 and x=4 have SOUTH_LINE; cell x=3 is FOR_SALE
        q0[2 * 64 + 3] = (ParcelOverlayFlags.OWNERSHIP_FOR_SALE or ParcelOverlayFlags.SOUTH_LINE or ParcelOverlayFlags.WEST_LINE).toByte()
        q0[2 * 64 + 4] = (ParcelOverlayFlags.OWNERSHIP_OWNED or ParcelOverlayFlags.SOUTH_LINE).toByte()
        // Row y=3 (12m..16m), cell x=3 also has WEST_LINE and is AUCTION
        q0[3 * 64 + 3] = (ParcelOverlayFlags.OWNERSHIP_AUCTION or ParcelOverlayFlags.WEST_LINE).toByte()

        val grid = ParcelOverlayGrid.EMPTY.withQuadrant(0, q0)
        assertTrue(grid.hasAnyData)
        assertEquals(ParcelOverlayFlags.OWNERSHIP_FOR_SALE, grid.ownershipAt(3, 2))
        assertEquals(ParcelOverlayFlags.OWNERSHIP_AUCTION, grid.ownershipAt(3, 3))
        assertTrue(grid.hasSouthBorder(3, 2))
        assertTrue(grid.hasSouthBorder(4, 2))
        assertTrue(grid.hasWestBorder(3, 2))
        assertTrue(grid.hasWestBorder(3, 3))
        assertFalse(grid.hasWestBorder(4, 2))

        val geom = MiniMapNavigation.buildParcelGeometry(grid)
        assertEquals(grid.revision, geom.revision)
        // Contiguous south line merged into one 8m segment: (12, 8) -> (20, 8)
        assertTrue(
            geom.boundarySegments.any {
                it.x1 == 12f && it.y1 == 8f && it.x2 == 20f && it.y2 == 8f
            },
        )
        // Contiguous west line merged into one 8m segment: (12, 8) -> (12, 16)
        assertTrue(
            geom.boundarySegments.any {
                it.x1 == 12f && it.y1 == 8f && it.x2 == 12f && it.y2 == 16f
            },
        )
        assertEquals(2, geom.boundarySegments.size)
        assertEquals(2, geom.forSaleCells.size)
        assertTrue(geom.forSaleCells.any { it.westX == 12f && it.southY == 8f && !it.isAuction })
        assertTrue(geom.forSaleCells.any { it.westX == 12f && it.southY == 12f && it.isAuction })
    }

    @Test
    fun extractSceneObjectDotsFiltersAvatarsChildPrimsAndHudAttachments() {
        val objects = listOf(
            SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(50f, 60f, 25f), parentId = 0L),
            SimObject(localId = 2L, fullId = UUID.randomUUID(), pcode = 47, position = Vec3(70f, 80f, 25f), parentId = 0L), // avatar
            SimObject(localId = 3L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(51f, 61f, 25f), parentId = 1L), // child prim
            SimObject(localId = 4L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(10f, 10f, 0f), parentId = 0L, attachmentPoint = 31), // HUD center 2
            SimObject(localId = 5L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(300f, 60f, 25f), parentId = 0L), // out of region
            SimObject(localId = 6L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(120f, 200f, 30f), parentId = 0L),
        )

        val dots = MiniMapNavigation.extractSceneObjectDots(objects)
        assertEquals(listOf(1L, 6L), dots.map { it.localId })
        assertEquals(50f, dots[0].x, 1e-4f)
        assertEquals(60f, dots[0].y, 1e-4f)
    }

    @Test
    fun extractSceneObjectDotsFromSceneStoreMatchesListOverloadAndStopsEarlyAtCap() {
        val scene = SceneStore()
        val entries = listOf(
            SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(50f, 60f, 25f), parentId = 0L),
            SimObject(localId = 2L, fullId = UUID.randomUUID(), pcode = 47, position = Vec3(70f, 80f, 25f), parentId = 0L), // avatar
            SimObject(localId = 3L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(51f, 61f, 25f), parentId = 1L), // child prim
            SimObject(localId = 4L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(10f, 10f, 0f), parentId = 0L, attachmentPoint = 31), // HUD
            SimObject(localId = 5L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(300f, 60f, 25f), parentId = 0L), // out of region
            SimObject(localId = 6L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(Float.NaN, 60f, 25f), parentId = 0L), // non-finite
            SimObject(localId = 7L, fullId = UUID.randomUUID(), pcode = 9, position = Vec3(120f, 200f, 30f), parentId = 0L),
        )
        entries.forEach(scene::putObject)

        val expected = MiniMapNavigation.extractSceneObjectDots(
            objects = scene.snapshot(),
            offsetX = 256f,
            offsetY = 128f,
        ).toSet()
        val actual = MiniMapNavigation.extractSceneObjectDots(
            scene = scene,
            offsetX = 256f,
            offsetY = 128f,
        ).toSet()
        assertEquals(expected, actual)
        assertEquals(setOf(1L, 7L), actual.map { it.localId }.toSet())

        // Verify early termination on a 5,000-object SceneStore without visiting the whole map.
        val largeScene = SceneStore()
        for (i in 1..5_000) {
            largeScene.putObject(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID.randomUUID(),
                    pcode = 9,
                    position = Vec3((i % 250).toFloat(), ((i * 7) % 250).toFloat(), 25f),
                    parentId = 0L,
                ),
            )
        }
        val cappedDots = MiniMapNavigation.extractSceneObjectDots(largeScene)
        assertEquals(MiniMapNavigation.DEFAULT_MAX_OBJECT_DOTS, cappedDots.size)

        var visitedCount = 0
        largeScene.forEachObjectWhile {
            visitedCount++
            visitedCount < MiniMapNavigation.DEFAULT_MAX_OBJECT_DOTS
        }
        assertEquals(
            "forEachObjectWhile must stop immediately once predicate returns false",
            MiniMapNavigation.DEFAULT_MAX_OBJECT_DOTS,
            visitedCount,
        )
    }

    @Test
    fun benchmarkExtractSceneObjectDotsSnapshotVsZeroCopyOn5000Objects() {
        val scene = SceneStore()
        for (i in 1..5_000) {
            val isChild = (i % 5 == 0)
            val isAvatar = (i % 25 == 1)
            val isHud = (i % 30 == 2)
            scene.putObject(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID.randomUUID(),
                    pcode = if (isAvatar) PCode.AVATAR else PCode.PRIM,
                    position = Vec3((i % 250).toFloat(), ((i * 13) % 250).toFloat(), 25f),
                    parentId = if (isChild) 1L else 0L,
                    attachmentPoint = if (isHud) 31 else 0,
                ),
            )
        }

        val warmupIterations = 40
        val measuredIterations = 200
        var sink = 0
        repeat(warmupIterations) {
            sink += MiniMapNavigation.extractSceneObjectDots(scene.snapshot()).size
            sink += MiniMapNavigation.extractSceneObjectDots(scene).size
        }

        val threadMxBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val currentThreadId = Thread.currentThread().threadId()
        val canMeasureAllocs = threadMxBean != null && threadMxBean.isThreadAllocatedMemorySupported && threadMxBean.isThreadAllocatedMemoryEnabled

        val allocBeforeSnapshot = if (canMeasureAllocs) threadMxBean.getThreadAllocatedBytes(currentThreadId) else -1L
        val snapshotStartNs = System.nanoTime()
        repeat(measuredIterations) {
            sink += MiniMapNavigation.extractSceneObjectDots(scene.snapshot()).size
        }
        val snapshotElapsedNs = System.nanoTime() - snapshotStartNs
        val snapshotAllocBytes = if (canMeasureAllocs) {
            threadMxBean.getThreadAllocatedBytes(currentThreadId) - allocBeforeSnapshot
        } else {
            -1L
        }

        val allocBeforeZeroCopy = if (canMeasureAllocs) threadMxBean.getThreadAllocatedBytes(currentThreadId) else -1L
        val zeroCopyStartNs = System.nanoTime()
        repeat(measuredIterations) {
            sink += MiniMapNavigation.extractSceneObjectDots(scene).size
        }
        val zeroCopyElapsedNs = System.nanoTime() - zeroCopyStartNs
        val zeroCopyAllocBytes = if (canMeasureAllocs) {
            threadMxBean.getThreadAllocatedBytes(currentThreadId) - allocBeforeZeroCopy
        } else {
            -1L
        }

        assertTrue("Benchmark sink must remain positive", sink > 0)
        assertEquals(MiniMapNavigation.DEFAULT_MAX_OBJECT_DOTS, MiniMapNavigation.extractSceneObjectDots(scene).size)
        println(
            "BENCHMARK extractSceneObjectDots(5000 objects, $measuredIterations iters): " +
                "snapshot=${snapshotElapsedNs / 1_000_000.0}ms (${snapshotAllocBytes / measuredIterations} B/iter) vs " +
                "zeroCopy=${zeroCopyElapsedNs / 1_000_000.0}ms (${zeroCopyAllocBytes / measuredIterations} B/iter)",
        )
        if (canMeasureAllocs && snapshotAllocBytes > 0L) {
            assertTrue(
                "Zero-copy extraction must allocate strictly less memory than snapshot() " +
                    "(snapshot=${snapshotAllocBytes / measuredIterations} B/iter, zeroCopy=${zeroCopyAllocBytes / measuredIterations} B/iter)",
                zeroCopyAllocBytes < snapshotAllocBytes,
            )
        }
    }

    @Test
    fun buildAvatarPipsResolvesColorPrecedenceBlockedOverMarkOverContactSetAndPreservesAltitude() {
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val markedFriendId = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val contactSetFriendId = UUID.fromString("00000000-0000-0000-0000-000000000003")
        val blockedWithMarkAndSetId = UUID.fromString("00000000-0000-0000-0000-000000000004")
        val markedResidentAboveId = UUID.fromString("00000000-0000-0000-0000-000000000005")
        val plainResidentBelowId = UUID.fromString("00000000-0000-0000-0000-000000000006")

        val contactSetColor = 0xFFEF6C00L
        val contactSetState = ContactSetState(
            sets = listOf(
                ContactSet(
                    id = "set-amber",
                    name = "VIP",
                    colorArgb = contactSetColor,
                    memberIds = listOf(
                        markedFriendId.toString(),
                        contactSetFriendId.toString(),
                        blockedWithMarkAndSetId.toString(),
                    ),
                ),
            ),
        )
        val avatarMarkColors = mapOf(
            markedFriendId to MiniMapMarkColor.PURPLE,
            blockedWithMarkAndSetId to MiniMapMarkColor.RED,
            markedResidentAboveId to MiniMapMarkColor.GREEN,
        )

        val nearby = listOf(
            NearbyAvatar(id = selfId, name = "Self", x = 128, y = 128, z = 25, distance = 0.0),
            NearbyAvatar(id = markedFriendId, name = "Aria Vance", x = 134, y = 132, z = 25, distance = 7.2),
            NearbyAvatar(id = contactSetFriendId, name = "Bryn Vale", x = 120, y = 122, z = 25, distance = 10.0),
            NearbyAvatar(id = blockedWithMarkAndSetId, name = "Muted User", x = 118, y = 135, z = 30, distance = 12.2),
            NearbyAvatar(id = markedResidentAboveId, name = "High Flyer", x = 140, y = 140, z = 32, distance = 17.0),
            NearbyAvatar(id = plainResidentBelowId, name = "Cellar Guest", x = 115, y = 115, z = 18, distance = 18.4),
        )

        val pips = MiniMapNavigation.buildAvatarPips(
            nearby = nearby,
            selfId = selfId,
            selfZ = 25f,
            friendIds = setOf(markedFriendId, contactSetFriendId, blockedWithMarkAndSetId),
            mutedIds = setOf(blockedWithMarkAndSetId),
            contactSetState = contactSetState,
            avatarMarkColors = avatarMarkColors,
        ).associateBy { it.id }

        assertEquals(5, pips.size)
        assertFalse(selfId in pips)

        // Mark color overrides Contact Set color while keeping FRIEND role and LEVEL altitude
        val markedFriend = pips.getValue(markedFriendId)
        assertEquals(MiniMapRelationshipKind.FRIEND, markedFriend.relationship)
        assertEquals(AltitudeRelation.LEVEL, markedFriend.altitude)
        assertEquals(MiniMapMarkColor.PURPLE, markedFriend.markColor)
        assertEquals(MiniMapMarkColor.PURPLE.argb, markedFriend.customColorArgb)

        // Contact Set fallback when no Mark color is set
        val setFriend = pips.getValue(contactSetFriendId)
        assertEquals(MiniMapRelationshipKind.FRIEND, setFriend.relationship)
        assertEquals(AltitudeRelation.LEVEL, setFriend.altitude)
        assertNull(setFriend.markColor)
        assertEquals(contactSetColor, setFriend.customColorArgb)

        // BLOCKED always clears customColorArgb and markColor even when both Mark and Contact Set exist
        val blocked = pips.getValue(blockedWithMarkAndSetId)
        assertEquals(MiniMapRelationshipKind.BLOCKED, blocked.relationship)
        assertEquals(AltitudeRelation.ABOVE, blocked.altitude)
        assertNull(blocked.markColor)
        assertNull(blocked.customColorArgb)

        // Marked non-friend resident keeps RESIDENT role and ABOVE altitude
        val markedAbove = pips.getValue(markedResidentAboveId)
        assertEquals(MiniMapRelationshipKind.RESIDENT, markedAbove.relationship)
        assertEquals(AltitudeRelation.ABOVE, markedAbove.altitude)
        assertEquals(MiniMapMarkColor.GREEN, markedAbove.markColor)
        assertEquals(MiniMapMarkColor.GREEN.argb, markedAbove.customColorArgb)

        // Unmarked resident without Contact Set falls back to null customColorArgb and preserves BELOW altitude
        val plainBelow = pips.getValue(plainResidentBelowId)
        assertEquals(MiniMapRelationshipKind.RESIDENT, plainBelow.relationship)
        assertEquals(AltitudeRelation.BELOW, plainBelow.altitude)
        assertNull(plainBelow.markColor)
        assertNull(plainBelow.customColorArgb)
    }

    @Test
    fun applyPinchZoomPreservesPivotPointInNorthUpAndRotatedModes() {
        val self = Vec3(128f, 128f, 25f)
        val canvasPx = 200f
        val centroidX = 150f // u = 0.75
        val centroidY = 60f // v = 0.30

        // North-up mode: zoom in 1.6x (128m -> 80m)
        val (worldBeforeX, worldBeforeY) = MiniMapNavigation.normalizedTapToRegionCoord(
            u = centroidX / canvasPx,
            v = centroidY / canvasPx,
            centerX = self.x,
            centerY = self.y,
            spanMeters = 128f,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        val northUpResult = MiniMapNavigation.applyPinchZoom(
            selfPos = self,
            currentSpanMeters = 128f,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            zoomChange = 1.6f,
            centroidPxX = centroidX,
            centroidPxY = centroidY,
            canvasWidthPx = canvasPx,
            canvasHeightPx = canvasPx,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(80f, northUpResult.spanMeters, 1e-3f)
        val (vcNorthX, vcNorthY) = MiniMapNavigation.viewportCenter(self, northUpResult.panOffsetX, northUpResult.panOffsetY)
        val (uAfterNorth, vAfterNorth) = MiniMapNavigation.projectToNormalized(
            worldX = worldBeforeX,
            worldY = worldBeforeY,
            centerX = vcNorthX,
            centerY = vcNorthY,
            spanMeters = northUpResult.spanMeters,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(centroidX / canvasPx, uAfterNorth, 1e-3f)
        assertEquals(centroidY / canvasPx, vAfterNorth, 1e-3f)

        // Rotated camera-up mode (arbitrary yaw): zoom out 0.75x (96m -> 128m)
        val yaw = (PI / 3.0).toFloat()
        val (worldRotX, worldRotY) = MiniMapNavigation.normalizedTapToRegionCoord(
            u = centroidX / canvasPx,
            v = centroidY / canvasPx,
            centerX = self.x + 10f,
            centerY = self.y - 8f,
            spanMeters = 96f,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        val rotatedResult = MiniMapNavigation.applyPinchZoom(
            selfPos = self,
            currentSpanMeters = 96f,
            currentPanOffsetX = 10f,
            currentPanOffsetY = -8f,
            zoomChange = 0.75f,
            centroidPxX = centroidX,
            centroidPxY = centroidY,
            canvasWidthPx = canvasPx,
            canvasHeightPx = canvasPx,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        assertEquals(128f, rotatedResult.spanMeters, 1e-3f)
        val (vcRotX, vcRotY) = MiniMapNavigation.viewportCenter(self, rotatedResult.panOffsetX, rotatedResult.panOffsetY)
        val (uAfterRot, vAfterRot) = MiniMapNavigation.projectToNormalized(
            worldX = worldRotX,
            worldY = worldRotY,
            centerX = vcRotX,
            centerY = vcRotY,
            spanMeters = rotatedResult.spanMeters,
            rotateWithCamera = true,
            cameraYawRad = yaw,
        )
        assertEquals(centroidX / canvasPx, uAfterRot, 1e-3f)
        assertEquals(centroidY / canvasPx, vAfterRot, 1e-3f)
    }

    @Test
    fun applyPinchZoomClampsSpanBoundsAndRejectsInvalidInputs() {
        val self = Vec3(128f, 128f, 25f)
        // Zooming way in clamps to MIN_SPAN_METERS (24f)
        val zoomedIn = MiniMapNavigation.applyPinchZoom(
            selfPos = self,
            currentSpanMeters = 48f,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            zoomChange = 10f,
            centroidPxX = 100f,
            centroidPxY = 100f,
            canvasWidthPx = 200f,
            canvasHeightPx = 200f,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(MiniMapNavigation.MIN_SPAN_METERS, zoomedIn.spanMeters, 1e-4f)

        // Zooming further in while already at MIN_SPAN_METERS does not drift pan
        val clampedAgain = MiniMapNavigation.applyPinchZoom(
            selfPos = self,
            currentSpanMeters = MiniMapNavigation.MIN_SPAN_METERS,
            currentPanOffsetX = 12f,
            currentPanOffsetY = -6f,
            zoomChange = 2f,
            centroidPxX = 160f,
            centroidPxY = 40f,
            canvasWidthPx = 200f,
            canvasHeightPx = 200f,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(MiniMapNavigation.MIN_SPAN_METERS, clampedAgain.spanMeters, 1e-4f)
        assertEquals(12f, clampedAgain.panOffsetX, 1e-4f)
        assertEquals(-6f, clampedAgain.panOffsetY, 1e-4f)

        // Zooming way out clamps to MAX_SPAN_METERS (256f)
        val zoomedOut = MiniMapNavigation.applyPinchZoom(
            selfPos = self,
            currentSpanMeters = 128f,
            currentPanOffsetX = 0f,
            currentPanOffsetY = 0f,
            zoomChange = 0.1f,
            centroidPxX = 100f,
            centroidPxY = 100f,
            canvasWidthPx = 200f,
            canvasHeightPx = 200f,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(MiniMapNavigation.MAX_SPAN_METERS, zoomedOut.spanMeters, 1e-4f)

        // Non-finite or non-positive zoomChange leaves state unchanged
        val invalidZoom = MiniMapNavigation.applyPinchZoom(
            selfPos = self,
            currentSpanMeters = 86f,
            currentPanOffsetX = 4f,
            currentPanOffsetY = -3f,
            zoomChange = Float.NaN,
            centroidPxX = 100f,
            centroidPxY = 100f,
            canvasWidthPx = 200f,
            canvasHeightPx = 200f,
            rotateWithCamera = false,
            cameraYawRad = 0f,
        )
        assertEquals(86f, invalidZoom.spanMeters, 1e-4f)
        assertEquals(4f, invalidZoom.panOffsetX, 1e-4f)
        assertEquals(-3f, invalidZoom.panOffsetY, 1e-4f)
    }

    @Test
    fun spanLabelAndNextPresetForSpanStepThroughStandardPresets() {
        assertEquals("86m", MiniMapState(spanMeters = 86.2f).spanLabel)
        assertEquals("24m", MiniMapNavigation.formatSpanLabel(10f))
        assertEquals("256m", MiniMapNavigation.formatSpanLabel(512f))
        assertEquals("128m", MiniMapNavigation.formatSpanLabel(Float.NaN))

        assertEquals(MiniMapZoom.CLOSE_48M, MiniMapZoom.nextPresetForSpan(30f))
        assertEquals(MiniMapZoom.STANDARD_128M, MiniMapZoom.nextPresetForSpan(48f))
        assertEquals(MiniMapZoom.STANDARD_128M, MiniMapZoom.nextPresetForSpan(86f))
        assertEquals(MiniMapZoom.REGION_256M, MiniMapZoom.nextPresetForSpan(128f))
        assertEquals(MiniMapZoom.CLOSE_48M, MiniMapZoom.nextPresetForSpan(256f))
    }
}
