package app.linkpoint.viewer.world

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool

/**
 * Structured reason explaining why Filament automatically fell back to OpenGL ES.
 * Formatted into localized user-facing text by Compose UI via [stringResource].
 */
sealed interface RenderFallbackReason {
    data class GlesVersionTooLow(val major: Int, val minor: Int) : RenderFallbackReason
    data class FilamentInitFailed(val detail: String) : RenderFallbackReason
}

/**
 * Live status snapshot of Linkpoint's 3D render engine selection, detected OpenGL ES capability,
 * and whether an automatic fallback from Filament to OpenGL ES occurred.
 */
data class RenderBackendStatus(
    val requestedBackend: RenderEngineBackend = RenderEngineBackend.DEFAULT,
    val activeBackend: RenderEngineBackend = RenderEngineBackend.DEFAULT,
    val detectedGlesMajor: Int = 3,
    val detectedGlesMinor: Int = 0,
    val fallbackOccurred: Boolean = false,
    val fallbackReason: RenderFallbackReason? = null,
    val noticeDismissed: Boolean = false,
) {
    /** Human-readable GPU capability badge (e.g., `OpenGL ES 3.2`, `OpenGL ES 2.0`). */
    val detectedGlesLabel: String
        get() = if (detectedGlesMajor > 0) "OpenGL ES $detectedGlesMajor.$detectedGlesMinor" else "Unknown GLES"

    /** True when the in-viewport auto-fallback banner should be visible to the user. */
    val showFallbackBanner: Boolean
        get() = fallbackOccurred && !noticeDismissed
}

/**
 * Pure-Kotlin + Android capability probe and guarded renderer factory.
 *
 * Probes the device's declared OpenGL ES version before constructing Filament (`Engine.create`
 * requires OpenGL ES 3.0+) and wraps Filament initialization in a fail-safe guard so older GPUs,
 * ES 2.0 drivers, or fatal EGL/material initialization errors seamlessly fall back to
 * [GlesWorldRenderer] instead of crashing the 3D viewport.
 */
object RenderBackendProbe {
    private const val TAG = "RenderBackendProbe"
    private const val FILAMENT_MIN_GLES_MAJOR = 3

    /** Decode Android's `ConfigurationInfo.reqGlEsVersion` packed hex value (e.g. `0x00030002` -> 3.2). */
    fun decodeGlEsVersion(reqGlEsVersion: Int): Pair<Int, Int> {
        if (reqGlEsVersion <= 0) return 0 to 0
        val major = (reqGlEsVersion and 0xFFFF0000.toInt()) ushr 16
        val minor = reqGlEsVersion and 0x0000FFFF
        return major to minor
    }

    /** Probe the device's OpenGL ES major/minor version via Android's [ActivityManager] without opening EGL. */
    fun detectDeviceGlEsVersion(context: Context): Pair<Int, Int> = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val cfg = am?.deviceConfigurationInfo
        decodeGlEsVersion(cfg?.reqGlEsVersion ?: 0)
    }.getOrDefault(0 to 0)

    /**
     * Pure-Kotlin pre-flight decision for whether [requested] can proceed directly or must fall
     * back to [RenderEngineBackend.OPENGL_ES] before touching native Filament APIs.
     */
    fun evaluatePreFlight(
        requested: RenderEngineBackend,
        glesMajor: Int,
        glesMinor: Int,
    ): RenderBackendStatus {
        if (requested == RenderEngineBackend.FILAMENT && glesMajor in 1 until FILAMENT_MIN_GLES_MAJOR) {
            return RenderBackendStatus(
                requestedBackend = requested,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = glesMajor,
                detectedGlesMinor = glesMinor,
                fallbackOccurred = true,
                fallbackReason = RenderFallbackReason.GlesVersionTooLow(glesMajor, glesMinor),
                noticeDismissed = false,
            )
        }
        return RenderBackendStatus(
            requestedBackend = requested,
            activeBackend = requested,
            detectedGlesMajor = glesMajor,
            detectedGlesMinor = glesMinor,
            fallbackOccurred = false,
            fallbackReason = null,
            noticeDismissed = false,
        )
    }

    /** Build a fallback status after a runtime Filament initialization failure. */
    fun buildInitFailureFallback(
        requested: RenderEngineBackend,
        glesMajor: Int,
        glesMinor: Int,
        error: Throwable,
    ): RenderBackendStatus {
        val detail = error.message?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
            ?: error::class.java.simpleName
        return RenderBackendStatus(
            requestedBackend = requested,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = glesMajor,
            detectedGlesMinor = glesMinor,
            fallbackOccurred = true,
            fallbackReason = RenderFallbackReason.FilamentInitFailed(detail),
            noticeDismissed = false,
        )
    }

    /**
     * Construct the requested [WorldRenderEngine] with automatic Filament -> OpenGL ES fallback,
     * returning both the active engine instance and the resolved [RenderBackendStatus].
     */
    fun createEngineWithFallback(
        requested: RenderEngineBackend,
        context: Context,
        session: ViewerSession,
        meshes: MeshFetcher,
        textureFetcher: TextureFetcher,
        sculpts: SculptFetcher,
        materialFetcher: MaterialFetcher,
        animFetcher: AnimFetcher?,
        predictivePreloader: PredictiveTexturePreloader,
        sharedResourcePool: SharedRenderResourcePool = SharedRenderResourcePool(),
        legacyMaterialFetcher: LegacyMaterialFetcher? = null,
        preloadedCorePayloads: Map<String, PreparedMaterialPayload>? = null,
        deferOptionalMaterials: Boolean = preloadedCorePayloads != null,
    ): Pair<WorldRenderEngine, RenderBackendStatus> {
        val (major, minor) = detectDeviceGlEsVersion(context)
        val preFlight = evaluatePreFlight(requested, major, minor)
        if (preFlight.activeBackend == RenderEngineBackend.OPENGL_ES) {
            if (preFlight.fallbackOccurred) {
                Log.w(TAG, "Pre-flight Filament fallback: ${preFlight.fallbackReason}")
            }
            val gles = GlesWorldRenderer(
                context = context,
                session = session,
                meshes = meshes,
                textureFetcher = textureFetcher,
                sculpts = sculpts,
                materialFetcher = materialFetcher,
                animFetcher = animFetcher,
                predictivePreloader = predictivePreloader,
                sharedPool = sharedResourcePool,
                legacyMaterialFetcher = legacyMaterialFetcher,
            )
            return gles to preFlight
        }
        return try {
            val filament = WorldRenderer(
                context = context,
                session = session,
                meshes = meshes,
                textureFetcher = textureFetcher,
                sculpts = sculpts,
                materialFetcher = materialFetcher,
                animFetcher = animFetcher,
                predictivePreloader = predictivePreloader,
                sharedPool = sharedResourcePool,
                legacyMaterialFetcher = legacyMaterialFetcher,
                preloadedCorePayloads = preloadedCorePayloads,
                deferOptionalMaterials = deferOptionalMaterials,
            )
            filament to preFlight
        } catch (t: Throwable) {
            Log.e(TAG, "Filament initialization failed; falling back to OpenGL ES", t)
            val fallbackStatus = buildInitFailureFallback(requested, major, minor, t)
            val gles = GlesWorldRenderer(
                context = context,
                session = session,
                meshes = meshes,
                textureFetcher = textureFetcher,
                sculpts = sculpts,
                materialFetcher = materialFetcher,
                animFetcher = animFetcher,
                predictivePreloader = predictivePreloader,
                sharedPool = sharedResourcePool,
                legacyMaterialFetcher = legacyMaterialFetcher,
            )
            gles to fallbackStatus
        }
    }
}
