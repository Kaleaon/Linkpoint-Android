package app.linkpoint.viewer.world

import app.linkpoint.core.env.AvatarLoadingSilhouetteMode
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarRevealClockRegressionTest {
    private fun SharedAvatarRevealCoordinator.frame(nowMs: Long, pending: Boolean) = updateAvatar(
        avatarLocalId = 73L,
        nowMs = nowMs,
        worldPosZ = 25f,
        avatarScaleZ = 2f,
        hasPendingBodyTextures = pending,
        hasPendingRiggedAttachments = pending,
        isJellyDolled = false,
        mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
        batterySaverEnabled = false,
        governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    )

    @Test
    fun backwardsTimestampDoesNotExtendStalledAvatarLoadingTimeout() {
        val reveal = SharedAvatarRevealCoordinator(revealDurationMs = 600L, loadTimeoutMs = 5_000L)
        assertEquals(AvatarLoadPhase.LOADING, reveal.frame(10_000L, pending = true).phase)
        assertEquals(AvatarLoadPhase.LOADING, reveal.frame(12_000L, pending = true).phase)
        val rebased = reveal.frame(1_000L, pending = true)
        assertEquals(AvatarLoadPhase.LOADING, rebased.phase)
        assertTrue(rebased.gateAttachments)

        val timedOut = reveal.frame(4_000L, pending = true)
        assertEquals(AvatarLoadPhase.REVEALING, timedOut.phase)
        assertEquals(0f, timedOut.revealProgress, 0.0001f)
        assertFalse(timedOut.gateAttachments)
        assertEquals(AvatarLoadPhase.READY, reveal.frame(4_600L, pending = true).phase)
    }

    @Test
    fun backwardsTimestampCannotRewindOrStallRevealSweep() {
        val reveal = SharedAvatarRevealCoordinator(revealDurationMs = 600L, loadTimeoutMs = 5_000L)
        reveal.frame(10_000L, pending = true)
        assertEquals(AvatarLoadPhase.REVEALING, reveal.frame(10_100L, pending = false).phase)
        val half = reveal.frame(10_400L, pending = false)
        assertEquals(0.5f, half.revealProgress, 0.0001f)
        val rebased = reveal.frame(1_000L, pending = false)
        assertEquals(AvatarLoadPhase.REVEALING, rebased.phase)
        assertEquals(half.revealProgress, rebased.revealProgress, 0.0001f)
        assertEquals(half.revealWorldZ, rebased.revealWorldZ, 0.0001f)
        val ready = reveal.frame(1_300L, pending = false)
        assertEquals(AvatarLoadPhase.READY, ready.phase)
        assertFalse(ready.showSilhouette)
        assertFalse(reveal.hasActiveRevealAnimation())
    }
}
