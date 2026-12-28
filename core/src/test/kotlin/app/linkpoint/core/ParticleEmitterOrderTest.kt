package app.linkpoint.core

import app.linkpoint.core.scene.ParticleEmitter
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSpriteBuffer
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ParticleEmitterOrderTest {
    private fun testParams(
        dataFlags: Long = 0L,
        burstRate: Float = 0.25f,
        partMaxAge: Float = 0.6f,
        accelZ: Float = 10f,
    ): ParticleParams = ParticleParams(
        partFlags = 0L,
        pattern = ParticleParams.PATTERN_DROP,
        maxAge = 0f,
        startAge = 0f,
        innerAngle = 0f,
        outerAngle = 0f,
        burstRate = burstRate,
        burstRadius = 0f,
        burstSpeedMin = 0f,
        burstSpeedMax = 0f,
        burstPartCount = 1,
        angularVelocity = Vec3.ZERO,
        partAcceleration = Vec3(0f, 0f, accelZ),
        textureId = UUID(0L, 0L),
        targetId = UUID(0L, 0L),
        dataFlags = dataFlags,
        partMaxAge = partMaxAge,
        startColor = floatArrayOf(1f, 1f, 1f, 1f),
        endColor = floatArrayOf(1f, 1f, 1f, 1f),
        startScaleX = 1f,
        startScaleY = 1f,
        endScaleX = 1f,
        endScaleY = 1f,
    )

    @Test
    fun nonRibbonEmitterSwapRemovesExpiredSlotsAndPacksAllLiveSprites() {
        val emitter = ParticleEmitter(
            testParams(dataFlags = 0L, burstRate = 0.25f, partMaxAge = 0.9f, accelZ = 10f),
            seed = 42L,
        )

        // Step three times so 3 particles are alive (ages 0.75, 0.50, 0.25 < 0.9) strictly ordered along +Z.
        repeat(3) { emitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY) }

        val beforeExpiry = ParticleSpriteBuffer(8)
        val countBefore = emitter.packSprites(beforeExpiry)
        assertEquals(3, countBefore)
        val oldestZ = beforeExpiry.z(0)
        val secondZ = beforeExpiry.z(1)
        val newestZ = beforeExpiry.z(2)
        assertTrue("Oldest particle should be highest along +Z", oldestZ > secondZ && secondZ > newestZ)

        // Step past partMaxAge for slot 0: emits a new particle at the tail, then swap-remove replaces
        // expired slot 0 with the newest particle, scrambling slot order relative to Z position.
        emitter.step(0.25f, Vec3.ZERO, Quat.IDENTITY)
        val afterExpiry = ParticleSpriteBuffer(8)
        val liveCount = emitter.packSprites(afterExpiry)
        assertTrue("Expected at least 2 live particles after expiry, got $liveCount", liveCount >= 2)
        assertTrue(
            "Swap-remove places the newer (lower-Z) particle into slot 0 before the older (higher-Z) particle",
            afterExpiry.z(0) < afterExpiry.z(1),
        )
        for (i in 0 until liveCount) {
            assertFalse("Non-ribbon sprite must not set FLAG_RIBBON", ParticleSpriteBuffer.isRibbonFlag(afterExpiry.flags(i)))
        }
    }

    @Test
    fun ribbonEmitterPreservesContiguousChainOrderAcrossExpiration() {
        val emitter = ParticleEmitter(
            testParams(dataFlags = 0x400L, burstRate = 0.2f, partMaxAge = 0.75f, accelZ = 4f),
            seed = 7L,
        )

        // Emit 4 ribbon nodes and then expire the oldest node.
        repeat(4) { emitter.step(0.2f, Vec3.ZERO, Quat.IDENTITY) }
        emitter.step(0.2f, Vec3.ZERO, Quat.IDENTITY)

        val buf = ParticleSpriteBuffer(8)
        val count = emitter.packSprites(buf)
        assertTrue("Expected at least 3 live ribbon nodes, got $count", count >= 3)

        assertTrue(ParticleSpriteBuffer.isRibbonFlag(buf.flags(0)))
        assertTrue(ParticleSpriteBuffer.isRibbonStartFlag(buf.flags(0)))
        for (i in 1 until count) {
            assertTrue("Node $i must remain flagged as ribbon", ParticleSpriteBuffer.isRibbonFlag(buf.flags(i)))
            assertFalse("Interior/tail node $i must not restart ribbon chain", ParticleSpriteBuffer.isRibbonStartFlag(buf.flags(i)))
            assertTrue(
                "Ribbon compaction must keep nodes ordered monotonically along +Z (node ${i - 1}=${buf.z(i - 1)}, node $i=${buf.z(i)})",
                buf.z(i - 1) > buf.z(i),
            )
        }
    }

    @Test
    fun packAndUnpackBlendModeRoundTripsOrderDependentAndCommutativePresets() {
        val modes = listOf(
            ParticleParams.BF_SOURCE_ALPHA to ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA,
            ParticleParams.BF_DEST_COLOR to ParticleParams.BF_ZERO,
            ParticleParams.BF_SOURCE_ALPHA to ParticleParams.BF_ONE,
            ParticleParams.BF_ONE to ParticleParams.BF_ONE,
            ParticleParams.BF_ONE to ParticleParams.BF_ONE_MINUS_SOURCE_COLOR,
        )
        for ((src, dst) in modes) {
            val packed = ParticleParams.packBlendMode(src, dst)
            assertEquals(src, ParticleParams.unpackBlendFuncSource(packed))
            assertEquals(dst, ParticleParams.unpackBlendFuncDest(packed))
        }
    }
}
