package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarReskinDistancePolicyTest {

    @Test
    fun `gpu-skinned avatar bodies reskin up to 96m and stop beyond 96m`() {
        val limitD2 = avatarReskinMaxDistanceSq(isGpuSkinned = true)
        assertEquals(WORLD_AVATAR_GPU_SKIN_DISTANCE * WORLD_AVATAR_GPU_SKIN_DISTANCE, limitD2, 0.001f)

        assertTrue("GPU-skinned body at 48m should reskin", 48f * 48f <= limitD2)
        assertTrue("GPU-skinned body at 72m should reskin", 72f * 72f <= limitD2)
        assertTrue("GPU-skinned body at 96m should reskin", 96f * 96f <= limitD2)
        assertFalse("GPU-skinned body beyond 96m (96.1m) should not reskin", 96.1f * 96.1f <= limitD2)
        assertFalse("GPU-skinned body beyond 96m (100m) should not reskin", 100f * 100f <= limitD2)
    }

    @Test
    fun `cpu-skinned avatar bodies reskin up to 48m and stop at 50m`() {
        val limitD2 = avatarReskinMaxDistanceSq(isGpuSkinned = false)
        assertEquals(WORLD_AVATAR_SKIN_DISTANCE * WORLD_AVATAR_SKIN_DISTANCE, limitD2, 0.001f)

        assertTrue("CPU-skinned body at 48m should reskin", 48f * 48f <= limitD2)
        assertFalse("CPU-skinned body at 50m should not reskin", 50f * 50f <= limitD2)
        assertFalse("CPU-skinned body at 72m should not reskin", 72f * 72f <= limitD2)
        assertFalse("CPU-skinned body at 96m should not reskin", 96f * 96f <= limitD2)
    }

    @Test
    fun `helper selects explicit maxGpuSkinD2 or maxSkinD2 overrides`() {
        assertEquals(1600f, avatarReskinMaxDistanceSq(isGpuSkinned = false, maxSkinD2 = 1600f, maxGpuSkinD2 = 6400f), 0.001f)
        assertEquals(6400f, avatarReskinMaxDistanceSq(isGpuSkinned = true, maxSkinD2 = 1600f, maxGpuSkinD2 = 6400f), 0.001f)
    }
}
