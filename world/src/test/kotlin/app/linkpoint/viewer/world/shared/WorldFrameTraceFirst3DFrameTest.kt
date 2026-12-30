package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.CoreTrace
import app.linkpoint.core.diagnostics.PerfettoTraceCatalog
import app.linkpoint.core.diagnostics.TraceBridge
import app.linkpoint.viewer.world.FirstFrameSignalGate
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
}
