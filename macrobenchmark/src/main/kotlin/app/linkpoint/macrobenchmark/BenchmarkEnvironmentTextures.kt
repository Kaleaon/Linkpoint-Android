package app.linkpoint.macrobenchmark

import app.linkpoint.core.env.Env
import app.linkpoint.core.image.J2kEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Synthetic, public-code-only companions for the six default environment texture IDs
 * that the benchmark sky/water maps inherit. Never fetched from a real grid.
 * They are not region workload textures or evidence of region readiness.
 */
internal object BenchmarkEnvironmentTextures {
    const val DIMENSION = 128

    private enum class Kind {
        CLOUD,
        BLOOM,
        MOON,
        RAINBOW,
        HALO,
        WATER_NORMAL,
    }

    private val kindById = mapOf(
        Env.DEFAULT_CLOUD_NOISE to Kind.CLOUD,
        Env.DEFAULT_BLOOM to Kind.BLOOM,
        Env.DEFAULT_MOON to Kind.MOON,
        Env.DEFAULT_RAINBOW to Kind.RAINBOW,
        Env.DEFAULT_HALO to Kind.HALO,
        Env.DEFAULT_WATER_NORMAL to Kind.WATER_NORMAL,
    )
    private val cache = ConcurrentHashMap<UUID, ByteArray>()

    fun payloadFor(id: UUID): ByteArray? {
        val kind = kindById[id] ?: return null
        return cache.computeIfAbsent(id) { encode(kind) }
    }

    private fun encode(kind: Kind): ByteArray {
        val pixels = ByteArray(DIMENSION * DIMENSION * 4)
        for (y in 0 until DIMENSION) {
            for (x in 0 until DIMENSION) {
                val u = (x + 0.5) / DIMENSION
                val v = (y + 0.5) / DIMENSION
                val radius = sqrt((2 * u - 1) * (2 * u - 1) + (2 * v - 1) * (2 * v - 1))
                val phaseX = 2 * PI * u
                val phaseY = 2 * PI * v
                val wave = 0.5 + 0.22 * sin(3 * phaseX + 2 * phaseY) + 0.14 * cos(5 * phaseY - phaseX)
                val channels = when (kind) {
                    Kind.CLOUD -> doubleArrayOf(wave, wave, wave, 1.0)

                    Kind.BLOOM -> {
                        val glow = (1.0 - radius).coerceIn(0.0, 1.0)
                        doubleArrayOf(glow, glow, glow, glow)
                    }

                    Kind.MOON -> {
                        val edge = ((0.92 - radius) * 30).coerceIn(0.0, 1.0)
                        val shade = 0.64 + 0.30 * wave
                        doubleArrayOf(shade, shade, shade, edge)
                    }

                    Kind.RAINBOW -> {
                        // Spectral lookup ramps, not a random opaque prim texture.
                        val r = (1.0 - kotlin.math.abs(u - 0.82) * 3).coerceIn(0.0, 1.0)
                        val g = (1.0 - kotlin.math.abs(u - 0.50) * 3).coerceIn(0.0, 1.0)
                        val b = (1.0 - kotlin.math.abs(u - 0.18) * 3).coerceIn(0.0, 1.0)
                        doubleArrayOf(r, g, b, 1.0)
                    }

                    Kind.HALO -> {
                        val ring = (1.0 - kotlin.math.abs(radius - 0.62) * 5).coerceIn(0.0, 1.0)
                        doubleArrayOf(ring, ring, ring, ring)
                    }

                    Kind.WATER_NORMAL -> {
                        val nx = 0.24 * sin(3 * phaseX + 2 * phaseY)
                        val ny = 0.24 * cos(2 * phaseX - 3 * phaseY)
                        val nz = sqrt(1.0 - nx * nx - ny * ny)
                        doubleArrayOf(nx * 0.5 + 0.5, ny * 0.5 + 0.5, nz * 0.5 + 0.5, 1.0)
                    }
                }
                val offset = (y * DIMENSION + x) * 4
                for (channel in channels.indices) {
                    pixels[offset + channel] = (channels[channel].coerceIn(0.0, 1.0) * 255).roundToInt().toByte()
                }
            }
        }
        return J2kEncoder.encodeCodestream(pixels = pixels, width = DIMENSION, height = DIMENSION, components = 4)
    }
}
