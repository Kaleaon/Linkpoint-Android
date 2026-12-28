package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarPhysicsProfile
import app.linkpoint.core.scene.AvatarPhysicsSolver
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AvatarPhysicsSolverTest {

    private fun stepHelper(
        solver: AvatarPhysicsSolver,
        profile: AvatarPhysicsProfile,
        pelvis: Vec3,
        chest: Vec3,
        dt: Float,
        detail: Float,
        ws: AvatarPoseWorkspace,
    ): Boolean = solver.stepInto(
        profile = profile,
        dtSeconds = dt,
        effectiveDetail = detail,
        chestPosX = chest.x,
        chestPosY = chest.y,
        chestPosZ = chest.z,
        chestRotX = 0f,
        chestRotY = 0f,
        chestRotZ = 0f,
        chestRotW = 1f,
        pelvisPosX = pelvis.x,
        pelvisPosY = pelvis.y,
        pelvisPosZ = pelvis.z,
        pelvisRotX = 0f,
        pelvisRotY = 0f,
        pelvisRotZ = 0f,
        pelvisRotW = 1f,
        workspace = ws,
    )

    @Test
    fun all33PhysicsSlidersAreExposedInFourGroupsWithWireIndices214To246() {
        val physicsSliders = VisualParams.slidersFor(WearableType.PHYSICS)
        assertEquals(33, physicsSliders.size)

        val wireIndices = physicsSliders.map { it.paramIndex }.sorted()
        assertEquals((214..246).toList(), wireIndices)

        val paramIds = physicsSliders.map { it.id }.sorted()
        assertEquals((10000..10032).toList(), paramIds)

        val grouped = physicsSliders.groupBy { it.category }
        assertEquals(VisualParams.PHYSICS_CATEGORIES, grouped.keys.toList())
        assertEquals(7, grouped[VisualParams.PHYSICS_CAT_BREAST_BOUNCE]?.size)
        assertEquals(8, grouped[VisualParams.PHYSICS_CAT_BREAST_CLEAVAGE_SWAY]?.size)
        assertEquals(7, grouped[VisualParams.PHYSICS_CAT_BELLY_BOUNCE]?.size)
        assertEquals(11, grouped[VisualParams.PHYSICS_CAT_BUTT_BOUNCE_SWAY]?.size)

        val femaleSliders = VisualParams.filterSlidersForSex(physicsSliders, isMale = false)
        val maleSliders = VisualParams.filterSlidersForSex(physicsSliders, isMale = true)
        assertEquals(33, femaleSliders.size)
        assertEquals(18, maleSliders.size)
        assertTrue(maleSliders.none { it.category == VisualParams.PHYSICS_CAT_BREAST_BOUNCE })
        assertTrue(maleSliders.none { it.category == VisualParams.PHYSICS_CAT_BREAST_CLEAVAGE_SWAY })
    }

    @Test
    fun decodePhysicsProfileDecodesAllChannelsAndMasksBreastChannelsForMaleWhilePreservingWireBytes() {
        val params = VisualParams.defaultParams()
        // Female avatar (IDX_MALE = 0)
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val _ = VisualParams.writeSlider(params, spec, 0.75f).copyInto(params)
        }

        val femaleMorph = VisualParams.decode(params)
        val femaleProfile = femaleMorph.physicsProfile
        assertTrue(femaleProfile.isActive)
        assertTrue(femaleProfile.breastBounce.isActive)
        assertTrue(femaleProfile.breastCleavage.isActive)
        assertTrue(femaleProfile.breastSway.isActive)
        assertTrue(femaleProfile.bellyBounce.isActive)
        assertTrue(femaleProfile.buttBounce.isActive)
        assertTrue(femaleProfile.buttSway.isActive)

        // Flip sex to male without touching physics wire bytes (214..246)
        val maleParams = params.copyOf()
        maleParams[VisualParams.IDX_MALE] = 255.toByte()
        val maleMorph = VisualParams.decode(maleParams)
        val maleProfile = maleMorph.physicsProfile
        assertTrue(maleProfile.isActive)
        assertFalse(maleProfile.breastBounce.isActive)
        assertFalse(maleProfile.breastCleavage.isActive)
        assertFalse(maleProfile.breastSway.isActive)
        assertTrue(maleProfile.bellyBounce.isActive)
        assertTrue(maleProfile.buttBounce.isActive)
        assertTrue(maleProfile.buttSway.isActive)

        // Wire bytes 214..246 remain untouched
        for (idx in 214..246) {
            assertEquals(params[idx], maleParams[idx])
        }
    }

    @Test
    fun solverDrivesAllSixChannelsAndConvergesToRestUnderDamping() {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val v = when {
                spec.label.contains("Damping") -> 0.55f
                spec.label.contains("Spring") -> 0.60f
                spec.label.contains("Mass") -> 0.45f
                spec.label.contains("Max Effect") -> 0.85f
                else -> 0.70f
            }
            val _ = VisualParams.writeSlider(params, spec, v).copyInto(params)
        }
        val profile = VisualParams.decode(params).physicsProfile
        val solver = AvatarPhysicsSolver()
        val ws = AvatarPoseWorkspace()

        // Initialize anchor at rest
        val _ = stepHelper(solver, profile, Vec3(10f, 10f, 20f), Vec3(10f, 10f, 20.4f), 1f / 60f, 1f, ws)
        // Apply upward + lateral + forward impulse via sudden velocity change
        val _ = stepHelper(solver, profile, Vec3(10.05f, 10.04f, 20.06f), Vec3(10.05f, 10.04f, 20.46f), 1f / 60f, 1f, ws)
        val _ = stepHelper(solver, profile, Vec3(10.12f, 10.10f, 20.16f), Vec3(10.12f, 10.10f, 20.56f), 1f / 60f, 1f, ws)

        assertTrue("Physics offsets should be active after impulse", ws.hasPhysicsOffsets)
        val peakPecZ = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_LEFT_PEC * 3 + 2])
        val peakPecY = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_LEFT_PEC * 3 + 1])
        val peakBellyZ = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_BELLY * 3 + 2])
        val peakButtZ = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_BUTT * 3 + 2])
        val peakButtY = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_BUTT * 3 + 1])
        assertTrue("Breast bounce should displace LEFT_PEC Z (got $peakPecZ)", peakPecZ > 1e-4f)
        assertTrue("Breast sway/cleavage should displace LEFT_PEC Y (got $peakPecY)", peakPecY > 1e-4f)
        assertTrue("Belly bounce should displace BELLY Z (got $peakBellyZ)", peakBellyZ > 1e-4f)
        assertTrue("Butt bounce should displace BUTT Z (got $peakButtZ)", peakButtZ > 1e-4f)
        assertTrue("Butt sway should displace BUTT Y (got $peakButtY)", peakButtY > 1e-4f)

        // Hold stationary for 4 seconds and verify convergence toward rest
        val settledPelvis = Vec3(10.12f, 10.10f, 20.16f)
        val settledChest = Vec3(10.12f, 10.10f, 20.56f)
        repeat(240) {
            val _ = stepHelper(solver, profile, settledPelvis, settledChest, 1f / 60f, 1f, ws)
        }
        val settledPecZ = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_LEFT_PEC * 3 + 2])
        val settledButtZ = abs(ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_BUTT * 3 + 2])
        assertTrue("Breast bounce should damp down (settled=$settledPecZ, peak=$peakPecZ)", settledPecZ < peakPecZ * 0.25f)
        assertTrue("Butt bounce should damp down (settled=$settledButtZ, peak=$peakButtZ)", settledButtZ < peakButtZ * 0.25f)
    }

    @Test
    fun solverRemainsFiniteAndBoundedUnderExtremeParametersAndLargeDt() {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val v = when {
                spec.label.contains("Spring") -> 1.0f
                spec.label.contains("Mass") -> 0.0f
                spec.label.contains("Damping") -> 0.0f
                spec.label.contains("Drag") -> 0.0f
                spec.label.contains("Max Effect") -> 1.0f
                else -> 1.0f
            }
            val _ = VisualParams.writeSlider(params, spec, v).copyInto(params)
        }
        val profile = VisualParams.decode(params).physicsProfile
        val solver = AvatarPhysicsSolver()
        val ws = AvatarPoseWorkspace()

        for (step in 0 until 120) {
            val z = 20f + if (step % 2 == 0) 0.35f else -0.35f
            val y = 10f + if (step % 3 == 0) 0.25f else -0.25f
            val _ = stepHelper(solver, profile, Vec3(10f, y, z), Vec3(10f, y, z + 0.4f), 0.5f, 1f, ws)
            for (v in ws.physicsOffsets) {
                assertTrue("Offset must be finite, got $v", v.isFinite())
                assertTrue("Offset must be bounded, got $v", abs(v) <= 0.25f)
            }
            for (v in ws.physicsScales) {
                assertTrue("Scale must be finite, got $v", v.isFinite())
                assertTrue("Scale must be bounded, got $v", v in 0.5f..1.5f)
            }
        }
    }

    @Test
    fun teleportJumpResetsVelocitiesAndDisplacements() {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val _ = VisualParams.writeSlider(params, spec, 0.85f).copyInto(params)
        }
        val profile = VisualParams.decode(params).physicsProfile
        val solver = AvatarPhysicsSolver()
        val ws = AvatarPoseWorkspace()

        val _ = stepHelper(solver, profile, Vec3(10f, 10f, 20f), Vec3(10f, 10f, 20.4f), 1f / 60f, 1f, ws)
        val _ = stepHelper(solver, profile, Vec3(10f, 10f, 20.15f), Vec3(10f, 10f, 20.55f), 1f / 60f, 1f, ws)
        assertTrue(ws.hasPhysicsOffsets)

        // Teleport 50 meters away (> 2m threshold)
        val _ = stepHelper(solver, profile, Vec3(60f, 10f, 20f), Vec3(60f, 10f, 20.4f), 1f / 60f, 1f, ws)
        assertFalse("Teleport must clear active physics offsets", ws.hasPhysicsOffsets)
        for (v in ws.physicsOffsets) {
            assertEquals(0f, v, 1e-6f)
        }
    }

    @Test
    fun computePoseIntoAppliesPhysicsOffsetsToCollisionVolumesAndRestoresWhenDisabled() {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val _ = VisualParams.writeSlider(params, spec, 0.9f).copyInto(params)
        }
        val morph = VisualParams.decode(params)
        val staticWs = AvatarPoseWorkspace()
        val staticPose = AvatarRig.computePoseInto(staticWs, avatarScaleZ = AvatarRig.REST_HEIGHT, shapeMorph = morph)

        val dynWs = AvatarPoseWorkspace()
        val solver = AvatarPhysicsSolver()
        val _ = stepHelper(solver, morph.physicsProfile, Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0.4f), 1f / 60f, 1f, dynWs)
        val _ = stepHelper(solver, morph.physicsProfile, Vec3(0.05f, 0.05f, 0.12f), Vec3(0.05f, 0.05f, 0.52f), 1f / 60f, 1f, dynWs)
        val dynPose = AvatarRig.computePoseInto(dynWs, avatarScaleZ = AvatarRig.REST_HEIGHT, shapeMorph = morph)

        fun boneDelta(name: String): Float {
            val s = staticPose.jointPosition(name)
            val d = dynPose.jointPosition(name)
            return abs(d.x - s.x) + abs(d.y - s.y) + abs(d.z - s.z)
        }

        assertTrue("LEFT_PEC must move with physics", boneDelta("LEFT_PEC") > 1e-4f)
        assertTrue("BELLY must move with physics", boneDelta("BELLY") > 1e-4f)
        assertTrue("BUTT must move with physics", boneDelta("BUTT") > 1e-4f)

        // Setting detail = 0 restores static collision volume positions
        val _ = stepHelper(solver, morph.physicsProfile, Vec3(0.05f, 0.05f, 0.12f), Vec3(0.05f, 0.05f, 0.52f), 1f / 60f, 0f, dynWs)
        val restoredPose = AvatarRig.computePoseInto(dynWs, avatarScaleZ = AvatarRig.REST_HEIGHT, shapeMorph = morph)
        for (name in listOf("LEFT_PEC", "BELLY", "BUTT")) {
            val s = staticPose.jointPosition(name)
            val r = restoredPose.jointPosition(name)
            assertEquals(s.x, r.x, 1e-5f)
            assertEquals(s.y, r.y, 1e-5f)
            assertEquals(s.z, r.z, 1e-5f)
        }
    }

    @Test
    fun inactiveProfileProducesNoOffsets() {
        val solver = AvatarPhysicsSolver()
        val ws = AvatarPoseWorkspace()
        val _ = stepHelper(solver, AvatarPhysicsProfile.INACTIVE, Vec3(0f, 0f, 0f), Vec3(0f, 0f, 0.4f), 1f / 60f, 1f, ws)
        val _ = stepHelper(solver, AvatarPhysicsProfile.INACTIVE, Vec3(0f, 0f, 0.2f), Vec3(0f, 0f, 0.6f), 1f / 60f, 1f, ws)
        assertFalse(ws.hasPhysicsOffsets)
    }

    @Test
    fun stationaryAvatarWithGravitySettlesToRestEquilibriumWhilePreservingOffsets() {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val v = when {
                spec.label.contains("Gravity") -> 0.70f
                spec.label.contains("Damping") -> 0.70f
                spec.label.contains("Spring") -> 0.50f
                spec.label.contains("Mass") -> 0.35f
                spec.label.contains("Max Effect") -> 0.90f
                else -> 0.50f
            }
            val _ = VisualParams.writeSlider(params, spec, v).copyInto(params)
        }
        val profile = VisualParams.decode(params).physicsProfile
        assertTrue("Expected non-zero breast gravity", profile.breastBounce.gravity > 0f)

        val solver = AvatarPhysicsSolver()
        val ws = AvatarPoseWorkspace()
        val pelvis = Vec3(10f, 10f, 20f)
        val chest = Vec3(10f, 10f, 20.4f)

        // Step stationary avatar for up to 4 seconds (240 frames @ 60 Hz) to reach gravity equilibrium.
        repeat(240) {
            val _ = stepHelper(solver, profile, pelvis, chest, 1f / 60f, 1f, ws)
        }

        assertFalse("Stationary gravity-loaded springs must settle to rest equilibrium", solver.hasActiveMotion())
        assertTrue("Static gravity offsets must remain active in workspace", ws.hasPhysicsOffsets)
        val settledPecZ = ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_LEFT_PEC * 3 + 2]
        assertTrue("Expected non-zero downward gravity sag on LEFT_PEC Z (got $settledPecZ)", settledPecZ < -1e-4f)

        // Subsequent stationary steps must report no output change while preserving exact static offsets.
        val _ = stepHelper(solver, profile, pelvis, chest, 1f / 60f, 1f, ws)
        assertFalse("Resting equilibrium step must not report output changes", solver.lastStepChangedOutputs)
        assertFalse("Solver must remain at rest on subsequent stationary frames", solver.hasActiveMotion())
        assertTrue("Workspace must retain static gravity offsets while resting", ws.hasPhysicsOffsets)
        assertEquals(settledPecZ, ws.physicsOffsets[AvatarPoseWorkspace.PHYSICS_SLOT_LEFT_PEC * 3 + 2], 1e-6f)

        // Applying motion wakes the solver and reports changed outputs again.
        val _ = stepHelper(solver, profile, Vec3(10f, 10f, 20.12f), Vec3(10f, 10f, 20.52f), 1f / 60f, 1f, ws)
        assertTrue("Moving avatar must wake solver from rest equilibrium", solver.hasActiveMotion())
        assertTrue("Moving avatar must report changed outputs", solver.lastStepChangedOutputs)
    }
}
