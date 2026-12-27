package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotVec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.DressingRoomAssetAudit
import app.linkpoint.viewer.world.DressingRoomCameraState
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.DressingRoomPosePreset
import app.linkpoint.viewer.world.DressingRoomPreFlightDecision
import app.linkpoint.viewer.world.DressingRoomRenderSettings
import app.linkpoint.viewer.world.DressingRoomViewportRenderer
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class OfflineDressingRoomSheetLifecycleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    private val account = OfflineHubAccountOption(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Test Resident",
        canonicalScope = "agni:test-resident-surface-isolation",
        legacyAccountKey = "agni:test-resident-surface-isolation",
    )

    private class FakeDressingRoomRenderer : DressingRoomViewportRenderer {
        val attachedSurfaces = ArrayList<SurfaceView>()
        val appliedTiers = ArrayList<DeviceTier>()
        val trimmedTiers = ArrayList<MemoryTrimTier>()
        val gpuCacheInvalidations = ArrayList<Triple<Boolean, Boolean, Boolean>>()
        val updatedCameras = ArrayList<DressingRoomCameraState>()
        val appliedPosePresets = ArrayList<DressingRoomPosePreset>()
        val appliedLightingPresets = ArrayList<DressingRoomLightingPreset>()
        var destroyCount: Int = 0
            private set

        override fun attach(surfaceView: SurfaceView) {
            val _ = attachedSurfaces.add(surfaceView)
        }

        override fun updateSettings(settings: DressingRoomRenderSettings) = Unit

        override fun updateCamera(next: DressingRoomCameraState) {
            val _ = updatedCameras.add(next)
        }

        override fun setPosePreset(preset: DressingRoomPosePreset) {
            val _ = appliedPosePresets.add(preset)
        }

        override fun setLightingPreset(preset: DressingRoomLightingPreset) {
            val _ = appliedLightingPresets.add(preset)
        }

        override fun capturePortraitBitmap(onResult: (Bitmap?) -> Unit) {
            onResult(null)
        }

        override fun trimMemory(tier: MemoryTrimTier) {
            val _ = trimmedTiers.add(tier)
        }

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) {
            val _ = gpuCacheInvalidations.add(Triple(flushTextures, flushGeometry, flushMedia))
        }

        override fun applyDeviceTier(tier: DeviceTier) {
            val _ = appliedTiers.add(tier)
        }

        override fun destroy() {
            destroyCount++
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        host.savedAccounts.value = emptyList()
    }

    private fun saveTestSnapshot(folderId: UUID) {
        val snapshot = OutfitAppearanceSnapshot(
            folderId = folderId,
            gridKey = account.gridCacheKey,
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            visualParams = ByteArray(0),
            bakedSlotTextures = emptyMap(),
            attachments = emptyList(),
        )
        assertTrue(
            "Test fixture snapshot must save cleanly",
            host.outfitLookbookStore.saveAppearanceSnapshot(account.canonicalScope, snapshot),
        )
    }

    @Test
    fun togglingFilamentApiPreferenceIsolatesSurfaceViewAcrossRendererRecreations() {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Studio Outfit A",
            itemCount = 3,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val createdRenderers = ArrayList<Pair<FilamentBackendApi, FakeDressingRoomRenderer>>()
        val previousApi = host.filamentGraphicsApi.value
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
        host.filamentGraphicsApi.value = FilamentGraphicsApi.VULKAN

        val apiAwarePreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, apiPref ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = if (apiPref == FilamentGraphicsApi.VULKAN) {
                        FilamentBackendApi.VULKAN
                    } else {
                        FilamentBackendApi.OPENGL_ES
                    },
                    fallbackReason = null,
                )
            }

        val rendererFactory: (
            Context,
            OutfitAppearanceSnapshot,
            DressingRoomPreFlightDecision,
            (DressingRoomAssetAudit) -> Unit,
        ) -> DressingRoomViewportRenderer = { _, _, decision, _ ->
            FakeDressingRoomRenderer().also {
                val _ = createdRenderers.add(decision.activeFilamentApi to it)
            }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineDressingRoomSheet(
                        host = host,
                        account = account,
                        entry = entry,
                        fallbackTitle = "Outfit",
                        isQueuedForNextLogin = false,
                        onQueueForNextLogin = {},
                        onThumbnailSaved = {},
                        onDismiss = {},
                        preFlightEvaluator = apiAwarePreFlight,
                        rendererFactory = rendererFactory,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].second.attachedSurfaces.isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("offline_dressing_room_3d_surface").assertIsDisplayed()
            assertEquals(FilamentBackendApi.VULKAN, createdRenderers[0].first)
            assertEquals(0, createdRenderers[0].second.destroyCount)
            val firstSurface = createdRenderers[0].second.attachedSurfaces.last()

            composeRule.runOnUiThread {
                host.filamentGraphicsApi.value = FilamentGraphicsApi.OPENGL_ES
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 2 && createdRenderers[1].second.attachedSurfaces.isNotEmpty()
            }

            assertEquals(1, createdRenderers[0].second.destroyCount)
            assertEquals(FilamentBackendApi.OPENGL_ES, createdRenderers[1].first)
            val secondSurface = createdRenderers[1].second.attachedSurfaces.last()
            assertNotSame(
                "Toggling filamentApiPreference in OfflineDressingRoomSheet must attach a distinct SurfaceView",
                firstSurface,
                secondSurface,
            )
        } finally {
            host.filamentGraphicsApi.value = previousApi
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun switchingOutfitSnapshotIsolatesSurfaceViewAcrossRendererRecreations() {
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()
        saveTestSnapshot(folderA)
        saveTestSnapshot(folderB)
        val entryA = OfflineOutfitEntry(
            folderId = folderA,
            name = "Outfit Alpha",
            itemCount = 2,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val entryB = OfflineOutfitEntry(
            folderId = folderB,
            name = "Outfit Beta",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        var currentEntry by mutableStateOf(entryA)
        val createdRenderers = ArrayList<FakeDressingRoomRenderer>()
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT

        val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, _ ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
            }

        val rendererFactory: (
            Context,
            OutfitAppearanceSnapshot,
            DressingRoomPreFlightDecision,
            (DressingRoomAssetAudit) -> Unit,
        ) -> DressingRoomViewportRenderer = { _, _, _, _ ->
            FakeDressingRoomRenderer().also { val _ = createdRenderers.add(it) }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineDressingRoomSheet(
                        host = host,
                        account = account,
                        entry = currentEntry,
                        fallbackTitle = "Outfit",
                        isQueuedForNextLogin = false,
                        onQueueForNextLogin = {},
                        onThumbnailSaved = {},
                        onDismiss = {},
                        preFlightEvaluator = supportedPreFlight,
                        rendererFactory = rendererFactory,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].attachedSurfaces.isNotEmpty()
            }
            composeRule.waitForIdle()
            val firstSurface = createdRenderers[0].attachedSurfaces.last()

            composeRule.runOnIdle {
                currentEntry = entryB
            }
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 2 && createdRenderers[1].attachedSurfaces.isNotEmpty()
            }

            assertEquals(1, createdRenderers[0].destroyCount)
            val secondSurface = createdRenderers[1].attachedSurfaces.last()
            assertNotSame(
                "Switching outfit snapshot in OfflineDressingRoomSheet must attach a distinct SurfaceView",
                firstSurface,
                secondSurface,
            )
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun offlineDressingRoomSheetRegistersAndUnregistersRendererForGpuCacheInvalidation() {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Registry Outfit",
            itemCount = 2,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        var showSheet by mutableStateOf(true)
        val createdRenderers = ArrayList<FakeDressingRoomRenderer>()
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT

        val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, _ ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
            }

        val rendererFactory: (
            Context,
            OutfitAppearanceSnapshot,
            DressingRoomPreFlightDecision,
            (DressingRoomAssetAudit) -> Unit,
        ) -> DressingRoomViewportRenderer = { _, _, _, _ ->
            FakeDressingRoomRenderer().also { val _ = createdRenderers.add(it) }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showSheet) {
                        OfflineDressingRoomSheet(
                            host = host,
                            account = account,
                            entry = entry,
                            fallbackTitle = "Outfit",
                            isQueuedForNextLogin = false,
                            onQueueForNextLogin = {},
                            onThumbnailSaved = {},
                            onDismiss = {},
                            preFlightEvaluator = supportedPreFlight,
                            rendererFactory = rendererFactory,
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].attachedSurfaces.isNotEmpty()
            }
            val active = createdRenderers[0]
            assertTrue(
                "Active dressing room renderer must receive GPU cache invalidations while mounted",
                host.activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
                    flushTextures = true,
                    flushGeometry = false,
                    flushMedia = false,
                ),
            )
            assertEquals(listOf(Triple(true, false, false)), active.gpuCacheInvalidations)

            composeRule.runOnIdle {
                showSheet = false
            }
            composeRule.waitForIdle()

            assertEquals(1, active.destroyCount)
            val beforeDisposeCount = active.gpuCacheInvalidations.size
            val _ = host.activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
                flushTextures = true,
                flushGeometry = true,
                flushMedia = false,
            )
            assertEquals(
                "Disposed dressing room renderer must be unregistered from ActiveRenderEngineRegistry",
                beforeDisposeCount,
                active.gpuCacheInvalidations.size,
            )
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun recreatingRendererVia2dToggleAndApiSwitchPreservesCameraPoseAndLighting() {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Studio Outfit Sync",
            itemCount = 3,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val createdRenderers = ArrayList<Pair<FilamentBackendApi, FakeDressingRoomRenderer>>()
        val previousApi = host.filamentGraphicsApi.value
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
        host.filamentGraphicsApi.value = FilamentGraphicsApi.VULKAN

        val apiAwarePreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, apiPref ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = if (apiPref == FilamentGraphicsApi.VULKAN) {
                        FilamentBackendApi.VULKAN
                    } else {
                        FilamentBackendApi.OPENGL_ES
                    },
                    fallbackReason = null,
                )
            }

        val rendererFactory: (
            Context,
            OutfitAppearanceSnapshot,
            DressingRoomPreFlightDecision,
            (DressingRoomAssetAudit) -> Unit,
        ) -> DressingRoomViewportRenderer = { _, _, decision, _ ->
            FakeDressingRoomRenderer().also {
                val _ = createdRenderers.add(decision.activeFilamentApi to it)
            }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineDressingRoomSheet(
                        host = host,
                        account = account,
                        entry = entry,
                        fallbackTitle = "Outfit",
                        isQueuedForNextLogin = false,
                        onQueueForNextLogin = {},
                        onThumbnailSaved = {},
                        onDismiss = {},
                        preFlightEvaluator = apiAwarePreFlight,
                        rendererFactory = rendererFactory,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].second.attachedSurfaces.isNotEmpty()
            }
            val firstRenderer = createdRenderers[0].second

            val _ = composeRule.onNodeWithTag("offline_dressing_room_3d_surface")
                .performTouchInput { swipeRight() }
            val _ = composeRule.onNodeWithTag("offline_dressing_room_pose_heroic")
                .performScrollTo()
                .performClick()
            val _ = composeRule.onNodeWithTag("offline_dressing_room_light_rim_drama")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val expectedCamera = firstRenderer.updatedCameras.last()
            assertNotEquals(
                "Camera orbit gesture must move camera away from default state",
                DressingRoomCameraState.reset(),
                expectedCamera,
            )
            assertEquals(DressingRoomPosePreset.HEROIC, firstRenderer.appliedPosePresets.last())
            assertEquals(DressingRoomLightingPreset.RIM_DRAMA, firstRenderer.appliedLightingPresets.last())

            // Toggle to 2D fallback, then back to 3D so a new renderer instance is created.
            val _ = composeRule.onNodeWithTag("offline_dressing_room_toggle_mode")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_dressing_room_2d_fallback").assertIsDisplayed()
            assertEquals(1, firstRenderer.destroyCount)

            val _ = composeRule.onNodeWithTag("offline_dressing_room_toggle_mode")
                .performScrollTo()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 2 && createdRenderers[1].second.attachedSurfaces.isNotEmpty()
            }
            composeRule.waitForIdle()

            val afterToggleRenderer = createdRenderers[1].second
            assertEquals(expectedCamera, afterToggleRenderer.updatedCameras.last())
            assertEquals(DressingRoomPosePreset.HEROIC, afterToggleRenderer.appliedPosePresets.last())
            assertEquals(DressingRoomLightingPreset.RIM_DRAMA, afterToggleRenderer.appliedLightingPresets.last())

            // Switch graphics API to recreate the renderer again and verify state stays synced.
            composeRule.runOnUiThread {
                host.filamentGraphicsApi.value = FilamentGraphicsApi.OPENGL_ES
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 3 && createdRenderers[2].second.attachedSurfaces.isNotEmpty()
            }
            composeRule.waitForIdle()

            assertEquals(1, afterToggleRenderer.destroyCount)
            assertEquals(FilamentBackendApi.OPENGL_ES, createdRenderers[2].first)
            val afterApiSwitchRenderer = createdRenderers[2].second
            assertEquals(expectedCamera, afterApiSwitchRenderer.updatedCameras.last())
            assertEquals(DressingRoomPosePreset.HEROIC, afterApiSwitchRenderer.appliedPosePresets.last())
            assertEquals(DressingRoomLightingPreset.RIM_DRAMA, afterApiSwitchRenderer.appliedLightingPresets.last())
        } finally {
            host.filamentGraphicsApi.value = previousApi
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun switchingOutfitFolderIdResetsRecreatedRendererToDefaultViewportState() {
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()
        saveTestSnapshot(folderA)
        saveTestSnapshot(folderB)
        val entryA = OfflineOutfitEntry(
            folderId = folderA,
            name = "Outfit Alpha",
            itemCount = 2,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val entryB = OfflineOutfitEntry(
            folderId = folderB,
            name = "Outfit Beta",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        var currentEntry by mutableStateOf(entryA)
        val createdRenderers = ArrayList<FakeDressingRoomRenderer>()
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT

        val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, _ ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
            }

        val rendererFactory: (
            Context,
            OutfitAppearanceSnapshot,
            DressingRoomPreFlightDecision,
            (DressingRoomAssetAudit) -> Unit,
        ) -> DressingRoomViewportRenderer = { _, _, _, _ ->
            FakeDressingRoomRenderer().also { val _ = createdRenderers.add(it) }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineDressingRoomSheet(
                        host = host,
                        account = account,
                        entry = currentEntry,
                        fallbackTitle = "Outfit",
                        isQueuedForNextLogin = false,
                        onQueueForNextLogin = {},
                        onThumbnailSaved = {},
                        onDismiss = {},
                        preFlightEvaluator = supportedPreFlight,
                        rendererFactory = rendererFactory,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].attachedSurfaces.isNotEmpty()
            }
            val firstRenderer = createdRenderers[0]

            val _ = composeRule.onNodeWithTag("offline_dressing_room_3d_surface")
                .performTouchInput { swipeRight() }
            val _ = composeRule.onNodeWithTag("offline_dressing_room_pose_heroic")
                .performScrollTo()
                .performClick()
            val _ = composeRule.onNodeWithTag("offline_dressing_room_light_rim_drama")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            assertNotEquals(DressingRoomCameraState.reset(), firstRenderer.updatedCameras.last())
            assertEquals(DressingRoomPosePreset.HEROIC, firstRenderer.appliedPosePresets.last())
            assertEquals(DressingRoomLightingPreset.RIM_DRAMA, firstRenderer.appliedLightingPresets.last())

            composeRule.runOnIdle {
                currentEntry = entryB
            }
            composeRule.waitForIdle()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 2 && createdRenderers[1].attachedSurfaces.isNotEmpty()
            }
            composeRule.waitForIdle()

            val secondRenderer = createdRenderers[1]
            assertEquals(DressingRoomCameraState.reset(), secondRenderer.updatedCameras.last())
            assertEquals(DressingRoomPosePreset.NEUTRAL, secondRenderer.appliedPosePresets.last())
            assertEquals(DressingRoomLightingPreset.SOFT_STUDIO, secondRenderer.appliedLightingPresets.last())
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }
}
