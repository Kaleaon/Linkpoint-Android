package app.linkpoint.core.scene

/** One-click Aurora/Black-Dragon-inspired photography look filters. */
enum class PhotoLookFilter(
    val label: String,
    val exposureOffsetEv: Float,
    val contrastMult: Float,
    val saturationMult: Float,
    val temperatureOffset: Float,
) {
    NEUTRAL("Neutral", 0f, 1.0f, 1.0f, 0f),
    GOLDEN_FILM("Golden Film", 0.12f, 1.08f, 1.14f, 0.26f),
    NOIR("Noir B&W", 0.05f, 1.32f, 0.04f, -0.05f),
    CYBER_NEON("Cyber Neon", 0.08f, 1.20f, 1.38f, -0.18f),
    PASTEL_DREAM("Pastel Dream", 0.22f, 0.90f, 0.86f, 0.10f),
    ARCTIC_FROST("Arctic Frost", 0.06f, 1.06f, 0.88f, -0.34f),
}

/** Filament ColorGrading tone-mapping curve selector. */
enum class ToneMapperCurve(val label: String) {
    NEUTRAL("Neutral"),
    ACES("ACES"),
    FILMIC("Filmic"),
    LINEAR("Linear"),
}

/** Aurora-inspired studio portrait backdrop colors for clean subject isolation photography. */
enum class StudioBackdropMode(
    val label: String,
    val overridesWorldSky: Boolean,
    val clearR: Float,
    val clearG: Float,
    val clearB: Float,
) {
    WORLD("World Sky", false, 0f, 0f, 0f),
    STUDIO_BLACK("Studio Black", true, 0.02f, 0.02f, 0.03f),
    STUDIO_WHITE("Studio White", true, 0.96f, 0.96f, 0.98f),
    CHROMA_GREEN("Chroma Green", true, 0.02f, 0.78f, 0.14f),
    SOFT_SLATE("Soft Slate", true, 0.14f, 0.17f, 0.22f),
}

/** Live Filament post-processing, Depth of Field, color grading, and studio isolation settings. */
data class CinematicLookSettings(
    val lookFilter: PhotoLookFilter = PhotoLookFilter.NEUTRAL,
    val toneMapper: ToneMapperCurve = ToneMapperCurve.NEUTRAL,
    val exposureEv: Float = 0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val temperature: Float = 0f,
    val dofEnabled: Boolean = false,
    val dofFocusDistanceMeters: Float = 4.0f,
    val dofApertureFStop: Float = 2.8f,
    val isolateSelfOnly: Boolean = false,
    val studioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD,
) {
    companion object {
        val DEFAULT = CinematicLookSettings()
    }
}

/** Resolved clamped parameters ready for Filament `ColorGrading` and `View.DepthOfFieldOptions`. */
data class ResolvedCinematicGrade(
    val active: Boolean,
    val toneMapper: ToneMapperCurve,
    val exposureEv: Float,
    val contrast: Float,
    val saturation: Float,
    val temperature: Float,
    val dofEnabled: Boolean,
    val dofFocusDistanceMeters: Float,
    val dofCocScale: Float,
)

/** Pure-Kotlin resolver combining filter presets with manual exposure/contrast/saturation/DoF sliders. */
object CinematicLook {
    fun resolve(settings: CinematicLookSettings): ResolvedCinematicGrade {
        val flt = settings.lookFilter
        val exposure = (settings.exposureEv + flt.exposureOffsetEv).coerceIn(-2.5f, 2.5f)
        val contrast = (settings.contrast * flt.contrastMult).coerceIn(0.4f, 2.0f)
        val saturation = (settings.saturation * flt.saturationMult).coerceIn(0f, 2.0f)
        val temperature = (settings.temperature + flt.temperatureOffset).coerceIn(-1f, 1f)
        val focusDist = settings.dofFocusDistanceMeters.coerceIn(0.5f, 120f)
        val fStop = settings.dofApertureFStop.coerceIn(1.4f, 16f)
        // Smaller f-stop -> stronger Circle-of-Confusion bokeh scale for Filament's mobile DoF pass.
        val cocScale = (2.8f / fStop).coerceIn(0.18f, 2.2f)

        val needsPost = settings.dofEnabled ||
            settings.lookFilter != PhotoLookFilter.NEUTRAL ||
            settings.toneMapper != ToneMapperCurve.NEUTRAL ||
            kotlin.math.abs(exposure) > 0.02f ||
            kotlin.math.abs(contrast - 1f) > 0.02f ||
            kotlin.math.abs(saturation - 1f) > 0.02f ||
            kotlin.math.abs(temperature) > 0.02f

        return ResolvedCinematicGrade(
            active = needsPost,
            toneMapper = settings.toneMapper,
            exposureEv = exposure,
            contrast = contrast,
            saturation = saturation,
            temperature = temperature,
            dofEnabled = settings.dofEnabled,
            dofFocusDistanceMeters = focusDist,
            dofCocScale = cocScale,
        )
    }
}
