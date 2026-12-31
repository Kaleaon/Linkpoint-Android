package app.linkpoint.viewer.ui

import android.text.TextUtils
import android.view.View
import java.util.Locale

private const val LTR_ARROW: String = "→"
private const val RTL_ARROW: String = "←"

private fun directionalArrow(locale: Locale = Locale.getDefault()): String {
    val isRtl = runCatching {
        TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL
    }.getOrDefault(false)
    return if (isRtl) RTL_ARROW else LTR_ARROW
}

/** Categories supported by the Local Asset Upload Studio. */
enum class UploadAssetKind(
    val shortLabel: String,
    private val rawTitle: String,
    val extensionsLabel: String,
    val hint: String,
    val defaultFolderType: Int,
    val defaultFolderLabel: String,
    val usesDynamicFeeQuote: Boolean = false,
) {
    MESH(
        shortLabel = "3D Mesh",
        rawTitle = "3D Mesh (.dae %s glTF 2.0 / LLMesh)",
        extensionsLabel = ".dae, .glb, .gltf",
        hint = "Collada (.dae) models are converted to glTF 2.0 (.glb) and packaged with High/Medium/Low/Lowest LODs and a convex physics hull before requesting a server fee quote.",
        defaultFolderType = 6,
        defaultFolderLabel = "Objects",
        usesDynamicFeeQuote = true,
    ),
    IMAGE(
        shortLabel = "Image",
        rawTitle = "Texture / Image (.j2c)",
        extensionsLabel = ".png, .jpg, .webp, .j2c, .j2k",
        hint = "Select via zero-permission Android Photo Picker or Document Picker. Images are resized to power-of-two dimensions (≤ 1024 px) and encoded to JPEG2000 (.j2c) with lossless alpha.",
        defaultFolderType = 0,
        defaultFolderLabel = "Textures",
    ),
    ANIMATION(
        shortLabel = "Animation",
        rawTitle = "Avatar Animation (.anim / .bvh)",
        extensionsLabel = ".anim, .bvh",
        hint = "Biovision Hierarchy (.bvh) clips are serialized on-device to Second Life binary .anim v1.0 with configurable priority and looping (60s max).",
        defaultFolderType = 20,
        defaultFolderLabel = "Animations",
    ),
    SOUND(
        shortLabel = "Sound",
        rawTitle = "Audio Clip (.wav %s Vorbis)",
        extensionsLabel = ".wav, .ogg",
        hint = "PCM .wav clips are normalized to 44.1 kHz mono and transcoded to Ogg Vorbis on-device (30s max on Second Life / OpenSim).",
        defaultFolderType = 1,
        defaultFolderLabel = "Sounds",
    ),
    MATERIAL(
        shortLabel = "Material",
        rawTitle = "PBR Material (glTF)",
        extensionsLabel = ".gltf, .json",
        hint = "glTF 2.0 PBR Metallic-Roughness material JSON asset (AT_MATERIAL = 57) for prims and meshes.",
        defaultFolderType = 57,
        defaultFolderLabel = "Materials",
    ),
    TEXT(
        shortLabel = "Notecard / Script",
        rawTitle = "Notecard or Script (LSL / SLua)",
        extensionsLabel = ".txt, .lsl, .luau, .slua",
        hint = "Plain UTF-8 text uploaded as a Notecard (.txt), LSL script (.lsl), or SLua/Luau script (.luau, .slua).",
        defaultFolderType = 7,
        defaultFolderLabel = "Notecards / Scripts",
    ),
    ;

    val title: String
        get() = if ("%s" in rawTitle) rawTitle.replace("%s", directionalArrow()) else rawTitle
}

/** Explicit stages of the Collada (.dae) -> glTF 2.0 -> Multi-LOD LLMesh pipeline. */
enum class MeshConversionStage {
    NO_FILE,
    COLLADA_LOADED_PENDING_CONVERSION,
    CONVERTING_COLLADA_TO_GLTF,
    GLTF_READY,
    DIRECT_GLTF_READY,
    CONVERSION_FAILED,
}

/** Typed validation warnings produced during local sound or animation pre-flight inspection. */
sealed interface UploadValidationIssue {
    data class SoundUnsupportedSampleRate(val sampleRateHz: Int) : UploadValidationIssue
    data object SoundZeroDuration : UploadValidationIssue
    data class SoundTooLong(val durationSec: Float) : UploadValidationIssue
    data class SoundInvalidOgg(val detail: String? = null) : UploadValidationIssue
    data class SoundNonPcmWav(val audioFormat: Int) : UploadValidationIssue
    data object SoundUnrecognizedHeader : UploadValidationIssue
    data class AnimationBvhEncodeFailed(val detail: String? = null) : UploadValidationIssue
    data object AnimationInvalidBinaryHeader : UploadValidationIssue
    data object AnimationTooSmall : UploadValidationIssue
    data class Custom(val detail: String) : UploadValidationIssue
}

/** Typed format descriptor produced during local sound pre-flight inspection. */
sealed interface SoundFormatDescriptor {
    data object OggVorbis : SoundFormatDescriptor
    data object RiffWaveToOggVorbis : SoundFormatDescriptor
    data object RiffWave : SoundFormatDescriptor
    data class Unknown(val fallbackLabel: String) : SoundFormatDescriptor
}

/** Typed format descriptor produced during local animation pre-flight inspection. */
sealed interface AnimationFormatDescriptor {
    data object BvhToSlBinary : AnimationFormatDescriptor
    data object BiovisionHierarchy : AnimationFormatDescriptor
    data class SlBinary(val version: Int, val subVersion: Int) : AnimationFormatDescriptor
    data object AnimationBinary : AnimationFormatDescriptor
    data object GenericAnimation : AnimationFormatDescriptor
    data class Custom(val fallbackLabel: String) : AnimationFormatDescriptor
}

/** Typed failure reasons for upload fee quoting and upload submission. */
sealed interface UploadQuoteFailureReason {
    data class QuoteFetchFailed(val detail: String? = null) : UploadQuoteFailureReason
    data class QuoteExpired(val detail: String? = null) : UploadQuoteFailureReason
    data class UploadFailed(val detail: String? = null) : UploadQuoteFailureReason
}
