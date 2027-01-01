package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaDebugSettingAllowlist
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import org.junit.After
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

@RunWith(RobolectricTestRunner::class)
class RlvaDebugBridgeAndPhototoolsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("rlva_parity_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    @Test
    fun debugSettingBridgeAppliesAllowlistedKeysReadsValuesRejectsDisallowedAndRestoresOnClearAndDisable() {
        val host = createHost("debug_bridge")
        host.setRlvaEnabled(true)
        val bridge = host.session.rlva.debugSettingBridge
        assertNotNull("ViewerHost should register RlvaDebugSettingBridge", bridge)
        val activeBridge = bridge!!

        val initialDrawDist = host.prefs.drawDistanceMeters
        val initialGlow = host.prefs.glowOn
        val initialDynRes = host.prefs.dynamicResolutionEnabled
        val hudId = UUID.fromString("dddd0000-0000-4000-8000-000000000001")

        // Apply allowlisted settings via RLVa commands and execute through the registered host bridge.
        val effects = host.session.rlva.processCommand(
            hudId,
            "RLV HUD",
            "@setdebug_RenderFarClip:96=force,setdebug_RenderGlow:0=force,setdebug_RenderResolutionDivisor:2=force",
        )
        assertEquals(3, effects.size)
        for (eff in effects) {
            if (eff is app.linkpoint.core.tools.RlvaEffect.SetDebugSetting) {
                assertTrue(activeBridge.setDebugSetting(eff.sourceObjectId, eff.settingName, eff.rawValue))
            }
        }

        assertEquals(96f, host.prefs.drawDistanceMeters, 1e-4f)
        assertFalse(host.prefs.glowOn)
        assertTrue(host.prefs.dynamicResolutionEnabled)
        assertEquals("96", activeBridge.getDebugSetting(RlvaDebugSettingAllowlist.RENDER_FAR_CLIP))
        assertEquals("0", activeBridge.getDebugSetting(RlvaDebugSettingAllowlist.RENDER_GLOW))
        assertEquals("2", activeBridge.getDebugSetting(RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR))

        // Disallowed debug settings fail closed.
        assertFalse(activeBridge.setDebugSetting(hudId, "custom_grid_url", "https://evil.invalid"))
        assertNull(activeBridge.getDebugSetting("custom_grid_url"))
        val disallowed = host.session.rlva.processCommand(hudId, "RLV HUD", "@setdebug_AuthToken:abc=force")
        assertTrue(disallowed.isEmpty())
        assertEquals(RlvaAuditOutcome.UNSUPPORTED, host.session.rlva.auditLog().first().outcome)

        // @clear emits ClearDebugSettings and restores original preferences.
        val clearEffects = host.session.rlva.processCommand(hudId, "RLV HUD", "@clear")
        for (eff in clearEffects) {
            if (eff is app.linkpoint.core.tools.RlvaEffect.ClearDebugSettings) {
                activeBridge.restoreForObject(eff.sourceObjectId, eff.filter)
            }
        }
        assertEquals(initialDrawDist, host.prefs.drawDistanceMeters, 1e-4f)
        assertEquals(initialGlow, host.prefs.glowOn)
        assertEquals(initialDynRes, host.prefs.dynamicResolutionEnabled)

        // Re-apply and verify disabling RLVa restores all overrides automatically via RlvaEngine.clearAll().
        assertTrue(activeBridge.setDebugSetting(hudId, RlvaDebugSettingAllowlist.RENDER_FAR_CLIP, "80"))
        assertEquals(80f, host.prefs.drawDistanceMeters, 1e-4f)

        host.setRlvaEnabled(false)
        assertEquals(initialDrawDist, host.prefs.drawDistanceMeters, 1e-4f)
    }

    @Test
    fun setPhototoolsSkyPresetIsBlockedUnderSetenvLockAndAllowedWhenPermitted() {
        val host = createHost("phototools_sky")
        host.setRlvaEnabled(true)
        val initialSky = host.phototoolsSkyState.value

        val collarId = UUID.fromString("dddd0000-0000-4000-8000-000000000002")
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=n")
        assertFalse(host.session.rlva.canSetEnvironment())

        val assetId = UUID.randomUUID()
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Midnight",
            azimuthDeg = 120f,
            elevationDeg = -15f,
            activeAssetId = assetId,
        )
        assertEquals("setPhototoolsSkyPreset must be ignored while @setenv=n is active", initialSky, host.phototoolsSkyState.value)
        assertFalse("useSharedEnvironment must return false while @setenv=n is active", host.auroraWeather.useSharedEnvironment())

        // Clearing @setenv=n re-enables Phototools sky presets and useSharedEnvironment().
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setenv=y")
        assertTrue(host.session.rlva.canSetEnvironment())

        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Midnight",
            azimuthDeg = 120f,
            elevationDeg = -15f,
            activeAssetId = assetId,
        )
        assertEquals("Midnight", host.phototoolsSkyState.value.activePreset)
        assertEquals(assetId, host.phototoolsSkyState.value.activeAssetId)

        assertTrue("useSharedEnvironment must return true once unlocked", host.auroraWeather.useSharedEnvironment())
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)
        assertNull(host.phototoolsSkyState.value.activeAssetId)
    }
}
