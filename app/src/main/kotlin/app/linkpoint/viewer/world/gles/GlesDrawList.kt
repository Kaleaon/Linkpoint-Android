package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.Vec3

/** One dynamic point/spot light packed for OpenGL ES shader uniforms. */
data class GlesLightUniform(
    val x: Float,
    val y: Float,
    val z: Float,
    val radius: Float,
    val r: Float,
    val g: Float,
    val b: Float,
    val intensity: Float,
)

/**
 * One surface face scheduled for rendering in the OpenGL ES opaque or alpha pass.
 *
 * Generic over [T] (the GPU mesh buffer handle) so [GlesDrawListPlanner] stays 100% pure-Kotlin
 * and unit-testable on the JVM without requiring a live EGL/GL context.
 */
data class GlesDrawItem<T>(
    val localId: Long,
    val mesh: T,
    val modelMatrix: FloatArray,
    val textureGlId: Int,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val colorA: Float,
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val cosRot: Float = 1f,
    val sinRot: Float = 0f,
    val alphaCutoff: Float = 0f,
    val glow: Float = 0f,
    val fullbright: Boolean = false,
    val isTransparent: Boolean = false,
    val isRigged: Boolean = false,
    val boneMatrices: FloatArray? = null,
    val boneCount: Int = 0,
    val distSq: Float = 0f,
)

/** Partitioned and sorted draw queues for one frame, following Lumiya's opaque -> alpha passes. */
data class GlesDrawListBuckets<T>(
    val opaque: List<GlesDrawItem<T>>,
    val transparent: List<GlesDrawItem<T>>,
)

/**
 * Pure-Kotlin draw-list planner modeled on Lumiya's `DrawList` pipeline:
 * - Opaque faces are sorted front-to-back (early-Z efficiency) with secondary grouping by
 *   shader path (`isRigged`, `fullbright`) and bound texture ID to minimize GL state churn.
 * - Transparent faces are sorted strictly back-to-front (`distSq` descending) for accurate alpha blending.
 * - Up to [GlesShaderCatalog.MAX_POINT_LIGHTS] nearest active lights are selected per frame.
 */
object GlesDrawListPlanner {
    fun <T> planDrawLists(items: List<GlesDrawItem<T>>): GlesDrawListBuckets<T> {
        if (items.isEmpty()) return GlesDrawListBuckets(emptyList(), emptyList())
        val opaque = ArrayList<GlesDrawItem<T>>(items.size)
        val transparent = ArrayList<GlesDrawItem<T>>(items.size / 4)
        for (item in items) {
            if (item.isTransparent) {
                transparent += item
            } else {
                opaque += item
            }
        }
        opaque.sortWith(
            compareBy<GlesDrawItem<T>> { it.isRigged }
                .thenBy { it.fullbright }
                .thenBy { it.distSq }
                .thenBy { it.textureGlId },
        )
        transparent.sortByDescending { it.distSq }
        return GlesDrawListBuckets(opaque = opaque, transparent = transparent)
    }

    fun selectNearestLights(
        candidates: List<GlesLightUniform>,
        eyePos: Vec3,
        maxLights: Int = GlesShaderCatalog.MAX_POINT_LIGHTS,
    ): List<GlesLightUniform> {
        if (candidates.isEmpty() || maxLights <= 0) return emptyList()
        return candidates
            .asSequence()
            .filter { it.radius > 0.05f && it.intensity > 0.01f }
            .sortedBy { light ->
                val dx = light.x - eyePos.x
                val dy = light.y - eyePos.y
                val dz = light.z - eyePos.z
                val distSq = dx * dx + dy * dy + dz * dz
                // Prefer lights closer to the camera and larger in radius.
                distSq / (light.radius * light.radius).coerceAtLeast(1f)
            }
            .take(maxLights)
            .toList()
    }
}
