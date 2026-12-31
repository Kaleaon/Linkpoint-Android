package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.core.graphics.get
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialEdit
import app.linkpoint.core.scene.MaterialEditorState
import app.linkpoint.core.scene.MaterialFaceState
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.applyEdit
import app.linkpoint.core.scene.buildOverrideDocument
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/** Mode toggle inside Build Studio's Texture tab. */
enum class TextureEditMode {
    LEGACY,
    PBR,
    MEDIA,
}

/** Sub-channel selector inside Build Studio's Legacy Blinn-Phong editor. */
enum class LegacyMaterialChannel(
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    DIFFUSE(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_LEGACY_CHANNEL_DIFFUSE), "diffuse"),
    BUMPINESS(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_LEGACY_CHANNEL_BUMPINESS), "bumpiness"),
    SHININESS(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_LEGACY_CHANNEL_SHININESS), "shininess"),
}

/** Official Second Life Blinn-Phong `DiffuseAlphaMode` options (`LLMaterial::eDiffuseAlphaMode`). */
enum class LegacyAlphaModeOption(
    val mode: LegacyAlphaMode,
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    NONE(LegacyAlphaMode.NONE, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_ALPHA_MODE_NONE), "none"),
    BLEND(LegacyAlphaMode.BLEND, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_ALPHA_MODE_BLEND), "blend"),
    MASK(LegacyAlphaMode.MASK, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_ALPHA_MODE_MASK), "mask"),
    EMISSIVE(LegacyAlphaMode.EMISSIVE, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_ALPHA_MODE_EMISSIVE), "emissive"),
    ;

    val wireValue: Int get() = mode.wireValue

    companion object {
        fun fromMode(mode: LegacyAlphaMode): LegacyAlphaModeOption = entries.firstOrNull { it.mode == mode } ?: BLEND
    }
}

/** Result of validating Shared Media width/height pixel inputs against `0..2048`. */
data class MediaSizeValidation(
    val widthPx: Int?,
    val heightPx: Int?,
    val isValid: Boolean,
)

/** Power-of-two UV repeats and offsets computed for Shared Media face alignment. */
data class MediaUvAlignment(
    val repeatU: Float,
    val repeatV: Float,
    val offsetU: Float,
    val offsetV: Float,
)

/** Legacy TextureEntry mapping options (`TEM_TEX_GEN_MASK` in `lltextureentry.h`). */
enum class LegacyMappingOption(
    val wireValue: Int,
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    DEFAULT(FaceAppearance.TEX_GEN_DEFAULT, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_MAPPING_DEFAULT), "default"),
    PLANAR(FaceAppearance.TEX_GEN_PLANAR, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_MAPPING_PLANAR), "planar"),
    ;

    companion object {
        fun fromWireValue(value: Int): LegacyMappingOption? {
            val masked = value and FaceAppearance.TEM_TEX_GEN_MASK
            return entries.firstOrNull { it.wireValue == masked }
        }
    }
}

/** Legacy TextureEntry specular shininess levels (`TEM_SHINY_SHIFT` / `TEM_SHINY_MASK`). */
enum class LegacyShininessOption(
    val wireValue: Int,
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    NONE(0, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SHININESS_NONE), "none"),
    LOW(1, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SHININESS_LOW), "low"),
    MEDIUM(2, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SHININESS_MEDIUM), "medium"),
    HIGH(3, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_SHININESS_HIGH), "high"),
    ;

    companion object {
        fun fromWireValue(value: Int): LegacyShininessOption {
            val masked = value and FaceAppearance.TEM_SHINY_MASK
            return entries.firstOrNull { it.wireValue == masked } ?: NONE
        }
    }
}

/** Official Second Life procedural bumpiness presets (`TEM_BUMP_MASK` in `lltextureentry.h`). */
enum class LegacyBumpinessOption(
    val wireValue: Int,
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    NONE(0, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_NONE), "none"),
    BRIGHTNESS(1, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_BRIGHTNESS), "brightness"),
    DARKNESS(2, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_DARKNESS), "darkness"),
    WOODGRAIN(3, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_WOODGRAIN), "woodgrain"),
    BARK(4, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_BARK), "bark"),
    BRICKS(5, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_BRICKS), "bricks"),
    CHECKER(6, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_CHECKER), "checker"),
    CONCRETE(7, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_CONCRETE), "concrete"),
    CRUSTYTILE(8, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_CRUSTYTILE), "crustytile"),
    CUTSTONE(9, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_CUTSTONE), "cutstone"),
    DISKS(10, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_DISKS), "disks"),
    GRAVEL(11, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_GRAVEL), "gravel"),
    PETRIDISH(12, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_PETRIDISH), "petridish"),
    SIDING(13, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_SIDING), "siding"),
    STONETILE(14, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_STONETILE), "stonetile"),
    STUCCO(15, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_STUCCO), "stucco"),
    SUCTION(16, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_SUCTION), "suction"),
    WEAVE(17, ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_BUMPINESS_WEAVE), "weave"),
    ;

    companion object {
        fun fromWireValue(value: Int): LegacyBumpinessOption? {
            val masked = value and FaceAppearance.TEM_BUMP_MASK
            return entries.firstOrNull { it.wireValue == masked }
        }
    }
}

/** Result of preparing a live PBR override edit before sending it to the simulator. */
sealed interface PbrCommitPlan {
    data class Ready(
        val nextState: MaterialEditorState,
        val document: GltfMaterial,
    ) : PbrCommitPlan

    data class Blocked(val reason: PbrBlockReason) : PbrCommitPlan
}

enum class PbrBlockReason {
    IN_FLIGHT,
    MISSING_CAPABILITY,
    NOT_EDITABLE,
    NO_CHANGES,
}

/**
 * Prim scale axis mapping (`0 = X`, `1 = Y`, `2 = Z`) for a texture face's U (`sAxis`) and V (`tAxis`)
 * dimensions, matching Second Life's `LLPrimitive::getTESTAxes`.
 */
data class FaceScaleAxes(
    val sAxis: Int,
    val tAxis: Int,
) {
    fun dimensionForAxis(scale: Vec3, axis: Int): Float = when (axis) {
        AXIS_X -> scale.x
        AXIS_Y -> scale.y
        AXIS_Z -> scale.z
        else -> scale.x
    }

    fun dimensions(scale: Vec3): Pair<Float, Float> = dimensionForAxis(scale, sAxis) to dimensionForAxis(scale, tAxis)

    companion object {
        const val AXIS_X: Int = 0
        const val AXIS_Y: Int = 1
        const val AXIS_Z: Int = 2
        val XY: FaceScaleAxes = FaceScaleAxes(AXIS_X, AXIS_Y)
        val XZ: FaceScaleAxes = FaceScaleAxes(AXIS_X, AXIS_Z)
        val YZ: FaceScaleAxes = FaceScaleAxes(AXIS_Y, AXIS_Z)
    }
}

/**
 * Immutable 2D UV transform parameters edited by the interactive Touch UV Canvas and synchronized
 * with the numeric Repeat U/V, Offset U/V, and Rotation controls.
 */
data class UvTransformState(
    val repeatU: Float = BuildStudioTextureLogic.DEFAULT_UV_REPEAT,
    val repeatV: Float = BuildStudioTextureLogic.DEFAULT_UV_REPEAT,
    val offsetU: Float = BuildStudioTextureLogic.DEFAULT_UV_OFFSET,
    val offsetV: Float = BuildStudioTextureLogic.DEFAULT_UV_OFFSET,
    val rotationDeg: Float = BuildStudioTextureLogic.DEFAULT_UV_ROTATION_DEG,
)

/**
 * Pure, JVM-testable helpers for Build Studio's Texture tab (Legacy rotation + inline glTF PBR editing
 * + inventory asset picker filtering and transactional rollback).
 */
object BuildStudioTextureLogic {
    const val MODIFY_MATERIAL_PARAMS_CAP: String = BuildStudioTextureContracts.MODIFY_MATERIAL_PARAMS_CAP
    const val OBJECT_MEDIA_CAP: String = BuildStudioTextureContracts.OBJECT_MEDIA_CAP
    const val RENDER_MATERIALS_CAP: String = BuildStudioTextureContracts.RENDER_MATERIALS_CAP
    const val DEFAULT_PRIM_FACE_COUNT: Int = BuildStudioTextureContracts.DEFAULT_PRIM_FACE_COUNT
    const val DEFAULT_UV_REPEAT: Float = 1f
    const val DEFAULT_UV_OFFSET: Float = 0f
    const val DEFAULT_UV_ROTATION_DEG: Float = 0f
    const val MIN_UV_REPEAT: Float = 0.05f
    const val MAX_UV_REPEAT: Float = 50f
    const val MIN_REPEATS_PER_METER: Float = 0.01f
    const val MAX_REPEATS_PER_METER: Float = 100f
    const val MIN_UV_OFFSET: Float = -1f
    const val MAX_UV_OFFSET: Float = 1f
    const val MIN_UV_ROTATION_DEG: Float = -180f
    const val MAX_UV_ROTATION_DEG: Float = 180f
    const val UV_ROTATION_SNAP_STEP_DEG: Float = 15f
    const val UV_REPEAT_SNAP_STEP: Float = 0.25f
    const val UV_OFFSET_STEP: Float = 0.05f
    const val UV_REPEAT_STEP: Float = 0.25f
    const val UV_ROTATION_STEP_DEG: Float = 15f
    const val UV_LIVE_PREVIEW_DEBOUNCE_MS: Long = 200L
    const val DEFAULT_UV_PREVIEW_MAX_PX: Int = 256
    val DEFAULT_UV_TRANSFORM: UvTransformState = UvTransformState()
    val ALL_PRIM_FACES: List<Int> = (0 until DEFAULT_PRIM_FACE_COUNT).toList()
    val MEDIA_RESOLUTION_PRESETS: List<Pair<Int, Int>> = listOf(
        1024 to 1024,
        1280 to 720,
        1024 to 512,
    )

    /**
     * Clamps a UV repeat scale's magnitude to `[MIN_UV_REPEAT, MAX_UV_REPEAT]` while preserving
     * negative signs for flipped textures. Returns `DEFAULT_UV_REPEAT` for non-finite inputs and
     * `+MIN_UV_REPEAT` for zero (`0f` or `-0f`) so UV division never divides by zero.
     */
    fun clampUvRepeat(value: Float): Float {
        if (!value.isFinite()) return DEFAULT_UV_REPEAT
        if (value == 0f) return MIN_UV_REPEAT
        val magnitude = abs(value).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        return if (value < 0f) -magnitude else magnitude
    }

    /** Clamps [value] into valid repeat bounds and negates its sign, preserving non-zero magnitude. */
    fun flipUvRepeat(value: Float): Float = -clampUvRepeat(value)

    /** Clamps a UV offset to `[-1f, 1f]`, returning `0f` for non-finite inputs. */
    fun clampUvOffset(value: Float): Float {
        if (!value.isFinite()) return DEFAULT_UV_OFFSET
        return value.coerceIn(MIN_UV_OFFSET, MAX_UV_OFFSET)
    }

    /** Normalizes a UV rotation angle in degrees into `[-180f, 180f]`, returning `0f` for non-finite inputs. */
    fun normalizeUvRotationDeg(degrees: Float): Float {
        if (!degrees.isFinite()) return DEFAULT_UV_ROTATION_DEG
        var wrapped = ((degrees + 180f) % 360f + 360f) % 360f - 180f
        if (wrapped == -180f && degrees > 0f) wrapped = 180f
        if (wrapped == -0f) wrapped = 0f
        return wrapped.coerceIn(MIN_UV_ROTATION_DEG, MAX_UV_ROTATION_DEG)
    }

    /** Quantizes a UV repeat value's magnitude to the nearest multiple of [step] while preserving sign. */
    fun snapUvRepeat(value: Float, step: Float = UV_REPEAT_SNAP_STEP): Float {
        val clamped = clampUvRepeat(value)
        if (!step.isFinite() || step <= 0f) return clamped
        val sign = if (clamped < 0f) -1f else 1f
        val minStep = step.coerceAtLeast(MIN_UV_REPEAT)
        val snappedMagnitude = ((abs(clamped) / step).roundToInt() * step).coerceIn(minStep, MAX_UV_REPEAT)
        return sign * snappedMagnitude
    }

    /**
     * Maps a prim face index to its U (`sAxis`) and V (`tAxis`) scale axes (`0 = X`, `1 = Y`, `2 = Z`),
     * matching Second Life `LLPrimitive::getTESTAxes` for boxes, linear extrusions, circular paths,
     * sculpts, and meshes.
     */
    fun resolveFaceScaleAxes(
        params: PrimParams,
        faceIndex: Int,
        sculpt: SculptInfo? = null,
        isFoliage: Boolean = false,
    ): FaceScaleAxes {
        if (isFoliage || (sculpt != null && sculpt.kind != SculptKind.NONE)) {
            return FaceScaleAxes.XY
        }
        val pathType = params.pathCurve and 0xF0
        val profileType = params.profileCurve and 0x0F
        if (pathType == 0x20 || pathType == 0x30) {
            // Circular paths (Sphere, Torus, Tube, Ring): revolved faces span cross-section & path.
            return when (profileType) {
                5 -> if (faceIndex == 0) FaceScaleAxes.XZ else FaceScaleAxes.XY

                else -> when (faceIndex) {
                    0, 1, 2, 3, 4 -> FaceScaleAxes.YZ
                    else -> FaceScaleAxes.XY
                }
            }
        }
        // Linear extrusions (Box, Cylinder, Prism).
        return when (profileType) {
            1 -> when (faceIndex) {
                0, 5 -> FaceScaleAxes.XY
                1, 3 -> FaceScaleAxes.XZ
                2, 4 -> FaceScaleAxes.YZ
                else -> FaceScaleAxes.XZ
            }

            0, 5 -> when (faceIndex) {
                0, 2 -> FaceScaleAxes.XY
                else -> FaceScaleAxes.XZ
            }

            2, 3, 4 -> when (faceIndex) {
                0, 4 -> FaceScaleAxes.XY
                1 -> FaceScaleAxes.XZ
                2, 3 -> FaceScaleAxes.YZ
                else -> FaceScaleAxes.XZ
            }

            else -> FaceScaleAxes.XY
        }
    }

    /**
     * Parses a user-entered Repeats per meter string, returning a finite positive value within
     * `[MIN_REPEATS_PER_METER, MAX_REPEATS_PER_METER]` or `null` if invalid/out-of-range.
     */
    fun parseRepeatsPerMeter(input: String): Float? {
        val parsed = LocaleFormatters.parseDecimalFloat(input) ?: return null
        if (!parsed.isFinite() || parsed < MIN_REPEATS_PER_METER || parsed > MAX_REPEATS_PER_METER) {
            return null
        }
        return parsed
    }

    /**
     * Computes `(repeatU, repeatV)` from [scale], [axes], and [repeatsPerMeter], clamping with
     * [clampUvRepeat]. Degenerate scale components (`<= 0f` or non-finite) fall back to
     * [DEFAULT_UV_REPEAT] without producing `NaN` or `Infinity`.
     */
    fun computeRepeatsFromRepeatsPerMeter(
        scale: Vec3,
        axes: FaceScaleAxes,
        repeatsPerMeter: Float,
    ): Pair<Float, Float> {
        if (!repeatsPerMeter.isFinite() || repeatsPerMeter <= 0f) {
            return DEFAULT_UV_REPEAT to DEFAULT_UV_REPEAT
        }
        val (dimU, dimV) = axes.dimensions(scale)
        val repU = if (dimU.isFinite() && dimU > 0f) {
            clampUvRepeat(dimU * repeatsPerMeter)
        } else {
            DEFAULT_UV_REPEAT
        }
        val repV = if (dimV.isFinite() && dimV > 0f) {
            clampUvRepeat(dimV * repeatsPerMeter)
        } else {
            DEFAULT_UV_REPEAT
        }
        return repU to repV
    }

    /**
     * Applies [repeatsPerMeter] to one face (`faceIdx >= 0`) or All Faces (`faceIdx < 0`) of
     * [entry], computing per-face `(repeatU, repeatV)` from each face's scale axes on [params].
     */
    fun applyRepeatsPerMeterToTextureEntry(
        entry: TextureEntry,
        faceIdx: Int,
        faceCount: Int = DEFAULT_PRIM_FACE_COUNT,
        scale: Vec3,
        params: PrimParams,
        repeatsPerMeter: Float,
        sculpt: SculptInfo? = null,
        isFoliage: Boolean = false,
    ): TextureEntry {
        if (faceIdx >= 0) {
            val axes = resolveFaceScaleAxes(params, faceIdx, sculpt = sculpt, isFoliage = isFoliage)
            val (repU, repV) = computeRepeatsFromRepeatsPerMeter(scale, axes, repeatsPerMeter)
            return entry.withFace(faceIdx, entry.face(faceIdx).copy(repeatU = repU, repeatV = repV))
        }
        val safeFaceCount = faceCount.coerceAtLeast(1)
        val face0Axes = resolveFaceScaleAxes(params, 0, sculpt = sculpt, isFoliage = isFoliage)
        val (defaultU, defaultV) = computeRepeatsFromRepeatsPerMeter(scale, face0Axes, repeatsPerMeter)
        val newDefault = entry.default.copy(repeatU = defaultU, repeatV = defaultV)
        val preservedExplicit = LinkedHashMap<Int, FaceAppearance>()
        val targetIndices = (0 until safeFaceCount).toSet() + entry.explicitFaces
        for (idx in targetIndices) {
            val axes = resolveFaceScaleAxes(params, idx, sculpt = sculpt, isFoliage = isFoliage)
            val (repU, repV) = computeRepeatsFromRepeatsPerMeter(scale, axes, repeatsPerMeter)
            val updated = entry.face(idx).copy(repeatU = repU, repeatV = repV)
            if (updated != newDefault) {
                preservedExplicit[idx] = updated
            }
        }
        return TextureEntry(newDefault, preservedExplicit)
    }

    /**
     * Derives an initial Repeats per meter display value from the active face's [repeatU] and
     * `scale[axes.sAxis]`, falling back to [DEFAULT_UV_REPEAT] for degenerate inputs.
     */
    fun estimateRepeatsPerMeter(
        repeatU: Float,
        scale: Vec3,
        axes: FaceScaleAxes,
    ): Float {
        val dimU = axes.dimensionForAxis(scale, axes.sAxis)
        if (!repeatU.isFinite() || repeatU <= 0f || !dimU.isFinite() || dimU <= 0f) {
            return DEFAULT_UV_REPEAT
        }
        val estimated = repeatU / dimU
        if (!estimated.isFinite() || estimated <= 0f) return DEFAULT_UV_REPEAT
        return estimated.coerceIn(MIN_REPEATS_PER_METER, MAX_REPEATS_PER_METER)
    }

    /** Quantizes a UV rotation angle in degrees to the nearest multiple of [stepDeg] in `[-180f, 180f]`. */
    fun snapUvRotationDeg(degrees: Float, stepDeg: Float = UV_ROTATION_SNAP_STEP_DEG): Float {
        val normalized = normalizeUvRotationDeg(degrees)
        if (!stepDeg.isFinite() || stepDeg <= 0f) return normalized
        val snapped = (normalized / stepDeg).roundToInt() * stepDeg
        return normalizeUvRotationDeg(snapped)
    }

    /** Returns the canonical identity UV transform (`1.00 x 1.00` repeat, `0.00, 0.00` offset, `0°` rotation). */
    fun resetUvTransform(): UvTransformState = DEFAULT_UV_TRANSFORM

    /** Clamps and optionally quantizes [state] according to the active snap chips. */
    fun quantizeUvTransform(
        state: UvTransformState,
        snapRotation15: Boolean,
        snapRepeatQuarter: Boolean,
    ): UvTransformState = UvTransformState(
        repeatU = if (snapRepeatQuarter) snapUvRepeat(state.repeatU) else clampUvRepeat(state.repeatU),
        repeatV = if (snapRepeatQuarter) snapUvRepeat(state.repeatV) else clampUvRepeat(state.repeatV),
        offsetU = clampUvOffset(state.offsetU),
        offsetV = clampUvOffset(state.offsetV),
        rotationDeg = if (snapRotation15) snapUvRotationDeg(state.rotationDeg) else normalizeUvRotationDeg(state.rotationDeg),
    )

    /**
     * Applies a multi-touch transform gesture delta (`pan`, `zoom`, `rotation`) onto the unsnapped
     * [raw] UV transform accumulator:
     * - Drag shifts Offset U/V proportionally to [canvasSizePx].
     * - Pinch (`zoomChange > 1` enlarges texture -> fewer repeats; `zoomChange < 1` shrinks texture -> more repeats).
     *   When [lockAspect] is true, Repeat U and Repeat V scale proportionally while preserving aspect ratio.
     *   When [lockAspect] is false, [scaleUBias] and [scaleVBias] allow independent axis scaling.
     * - Two-finger twist rotates [UvTransformState.rotationDeg] within `[-180f, 180f]`.
     */
    fun applyUvTransformGesture(
        raw: UvTransformState,
        panDeltaX: Float,
        panDeltaY: Float,
        canvasSizePx: Float,
        zoomChange: Float,
        rotationDeltaDeg: Float,
        lockAspect: Boolean,
        scaleUBias: Float = 1f,
        scaleVBias: Float = 1f,
    ): UvTransformState {
        val safeCanvas = if (canvasSizePx.isFinite() && canvasSizePx > 0f) canvasSizePx else 1f
        val dx = if (panDeltaX.isFinite()) panDeltaX / safeCanvas else 0f
        val dy = if (panDeltaY.isFinite()) panDeltaY / safeCanvas else 0f
        val nextOffU = clampUvOffset(raw.offsetU + dx)
        val nextOffV = clampUvOffset(raw.offsetV - dy)

        val safeZoom = if (zoomChange.isFinite() && zoomChange > 0f) zoomChange else 1f
        val clampedRepU = clampUvRepeat(raw.repeatU)
        val clampedRepV = clampUvRepeat(raw.repeatV)
        val signU = if (clampedRepU < 0f) -1f else 1f
        val signV = if (clampedRepV < 0f) -1f else 1f
        val baseMagU = abs(clampedRepU)
        val baseMagV = abs(clampedRepV)
        val (nextMagU, nextMagV) = if (lockAspect) {
            val invZoom = 1f / safeZoom
            val candidateU = baseMagU * invZoom
            val candidateV = baseMagV * invZoom
            val clampedFactor = when {
                candidateU < MIN_UV_REPEAT || candidateV < MIN_UV_REPEAT -> {
                    maxOf(MIN_UV_REPEAT / baseMagU, MIN_UV_REPEAT / baseMagV)
                }

                candidateU > MAX_UV_REPEAT || candidateV > MAX_UV_REPEAT -> {
                    minOf(MAX_UV_REPEAT / baseMagU, MAX_UV_REPEAT / baseMagV)
                }

                else -> invZoom
            }
            (baseMagU * clampedFactor).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT) to
                (baseMagV * clampedFactor).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        } else {
            val safeUBias = if (scaleUBias.isFinite() && scaleUBias > 0f) scaleUBias else 1f
            val safeVBias = if (scaleVBias.isFinite() && scaleVBias > 0f) scaleVBias else 1f
            val zoomDelta = (1f / safeZoom) - 1f
            val factorU = (1f + zoomDelta * safeUBias).coerceAtLeast(0.1f)
            val factorV = (1f + zoomDelta * safeVBias).coerceAtLeast(0.1f)
            (baseMagU * factorU).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT) to
                (baseMagV * factorV).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        }
        val nextRepU = signU * nextMagU
        val nextRepV = signV * nextMagV

        val safeRotDelta = if (rotationDeltaDeg.isFinite()) rotationDeltaDeg else 0f
        val nextRot = normalizeUvRotationDeg(raw.rotationDeg + safeRotDelta)
        return UvTransformState(
            repeatU = nextRepU,
            repeatV = nextRepV,
            offsetU = nextOffU,
            offsetV = nextOffV,
            rotationDeg = nextRot,
        )
    }

    /**
     * Adjusts Repeat U or Repeat V independently from an unlocked axis drag handle.
     * Dragging the U handle right decreases repeat (stretches tile wider); dragging left increases repeat.
     */
    fun applyUvAxisDrag(
        raw: UvTransformState,
        deltaPxU: Float,
        deltaPxV: Float,
        canvasSizePx: Float,
    ): UvTransformState {
        val safeCanvas = if (canvasSizePx.isFinite() && canvasSizePx > 0f) canvasSizePx else 1f
        val du = if (deltaPxU.isFinite()) deltaPxU / safeCanvas else 0f
        val dv = if (deltaPxV.isFinite()) deltaPxV / safeCanvas else 0f
        val clampedU = clampUvRepeat(raw.repeatU)
        val clampedV = clampUvRepeat(raw.repeatV)
        val signU = if (clampedU < 0f) -1f else 1f
        val signV = if (clampedV < 0f) -1f else 1f
        val nextRepU = signU * (abs(clampedU) * (1f - du * 1.5f).coerceIn(0.5f, 2f)).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        val nextRepV = signV * (abs(clampedV) * (1f - dv * 1.5f).coerceIn(0.5f, 2f)).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        return raw.copy(repeatU = nextRepU, repeatV = nextRepV)
    }

    /** Discrete TalkBack / keyboard offset step helper. */
    fun stepUvOffset(
        current: UvTransformState,
        deltaU: Float,
        deltaV: Float,
    ): UvTransformState = current.copy(
        offsetU = clampUvOffset(current.offsetU + if (deltaU.isFinite()) deltaU else 0f),
        offsetV = clampUvOffset(current.offsetV + if (deltaV.isFinite()) deltaV else 0f),
    )

    /** Discrete TalkBack / keyboard repeat step helper honoring aspect lock and optional 0.25 snap. */
    fun stepUvRepeat(
        current: UvTransformState,
        deltaU: Float,
        deltaV: Float,
        lockAspect: Boolean,
        snapRepeatQuarter: Boolean,
    ): UvTransformState {
        val safeDu = if (deltaU.isFinite()) deltaU else 0f
        val safeDv = if (deltaV.isFinite()) deltaV else 0f
        val clampedU = clampUvRepeat(current.repeatU)
        val clampedV = clampUvRepeat(current.repeatV)
        val signU = if (clampedU < 0f) -1f else 1f
        val signV = if (clampedV < 0f) -1f else 1f
        val baseMagU = abs(clampedU)
        val baseMagV = abs(clampedV)
        val (nextMagU, nextMagV) = if (lockAspect) {
            val primaryDelta = if (safeDu != 0f) safeDu else safeDv
            val targetMagU = (baseMagU + primaryDelta).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
            val ratio = if (baseMagU > 0f) targetMagU / baseMagU else 1f
            targetMagU to (baseMagV * ratio).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        } else {
            (baseMagU + safeDu).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT) to
                (baseMagV + safeDv).coerceIn(MIN_UV_REPEAT, MAX_UV_REPEAT)
        }
        val nextU = signU * nextMagU
        val nextV = signV * nextMagV
        return current.copy(
            repeatU = if (snapRepeatQuarter) snapUvRepeat(nextU) else nextU,
            repeatV = if (snapRepeatQuarter) snapUvRepeat(nextV) else nextV,
        )
    }

    /** Discrete TalkBack / keyboard rotation step helper honoring optional 15° snap. */
    fun stepUvRotation(
        current: UvTransformState,
        deltaDeg: Float,
        snapRotation15: Boolean,
    ): UvTransformState {
        val safeDelta = if (deltaDeg.isFinite()) deltaDeg else 0f
        val rawRot = normalizeUvRotationDeg(current.rotationDeg + safeDelta)
        return current.copy(
            rotationDeg = if (snapRotation15) snapUvRotationDeg(rawRot) else rawRot,
        )
    }

    /**
     * Converts a radian angle (such as [app.linkpoint.core.scene.FaceAppearance.rotation] in `[0, 2π)`)
     * to normalized degrees in `[-180f, 180f]`.
     */
    fun radiansToNormalizedDegrees(radians: Float): Float {
        if (!radians.isFinite()) return 0f
        val deg = Math.toDegrees(radians.toDouble()).toFloat()
        var wrapped = ((deg + 180f) % 360f + 360f) % 360f - 180f
        if (wrapped == -180f && deg > 0f) wrapped = 180f
        return wrapped.coerceIn(-180f, 180f)
    }

    /** Converts degrees from the Legacy Rotation slider (`-180°..180°`) into radians. */
    fun degreesToRadians(degrees: Float): Float {
        if (!degrees.isFinite()) return 0f
        return Math.toRadians(degrees.coerceIn(-180f, 180f).toDouble()).toFloat()
    }

    /**
     * Expands the Texture tab's selected face index into non-negative face indices suitable for
     * [app.linkpoint.core.scene.MaterialWriter.isValid] (which rejects negative sides), bounded
     * by the object's resolved [faceCount].
     */
    fun resolveTargetFaces(faceIdx: Int, faceCount: Int = DEFAULT_PRIM_FACE_COUNT): List<Int> = BuildStudioTextureContracts.resolveTargetFaces(faceIdx, faceCount)

    /**
     * Resolves which face index to inspect for PBR material state when `All Faces` (`faceIdx < 0`)
     * is selected: prefers the first face in `0 until faceCount` with an assigned non-NIL material ID, or `0`.
     */
    fun resolveInspectionFaceIndex(
        faceIdx: Int,
        materialIds: List<UUID>,
        faceCount: Int = DEFAULT_PRIM_FACE_COUNT,
    ): Int {
        val count = faceCount.coerceAtLeast(1)
        if (faceIdx >= 0) return faceIdx.coerceIn(0, count - 1)
        val firstAssigned = materialIds.indexOfFirst { it != Llsd.NIL_UUID }
        return if (firstAssigned in 0 until count) firstAssigned else 0
    }

    /** Returns the face's base glTF material ID, or null if absent or [Llsd.NIL_UUID]. */
    fun resolveFaceMaterialId(materialIds: List<UUID>, faceIndex: Int): UUID? = BuildStudioTextureContracts.resolveFaceMaterialId(materialIds, faceIndex)

    /** Parses a required UUID string (e.g. Legacy Texture UUID or Base Material UUID). Returns null if blank or malformed. */
    fun parseRequiredUuid(input: String): UUID? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        return runCatching { UUID.fromString(trimmed) }.getOrNull()
    }

    /**
     * Parses an optional PBR texture slot UUID string:
     * - Blank string -> `Result.success(null)` (clears the slot)
     * - Valid UUID -> `Result.success(uuid)`
     * - Invalid non-blank string -> `Result.failure(...)`
     */
    fun parseOptionalUuid(input: String): Result<UUID?> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Result.success(null)
        return runCatching { UUID.fromString(trimmed) }
    }

    /** True when the current region advertises the `ModifyMaterialParams` capability. */
    fun hasModifyMaterialCapability(capabilities: Map<String, String>): Boolean = BuildStudioTextureContracts.hasModifyMaterialCapability(capabilities)

    /** True when the current region advertises the `ObjectMedia` capability. */
    fun hasObjectMediaCapability(capabilities: Map<String, String>): Boolean = BuildStudioTextureContracts.hasObjectMediaCapability(capabilities)

    /** True when the current region advertises the `RenderMaterials` capability. */
    fun hasRenderMaterialsCapability(capabilities: Map<String, String>): Boolean = BuildStudioTextureContracts.hasRenderMaterialsCapability(capabilities)

    /**
     * Resolves the current face's [LegacyMaterial] for inspection in Build Studio:
     * checks local offline/optimistic materials in [SceneStore] first, then snapshot overrides,
     * then [LegacyMaterialFetcher] cache by the face's `materialId`.
     */
    fun resolveInspectionLegacyMaterial(
        localMaterials: Map<Int, LegacyMaterial>?,
        snapshotFaces: Map<Int, LegacyMaterial>,
        te: TextureEntry,
        faceIdx: Int,
        fetcher: LegacyMaterialFetcher?,
    ): LegacyMaterial? = resolveInspectionLegacyMaterial(
        localMaterials = localMaterials,
        snapshotFaces = snapshotFaces,
        te = te,
        faceIdx = faceIdx,
        legacyMaterialLookup = { matId -> fetcher?.peek(matId) },
    )

    /**
     * Resolves the current face's [LegacyMaterial] for inspection in Build Studio:
     * checks local offline/optimistic materials in [SceneStore] first, then snapshot overrides,
     * then [legacyMaterialLookup] by the face's `materialId`.
     */
    fun resolveInspectionLegacyMaterial(
        localMaterials: Map<Int, LegacyMaterial>?,
        snapshotFaces: Map<Int, LegacyMaterial>,
        te: TextureEntry,
        faceIdx: Int,
        legacyMaterialLookup: (UUID) -> LegacyMaterial?,
    ): LegacyMaterial? {
        val inspectFace = if (faceIdx < 0) 0 else faceIdx
        localMaterials?.get(inspectFace)?.let { return it }
        snapshotFaces[inspectFace]?.let { return it }
        val face = if (faceIdx < 0) te.default else te.face(faceIdx)
        val matId = face.materialId.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
        return legacyMaterialLookup(matId)
    }

    /** Returns true if [material] matches the implicit default (no Blinn-Phong material assigned). */
    fun isDefaultLegacyMaterial(material: LegacyMaterial): Boolean = BuildStudioTextureContracts.isDefaultLegacyMaterial(material)

    /** Returns true when [draft] differs from [baseline] and should be committed via `RenderMaterials`. */
    fun shouldCommitLegacyMaterial(
        baseline: LegacyMaterial?,
        draft: LegacyMaterial,
    ): Boolean = if (baseline != null) {
        draft != baseline
    } else {
        !isDefaultLegacyMaterial(draft)
    }

    /** True when Shared Media authoring controls should accept mutations. */
    fun canAuthorMedia(
        isConnected: Boolean,
        canModifyObject: Boolean,
        hasObjectMediaCap: Boolean,
        inFlight: Boolean,
    ): Boolean = isConnected && canModifyObject && hasObjectMediaCap && !inFlight

    /**
     * Validates a Shared Media Home URL: must be non-blank, contain no whitespace, and parse as an
     * `http://` or `https://` URI with a non-blank host.
     */
    fun isValidMediaUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme ?: return false
        if (!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) return false
        return !uri.host.isNullOrBlank()
    }

    /**
     * Parses and validates Shared Media width/height pixel inputs against
     * [ObjectMediaPlayback.isValidEntrySize] (`0..2048`).
     */
    fun validateMediaPixelSize(widthInput: String, heightInput: String): MediaSizeValidation {
        val w = widthInput.trim().toIntOrNull()
        val h = heightInput.trim().toIntOrNull()
        val valid = w != null && h != null && ObjectMediaPlayback.isValidEntrySize(w, h)
        return MediaSizeValidation(widthPx = w, heightPx = h, isValid = valid)
    }

    /** Toggles [bit] inside a `MediaEntry` permission bitmask (`PERM_OWNER` / `PERM_GROUP` / `PERM_ANYONE`). */
    fun togglePermissionBit(mask: Int, bit: Int): Int = (mask xor bit) and ObjectMediaPlayback.PERM_ALL

    /**
     * Computes power-of-two UV repeats and centered offsets for a Shared Media surface of
     * [widthPx] x [heightPx] using [ObjectMediaPlayback.nextPowerOfTwo].
     */
    fun computeMediaUvAlignment(widthPx: Int, heightPx: Int): MediaUvAlignment {
        val effectiveW = (if (widthPx > 0) widthPx else ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE)
            .coerceIn(1, ObjectMediaPlayback.MAX_TEXTURE_SIZE)
        val effectiveH = (if (heightPx > 0) heightPx else ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE)
            .coerceIn(1, ObjectMediaPlayback.MAX_TEXTURE_SIZE)
        val texW = ObjectMediaPlayback.nextPowerOfTwo(effectiveW)
            .coerceAtMost(ObjectMediaPlayback.MAX_TEXTURE_SIZE)
        val texH = ObjectMediaPlayback.nextPowerOfTwo(effectiveH)
            .coerceAtMost(ObjectMediaPlayback.MAX_TEXTURE_SIZE)
        val repeatU = effectiveW.toFloat() / texW.toFloat()
        val repeatV = effectiveH.toFloat() / texH.toFloat()
        val offsetU = -(1f - repeatU) / 2f
        val offsetV = -(1f - repeatV) / 2f
        return MediaUvAlignment(
            repeatU = repeatU,
            repeatV = repeatV,
            offsetU = offsetU,
            offsetV = offsetV,
        )
    }

    /**
     * Writes [alignment] repeats and offsets onto [faceIdx] (or All Faces when `faceIdx < 0`) of
     * [entry], preserving every face's `hasMedia`, `textureId`, color, and untouched faces.
     */
    fun applyMediaUvAlignmentToEntry(
        entry: TextureEntry,
        faceIdx: Int,
        alignment: MediaUvAlignment,
        faceCount: Int = DEFAULT_PRIM_FACE_COUNT,
    ): TextureEntry {
        fun alignFace(face: FaceAppearance): FaceAppearance = face.copy(
            repeatU = alignment.repeatU,
            repeatV = alignment.repeatV,
            offsetU = alignment.offsetU,
            offsetV = alignment.offsetV,
        )
        if (faceIdx >= 0) {
            return entry.withFace(faceIdx, alignFace(entry.face(faceIdx)))
        }
        val newDefault = alignFace(entry.default)
        val preservedExplicit = LinkedHashMap<Int, FaceAppearance>()
        val targetIndices = (0 until faceCount.coerceAtLeast(1)).toSet() + entry.explicitFaces
        for (idx in targetIndices) {
            val aligned = alignFace(entry.face(idx))
            if (aligned != newDefault) {
                preservedExplicit[idx] = aligned
            }
        }
        return TextureEntry(newDefault, preservedExplicit)
    }

    /**
     * Resolves which [MediaEntry] to load into the Media editor form: for a single face returns
     * `mediaEntries[faceIdx]`; for `All Faces` (`faceIdx < 0`) returns the first non-null entry
     * in `0 until faceCount`, or null if absent.
     */
    fun resolveInspectionMediaEntry(
        faceIdx: Int,
        mediaEntries: List<MediaEntry?>,
        faceCount: Int = DEFAULT_PRIM_FACE_COUNT,
    ): MediaEntry? {
        val count = faceCount.coerceAtLeast(1)
        if (faceIdx >= 0) {
            return mediaEntries.getOrNull(faceIdx.coerceIn(0, count - 1))
        }
        for (i in 0 until count) {
            val candidate = mediaEntries.getOrNull(i)
            if (candidate != null) return candidate
        }
        return null
    }

    /** True when any target face has Shared Media assigned in [mediaEntries] or [textureEntry]. */
    fun hasMediaOnTargetFaces(
        faceIdx: Int,
        mediaEntries: List<MediaEntry?>,
        textureEntry: TextureEntry?,
        faceCount: Int = DEFAULT_PRIM_FACE_COUNT,
    ): Boolean {
        val targets = resolveTargetFaces(faceIdx, faceCount)
        return targets.any { idx ->
            mediaEntries.getOrNull(idx) != null || textureEntry?.face(idx)?.hasMedia == true
        }
    }

    /** True when PBR override controls should accept edits. */
    fun canCommitPbrEdit(
        editorState: MaterialEditorState,
        hasCapability: Boolean,
        commitInFlight: Boolean,
    ): Boolean = editorState.editable && hasCapability && !commitInFlight

    /**
     * Applies [edit] through [applyEdit] and builds the merged override document via
     * [buildOverrideDocument], enforcing the in-flight, capability, and editable guards.
     */
    fun preparePbrCommit(
        editorState: MaterialEditorState,
        edit: MaterialEdit,
        hasCapability: Boolean,
        commitInFlight: Boolean,
    ): PbrCommitPlan {
        if (commitInFlight) return PbrCommitPlan.Blocked(PbrBlockReason.IN_FLIGHT)
        if (!hasCapability) return PbrCommitPlan.Blocked(PbrBlockReason.MISSING_CAPABILITY)
        if (!editorState.editable) return PbrCommitPlan.Blocked(PbrBlockReason.NOT_EDITABLE)
        val nextState = applyEdit(editorState, edit)
        val doc = buildOverrideDocument(nextState)
            ?: return PbrCommitPlan.Blocked(PbrBlockReason.NO_CHANGES)
        return PbrCommitPlan.Ready(nextState = nextState, document = doc)
    }

    /**
     * Transactional outcome helper for optimistic PBR commits: keeps [nextState] when the
     * simulator confirmed the commit, otherwise restores [previousState].
     */
    fun resolvePbrCommitOutcome(
        previousState: MaterialEditorState,
        nextState: MaterialEditorState,
        succeeded: Boolean,
    ): MaterialEditorState = if (succeeded) nextState else previousState

    @StringRes
    fun faceStateLabelRes(state: MaterialFaceState): Int = when (state) {
        MaterialFaceState.NO_MATERIAL -> ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_PBR_STATE_NO_MATERIAL)
        MaterialFaceState.BLANK -> ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_PBR_STATE_BLANK)
        MaterialFaceState.BASE_ONLY -> ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_PBR_STATE_BASE_ONLY)
        MaterialFaceState.OVERRIDE -> ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_PBR_STATE_OVERRIDE)
    }

    fun formatTargetFaceLabel(faceIdx: Int, faceCount: Int? = null): UiText = if (faceIdx < 0) {
        if (faceCount != null && faceCount > 0) {
            UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_STUDIO_ALL_FACES_COUNT), faceCount, faceCount)
        } else {
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_ALL_FACES))
        }
    } else {
        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_FACE_INDEXED), faceIdx)
    }

    fun channelTo255(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt()

    /**
     * Picks the best initial inventory folder for [assetType]:
     * - When [useLibrary] is true and [InventoryState.libraryRootId] is present, prefers a Library
     *   folder whose `typeDefault == assetType`, falling back to [InventoryState.libraryRootId].
     * - Otherwise prefers a personal (non-Library) system folder whose `typeDefault == assetType`
     *   (e.g., `0` Textures, `57` Materials), falling back to [InventoryState.rootId].
     */
    fun defaultFolderIdForAssetType(
        state: InventoryState,
        assetType: Int,
        useLibrary: Boolean = false,
    ): UUID? {
        if (useLibrary) {
            val libraryRoot = state.libraryRootId
            if (libraryRoot != null) {
                return state.folders.values.firstOrNull {
                    it.typeDefault == assetType && state.isLibraryFolder(it.id)
                }?.id ?: libraryRoot
            }
        }
        return state.personalSystemFolderId(assetType) ?: state.rootId
    }

    /** Resolves the real asset UUID for [item], unwrapping loaded `AT_LINK` items. */
    fun resolvePickerAssetId(state: InventoryState, item: InventoryItem): UUID? {
        val resolved = state.resolveItem(item)
        if (resolved.assetType == InventoryActionLogic.ASSET_LINK) return null
        return resolved.assetId?.takeIf { it != Llsd.NIL_UUID && !AvatarTextureSlots.isBomSentinel(it) }
    }

    /**
     * Resolves the user-facing display name for [item] in inventory pickers, preferring the
     * resolved `AT_LINK` target's name when non-blank and falling back to [item.name].
     */
    fun resolvePickerDisplayName(state: InventoryState, item: InventoryItem): String {
        val resolved = state.resolveItem(item)
        return resolved.name.ifBlank { item.name }
    }

    /**
     * Resolves folders and asset-type-filtered items for the modal inventory asset picker:
     * - Excludes Trash folders, trashed items, and `AT_LINK` items whose target resides in Trash.
     * - When [query] is blank, shows direct non-Trash child folders and matching items in [currentFolderId].
     * - When [query] is non-blank, searches across loaded items in the active root (My Inventory or Library)
     *   matching [assetType] and [query] against resolved target name/description with fallback to link metadata.
     */
    fun filterPickerEntries(
        state: InventoryState,
        currentFolderId: UUID,
        assetType: Int,
        query: String,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries {
        val trimmed = query.trim()
        val trashId = state.trashFolderId()
        val inLibrary = state.isLibraryFolder(currentFolderId)

        fun collectMatchingItems(
            source: List<InventoryItem>,
            needle: String?,
            checkLibraryItem: Boolean,
            outItems: ArrayList<InventoryItem>,
            resolvedNames: HashMap<UUID, String>,
        ) {
            for (i in 0 until source.size) {
                val item = source[i]
                if (checkLibraryItem && state.isLibraryItem(item) != inLibrary) continue
                if (state.isItemInTrash(item)) continue
                val resolved = state.resolveItem(item)
                if (state.isItemInTrash(resolved)) continue
                if (resolved.assetType == InventoryActionLogic.ASSET_LINK) continue
                if (state.effectiveAssetTypeForResolved(resolved) != assetType) continue
                val assetId = resolved.assetId
                if (assetId == null || assetId == Llsd.NIL_UUID || AvatarTextureSlots.isBomSentinel(assetId)) continue

                val displayName = if (resolved === item) item.name else resolved.name.ifBlank { item.name }
                if (needle != null) {
                    val displayDescription =
                        if (resolved === item) item.description else resolved.description.ifBlank { item.description }
                    if (!displayName.contains(needle, ignoreCase = true) &&
                        !displayDescription.contains(needle, ignoreCase = true)
                    ) {
                        continue
                    }
                }
                val _ = outItems.add(item)
                if (resolved !== item && displayName != item.name) {
                    resolvedNames[item.id] = displayName
                }
            }
        }

        fun sortPickerItems(
            items: ArrayList<InventoryItem>,
            resolvedNames: HashMap<UUID, String>,
        ) {
            if (items.size <= 1) return
            if (resolvedNames.isEmpty()) {
                items.sortWith(InventoryActionLogic.itemNameComparator(locale = locale))
            } else {
                val nameComparator = LocaleFormatters.stringComparator(locale = locale)
                items.sortWith { a, b ->
                    val nameA = resolvedNames[a.id] ?: a.name
                    val nameB = resolvedNames[b.id] ?: b.name
                    nameComparator.compare(nameA, nameB)
                }
            }
        }

        return if (trimmed.isEmpty()) {
            val folderItems = state.items[currentFolderId].orEmpty()
            val matchedItems = ArrayList<InventoryItem>(folderItems.size)
            val resolvedNames = HashMap<UUID, String>()
            collectMatchingItems(
                source = folderItems,
                needle = null,
                checkLibraryItem = false,
                outItems = matchedItems,
                resolvedNames = resolvedNames,
            )
            sortPickerItems(matchedItems, resolvedNames)
            InventoryVisibleEntries(
                isGlobalSearch = false,
                folders = InventoryActionLogic.directChildren(state, currentFolderId, locale).filterNot { folder ->
                    folder.id == trashId || state.isFolderInTrash(folder.id)
                },
                items = matchedItems,
            )
        } else {
            val matchingItems = ArrayList<InventoryItem>()
            val resolvedNames = HashMap<UUID, String>()
            for ((folderId, list) in state.items.entries) {
                if (folderId == trashId || state.isFolderInTrash(folderId)) continue
                if (state.isLibraryFolder(folderId) != inLibrary) continue
                val checkOrphanLibrary = folderId !in state.folders
                collectMatchingItems(
                    source = list,
                    needle = trimmed,
                    checkLibraryItem = checkOrphanLibrary,
                    outItems = matchingItems,
                    resolvedNames = resolvedNames,
                )
            }
            sortPickerItems(matchingItems, resolvedNames)
            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = emptyList(),
                items = matchingItems,
            )
        }
    }

    /** Runs [filterPickerEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun filterPickerEntriesOffMainThread(
        state: InventoryState,
        currentFolderId: UUID,
        assetType: Int,
        query: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries = withContext(dispatcher) {
        filterPickerEntries(
            state = state,
            currentFolderId = currentFolderId,
            assetType = assetType,
            query = query,
            locale = locale,
        )
    }

    /**
     * Builds an `assetId -> displayName` lookup map across all loaded non-Trash inventory items,
     * resolving each item at most once and preserving first-match-wins semantics.
     */
    fun buildAssetDisplayNameMap(state: InventoryState): Map<UUID, String> {
        if (state.items.isEmpty()) return emptyMap()
        val trashId = state.trashFolderId()
        val nameByAssetId = HashMap<UUID, String>()
        for ((folderId, list) in state.items.entries) {
            if (folderId == trashId || state.isFolderInTrash(folderId)) continue
            for (i in 0 until list.size) {
                val item = list[i]
                if (item.parentId != folderId && state.isItemInTrash(item)) continue
                val resolved = state.resolveItem(item)
                if (state.isItemInTrash(resolved)) continue
                if (resolved.assetType == InventoryActionLogic.ASSET_LINK) continue
                val resolvedId = resolved.assetId
                if (resolvedId == null || resolvedId == Llsd.NIL_UUID || AvatarTextureSlots.isBomSentinel(resolvedId)) continue
                if (resolvedId in nameByAssetId) continue
                val displayName = if (resolved === item) item.name else resolved.name.ifBlank { item.name }
                if (displayName.isNotBlank()) {
                    nameByAssetId[resolvedId] = displayName
                }
            }
        }
        return nameByAssetId
    }

    /** Runs [buildAssetDisplayNameMap] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun buildAssetDisplayNameMapOffMainThread(
        state: InventoryState,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Map<UUID, String> = withContext(dispatcher) {
        buildAssetDisplayNameMap(state)
    }

    /**
     * O(1) display-name lookup using a precomputed [assetDisplayNames] map, preserving
     * `"Blank Texture"` for [FaceAppearance.BLANK_ID] and `null` for `null` / [Llsd.NIL_UUID].
     */
    fun resolveAssetDisplayName(assetDisplayNames: Map<UUID, String>, assetId: UUID?): String? {
        if (assetId == null || assetId == Llsd.NIL_UUID || AvatarTextureSlots.isBomSentinel(assetId)) return null
        if (assetId == FaceAppearance.BLANK_ID) return "Blank Texture"
        return assetDisplayNames[assetId]
    }

    /** Looks up a loaded non-Trash inventory item's name by its resolved [assetId], or returns null. */
    fun resolveAssetDisplayName(state: InventoryState, assetId: UUID?): String? {
        if (assetId == null || assetId == Llsd.NIL_UUID || AvatarTextureSlots.isBomSentinel(assetId)) return null
        if (assetId == FaceAppearance.BLANK_ID) return "Blank Texture"
        val trashId = state.trashFolderId()
        for ((folderId, list) in state.items.entries) {
            if (folderId == trashId || state.isFolderInTrash(folderId)) continue
            for (i in 0 until list.size) {
                val item = list[i]
                if (item.parentId != folderId && state.isItemInTrash(item)) continue
                val resolved = state.resolveItem(item)
                if (state.isItemInTrash(resolved)) continue
                if (resolved.assetType == InventoryActionLogic.ASSET_LINK) continue
                val resolvedId = resolved.assetId?.takeIf { it != Llsd.NIL_UUID }
                if (resolvedId == assetId) {
                    val displayName = if (resolved === item) item.name else resolved.name.ifBlank { item.name }
                    return displayName.ifBlank { null }
                }
            }
        }
        return null
    }

    /** Captures legacy appearance parameters from [face] into an in-session clipboard snapshot. */
    fun copyFaceParameters(face: FaceAppearance): CopiedFaceParameters = BuildStudioTextureContracts.copyFaceParameters(face)

    /**
     * Pastes [clipboard] legacy appearance parameters onto [target], preserving [target]'s
     * `hasMedia`, `mediaReservedFlags`, and `materialId`.
     */
    fun pasteFaceParameters(
        target: FaceAppearance,
        clipboard: CopiedFaceParameters,
    ): FaceAppearance = target.copy(
        textureId = clipboard.textureId,
        color = floatArrayOf(
            clipboard.color.getOrNull(0) ?: 1f,
            clipboard.color.getOrNull(1) ?: 1f,
            clipboard.color.getOrNull(2) ?: 1f,
            clipboard.color.getOrNull(3) ?: 1f,
        ),
        repeatU = clipboard.repeatU,
        repeatV = clipboard.repeatV,
        offsetU = clipboard.offsetU,
        offsetV = clipboard.offsetV,
        rotation = clipboard.rotation,
        glow = clipboard.glow,
        fullbright = clipboard.fullbright,
        bumpiness = clipboard.bumpiness and FaceAppearance.TEM_BUMP_MASK,
        shininess = clipboard.shininess and FaceAppearance.TEM_SHINY_MASK,
        texGen = clipboard.texGen and FaceAppearance.TEM_TEX_GEN_MASK,
    )

    /**
     * Applies [updatedFace] to [entry] at [faceIdx] (single face when `faceIdx >= 0`, or All Faces
     * when `faceIdx < 0`). When applying to All Faces, each explicit face's `hasMedia`,
     * `mediaReservedFlags`, and `materialId` are preserved instead of wiped.
     */
    fun applyLegacyFaceToEntry(
        entry: TextureEntry,
        faceIdx: Int,
        updatedFace: FaceAppearance,
    ): TextureEntry {
        if (faceIdx >= 0) {
            return entry.withFace(faceIdx, updatedFace)
        }
        val params = copyFaceParameters(updatedFace)
        return pasteFaceParametersToEntry(entry, faceIdx = -1, clipboard = params)
    }

    /**
     * Pastes [clipboard] onto a single face (`faceIdx >= 0`) or All Faces (`faceIdx < 0`) of
     * [entry], preserving every target face's `hasMedia`, `mediaReservedFlags`, and `materialId`.
     */
    fun pasteFaceParametersToEntry(
        entry: TextureEntry,
        faceIdx: Int,
        clipboard: CopiedFaceParameters,
    ): TextureEntry {
        if (faceIdx >= 0) {
            return entry.withFace(faceIdx, pasteFaceParameters(entry.face(faceIdx), clipboard))
        }
        val newDefault = pasteFaceParameters(entry.default, clipboard)
        val preservedExplicit = LinkedHashMap<Int, FaceAppearance>()
        for (idx in entry.explicitFaces) {
            val updatedExplicit = pasteFaceParameters(entry.face(idx), clipboard)
            if (updatedExplicit != newDefault) {
                preservedExplicit[idx] = updatedExplicit
            }
        }
        return TextureEntry(newDefault, preservedExplicit)
    }

    /** Cycle-safe breadcrumb path from root down to [folderId]. */
    fun breadcrumbPath(state: InventoryState, folderId: UUID): List<InventoryFolder> {
        val path = ArrayList<InventoryFolder>()
        val visited = HashSet<UUID>()
        var cur: UUID? = folderId
        while (cur != null && visited.add(cur)) {
            val folder = state.folders[cur] ?: break
            path += folder
            cur = folder.parentId
        }
        path.reverse()
        return path
    }
}

/**
 * Target color space for a Build Studio color field when applying a sampled display-sRGB color.
 *
 * - [DISPLAY_SRGB] writes display-sRGB channels (`0f..1f`) directly (legacy prim face tint and point lights).
 * - [LINEAR_PBR] converts display-sRGB to linear RGB using IEC 61966-2-1 EOTF via [DynamicSH.srgbToLinear]
 *   before committing glTF PBR `baseColorFactor` or `emissiveFactor`.
 */
enum class ColorSamplingTarget {
    DISPLAY_SRGB,
    LINEAR_PBR,
}

/**
 * Display-sRGB color sampled from the 3D viewport or live camera (`0f..1f` per channel).
 */
data class SampledSrgbColor(
    val r: Float,
    val g: Float,
    val b: Float,
) {
    val red8: Int
        get() = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

    val green8: Int
        get() = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

    val blue8: Int
        get() = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

    fun toArgbInt(): Int = (0xFF shl 24) or (red8 shl 16) or (green8 shl 8) or blue8

    fun toHexString(): String = buildString(7) {
        append('#')
        appendHexByte(red8)
        appendHexByte(green8)
        appendHexByte(blue8)
    }

    companion object {
        val WHITE = SampledSrgbColor(1f, 1f, 1f)
        private val HEX_DIGITS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'A', 'B', 'C', 'D', 'E', 'F',
        )

        fun fromArgb(argb: Int): SampledSrgbColor = SampledSrgbColor(
            r = ((argb ushr 16) and 0xFF) / 255f,
            g = ((argb ushr 8) and 0xFF) / 255f,
            b = (argb and 0xFF) / 255f,
        )

        fun fromRgb8(r: Int, g: Int, b: Int): SampledSrgbColor = SampledSrgbColor(
            r = r.coerceIn(0, 255) / 255f,
            g = g.coerceIn(0, 255) / 255f,
            b = b.coerceIn(0, 255) / 255f,
        )

        private fun StringBuilder.appendHexByte(value: Int) {
            val clamped = value.coerceIn(0, 255)
            append(HEX_DIGITS[(clamped ushr 4) and 0xF])
            append(HEX_DIGITS[clamped and 0xF])
        }
    }
}

/**
 * Snapshot produced on a background executor from a single CameraX [ImageProxy] frame.
 */
data class CameraColorFrameSample(
    val centerColor: SampledSrgbColor,
    val gridArgbSamples: IntArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraColorFrameSample) return false
        return centerColor == other.centerColor && gridArgbSamples.contentEquals(other.gridArgbSamples)
    }

    override fun hashCode(): Int = 31 * centerColor.hashCode() + gridArgbSamples.contentHashCode()
}

/**
 * Session-scoped store for recently sampled Build Studio color swatches (up to [MAX_RECENT_SWATCHES]).
 */
object BuildStudioRecentSwatchSession {
    const val MAX_RECENT_SWATCHES = 8

    private val _swatches = MutableStateFlow<List<SampledSrgbColor>>(emptyList())
    val swatches: StateFlow<List<SampledSrgbColor>> = _swatches.asStateFlow()

    fun record(color: SampledSrgbColor) {
        _swatches.update { current ->
            BuildStudioColorSamplerLogic.addRecentSwatch(
                existing = current,
                added = color,
                maxCount = MAX_RECENT_SWATCHES,
            )
        }
    }

    fun clear() {
        _swatches.value = emptyList()
    }
}

/**
 * Shared callbacks and recent swatches wired from `BuildStudioSheet` into `PbrColorCard`
 * across legacy face tint, PBR base/emissive colors, and point-light color.
 */
class BuildStudioColorSamplerState(
    val recentSwatches: List<SampledSrgbColor>,
    val canSampleViewport: Boolean,
    val onRequestViewportSample: (target: ColorSamplingTarget, onPicked: (SampledSrgbColor) -> Unit) -> Unit,
    val onRequestCameraSample: (target: ColorSamplingTarget, onPicked: (SampledSrgbColor) -> Unit) -> Unit,
    val onRecordRecentSwatch: (SampledSrgbColor) -> Unit,
)

/**
 * Pure JVM color-sampling, color-space conversion, palette extraction, and swatch management logic.
 */
object BuildStudioColorSamplerLogic {
    const val MAX_RECENT_SWATCHES = BuildStudioRecentSwatchSession.MAX_RECENT_SWATCHES
    const val MAX_DOMINANT_PALETTE_SWATCHES = 5

    /**
     * Converts a sampled display-sRGB [color] into the target color space as a 3-element `[r, g, b]` array.
     */
    fun convertForTarget(color: SampledSrgbColor, target: ColorSamplingTarget): FloatArray {
        val r = color.r.coerceIn(0f, 1f)
        val g = color.g.coerceIn(0f, 1f)
        val b = color.b.coerceIn(0f, 1f)
        return when (target) {
            ColorSamplingTarget.DISPLAY_SRGB -> floatArrayOf(r, g, b)

            ColorSamplingTarget.LINEAR_PBR -> floatArrayOf(
                DynamicSH.srgbToLinear(r.toDouble()).toFloat(),
                DynamicSH.srgbToLinear(g.toDouble()).toFloat(),
                DynamicSH.srgbToLinear(b.toDouble()).toFloat(),
            )
        }
    }

    /**
     * Averages a 3x3 neighborhood around `(centerX, centerY)` in an ARGB pixel buffer, clamping
     * out-of-bounds coordinates to the image edges.
     */
    fun sample3x3Average(
        pixels: IntArray,
        width: Int,
        height: Int,
        centerX: Int,
        centerY: Int,
    ): SampledSrgbColor {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return SampledSrgbColor.WHITE
        }
        val cx = centerX.coerceIn(0, width - 1)
        val cy = centerY.coerceIn(0, height - 1)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        for (dy in -1..1) {
            val y = (cy + dy).coerceIn(0, height - 1)
            val rowOffset = y * width
            for (dx in -1..1) {
                val x = (cx + dx).coerceIn(0, width - 1)
                val argb = pixels[rowOffset + x]
                sumR += (argb ushr 16) and 0xFF
                sumG += (argb ushr 8) and 0xFF
                sumB += argb and 0xFF
                count++
            }
        }
        if (count == 0) return SampledSrgbColor.WHITE
        val avgR = (sumR.toFloat() / count / 255f).coerceIn(0f, 1f)
        val avgG = (sumG.toFloat() / count / 255f).coerceIn(0f, 1f)
        val avgB = (sumB.toFloat() / count / 255f).coerceIn(0f, 1f)
        return SampledSrgbColor(avgR, avgG, avgB)
    }

    /**
     * Averages a 3x3 pixel neighborhood around normalized coordinates `(normX, normY)` in `0f..1f`
     * on an `ARGB_8888` [bitmap].
     */
    fun sampleBitmap3x3Average(
        bitmap: Bitmap,
        normX: Float,
        normY: Float,
    ): SampledSrgbColor {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return SampledSrgbColor.WHITE
        }
        val w = bitmap.width
        val h = bitmap.height
        val cx = (normX.coerceIn(0f, 1f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
        val cy = (normY.coerceIn(0f, 1f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        for (dy in -1..1) {
            val y = (cy + dy).coerceIn(0, h - 1)
            for (dx in -1..1) {
                val x = (cx + dx).coerceIn(0, w - 1)
                val argb = bitmap[x, y]
                sumR += (argb ushr 16) and 0xFF
                sumG += (argb ushr 8) and 0xFF
                sumB += argb and 0xFF
                count++
            }
        }
        if (count == 0) return SampledSrgbColor.WHITE
        return SampledSrgbColor(
            r = (sumR.toFloat() / count / 255f).coerceIn(0f, 1f),
            g = (sumG.toFloat() / count / 255f).coerceIn(0f, 1f),
            b = (sumB.toFloat() / count / 255f).coerceIn(0f, 1f),
        )
    }

    /**
     * Converts BT.601 YUV (0..255) to packed ARGB_8888 sRGB.
     */
    fun yuvToArgb(y: Int, u: Int, v: Int): Int {
        val yf = y.coerceIn(0, 255)
        val uf = u.coerceIn(0, 255) - 128
        val vf = v.coerceIn(0, 255) - 128
        val r = (yf + 1.402f * vf).roundToInt().coerceIn(0, 255)
        val g = (yf - 0.344136f * uf - 0.714136f * vf).roundToInt().coerceIn(0, 255)
        val b = (yf + 1.772f * uf).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Extracts up to [maxSwatches] distinct dominant colors from packed ARGB [argbSamples]
     * using deterministic 4-bit-per-channel color bucketing and perceptual separation filtering.
     */
    fun extractDominantPalette(
        argbSamples: IntArray,
        maxSwatches: Int = MAX_DOMINANT_PALETTE_SWATCHES,
        minChannelDistance: Int = 28,
    ): List<SampledSrgbColor> {
        if (argbSamples.isEmpty() || maxSwatches <= 0) return emptyList()
        data class Bucket(var count: Int = 0, var sumR: Long = 0, var sumG: Long = 0, var sumB: Long = 0)
        val buckets = HashMap<Int, Bucket>(64)
        for (argb in argbSamples) {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            // Quantize to 4 bits per channel (4096 possible buckets)
            val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            val bucket = buckets.getOrPut(key) { Bucket() }
            bucket.count++
            bucket.sumR += r
            bucket.sumG += g
            bucket.sumB += b
        }
        val ranked = buckets.values
            .sortedWith(
                compareByDescending<Bucket> { it.count }
                    .thenByDescending { it.sumR + it.sumG + it.sumB },
            )
            .map { bucket ->
                SampledSrgbColor.fromRgb8(
                    r = (bucket.sumR / bucket.count).toInt(),
                    g = (bucket.sumG / bucket.count).toInt(),
                    b = (bucket.sumB / bucket.count).toInt(),
                )
            }

        val selected = mutableListOf<SampledSrgbColor>()
        for (candidate in ranked) {
            if (selected.size >= maxSwatches) break
            val tooClose = selected.any { existing ->
                maxOf(
                    abs(existing.red8 - candidate.red8),
                    abs(existing.green8 - candidate.green8),
                    abs(existing.blue8 - candidate.blue8),
                ) < minChannelDistance
            }
            if (!tooClose) {
                selected.add(candidate)
            }
        }
        // If all samples were very close in color, still return at least the top dominant swatch
        if (selected.isEmpty() && ranked.isNotEmpty()) {
            selected.add(ranked.first())
        }
        return selected
    }

    /**
     * Prepends [added] to [existing] recent swatches, deduplicating by 8-bit sRGB value and
     * capping the list to [maxCount] entries (most-recently-used first).
     */
    fun addRecentSwatch(
        existing: List<SampledSrgbColor>,
        added: SampledSrgbColor,
        maxCount: Int = MAX_RECENT_SWATCHES,
    ): List<SampledSrgbColor> {
        if (maxCount <= 0) return emptyList()
        val normalized = SampledSrgbColor.fromRgb8(added.red8, added.green8, added.blue8)
        val key = normalized.toArgbInt()
        val deduped = existing.filterNot { it.toArgbInt() == key }
        return (listOf(normalized) + deduped).take(maxCount)
    }
}
