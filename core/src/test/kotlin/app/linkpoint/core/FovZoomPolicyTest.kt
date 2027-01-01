package app.linkpoint.core

import app.linkpoint.core.scene.FovLodSyncDebouncer
import app.linkpoint.core.scene.FovZoomPolicy
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MeshRequestPriority
import app.linkpoint.core.scene.OffscreenPassBudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FovZoomPolicyTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun standardAndHighEndAtFullBudgetKeepFullFourXAndBaselineDebouncer() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = tier,
                budgetTier = OffscreenPassBudgetTier.FULL,
                batterySaverEnabled = false,
                thermalThrottling = false,
            )
            assertEquals(FovZoomPolicy.UNRESTRICTED, policy)
            assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, policy.maxZoomMultiplier, 0f)
            assertTrue(policy.allowForegroundPriorityBoost)
            assertTrue(policy.allowFovForceSync)
            assertEquals(FovLodSyncDebouncer.DEFAULT_FOV_THRESHOLD_DEGREES, policy.fovThresholdDegrees, 0f)
            assertEquals(FovLodSyncDebouncer.DEFAULT_DEBOUNCE_DELAY_NS, policy.debounceDelayNs)
            assertEquals(FovLodSyncDebouncer.DEFAULT_MAX_DEFER_INTERVAL_NS, policy.maxDeferIntervalNs)
        }
    }

    @Test
    fun constrainedDeviceCapsTelephotoZoomAndWidensDebouncerAtFullAndBalanced() {
        for (budget in listOf(OffscreenPassBudgetTier.FULL, OffscreenPassBudgetTier.BALANCED)) {
            val policy = FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = DeviceTier.CONSTRAINED,
                budgetTier = budget,
                batterySaverEnabled = false,
                thermalThrottling = false,
            )
            assertEquals(FovZoomPolicy.CONSTRAINED, policy)
            assertEquals(1.5f, policy.maxZoomMultiplier, 0f)
            assertTrue(policy.allowForegroundPriorityBoost)
            assertTrue(policy.allowFovForceSync)
            assertTrue(policy.fovThresholdDegrees > FovLodSyncDebouncer.DEFAULT_FOV_THRESHOLD_DEGREES)
            assertTrue(policy.debounceDelayNs > FovLodSyncDebouncer.DEFAULT_DEBOUNCE_DELAY_NS)
            assertTrue(policy.maxDeferIntervalNs > FovLodSyncDebouncer.DEFAULT_MAX_DEFER_INTERVAL_NS)
        }
    }

    @Test
    fun standardAndHighEndAtBalancedBudgetCapAtTwoXAndWidenDebouncer() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = tier,
                budgetTier = OffscreenPassBudgetTier.BALANCED,
                batterySaverEnabled = false,
                thermalThrottling = false,
            )
            assertEquals(FovZoomPolicy.BALANCED, policy)
            assertEquals(2.0f, policy.maxZoomMultiplier, 0f)
            assertTrue(policy.allowForegroundPriorityBoost)
            assertTrue(policy.allowFovForceSync)
            assertTrue(policy.fovThresholdDegrees > FovLodSyncDebouncer.DEFAULT_FOV_THRESHOLD_DEGREES)
            assertTrue(policy.debounceDelayNs > FovLodSyncDebouncer.DEFAULT_DEBOUNCE_DELAY_NS)
            assertTrue(policy.maxDeferIntervalNs > FovLodSyncDebouncer.DEFAULT_MAX_DEFER_INTERVAL_NS)
        }
    }

    @Test
    fun hardLoadSheddingTriggersOnConserveBatterySaverThermalOrIgnorePreference() {
        val cases = listOf(
            FovZoomPolicy.resolve(
                ignoreFovZoomForLods = true,
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.FULL,
            ),
            FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = DeviceTier.HIGH_END,
                budgetTier = OffscreenPassBudgetTier.CONSERVE,
            ),
            FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = DeviceTier.STANDARD,
                budgetTier = OffscreenPassBudgetTier.FULL,
                batterySaverEnabled = true,
            ),
            FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = DeviceTier.STANDARD,
                budgetTier = OffscreenPassBudgetTier.FULL,
                thermalThrottling = true,
            ),
            FovZoomPolicy.resolve(
                ignoreFovZoomForLods = false,
                deviceTier = DeviceTier.CONSTRAINED,
                budgetTier = OffscreenPassBudgetTier.CONSERVE,
            ),
        )
        for (policy in cases) {
            assertEquals(FovZoomPolicy.HARD_LOAD_SHEDDING, policy)
            assertEquals(1.0f, policy.maxZoomMultiplier, 0f)
            assertFalse(policy.allowForegroundPriorityBoost)
            assertFalse(policy.allowFovForceSync)
        }
    }

    @Test
    fun meshRequestPriorityRespectsMaxZoomCapAndForegroundBoostGate() {
        val conservePolicy = FovZoomPolicy.resolve(
            ignoreFovZoomForLods = false,
            deviceTier = DeviceTier.CONSTRAINED,
            budgetTier = OffscreenPassBudgetTier.CONSERVE,
        )
        // At 15° telephoto under CONSTRAINED + CONSERVE, foreground radius stays at 1.0x (48m)
        // and zoom multiplier stays at 1.0f.
        val conserveAt50m = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 50f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = conservePolicy.maxZoomMultiplier,
            allowForegroundPriorityBoost = conservePolicy.allowForegroundPriorityBoost,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, conserveAt50m.tier)
        assertEquals(1.0f, conserveAt50m.fovZoomMultiplier, 0f)

        // Wide-angle 120° under CONSERVE still steps zoom multiplier down to 0.5f.
        val conserveWide = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 50f,
            meshRadiusMeters = 2f,
            fovDegrees = 120f,
            maxFovZoomMultiplier = conservePolicy.maxZoomMultiplier,
            allowForegroundPriorityBoost = conservePolicy.allowForegroundPriorityBoost,
        )
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, conserveWide.fovZoomMultiplier, 0f)

        // Under CONSTRAINED + FULL (1.5x cap -> 72m foreground radius), 60m promotes to foreground,
        // while 80m stays distant.
        val constrainedPolicy = FovZoomPolicy.resolve(
            ignoreFovZoomForLods = false,
            deviceTier = DeviceTier.CONSTRAINED,
            budgetTier = OffscreenPassBudgetTier.FULL,
        )
        val constrainedAt60m = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 60f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = constrainedPolicy.maxZoomMultiplier,
            allowForegroundPriorityBoost = constrainedPolicy.allowForegroundPriorityBoost,
        )
        val constrainedAt80m = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 80f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = constrainedPolicy.maxZoomMultiplier,
            allowForegroundPriorityBoost = constrainedPolicy.allowForegroundPriorityBoost,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_FOREGROUND, constrainedAt60m.tier)
        assertEquals(1.5f, constrainedAt60m.fovZoomMultiplier, 0f)
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, constrainedAt80m.tier)

        // Under STANDARD + FULL (4.0x cap -> 192m foreground radius), 180m promotes to foreground.
        val unrestricted = FovZoomPolicy.resolve(
            ignoreFovZoomForLods = false,
            deviceTier = DeviceTier.STANDARD,
            budgetTier = OffscreenPassBudgetTier.FULL,
        )
        val fullAt180m = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 180f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
            maxFovZoomMultiplier = unrestricted.maxZoomMultiplier,
            allowForegroundPriorityBoost = unrestricted.allowForegroundPriorityBoost,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_FOREGROUND, fullAt180m.tier)
        assertEquals(4.0f, fullAt180m.fovZoomMultiplier, 0f)
    }
}
