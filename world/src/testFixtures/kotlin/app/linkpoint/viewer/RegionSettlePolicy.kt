package app.linkpoint.viewer

/**
 * Pure-Kotlin settle timeout and stall-detection policy shared by
 * `MultiTeleportPssSoakInstrumentationTest` and JVM unit tests.
 *
 * Physical devices keep the strict [DEFAULT_TIMEOUT_MS] (30,000 ms) settle deadline.
 * Software emulators throttle texture decoding to `maxConcurrent = 1` under SwiftShader to
 * protect ART heap, so their settle deadline scales with the expected region texture count
 * up to [SOFTWARE_EMULATOR_MAX_TIMEOUT_MS] (90,000 ms) while [ProgressTracker] aborts early
 * if texture and mesh request counts stop advancing for [DEFAULT_STALL_TIMEOUT_MS] (20,000 ms)
 * after fixture framing.
 */
object RegionSettlePolicy {
    const val DEFAULT_TIMEOUT_MS: Long = 30_000L
    const val SOFTWARE_EMULATOR_MAX_TIMEOUT_MS: Long = 90_000L
    const val SOFTWARE_EMULATOR_MS_PER_TEXTURE: Long = 2_000L
    const val DEFAULT_STALL_TIMEOUT_MS: Long = 20_000L

    data class Config(
        val effectiveTimeoutMs: Long,
        val stallTimeoutMs: Long,
        val isSoftwareEmulator: Boolean,
        val expectedTextureCount: Int,
    )

    enum class Status {
        CONTINUE,
        TIMED_OUT,
        STALLED,
    }

    data class Evaluation(
        val status: Status,
        val elapsedMs: Long,
        val idleMs: Long,
    ) {
        val shouldAbort: Boolean
            get() = status != Status.CONTINUE
    }

    fun resolve(
        isSoftwareEmulator: Boolean,
        expectedTextureCount: Int,
        baseTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
        stallTimeoutMs: Long = DEFAULT_STALL_TIMEOUT_MS,
    ): Config {
        val clampedBase = baseTimeoutMs.coerceAtLeast(1L)
        val clampedStall = stallTimeoutMs.coerceAtLeast(1L)
        val clampedTextures = expectedTextureCount.coerceAtLeast(0)
        val effectiveTimeoutMs = if (isSoftwareEmulator) {
            val scaled = clampedBase + clampedTextures.toLong() * SOFTWARE_EMULATOR_MS_PER_TEXTURE
            scaled.coerceAtMost(SOFTWARE_EMULATOR_MAX_TIMEOUT_MS).coerceAtLeast(clampedBase)
        } else {
            clampedBase
        }
        return Config(
            effectiveTimeoutMs = effectiveTimeoutMs,
            stallTimeoutMs = clampedStall,
            isSoftwareEmulator = isSoftwareEmulator,
            expectedTextureCount = clampedTextures,
        )
    }

    class ProgressTracker(
        val config: Config,
        startTimeMs: Long,
        private val trackAssetProgress: Boolean,
    ) {
        private val startMs: Long = startTimeMs
        private var framingStartedMs: Long? = null
        private var lastProgressMs: Long? = null
        private var lastTextureRequestCount: Int = -1
        private var lastMeshRequestCount: Int = -1

        fun evaluate(
            nowMs: Long,
            fixtureFramed: Boolean,
            textureRequestCount: Int,
            meshRequestCount: Int,
        ): Evaluation {
            val elapsedMs = (nowMs - startMs).coerceAtLeast(0L)
            if (elapsedMs >= config.effectiveTimeoutMs) {
                return Evaluation(
                    status = Status.TIMED_OUT,
                    elapsedMs = elapsedMs,
                    idleMs = computeIdleMs(nowMs, fixtureFramed),
                )
            }
            if (!trackAssetProgress || !fixtureFramed) {
                return Evaluation(
                    status = Status.CONTINUE,
                    elapsedMs = elapsedMs,
                    idleMs = 0L,
                )
            }
            if (framingStartedMs == null) {
                framingStartedMs = nowMs
                lastProgressMs = nowMs
                lastTextureRequestCount = textureRequestCount
                lastMeshRequestCount = meshRequestCount
                return Evaluation(
                    status = Status.CONTINUE,
                    elapsedMs = elapsedMs,
                    idleMs = 0L,
                )
            }
            if (textureRequestCount > lastTextureRequestCount || meshRequestCount > lastMeshRequestCount) {
                lastTextureRequestCount = maxOf(lastTextureRequestCount, textureRequestCount)
                lastMeshRequestCount = maxOf(lastMeshRequestCount, meshRequestCount)
                lastProgressMs = nowMs
                return Evaluation(
                    status = Status.CONTINUE,
                    elapsedMs = elapsedMs,
                    idleMs = 0L,
                )
            }
            val idleMs = (nowMs - (lastProgressMs ?: nowMs)).coerceAtLeast(0L)
            val status = if (idleMs >= config.stallTimeoutMs) {
                Status.STALLED
            } else {
                Status.CONTINUE
            }
            return Evaluation(
                status = status,
                elapsedMs = elapsedMs,
                idleMs = idleMs,
            )
        }

        private fun computeIdleMs(nowMs: Long, fixtureFramed: Boolean): Long {
            if (!trackAssetProgress || !fixtureFramed) return 0L
            val last = lastProgressMs ?: return 0L
            return (nowMs - last).coerceAtLeast(0L)
        }
    }
}
