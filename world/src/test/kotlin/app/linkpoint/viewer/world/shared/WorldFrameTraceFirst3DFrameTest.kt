package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.CoreTrace
import app.linkpoint.core.diagnostics.PerfettoTraceCatalog
import app.linkpoint.core.diagnostics.TraceBridge
import app.linkpoint.viewer.world.FirstFrameSignalGate
import app.linkpoint.viewer.world.RegionFirstFrameSignalGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldFrameTraceFirst3DFrameTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun firstFrameGateEmitsLinkpointFirst3DFrameExactlyOnce() {
        val recordedSections = mutableListOf<String>()
        val previousBridge = CoreTrace.bridge
        CoreTrace.bridge = object : TraceBridge {
            override fun isEnabled(): Boolean = true

            override fun beginSection(label: String) {
                val _ = recordedSections.add(label)
            }

            override fun endSection() = Unit
        }
        try {
            val gate = FirstFrameSignalGate()
            assertTrue(gate.onBackendFrameCompleted())
            WorldFrameTrace.first3DFrame {}

            assertFalse(gate.onBackendFrameCompleted())
            if (gate.onBackendFrameCompleted()) {
                WorldFrameTrace.first3DFrame {}
            }

            assertEquals(listOf("Linkpoint.First3DFrame"), recordedSections)
            assertEquals("Linkpoint.First3DFrame", WorldFrameTrace.SECTION_FIRST_3D_FRAME)
            assertEquals(
                "rendererFirst3DFrameDurationMs",
                PerfettoTraceCatalog.resolveMetricName(WorldFrameTrace.SECTION_FIRST_3D_FRAME),
            )
        } finally {
            CoreTrace.bridge = previousBridge
        }
    }

    @Test
    fun destroyedGateSuppressesFirst3DFrameEmission() {
        val recordedSections = mutableListOf<String>()
        val previousBridge = CoreTrace.bridge
        CoreTrace.bridge = object : TraceBridge {
            override fun isEnabled(): Boolean = true

            override fun beginSection(label: String) {
                val _ = recordedSections.add(label)
            }

            override fun endSection() = Unit
        }
        try {
            val gate = FirstFrameSignalGate()
            gate.markDestroyed()
            if (gate.onBackendFrameCompleted()) {
                WorldFrameTrace.first3DFrame {}
            }
            assertTrue(recordedSections.isEmpty())
        } finally {
            CoreTrace.bridge = previousBridge
        }
    }

    @Test
    fun regionFirstFrameGateIgnoresInitialRegionAndEmitsOncePerRegionTransition() {
        val recordedSections = mutableListOf<String>()
        val previousBridge = CoreTrace.bridge
        CoreTrace.bridge = object : TraceBridge {
            override fun isEnabled(): Boolean = true

            override fun beginSection(label: String) {
                val _ = recordedSections.add(label)
            }

            override fun endSection() = Unit
        }
        try {
            val firstFrameGate = FirstFrameSignalGate()
            val regionGate = RegionFirstFrameSignalGate()

            // Initial launch: 0L -> Region A does not arm regionFirstFrameGate.
            assertFalse(regionGate.onRegionHandleObserved(0L))
            assertFalse(regionGate.onRegionHandleObserved(1001L))
            assertFalse(regionGate.isArmed)
            if (firstFrameGate.onBackendFrameCompleted()) {
                WorldFrameTrace.first3DFrame {}
            }
            if (regionGate.onBackendFrameCompleted()) {
                WorldFrameTrace.regionFirst3DFrame {}
            }
            assertEquals(listOf("Linkpoint.First3DFrame"), recordedSections)

            // Same region handle stays unarmed.
            assertFalse(regionGate.onRegionHandleObserved(1001L))
            assertFalse(regionGate.isArmed)

            // Direct region transition A -> B arms the gate once.
            assertTrue(regionGate.onRegionHandleObserved(2002L))
            assertTrue(regionGate.isArmed)
            if (firstFrameGate.onBackendFrameCompleted()) {
                WorldFrameTrace.first3DFrame {}
            }
            if (regionGate.onBackendFrameCompleted()) {
                WorldFrameTrace.regionFirst3DFrame {}
            }
            assertFalse(regionGate.isArmed)
            // Subsequent frames in Region B do not re-emit.
            assertFalse(regionGate.onBackendFrameCompleted())

            // Transient disconnect (0L) during teleport B -> 0L -> C still detects transition to C.
            assertFalse(regionGate.onRegionHandleObserved(0L))
            assertFalse(regionGate.isArmed)
            assertTrue(regionGate.onRegionHandleObserved(3003L))
            assertTrue(regionGate.isArmed)
            if (regionGate.onBackendFrameCompleted()) {
                WorldFrameTrace.regionFirst3DFrame {}
            }
            assertFalse(regionGate.isArmed)

            assertEquals(
                listOf(
                    "Linkpoint.First3DFrame",
                    "Linkpoint.RegionFirst3DFrame",
                    "Linkpoint.RegionFirst3DFrame",
                ),
                recordedSections,
            )
            assertEquals("Linkpoint.RegionFirst3DFrame", WorldFrameTrace.SECTION_REGION_FIRST_3D_FRAME)
            assertEquals(
                "rendererRegionFirst3DFrameDurationMs",
                PerfettoTraceCatalog.resolveMetricName(WorldFrameTrace.SECTION_REGION_FIRST_3D_FRAME),
            )
        } finally {
            CoreTrace.bridge = previousBridge
        }
    }

    @Test
    fun destroyedRegionGateSuppressesArmingAndEmission() {
        val regionGate = RegionFirstFrameSignalGate()
        assertFalse(regionGate.onRegionHandleObserved(1001L))
        assertTrue(regionGate.onRegionHandleObserved(2002L))
        assertTrue(regionGate.isArmed)

        regionGate.markDestroyed()
        assertFalse(regionGate.isArmed)
        assertFalse(regionGate.onBackendFrameCompleted())
        assertFalse(regionGate.onRegionHandleObserved(3003L))
        assertFalse(regionGate.isArmed)
    }
}
