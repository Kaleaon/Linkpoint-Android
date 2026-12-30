package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsGraphicsPinningTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun applyGraphicsSnapshotPersistsBasePresetLevelAndPromotedControls() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())
        val snapshot = GraphicsQualitySnapshot(
            drawDistanceMeters = 192f,
            maxDrawnObjects = 2000,
            lodFactor = 1.75f,
            dynamicResolutionEnabled = false,
            shadowDetail = 2,
            shadowResolutionScale = 1.25f,
            glowOn = true,
            dynamicSkyIbl = true,
            gpuSkinningEnabled = true,
            vramBudgetMb = 512,
            maxAvatarComplexity = 250_000,
            basePresetLevel = 5,
            anisotropyLevel = 8f,
            terrainTriplanarEnabled = false,
            volumetricCloudsEnabled = true,
            softShadowPcssEnabled = true,
            effectsBudgetTier = EffectsBudgetTier.HIGH,
        )

        prefs.applyGraphicsSnapshot(snapshot)

        assertEquals(5, prefs.basePresetLevel)
        assertEquals(8f, prefs.anisotropyLevel, 0.001f)
        assertFalse(prefs.terrainTriplanarEnabled)
        assertTrue(prefs.volumetricCloudsEnabled)
        assertTrue(prefs.softShadowPcssEnabled)
        assertEquals(EffectsBudgetTier.HIGH, prefs.effectsBudgetTier)
    }

    @Test
    fun newGraphicsKeysAreRegisteredUnderGraphicsPhototoolsCategory() {
        val keys = listOf(
            "graphics_base_preset_level",
            "anisotropy_level",
            "terrain_triplanar_enabled",
            "volumetric_clouds_enabled",
            "soft_shadow_pcss_enabled",
            "effects_budget_tier",
        )
        for (key in keys) {
            assertEquals(
                "Expected $key to map to GRAPHICS_PHOTOTOOLS",
                SettingsCategory.GRAPHICS_PHOTOTOOLS,
                PrefsKeyRegistry.resolve(key)?.category,
            )
        }
    }
}
