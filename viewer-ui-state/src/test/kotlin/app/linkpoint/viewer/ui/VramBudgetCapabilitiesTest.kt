package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class VramBudgetCapabilitiesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val filamentStatus = RenderBackendStatus()

    @Test
    fun `constrained tier resolves CONSTRAINED_TIER badge and 256 MiB ceiling`() {
        val caps = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            maxAllowedVramBudgetMb = 256,
        )
        assertEquals(256, caps.maxAllowedVramBudgetMb)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, caps.vramBudgetBadgeKey)
        assertEquals(VramBudgetSummaryKey.CONSTRAINED_TIER, caps.vramBudgetSummaryKey)
        assertEquals(256, caps.effectiveVramBudgetMb(1024))
        assertEquals(128, caps.effectiveVramBudgetMb(128))
    }

    @Test
    fun `4 GB physical RAM on standard tier resolves HARDWARE_LIMIT badge and 256 MiB ceiling`() {
        val caps = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            maxAllowedVramBudgetMb = 256,
        )
        assertEquals(256, caps.maxAllowedVramBudgetMb)
        assertEquals(GraphicsCapabilityBadgeKey.HARDWARE_LIMIT, caps.vramBudgetBadgeKey)
        assertEquals(VramBudgetSummaryKey.HARDWARE_LIMIT, caps.vramBudgetSummaryKey)
        assertEquals(256, caps.effectiveVramBudgetMb(1024))
        assertEquals(192, caps.effectiveVramBudgetMb(192))
    }

    @Test
    fun `unrestricted high-end device resolves no badge and full 1024 MiB ceiling`() {
        val caps = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            maxAllowedVramBudgetMb = 1024,
        )
        assertEquals(1024, caps.maxAllowedVramBudgetMb)
        assertNull(caps.vramBudgetBadgeKey)
        assertEquals(VramBudgetSummaryKey.UNRESTRICTED, caps.vramBudgetSummaryKey)
        assertEquals(1024, caps.effectiveVramBudgetMb(1024))
        assertEquals(512, caps.effectiveVramBudgetMb(512))
    }
}
