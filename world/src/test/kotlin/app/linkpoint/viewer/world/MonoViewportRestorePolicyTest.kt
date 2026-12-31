package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that mono viewport restoration and stereoscopic resource teardown
 * execute independently of [WorldRenderer.arCoreSessionActive] while preserving
 * [WorldRenderer.arCoreCustomProjection].
 */
class MonoViewportRestorePolicyTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun noOpWhenMonoFovMatchesAndStereoNotApplied() {
        var restoredViewport: Pair<Int, Int>? = null
        var perspectiveCalls = 0
        var customProjectionCalls = 0
        var stereoCleanupCalls = 0

        val updatedFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = false,
            arCoreCustomProjection = null,
            lastStereoApplied = false,
            lastAppliedFov = 60.0,
            fovDegrees = 60.02,
            viewportWidth = 1920,
            viewportHeight = 1080,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = { customProjectionCalls++ },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, updatedFov, 1e-6)
        assertNull(restoredViewport)
        assertEquals(0, perspectiveCalls)
        assertEquals(0, customProjectionCalls)
        assertEquals(0, stereoCleanupCalls)
    }

    @Test
    fun arCorePanoramaExitRestoresViewportAndPreservesCustomProjectionWithoutRepeating() {
        val customProjection = DoubleArray(16) { it.toDouble() }
        var restoredViewport: Pair<Int, Int>? = null
        var perspectiveCalls = 0
        var appliedCustomProjection: DoubleArray? = null
        var customProjectionCalls = 0
        var stereoCleanupCalls = 0

        val updatedFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = customProjection,
            lastStereoApplied = false,
            lastAppliedFov = -1.0,
            fovDegrees = 60.0,
            viewportWidth = 1920,
            viewportHeight = 1080,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = {
                appliedCustomProjection = it
                customProjectionCalls++
            },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, updatedFov, 1e-6)
        assertEquals(1920 to 1080, restoredViewport)
        assertEquals(0, perspectiveCalls)
        assertEquals(1, customProjectionCalls)
        assertSame(customProjection, appliedCustomProjection)
        assertEquals(0, stereoCleanupCalls)

        // Subsequent mono frame under ARCore should be a no-op once lastAppliedFov is updated.
        restoredViewport = null
        val secondFrameFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = customProjection,
            lastStereoApplied = false,
            lastAppliedFov = updatedFov,
            fovDegrees = 60.0,
            viewportWidth = 1920,
            viewportHeight = 1080,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = { customProjectionCalls++ },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, secondFrameFov, 1e-6)
        assertNull(restoredViewport)
        assertEquals(0, perspectiveCalls)
        assertEquals(1, customProjectionCalls)
        assertEquals(0, stereoCleanupCalls)
    }

    @Test
    fun arCoreStereoExitRestoresViewportReleasesStereoTargetsAndPreservesCustomProjection() {
        val customProjection = DoubleArray(16) { (it + 1).toDouble() }
        var restoredViewport: Pair<Int, Int>? = null
        var perspectiveCalls = 0
        var appliedCustomProjection: DoubleArray? = null
        var stereoCleanupCalls = 0
        var lastStereoApplied = true

        val updatedFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = customProjection,
            lastStereoApplied = lastStereoApplied,
            lastAppliedFov = 60.0,
            fovDegrees = 60.0,
            viewportWidth = 2400,
            viewportHeight = 1080,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = { appliedCustomProjection = it },
            cleanupStereoState = {
                stereoCleanupCalls++
                lastStereoApplied = false
            },
        )

        assertEquals(60.0, updatedFov, 1e-6)
        assertEquals(2400 to 1080, restoredViewport)
        assertEquals(0, perspectiveCalls)
        assertSame(customProjection, appliedCustomProjection)
        assertEquals(1, stereoCleanupCalls)

        // Subsequent frame does not repeat stereo teardown or viewport restoration.
        restoredViewport = null
        val secondFrameFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = customProjection,
            lastStereoApplied = lastStereoApplied,
            lastAppliedFov = updatedFov,
            fovDegrees = 60.0,
            viewportWidth = 2400,
            viewportHeight = 1080,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = { appliedCustomProjection = it },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, secondFrameFov, 1e-6)
        assertNull(restoredViewport)
        assertEquals(1, stereoCleanupCalls)
    }

    @Test
    fun arCoreActiveBeforeCustomProjectionPopulatedRestoresViewportStereoCleanupAndFallbackProjection() {
        var restoredViewport: Pair<Int, Int>? = null
        var perspectiveCalls = 0
        var customProjectionCalls = 0
        var stereoCleanupCalls = 0

        val updatedFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = null,
            lastStereoApplied = true,
            lastAppliedFov = 60.0,
            fovDegrees = 60.0,
            viewportWidth = 1080,
            viewportHeight = 2340,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = { customProjectionCalls++ },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, updatedFov, 1e-6)
        assertEquals(1080 to 2340, restoredViewport)
        assertEquals(1, perspectiveCalls)
        assertEquals(0, customProjectionCalls)
        assertEquals(1, stereoCleanupCalls)
    }

    @Test
    fun standardMonoStereoExitAppliesPerspectiveProjectionAndStereoCleanup() {
        var restoredViewport: Pair<Int, Int>? = null
        var perspectiveCalls = 0
        var customProjectionCalls = 0
        var stereoCleanupCalls = 0

        val updatedFov = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = false,
            arCoreCustomProjection = DoubleArray(16),
            lastStereoApplied = true,
            lastAppliedFov = 60.0,
            fovDegrees = 65.0,
            viewportWidth = 1920,
            viewportHeight = 1080,
            restoreViewport = { w, h -> restoredViewport = w to h },
            applyPerspectiveProjection = { perspectiveCalls++ },
            applyArCoreCustomProjection = { customProjectionCalls++ },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(65.0, updatedFov, 1e-6)
        assertEquals(1920 to 1080, restoredViewport)
        assertEquals(1, perspectiveCalls)
        assertEquals(0, customProjectionCalls)
        assertEquals(1, stereoCleanupCalls)
    }

    @Test
    fun zeroViewportDimensionsSkipViewportRestoreWhileStillCleaningUpStereoState() {
        val customProjection = DoubleArray(16)
        var viewportRestoreCalls = 0
        var customProjectionCalls = 0
        var stereoCleanupCalls = 0

        val updatedFovZeroWidth = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = customProjection,
            lastStereoApplied = true,
            lastAppliedFov = 60.0,
            fovDegrees = 60.0,
            viewportWidth = 0,
            viewportHeight = 1080,
            restoreViewport = { _, _ -> viewportRestoreCalls++ },
            applyPerspectiveProjection = {},
            applyArCoreCustomProjection = { customProjectionCalls++ },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, updatedFovZeroWidth, 1e-6)
        assertEquals(0, viewportRestoreCalls)
        assertEquals(1, customProjectionCalls)
        assertEquals(1, stereoCleanupCalls)

        val updatedFovZeroHeight = restoreMonoViewportAndProjectionIfNeeded(
            arCoreSessionActive = true,
            arCoreCustomProjection = customProjection,
            lastStereoApplied = false,
            lastAppliedFov = -1.0,
            fovDegrees = 60.0,
            viewportWidth = 1920,
            viewportHeight = 0,
            restoreViewport = { _, _ -> viewportRestoreCalls++ },
            applyPerspectiveProjection = {},
            applyArCoreCustomProjection = { customProjectionCalls++ },
            cleanupStereoState = { stereoCleanupCalls++ },
        )

        assertEquals(60.0, updatedFovZeroHeight, 1e-6)
        assertEquals(0, viewportRestoreCalls)
        assertEquals(2, customProjectionCalls)
        assertEquals(1, stereoCleanupCalls)
    }
}
