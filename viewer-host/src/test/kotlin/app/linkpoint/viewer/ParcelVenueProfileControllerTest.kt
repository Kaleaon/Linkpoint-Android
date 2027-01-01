package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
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
import app.linkpoint.viewer.world.SsaoQuality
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

    private fun createRealHost(
        name: String,
        defaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("parcel_venue_bridge_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, defaults)
        return ViewerHost(app, prefs)
    }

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

        fun restore(baseline: ParcelVenueBaseline, caps: ParcelVenueRuntimeCaps) {
            restoreCount++
            val resolved = ParcelVenueProfilePolicy.resolveRestore(
                baseline = baseline,
                caps = caps,
                currentSettings = venue,
            )
            graphics = resolved.effectiveGraphicsSnapshot
            venue = resolved.effectiveVenueSnapshot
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
        assertEquals(
            AutomationBannerEvent.VenueProfileApplied(parcelName = "Neon Pulse Club"),
            fake.lastBanner?.event,
        )
        assertEquals(AutomationBannerAction.UNDO, fake.lastBanner?.action)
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
        assertEquals(
            AutomationBannerEvent.VenueProfileReverted(parcelName = "Neon Pulse Club"),
            fake.lastBanner?.event,
        )
        assertEquals(AutomationBannerAction.KEEP, fake.lastBanner?.action)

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
    fun runtimeCapsHasActiveLimitsIncludesConstrainedDeviceTier() {
        assertFalse(ParcelVenueRuntimeCaps(deviceTier = DeviceTier.STANDARD).hasActiveLimits)
        assertFalse(ParcelVenueRuntimeCaps(deviceTier = DeviceTier.HIGH_END).hasActiveLimits)
        assertTrue(ParcelVenueRuntimeCaps(deviceTier = DeviceTier.CONSTRAINED).hasActiveLimits)
    }

    @Test
    fun constrainedDeviceTierClampsApplyAndLeavesStandardAndHighEndUncapped() {
        val requestedUltra = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.ULTRA.key,
            drawDistanceMeters = ParcelVenueSnapshot.MAX_DRAW_DISTANCE_METERS,
            maxAvatarComplexity = 0, // Unlimited
            musicOn = true,
            musicVolume = 0.8f,
            mediaOn = true,
            voiceMuted = false,
            miniMapVisible = true,
        )
        val requestedHigh = requestedUltra.copy(
            graphicsPresetKey = GraphicsPreset.HIGH.key,
            drawDistanceMeters = 224f,
            maxAvatarComplexity = 200_000,
        )
        val current = ParcelVenueSnapshot()

        for (requested in listOf(requestedHigh, requestedUltra)) {
            val constrained = ParcelVenueProfilePolicy.resolveApply(
                requested = requested,
                caps = ParcelVenueRuntimeCaps(deviceTier = DeviceTier.CONSTRAINED),
                currentSettings = current,
            )
            assertTrue(constrained.clampedByDeviceLimits)
            assertEquals(GraphicsPreset.LOW, constrained.effectiveGraphicsPreset)
            assertEquals(GraphicsPreset.LOW.key, constrained.effective.graphicsPresetKey)
            assertEquals(DeviceTierDefaults.CONSTRAINED.drawDistanceMeters, constrained.effective.drawDistanceMeters)
            assertEquals(DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity, constrained.effective.maxAvatarComplexity)
            val snap = constrained.effectivePresetSnapshot
            assertNotNull(snap)
            assertEquals(0, snap!!.shadowDetail)
            assertEquals(SsaoQuality.OFF, snap.ssaoQuality)
            assertFalse(snap.ssrEnabled)
            assertEquals(AntiAliasingMode.NONE, snap.antiAliasingMode)
            assertFalse(snap.pbrMaterialsEnabled)
            assertEquals(DeviceTierDefaults.CONSTRAINED.drawDistanceMeters, snap.drawDistanceMeters)
            assertEquals(DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity, snap.maxAvatarComplexity)
        }

        // Standard and High-End devices with no active power/data flags must not be clamped.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val resolved = ParcelVenueProfilePolicy.resolveApply(
                requested = requestedUltra,
                caps = ParcelVenueRuntimeCaps(deviceTier = tier),
                currentSettings = current,
            )
            assertFalse("Expected no clamping on $tier", resolved.clampedByDeviceLimits)
            assertEquals(GraphicsPreset.ULTRA, resolved.effectiveGraphicsPreset)
            assertEquals(ParcelVenueSnapshot.MAX_DRAW_DISTANCE_METERS, resolved.effective.drawDistanceMeters)
            assertEquals(0, resolved.effective.maxAvatarComplexity)
            assertTrue(resolved.effectivePresetSnapshot!!.ssrEnabled)
            assertTrue(resolved.effectivePresetSnapshot.pbrMaterialsEnabled)
        }
    }

    @Test
    fun resolveRestoreClampsBaselineUnderThermalBatteryCellularAndConstrainedTier() {
        val highBaseline = ParcelVenueBaseline(
            graphicsSnapshot = GraphicsPreset.ULTRA.toSnapshot().copy(
                drawDistanceMeters = 256f,
                maxAvatarComplexity = 0, // Unlimited
            ),
            venueSnapshot = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.ULTRA.key,
                drawDistanceMeters = 256f,
                maxAvatarComplexity = 0,
                musicOn = true,
                musicVolume = 0.65f,
                mediaOn = true,
                voiceMuted = true,
                miniMapVisible = false,
            ),
        )

        // Uncapped on STANDARD and HIGH_END when no power/data limits are active.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val uncapped = ParcelVenueProfilePolicy.resolveRestore(
                baseline = highBaseline,
                caps = ParcelVenueRuntimeCaps(deviceTier = tier),
            )
            assertFalse(uncapped.clampedByDeviceLimits)
            assertEquals(highBaseline.graphicsSnapshot, uncapped.effectiveGraphicsSnapshot)
            assertEquals(highBaseline.venueSnapshot, uncapped.effectiveVenueSnapshot)
        }

        // Thermal protection and CONSTRAINED tier both cap restored baseline to LOW / 64m / 35k.
        val lowCapCases = listOf(
            ParcelVenueRuntimeCaps(thermalProtectionActive = true),
            ParcelVenueRuntimeCaps(deviceTier = DeviceTier.CONSTRAINED),
        )
        for (caps in lowCapCases) {
            val resolved = ParcelVenueProfilePolicy.resolveRestore(
                baseline = highBaseline,
                caps = caps,
            )
            assertTrue(resolved.clampedByDeviceLimits)
            assertEquals(GraphicsPreset.LOW.key, resolved.effectiveVenueSnapshot.graphicsPresetKey)
            assertEquals(64f, resolved.effectiveVenueSnapshot.drawDistanceMeters)
            assertEquals(35_000, resolved.effectiveVenueSnapshot.maxAvatarComplexity)
            assertEquals(64f, resolved.effectiveGraphicsSnapshot.drawDistanceMeters)
            assertEquals(35_000, resolved.effectiveGraphicsSnapshot.maxAvatarComplexity)
            assertEquals(0, resolved.effectiveGraphicsSnapshot.shadowDetail)
            assertEquals(SsaoQuality.OFF, resolved.effectiveGraphicsSnapshot.ssaoQuality)
            assertFalse(resolved.effectiveGraphicsSnapshot.ssrEnabled)
            assertEquals(AntiAliasingMode.NONE, resolved.effectiveGraphicsSnapshot.antiAliasingMode)
            assertFalse(resolved.effectiveGraphicsSnapshot.pbrMaterialsEnabled)
            // Audio, voice, and minimap preferences are preserved.
            assertTrue(resolved.effectiveVenueSnapshot.musicOn)
            assertEquals(0.65f, resolved.effectiveVenueSnapshot.musicVolume)
            assertTrue(resolved.effectiveVenueSnapshot.mediaOn)
            assertTrue(resolved.effectiveVenueSnapshot.voiceMuted)
            assertFalse(resolved.effectiveVenueSnapshot.miniMapVisible)
        }

        // Battery saver and thermal pre-throttle cap restored baseline to LOW_MID / 96m / 60k.
        val midCapCases = listOf(
            ParcelVenueRuntimeCaps(batterySaverActive = true),
            ParcelVenueRuntimeCaps(thermalPreThrottle = true),
        )
        for (caps in midCapCases) {
            val resolved = ParcelVenueProfilePolicy.resolveRestore(
                baseline = highBaseline,
                caps = caps,
            )
            assertTrue(resolved.clampedByDeviceLimits)
            assertEquals(GraphicsPreset.LOW_MID.key, resolved.effectiveVenueSnapshot.graphicsPresetKey)
            assertEquals(96f, resolved.effectiveVenueSnapshot.drawDistanceMeters)
            assertEquals(60_000, resolved.effectiveVenueSnapshot.maxAvatarComplexity)
            assertEquals(96f, resolved.effectiveGraphicsSnapshot.drawDistanceMeters)
            assertEquals(60_000, resolved.effectiveGraphicsSnapshot.maxAvatarComplexity)
            assertEquals(0, resolved.effectiveGraphicsSnapshot.shadowDetail)
            assertFalse(resolved.effectiveGraphicsSnapshot.ssrEnabled)
            assertEquals(AntiAliasingMode.FXAA, resolved.effectiveGraphicsSnapshot.antiAliasingMode)
        }

        // Cellular Data Saver clamps texture dimension, preloading, and blocks turning streams ON.
        val cellularResolved = ParcelVenueProfilePolicy.resolveRestore(
            baseline = highBaseline,
            caps = ParcelVenueRuntimeCaps(
                cellularDataSaverActive = true,
                cellularDataSaverPreset = CellularDataSaverPreset.STRICT,
            ),
            currentSettings = ParcelVenueSnapshot(musicOn = false, mediaOn = false),
        )
        assertTrue(cellularResolved.clampedByDeviceLimits)
        assertEquals(256, cellularResolved.effectiveGraphicsSnapshot.maxTextureDimension)
        assertFalse(cellularResolved.effectiveGraphicsSnapshot.predictiveTexturePreloading)
        assertFalse(cellularResolved.effectiveVenueSnapshot.musicOn)
        assertFalse(cellularResolved.effectiveVenueSnapshot.mediaOn)

        // Already-below-cap baseline is never raised on CONSTRAINED hardware.
        val lowBaseline = ParcelVenueBaseline(
            graphicsSnapshot = GraphicsPreset.LOW.toSnapshot().copy(
                drawDistanceMeters = 48f,
                maxAvatarComplexity = 20_000,
            ),
            venueSnapshot = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.LOW.key,
                drawDistanceMeters = 48f,
                maxAvatarComplexity = 20_000,
            ),
        )
        val lowResolved = ParcelVenueProfilePolicy.resolveRestore(
            baseline = lowBaseline,
            caps = ParcelVenueRuntimeCaps(deviceTier = DeviceTier.CONSTRAINED),
        )
        assertFalse(lowResolved.clampedByDeviceLimits)
        assertEquals(48f, lowResolved.effectiveGraphicsSnapshot.drawDistanceMeters)
        assertEquals(20_000, lowResolved.effectiveGraphicsSnapshot.maxAvatarComplexity)
    }

    @Test
    fun controllerClampsConstrainedApplyAndClampedRestoreOnExitUndoDisconnectPauseAndDelete() {
        val (store, fake, controller) = createHarness()
        val venueUuid = UUID.randomUUID()
        val homeUuid = UUID.randomUUID()

        val ultraProfile = ParcelVenueProfile(
            key = ParcelVenueKey(gridScope = "second_life", parcelId = venueUuid.toString()),
            parcelName = "Ultra Gallery",
            regionName = "Art Sim",
            snapshot = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.ULTRA.key,
                drawDistanceMeters = 256f,
                maxAvatarComplexity = 250_000,
                musicOn = true,
                musicVolume = 0.5f,
                mediaOn = true,
                voiceMuted = true,
                miniMapVisible = false,
            ),
        )
        val _ = store.upsert(ultraProfile)

        // 1. Entering Ultra parcel on CONSTRAINED tier clamps immediately and marks UI clamped.
        fake.caps = ParcelVenueRuntimeCaps(deviceTier = DeviceTier.CONSTRAINED)
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 1L, "Art Sim", parcel(1, "Ultra Gallery", venueUuid), isConnected = true),
        )
        assertTrue(controller.uiState.value.clampedByDeviceLimits)
        assertEquals(GraphicsPreset.LOW.key, fake.venue.graphicsPresetKey)
        assertEquals(64f, fake.venue.drawDistanceMeters)
        assertEquals(35_000, fake.venue.maxAvatarComplexity)
        assertEquals(0, fake.graphics.shadowDetail)

        // 2. Undo while CONSTRAINED restores clamped baseline (not uncapped HIGH baseline).
        assertTrue(controller.undoOrKeepBannerAction())
        assertEquals(GraphicsPreset.LOW.key, fake.venue.graphicsPresetKey)
        assertEquals(64f, fake.venue.drawDistanceMeters)
        assertEquals(35_000, fake.venue.maxAvatarComplexity)
        assertEquals(64f, fake.graphics.drawDistanceMeters)
        assertEquals(0, fake.graphics.shadowDetail)

        // 3. Reset baseline to HIGH on STANDARD, enter parcel, then thermal protection activates before exit.
        fake.caps = ParcelVenueRuntimeCaps(deviceTier = DeviceTier.STANDARD)
        fake.graphics = GraphicsPreset.HIGH.toSnapshot()
        fake.venue = ParcelVenueSnapshot(
            graphicsPresetKey = GraphicsPreset.HIGH.key,
            drawDistanceMeters = 224f,
            maxAvatarComplexity = 200_000,
            musicOn = false,
            musicVolume = 0.7f,
            mediaOn = true,
            voiceMuted = false,
            miniMapVisible = true,
        )
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 2L, "Home Sim", parcel(2, "Home", homeUuid), isConnected = true),
        )
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 1L, "Art Sim", parcel(1, "Ultra Gallery", venueUuid), isConnected = true),
        )
        assertFalse(controller.uiState.value.clampedByDeviceLimits)
        assertEquals(GraphicsPreset.ULTRA.key, fake.venue.graphicsPresetKey)

        // Thermal protection engages before leaving parcel -> exit restores clamped baseline.
        fake.caps = ParcelVenueRuntimeCaps(thermalProtectionActive = true)
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 2L, "Home Sim", parcel(2, "Home", homeUuid), isConnected = true),
        )
        assertEquals(GraphicsPreset.LOW.key, fake.venue.graphicsPresetKey)
        assertEquals(64f, fake.venue.drawDistanceMeters)
        assertEquals(35_000, fake.venue.maxAvatarComplexity)
        assertEquals(0, fake.graphics.shadowDetail)
        assertTrue(fake.venue.miniMapVisible)

        // 4. Battery saver engages before pause -> pause restores clamped baseline.
        fake.caps = ParcelVenueRuntimeCaps(deviceTier = DeviceTier.STANDARD)
        fake.graphics = GraphicsPreset.HIGH.toSnapshot()
        fake.venue = fake.venue.copy(
            graphicsPresetKey = GraphicsPreset.HIGH.key,
            drawDistanceMeters = 224f,
            maxAvatarComplexity = 200_000,
        )
        controller.onLocationChanged(
            ParcelVenueLocation("second_life", 1L, "Art Sim", parcel(1, "Ultra Gallery", venueUuid), isConnected = true),
        )
        fake.caps = ParcelVenueRuntimeCaps(batterySaverActive = true)
        controller.setCurrentParcelPaused(true)
        assertEquals(GraphicsPreset.LOW_MID.key, fake.venue.graphicsPresetKey)
        assertEquals(96f, fake.venue.drawDistanceMeters)
        assertEquals(60_000, fake.venue.maxAvatarComplexity)

        // 5. Unpause under thermal pre-throttle -> applies clamped; delete restores clamped baseline.
        fake.caps = ParcelVenueRuntimeCaps(thermalPreThrottle = true)
        controller.setCurrentParcelPaused(false)
        assertTrue(controller.uiState.value.clampedByDeviceLimits)
        assertEquals(GraphicsPreset.LOW_MID.key, fake.venue.graphicsPresetKey)
        controller.deleteCurrentParcelProfile()
        assertEquals(GraphicsPreset.LOW_MID.key, fake.venue.graphicsPresetKey)
        assertEquals(96f, fake.venue.drawDistanceMeters)
        assertEquals(60_000, fake.venue.maxAvatarComplexity)
    }

    @Test
    fun viewerHostBridgeCapturePreservesWorldPresetKeyWithCustomAvatarControlsAndOpenGlEsAa() {
        val host = createRealHost("capture_world_preset")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(92_000)
            host.setMaxNonImpostorAvatars(14)
            host.setAvatarLodFactor(2.25f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
            host.setAvatarDrawDistanceMeters(56f)
            host.setMaxAttachmentsPerAvatar(18)
            host.setAvatarPhysicsDetail(0.65f)

            val customAvatarBaseline = ParcelVenueProfileController.captureViewerBaseline(host)
            assertEquals(
                "Custom decoupled avatar controls must not drop world graphicsPresetKey",
                GraphicsPreset.HIGH.key,
                customAvatarBaseline.venueSnapshot.graphicsPresetKey,
            )

            val differingAa = if (GraphicsPreset.HIGH.antiAliasingMode == AntiAliasingMode.NONE) {
                AntiAliasingMode.MSAA_4X
            } else {
                AntiAliasingMode.NONE
            }
            host.setAntiAliasingMode(differingAa)
            host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                activeBackend = RenderEngineBackend.FILAMENT,
            )
            val filamentCustomAaBaseline = ParcelVenueProfileController.captureViewerBaseline(host)
            assertNull(
                "Filament backend must treat differing AA as custom",
                filamentCustomAaBaseline.venueSnapshot.graphicsPresetKey,
            )

            host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                activeBackend = RenderEngineBackend.OPENGL_ES,
            )
            val glesBaseline = ParcelVenueProfileController.captureViewerBaseline(host)
            assertEquals(
                "OpenGL ES backend must exclude AA and preserve world graphicsPresetKey",
                GraphicsPreset.HIGH.key,
                glesBaseline.venueSnapshot.graphicsPresetKey,
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun viewerHostBridgeCaptureRecordsMidPresetKeyOnConstrainedDeviceTier() {
        val host = createRealHost("capture_constrained_mid", DeviceTierDefaults.CONSTRAINED)
        try {
            assertEquals(DeviceTier.CONSTRAINED, host.deviceTier)
            assertEquals(256, host.maxAllowedTextureDimension)

            host.applyGraphicsPreset(GraphicsPreset.MID)
            assertEquals(256, host.maxTextureDimension.value)

            val baseline = ParcelVenueProfileController.captureViewerBaseline(host)
            assertEquals(
                "Constrained host applying MID must record mid graphicsPresetKey despite 256px texture cap",
                GraphicsPreset.MID.key,
                baseline.venueSnapshot.graphicsPresetKey,
            )

            host.setMaxTextureDimension(128)
            val customTexBaseline = ParcelVenueProfileController.captureViewerBaseline(host)
            assertNull(
                "Lowering texture dimension below 256px cap must record null graphicsPresetKey",
                customTexBaseline.venueSnapshot.graphicsPresetKey,
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun viewerHostBridgeApplyAndRestorePreserveAllSevenDecoupledAvatarControls() {
        val host = createRealHost("apply_restore_avatar_isolation")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(140_000)
            host.setMaxNonImpostorAvatars(14)
            host.setAvatarLodFactor(2.0f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
            host.setAvatarDrawDistanceMeters(60f)
            host.setMaxAttachmentsPerAvatar(16)
            host.setAvatarPhysicsDetail(0.7f)

            val baseline = ParcelVenueProfileController.captureViewerBaseline(host)
            assertEquals(GraphicsPreset.HIGH.key, baseline.venueSnapshot.graphicsPresetKey)

            val clubVenue = ParcelVenueSnapshot(
                graphicsPresetKey = GraphicsPreset.LOW.key,
                drawDistanceMeters = 72f,
                maxAvatarComplexity = 55_000,
                musicOn = true,
                musicVolume = 0.4f,
                mediaOn = false,
                voiceMuted = true,
                miniMapVisible = false,
            )
            val resolved = ParcelVenueProfilePolicy.resolveApply(
                requested = clubVenue,
                caps = ParcelVenueRuntimeCaps(),
                currentSettings = baseline.venueSnapshot,
            )

            ParcelVenueProfileController.applyResolvedToViewer(host, resolved)

            val afterApply = host.currentGraphicsSnapshot()
            assertEquals(GraphicsPreset.LOW.level, afterApply.basePresetLevel)
            assertEquals(72f, afterApply.drawDistanceMeters, 1e-3f)
            assertEquals(55_000, afterApply.maxAvatarComplexity)
            assertFalse(afterApply.gpuSkinningEnabled)
            assertEquals(14, afterApply.maxNonImpostorAvatars)
            assertEquals(2.0f, afterApply.avatarLodFactor, 1e-3f)
            assertEquals(AvatarPbrMaterialsMode.OFF, afterApply.avatarPbrMaterialsMode)
            assertEquals(60f, afterApply.avatarDrawDistanceMeters, 1e-3f)
            assertEquals(16, afterApply.maxAttachmentsPerAvatar)
            assertEquals(0.7f, afterApply.avatarPhysicsDetail, 1e-3f)

            // User edits all seven decoupled avatar controls while visiting the parcel.
            host.setGpuSkinningEnabled(true)
            host.setMaxNonImpostorAvatars(20)
            host.setAvatarLodFactor(3.0f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
            host.setAvatarDrawDistanceMeters(96f)
            host.setMaxAttachmentsPerAvatar(28)
            host.setAvatarPhysicsDetail(0.35f)

            ParcelVenueProfileController.restoreBaselineToViewer(host, baseline, ParcelVenueRuntimeCaps())

            val afterRestore = host.currentGraphicsSnapshot()
            assertEquals(GraphicsPreset.HIGH.level, afterRestore.basePresetLevel)
            assertEquals(GraphicsPreset.HIGH.drawDistanceMeters, afterRestore.drawDistanceMeters, 1e-3f)
            assertEquals(140_000, afterRestore.maxAvatarComplexity)
            assertTrue("In-parcel gpuSkinningEnabled edit must survive restore", afterRestore.gpuSkinningEnabled)
            assertEquals(20, afterRestore.maxNonImpostorAvatars)
            assertEquals(3.0f, afterRestore.avatarLodFactor, 1e-3f)
            assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, afterRestore.avatarPbrMaterialsMode)
            assertEquals(96f, afterRestore.avatarDrawDistanceMeters, 1e-3f)
            assertEquals(28, afterRestore.maxAttachmentsPerAvatar)
            assertEquals(0.35f, afterRestore.avatarPhysicsDetail, 1e-3f)
        } finally {
            host.close()
        }
    }

    @Test
    fun viewerHostEnterUndoAndExitPreserveInParcelAvatarEdits() {
        val host = createRealHost("controller_enter_undo_exit")
        try {
            val gridScope = host.activeGridCacheKey.value
            val clubUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
            val homeUuid = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")

            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(150_000)
            host.setMaxNonImpostorAvatars(12)
            host.setAvatarLodFactor(1.75f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
            host.setAvatarDrawDistanceMeters(50f)
            host.setMaxAttachmentsPerAvatar(15)
            host.setAvatarPhysicsDetail(0.8f)

            val _ = host.parcelVenueProfileStore.upsert(
                ParcelVenueProfile(
                    key = ParcelVenueKey(gridScope = gridScope, parcelId = clubUuid.toString()),
                    parcelName = "Club",
                    regionName = "Mainstage",
                    snapshot = ParcelVenueSnapshot(
                        graphicsPresetKey = GraphicsPreset.LOW.key,
                        drawDistanceMeters = 64f,
                        maxAvatarComplexity = 45_000,
                    ),
                ),
            )

            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(gridScope, 100L, "Mainstage", parcel(1, "Club", clubUuid), isConnected = true),
            )
            assertEquals(45_000, host.maxAvatarComplexity.value)
            assertFalse(host.gpuSkinningEnabled.value)
            assertEquals(12, host.maxNonImpostorAvatars.value)

            // Modify decoupled avatar controls, then tap Undo.
            host.setAvatarLodFactor(2.5f)
            host.setMaxAttachmentsPerAvatar(24)
            assertTrue(host.parcelVenueProfileController.undoOrKeepBannerAction())

            assertEquals(150_000, host.maxAvatarComplexity.value)
            assertEquals(GraphicsPreset.HIGH.level, host.currentGraphicsSnapshot().basePresetLevel)
            assertEquals(2.5f, host.avatarLodFactor.value, 1e-3f)
            assertEquals(24, host.maxAttachmentsPerAvatar.value)

            // Re-enter via home parcel, edit avatar physics, then leave to home.
            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(gridScope, 200L, "Home", parcel(2, "Home", homeUuid), isConnected = true),
            )
            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(gridScope, 100L, "Mainstage", parcel(1, "Club", clubUuid), isConnected = true),
            )
            host.setAvatarPhysicsDetail(0.4f)
            host.parcelVenueProfileController.onLocationChanged(
                ParcelVenueLocation(gridScope, 200L, "Home", parcel(2, "Home", homeUuid), isConnected = true),
            )
            assertEquals(150_000, host.maxAvatarComplexity.value)
            assertEquals(0.4f, host.avatarPhysicsDetail.value, 1e-3f)
            assertEquals(2.5f, host.avatarLodFactor.value, 1e-3f)
            assertEquals(24, host.maxAttachmentsPerAvatar.value)
        } finally {
            host.close()
        }
    }
}
