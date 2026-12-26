package app.linkpoint.viewer.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastMediaRequestFenceTest {
    @Test
    fun pausedPendingValidationCannotRestartButCurrentPlaybackListenerRemainsValid() {
        val fence = CastMediaRequestFence()
        val active = fence.begin()
        fence.bindPlayback(active)
        val pending = fence.begin()
        fence.supersedePending()
        assertFalse(fence.isCurrent(pending))
        assertTrue(fence.acceptsPlayback(active))
    }

    @Test
    fun stopOrRouteReplacementInvalidatesPendingValidationAndLatePlaybackEvents() {
        val fence = CastMediaRequestFence()
        val active = fence.begin()
        fence.bindPlayback(active)
        val pending = fence.begin()
        fence.clearPlayback()
        assertFalse(fence.isCurrent(pending))
        assertFalse(fence.acceptsPlayback(active))
        val fresh = fence.begin()
        fence.bindPlayback(fresh)
        assertTrue(fence.isCurrent(fresh))
        assertTrue(fence.acceptsPlayback(fresh))
        assertFalse(fence.acceptsPlayback(active))
    }

    @Test
    fun newerRequestSupersedesOldValidationWithoutInvalidatingActivePlaybackUntilBound() {
        val fence = CastMediaRequestFence()
        val active = fence.begin()
        fence.bindPlayback(active)
        val old = fence.begin()
        val newer = fence.begin()
        assertFalse(fence.isCurrent(old))
        assertTrue(fence.acceptsPlayback(active))
        fence.unbindPlayback()
        assertFalse(fence.acceptsPlayback(active))
        assertFalse(fence.acceptsPlayback(newer))
        fence.bindPlayback(newer)
        assertTrue(fence.acceptsPlayback(newer))
        assertFalse(fence.acceptsPlayback(active))
    }
}
