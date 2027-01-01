package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Material
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM host unit tests for tier-aware two-phase async shader warmup in
 * [MaterialVariantWarmupCoordinator] and [Materials].
 */
class TierAwareTwoPhaseShaderWarmupTest {

    @Test
    fun `idle secondary dispatch waits for backend first-frame completion and preserves existing guards`() {
        val gate = FirstFrameSignalGate()
        fun eligible(destroyed: Boolean = false, supported: Boolean = true, behind: Boolean = false) = MaterialVariantWarmupCoordinator.canDrainSecondaryOnIdleFrame(
            destroyed = destroyed,
            shaderVariantWarmupSupported = supported,
            firstFrameCompleted = gate.hasCompleted,
            gpuFallenBehind = behind,
        )

        assertFalse("Submitting the first frame is not yet backend completion", eligible())
        assertTrue(gate.onBackendFrameCompleted())
        assertTrue(eligible())
        assertFalse(eligible(destroyed = true))
        assertFalse(eligible(supported = false))
        assertFalse(eligible(behind = true))
    }

    @Test
    fun `selectCoreWarmupMaterialNames routes CONSTRAINED to low-tier bundle and omits all tier-disableable shaders`() {
        val constrainedPhase1 = Materials.selectCoreWarmupMaterialNames(
            deviceTier = DeviceTier.CONSTRAINED,
            allowTwoPassBlend = true,
            hasPrimMirror = true,
            hasWaterLit = true,
            hasAvatarSkinSss = true,
            hasAvatarSkinSssMask = true,
            hasPrimLitExt = true,
            hasPrimLitExtMask = true,
            hasPrimLitExtBlend = true,
        )

        assertTrue("CONSTRAINED Phase 1 must include prim_lit_low", Materials.MATERIAL_PRIM_LIT_LOW in constrainedPhase1)
        assertTrue("CONSTRAINED Phase 1 must include prim_lit_mask_low", Materials.MATERIAL_PRIM_LIT_MASK_LOW in constrainedPhase1)
        assertTrue("CONSTRAINED Phase 1 must include terrain_low", Materials.MATERIAL_TERRAIN_LOW in constrainedPhase1)

        assertFalse("CONSTRAINED Phase 1 must omit high-tier prim_lit", Materials.MATERIAL_PRIM_LIT in constrainedPhase1)
        assertFalse("CONSTRAINED Phase 1 must omit high-tier prim_lit_mask", Materials.MATERIAL_PRIM_LIT_MASK in constrainedPhase1)
        assertFalse("CONSTRAINED Phase 1 must omit high-tier terrain", Materials.MATERIAL_TERRAIN in constrainedPhase1)

        for (disabled in Materials.TIER_DISABLEABLE_MATERIAL_NAMES) {
            assertFalse(
                "CONSTRAINED Phase 1 must never enqueue tier-disableable shader $disabled",
                disabled in constrainedPhase1,
            )
        }

        // Core unlit, sky, water, and clouds remain active on CONSTRAINED.
        for (required in listOf("prim", "prim_mask", "prim_blend", "sky", "water", "clouds")) {
            assertTrue("CONSTRAINED Phase 1 must keep active core shader $required", required in constrainedPhase1)
        }
    }

    @Test
    fun `selectCoreWarmupMaterialNames includes SSS and extended PBR on STANDARD and HIGH_END when loaded`() {
        val newlyIncludedPhase1 = listOf(
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val loadedPhase1 = Materials.selectCoreWarmupMaterialNames(deviceTier = tier)
            for (name in newlyIncludedPhase1) {
                assertTrue("$tier Phase 1 must include $name when loaded", name in loadedPhase1)
            }
            assertFalse("$tier Phase 1 must not include prim_lit_low", Materials.MATERIAL_PRIM_LIT_LOW in loadedPhase1)
            assertFalse("$tier Phase 1 must not include prim_lit_mask_low", Materials.MATERIAL_PRIM_LIT_MASK_LOW in loadedPhase1)
            assertFalse("$tier Phase 1 must not include terrain_low", Materials.MATERIAL_TERRAIN_LOW in loadedPhase1)

            val deferredPhase1 = Materials.selectCoreWarmupMaterialNames(
                deviceTier = tier,
                hasPrimMirror = false,
                hasWaterLit = false,
                hasAvatarSkinSss = false,
                hasAvatarSkinSssMask = false,
                hasPrimLitExt = false,
                hasPrimLitExtMask = false,
                hasPrimLitExtBlend = false,
                hasPrimLitExtBlend2Pass = false,
            )
            for (name in newlyIncludedPhase1) {
                assertFalse("$tier Phase 1 must omit $name when not yet loaded", name in deferredPhase1)
            }
        }
    }

    @Test
    fun `selectSecondaryWarmupMaterialNames resolves Phase 2 targets by tier and loaded state`() {
        val expectedStandardSecondary = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
            "underwater",
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(
                expectedStandardSecondary,
                Materials.selectSecondaryWarmupMaterialNames(deviceTier = tier),
            )
            val onlyUnderwater = Materials.selectSecondaryWarmupMaterialNames(
                deviceTier = tier,
                hasPrimLitRefract = false,
                hasPrimLitRefractThin = false,
                hasUnderwater = true,
                hasGodRays = false,
                hasPrimLitExtProbe = false,
                hasPrimLitExtProbeMask = false,
                hasPrimLitExtProbeBlend = false,
                hasPrimLitExtProbeBlend2Pass = false,
            )
            assertEquals(listOf("underwater"), onlyUnderwater)
        }

        val constrainedSecondary = Materials.selectSecondaryWarmupMaterialNames(
            deviceTier = DeviceTier.CONSTRAINED,
            hasPrimLitRefract = true,
            hasPrimLitRefractThin = true,
            hasUnderwater = true,
            hasGodRays = true,
            hasPrimLitExtProbe = true,
            hasPrimLitExtProbeMask = true,
            hasPrimLitExtProbeBlend = true,
        )
        assertEquals(listOf("underwater"), constrainedSecondary)
        for (disabled in Materials.TIER_DISABLEABLE_MATERIAL_NAMES) {
            assertFalse(
                "CONSTRAINED Phase 2 must never enqueue tier-disableable shader $disabled",
                disabled in constrainedSecondary,
            )
        }
    }

    @Test
    fun `phaseFor and priorityQueueFor route Phase 1 to HIGH and Phase 2 to LOW`() {
        val expectedHigh = MaterialVariantWarmupCoordinator.CORE_WARMUP_MATERIAL_NAMES + listOf(
            Materials.MATERIAL_PRIM_LIT_LOW,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW,
            Materials.MATERIAL_TERRAIN_LOW,
        )
        for (name in expectedHigh) {
            assertEquals(
                "$name must belong to PHASE_1_CORE",
                MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_1_CORE,
                MaterialVariantWarmupCoordinator.phaseFor(name),
            )
            assertEquals(
                "$name must compile on CompilerPriorityQueue.HIGH",
                Material.CompilerPriorityQueue.HIGH,
                MaterialVariantWarmupCoordinator.priorityQueueFor(name),
            )
        }

        for (name in MaterialVariantWarmupCoordinator.SECONDARY_WARMUP_MATERIAL_NAMES) {
            assertEquals(
                "$name must belong to PHASE_2_SECONDARY",
                MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_2_SECONDARY,
                MaterialVariantWarmupCoordinator.phaseFor(name),
            )
            assertEquals(
                "$name must compile on CompilerPriorityQueue.LOW",
                Material.CompilerPriorityQueue.LOW,
                MaterialVariantWarmupCoordinator.priorityQueueFor(name),
            )
        }
    }

    @Test
    fun `two-phase coordinator holds Phase 2 until Phase 1 finishes, drains rate-limited, and deduplicates direct triggers`() {
        val coordinator = MaterialVariantWarmupCoordinator()
        val dispatched = mutableListOf<Pair<String, Material.CompilerPriorityQueue>>()
        val callbacksByName = linkedMapOf<String, Runnable>()

        // Phase 1 core materials dispatch immediately on HIGH.
        for (name in listOf("prim_lit", RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)) {
            val priority = MaterialVariantWarmupCoordinator.priorityQueueFor(name)
            assertTrue(
                coordinator.schedule(
                    name = name,
                    variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(name, vsmEnabled = true),
                    phase = MaterialVariantWarmupCoordinator.WarmupPhase.forPriorityQueue(priority),
                    enqueueCompile = { _, cb ->
                        dispatched += name to priority
                        callbacksByName[name] = cb
                    },
                ),
            )
        }

        // Queue 3 Phase 2 secondary materials on LOW.
        val secondaryNames = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            "underwater",
            RenderTierPolicy.MATERIAL_GOD_RAYS,
        )
        for (name in secondaryNames) {
            assertTrue(
                coordinator.enqueuePhase2(
                    name = name,
                    variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(name, vsmEnabled = true),
                    enqueueCompile = { _, cb ->
                        dispatched += name to Material.CompilerPriorityQueue.LOW
                        callbacksByName[name] = cb
                    },
                ),
            )
        }

        assertEquals(2, coordinator.phase1PendingCount)
        assertEquals(0, coordinator.phase2PendingCount)
        assertEquals(3, coordinator.phase2QueuedCount)
        assertFalse(coordinator.isPhase1Complete)
        assertTrue(coordinator.hasPendingPhase2Work)

        // While Phase 1 is still in-flight, idle drain must dispatch 0 Phase 2 items.
        assertEquals(0, coordinator.drainPhase2(maxDispatches = 2))
        assertEquals(3, coordinator.phase2QueuedCount)

        // Direct optional trigger (e.g. warmOptionalVariant) deduplicates queued god_rays immediately.
        assertTrue(
            coordinator.schedule(
                name = RenderTierPolicy.MATERIAL_GOD_RAYS,
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(RenderTierPolicy.MATERIAL_GOD_RAYS),
                phase = MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_2_SECONDARY,
                enqueueCompile = { _, cb ->
                    dispatched += RenderTierPolicy.MATERIAL_GOD_RAYS to Material.CompilerPriorityQueue.LOW
                    callbacksByName[RenderTierPolicy.MATERIAL_GOD_RAYS] = cb
                },
            ),
        )
        assertEquals(2, coordinator.phase2QueuedCount)
        assertEquals(1, coordinator.phase2PendingCount)

        // Finish Phase 1.
        callbacksByName.getValue("prim_lit").run()
        assertEquals(0, coordinator.drainPhase2())
        callbacksByName.getValue(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS).run()
        assertTrue(coordinator.isPhase1Complete)

        // Idle frames drain remaining Phase 2 items rate-limited (1 per idle frame by default).
        assertEquals(1, coordinator.drainPhase2())
        assertEquals(1, coordinator.phase2QueuedCount)
        assertEquals(2, coordinator.phase2PendingCount)

        assertEquals(1, coordinator.drainPhase2())
        assertEquals(0, coordinator.phase2QueuedCount)
        assertFalse(coordinator.hasPendingPhase2Work)
        assertEquals(3, coordinator.phase2PendingCount)

        // Subsequent drains are no-ops.
        assertEquals(0, coordinator.drainPhase2())

        assertEquals(
            listOf(
                "prim_lit" to Material.CompilerPriorityQueue.HIGH,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS to Material.CompilerPriorityQueue.HIGH,
                RenderTierPolicy.MATERIAL_GOD_RAYS to Material.CompilerPriorityQueue.LOW,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT to Material.CompilerPriorityQueue.LOW,
                "underwater" to Material.CompilerPriorityQueue.LOW,
            ),
            dispatched,
        )
    }

    @Test
    fun `variantMaskFor preserves Filament 1_82_0 PCSS VSM bit on standard shadow-casting materials and strips it on low-tier materials`() {
        val shadowCastingMaterials = listOf(
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "terrain",
            "prim_mirror",
            RenderTierPolicy.MATERIAL_WATER_LIT,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
        )

        for (name in shadowCastingMaterials) {
            val maskWithVsm = MaterialVariantWarmupCoordinator.variantMaskFor(
                name = name,
                ssrEnabled = true,
                vsmEnabled = true,
                allowShadows = true,
                allowSkinning = true,
            )
            assertTrue(
                "$name must retain VSM bit when vsmEnabled=true and allowShadows=true",
                (maskWithVsm and Material.UserVariantFilterBit.VSM) != 0,
            )

            val maskWithoutShadows = MaterialVariantWarmupCoordinator.variantMaskFor(
                name = name,
                ssrEnabled = true,
                vsmEnabled = true,
                allowShadows = false,
                allowSkinning = true,
            )
            assertEquals(
                "$name must strip VSM bit when allowShadows=false",
                0,
                maskWithoutShadows and Material.UserVariantFilterBit.VSM,
            )
        }

        val lowTierMaterials = listOf(
            "prim_lit_low",
            Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
            "prim_lit_mask_low",
            Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED,
            "terrain_low",
        )
        for (name in lowTierMaterials) {
            val maskWithVsm = MaterialVariantWarmupCoordinator.variantMaskFor(
                name = name,
                ssrEnabled = true,
                vsmEnabled = true,
                allowShadows = true,
                allowSkinning = true,
            )
            assertEquals(
                "$name must strip VSM bit even when vsmEnabled=true and allowShadows=true",
                0,
                maskWithVsm and Material.UserVariantFilterBit.VSM,
            )
        }
    }

    @Test
    fun `cancelMaterials removes in-flight Phase 1, in-flight Phase 2, and queued Phase 2 entries without blocking future warmups`() {
        val coordinator = MaterialVariantWarmupCoordinator()
        val callbacks = linkedMapOf<String, Runnable>()
        val cancelledCallbacks = mutableListOf<Runnable>()

        // In-flight Phase 1: prim_lit (kept) + avatar_skin_sss (downgraded).
        for (name in listOf("prim_lit", RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)) {
            assertTrue(
                coordinator.schedule(
                    name = name,
                    variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(name),
                    phase = MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_1_CORE,
                    cancelAction = { r -> cancelledCallbacks += r },
                    enqueueCompile = { _, cb -> callbacks[name] = cb },
                ),
            )
        }

        // In-flight Phase 2: prim_lit_refract (downgraded).
        assertTrue(
            coordinator.schedule(
                name = RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
                phase = MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_2_SECONDARY,
                cancelAction = { r -> cancelledCallbacks += r },
                enqueueCompile = { _, cb -> callbacks[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT] = cb },
            ),
        )

        // Queued Phase 2: god_rays (downgraded) + underwater (kept).
        for (name in listOf(RenderTierPolicy.MATERIAL_GOD_RAYS, "underwater")) {
            assertTrue(
                coordinator.enqueuePhase2(
                    name = name,
                    variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(name),
                    cancelAction = { r -> cancelledCallbacks += r },
                    enqueueCompile = { _, cb -> callbacks[name] = cb },
                ),
            )
        }

        val removed = coordinator.cancelMaterials(
            setOf(
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_GOD_RAYS,
            ),
        )
        assertEquals(3, removed)
        assertFalse(coordinator.isCancelled)
        assertEquals(1, coordinator.phase1PendingCount)
        assertEquals(0, coordinator.phase2PendingCount)
        assertEquals(1, coordinator.phase2QueuedCount)
        assertEquals(
            setOf(
                callbacks.getValue(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS),
                callbacks.getValue(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
            ),
            cancelledCallbacks.toSet(),
        )

        // Late callbacks from cancelled Phase 1 and Phase 2 entries are ignored.
        callbacks.getValue(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS).run()
        callbacks.getValue(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT).run()
        assertEquals(0, coordinator.completedCount)

        // Remaining Phase 1 entry completes, unblocking queued underwater Phase 2 entry.
        callbacks.getValue("prim_lit").run()
        assertEquals(1, coordinator.completedCount)
        assertEquals(1, coordinator.drainPhase2())
        callbacks.getValue("underwater").run()
        assertEquals(2, coordinator.completedCount)

        // Future warmups after tier upgrade still succeed.
        var rewarmedCallback: Runnable? = null
        assertTrue(
            coordinator.schedule(
                name = RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS),
                phase = MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_1_CORE,
                enqueueCompile = { _, cb -> rewarmedCallback = cb },
            ),
        )
        rewarmedCallback!!.run()
        assertEquals(3, coordinator.completedCount)
    }

    @Test
    fun `cancelAll clears in-flight Phase 1, in-flight Phase 2, and queued Phase 2 entries and suppresses late callbacks`() {
        val coordinator = MaterialVariantWarmupCoordinator()
        val callbacks = linkedMapOf<String, Runnable>()
        val cancelledCallbacks = mutableListOf<Runnable>()

        assertTrue(
            coordinator.schedule(
                name = "prim_lit",
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor("prim_lit"),
                phase = MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_1_CORE,
                cancelAction = { r -> cancelledCallbacks += r },
                enqueueCompile = { _, cb -> callbacks["prim_lit"] = cb },
            ),
        )
        assertTrue(
            coordinator.schedule(
                name = RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
                phase = MaterialVariantWarmupCoordinator.WarmupPhase.PHASE_2_SECONDARY,
                cancelAction = { r -> cancelledCallbacks += r },
                enqueueCompile = { _, cb -> callbacks[RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT] = cb },
            ),
        )
        assertTrue(
            coordinator.enqueuePhase2(
                name = "underwater",
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor("underwater"),
                enqueueCompile = { _, cb -> callbacks["underwater"] = cb },
            ),
        )

        coordinator.cancelAll()

        assertTrue(coordinator.isCancelled)
        assertEquals(0, coordinator.phase1PendingCount)
        assertEquals(0, coordinator.phase2PendingCount)
        assertEquals(0, coordinator.phase2QueuedCount)
        assertFalse(coordinator.hasPendingPhase2Work)
        assertEquals(
            setOf(
                callbacks.getValue("prim_lit"),
                callbacks.getValue(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT),
            ),
            cancelledCallbacks.toSet(),
        )

        // Late callbacks and new enqueue/drain calls are no-ops after disposal.
        callbacks.getValue("prim_lit").run()
        callbacks.getValue(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT).run()
        assertEquals(0, coordinator.completedCount)
        assertFalse(
            coordinator.enqueuePhase2(
                name = RenderTierPolicy.MATERIAL_GOD_RAYS,
                variantMask = MaterialVariantWarmupCoordinator.UNLIT_BASE_VARIANT_MASK,
                enqueueCompile = { _, _ -> },
            ),
        )
        assertEquals(0, coordinator.drainPhase2())
    }
}
