package app.linkpoint.viewer.ui

import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend

/** User-visible backend-capability copy; English defaults keep the pure resolver testable. */
data class RenderBackendLabels(
    val sunMoonSummaryEs2: String = "Requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)",
    val sunMoonSummaryGles: String = "Single-map PCF directional Sun/Moon shadows on OpenGL ES 3.0",
    val sunMoonSummaryFilament: String = "4-cascade PCF directional Sun/Moon shadow maps",
    val projectorsSummaryEs2: String = "Requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)",
    val projectorsSummaryGles: String = "Single-map PCF directional + spot projector shadows on OpenGL ES 3.0",
    val projectorsSummaryFilament: String = "Directional CSM + contact shadows + spot projectors",
    val statusLine: String = "Detected GPU: %1\$s \u00b7 Active: %2\$s \u00b7 %3\$s",
    val statusSuffixEs2: String = "OpenGL ES 2.0 fallback (shadows off)",
    val statusSuffixGles: String = "glTF 2.0 PBR active",
    val dynamicResolutionUnsupported: String =
        "Dynamic resolution scaling requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)",
    val dynamicSkyIblUnsupported: String =
        "Dynamic sky image-based lighting (IBL) requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)",
    val phototoolsNoticeEs2: String =
        "OpenGL ES 2.0 active \u00b7 Dynamic resolution, spot projectors, Sky IBL, and post-FX require ES 3.0+; anti-aliasing requires Filament PBR",
    val phototoolsNoticeGles: String =
        "OpenGL ES active \u00b7 Anti-aliasing requires Filament PBR",
    val filamentOnlyBadge: String = "Filament only",
    val gpuSkinningSummaryFilament: String =
        "Rigged avatars & Animesh skin on GPU via Filament's core prim materials",
    val gpuSkinningSummaryGles: String =
        "Rigged avatars & Animesh skin on GPU via OpenGL ES 3.0+ bone palette",
    val gpuSkinningUnsupportedEs2: String =
        "Hardware bone skinning requires OpenGL ES 3.0+ (using CPU fallback on OpenGL ES 2.0)",
    val gpuSkinningUnsupportedDriver: String =
        "Unavailable on this GPU driver or software renderer (using CPU vertex skinning fallback)",
    val cpuFallbackBadge: String = "CPU fallback",
)

/**
 * Pure-Kotlin render-backend capability gating for Filament PBR, OpenGL ES 3.0+, and OpenGL ES 2.0.
 * Shared by [GraphicsSettingsPanel] and [PhototoolsDrawer] so unsupported OpenGL ES controls render
 * disabled with explanatory badges instead of accepting silent no-op input.
 */
data class RenderBackendCapabilities(
    val isGlesActive: Boolean,
    val isGles2Only: Boolean,
    val sunMoonEnabled: Boolean,
    val projectorsEnabled: Boolean,
    val sunMoonSummary: String,
    val projectorsSummary: String,
    val sunMoonBadge: String?,
    val projectorsBadge: String?,
    val statusLine: String?,
    val dynamicResolutionEnabled: Boolean,
    val dynamicResolutionBadge: String?,
    val dynamicResolutionUnsupportedSummary: String?,
    val dynamicSkyIblEnabled: Boolean,
    val dynamicSkyIblBadge: String?,
    val dynamicSkyIblUnsupportedSummary: String?,
    val auroraWeatherEnabled: Boolean,
    val auroraWeatherBadge: String?,
    val cinematicLookEnabled: Boolean,
    val cinematicLookBadge: String?,
    val phototoolsGlesNotice: String?,
    val gpuSkinningEnabled: Boolean = true,
    val gpuSkinningBadge: String? = null,
    val gpuSkinningActiveSummary: String = RenderBackendLabels().gpuSkinningSummaryFilament,
    val gpuSkinningUnsupportedSummary: String? = null,
) {
    fun effectiveSelectedDetail(rawDetail: Int): Int = when {
        !sunMoonEnabled -> 0
        !projectorsEnabled && rawDetail >= 2 -> 1
        else -> rawDetail.coerceIn(0, 2)
    }
}

fun resolveRenderBackendCapabilities(
    status: RenderBackendStatus,
    labels: RenderBackendLabels = RenderBackendLabels(),
): RenderBackendCapabilities {
    val isGles = status.activeBackend == RenderEngineBackend.OPENGL_ES
    val isEs2Only = isGles && status.detectedGlesMajor in 1..2
    val sunMoonEnabled = !isEs2Only
    val projectorsEnabled = !isEs2Only
    val sunMoonSummary = when {
        isEs2Only -> labels.sunMoonSummaryEs2
        isGles -> labels.sunMoonSummaryGles
        else -> labels.sunMoonSummaryFilament
    }
    val projectorsSummary = when {
        isEs2Only -> labels.projectorsSummaryEs2
        isGles -> labels.projectorsSummaryGles
        else -> labels.projectorsSummaryFilament
    }
    val statusLine = if (isGles) {
        val capabilitySuffix = if (isEs2Only) labels.statusSuffixEs2 else labels.statusSuffixGles
        labels.statusLine.format(status.detectedGlesLabel, status.activeBackend.shortLabel, capabilitySuffix)
    } else {
        null
    }
    val gpuSkinningEnabled = !isEs2Only && status.gpuSkinningSupported
    val gpuSkinningBadge = when {
        isEs2Only -> "ES 3.0+"
        !status.gpuSkinningSupported -> labels.cpuFallbackBadge
        else -> null
    }
    val gpuSkinningActiveSummary = if (isGles) {
        labels.gpuSkinningSummaryGles
    } else {
        labels.gpuSkinningSummaryFilament
    }
    val gpuSkinningUnsupportedSummary = when {
        isEs2Only -> labels.gpuSkinningUnsupportedEs2
        !status.gpuSkinningSupported -> labels.gpuSkinningUnsupportedDriver
        else -> null
    }
    return RenderBackendCapabilities(
        isGlesActive = isGles,
        isGles2Only = isEs2Only,
        sunMoonEnabled = sunMoonEnabled,
        projectorsEnabled = projectorsEnabled,
        sunMoonSummary = sunMoonSummary,
        projectorsSummary = projectorsSummary,
        sunMoonBadge = if (isEs2Only) "ES 3.0+" else null,
        projectorsBadge = if (isEs2Only) "ES 3.0+" else null,
        statusLine = statusLine,
        dynamicResolutionEnabled = !isEs2Only,
        dynamicResolutionBadge = if (isEs2Only) "ES 3.0+" else null,
        dynamicResolutionUnsupportedSummary = if (isEs2Only) {
            labels.dynamicResolutionUnsupported
        } else {
            null
        },
        dynamicSkyIblEnabled = !isEs2Only,
        dynamicSkyIblBadge = if (isEs2Only) "ES 3.0+" else null,
        dynamicSkyIblUnsupportedSummary = if (isEs2Only) {
            labels.dynamicSkyIblUnsupported
        } else {
            null
        },
        auroraWeatherEnabled = true,
        auroraWeatherBadge = null,
        cinematicLookEnabled = !isEs2Only,
        cinematicLookBadge = if (isEs2Only) "ES 3.0+" else null,
        phototoolsGlesNotice = when {
            isEs2Only -> labels.phototoolsNoticeEs2
            isGles -> labels.phototoolsNoticeGles
            else -> null
        },
        gpuSkinningEnabled = gpuSkinningEnabled,
        gpuSkinningBadge = gpuSkinningBadge,
        gpuSkinningActiveSummary = gpuSkinningActiveSummary,
        gpuSkinningUnsupportedSummary = gpuSkinningUnsupportedSummary,
    )
}
