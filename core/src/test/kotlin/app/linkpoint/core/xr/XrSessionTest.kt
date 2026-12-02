package app.linkpoint.core.xr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The XR session state machine + runtime probe (design §9, session 274):
 * the legal transition graph, the honest no-runtime degrade, and the
 * latch-as-state rule for probe failures. Pure, no engine, no device.
 */
class XrSessionTest {

    private fun presentController(name: String = "Test Runtime"): XrSessionController =
        XrSessionController(XrRuntimeProbe { XrProbeResult.Present(name) })

    @Test fun happyPathRunsTheFullGraph() {
        val c = presentController("Mock XR Runtime")
        assertEquals(XrSessionState.IDLE, c.state)
        c.probeRuntime()
        assertEquals(XrSessionState.READY, c.state)
        assertEquals("Mock XR Runtime", c.runtimeName)
        c.beginSession()
        assertEquals(XrSessionState.SESSION_RUNNING, c.state)
        c.endSession()
        assertEquals(XrSessionState.SESSION_STOPPED, c.state)
        c.reset()
        assertEquals(XrSessionState.IDLE, c.state)
        assertNull(c.runtimeName)
        assertNull(c.lastError)
    }

    @Test fun absentProbeLandsNoRuntimeAndResets() {
        val c = XrSessionController(
            // An arbitrary native code — the value is carried, never interpreted;
            // no spec constant is asserted here.
            XrRuntimeProbe { XrProbeResult.Absent("No XR runtime found on this device", 123) },
        )
        c.probeRuntime()
        assertEquals(XrSessionState.NO_RUNTIME, c.state)
        assertNull(c.runtimeName)
        assertThrows(IllegalStateException::class.java) { c.beginSession() }
        c.reset()
        assertEquals(XrSessionState.IDLE, c.state)
    }

    @Test fun loaderMissingLandsNoRuntime() {
        val c = XrSessionController(
            XrRuntimeProbe { XrProbeResult.LoaderMissing("libopenxr_loader.so not found") },
        )
        c.probeRuntime()
        assertEquals(XrSessionState.NO_RUNTIME, c.state)
        c.reset()
        assertEquals(XrSessionState.IDLE, c.state)
    }

    @Test fun throwingProbeLatchesErrorInsteadOfPropagating() {
        val boom = RuntimeException("loader segfault")
        val c = XrSessionController(XrRuntimeProbe { throw boom })
        c.probeRuntime()
        assertEquals(XrSessionState.ERROR, c.state)
        assertTrue(c.lastError === boom)
        c.reset()
        assertEquals(XrSessionState.IDLE, c.state)
        assertNull(c.lastError)
    }

    @Test fun illegalTransitionsThrow() {
        val c = presentController()
        assertThrows(IllegalStateException::class.java) { c.beginSession() }
        assertThrows(IllegalStateException::class.java) { c.endSession() }
        assertThrows(IllegalStateException::class.java) { c.reset() }
        c.probeRuntime()
        assertEquals(XrSessionState.READY, c.state)
        assertThrows(IllegalStateException::class.java) { c.probeRuntime() }
        assertThrows(IllegalStateException::class.java) { c.endSession() }
        assertThrows(IllegalStateException::class.java) { c.reset() }
        c.beginSession()
        assertThrows(IllegalStateException::class.java) { c.beginSession() }
        assertThrows(IllegalStateException::class.java) { c.probeRuntime() }
        assertThrows(IllegalStateException::class.java) { c.reset() }
    }

    @Test fun noRuntimeProbeDegradesHonestly() {
        val result = NoRuntimeXrProbe.probe()
        assertTrue(result is XrProbeResult.Absent)
        val absent = result as XrProbeResult.Absent
        assertEquals("No XR runtime found on this device", absent.reason)
        // No native probe ran, so no XrResult code is invented.
        assertNull(absent.xrResult)
    }

    @Test fun presentProbeResultCarriesRuntimeName() {
        val result = XrProbeResult.Present("Quest Link")
        assertEquals("Quest Link", result.runtimeName)
    }
}
