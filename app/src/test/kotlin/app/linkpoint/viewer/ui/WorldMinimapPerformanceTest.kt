package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.parcel.ParcelOverlayFlags
import app.linkpoint.core.parcel.ParcelOverlayGrid
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import android.graphics.Canvas as AndroidCanvas

/**
 * Behavioral Robolectric Compose and unit tests verifying that [WorldMinimapOverlay]:
 * - Defers live `cameraYaw` and `agentPosition` reads to the draw/graphics-layer/pointerInput phases.
 * - Throttles integer coordinate header and accessibility updates via `derivedStateOf`.
 * - Caches the 64x64 parcel overlay bitmap keyed on [ParcelOverlaySnapshot.version],
 *   [ParcelOverlaySnapshot.receivedChunkMask], toggle flags, and zoom scale bucket.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldMinimapPerformanceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun drawViewFrame(view: View) {
        composeRule.runOnUiThread {
            val w = view.width.coerceAtLeast(1)
            val h = view.height.coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = AndroidCanvas(bmp)
            view.draw(canvas)
            bmp.recycle()
        }
    }

    @Test
    fun cameraYawUpdatesDoNotRecomposeMenuChipsOrHeaderWhileRadarRedraws() {
        val probe = MinimapPerfProbe()
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128.2f, 128.3f, 25f))
        val cameraYawFlow = MutableStateFlow(0f)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true, rotateWithCamera = true),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView)
        drawViewFrame(view)
        val initialOverlayCompositions = probe.overlayCompositions
        val initialHeaderCompositions = probe.headerCompositions
        val initialMenuCompositions = probe.menuCompositions
        val initialBottomChipsCompositions = probe.bottomChipsCompositions
        val initialRadarDraws = probe.radarCanvasDraws
        assertTrue("Radar canvas must draw on initial mount", initialRadarDraws >= 1)

        for (i in 1..60) {
            composeRule.runOnUiThread {
                cameraYawFlow.value = i * 0.1f
            }
            composeRule.waitForIdle()
            drawViewFrame(view)
        }

        assertEquals(
            "WorldMinimapOverlay container must recompose 0 times during 60 camera yaw updates",
            0,
            probe.overlayCompositions - initialOverlayCompositions,
        )
        assertEquals(
            "Coordinate header must recompose 0 times during 60 camera yaw updates",
            0,
            probe.headerCompositions - initialHeaderCompositions,
        )
        assertEquals(
            "Overflow menu must recompose 0 times during 60 camera yaw updates",
            0,
            probe.menuCompositions - initialMenuCompositions,
        )
        assertEquals(
            "Bottom chips must recompose 0 times during 60 camera yaw updates",
            0,
            probe.bottomChipsCompositions - initialBottomChipsCompositions,
        )
        assertTrue(
            "Radar canvas must redraw when camera yaw changes (initial=$initialRadarDraws, final=${probe.radarCanvasDraws})",
            probe.radarCanvasDraws > initialRadarDraws,
        )
    }

    @Test
    fun subMeterPositionUpdatesDoNotRecomposeHeaderMenuOrOverlay() {
        val probe = MinimapPerfProbe()
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128.0f, 128.0f, 25.0f))
        val cameraYawFlow = MutableStateFlow(0.5f)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true, rotateWithCamera = true),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView)
        drawViewFrame(view)
        val _ = composeRule.onNodeWithText("128, 128").assertIsDisplayed()
        val initialOverlayCompositions = probe.overlayCompositions
        val initialHeaderCompositions = probe.headerCompositions
        val initialMenuCompositions = probe.menuCompositions
        val initialBottomChipsCompositions = probe.bottomChipsCompositions
        val initialRadarDraws = probe.radarCanvasDraws

        // 60 sub-meter updates strictly within [127.6, 128.4] so rounded integer coords stay (128, 128).
        for (i in 1..60) {
            val offset = ((i % 40) - 20) * 0.015f // -0.30f .. +0.285f
            composeRule.runOnUiThread {
                agentPosFlow.value = Vec3(128.0f + offset, 128.0f - offset, 25.0f + offset * 0.5f)
            }
            composeRule.waitForIdle()
            drawViewFrame(view)
        }

        assertEquals(
            "WorldMinimapOverlay container must recompose 0 times on sub-meter movement",
            0,
            probe.overlayCompositions - initialOverlayCompositions,
        )
        assertEquals(
            "Coordinate header must recompose 0 times on sub-meter movement within the same integer meter",
            0,
            probe.headerCompositions - initialHeaderCompositions,
        )
        assertEquals(
            "Overflow menu must recompose 0 times on sub-meter movement",
            0,
            probe.menuCompositions - initialMenuCompositions,
        )
        assertEquals(
            "Bottom chips must recompose 0 times on sub-meter movement",
            0,
            probe.bottomChipsCompositions - initialBottomChipsCompositions,
        )
        assertTrue(
            "Radar canvas must redraw on sub-meter movement",
            probe.radarCanvasDraws > initialRadarDraws,
        )
    }

    @Test
    fun coordinateHeaderUpdatesImmediatelyOnIntegerMeterBoundaryWithoutRecomposingMenu() {
        val probe = MinimapPerfProbe()
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128.2f, 128.1f, 25f))
        val cameraYawFlow = MutableStateFlow(0f)

        composeRule.setContent {
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("128, 128").assertIsDisplayed()
        val initialOverlayCompositions = probe.overlayCompositions
        val initialHeaderCompositions = probe.headerCompositions
        val initialMenuCompositions = probe.menuCompositions
        val initialBottomChipsCompositions = probe.bottomChipsCompositions

        composeRule.runOnUiThread {
            agentPosFlow.value = Vec3(129.1f, 130.2f, 25f)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("129, 130").assertIsDisplayed()
        assertEquals(
            "Coordinate header must recompose once when crossing an integer meter boundary",
            1,
            probe.headerCompositions - initialHeaderCompositions,
        )
        assertEquals(
            "WorldMinimapOverlay container must not recompose when crossing an integer meter boundary",
            0,
            probe.overlayCompositions - initialOverlayCompositions,
        )
        assertEquals(
            "Overflow menu must not recompose when crossing an integer meter boundary",
            0,
            probe.menuCompositions - initialMenuCompositions,
        )
        assertEquals(
            "Bottom chips must not recompose when crossing an integer meter boundary",
            0,
            probe.bottomChipsCompositions - initialBottomChipsCompositions,
        )
    }

    @Test
    fun parcelOverlayGridRunsOncePerSnapshotVersionAndZeroTimesAcrossYawAndPositionFrames() {
        val probe = MinimapPerfProbe()
        val grid = ParcelOverlayGrid()
        val chunk0 = ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { i ->
            val owner = if (i % 2 == 0) ParcelOverlayFlags.OWNER_SELF else ParcelOverlayFlags.OWNER_FOR_SALE
            val lines = if (i % 4 == 0) ParcelOverlayFlags.FLAG_WEST_LINE or ParcelOverlayFlags.FLAG_SOUTH_LINE else 0
            (owner or lines).toByte()
        }
        val _ = grid.applyChunk(0, chunk0)
        var snapshot by mutableStateOf(grid.snapshot())
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        val cameraYawFlow = MutableStateFlow(0f)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true, rotateWithCamera = true),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        parcelOverlaySnapshot = snapshot,
                        showPropertyLines = true,
                        showLandOwners = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView)
        drawViewFrame(view)
        val _ = composeRule.onNodeWithTag("minimap_parcel_overlay").assertIsDisplayed()
        assertEquals("64x64 parcel grid must render exactly once for initial snapshot version", 1, probe.parcelGridRenders)

        for (i in 1..30) {
            composeRule.runOnUiThread {
                cameraYawFlow.value = i * 0.15f
                agentPosFlow.value = Vec3(128f + i * 0.05f, 128f + i * 0.03f, 25f)
            }
            composeRule.waitForIdle()
            drawViewFrame(view)
        }

        assertEquals(
            "64x64 parcel grid must run 0 additional times across repeated yaw and position frames",
            1,
            probe.parcelGridRenders,
        )

        // Applying a second chunk increments ParcelOverlaySnapshot.version and receivedChunkMask.
        val chunk1 = ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_GROUP.toByte() }
        val _ = grid.applyChunk(1, chunk1)
        composeRule.runOnUiThread {
            snapshot = grid.snapshot()
        }
        composeRule.waitForIdle()
        drawViewFrame(view)

        assertEquals(
            "64x64 parcel grid must re-render exactly once when ParcelOverlaySnapshot.version changes",
            2,
            probe.parcelGridRenders,
        )
    }

    @Test
    fun parcelOverlayCacheInvalidatesOnlyWhenKeyInputsChange() {
        val cache = MinimapParcelOverlayCache()
        val density = Density(2f)
        val grid = ParcelOverlayGrid()
        val _ = grid.applyChunk(0, ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_SELF.toByte() })
        val snap1 = grid.snapshot()

        val bmp1 = cache.getOrRender(
            snapshot = snap1,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(bmp1)
        assertEquals(1, cache.renderCount)

        // Same key -> cache hit, returns exact same ImageBitmap instance.
        val bmp1Again = cache.getOrRender(
            snapshot = snap1,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertSame(bmp1, bmp1Again)
        assertEquals(1, cache.renderCount)

        // Toggling showLandOwners invalidates cache.
        val bmpNoOwners = cache.getOrRender(
            snapshot = snap1,
            showLandOwners = false,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(bmpNoOwners)
        assertEquals(2, cache.renderCount)

        // Changing zoom scale bucket invalidates cache.
        val bmpZoomed = cache.getOrRender(
            snapshot = snap1,
            showLandOwners = false,
            showPropertyLines = true,
            zoomScale = 256f / MiniMapZoom.CLOSE_48M.spanMeters,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(bmpZoomed)
        assertEquals(3, cache.renderCount)

        // Updating snapshot version/receivedChunkMask invalidates cache.
        val _ = grid.applyChunk(1, ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_OTHER.toByte() })
        val snap2 = grid.snapshot()
        val bmpV2 = cache.getOrRender(
            snapshot = snap2,
            showLandOwners = false,
            showPropertyLines = true,
            zoomScale = 256f / MiniMapZoom.CLOSE_48M.spanMeters,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(bmpV2)
        assertEquals(4, cache.renderCount)
    }

    @Test
    fun tapGestureReadsLatestLivePoseAfterDeferredUpdates() {
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        val cameraYawFlow = MutableStateFlow(0f)
        var tappedX = -1f
        var tappedY = -1f

        composeRule.setContent {
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true, rotateWithCamera = false),
                    selfPosState = selfPosState,
                    selfId = null,
                    cameraYawRadState = cameraYawState,
                    nearbyAvatarsState = nearbyAvatarsState,
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    onTapWalk = { x, y ->
                        tappedX = x
                        tappedY = y
                    },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = {},
                    onToggleRotate = {},
                    onClose = {},
                )
            }
        }

        composeRule.waitForIdle()

        // Move avatar without recomposing WorldMinimapOverlay, then tap center of minimap canvas.
        composeRule.runOnUiThread {
            agentPosFlow.value = Vec3(160f, 140f, 25f)
            cameraYawFlow.value = 1.2f
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("minimap_canvas").performTouchInput {
            click(center)
        }
        composeRule.waitForIdle()

        assertEquals("Tap walk X must use latest live agentPosition", 160f, tappedX, 2f)
        assertEquals("Tap walk Y must use latest live agentPosition", 140f, tappedY, 2f)
    }

    @Test
    fun parcelOverlayCacheReusesMutableBitmapOnSameDimensionMiss() {
        val cache = MinimapParcelOverlayCache()
        val density = Density(2f)
        val grid = ParcelOverlayGrid()
        val _ = grid.applyChunk(0, ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_SELF.toByte() })
        val snap = grid.snapshot()

        val firstImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = false,
            zoomScale = 2f,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(firstImage)
        val firstAndroid = cache.currentAndroidBitmap
        assertNotNull(firstAndroid)
        assertFalse(firstAndroid!!.isRecycled)

        // Same-dimension cache miss must reuse and clear the existing mutable Bitmap in place.
        val secondImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = false,
            showPropertyLines = false,
            zoomScale = 2f,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(secondImage)
        assertEquals(2, cache.renderCount)
        assertSame(firstAndroid, cache.currentAndroidBitmap)
        assertSame(firstImage, secondImage)
        assertFalse(firstAndroid.isRecycled)
        assertEquals(android.graphics.Color.TRANSPARENT, firstAndroid.getPixel(80, 140))

        cache.clear()
        assertTrue(firstAndroid.isRecycled)
        assertNull(cache.currentAndroidBitmap)
    }

    @Test
    fun parcelOverlayCacheRecyclesDisplacedBitmapOnDimensionChange() {
        val cache = MinimapParcelOverlayCache()
        val density = Density(2f)
        val grid = ParcelOverlayGrid()
        val _ = grid.applyChunk(0, ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_SELF.toByte() })
        val snap = grid.snapshot()

        val _ = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 160,
            heightPx = 160,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        val firstAndroid = cache.currentAndroidBitmap
        assertNotNull(firstAndroid)
        assertFalse(firstAndroid!!.isRecycled)

        val resizedImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 220,
            heightPx = 220,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertNotNull(resizedImage)
        val secondAndroid = cache.currentAndroidBitmap
        assertNotNull(secondAndroid)
        assertNotSame(firstAndroid, secondAndroid)
        assertTrue("Displaced bitmap must be recycled when dimensions change", firstAndroid.isRecycled)
        assertFalse(secondAndroid!!.isRecycled)
        assertEquals(220, secondAndroid.width)
        assertEquals(220, secondAndroid.height)

        cache.clear()
        assertTrue(secondAndroid.isRecycled)
    }

    @Test
    fun parcelOverlayCacheCapsResolutionByDeviceTierAndHandlesNonPositiveBounds() {
        val cache = MinimapParcelOverlayCache()
        val density = Density(4f)
        val grid = ParcelOverlayGrid()
        val _ = grid.applyChunk(0, ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_GROUP.toByte() })
        val snap = grid.snapshot()

        assertNull(
            cache.getOrRender(
                snapshot = snap,
                showLandOwners = true,
                showPropertyLines = true,
                zoomScale = 2f,
                widthPx = 0,
                heightPx = 160,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertNull(
            cache.getOrRender(
                snapshot = snap,
                showLandOwners = true,
                showPropertyLines = true,
                zoomScale = 2f,
                widthPx = 160,
                heightPx = -10,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertEquals(0, cache.renderCount)
        assertNull(cache.currentAndroidBitmap)

        val constrainedImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 640,
            heightPx = 640,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertNotNull(constrainedImage)
        val constrainedAndroid = cache.currentAndroidBitmap!!
        assertEquals(MinimapParcelOverlayCache.MAX_DIMENSION_CONSTRAINED_PX, constrainedAndroid.width)
        assertEquals(MinimapParcelOverlayCache.MAX_DIMENSION_CONSTRAINED_PX, constrainedAndroid.height)

        val standardImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 640,
            heightPx = 640,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            deviceTier = DeviceTier.STANDARD,
        )
        assertNotNull(standardImage)
        val standardAndroid = cache.currentAndroidBitmap!!
        assertTrue("Constrained bitmap must be recycled when tier upgrades render dimensions", constrainedAndroid.isRecycled)
        assertEquals(MinimapParcelOverlayCache.MAX_DIMENSION_STANDARD_PX, standardAndroid.width)
        assertEquals(MinimapParcelOverlayCache.MAX_DIMENSION_STANDARD_PX, standardAndroid.height)

        // HIGH_END shares the 512px cap, so the key matches and hits the cache.
        val highEndImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 640,
            heightPx = 640,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertSame(standardImage, highEndImage)
        assertEquals(2, cache.renderCount)

        // clear() recycles the bitmap and allows clean re-allocation on the next render.
        cache.clear()
        assertTrue(standardAndroid.isRecycled)
        assertNull(cache.currentAndroidBitmap)

        val rebuiltImage = cache.getOrRender(
            snapshot = snap,
            showLandOwners = true,
            showPropertyLines = true,
            zoomScale = 2f,
            widthPx = 640,
            heightPx = 640,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertNotNull(rebuiltImage)
        assertEquals(3, cache.renderCount)
        assertFalse(cache.currentAndroidBitmap!!.isRecycled)
        cache.clear()
    }

    @Test
    fun parcelOverlayDisposesCacheOnToggleOffAndEvictsOnTrimSignal() {
        val probe = MinimapPerfProbe()
        val grid = ParcelOverlayGrid()
        val _ = grid.applyChunk(0, ByteArray(ParcelOverlayGrid.CHUNK_SIZE) { ParcelOverlayFlags.OWNER_SELF.toByte() })
        val snapshot = grid.snapshot()
        val trimSignalFlow = MutableStateFlow(5L)
        var showLandOwners by mutableStateOf(true)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val selfPosState = remember { mutableStateOf(Vec3(128f, 128f, 25f)) }
            val cameraYawState = remember { mutableFloatStateOf(0f) }
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true, rotateWithCamera = false),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        parcelOverlaySnapshot = snapshot,
                        showLandOwners = showLandOwners,
                        showPropertyLines = false,
                        deviceTier = DeviceTier.CONSTRAINED,
                        trimSignalFlow = trimSignalFlow,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val view = hostView
        assertNotNull(view)
        drawViewFrame(view!!)

        val _ = composeRule.onNodeWithTag("minimap_parcel_overlay").assertIsDisplayed()
        assertEquals("Initial composition must render parcel overlay once", 1, probe.parcelGridRenders)
        assertEquals("Initial trimSignalFlow value must be dropped without clearing", 0, probe.parcelOverlayClears)

        // Emit memory trim signal: cache must clear and re-render cleanly on the next draw.
        composeRule.runOnUiThread {
            trimSignalFlow.value = 6L
        }
        composeRule.waitForIdle()
        drawViewFrame(view)

        assertEquals("trimSignalFlow emission must clear parcel overlay cache once", 1, probe.parcelOverlayClears)
        assertEquals("Next draw after trim must re-render parcel overlay once", 2, probe.parcelGridRenders)

        // Toggling parcel overlays off must invoke DisposableEffect cleanup.
        composeRule.runOnUiThread {
            showLandOwners = false
        }
        composeRule.waitForIdle()

        assertEquals("Disposing parcel overlay branch must clear cached bitmap", 2, probe.parcelOverlayClears)
    }

    @Test
    fun structuralRevisionBurstsDoNotRecomposeMinimapWhenShowObjectsIsFalse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scene = app.host.session.scene
        scene.clear()
        val probe = MinimapPerfProbe()
        val cameraYawFlow = MutableStateFlow(0f)
        var hostView: View? = null

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.byKey("midnight")) {
                    CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                        Box(Modifier.size(412.dp, 844.dp)) {
                            WorldMinimapHud(
                                host = app.host,
                                miniMapState = MiniMapState(visible = true, showObjects = false),
                                cameraYawFlow = cameraYawFlow,
                                rlvaEnabled = false,
                                showMinimap = true,
                                topClearance = 66.dp,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val view = checkNotNull(hostView)
            drawViewFrame(view)

            val initialHudCompositions = probe.hudCompositions
            val initialOverlayCompositions = probe.overlayCompositions
            val initialHeaderCompositions = probe.headerCompositions
            val initialMenuCompositions = probe.menuCompositions
            val initialBottomChipsCompositions = probe.bottomChipsCompositions

            for (i in 1..40) {
                scene.putObject(
                    SimObject(
                        localId = 10_000L + i,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        position = Vec3(120f + (i % 16), 120f + (i % 16), 25f),
                        parentId = 0L,
                    ),
                )
            }
            composeRule.waitForIdle()
            drawViewFrame(view)

            assertEquals(
                "WorldMinimapHud must recompose 0 times during structuralRevision bursts when showObjects is false",
                0,
                probe.hudCompositions - initialHudCompositions,
            )
            assertEquals(
                "WorldMinimapOverlay must recompose 0 times during structuralRevision bursts when showObjects is false",
                0,
                probe.overlayCompositions - initialOverlayCompositions,
            )
            assertEquals(
                "Coordinate header must recompose 0 times during structuralRevision bursts when showObjects is false",
                0,
                probe.headerCompositions - initialHeaderCompositions,
            )
            assertEquals(
                "Overflow menu must recompose 0 times during structuralRevision bursts when showObjects is false",
                0,
                probe.menuCompositions - initialMenuCompositions,
            )
            assertEquals(
                "Bottom chips must recompose 0 times during structuralRevision bursts when showObjects is false",
                0,
                probe.bottomChipsCompositions - initialBottomChipsCompositions,
            )
            assertEquals(0, probe.lastDrawnObjectDotCount)
        } finally {
            scene.clear()
        }
    }

    @Test
    fun structuralRevisionBurstsRedrawRadarWithoutRecomposingChromeWhenShowObjectsIsTrueAndCancelOnToggleOff() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scene = app.host.session.scene
        scene.clear()
        scene.putObject(
            SimObject(
                localId = 20_000L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                parentId = 0L,
            ),
        )
        val probe = MinimapPerfProbe()
        val cameraYawFlow = MutableStateFlow(0f)
        var miniMapState by mutableStateOf(MiniMapState(visible = true, showObjects = true))
        var hostView: View? = null

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.byKey("midnight")) {
                    CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                        Box(Modifier.size(412.dp, 844.dp)) {
                            WorldMinimapHud(
                                host = app.host,
                                miniMapState = miniMapState,
                                cameraYawFlow = cameraYawFlow,
                                rlvaEnabled = false,
                                showMinimap = true,
                                topClearance = 66.dp,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val view = checkNotNull(hostView)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                drawViewFrame(view)
                probe.lastDrawnObjectDotCount == 1
            }

            val initialHudCompositions = probe.hudCompositions
            val initialOverlayCompositions = probe.overlayCompositions
            val initialHeaderCompositions = probe.headerCompositions
            val initialMenuCompositions = probe.menuCompositions
            val initialBottomChipsCompositions = probe.bottomChipsCompositions
            val initialRadarDraws = probe.radarCanvasDraws

            for (i in 1..20) {
                scene.putObject(
                    SimObject(
                        localId = 20_000L + i,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        position = Vec3(120f + (i % 16), 120f + (i / 2), 25f),
                        parentId = 0L,
                    ),
                )
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                drawViewFrame(view)
                probe.lastDrawnObjectDotCount == 21
            }

            assertEquals(
                "WorldMinimapHud must recompose 0 times during structuralRevision bursts when showObjects is true",
                0,
                probe.hudCompositions - initialHudCompositions,
            )
            assertEquals(
                "WorldMinimapOverlay container must recompose 0 times during structuralRevision bursts when showObjects is true",
                0,
                probe.overlayCompositions - initialOverlayCompositions,
            )
            assertEquals(
                "Coordinate header must recompose 0 times during structuralRevision bursts when showObjects is true",
                0,
                probe.headerCompositions - initialHeaderCompositions,
            )
            assertEquals(
                "Overflow menu must recompose 0 times during structuralRevision bursts when showObjects is true",
                0,
                probe.menuCompositions - initialMenuCompositions,
            )
            assertEquals(
                "Bottom chips must recompose 0 times during structuralRevision bursts when showObjects is true",
                0,
                probe.bottomChipsCompositions - initialBottomChipsCompositions,
            )
            assertTrue(
                "Radar canvas must redraw updated dots (initial=$initialRadarDraws, final=${probe.radarCanvasDraws})",
                probe.radarCanvasDraws > initialRadarDraws,
            )

            // Toggle showObjects off: structuralRevision collection must cancel immediately and dots must clear.
            composeRule.runOnUiThread {
                miniMapState = miniMapState.copy(showObjects = false)
            }
            composeRule.waitForIdle()
            drawViewFrame(view)

            assertEquals("Displayed object dots must clear when showObjects toggles off", 0, probe.lastDrawnObjectDotCount)

            val postToggleHudCompositions = probe.hudCompositions
            val postToggleOverlayCompositions = probe.overlayCompositions
            val postToggleHeaderCompositions = probe.headerCompositions
            val postToggleMenuCompositions = probe.menuCompositions
            val postToggleBottomChipsCompositions = probe.bottomChipsCompositions
            for (i in 21..40) {
                scene.putObject(
                    SimObject(
                        localId = 20_000L + i,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        position = Vec3(122f + (i % 12), 122f + (i % 12), 25f),
                        parentId = 0L,
                    ),
                )
            }
            composeRule.waitForIdle()
            drawViewFrame(view)
            assertEquals(0, probe.hudCompositions - postToggleHudCompositions)
            assertEquals(0, probe.overlayCompositions - postToggleOverlayCompositions)
            assertEquals(0, probe.headerCompositions - postToggleHeaderCompositions)
            assertEquals(0, probe.menuCompositions - postToggleMenuCompositions)
            assertEquals(0, probe.bottomChipsCompositions - postToggleBottomChipsCompositions)
            assertEquals(0, probe.lastDrawnObjectDotCount)
        } finally {
            scene.clear()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun nearbyAvatarUpdatesRedrawRadarWithoutRecomposingHudOverlayOrChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val probe = MinimapPerfProbe()
        val cameraYawFlow = MutableStateFlow(0f)
        val residentA = UUID(0L, 4101L)
        val residentB = UUID(0L, 4102L)
        var hostView: View? = null

        setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        host.stopTrackingMiniMapAvatar()

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.byKey("midnight")) {
                    CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                        Box(Modifier.size(412.dp, 844.dp)) {
                            WorldMinimapHud(
                                host = host,
                                miniMapState = MiniMapState(visible = true, showObjects = false),
                                cameraYawFlow = cameraYawFlow,
                                rlvaEnabled = false,
                                showMinimap = true,
                                topClearance = 66.dp,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val view = checkNotNull(hostView)
            drawViewFrame(view)

            val initialHudCompositions = probe.hudCompositions
            val initialOverlayCompositions = probe.overlayCompositions
            val initialHeaderCompositions = probe.headerCompositions
            val initialMenuCompositions = probe.menuCompositions
            val initialBottomChipsCompositions = probe.bottomChipsCompositions
            val initialRadarDraws = probe.radarCanvasDraws
            assertTrue("Radar canvas must draw on initial mount", initialRadarDraws >= 1)

            for (step in 1..25) {
                composeRule.runOnUiThread {
                    setSessionFlow(
                        host.session,
                        "_nearby",
                        listOf(
                            NearbyAvatar(
                                id = residentA,
                                name = "Alice Resident",
                                x = 128 + step,
                                y = 128 + step,
                                z = 25,
                                distance = step.toDouble(),
                            ),
                            NearbyAvatar(
                                id = residentB,
                                name = "Bob Resident",
                                x = 128 - step,
                                y = 128 + step,
                                z = 27,
                                distance = step * 1.1,
                            ),
                        ),
                    )
                }
                composeRule.waitForIdle()
                drawViewFrame(view)
            }

            assertEquals(
                "WorldMinimapHud must recompose 0 times during host.visibleNearby updates",
                0,
                probe.hudCompositions - initialHudCompositions,
            )
            assertEquals(
                "WorldMinimapOverlay must recompose 0 times during host.visibleNearby updates",
                0,
                probe.overlayCompositions - initialOverlayCompositions,
            )
            assertEquals(
                "Coordinate header must recompose 0 times during host.visibleNearby updates",
                0,
                probe.headerCompositions - initialHeaderCompositions,
            )
            assertEquals(
                "Overflow menu must recompose 0 times during host.visibleNearby updates",
                0,
                probe.menuCompositions - initialMenuCompositions,
            )
            assertEquals(
                "Bottom chips must recompose 0 times during host.visibleNearby updates",
                0,
                probe.bottomChipsCompositions - initialBottomChipsCompositions,
            )
            assertTrue(
                "Radar canvas must redraw on host.visibleNearby updates (initial=$initialRadarDraws, final=${probe.radarCanvasDraws})",
                probe.radarCanvasDraws > initialRadarDraws,
            )
        } finally {
            setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
            host.stopTrackingMiniMapAvatar()
        }
    }

    @Test
    fun trackedAvatarBeaconSyncUpdatesOnMovementAndSkipsWhenUntrackedOrHiddenByRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val probe = MinimapPerfProbe()
        val cameraYawFlow = MutableStateFlow(0f)
        val trackedId = UUID(0L, 4201L)
        val collarId = UUID(0L, 4299L)
        var hostView: View? = null

        host.setRlvaEnabled(false)
        host.session.rlva.enabled = false
        host.session.rlva.clearAll()
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        host.stopTrackingMiniMapAvatar()
        host.setActiveBeacon(null)
        host.setMiniMapVisible(true)

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val miniMapState by host.miniMapState.collectAsStateWithLifecycle()
                LinkpointTheme(palette = Palettes.byKey("midnight")) {
                    CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                        Box(Modifier.size(412.dp, 844.dp)) {
                            WorldMinimapHud(
                                host = host,
                                miniMapState = miniMapState,
                                cameraYawFlow = cameraYawFlow,
                                rlvaEnabled = true,
                                showMinimap = true,
                                topClearance = 66.dp,
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val view = checkNotNull(hostView)
            drawViewFrame(view)

            // 1. When trackedAvatarId is null, nearby updates must not create a beacon.
            composeRule.runOnUiThread {
                setSessionFlow(
                    host.session,
                    "_nearby",
                    listOf(
                        NearbyAvatar(
                            id = trackedId,
                            name = "Alice Resident",
                            x = 132,
                            y = 134,
                            z = 25,
                            distance = 6.0,
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()
            assertNull("No beacon must be synced while trackedAvatarId is null", host.activeBeacon.value)

            // 2. Start tracking: moving the tracked resident updates activeBeacon without recomposing HUD/overlay/chrome.
            composeRule.runOnUiThread {
                host.startTrackingMiniMapAvatar(
                    avatarId = trackedId,
                    displayLabel = "Alice Resident",
                    position = Vec3(132f, 134f, 25f),
                )
            }
            composeRule.waitForIdle()
            drawViewFrame(view)

            val trackingHudCompositions = probe.hudCompositions
            val trackingOverlayCompositions = probe.overlayCompositions
            val trackingHeaderCompositions = probe.headerCompositions
            val trackingMenuCompositions = probe.menuCompositions
            val trackingBottomChipsCompositions = probe.bottomChipsCompositions

            composeRule.runOnUiThread {
                setSessionFlow(
                    host.session,
                    "_nearby",
                    listOf(
                        NearbyAvatar(
                            id = trackedId,
                            name = "Alice Resident",
                            x = 148,
                            y = 156,
                            z = 29,
                            distance = 34.0,
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()
            drawViewFrame(view)

            val syncedBeacon = host.activeBeacon.value
            assertNotNull("Tracked resident movement must sync active beacon", syncedBeacon)
            assertEquals("Alice Resident", syncedBeacon!!.label)
            assertEquals(Vec3(148f, 156f, 29f), syncedBeacon.position)
            assertEquals(0, probe.hudCompositions - trackingHudCompositions)
            assertEquals(0, probe.overlayCompositions - trackingOverlayCompositions)
            assertEquals(0, probe.headerCompositions - trackingHeaderCompositions)
            assertEquals(0, probe.menuCompositions - trackingMenuCompositions)
            assertEquals(0, probe.bottomChipsCompositions - trackingBottomChipsCompositions)

            // 3. When RLVa @shownearby=n sets canShowNearby=false, tracking stops and further updates perform no sync.
            composeRule.runOnUiThread {
                host.setRlvaEnabled(true)
                host.session.rlva.enabled = true
                val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownearby=n")
                setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            }
            composeRule.waitForIdle()

            assertFalse("canShowNearby must be false under @shownearby=n", host.canShowNearby.value)
            assertNull("Active tracking must stop when canShowNearby becomes false", host.miniMapState.value.trackedAvatarId)
            assertNull("Active beacon must clear when canShowNearby becomes false", host.activeBeacon.value)

            composeRule.runOnUiThread {
                setSessionFlow(
                    host.session,
                    "_nearby",
                    listOf(
                        NearbyAvatar(
                            id = trackedId,
                            name = "Alice Resident",
                            x = 162,
                            y = 170,
                            z = 31,
                            distance = 52.0,
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()
            assertNull("Nearby updates must not sync beacon while canShowNearby is false", host.activeBeacon.value)
        } finally {
            host.stopTrackingMiniMapAvatar()
            host.setActiveBeacon(null)
            host.setRlvaEnabled(false)
            host.session.rlva.enabled = false
            host.session.rlva.clearAll()
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        }
    }
}
