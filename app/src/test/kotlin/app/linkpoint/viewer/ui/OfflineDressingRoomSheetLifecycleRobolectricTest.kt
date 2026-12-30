package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.OutfitLookbookStore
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
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val attachedSurfaces = ArrayList<TextureView>()
        val appliedTiers = ArrayList<DeviceTier>()
        val trimmedTiers = ArrayList<MemoryTrimTier>()
        val gpuCacheInvalidations = ArrayList<Triple<Boolean, Boolean, Boolean>>()
        val cameraUpdates = ArrayList<DressingRoomCameraState>()
        val appliedPosePresets = ArrayList<DressingRoomPosePreset>()
        val appliedLightingPresets = ArrayList<DressingRoomLightingPreset>()
        val capturedPortraitPolicies = ArrayList<PixelCopyCapturePolicy>()
        var destroyCount: Int = 0
            private set

        override fun attach(textureView: TextureView) {
            val _ = attachedSurfaces.add(textureView)
        }

        override fun updateSettings(settings: DressingRoomRenderSettings) = Unit

        override fun updateCamera(next: DressingRoomCameraState) {
            val _ = cameraUpdates.add(next)
        }

        override fun setPosePreset(preset: DressingRoomPosePreset) {
            val _ = appliedPosePresets.add(preset)
        }

        override fun setLightingPreset(preset: DressingRoomLightingPreset) {
            val _ = appliedLightingPresets.add(preset)
        }

        override fun capturePortraitBitmap(
            capturePolicy: PixelCopyCapturePolicy,
            onResult: (Bitmap?) -> Unit,
        ) {
            val _ = capturedPortraitPolicies.add(capturePolicy)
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
                "Toggling filamentApiPreference in OfflineDressingRoomSheet must attach a distinct TextureView",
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
                "Switching outfit snapshot in OfflineDressingRoomSheet must attach a distinct TextureView",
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

            val expectedCamera = firstRenderer.cameraUpdates.last()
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
            assertEquals(expectedCamera, afterToggleRenderer.cameraUpdates.last())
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
            assertEquals(expectedCamera, afterApiSwitchRenderer.cameraUpdates.last())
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

            assertNotEquals(DressingRoomCameraState.reset(), firstRenderer.cameraUpdates.last())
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
            assertEquals(DressingRoomCameraState.reset(), secondRenderer.cameraUpdates.last())
            assertEquals(DressingRoomPosePreset.NEUTRAL, secondRenderer.appliedPosePresets.last())
            assertEquals(DressingRoomLightingPreset.SOFT_STUDIO, secondRenderer.appliedLightingPresets.last())
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    private fun mountDressingRoomForGestureTest(): Pair<FakeDressingRoomRenderer, RenderEngineBackend> {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Gesture Outfit",
            itemCount = 3,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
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
                    preFlightEvaluator = supportedPreFlight,
                    rendererFactory = rendererFactory,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            createdRenderers.size == 1 && createdRenderers[0].attachedSurfaces.isNotEmpty()
        }
        composeRule.waitForIdle()
        return createdRenderers[0] to previousBackend
    }

    @Test
    fun continuousMultiStepDragOrbitAccumulatesAcrossRecompositions() {
        val (renderer, previousBackend) = mountDressingRoomForGestureTest()
        try {
            val surface = composeRule.onNodeWithTag("offline_dressing_room_3d_surface")
            val _ = surface.assertIsDisplayed()

            val _ = surface.performTouchInput {
                down(pointerId = 0, position = center)
                moveBy(pointerId = 0, delta = Offset(60f, 0f))
            }
            composeRule.waitForIdle()
            val afterFirstStepCount = renderer.cameraUpdates.size
            assertTrue(
                "First drag step past touch slop should emit at least one camera update",
                afterFirstStepCount >= 1,
            )
            val afterFirstStep = renderer.cameraUpdates.last()

            val _ = surface.performTouchInput {
                moveBy(pointerId = 0, delta = Offset(60f, 20f))
            }
            composeRule.waitForIdle()
            val afterSecondStepCount = renderer.cameraUpdates.size
            assertTrue(
                "Second drag step without lifting finger must continue emitting updates after recomposition",
                afterSecondStepCount > afterFirstStepCount,
            )
            val afterSecondStep = renderer.cameraUpdates.last()

            val _ = surface.performTouchInput {
                moveBy(pointerId = 0, delta = Offset(60f, 20f))
                up(pointerId = 0)
            }
            composeRule.waitForIdle()
            val afterThirdStepCount = renderer.cameraUpdates.size
            assertTrue(
                "Third drag step without lifting finger must continue emitting updates",
                afterThirdStepCount > afterSecondStepCount,
            )
            val finalState = renderer.cameraUpdates.last()

            assertTrue(
                "Continuous positive X drag should decrease yaw progressively (first=${afterFirstStep.yawDeg}, second=${afterSecondStep.yawDeg}, final=${finalState.yawDeg})",
                finalState.yawDeg < afterSecondStep.yawDeg && afterSecondStep.yawDeg < afterFirstStep.yawDeg,
            )
            assertTrue(
                "Continuous positive Y drag should increase pitch progressively (first=${afterFirstStep.pitchDeg}, second=${afterSecondStep.pitchDeg}, final=${finalState.pitchDeg})",
                finalState.pitchDeg > afterSecondStep.pitchDeg && afterSecondStep.pitchDeg > afterFirstStep.pitchDeg,
            )
            assertEquals(
                "Single-finger drag must preserve camera distance",
                DressingRoomCameraState.DEFAULT_DISTANCE_METERS,
                finalState.distanceMeters,
                0.001f,
            )
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun continuousMultiStepPinchZoomAccumulatesAcrossRecompositions() {
        val (renderer, previousBackend) = mountDressingRoomForGestureTest()
        try {
            val surface = composeRule.onNodeWithTag("offline_dressing_room_3d_surface")
            val _ = surface.assertIsDisplayed()

            val _ = surface.performTouchInput {
                down(pointerId = 0, position = center - Offset(40f, 0f))
                down(pointerId = 1, position = center + Offset(40f, 0f))
                moveTo(pointerId = 0, position = center - Offset(80f, 0f))
                moveTo(pointerId = 1, position = center + Offset(80f, 0f))
            }
            composeRule.waitForIdle()
            val afterFirstPinchCount = renderer.cameraUpdates.size
            assertTrue(
                "First pinch step should emit a camera update",
                afterFirstPinchCount >= 1,
            )
            val afterFirstPinch = renderer.cameraUpdates.last()

            val _ = surface.performTouchInput {
                moveTo(pointerId = 0, position = center - Offset(120f, 0f))
                moveTo(pointerId = 1, position = center + Offset(120f, 0f))
            }
            composeRule.waitForIdle()
            val afterSecondPinchCount = renderer.cameraUpdates.size
            assertTrue(
                "Second pinch step without lifting fingers must continue emitting updates after recomposition",
                afterSecondPinchCount > afterFirstPinchCount,
            )
            val afterSecondPinch = renderer.cameraUpdates.last()

            val _ = surface.performTouchInput {
                moveTo(pointerId = 0, position = center - Offset(160f, 0f))
                moveTo(pointerId = 1, position = center + Offset(160f, 0f))
                up(pointerId = 0)
                up(pointerId = 1)
            }
            composeRule.waitForIdle()
            val afterThirdPinchCount = renderer.cameraUpdates.size
            assertTrue(
                "Third pinch step without lifting fingers must continue emitting updates",
                afterThirdPinchCount > afterSecondPinchCount,
            )
            val finalState = renderer.cameraUpdates.last()

            assertTrue(
                "Pinch-out should zoom closer across steps (default=${DressingRoomCameraState.DEFAULT_DISTANCE_METERS}, first=${afterFirstPinch.distanceMeters}, second=${afterSecondPinch.distanceMeters}, final=${finalState.distanceMeters})",
                finalState.distanceMeters < afterSecondPinch.distanceMeters &&
                    afterSecondPinch.distanceMeters < afterFirstPinch.distanceMeters &&
                    afterFirstPinch.distanceMeters < DressingRoomCameraState.DEFAULT_DISTANCE_METERS,
            )
            assertTrue(
                "Pinch zoom distance must remain clamped at or above MIN_DISTANCE_METERS",
                finalState.distanceMeters >= DressingRoomCameraState.MIN_DISTANCE_METERS,
            )
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun resetCameraButtonRestoresDefaultStateAfterOrbitAndZoom() {
        val (renderer, previousBackend) = mountDressingRoomForGestureTest()
        try {
            val surface = composeRule.onNodeWithTag("offline_dressing_room_3d_surface")
            val _ = surface.assertIsDisplayed()

            val _ = surface.performTouchInput {
                down(pointerId = 0, position = center)
                moveBy(pointerId = 0, delta = Offset(80f, 30f))
                up(pointerId = 0)
            }
            composeRule.waitForIdle()
            val _ = surface.performTouchInput {
                down(pointerId = 0, position = center - Offset(40f, 0f))
                down(pointerId = 1, position = center + Offset(40f, 0f))
                moveTo(pointerId = 0, position = center - Offset(100f, 0f))
                moveTo(pointerId = 1, position = center + Offset(100f, 0f))
                up(pointerId = 0)
                up(pointerId = 1)
            }
            composeRule.waitForIdle()
            assertTrue(
                "Orbit and zoom should move camera away from default state",
                renderer.cameraUpdates.isNotEmpty() && renderer.cameraUpdates.last() != DressingRoomCameraState.reset(),
            )

            val countBeforeReset = renderer.cameraUpdates.size
            val _ = composeRule.onNodeWithTag("offline_dressing_room_reset_camera").performClick()
            composeRule.waitForIdle()

            assertTrue(
                "Clicking reset camera must emit a camera update",
                renderer.cameraUpdates.size > countBeforeReset,
            )
            assertEquals(
                "Reset camera must restore DressingRoomCameraState.reset()",
                DressingRoomCameraState.reset(),
                renderer.cameraUpdates.last(),
            )
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun singleTapCameraControlButtonsOrbitAndZoomProgressively() {
        val (renderer, previousBackend) = mountDressingRoomForGestureTest()
        try {
            val controlTags = listOf(
                "offline_dressing_room_orbit_left",
                "offline_dressing_room_orbit_right",
                "offline_dressing_room_orbit_up",
                "offline_dressing_room_orbit_down",
                "offline_dressing_room_zoom_in",
                "offline_dressing_room_zoom_out",
            )
            for (tag in controlTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }

            val initial = DressingRoomCameraState.reset()

            val _ = composeRule.onNodeWithTag("offline_dressing_room_orbit_left")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val afterLeft = renderer.cameraUpdates.last()
            assertEquals(initial.orbit(-24f, 0f), afterLeft)
            assertTrue("Orbit left should increase yaw", afterLeft.yawDeg > initial.yawDeg)

            val _ = composeRule.onNodeWithTag("offline_dressing_room_orbit_right")
                .performScrollTo()
                .performClick()
            val _ = composeRule.onNodeWithTag("offline_dressing_room_orbit_right")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val afterRight = renderer.cameraUpdates.last()
            assertEquals(afterLeft.orbit(24f, 0f).orbit(24f, 0f), afterRight)
            assertTrue("Orbit right should decrease yaw progressively", afterRight.yawDeg < initial.yawDeg)

            val _ = composeRule.onNodeWithTag("offline_dressing_room_orbit_up")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val afterUp = renderer.cameraUpdates.last()
            assertEquals(afterRight.orbit(0f, -24f), afterUp)
            assertTrue("Orbit up should decrease pitch", afterUp.pitchDeg < afterRight.pitchDeg)

            val _ = composeRule.onNodeWithTag("offline_dressing_room_orbit_down")
                .performScrollTo()
                .performClick()
            val _ = composeRule.onNodeWithTag("offline_dressing_room_orbit_down")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val afterDown = renderer.cameraUpdates.last()
            assertEquals(afterUp.orbit(0f, 24f).orbit(0f, 24f), afterDown)
            assertTrue("Orbit down should increase pitch progressively", afterDown.pitchDeg > afterRight.pitchDeg)

            val _ = composeRule.onNodeWithTag("offline_dressing_room_zoom_in")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val afterZoomIn = renderer.cameraUpdates.last()
            assertEquals(afterDown.zoom(1.1f), afterZoomIn)
            assertTrue("Zoom in should reduce distance", afterZoomIn.distanceMeters < afterDown.distanceMeters)

            val _ = composeRule.onNodeWithTag("offline_dressing_room_zoom_out")
                .performScrollTo()
                .performClick()
            val _ = composeRule.onNodeWithTag("offline_dressing_room_zoom_out")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val afterZoomOut = renderer.cameraUpdates.last()
            assertEquals(afterZoomIn.zoom(0.9f).zoom(0.9f), afterZoomOut)
            assertTrue("Zoom out should increase distance progressively", afterZoomOut.distanceMeters > afterDown.distanceMeters)

            // Switching to 2D fallback hides single-tap camera controls.
            val _ = composeRule.onNodeWithTag("offline_dressing_room_toggle_mode")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("offline_dressing_room_camera_controls").assertDoesNotExist()
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun modeToggleChipExposesSwitchSemanticsAndCurrentModeStateDescription() {
        val (_, previousBackend) = mountDressingRoomForGestureTest()
        try {
            val toggleNode = composeRule.onNodeWithTag("offline_dressing_room_toggle_mode")
            val _ = toggleNode
                .performScrollTo()
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "3D"))

            val _ = toggleNode.performClick()
            composeRule.waitForIdle()

            val _ = toggleNode
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "2D"))

            val _ = toggleNode.performClick()
            composeRule.waitForIdle()

            val _ = toggleNode
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "3D"))
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun openingDressingRoomTrimsParkedHostRenderersBeforeEngineConstructionOnStandardDevice() {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Pre-Trim Standard Outfit",
            itemCount = 2,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val events = ArrayList<String>()
        val parkedRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = events.add("host_trim:$tier")
            }
        }
        val createdRenderers = ArrayList<FakeDressingRoomRenderer>()
        val previousTier = host._deviceTier.value
        val previousBackend = host.renderEngineBackend.value

        host._deviceTier.value = DeviceTier.STANDARD
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
        host.registerActiveRenderEngine(parkedRenderer)
        events.clear()

        val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, _ ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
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
                        preFlightEvaluator = supportedPreFlight,
                        rendererFactory = { _, _, _, _ ->
                            val _ = events.add("dressing_room_engine_construct")
                            FakeDressingRoomRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].attachedSurfaces.isNotEmpty()
            }

            val constructIndex = events.indexOf("dressing_room_engine_construct")
            assertTrue("Dressing room renderer factory must run: $events", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "Parked host renderer must receive NORMAL pre-launch trim before Dressing Room construction: $events",
                preConstructEvents.contains("host_trim:${MemoryTrimTier.NORMAL}"),
            )
            val renderer = createdRenderers.single()
            assertTrue(
                "Newly constructed Dressing Room renderer must not be trimmed during launch",
                renderer.trimmedTiers.isEmpty(),
            )
            assertEquals(0, renderer.destroyCount)
        } finally {
            host.unregisterActiveRenderEngine(parkedRenderer)
            host._deviceTier.value = previousTier
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun openingDressingRoomOnConstrainedDeviceDispatchesAggressivePreLaunchTrim() {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Pre-Trim Constrained Outfit",
            itemCount = 2,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val events = ArrayList<String>()
        val parkedRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = events.add("host_trim:$tier")
            }
        }
        val createdRenderers = ArrayList<FakeDressingRoomRenderer>()
        val previousTier = host._deviceTier.value
        val previousBackend = host.renderEngineBackend.value

        host._deviceTier.value = DeviceTier.CONSTRAINED
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
        host.registerActiveRenderEngine(parkedRenderer)
        events.clear()

        val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> DressingRoomPreFlightDecision =
            { _, backend, _ ->
                DressingRoomPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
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
                        preFlightEvaluator = supportedPreFlight,
                        rendererFactory = { _, _, _, _ ->
                            val _ = events.add("dressing_room_engine_construct")
                            FakeDressingRoomRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                createdRenderers.size == 1 && createdRenderers[0].attachedSurfaces.isNotEmpty()
            }

            val constructIndex = events.indexOf("dressing_room_engine_construct")
            assertTrue("Dressing room renderer factory must run: $events", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "Constrained device must dispatch AGGRESSIVE pre-launch trim before Dressing Room construction: $events",
                preConstructEvents.contains("host_trim:${MemoryTrimTier.AGGRESSIVE}"),
            )
            assertTrue(
                "Newly constructed Dressing Room renderer must not be trimmed during constrained launch",
                createdRenderers.single().trimmedTiers.isEmpty(),
            )
        } finally {
            host.unregisterActiveRenderEngine(parkedRenderer)
            host._deviceTier.value = previousTier
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun openingDressingRoomSkipsPreLaunchTrimWhenSnapshotMissingOrFilamentUnsupported() {
        val missingSnapshotEntry = OfflineOutfitEntry(
            folderId = UUID.randomUUID(),
            name = "Missing Snapshot Outfit",
            itemCount = 1,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = false,
        )
        val validFolderId = UUID.randomUUID()
        saveTestSnapshot(validFolderId)
        val validEntry = OfflineOutfitEntry(
            folderId = validFolderId,
            name = "Unsupported Backend Outfit",
            itemCount = 1,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val receivedTrims = ArrayList<MemoryTrimTier>()
        val parkedRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = receivedTrims.add(tier)
            }
        }
        var factoryCalls = 0
        var activeEntry by mutableStateOf(missingSnapshotEntry)
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
        host.registerActiveRenderEngine(parkedRenderer)
        receivedTrims.clear()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineDressingRoomSheet(
                        host = host,
                        account = account,
                        entry = activeEntry,
                        fallbackTitle = "Outfit",
                        isQueuedForNextLogin = false,
                        onQueueForNextLogin = {},
                        onThumbnailSaved = {},
                        onDismiss = {},
                        preFlightEvaluator = { _, backend, _ ->
                            DressingRoomPreFlightDecision(
                                activeBackend = backend,
                                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                                fallbackReason = null,
                            )
                        },
                        rendererFactory = { _, _, _, _ ->
                            factoryCalls++
                            FakeDressingRoomRenderer()
                        },
                    )
                }
            }

            composeRule.waitForIdle()
            assertEquals("Renderer must not be created when snapshot is null", 0, factoryCalls)
            assertTrue("Pre-launch trim must be skipped when snapshot is null", receivedTrims.isEmpty())

            composeRule.runOnUiThread {
                host.renderEngineBackend.value = RenderEngineBackend.OPENGL_ES
                activeEntry = validEntry
            }
            composeRule.waitForIdle()

            assertEquals("Renderer must not be created when Filament is unsupported", 0, factoryCalls)
            assertFalse("Pre-launch trim must be skipped when Filament is unsupported", receivedTrims.isNotEmpty())
        } finally {
            host.unregisterActiveRenderEngine(parkedRenderer)
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun savePortraitRequestsThumbnailBoundedCapturePolicy() {
        val folderId = UUID.randomUUID()
        saveTestSnapshot(folderId)
        val entry = OfflineOutfitEntry(
            folderId = folderId,
            name = "Bounded Portrait Outfit",
            itemCount = 2,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = true,
        )
        val fakeRenderer = FakeDressingRoomRenderer()
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT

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
                        preFlightEvaluator = { _, backend, _ ->
                            DressingRoomPreFlightDecision(
                                activeBackend = backend,
                                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                                fallbackReason = null,
                            )
                        },
                        rendererFactory = { _, _, _, _ -> fakeRenderer },
                    )
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("offline_dressing_room_save_portrait")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            assertEquals(
                listOf(
                    PixelCopyCapturePolicy.FixedMaxLongEdge(
                        maxOf(OutfitLookbookStore.MAX_THUMB_WIDTH, OutfitLookbookStore.MAX_THUMB_HEIGHT),
                    ),
                ),
                fakeRenderer.capturedPortraitPolicies,
            )
        } finally {
            host.renderEngineBackend.value = previousBackend
        }
    }
}
