package app.linkpoint.viewer

import android.os.Build
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.VulkanAutoFallbackLatchCategory

/**
 * Recover from a leftover render-attempt crash marker persisted in [prefs].
 *
 * - When the interrupted attempt used Vulkan (either Auto-Vulkan or explicit Vulkan),
 *   records a [VulkanAutoFallbackLatchCategory.NATIVE_CRASH] latch, keeps Filament active,
 *   steps explicit [FilamentGraphicsApi.VULKAN] down to [FilamentGraphicsApi.AUTO] so the
 *   latch applies, clears the marker, and returns `null` (no legacy GLES revert).
 * - When the interrupted attempt used Filament OpenGL ES or a legacy 2-part marker with
 *   unknown resolved API, reverts [Prefs.renderEngineBackendKey] to
 *   [RenderEngineBackend.OPENGL_ES], persists [Prefs.renderCrashRecoveryNotice], clears
 *   the marker, and returns the interrupted [FilamentGraphicsApi].
 */
internal fun recoverInterruptedRenderAttemptImpl(
    prefs: Prefs,
    currentFingerprint: String = Build.FINGERPRINT.orEmpty(),
    currentAppVersion: String = RenderBackendProbe.currentAppVersionToken(),
): FilamentGraphicsApi? {
    val attempt = RenderBackendProbe.interruptedRenderAttempt(
        marker = prefs.renderAttemptMarker,
        persistedBackend = RenderEngineBackend.byKey(prefs.renderEngineBackendKey),
    )
    val revertedApi = when {
        attempt == null -> null

        attempt.usedVulkan -> {
            RenderBackendProbe.recordVulkanAutoFallback(
                prefs = prefs,
                currentFingerprint = currentFingerprint,
                currentAppVersion = currentAppVersion,
                category = VulkanAutoFallbackLatchCategory.NATIVE_CRASH,
                detail = RenderBackendProbe.VULKAN_RUNTIME_CRASH_FALLBACK_DETAIL,
            )
            prefs.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
            if (attempt.apiPreference == FilamentGraphicsApi.VULKAN ||
                FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey) == FilamentGraphicsApi.VULKAN
            ) {
                prefs.filamentGraphicsApiKey = FilamentGraphicsApi.AUTO.key
            }
            null
        }

        else -> {
            prefs.renderEngineBackendKey = RenderEngineBackend.OPENGL_ES.key
            prefs.renderCrashRecoveryNotice = RenderBackendProbe.encodeCrashRecoveryNotice(attempt.apiPreference)
            attempt.apiPreference
        }
    }
    if (prefs.renderAttemptMarker.isNotEmpty()) {
        prefs.renderAttemptMarker = ""
    }
    return revertedApi
}
