package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostSkyAssetGridScopeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val customGridA = Grid(
        key = "custom_sky_grid_a",
        label = "Custom Sky Grid A",
        loginUrl = "https://login.skygrida.example:8002/",
    )

    private val customGridB = Grid(
        key = "custom_sky_grid_b",
        label = "Custom Sky Grid B",
        loginUrl = "https://login.skygridb.example:8002/",
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.stopPending = false
    }

    private fun createHost(
        name: String,
        customGrids: List<Grid> = listOf(customGridA, customGridB),
    ): ViewerHost {
        val sp = app.getSharedPreferences(
            "sky_asset_grid_scope_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(customGrids)
        return ViewerHost(app = app, prefs = prefs).also { createdHosts += it }
    }

    private fun seedSkyAssetInDiskCache(
        host: ViewerHost,
        assetId: UUID,
        name: String = "Alpine Dawn",
    ) {
        val skyXml = EnvironmentSerializer.toSettingsAssetXml(
            EnvironmentSerializer.skyToLlsd(Env.DEFAULT_SKY, name),
        )
        host.caches.meshesAssets.put("settings_$assetId", skyXml.toByteArray(Charsets.UTF_8))
    }

    @Test
    fun inventorySkyAssetIsSessionTransientAndClearedOnLogoutAccountResetAndGridSwitch() = runBlocking {
        val host = createHost("session_transient")
        val assetId = UUID.fromString("11111111-2222-4333-8444-555555555555")

        // 1. Set a shared built-in preset and verify it is persisted on disk.
        host.auroraWeather.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertNull(host.phototoolsSkyState.value.activeAssetId)
        assertEquals("Golden Hour", host.prefs.loadPhototoolsSkyState().activePreset)
        assertEquals(245f, host.prefs.loadPhototoolsSkyState().sunAzimuthDeg, 0.001f)
        assertEquals(18f, host.prefs.loadPhototoolsSkyState().sunElevationDeg, 0.001f)

        // 2. Apply an inventory EEP Settings asset; in-memory state updates, but disk keeps shared built-in preset & sun angles.
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Grid A Custom Sky",
            azimuthDeg = 115f,
            elevationDeg = 32f,
            activeAssetId = assetId,
        )
        assertEquals("Grid A Custom Sky", host.phototoolsSkyState.value.activePreset)
        assertEquals(assetId, host.phototoolsSkyState.value.activeAssetId)

        val persisted = host.prefs.loadPhototoolsSkyState()
        assertEquals("Golden Hour", persisted.activePreset)
        assertEquals(245f, persisted.sunAzimuthDeg, 0.001f)
        assertEquals(18f, persisted.sunElevationDeg, 0.001f)
        assertNull(persisted.activeAssetId)

        // 3. Logout transient cleanup clears activeAssetId and restores shared built-in preset.
        host.clearSessionTransientStateImpl(userInitiated = true)
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertNull(host.phototoolsSkyState.value.activeAssetId)

        // 4. clearAccountScopedState also clears activeAssetId and restores shared built-in preset.
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Grid A Custom Sky",
            azimuthDeg = 115f,
            elevationDeg = 32f,
            activeAssetId = assetId,
        )
        host.clearAccountScopedState()
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertNull(host.phototoolsSkyState.value.activeAssetId)

        // 5. Switching grids clears activeAssetId while keeping shared built-in preset intact.
        host.switchActiveGridCacheLocked(customGridA)
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Grid A Custom Sky",
            azimuthDeg = 115f,
            elevationDeg = 32f,
            activeAssetId = assetId,
        )
        assertEquals(assetId, host.phototoolsSkyState.value.activeAssetId)

        host.switchActiveGridCacheLocked(customGridB)
        assertEquals("Golden Hour", host.phototoolsSkyState.value.activePreset)
        assertEquals(245f, host.phototoolsSkyState.value.sunAzimuthDeg, 0.001f)
        assertEquals(18f, host.phototoolsSkyState.value.sunElevationDeg, 0.001f)
        assertNull(host.phototoolsSkyState.value.activeAssetId)

        // 6. Built-in preset (activeAssetId == null) remains intact across logout and grid switch.
        host.auroraWeather.setPhototoolsSkyPreset("Sunset", azimuthDeg = 265f, elevationDeg = 6f)
        host.clearSessionTransientStateImpl(userInitiated = true)
        host.switchActiveGridCacheLocked(customGridA)
        assertEquals("Sunset", host.phototoolsSkyState.value.activePreset)
        assertEquals(265f, host.phototoolsSkyState.value.sunAzimuthDeg, 0.001f)
        assertEquals(6f, host.phototoolsSkyState.value.sunElevationDeg, 0.001f)
        assertNull(host.phototoolsSkyState.value.activeAssetId)
    }

    @Test
    fun unifiedVisualPresetTagsOriginatingGridAndGuardsCrossGridAndLegacyAssetFetches() = runBlocking {
        val host = createHost("preset_grid_guard")
        host.setBatterySaverEnabled(false)
        host.setRlvaEnabled(false)

        val scopeA = GridCacheKey.fromGrid(customGridA)
        val assetId = UUID.fromString("aaaaaaaa-1111-4222-8333-bbbbbbbbbbbb")

        // Switch to Grid A, seed the EEP sky asset in Grid A's disk cache, and save a Unified Visual Preset.
        host.switchActiveGridCacheLocked(customGridA)
        assertEquals(scopeA, host.activeGridCacheKey.value)
        seedSkyAssetInDiskCache(host, assetId, name = "Grid A Aurora")

        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Grid A Aurora",
            azimuthDeg = 140f,
            elevationDeg = 28f,
            activeAssetId = assetId,
        )
        host.auroraWeather.setWeatherPreset(WeatherPreset.LIGHT_RAIN)
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM),
        )
        host.setShadowDetail(2)

        val saved = requireNotNull(
            host.saveUnifiedVisualPreset(
                name = "Grid A Look",
                includeDomains = setOf(
                    UnifiedPresetDomain.SKY,
                    UnifiedPresetDomain.LOOK,
                    UnifiedPresetDomain.QUALITY,
                ),
            ),
        )
        assertEquals(assetId, saved.sky?.activeAssetId)
        assertEquals(scopeA, saved.sky?.activeAssetGridKey)

        // Overwriting also preserves activeAssetGridKey == host.activeGridCacheKey.value.
        val overwritten = requireNotNull(
            host.overwriteUnifiedVisualPreset(
                id = saved.id,
                includeDomains = setOf(
                    UnifiedPresetDomain.SKY,
                    UnifiedPresetDomain.LOOK,
                    UnifiedPresetDomain.QUALITY,
                ),
            ),
        )
        assertEquals(assetId, overwritten.sky?.activeAssetId)
        assertEquals(scopeA, overwritten.sky?.activeAssetGridKey)

        // Applying on the originating grid (Grid A) calls applySettingsAssetLocally and applies SKY.
        host.auroraWeather.setPhototoolsSkyPreset("Region")
        host.auroraWeather.resetCinematicLook()
        host.setShadowDetail(0)
        val sameGridResult = host.applyUnifiedVisualPreset(
            preset = overwritten,
            domains = setOf(UnifiedPresetDomain.SKY, UnifiedPresetDomain.LOOK, UnifiedPresetDomain.QUALITY),
        )
        assertTrue(UnifiedPresetDomain.SKY in sameGridResult.appliedDomains)
        assertTrue(UnifiedPresetDomain.LOOK in sameGridResult.appliedDomains)
        assertTrue(UnifiedPresetDomain.QUALITY in sameGridResult.appliedDomains)
        assertTrue(sameGridResult.skippedDomains.isEmpty())
        assertEquals(assetId, host.phototoolsSkyState.value.activeAssetId)
        assertEquals(assetId, host.session.fixedSkyAssetId.value)

        // Switch to Grid B and seed a decoy asset under the same UUID to prove the guard blocks fetching before hitting settingsAssets.
        host.switchActiveGridCacheLocked(customGridB)
        seedSkyAssetInDiskCache(host, assetId, name = "Decoy Grid B Sky")
        host.auroraWeather.resetCinematicLook()
        host.setShadowDetail(0)
        val versionBeforeCrossGrid = host.session.settingsAssets.completionVersion

        val crossGridResult = host.applyUnifiedVisualPreset(
            preset = overwritten,
            domains = setOf(UnifiedPresetDomain.SKY, UnifiedPresetDomain.LOOK, UnifiedPresetDomain.QUALITY),
        )
        assertEquals(UnifiedPresetSkipReason.INVENTORY_ASSET_UNAVAILABLE, crossGridResult.skippedDomains[UnifiedPresetDomain.SKY])
        assertFalse(UnifiedPresetDomain.SKY in crossGridResult.appliedDomains)
        assertTrue(UnifiedPresetDomain.LOOK in crossGridResult.appliedDomains)
        assertTrue(UnifiedPresetDomain.QUALITY in crossGridResult.appliedDomains)
        assertEquals(versionBeforeCrossGrid, host.session.settingsAssets.completionVersion)
        assertNull(host.session.settingsAssets.peek(assetId))
        assertNull(host.phototoolsSkyState.value.activeAssetId)
        assertEquals(PhotoLookFilter.GOLDEN_FILM, host.cinematicLook.value.lookFilter)
        assertEquals(2, host.shadowDetail.value)

        // Legacy preset with activeAssetId != null and activeAssetGridKey == null must also be skipped without fetching.
        val legacyPreset = overwritten.copy(
            id = "legacy-preset",
            name = "Legacy Preset",
            sky = overwritten.sky?.copy(activeAssetGridKey = null),
        )
        host.auroraWeather.resetCinematicLook()
        val versionBeforeLegacy = host.session.settingsAssets.completionVersion
        val legacyResult = host.applyUnifiedVisualPreset(
            preset = legacyPreset,
            domains = setOf(UnifiedPresetDomain.SKY, UnifiedPresetDomain.LOOK),
        )
        assertEquals(UnifiedPresetSkipReason.INVENTORY_ASSET_UNAVAILABLE, legacyResult.skippedDomains[UnifiedPresetDomain.SKY])
        assertTrue(UnifiedPresetDomain.LOOK in legacyResult.appliedDomains)
        assertEquals(versionBeforeLegacy, host.session.settingsAssets.completionVersion)
        assertNull(host.session.settingsAssets.peek(assetId))
        assertNull(host.phototoolsSkyState.value.activeAssetId)
    }

    @Test
    fun deleteCustomGridStripsInMemoryAndPersistedUnifiedPresetsOnlyWhenUnaliased() = runBlocking {
        val osgridAlias = Grid(
            key = LoginClient.customGridKey(Grid.OSGRID.loginUrl, "host-osgrid-alias"),
            label = "OSgrid Alias",
            loginUrl = "HTTPS://LOGIN.OSGRID.ORG:443/",
        )
        val host = createHost("delete_custom_grid", customGrids = listOf(customGridA, osgridAlias))
        val scopeA = GridCacheKey.fromGrid(customGridA)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val assetA = UUID.fromString("cccccccc-1111-4222-8333-dddddddddddd")
        val assetOsgrid = UUID.fromString("eeeeeeee-1111-4222-8333-ffffffffffff")

        // Save a preset on customGridA.
        host.switchActiveGridCacheLocked(customGridA)
        host.auroraWeather.setPhototoolsSkyPreset("Grid A Sky", azimuthDeg = 200f, elevationDeg = 25f, activeAssetId = assetA)
        val presetA = requireNotNull(host.saveUnifiedVisualPreset("Grid A Preset", setOf(UnifiedPresetDomain.SKY)))

        // Save a preset on OSgrid (aliased by osgridAlias).
        host.switchActiveGridCacheLocked(Grid.OSGRID)
        host.auroraWeather.setPhototoolsSkyPreset("OSgrid Sky", azimuthDeg = 100f, elevationDeg = 45f, activeAssetId = assetOsgrid)
        val presetOsgrid = requireNotNull(host.saveUnifiedVisualPreset("OSgrid Preset", setOf(UnifiedPresetDomain.SKY)))

        // Delete the aliased OSgrid custom grid -> OSgrid preset must keep activeAssetId & activeAssetGridKey.
        host.deleteCustomGrid(osgridAlias.key)
        host.awaitGridCacheIdle()
        val afterAlias = host.unifiedVisualPresets.value.first { it.id == presetOsgrid.id }
        assertEquals(assetOsgrid, afterAlias.sky?.activeAssetId)
        assertEquals(osgridScope, afterAlias.sky?.activeAssetGridKey)

        // Delete unaliased customGridA -> presetA must have activeAssetId & activeAssetGridKey stripped and activePreset reset to Region.
        host.deleteCustomGrid(customGridA.key)
        host.awaitGridCacheIdle()
        val afterDeleteInMemory = host.unifiedVisualPresets.value.first { it.id == presetA.id }
        assertNotNull(afterDeleteInMemory.sky)
        assertEquals("Region", afterDeleteInMemory.sky?.activePreset)
        assertNull(afterDeleteInMemory.sky?.activeAssetId)
        assertNull(afterDeleteInMemory.sky?.activeAssetGridKey)
        assertEquals(scopeA, GridCacheKey.fromGrid(customGridA))

        val afterDeletePersisted = host.prefs.loadUnifiedVisualPresets().first { it.id == presetA.id }
        assertEquals("Region", afterDeletePersisted.sky?.activePreset)
        assertNull(afterDeletePersisted.sky?.activeAssetId)
        assertNull(afterDeletePersisted.sky?.activeAssetGridKey)
    }

    @Test
    fun finishCustomGridUpdateStripsOldGridUnifiedPresetsOnlyWhenScopeIsUnused() = runBlocking {
        val osgridAlias = Grid(
            key = LoginClient.customGridKey(Grid.OSGRID.loginUrl, "host-osgrid-update-alias"),
            label = "OSgrid Update Alias",
            loginUrl = "HTTPS://LOGIN.OSGRID.ORG:443/",
        )
        val host = createHost("update_custom_grid", customGrids = listOf(customGridB, osgridAlias))
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        val assetB = UUID.fromString("12121212-1111-4222-8333-444444444444")
        val assetOsgrid = UUID.fromString("34343434-1111-4222-8333-555555555555")

        host.switchActiveGridCacheLocked(customGridB)
        host.auroraWeather.setPhototoolsSkyPreset("Grid B Sky", azimuthDeg = 180f, elevationDeg = 30f, activeAssetId = assetB)
        val presetB = requireNotNull(host.saveUnifiedVisualPreset("Grid B Preset", setOf(UnifiedPresetDomain.SKY)))

        host.switchActiveGridCacheLocked(Grid.OSGRID)
        host.auroraWeather.setPhototoolsSkyPreset("OSgrid Sky", azimuthDeg = 95f, elevationDeg = 42f, activeAssetId = assetOsgrid)
        val presetOsgrid = requireNotNull(host.saveUnifiedVisualPreset("OSgrid Preset", setOf(UnifiedPresetDomain.SKY)))

        // Updating an aliased grid (osgridAlias -> new URI) must preserve OSgrid's preset sky asset because Grid.OSGRID still uses osgridScope.
        val updatedAlias = osgridAlias.copy(loginUrl = "https://login.other-grid.example:8002/")
        val _ = host.finishCustomGridUpdateImpl(
            existingGrid = osgridAlias,
            updatedGrid = updatedAlias,
            updatedList = listOf(customGridB, updatedAlias),
        )
        host.awaitGridCacheIdle()
        val afterAliasUpdate = host.unifiedVisualPresets.value.first { it.id == presetOsgrid.id }
        assertEquals(assetOsgrid, afterAliasUpdate.sky?.activeAssetId)
        assertEquals(osgridScope, afterAliasUpdate.sky?.activeAssetGridKey)

        // Updating customGridB to a new login URI (unused old scope) must strip presetB's sky asset in memory and on disk.
        val updatedGridB = customGridB.copy(loginUrl = "https://login.skygridb-v2.example:8002/")
        val _ = host.finishCustomGridUpdateImpl(
            existingGrid = customGridB,
            updatedGrid = updatedGridB,
            updatedList = listOf(updatedGridB, updatedAlias),
        )
        host.awaitGridCacheIdle()
        val afterUpdateInMemory = host.unifiedVisualPresets.value.first { it.id == presetB.id }
        assertEquals("Region", afterUpdateInMemory.sky?.activePreset)
        assertNull(afterUpdateInMemory.sky?.activeAssetId)
        assertNull(afterUpdateInMemory.sky?.activeAssetGridKey)

        val afterUpdatePersisted = host.prefs.loadUnifiedVisualPresets().first { it.id == presetB.id }
        assertEquals("Region", afterUpdatePersisted.sky?.activePreset)
        assertNull(afterUpdatePersisted.sky?.activeAssetId)
        assertNull(afterUpdatePersisted.sky?.activeAssetGridKey)
        assertEquals(assetOsgrid, host.prefs.loadUnifiedVisualPresets().first { it.id == presetOsgrid.id }.sky?.activeAssetId)
    }
}
