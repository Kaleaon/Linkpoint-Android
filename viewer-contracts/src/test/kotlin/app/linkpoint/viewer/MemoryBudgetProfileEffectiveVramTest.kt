package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MemoryBudgetProfileEffectiveVramTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    @Test
    fun `constrained tier caps effective and maxAllowed VRAM at 256 MiB while preserving raw vramBudgetMb`() {
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 8L * gib,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(1024, profile.vramBudgetMb)
        assertEquals(256, profile.maxAllowedVramBudgetMb)
        assertEquals(256, profile.effectiveVramBudgetMb)

        val lowerRequest = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 8L * gib,
            vramBudgetMb = 128,
            isLowRamDevice = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(128, lowerRequest.vramBudgetMb)
        assertEquals(256, lowerRequest.maxAllowedVramBudgetMb)
        assertEquals(128, lowerRequest.effectiveVramBudgetMb)
    }

    @Test
    fun `4 GB physical RAM caps effective and maxAllowed VRAM at 256 MiB on standard tier`() {
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 4L * gib,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1024, profile.vramBudgetMb)
        assertEquals(256, profile.maxAllowedVramBudgetMb)
        assertEquals(256, profile.effectiveVramBudgetMb)
    }

    @Test
    fun `unrestricted high-end 8 GB device allows full 1024 MiB VRAM budget`() {
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 8L * gib,
            vramBudgetMb = 1024,
            isLowRamDevice = false,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(1024, profile.vramBudgetMb)
        assertEquals(1024, profile.maxAllowedVramBudgetMb)
        assertEquals(1024, profile.effectiveVramBudgetMb)
    }

    @Test
    fun `2 GB low-RAM device enforces 96 MiB physical ceiling`() {
        val profile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 2L * gib,
            vramBudgetMb = 512,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(512, profile.vramBudgetMb)
        assertEquals(96, profile.maxAllowedVramBudgetMb)
        assertEquals(96, profile.effectiveVramBudgetMb)
    }
}
