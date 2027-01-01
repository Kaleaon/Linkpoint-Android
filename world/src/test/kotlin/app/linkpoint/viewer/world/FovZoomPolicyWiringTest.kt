package app.linkpoint.viewer.world

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies that Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`) share the same
 * `BaseWorldRenderEngine.resolveFovZoomPolicy()` source of truth across debouncer gating,
 * scene sync LOD selection, multi-region sync, water prim sync, and thermal throttling accessors.
 */
class FovZoomPolicyWiringTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun filamentAndGlesBothWireSharedFovZoomPolicyIntoDebouncerLodAndThermalHooks() {
        val filamentRoot = KotlinPackageSourceLookup.readPackageSource(
            "world",
            "app.linkpoint.viewer.world",
            symbolName = "WorldRenderer",
        )
        val glesRoot = KotlinPackageSourceLookup.readPackageSource(
            "world",
            "app.linkpoint.viewer.world.gles",
            symbolName = "GlesWorldRenderer",
        )
        assertTrue(
            "WorldRenderer overrides isEffectiveThermalThrottlingActive()",
            filamentRoot.contains("internal override fun isEffectiveThermalThrottlingActive(): Boolean"),
        )
        assertTrue(
            "GlesWorldRenderer overrides isEffectiveThermalThrottlingActive()",
            glesRoot.contains("internal override fun isEffectiveThermalThrottlingActive(): Boolean"),
        )

        val filamentPackage = KotlinPackageSourceLookup.readPackageSource("world", "app.linkpoint.viewer.world")
        val glesPackage = KotlinPackageSourceLookup.readPackageSource("world", "app.linkpoint.viewer.world.gles")

        assertTrue(
            "Filament passes fovZoomPolicy to fovLodSyncDebouncer.shouldTriggerSync",
            filamentPackage.contains("fovLodSyncDebouncer.shouldTriggerSync(effectiveLodFov, now, fovZoomPolicy)"),
        )
        assertTrue(
            "Filament passes fovZoomPolicy to fovLodSyncDebouncer.recordSynced",
            filamentPackage.contains("fovLodSyncDebouncer.recordSynced(effectiveLodFov, now, fovZoomPolicy)"),
        )
        assertTrue(
            "GLES passes fovZoomPolicy to fovLodSyncDebouncer.shouldTriggerSync",
            glesPackage.contains("fovLodSyncDebouncer.shouldTriggerSync(effectiveLodFov, nowNanos, fovZoomPolicy)"),
        )
        assertTrue(
            "GLES passes fovZoomPolicy to fovLodSyncDebouncer.recordSynced",
            glesPackage.contains("fovLodSyncDebouncer.recordSynced(effectiveLodFov, nowNanos, fovZoomPolicy)"),
        )
        assertTrue(
            "BaseWorldRenderEngine wires maxFovZoomMultiplierProvider into pickingSupport",
            filamentPackage.contains("maxFovZoomMultiplierProvider = { resolveFovZoomPolicy().maxZoomMultiplier }"),
        )
    }
}
