package app.linkpoint.core.scene

/**
 * Classification and color coding for transient 3D object update debug blips,
 * matching the official Second Life viewer (`llviewerobject.cpp`, `llviewermessage.cpp`,
 * `llgltfmateriallist.cpp`, and `pipeline.cpp`).
 */
enum class ObjectUpdateBlipKind(
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float = 0.95f,
) {
    /** `ImprovedTerseObjectUpdate` motion/property updates (blue). */
    TERSE(r = 0.23f, g = 0.51f, b = 0.96f, a = 0.95f),

    /** `ObjectUpdate`, `ObjectUpdateCompressed`, and `ObjectUpdateCached` full updates (red). */
    FULL(r = 0.94f, g = 0.27f, b = 0.27f, a = 0.95f),

    /** `KillObject` deletions captured at the object's last known world position (green). */
    KILL(r = 0.13f, g = 0.77f, b = 0.37f, a = 0.95f),

    /** `0x4175` glTF PBR material override payloads (cyan). */
    MATERIAL_OVERRIDE(r = 0.02f, g = 0.71f, b = 0.83f, a = 0.95f),
}

/**
 * Single transient 3D debug blip emitted when an object update arrives while
 * [SceneStore.captureObjectUpdateBlips] is enabled.
 */
data class ObjectUpdateBlip(
    val x: Float,
    val y: Float,
    val z: Float,
    val kind: ObjectUpdateBlipKind,
    val createdNanos: Long,
) {
    /** Elapsed age in seconds at [nowNanos], clamped to `[0f, LIFETIME_SECONDS]`. */
    fun ageSeconds(nowNanos: Long): Float {
        val elapsedNanos = (nowNanos - createdNanos).coerceAtLeast(0L)
        return (elapsedNanos * 1e-9f).coerceAtMost(LIFETIME_SECONDS)
    }

    /** World-space Z coordinate rising at [RISE_SPEED_METERS_PER_SECOND] over [LIFETIME_SECONDS]. */
    fun resolveWorldZ(nowNanos: Long): Float = z + ageSeconds(nowNanos) * RISE_SPEED_METERS_PER_SECOND

    /** Alpha opacity fading smoothly out during the final 25% of the blip's lifetime. */
    fun resolveAlpha(nowNanos: Long): Float {
        val age = ageSeconds(nowNanos)
        if (age >= LIFETIME_SECONDS) return 0f
        val fadeStart = LIFETIME_SECONDS * 0.75f
        val fade = if (age <= fadeStart) {
            1f
        } else {
            1f - ((age - fadeStart) / (LIFETIME_SECONDS - fadeStart))
        }
        return (kind.a * fade).coerceIn(0f, 1f)
    }

    companion object {
        /** Official Second Life viewer blip lifetime (`pipeline.cpp`: 2.0 s). */
        const val LIFETIME_SECONDS: Float = 2.0f

        /** Official Second Life viewer blip lifetime in nanoseconds. */
        const val LIFETIME_NANOS: Long = 2_000_000_000L

        /** Official Second Life viewer upward rise speed (`pipeline.cpp`: 2.0 m/s). */
        const val RISE_SPEED_METERS_PER_SECOND: Float = 2.0f

        /** Hard cap on simultaneously active blips to bound burst storms. */
        const val MAX_ACTIVE_BLIPS: Int = 512
    }
}

/**
 * Bounded, thread-safe ring buffer of [ObjectUpdateBlip] entries.
 *
 * When full, [record] overwrites the oldest entry so incoming packet burst storms never
 * grow memory unboundedly or stall frame pacing.
 */
internal class ObjectUpdateBlipBuffer(
    val capacity: Int = ObjectUpdateBlip.MAX_ACTIVE_BLIPS,
) {
    init {
        require(capacity > 0) { "capacity must be > 0, got $capacity" }
    }

    private val lock = Any()
    private val entries = arrayOfNulls<ObjectUpdateBlip>(capacity)
    private var head: Int = 0
    private var count: Int = 0

    fun record(
        x: Float,
        y: Float,
        z: Float,
        kind: ObjectUpdateBlipKind,
        nowNanos: Long,
    ) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        val blip = ObjectUpdateBlip(x = x, y = y, z = z, kind = kind, createdNanos = nowNanos)
        synchronized(lock) {
            val writeIdx = (head + count) % capacity
            entries[writeIdx] = blip
            if (count == capacity) {
                head = (head + 1) % capacity
            } else {
                count++
            }
        }
    }

    /**
     * Prunes expired entries (age >= [ObjectUpdateBlip.LIFETIME_NANOS]) and appends all
     * remaining active blips in oldest-to-newest order into [out] after clearing [out].
     * Returns the number of active blips written into [out].
     */
    fun collectActive(
        nowNanos: Long,
        out: MutableList<ObjectUpdateBlip>,
    ): Int {
        out.clear()
        synchronized(lock) {
            if (count == 0) return 0
            var writeOffset = 0
            for (i in 0 until count) {
                val readIdx = (head + i) % capacity
                val entry = entries[readIdx] ?: continue
                val ageNanos = nowNanos - entry.createdNanos
                if (ageNanos >= ObjectUpdateBlip.LIFETIME_NANOS) {
                    entries[readIdx] = null
                    continue
                }
                val keepIdx = (head + writeOffset) % capacity
                if (keepIdx != readIdx) {
                    entries[keepIdx] = entry
                    entries[readIdx] = null
                }
                out.add(entry)
                writeOffset++
            }
            count = writeOffset
            if (count == 0) head = 0
            return count
        }
    }

    fun clear() {
        synchronized(lock) {
            if (count == 0) return
            for (i in 0 until count) {
                entries[(head + i) % capacity] = null
            }
            head = 0
            count = 0
        }
    }

    fun size(): Int = synchronized(lock) { count }
}
