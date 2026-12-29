package app.linkpoint.core

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.diagnostics.RenderMetadataOverlayGroup
import app.linkpoint.core.scene.AvatarRig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderMetadataOverlayCoreTest {

    @Test
    fun renderMetadataOverlayEnumDefinesTenDistinctBitsAndPartitionsGeometryAndLabels() {
        val entries = RenderMetadataOverlay.entries
        assertEquals(10, entries.size)
        val distinctBits = entries.map { it.bit }.toSet()
        assertEquals(entries.size, distinctBits.size)
        for (overlay in entries) {
            assertEquals(1, Integer.bitCount(overlay.bit))
        }
        assertEquals(
            RenderMetadataOverlay.ALL_MASK,
            RenderMetadataOverlay.GEOMETRY_3D_MASK or RenderMetadataOverlay.PROJECTED_LABEL_MASK,
        )
        assertEquals(
            0,
            RenderMetadataOverlay.GEOMETRY_3D_MASK and RenderMetadataOverlay.PROJECTED_LABEL_MASK,
        )
        assertEquals(7, Integer.bitCount(RenderMetadataOverlay.GEOMETRY_3D_MASK))
        assertEquals(3, Integer.bitCount(RenderMetadataOverlay.PROJECTED_LABEL_MASK))

        val groups = entries.map { it.group }.toSet()
        assertEquals(RenderMetadataOverlayGroup.entries.toSet(), groups)
    }

    @Test
    fun renderDebugFilterTracksRenderMetadataMaskInteropAndClearPreservesRange() {
        val defaults = RenderDebugFilter()
        assertEquals(0, defaults.renderMetadataMask)
        assertEquals(0, defaults.effectiveRenderMetadataMask)
        assertEquals(
            RenderDebugFilter.DEFAULT_RENDER_METADATA_RANGE_METERS,
            defaults.renderMetadataRangeMeters,
            0.001f,
        )
        assertFalse(defaults.hasActiveRenderMetadataOverlays)
        assertFalse(defaults.hasActiveRenderMetadataGeometry)
        assertFalse(defaults.hasActiveRenderMetadataLabels)
        assertEquals(0, defaults.activeRenderMetadataCount)
        assertFalse(defaults.hasActiveDiagnosticOverlays)
        assertFalse(defaults.hasActiveOverrides)

        // Enabling a 3D geometry overlay activates geometry + diagnostic overlays.
        val withBoxes = defaults.withRenderMetadataOverlay(RenderMetadataOverlay.BOUNDING_BOXES, true)
        assertTrue(withBoxes.isRenderMetadataEnabled(RenderMetadataOverlay.BOUNDING_BOXES))
        assertTrue(withBoxes.hasActiveRenderMetadataOverlays)
        assertTrue(withBoxes.hasActiveRenderMetadataGeometry)
        assertFalse(withBoxes.hasActiveRenderMetadataLabels)
        assertEquals(1, withBoxes.activeRenderMetadataCount)
        assertTrue(withBoxes.hasActiveDiagnosticOverlays)
        assertTrue(withBoxes.hasActiveOverrides)

        // Enabling a projected label overlay activates label flag without geometry.
        val withLod = defaults.withRenderMetadataOverlay(RenderMetadataOverlay.LOD_INFO, true)
        assertTrue(withLod.isRenderMetadataEnabled(RenderMetadataOverlay.LOD_INFO))
        assertTrue(withLod.hasActiveRenderMetadataOverlays)
        assertFalse(withLod.hasActiveRenderMetadataGeometry)
        assertTrue(withLod.hasActiveRenderMetadataLabels)
        assertEquals(1, withLod.activeRenderMetadataCount)
        assertTrue(withLod.hasActiveDiagnosticOverlays)

        // Legacy showReflectionProbes interoperates seamlessly with REFLECTION_PROBES.
        val legacyProbes = defaults.copy(showReflectionProbes = true)
        assertTrue(legacyProbes.isRenderMetadataEnabled(RenderMetadataOverlay.REFLECTION_PROBES))
        assertTrue(legacyProbes.hasActiveRenderMetadataGeometry)
        assertEquals(1, legacyProbes.activeRenderMetadataCount)
        val disabledViaMask = legacyProbes.withRenderMetadataOverlay(RenderMetadataOverlay.REFLECTION_PROBES, false)
        assertFalse(disabledViaMask.showReflectionProbes)
        assertFalse(disabledViaMask.isRenderMetadataEnabled(RenderMetadataOverlay.REFLECTION_PROBES))

        val enabledViaMask = defaults.withRenderMetadataOverlay(RenderMetadataOverlay.REFLECTION_PROBES, true)
        assertTrue(enabledViaMask.showReflectionProbes)
        assertTrue(enabledViaMask.isRenderMetadataEnabled(RenderMetadataOverlay.REFLECTION_PROBES))

        // clearDiagnosticOverlays clears all metadata flags + showReflectionProbes while keeping range.
        val cleared = defaults
            .withRenderMetadataOverlay(RenderMetadataOverlay.BOUNDING_BOXES, true)
            .withRenderMetadataOverlay(RenderMetadataOverlay.REFLECTION_PROBES, true)
            .withRenderMetadataOverlay(RenderMetadataOverlay.TRIANGLE_COUNT, true)
            .copy(renderMetadataRangeMeters = 96f)
            .clearDiagnosticOverlays()

        assertEquals(0, cleared.renderMetadataMask)
        assertEquals(0, cleared.effectiveRenderMetadataMask)
        assertFalse(cleared.showReflectionProbes)
        assertFalse(cleared.hasActiveRenderMetadataOverlays)
        assertFalse(cleared.hasActiveDiagnosticOverlays)
        assertEquals(96f, cleared.renderMetadataRangeMeters, 0.001f)
    }

    @Test
    fun avatarRigAndPoseExposeCollisionVolumeFlagsParentIndicesAndScales() {
        val pose = AvatarRig.computePose(avatarScaleZ = 1.8f)
        val jointCount = AvatarRig.JOINTS.size
        var skeletalCount = 0
        var collisionVolumeCount = 0
        for (i in 0 until jointCount) {
            if (AvatarRig.isCollisionVolume(i)) {
                collisionVolumeCount++
            } else {
                skeletalCount++
            }
            val parent = AvatarRig.parentIndex(i)
            assertTrue("Parent index $parent out of range for joint $i", parent in -1 until jointCount)
            assertTrue("Joint $i scaleX should be finite", pose.jointScaleX(i).isFinite())
            assertTrue("Joint $i scaleY should be finite", pose.jointScaleY(i).isFinite())
            assertTrue("Joint $i scaleZ should be finite", pose.jointScaleZ(i).isFinite())
        }
        assertTrue("Expected skeletal joints", skeletalCount > 0)
        assertTrue("Expected fitted-mesh collision volumes", collisionVolumeCount > 0)
    }
}
