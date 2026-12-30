package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfile
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.data.ParcelVenueSnapshot
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

private class ControllerTestSharedPreferences : SharedPreferences {
    private val data = LinkedHashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = value
            }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = values.toSet()
            }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key)
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            staged.clear()
            removals.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) data.clear()
            removals.forEach { data.remove(it) }
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

@RunWith(RobolectricTestRunner::class)
class ParcelVenueProfileControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createViewerHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("parcel_venue_bridge_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return ViewerHost(app, prefs)
    }

    private fun createBridgeController(host: ViewerHost): ParcelVenueProfileController = ParcelVenueProfileController(
        store = host.parcelVenueProfileStore,
        captureBaseline = { ParcelVenueProfileController.captureViewerBaseline(host) },
        captureRuntimeCaps = { ParcelVenueProfileController.captureViewerRuntimeCaps(host) },
        applyProfileSnapshot = { resolved -> ParcelVenueProfileController.applyResolvedToViewer(host, resolved) },
        restoreBaseline = { baseline, caps -> ParcelVenueProfileController.restoreBaselineToViewer(host, baseline, caps) },
        emitBanner = { },
        clockMs = { 1_700_000_000_000L },
    )

    private class FakeViewerState {
        var graphics: GraphicsQualitySnapshot = GraphicsPreset.HIGH.toSnapshot()
        var venue: ParcelVenueSnapshot = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.HIGH.key,
            drawDistanceMeters = 192f,
            maxAvatarComplexity = 150_000,
            musicOn = false,
            musicVolume = 0.7f,
            mediaOn = true,
            voiceMuted = false,
            miniMapVisible = true,
        )
        var caps: ParcelVenueRuntimeCaps = ParcelVenueRuntimeCaps()
        var lastBanner: AutomationBannerState? = null
        var applyCount: Int = 0
        var restoreCount: Int = 0

        fun captureBaseline(): ParcelVenueBaseline = ParcelVenueBaseline(
            graphicsSnapshot = graphics,
            venueSnapshot = venue,
        )

        fun apply(resolved: ParcelVenueResolvedApply) {
            applyCount++
            resolved.effectivePresetSnapshot?.let { graphics = it }
            venue = resolved.effective
        }

        fun restore(baseline: ParcelVenueBaseline, @Suppress("UNUSED_PARAMETER") caps: ParcelVenueRuntimeCaps) {
            restoreCount++
            graphics = baseline.graphicsSnapshot
            venue = baseline.venueSnapshot
        }
    }

    private fun parcel(localId: Int, name: String, uuid: UUID? = null): ParcelInfo = ParcelInfo(
        localId = localId,
        name = name,
        description = "",
        areaSqm = 2048,
        ownerId = null,
        maxPrims = 500,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
        parcelId = uuid,
    )

    private fun createHarness(): Triple<ParcelVenueProfileStore, FakeViewerState, ParcelVenueProfileController> {
        val prefs = Prefs(ControllerTestSharedPreferences(), DeviceTierDefaults.STANDARD)
        val store = ParcelVenueProfileStore(prefs)
        val fake = FakeViewerState()
        val controller = ParcelVenueProfileController(
            store = store,
            captureBaseline = fake::captureBaseline,
            captureRuntimeCaps = { fake.caps },
            applyProfileSnapshot = fake::apply,
            restoreBaseline = fake::restore,
            emitBanner = { fake.lastBanner = it },
            clockMs = { 1_700_000_000_000L },
        )
        return Triple(store, fake, controller)
    }

    @Test
    fun enteringSavedParcelAppliesOverridesAndLeavingRestoresExactBaseline() {
        val (store, fake, controller) = createHarness()
        val clubUuid = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val homeUuid = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")

        val clubSnapshot = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.MID.key,
            drawDistanceMeters = 96f,
            maxAvatarComplexity = 80_000,
            musicOn = true,
            musicVolume = 0.45f,
            mediaOn = false,
            voiceMuted = true,
            miniMapVisible = false,
        )
        val _ = store.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = clubUuid.toString()),
                parcelName = "Neon Pulse Club",
                regionName = "Mainstage",
                snapshot = clubSnapshot,
            ),
        )

        val initialBaseline = fake.venue

        // Arrive at club: applies profile and shows Undo banner.
        controller.onLocationChanged(
            ParcelVenueLocation(
                gridScope = "second_life",
                regionHandle = 100L,
                regionName = "Mainstage",
                parcel = parcel(1, "Neon Pulse Club", clubUuid),
                isConnected = true,
            ),
        )
        assertEquals(clubSnapshot, fake.venue)
        assertTrue(controller.uiState.value.isProfileApplied)
        assertTrue(controller.uiState.value.hasActiveBaseline)
        assertEquals(ParcelVenueProfileController.ACTION_UNDO, fake.lastBanner?.actionLabel)
        assertTrue(fake.lastBanner?.isVenueProfile == true)

        // Same parcel re-emitted (metadata refresh) does not re-apply.
        controller.onLocationChanged(
            ParcelVenueLocation(
                gridScope = "second_life",
                regionHandle = 100L,
                regionName = "Mainstage",
                parcel = parcel(1, "Neon Pulse Club", clubUuid),
                isConnected = true,
            ),
        )
        assertEquals(1, fake.applyCount)

        // Leave club for unprofiled home parcel: restores baseline and shows Keep banner.
        controller.onLocationChanged(
            ParcelVenueLocation(
                gridScope = "second_life",
                regionHandle = 200L,
                regionName = "Quiet Cove",
                parcel = parcel(2, "My Home", homeUuid),
                isConnected = true,
            ),
        )
        assertEquals(initialBaseline, fake.venue)
        assertFalse(controller.uiState.value.isProfileApplied)
        assertFalse(controller.uiState.value.hasActiveBaseline)
        assertEquals(ParcelVenueProfileController.ACTION_KEEP, fake.lastBanner?.actionLabel)

        // Tapping Keep re-applies the exited club settings.
        assertTrue(controller.undoOrKeepBannerAction())
        assertEquals(clubSnapshot, fake.venue)
        assertNull(fake.lastBanner)
    }

    @Test
    fun hoppingDirectlyFromVenueAToVenueBRetainsOriginalPreVenueABaseline() {
        val (store, fake, controller) = createHarness()
        val clubUuid = UUID.randomUUID()
        val photoUuid = UUID.randomUUID()
        val homeUuid = UUID.randomUUID()

        val originalBaseline = fake.venue
        val clubSnapshot = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.LOW_MID.key,
            drawDistanceMeters = 80f,
            maxAvatarComplexity = 50_000,
            musicOn = true,
            musicVolume = 0.4f,
            mediaOn = false,
            voiceMuted = true,
            miniMapVisible = false,
        )
        val photoSnapshot = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.ULTRA.key,
            drawDistanceMeters = 256f,
            maxAvatarComplexity = 200_000,
            musicOn = false,
            musicVolume = 0.0f,
            mediaOn = false,
            voiceMuted = true,
            miniMapVisible = false,
        )

        val _ = store.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = clubUuid.toString()),
                parcelName = "Club A",
                snapshot = clubSnapshot,
            ),
        )
        val _ = store.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = photoUuid.toString()),
                parcelName = "Photo Region B",
                snapshot = photoSnapshot,
            ),
        )

        // Home -> Venue A
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 10L, "Club Sim", parcel(1, "Club A", clubUuid), isConnected = true),
        )
        assertEquals(clubSnapshot, fake.venue)

        // Venue A -> Venue B directly
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 20L, "Photo Sim", parcel(2, "Photo Region B", photoUuid), isConnected = true),
        )
        assertEquals(photoSnapshot, fake.venue)
        assertEquals(0, fake.restoreCount)

        // Venue B -> Unprofiled Home: must restore original pre-Venue-A baseline!
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 30L, "Home Sim", parcel(3, "Home", homeUuid), isConnected = true),
        )
        assertEquals(originalBaseline, fake.venue)
        assertEquals(1, fake.restoreCount)
    }

    @Test
    fun disconnectRestoresBaselineAndUndoAfterApplyRevertsImmediately() {
        val (store, fake, controller) = createHarness()
        val clubUuid = UUID.randomUUID()
        val original = fake.venue
        val _ = store.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = clubUuid.toString()),
                parcelName = "Club",
                snapshot = ParcelVenueSnapshot(drawDistanceMeters = 64f, voiceMuted = true),
            ),
        )

        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 10L, "Club Sim", parcel(1, "Club", clubUuid), isConnected = true),
        )
        assertEquals(64f, fake.venue.drawDistanceMeters)

        // Undo immediately restores baseline.
        assertTrue(controller.undoOrKeepBannerAction())
        assertEquals(original, fake.venue)
        assertFalse(controller.uiState.value.hasActiveBaseline)

        // Re-enter from another parcel, then disconnect -> restores baseline silently.
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 20L, "Other", parcel(2, "Other", UUID.randomUUID()), isConnected = true),
        )
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 10L, "Club Sim", parcel(1, "Club", clubUuid), isConnected = true),
        )
        assertEquals(64f, fake.venue.drawDistanceMeters)

        controller.onLocationChanged(
            ParcelVenueLocation("second_life", null, "", null, isConnected = false),
        )
        assertEquals(original, fake.venue)
        assertFalse(controller.uiState.value.hasActiveBaseline)
    }

    @Test
    fun pausedProfileAndAutoRevertOffBehaveCorrectly() {
        val (store, fake, controller) = createHarness()
        val pausedUuid = UUID.randomUUID()
        val stickyUuid = UUID.randomUUID()
        val original = fake.venue

        val _ = store.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = pausedUuid.toString()),
                parcelName = "Paused Club",
                snapshot = ParcelVenueSnapshot(drawDistanceMeters = 64f),
                paused = true,
            ),
        )
        val _ = store.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = stickyUuid.toString()),
                parcelName = "Sticky Studio",
                snapshot = ParcelVenueSnapshot(drawDistanceMeters = 112f),
                autoRevertOnExit = false,
            ),
        )

        // Paused venue does not apply.
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 1L, "Sim", parcel(1, "Paused Club", pausedUuid), isConnected = true),
        )
        assertEquals(original, fake.venue)
        assertFalse(controller.uiState.value.isProfileApplied)

        // Sticky venue applies, then leaving does NOT revert because autoRevertOnExit = false.
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 2L, "Sim", parcel(2, "Sticky Studio", stickyUuid), isConnected = true),
        )
        assertEquals(112f, fake.venue.drawDistanceMeters)

        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 3L, "Home", parcel(3, "Home", UUID.randomUUID()), isConnected = true),
        )
        assertEquals(112f, fake.venue.drawDistanceMeters)
        assertFalse(controller.uiState.value.hasActiveBaseline)
    }

    @Test
    fun cellularDataSaverBatterySaverAndThermalCapsClampVenueProfileOverrides() {
        val requestedHigh = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.ULTRA.key,
            drawDistanceMeters = 256f,
            maxAvatarComplexity = 200_000,
            musicOn = true,
            musicVolume = 0.8f,
            mediaOn = true,
            voiceMuted = false,
            miniMapVisible = true,
        )
        val currentQuiet = ParcelVenueSnapshot(
            musicOn = false,
            mediaOn = false,
        )

        // Cellular Data Saver (STRICT = 256px) blocks turning streams ON and clamps textures & preloading.
        val cellularResolved = ParcelVenueProfilePolicy.resolveApply(
            requested = requestedHigh,
            caps = ParcelVenueRuntimeCaps(
                cellularDataSaverActive = true,
                cellularDataSaverPreset = CellularDataSaverPreset.STRICT,
            ),
            currentSettings = currentQuiet,
        )
        assertTrue(cellularResolved.clampedByDeviceLimits)
        assertFalse("Cellular Data Saver must block enabling parcel music stream", cellularResolved.effective.musicOn)
        assertFalse("Cellular Data Saver must block enabling parcel media stream", cellularResolved.effective.mediaOn)
        assertEquals(256, cellularResolved.effectivePresetSnapshot?.maxTextureDimension)
        assertEquals(false, cellularResolved.effectivePresetSnapshot?.predictiveTexturePreloading)

        // Thermal protection caps preset to LOW, draw distance to 64m, complexity to 35k.
        val thermalResolved = ParcelVenueProfilePolicy.resolveApply(
            requested = requestedHigh,
            caps = ParcelVenueRuntimeCaps(thermalProtectionActive = true),
            currentSettings = currentQuiet,
        )
        assertTrue(thermalResolved.clampedByDeviceLimits)
        assertEquals(GraphicsPreset.LOW, thermalResolved.effectiveGraphicsPreset)
        assertEquals(ParcelVenueProfilePolicy.THERMAL_MAX_DRAW_DISTANCE_METERS, thermalResolved.effective.drawDistanceMeters)
        assertEquals(ParcelVenueProfilePolicy.THERMAL_MAX_AVATAR_COMPLEXITY, thermalResolved.effective.maxAvatarComplexity)

        // Battery saver caps preset to LOW_MID, draw distance to 96m, complexity to 60k.
        val batteryResolved = ParcelVenueProfilePolicy.resolveApply(
            requested = requestedHigh,
            caps = ParcelVenueRuntimeCaps(batterySaverActive = true),
            currentSettings = currentQuiet,
        )
        assertTrue(batteryResolved.clampedByDeviceLimits)
        assertEquals(GraphicsPreset.LOW_MID, batteryResolved.effectiveGraphicsPreset)
        assertEquals(ParcelVenueProfilePolicy.BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS, batteryResolved.effective.drawDistanceMeters)
        assertEquals(ParcelVenueProfilePolicy.BATTERY_SAVER_MAX_AVATAR_COMPLEXITY, batteryResolved.effective.maxAvatarComplexity)
    }

    @Test
    fun viewerHostBridgePreservesAllSevenDecoupledAvatarControlsAcrossEnterEditLeaveAndUndo() {
        val host = createViewerHost("avatar_scope")
        try {
            val controller = createBridgeController(host)
            val gridScope = host.activeGridCacheKey.value
            val clubUuid = UUID.fromString("cccccccc-1111-2222-3333-444444444444")
            val homeUuid = UUID.fromString("dddddddd-1111-2222-3333-444444444444")

            // Establish baseline world preset + customized decoupled avatar controls.
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setMaxAvatarComplexity(150_000)
            host.setGpuSkinningEnabled(false)
            host.setMaxNonImpostorAvatars(14)
            host.setAvatarLodFactor(2.25f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
            host.setAvatarDrawDistanceMeters(72f)
            host.setMaxAttachmentsPerAvatar(20)
            host.setAvatarPhysicsDetail(0.75f)

            val clubSnapshot = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.LOW.key,
                drawDistanceMeters = 64f,
                maxAvatarComplexity = 50_000,
                musicOn = true,
                musicVolume = 0.5f,
                mediaOn = false,
                voiceMuted = true,
                miniMapVisible = false,
            )
            val _ = host.parcelVenueProfileStore.upsert(
                ParcelVenueProfile(
                    key = ParcelVenueKey(gridScope = gridScope, parcelId = clubUuid.toString()),
                    parcelName = "Scoped Club",
                    regionName = "Mainstage",
                    snapshot = clubSnapshot,
                ),
            )

            // Enter saved parcel: world graphics + maxAvatarComplexity change, 7 avatar controls stay intact.
            controller.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 100L,
                    regionName = "Mainstage",
                    parcel = parcel(1, "Scoped Club", clubUuid),
                    isConnected = true,
                ),
            )
            val afterEnter = host.currentGraphicsSnapshot()
            assertTrue(
                "Entering saved parcel must apply LOW world graphics",
                afterEnter.approxEqualsWorld(GraphicsPreset.LOW.toSnapshot()),
            )
            assertEquals(64f, afterEnter.drawDistanceMeters, 1e-4f)
            assertEquals(50_000, afterEnter.maxAvatarComplexity)
            assertFalse("gpuSkinningEnabled must remain unchanged on enter", afterEnter.gpuSkinningEnabled)
            assertEquals(14, afterEnter.maxNonImpostorAvatars)
            assertEquals(2.25f, afterEnter.avatarLodFactor, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, afterEnter.avatarPbrMaterialsMode)
            assertEquals(72f, afterEnter.avatarDrawDistanceMeters, 1e-4f)
            assertEquals(20, afterEnter.maxAttachmentsPerAvatar)
            assertEquals(0.75f, afterEnter.avatarPhysicsDetail, 1e-4f)

            // Modify all 7 decoupled avatar controls while visiting the parcel.
            host.setGpuSkinningEnabled(true)
            host.setMaxNonImpostorAvatars(9)
            host.setAvatarLodFactor(1.75f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
            host.setAvatarDrawDistanceMeters(48f)
            host.setMaxAttachmentsPerAvatar(12)
            host.setAvatarPhysicsDetail(0.35f)

            // Leave parcel: restores baseline world graphics & complexity while preserving in-parcel avatar edits.
            controller.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 200L,
                    regionName = "Quiet Cove",
                    parcel = parcel(2, "Home", homeUuid),
                    isConnected = true,
                ),
            )
            val afterLeave = host.currentGraphicsSnapshot()
            assertTrue(
                "Leaving saved parcel must restore HIGH baseline world graphics",
                afterLeave.approxEqualsWorld(GraphicsPreset.HIGH.toSnapshot()),
            )
            assertEquals(150_000, afterLeave.maxAvatarComplexity)
            assertTrue("In-parcel gpuSkinningEnabled edit must survive exit", afterLeave.gpuSkinningEnabled)
            assertEquals(9, afterLeave.maxNonImpostorAvatars)
            assertEquals(1.75f, afterLeave.avatarLodFactor, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.FULL, afterLeave.avatarPbrMaterialsMode)
            assertEquals(48f, afterLeave.avatarDrawDistanceMeters, 1e-4f)
            assertEquals(12, afterLeave.maxAttachmentsPerAvatar)
            assertEquals(0.35f, afterLeave.avatarPhysicsDetail, 1e-4f)

            // Re-enter parcel, tweak avatar controls again, and tap Undo -> preserves new avatar edits.
            controller.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 100L,
                    regionName = "Mainstage",
                    parcel = parcel(1, "Scoped Club", clubUuid),
                    isConnected = true,
                ),
            )
            host.setAvatarLodFactor(1.5f)
            host.setMaxAttachmentsPerAvatar(16)
            assertTrue(controller.undoOrKeepBannerAction())

            val afterUndo = host.currentGraphicsSnapshot()
            assertTrue(
                "Undo must restore HIGH baseline world graphics",
                afterUndo.approxEqualsWorld(GraphicsPreset.HIGH.toSnapshot()),
            )
            assertEquals(150_000, afterUndo.maxAvatarComplexity)
            assertEquals(1.5f, afterUndo.avatarLodFactor, 1e-4f)
            assertEquals(16, afterUndo.maxAttachmentsPerAvatar)
        } finally {
            host.close()
        }
    }

    @Test
    fun viewerHostBridgeCaptureAndSavePreserveWorldPresetKeyWithCustomAvatarAndOpenGlEs() {
        val host = createViewerHost("preset_capture")
        try {
            val controller = createBridgeController(host)
            val gridScope = host.activeGridCacheKey.value
            val venueUuid = UUID.fromString("eeeeeeee-1111-2222-3333-444444444444")

            controller.onLocationChanged(
                ParcelVenueLocation(
                    gridScope = gridScope,
                    regionHandle = 300L,
                    regionName = "Gallery",
                    parcel = parcel(7, "Sky Gallery", venueUuid),
                    isConnected = true,
                ),
            )

            // Customize avatar controls on top of HIGH world preset.
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(95_000)
            host.setMaxNonImpostorAvatars(11)
            host.setAvatarLodFactor(2.0f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
            host.setAvatarDrawDistanceMeters(64f)
            host.setMaxAttachmentsPerAvatar(18)
            host.setAvatarPhysicsDetail(0.6f)

            val baselineWithCustomAvatar = ParcelVenueProfileController.captureViewerBaseline(host)
            assertEquals(GraphicsPreset.HIGH.key, baselineWithCustomAvatar.venueSnapshot.graphicsPresetKey)

            val savedWithCustomAvatar = controller.saveCurrentParcelProfile(autoRevertOnExit = true)
            assertNotNull(savedWithCustomAvatar)
            assertEquals(GraphicsPreset.HIGH.key, savedWithCustomAvatar!!.snapshot.graphicsPresetKey)

            // Diverge anti-aliasing from HIGH's TAA: Filament drops preset key, OpenGL ES preserves it.
            host.setAntiAliasingMode(AntiAliasingMode.NONE)
            host.updateRenderBackendStatus(
                host.renderBackendStatus.value.copy(activeBackend = RenderEngineBackend.FILAMENT),
            )
            assertNull(
                "Filament must not match HIGH when anti-aliasing differs",
                ParcelVenueProfileController.captureViewerBaseline(host).venueSnapshot.graphicsPresetKey,
            )

            host.updateRenderBackendStatus(
                host.renderBackendStatus.value.copy(activeBackend = RenderEngineBackend.OPENGL_ES),
            )
            assertEquals(
                "OpenGL ES must exclude anti-aliasing and preserve HIGH world preset key",
                GraphicsPreset.HIGH.key,
                ParcelVenueProfileController.captureViewerBaseline(host).venueSnapshot.graphicsPresetKey,
            )
            val savedOnOpenGlEs = controller.saveCurrentParcelProfile(autoRevertOnExit = true)
            assertNotNull(savedOnOpenGlEs)
            assertEquals(GraphicsPreset.HIGH.key, savedOnOpenGlEs!!.snapshot.graphicsPresetKey)
        } finally {
            host.close()
        }
    }
}
