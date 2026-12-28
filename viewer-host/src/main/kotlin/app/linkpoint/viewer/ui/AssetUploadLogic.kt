package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.OggInfo
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.model.UploadQuoteExpiredException
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.scene.BvhToAnimEncoder
import app.linkpoint.core.scene.ColladaConversionResult
import app.linkpoint.core.scene.ColladaToGltfConverter
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.InboundShareParser
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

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
        get() = if ("%s" in rawTitle) rawTitle.replace("%s", LocaleFormatters.directionalArrow()) else rawTitle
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

/** Lifecycle state of server-side `NewFileAgentInventory` fee quoting & payment confirmation. */
sealed class UploadQuoteState {
    data object Idle : UploadQuoteState()
    data object Quoting : UploadQuoteState()
    data class Quoted(val quote: AssetUploadQuote) : UploadQuoteState()
    data class Confirming(val quote: AssetUploadQuote) : UploadQuoteState()
    data class Uploading(val quote: AssetUploadQuote) : UploadQuoteState()
    data class Expired(
        val message: String,
        val reason: UploadQuoteFailureReason = UploadQuoteFailureReason.QuoteExpired(message.takeIf { it.isNotBlank() }),
    ) : UploadQuoteState()

    data class Failed(
        val message: String,
        val reason: UploadQuoteFailureReason = UploadQuoteFailureReason.QuoteFetchFailed(message.takeIf { it.isNotBlank() }),
    ) : UploadQuoteState()
}

/** Lifecycle state of a single entry in the multi-asset bulk upload queue. */
enum class BulkUploadItemStatus {
    PREPARING,
    READY,
    SKIPPED,
    QUOTING,
    QUOTED,
    UPLOADING,
    UPLOADED,
    FAILED,
}

/** Typed item in the multi-asset bulk upload queue supporting images, sounds, animations, materials, and text. */
data class BulkUploadItem(
    val id: Int,
    val sourceUri: String,
    val stagedFilePath: String? = null,
    val spooledPayloadPath: String? = null,
    val encodedByteSize: Long = 0L,
    val fileName: String,
    val assetName: String,
    val kind: UploadAssetKind? = null,
    val status: BulkUploadItemStatus = BulkUploadItemStatus.PREPARING,
    val skipReason: String? = null,
    val userSkipped: Boolean = false,
    val inspection: AssetInspection? = null,
    val payloadBytes: ByteArray? = null,
    val quote: AssetUploadQuote? = null,
    val uploadedAssetId: UUID? = null,
    val errorMessage: String? = null,
) {
    /** True when this item has a non-empty encoded payload either spooled to disk or held in memory. */
    val hasPayload: Boolean
        get() = (!spooledPayloadPath.isNullOrBlank() && encodedByteSize > 0L) ||
            (payloadBytes != null && payloadBytes.isNotEmpty())

    /** True when the file is a supported non-mesh asset with a valid encoded payload and no blocking skip reason. */
    val isCompatible: Boolean
        get() = kind != null &&
            kind != UploadAssetKind.MESH &&
            skipReason == null &&
            !userSkipped &&
            status != BulkUploadItemStatus.SKIPPED &&
            hasPayload

    /** True when this item is compatible and has not yet been uploaded in the current session. */
    val isUploadableNow: Boolean
        get() = isCompatible && status != BulkUploadItemStatus.UPLOADED
}

/** Aggregated counts and fee totals for the active bulk upload queue. */
data class BulkQueueSummary(
    val totalCount: Int,
    val compatibleCount: Int,
    val skippedCount: Int,
    val uploadedCount: Int,
    val failedCount: Int,
    val preparingCount: Int,
    val quotedCount: Int,
    val totalQuotedFeeLinden: Int?,
    val typeCounts: Map<UploadAssetKind, Int>,
)

/** Lifecycle state of batch `NewFileAgentInventory` step-1 quoting and sequential bulk upload. */
sealed class BatchUploadQuoteState {
    data object Idle : BatchUploadQuoteState()
    data class Quoting(val completed: Int, val total: Int) : BatchUploadQuoteState()
    data class Quoted(
        val itemQuotes: Map<Int, AssetUploadQuote>,
        val totalPriceLinden: Int,
        val compatibleCount: Int,
    ) : BatchUploadQuoteState()

    data class Confirming(
        val itemQuotes: Map<Int, AssetUploadQuote>,
        val totalPriceLinden: Int,
        val compatibleCount: Int,
    ) : BatchUploadQuoteState()

    data class Uploading(
        val completed: Int,
        val total: Int,
        val currentItemName: String?,
        val succeededCount: Int,
        val failedCount: Int,
    ) : BatchUploadQuoteState()

    data class Completed(
        val succeededCount: Int,
        val failedCount: Int,
        val skippedCount: Int,
    ) : BatchUploadQuoteState()

    data class Failed(
        val message: String,
        val reason: UploadQuoteFailureReason = UploadQuoteFailureReason.QuoteFetchFailed(message.takeIf { it.isNotBlank() }),
    ) : BatchUploadQuoteState()
}

/** Format-specific pre-flight inspection metadata displayed before requesting a quote and confirming upload. */
sealed class AssetInspection {
    data class Mesh(
        val isColladaSource: Boolean,
        val conversionResult: ColladaConversionResult?,
        val parsedModel: MeshUploadEncoder.ParsedModel,
        val glbBytes: ByteArray?,
        val llMeshBytes: ByteArray,
        val lodPackage: MeshUploadEncoder.EncodedMeshPackage,
        val diagnostics: MeshAssetDiagnosticReport,
        val meshUploadOptions: MeshUploadOptions = MeshUploadOptions(),
        val embeddedTextures: List<ByteArray> = emptyList(),
        val transcodedEmbeddedTextures: List<ByteArray>? = null,
        val quotedAssetResourcesXml: ByteArray? = null,
    ) : AssetInspection()

    data class Image(
        val formatLabel: String,
        val widthPx: Int,
        val heightPx: Int,
        val byteSize: Int,
        val isPowerOfTwo: Boolean,
        val encodedJ2cBytes: ByteArray? = null,
        val encodedWidthPx: Int = widthPx,
        val encodedHeightPx: Int = heightPx,
        val hasAlpha: Boolean = false,
        val wasResizedForPot: Boolean = false,
    ) : AssetInspection()

    data class Animation(
        val formatLabel: String,
        val jointCount: Int?,
        val frameCount: Int?,
        val durationSec: Float?,
        val priority: Int?,
        val warning: String?,
        val byteSize: Int,
        val isBvhSource: Boolean = false,
        val loop: Boolean = false,
        val encodedAnimBytes: ByteArray? = null,
        val warningIssue: UploadValidationIssue? = warning?.let { UploadValidationIssue.Custom(it) },
        val formatDescriptor: AnimationFormatDescriptor = AnimationFormatDescriptor.Custom(formatLabel),
    ) : AssetInspection()

    data class Sound(
        val formatLabel: String,
        val channels: Int?,
        val sampleRateHz: Int?,
        val bitsPerSample: Int?,
        val durationSec: Float?,
        val warning: String?,
        val byteSize: Int,
        val encodedVorbisBytes: ByteArray? = null,
        val wasTranscoded: Boolean = false,
        val isGridUploadable: Boolean = encodedVorbisBytes?.isNotEmpty() == true && warning == null,
        val warningIssue: UploadValidationIssue? = warning?.let { UploadValidationIssue.Custom(it) },
        val formatDescriptor: SoundFormatDescriptor = SoundFormatDescriptor.Unknown(formatLabel),
    ) : AssetInspection()

    data class Material(
        val parsed: GltfMaterial,
        val byteSize: Int,
    ) : AssetInspection()

    data class Text(
        val isLslScript: Boolean,
        val isSluaScript: Boolean = false,
        val lineCount: Int,
        val charCount: Int,
        val previewSnippet: String,
        val byteSize: Int,
    ) : AssetInspection() {
        val isScript: Boolean get() = isLslScript || isSluaScript
    }
}

/** Result of reading a stream with a strict upper byte limit. */
sealed class BoundedReadResult {
    data class Success(val bytes: ByteArray) : BoundedReadResult()
    data class TooLarge(val maxBytes: Long) : BoundedReadResult()
    data object Empty : BoundedReadResult()
}

/** Thrown by [BoundedInputStream] when a stream exceeds its configured maximum byte limit. */
class AssetTooLargeStreamException(
    val maxBytes: Long,
) : IOException("File exceeds maximum allowed upload size of $maxBytes bytes.")

/**
 * [FilterInputStream] that enforces a strict [maxBytes] cap during streaming reads (such as
 * `BitmapFactory.decodeStream`), stopping immediately once the limit is exceeded so callers
 * never read unbounded streams when `OpenableColumns.SIZE` is unavailable (`-1` or `null`).
 */
class BoundedInputStream(
    delegate: InputStream,
    private val maxBytes: Long,
) : FilterInputStream(delegate) {
    init {
        require(maxBytes > 0L) { "maxBytes must be positive ($maxBytes)" }
    }

    var bytesRead: Long = 0L
        private set

    var exceeded: Boolean = false
        private set

    override fun read(): Int {
        if (exceeded) throw AssetTooLargeStreamException(maxBytes)
        val value = super.read()
        if (value >= 0) {
            bytesRead++
            if (bytesRead > maxBytes) {
                exceeded = true
                throw AssetTooLargeStreamException(maxBytes)
            }
        }
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (exceeded) throw AssetTooLargeStreamException(maxBytes)
        if (len == 0) return 0
        val remaining = maxBytes - bytesRead
        val toRead = if (remaining <= 0L) 1 else minOf(len.toLong(), remaining + 1L).toInt()
        val count = super.read(b, off, toRead)
        if (count > 0) {
            bytesRead += count
            if (bytesRead > maxBytes) {
                exceeded = true
                throw AssetTooLargeStreamException(maxBytes)
            }
        }
        return count
    }
}

/**
 * Pure, JVM-testable rules for local asset type detection, on-device asset encoding
 * (multi-LOD `LLMesh`, `.j2c`, BVH -> `.anim`, WAV -> Vorbis), SL permission bitmasks,
 * server fee quote gating, and balance formatting.
 */
object AssetUploadLogic {

    const val PERM_TRANSFER = 0x00002000
    const val PERM_MODIFY = 0x00004000
    const val PERM_COPY = 0x00008000
    const val PERM_MOVE = 0x00080000

    const val UNKNOWN_PLACEHOLDER = "—"

    const val MAX_IMAGE_INGESTION_BYTES: Long = InboundShareParser.MAX_SHARED_IMAGE_BYTES
    const val MAX_MESH_INGESTION_BYTES: Long = DeviceTierDefaults.DEFAULT_UPLOAD_MAX_MESH_BYTES
    const val MAX_ANIMATION_INGESTION_BYTES: Long = DeviceTierDefaults.DEFAULT_UPLOAD_MAX_ANIMATION_BYTES
    const val MAX_SOUND_INGESTION_BYTES: Long = DeviceTierDefaults.DEFAULT_UPLOAD_MAX_SOUND_BYTES
    const val MAX_MATERIAL_INGESTION_BYTES: Long = DeviceTierDefaults.DEFAULT_UPLOAD_MAX_MATERIAL_BYTES
    const val MAX_TEXT_INGESTION_BYTES: Long = DeviceTierDefaults.DEFAULT_UPLOAD_MAX_TEXT_BYTES
    const val MAX_ANY_INGESTION_BYTES: Long = MAX_MESH_INGESTION_BYTES

    const val HEADER_SNIFF_MAX_BYTES: Int = 4096
    private const val STREAM_READ_BUFFER_SIZE: Int = 16 * 1024

    /** Maximum permitted raw file byte size for on-device ingestion of [kind] on [deviceTier]. */
    fun maxIngestionBytes(
        kind: UploadAssetKind,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Long = maxIngestionBytes(kind, DeviceTierDefaults.forTier(deviceTier))

    /** Maximum permitted raw file byte size for on-device ingestion of [kind] using [tierDefaults]. */
    fun maxIngestionBytes(
        kind: UploadAssetKind,
        tierDefaults: DeviceTierDefaults,
    ): Long = when (kind) {
        UploadAssetKind.MESH -> tierDefaults.uploadMaxMeshBytes
        UploadAssetKind.IMAGE -> tierDefaults.uploadMaxImageBytes
        UploadAssetKind.ANIMATION -> tierDefaults.uploadMaxAnimationBytes
        UploadAssetKind.SOUND -> tierDefaults.uploadMaxSoundBytes
        UploadAssetKind.MATERIAL -> tierDefaults.uploadMaxMaterialBytes
        UploadAssetKind.TEXT -> tierDefaults.uploadMaxTextBytes
    }

    /** Highest single-asset ingestion byte limit across all asset kinds for [deviceTier]. */
    fun maxAnyIngestionBytes(deviceTier: DeviceTier = DeviceTier.STANDARD): Long = UploadAssetKind.entries.maxOf { kind ->
        maxIngestionBytes(kind, deviceTier)
    }

    /** Format a clear user-facing error message when a picked file exceeds [maxBytes]. */
    fun formatTooLargeError(
        kind: UploadAssetKind,
        maxBytes: Long,
        locale: Locale = Locale.getDefault(),
    ): String {
        val limitLabel = formatByteSize(maxBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), locale = locale)
        return "${kind.shortLabel} file exceeds the $limitLabel upload limit."
    }

    /**
     * Read at most [maxHeaderBytes] leading bytes from [input] for format sniffing without
     * loading the full payload into heap memory.
     */
    fun readHeaderBytes(
        input: InputStream,
        maxHeaderBytes: Int = HEADER_SNIFF_MAX_BYTES,
    ): ByteArray {
        require(maxHeaderBytes > 0) { "maxHeaderBytes must be positive ($maxHeaderBytes)" }
        val out = ByteArrayOutputStream(minOf(maxHeaderBytes, 256))
        val buffer = ByteArray(minOf(maxHeaderBytes, 1024))
        var remaining = maxHeaderBytes
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    /**
     * Read [input] in chunks while enforcing a strict [maxBytes] upper bound.
     * Stops immediately once total bytes exceed [maxBytes] without reading the rest of the stream.
     */
    fun readStreamBounded(
        input: InputStream,
        maxBytes: Long,
        prefix: ByteArray = ByteArray(0),
    ): BoundedReadResult {
        require(maxBytes > 0L) { "maxBytes must be positive ($maxBytes)" }
        if (prefix.size.toLong() > maxBytes) {
            return BoundedReadResult.TooLarge(maxBytes = maxBytes)
        }
        val out = ByteArrayOutputStream(prefix.size.coerceAtLeast(1024))
        var totalBytes = 0L
        if (prefix.isNotEmpty()) {
            out.write(prefix)
            totalBytes = prefix.size.toLong()
        }
        val buffer = ByteArray(STREAM_READ_BUFFER_SIZE)
        while (true) {
            val remaining = maxBytes - totalBytes
            val toRead = if (remaining <= 0L) 1 else minOf(buffer.size.toLong(), remaining + 1L).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            totalBytes += read
            if (totalBytes > maxBytes) {
                return BoundedReadResult.TooLarge(maxBytes = maxBytes)
            }
            out.write(buffer, 0, read)
        }
        if (totalBytes <= 0L) return BoundedReadResult.Empty
        return BoundedReadResult.Success(out.toByteArray())
    }

    /**
     * Compute a power-of-two `BitmapFactory.Options.inSampleSize` so that both decoded dimensions
     * stay at or below [maxDimension] (defaulting to [J2kEncoder.SL_MAX_TEXTURE_DIMENSION] = 1024 px).
     */
    fun computeDecodeSampleSize(
        widthPx: Int,
        heightPx: Int,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
    ): Int {
        if (widthPx <= 0 || heightPx <= 0 || maxDimension <= 0) return 1
        var sampleSize = 1
        while (widthPx / sampleSize > maxDimension || heightPx / sampleSize > maxDimension) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /** True when [headerBytes] begins with the raw ISO 15444-1 JPEG2000 codestream SOC marker (`0xFF 0x4F`). */
    fun isRawJ2cHeader(headerBytes: ByteArray): Boolean = MeshUploadEncoder.isJpeg2000Codestream(headerBytes)

    /** Detect a display format label from leading [headerBytes] (at least 12 bytes) and [fileName]. */
    fun detectImageFormatLabel(headerBytes: ByteArray, fileName: String): String {
        val lower = fileName.lowercase(Locale.ROOT)
        return when {
            headerBytes.size >= 4 && headerBytes[0] == 0x89.toByte() && headerBytes[1] == 0x50.toByte() -> "PNG"

            headerBytes.size >= 3 && headerBytes[0] == 0xFF.toByte() && headerBytes[1] == 0xD8.toByte() -> "JPEG"

            headerBytes.size >= 12 && String(headerBytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(headerBytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "WebP"

            isRawJ2cHeader(headerBytes) -> "JPEG 2000 (.j2c)"

            lower.endsWith(".tga") -> "TGA"

            lower.endsWith(".j2k") || lower.endsWith(".j2c") || lower.endsWith(".jp2") -> "JPEG 2000"

            else -> fileName.substringAfterLast('.', "IMAGE").uppercase(Locale.ROOT)
        }
    }

    /** Format a Linden Dollar amount, rendering unknown/unquoted amounts as `—` (never synthetic L$10). */
    fun formatLindenOrPlaceholder(
        amount: Int?,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (amount == null) return UNKNOWN_PLACEHOLDER
        return LocaleFormatters.formatLinden(amount, locale = locale)
    }

    /** Compute remaining L$ balance after a quoted upload, or null when either value is unknown. */
    fun remainingBalance(balanceLinden: Int?, quote: AssetUploadQuote?): Int? {
        if (balanceLinden == null || quote == null) return null
        return balanceLinden - quote.uploadPrice
    }

    /** Compute L$ shortfall when the quoted fee exceeds the live balance, or 0 otherwise. */
    fun balanceShortfall(balanceLinden: Int?, quote: AssetUploadQuote?): Int {
        if (balanceLinden == null || quote == null) return 0
        return (quote.uploadPrice - balanceLinden).coerceAtLeast(0)
    }

    /** Compute standard Second Life `next_owner_mask` from Modify / Copy / Transfer toggles. */
    fun nextOwnerPermissionsMask(
        modify: Boolean,
        copy: Boolean,
        transfer: Boolean,
    ): Int {
        // SL enforces at least Copy OR Transfer on next-owner permissions; fall back to Transfer if both off.
        val effectiveCopy = copy
        val effectiveTransfer = if (!copy && !transfer) true else transfer
        var mask = PERM_MOVE
        if (modify) mask = mask or PERM_MODIFY
        if (effectiveCopy) mask = mask or PERM_COPY
        if (effectiveTransfer) mask = mask or PERM_TRANSFER
        return mask
    }

    /** True when the file is a Collada `.dae` source (by extension or XML `<COLLADA` tag). */
    fun isColladaSource(fileName: String, bytes: ByteArray): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        if (lower.endsWith(".dae")) return true
        if (bytes.size < 16) return false
        val head = bytes.copyOfRange(0, minOf(bytes.size, 512)).toString(Charsets.UTF_8)
        return head.contains("<COLLADA", ignoreCase = true)
    }

    /** Auto-detect the best [UploadAssetKind] from file name and leading magic bytes, or null if unsupported. */
    fun detectKindOrNull(fileName: String, bytes: ByteArray): UploadAssetKind? {
        val lower = fileName.lowercase(Locale.ROOT)
        if (isColladaSource(fileName, bytes)) return UploadAssetKind.MESH
        if (lower.endsWith(".glb")) return UploadAssetKind.MESH
        if (bytes.size >= 4 &&
            bytes[0] == 0x67.toByte() && bytes[1] == 0x6C.toByte() &&
            bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()
        ) {
            return UploadAssetKind.MESH
        }
        if (lower.endsWith(".gltf")) {
            val head = bytes.copyOfRange(0, minOf(bytes.size, 4096)).toString(Charsets.UTF_8)
            return if (head.contains("\"meshes\"")) UploadAssetKind.MESH else UploadAssetKind.MATERIAL
        }
        if (lower.endsWith(".json")) {
            val head = bytes.copyOfRange(0, minOf(bytes.size, 2048)).toString(Charsets.UTF_8)
            if (head.contains("pbrMetallicRoughness") || head.contains("\"materials\"")) {
                return UploadAssetKind.MATERIAL
            }
            return null
        }
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".tga") || lower.endsWith(".j2k") ||
            lower.endsWith(".j2c") || lower.endsWith(".jp2") || lower.endsWith(".bmp")
        ) {
            return UploadAssetKind.IMAGE
        }
        if (lower.endsWith(".anim") || lower.endsWith(".bvh")) return UploadAssetKind.ANIMATION
        if (lower.endsWith(".wav") || lower.endsWith(".ogg")) return UploadAssetKind.SOUND
        if (lower.endsWith(".lsl") || lower.endsWith(".luau") || lower.endsWith(".slua") || lower.endsWith(".txt")) {
            return UploadAssetKind.TEXT
        }

        // Magic-byte fallback for extensionless or renamed files
        if (bytes.size >= 4) {
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
                return UploadAssetKind.IMAGE
            }
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return UploadAssetKind.IMAGE
            }
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0x4F.toByte()) {
                return UploadAssetKind.IMAGE
            }
            val fourCc = String(bytes, 0, 4, Charsets.US_ASCII)
            if (fourCc == "RIFF" && bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP") {
                return UploadAssetKind.IMAGE
            }
            if (fourCc == "RIFF" && bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") {
                return UploadAssetKind.SOUND
            }
            if (fourCc == "OggS") return UploadAssetKind.SOUND
        }
        if (bytes.size >= 9) {
            val head = bytes.copyOfRange(0, minOf(bytes.size, 64)).toString(Charsets.UTF_8).trimStart()
            if (head.startsWith("HIERARCHY")) return UploadAssetKind.ANIMATION
        }
        return null
    }

    /** Auto-detect the best [UploadAssetKind] from file name and leading magic bytes. */
    fun detectKind(fileName: String, bytes: ByteArray, fallback: UploadAssetKind): UploadAssetKind = detectKindOrNull(fileName, bytes) ?: fallback

    private fun parseConvertedColladaGlbToZUp(
        glbBytes: ByteArray,
        modelName: String,
        sourceUpAxis: String,
        convertToYUp: Boolean,
    ): MeshUploadEncoder.ParsedModel {
        val axis = sourceUpAxis.trim().uppercase()
        val isGlbYUp = convertToYUp || axis == "Y_UP"
        val parsed = MeshUploadEncoder.parseGlb(
            bytes = glbBytes,
            fileName = "$modelName.glb",
            convertYUpToZUp = isGlbYUp,
        )
        return if (!convertToYUp && axis == "X_UP") {
            MeshUploadEncoder.normalizeModelToZUp(parsed, sourceUpAxis = "X_UP")
        } else {
            parsed
        }
    }

    /**
     * Validate byte-size and submesh vertex limits (`<= 65535` vertices/submesh) for a custom local
     * LOD or physics mesh file (`.dae`, `.glb`, or `.gltf`) and return its Z-up [MeshUploadEncoder.ParsedModel].
     */
    fun parseAndValidateCustomMeshFile(
        bytes: ByteArray,
        fileName: String,
        colladaOptions: ColladaToGltfOptions = ColladaToGltfOptions(),
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): MeshUploadEncoder.ParsedModel {
        val maxBytes = maxIngestionBytes(UploadAssetKind.MESH, deviceTier)
        require(bytes.isNotEmpty()) { "Selected mesh file is empty" }
        require(bytes.size <= maxBytes) { formatTooLargeError(UploadAssetKind.MESH, maxBytes) }
        val parsed = if (isColladaSource(fileName, bytes)) {
            val converted = ColladaToGltfConverter.convert(bytes, fileName, colladaOptions)
            parseConvertedColladaGlbToZUp(
                glbBytes = converted.glbBytes,
                modelName = converted.modelName,
                sourceUpAxis = converted.sourceUpAxis,
                convertToYUp = colladaOptions.convertToYUp,
            )
        } else {
            MeshUploadEncoder.parseModel(bytes, fileName)
        }
        MeshUploadEncoder.validateModelGeometry(parsed, label = fileName)
        return parsed
    }

    /**
     * Creates a safe companion-image resolver anchored to [baseDir] that rejects path traversal,
     * symlinks escaping [baseDir], absolute paths, network URIs, and files exceeding [maxImageBytes].
     */
    fun createSafeCompanionImageResolver(
        baseDir: File,
        maxImageBytes: Int = ColladaToGltfConverter.MAX_EMBEDDED_IMAGE_BYTES,
    ): (String) -> ByteArray? {
        val canonicalBase = try {
            baseDir.canonicalFile
        } catch (_: IOException) {
            return { null }
        }
        val basePrefix = canonicalBase.path.let { path ->
            if (path.endsWith(File.separator)) path else path + File.separator
        }
        return resolver@{ rawPath ->
            val trimmed = rawPath.trim()
            if (trimmed.isEmpty() ||
                trimmed.indexOf('\u0000') >= 0 ||
                trimmed.contains("://") ||
                trimmed.startsWith("//") ||
                trimmed.contains(':') ||
                trimmed.startsWith("/") ||
                trimmed.startsWith("\\")
            ) {
                return@resolver null
            }
            val segments = trimmed.replace('\\', '/').split('/')
            if (segments.any { it == ".." }) return@resolver null
            val candidate = try {
                File(canonicalBase, trimmed.replace('\\', File.separatorChar)).canonicalFile
            } catch (_: IOException) {
                return@resolver null
            }
            if (!candidate.path.startsWith(basePrefix)) return@resolver null
            if (!candidate.isFile || !candidate.canRead()) return@resolver null
            try {
                candidate.inputStream().use { stream ->
                    when (val read = readStreamBounded(stream, maxBytes = maxImageBytes.toLong())) {
                        is BoundedReadResult.Success -> read.bytes
                        else -> null
                    }
                }
            } catch (_: IOException) {
                null
            }
        }
    }

    /**
     * Execute the full Collada (`.dae`) -> glTF 2.0 (`.glb`) -> multi-LOD `LLMesh` preparation pipeline.
     * Generates `high_lod`, `medium_lod`, `low_lod`, `lowest_lod`, physics, and optional `skin` blocks.
     */
    fun convertColladaToGltfAndPrepareMesh(
        daeBytes: ByteArray,
        fileName: String,
        options: ColladaToGltfOptions = ColladaToGltfOptions(),
        gltfCache: app.linkpoint.core.cache.DiskByteCache? = null,
        meshUploadOptions: MeshUploadOptions = MeshUploadOptions(),
        companionDirectory: File? = null,
        imageResolver: ((String) -> ByteArray?)? = null,
    ): AssetInspection.Mesh {
        val effectiveResolver = imageResolver ?: companionDirectory?.let { createSafeCompanionImageResolver(it) }
        val converted = ColladaToGltfConverter.convert(
            daeBytes = daeBytes,
            fileName = fileName,
            options = options,
            imageResolver = effectiveResolver,
        )
        val cacheKey = if (gltfCache != null && effectiveResolver == null) {
            "gltf_conv_" + app.linkpoint.core.cache.BackgroundAssetCacheEngine.contentHashKey(
                daeBytes,
                salt = "v2:$options",
            )
        } else {
            null
        }
        val glbBytes = if (cacheKey != null) {
            gltfCache?.get(cacheKey) ?: converted.glbBytes.also { gltfCache?.put(cacheKey, it) }
        } else {
            converted.glbBytes
        }
        val verifiedModel = parseConvertedColladaGlbToZUp(
            glbBytes = glbBytes,
            modelName = converted.modelName,
            sourceUpAxis = converted.sourceUpAxis,
            convertToYUp = options.convertToYUp,
        )
        val embeddedTextures = MeshUploadEncoder.extractEmbeddedTexturesFromGltf(glbBytes, "${converted.modelName}.glb")
        val lodPackage = MeshUploadEncoder.encodeMultiLodPackage(verifiedModel, meshUploadOptions)
        return AssetInspection.Mesh(
            isColladaSource = true,
            conversionResult = converted,
            parsedModel = verifiedModel,
            glbBytes = glbBytes,
            llMeshBytes = lodPackage.llMeshBytes,
            lodPackage = lodPackage,
            diagnostics = converted.diagnostics,
            meshUploadOptions = meshUploadOptions,
            embeddedTextures = embeddedTextures,
        )
    }

    /** Prepare a direct `.glb` or embedded `.gltf` 3D mesh with configurable multi-LOD and physics packaging. */
    fun prepareDirectGltfMesh(
        bytes: ByteArray,
        fileName: String,
        meshUploadOptions: MeshUploadOptions = MeshUploadOptions(),
    ): AssetInspection.Mesh {
        val parsed = MeshUploadEncoder.parseModel(bytes, fileName)
        val embeddedTextures = MeshUploadEncoder.extractEmbeddedTexturesFromGltf(bytes, fileName)
        val lodPackage = MeshUploadEncoder.encodeMultiLodPackage(parsed, meshUploadOptions)
        val diagFaces = parsed.submeshes.mapIndexed { idx, sm ->
            MeshFace(
                faceIndex = idx,
                positions = sm.positions,
                normals = sm.normals,
                uvs = sm.uvs,
                indices = sm.indices,
            )
        }
        val diagnostics = MeshAssetDiagnostics.analyzeAsset(
            assetId = "local:$fileName",
            name = parsed.name,
            sourceKind = MeshAssetSourceKind.LLMESH,
            lod = "HIGH",
            faces = diagFaces,
        )
        val isGlb = bytes.size >= 4 &&
            bytes[0] == 0x67.toByte() && bytes[1] == 0x6C.toByte() &&
            bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()
        return AssetInspection.Mesh(
            isColladaSource = false,
            conversionResult = null,
            parsedModel = parsed,
            glbBytes = if (isGlb) bytes else null,
            llMeshBytes = lodPackage.llMeshBytes,
            lodPackage = lodPackage,
            diagnostics = diagnostics,
            meshUploadOptions = meshUploadOptions,
            embeddedTextures = embeddedTextures,
        )
    }

    /** Re-encode an already-prepared [AssetInspection.Mesh] using updated [meshUploadOptions]. */
    fun reencodePreparedMesh(
        current: AssetInspection.Mesh,
        meshUploadOptions: MeshUploadOptions,
    ): AssetInspection.Mesh {
        val lodPackage = MeshUploadEncoder.encodeMultiLodPackage(current.parsedModel, meshUploadOptions)
        return current.copy(
            llMeshBytes = lodPackage.llMeshBytes,
            lodPackage = lodPackage,
            meshUploadOptions = meshUploadOptions,
            quotedAssetResourcesXml = null,
        )
    }

    /**
     * Lazily resolve embedded mesh textures for Step 1 / Step 2 `asset_resources`.
     *
     * - When [includeTextures] is `false` or the mesh has no embedded textures, skips transcoding
     *   entirely and returns an empty list.
     * - When [AssetInspection.Mesh.transcodedEmbeddedTextures] is already populated, reuses the
     *   cached `.j2c` codestreams without invoking [textureTranscoder] again.
     * - Already-valid `.j2c` codestreams (`0xFF 0x4F`) pass through without re-encoding.
     */
    suspend fun resolveMeshEmbeddedTexturesForUpload(
        mesh: AssetInspection.Mesh,
        includeTextures: Boolean,
        textureTranscoder: (suspend (index: Int, rawBytes: ByteArray) -> ByteArray)? = null,
    ): Pair<AssetInspection.Mesh, List<ByteArray>> {
        if (!includeTextures || mesh.embeddedTextures.isEmpty()) {
            return mesh to emptyList()
        }
        val cached = mesh.transcodedEmbeddedTextures
        if (cached != null) {
            return mesh to cached
        }
        val transcoded = if (textureTranscoder != null) {
            mesh.embeddedTextures.mapIndexed { idx, raw ->
                if (raw.isEmpty() || MeshUploadEncoder.isJpeg2000Codestream(raw)) {
                    raw
                } else {
                    textureTranscoder(idx, raw)
                }
            }
        } else {
            mesh.embeddedTextures
        }
        return mesh.copy(transcodedEmbeddedTextures = transcoded) to transcoded
    }

    /**
     * Inspect image format and original dimensions from leading [headerBytes] and [sourceByteSize]
     * without requiring the full source `ByteArray`, optionally attaching an encoded `.j2c` payload.
     */
    fun inspectImage(
        headerBytes: ByteArray,
        sourceByteSize: Int,
        fileName: String,
        widthPx: Int,
        heightPx: Int,
        encodedJ2cBytes: ByteArray? = null,
        encodedWidthPx: Int = widthPx,
        encodedHeightPx: Int = heightPx,
        hasAlpha: Boolean = false,
        wasResizedForPot: Boolean = false,
    ): AssetInspection.Image {
        val format = detectImageFormatLabel(headerBytes, fileName)
        val isPot = widthPx > 0 && heightPx > 0 && isPowerOfTwo(widthPx) && isPowerOfTwo(heightPx)
        return AssetInspection.Image(
            formatLabel = format,
            widthPx = widthPx,
            heightPx = heightPx,
            byteSize = sourceByteSize.coerceAtLeast(0),
            isPowerOfTwo = isPot,
            encodedJ2cBytes = encodedJ2cBytes,
            encodedWidthPx = encodedWidthPx,
            encodedHeightPx = encodedHeightPx,
            hasAlpha = hasAlpha,
            wasResizedForPot = wasResizedForPot,
        )
    }

    /** Inspect image format and dimensions, optionally attaching an already-encoded `.j2c` payload. */
    fun inspectImage(
        bytes: ByteArray,
        fileName: String,
        widthPx: Int,
        heightPx: Int,
        encodedJ2cBytes: ByteArray? = null,
        encodedWidthPx: Int = widthPx,
        encodedHeightPx: Int = heightPx,
        hasAlpha: Boolean = false,
        wasResizedForPot: Boolean = false,
    ): AssetInspection.Image {
        val finalJ2c = encodedJ2cBytes ?: if (isRawJ2cHeader(bytes)) bytes else null
        return inspectImage(
            headerBytes = bytes,
            sourceByteSize = bytes.size,
            fileName = fileName,
            widthPx = widthPx,
            heightPx = heightPx,
            encodedJ2cBytes = finalJ2c,
            encodedWidthPx = encodedWidthPx,
            encodedHeightPx = encodedHeightPx,
            hasAlpha = hasAlpha,
            wasResizedForPot = wasResizedForPot,
        )
    }

    /**
     * Encode decoded interleaved RGB (3-channel) or RGBA (4-channel) pixels into a Second Life
     * JPEG2000 `.j2c` codestream (power-of-two `<= 1024 px`, lossless alpha) without requiring
     * the full compressed source `ByteArray`. [sourceWidthPx] and [sourceHeightPx] preserve the
     * original image dimensions in [AssetInspection.Image] when the caller pre-subsampled/scaled
     * the input pixels to [widthPx] × [heightPx].
     */
    fun encodeImagePixelsToJ2c(
        headerBytes: ByteArray,
        sourceByteSize: Int,
        fileName: String,
        widthPx: Int,
        heightPx: Int,
        components: Int,
        pixels: ByteArray,
        options: J2kEncodeOptions = J2kEncodeOptions(),
        sourceWidthPx: Int = widthPx,
        sourceHeightPx: Int = heightPx,
    ): AssetInspection.Image {
        val encoded = J2kEncoder.encode(widthPx, heightPx, components, pixels, options)
        return inspectImage(
            headerBytes = headerBytes,
            sourceByteSize = sourceByteSize,
            fileName = fileName,
            widthPx = sourceWidthPx,
            heightPx = sourceHeightPx,
            encodedJ2cBytes = encoded.bytes,
            encodedWidthPx = encoded.width,
            encodedHeightPx = encoded.height,
            hasAlpha = encoded.hasAlpha,
            wasResizedForPot = encoded.resized || encoded.width != sourceWidthPx || encoded.height != sourceHeightPx,
        )
    }

    /**
     * Encode decoded interleaved RGB (3-channel) or RGBA (4-channel) pixels into a Second Life
     * JPEG2000 `.j2c` codestream (power-of-two `<= 1024 px`, lossless alpha).
     */
    fun encodeImagePixelsToJ2c(
        sourceBytes: ByteArray,
        fileName: String,
        widthPx: Int,
        heightPx: Int,
        components: Int,
        pixels: ByteArray,
        options: J2kEncodeOptions = J2kEncodeOptions(),
    ): AssetInspection.Image = encodeImagePixelsToJ2c(
        headerBytes = sourceBytes,
        sourceByteSize = sourceBytes.size,
        fileName = fileName,
        widthPx = widthPx,
        heightPx = heightPx,
        components = components,
        pixels = pixels,
        options = options,
        sourceWidthPx = widthPx,
        sourceHeightPx = heightPx,
    )

    /** Inspect `.wav` PCM or `.ogg` audio headers, optionally attaching a transcoded Ogg Vorbis payload. */
    fun inspectSound(
        bytes: ByteArray,
        fileName: String,
        transcoded: TranscodedAudioResult? = null,
    ): AssetInspection.Sound {
        if (WavPcmParser.isOggContainer(bytes) || fileName.lowercase(Locale.ROOT).endsWith(".ogg")) {
            return try {
                val info = OggInfo.parse(bytes)
                val warningIssue = when {
                    info.sampleRate != 44_100 ->
                        UploadValidationIssue.SoundUnsupportedSampleRate(info.sampleRate)

                    info.totalSamples <= 0L ->
                        UploadValidationIssue.SoundZeroDuration

                    info.durationSeconds > 30.05f ->
                        UploadValidationIssue.SoundTooLong(info.durationSeconds)

                    else -> null
                }
                AssetInspection.Sound(
                    formatLabel = "Ogg Vorbis (.ogg)",
                    channels = info.channels,
                    sampleRateHz = info.sampleRate,
                    bitsPerSample = null,
                    durationSec = info.durationSeconds,
                    warning = null,
                    byteSize = bytes.size,
                    encodedVorbisBytes = if (warningIssue == null) transcoded?.oggVorbisBytes ?: bytes else null,
                    wasTranscoded = false,
                    isGridUploadable = warningIssue == null,
                    warningIssue = warningIssue,
                    formatDescriptor = SoundFormatDescriptor.OggVorbis,
                )
            } catch (e: IllegalArgumentException) {
                AssetInspection.Sound(
                    formatLabel = "Ogg Vorbis (.ogg)",
                    channels = transcoded?.channels,
                    sampleRateHz = transcoded?.sampleRateHz,
                    bitsPerSample = null,
                    durationSec = transcoded?.durationSec?.takeIf { it > 0f },
                    warning = null,
                    byteSize = bytes.size,
                    encodedVorbisBytes = null,
                    wasTranscoded = false,
                    isGridUploadable = false,
                    warningIssue = UploadValidationIssue.SoundInvalidOgg(e.message),
                    formatDescriptor = SoundFormatDescriptor.OggVorbis,
                )
            }
        }
        if (bytes.size >= 44 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE"
        ) {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12
            var audioFormat = -1
            var channels: Int? = null
            var sampleRate: Int? = null
            var byteRate = 0
            var bitsPerSample: Int? = null
            var dataBytes = 0
            while (pos + 8 <= bytes.size) {
                val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
                val chunkSize = bb.getInt(pos + 4)
                val dataStart = pos + 8
                if (chunkSize < 0 || dataStart > bytes.size) break
                if (chunkId == "fmt " && chunkSize >= 16 && dataStart + 16 <= bytes.size) {
                    audioFormat = bb.getShort(dataStart).toInt() and 0xFFFF
                    channels = bb.getShort(dataStart + 2).toInt() and 0xFFFF
                    sampleRate = bb.getInt(dataStart + 4)
                    byteRate = bb.getInt(dataStart + 8)
                    bitsPerSample = bb.getShort(dataStart + 14).toInt() and 0xFFFF
                } else if (chunkId == "data") {
                    dataBytes = minOf(chunkSize, bytes.size - dataStart)
                }
                pos = dataStart + chunkSize + (chunkSize and 1)
            }
            val duration = if (byteRate > 0 && dataBytes > 0) dataBytes.toFloat() / byteRate.toFloat() else null
            val warningIssue = when {
                audioFormat != -1 && audioFormat != 1 ->
                    UploadValidationIssue.SoundNonPcmWav(audioFormat)

                duration != null && duration > 30.05f ->
                    UploadValidationIssue.SoundTooLong(duration)

                else -> null
            }
            return AssetInspection.Sound(
                formatLabel = if (transcoded != null) "RIFF WAVE ${LocaleFormatters.directionalArrow()} Ogg Vorbis" else "RIFF WAVE (.wav)",
                channels = channels,
                sampleRateHz = sampleRate,
                bitsPerSample = bitsPerSample,
                durationSec = duration,
                warning = null,
                byteSize = bytes.size,
                encodedVorbisBytes = transcoded?.oggVorbisBytes,
                wasTranscoded = transcoded != null && !transcoded.wasAlreadyOgg,
                isGridUploadable = transcoded?.oggVorbisBytes?.isNotEmpty() == true && warningIssue == null,
                warningIssue = warningIssue,
                formatDescriptor = if (transcoded != null) {
                    SoundFormatDescriptor.RiffWaveToOggVorbis
                } else {
                    SoundFormatDescriptor.RiffWave
                },
            )
        }
        val fallbackExt = fileName.substringAfterLast('.', "AUDIO").uppercase(Locale.ROOT)
        return AssetInspection.Sound(
            formatLabel = fallbackExt,
            channels = null,
            sampleRateHz = null,
            bitsPerSample = null,
            durationSec = null,
            warning = null,
            byteSize = bytes.size,
            encodedVorbisBytes = null,
            wasTranscoded = false,
            isGridUploadable = false,
            warningIssue = UploadValidationIssue.SoundUnrecognizedHeader,
            formatDescriptor = SoundFormatDescriptor.Unknown(fallbackExt),
        )
    }

    /**
     * Inspect Second Life `.anim` binary or `.bvh` text animation headers.
     * When the input is `.bvh`, automatically encodes it to `.anim` v1.0 using [bvhOptions].
     */
    fun inspectAnimation(
        bytes: ByteArray,
        fileName: String,
        bvhOptions: BvhEncodeOptions = BvhEncodeOptions(),
    ): AssetInspection.Animation {
        val lower = fileName.lowercase(Locale.ROOT)
        val headText = bytes.copyOfRange(0, minOf(bytes.size, 4096)).toString(Charsets.UTF_8)
        val isBvh = lower.endsWith(".bvh") || headText.trimStart().startsWith("HIERARCHY")
        if (isBvh) {
            val fullText = bytes.toString(Charsets.UTF_8)
            val encoded = runCatching { BvhToAnimEncoder.encodeBvh(bytes, bvhOptions) }
            if (encoded.isSuccess) {
                val anim = encoded.getOrThrow()
                return AssetInspection.Animation(
                    formatLabel = "BVH ${LocaleFormatters.directionalArrow()} SL Binary (.anim v1.0)",
                    jointCount = anim.jointCount,
                    frameCount = anim.frameCount,
                    durationSec = anim.durationSec,
                    priority = bvhOptions.priority,
                    warning = null,
                    byteSize = bytes.size,
                    isBvhSource = true,
                    loop = bvhOptions.loop,
                    encodedAnimBytes = anim.animBytes,
                    formatDescriptor = AnimationFormatDescriptor.BvhToSlBinary,
                )
            }
            val rawErrMsg = encoded.exceptionOrNull()?.message
            val joints = Regex("\\b(ROOT|JOINT)\\b").findAll(fullText).count()
            val frames = Regex("Frames:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                .find(fullText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val frameTime = Regex("Frame Time:\\s*([0-9.eE+-]+)", RegexOption.IGNORE_CASE)
                .find(fullText)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            val duration = if (frames != null && frameTime != null && frameTime > 0f) frames * frameTime else null
            return AssetInspection.Animation(
                formatLabel = "Biovision Hierarchy (.bvh)",
                jointCount = joints.takeIf { it > 0 },
                frameCount = frames,
                durationSec = duration,
                priority = bvhOptions.priority,
                warning = null,
                byteSize = bytes.size,
                isBvhSource = true,
                loop = bvhOptions.loop,
                encodedAnimBytes = null,
                warningIssue = UploadValidationIssue.AnimationBvhEncodeFailed(rawErrMsg),
                formatDescriptor = AnimationFormatDescriptor.BiovisionHierarchy,
            )
        }

        // SL binary .anim header: version(u16), subVersion(u16), basePriority(i32), duration(f32)
        if (bytes.size >= 12) {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val version = bb.getShort(0).toInt() and 0xFFFF
            val subVersion = bb.getShort(2).toInt() and 0xFFFF
            val priority = bb.getInt(4)
            val duration = bb.getFloat(8)
            val plausible = version == 1 && subVersion == 0 && priority in -1..6 && duration.isFinite() && duration >= 0f && duration <= 600f
            return AssetInspection.Animation(
                formatLabel = if (plausible) "Second Life Binary (.anim v$version.$subVersion)" else "Animation Binary",
                jointCount = null,
                frameCount = null,
                durationSec = duration.takeIf { plausible },
                priority = priority.takeIf { plausible },
                warning = null,
                byteSize = bytes.size,
                isBvhSource = false,
                loop = false,
                encodedAnimBytes = if (plausible) bytes else null,
                warningIssue = if (!plausible) UploadValidationIssue.AnimationInvalidBinaryHeader else null,
                formatDescriptor = if (plausible) {
                    AnimationFormatDescriptor.SlBinary(version, subVersion)
                } else {
                    AnimationFormatDescriptor.AnimationBinary
                },
            )
        }
        return AssetInspection.Animation(
            formatLabel = "Animation",
            jointCount = null,
            frameCount = null,
            durationSec = null,
            priority = null,
            warning = null,
            byteSize = bytes.size,
            isBvhSource = false,
            loop = false,
            encodedAnimBytes = null,
            warningIssue = UploadValidationIssue.AnimationTooSmall,
            formatDescriptor = AnimationFormatDescriptor.GenericAnimation,
        )
    }

    /** Inspect glTF 2.0 PBR Material JSON. */
    fun inspectMaterial(bytes: ByteArray): AssetInspection.Material {
        val text = bytes.toString(Charsets.UTF_8).trim()
        require(text.startsWith("{")) { "Not a valid glTF 2.0 PBR material JSON document." }
        val parsed = GltfMaterial.parseGltf(text)
        return AssetInspection.Material(parsed = parsed, byteSize = bytes.size)
    }

    /** Inspect plain text (.txt), LSL script (.lsl), or SLua/Luau script (.luau, .slua). */
    fun inspectText(bytes: ByteArray, fileName: String): AssetInspection.Text {
        val text = bytes.toString(Charsets.UTF_8)
        val lines = text.lines()
        val lowerName = fileName.lowercase(Locale.ROOT)
        val hasSluaExtension = lowerName.endsWith(".luau") || lowerName.endsWith(".slua")
        val hasLslExtension = lowerName.endsWith(".lsl")
        val hasLslMarkers = text.contains("default") && text.contains("state_entry")
        val hasSluaMarkers = text.contains("ll.") &&
            (
                text.contains("local ") ||
                    text.contains("function") ||
                    text.contains("LLEvents.") ||
                    text.contains("LLTimers.")
                )
        val isSlua = hasSluaExtension || (!hasLslExtension && !hasLslMarkers && hasSluaMarkers)
        val isLsl = !isSlua && (hasLslExtension || hasLslMarkers)
        return AssetInspection.Text(
            isLslScript = isLsl,
            isSluaScript = isSlua,
            lineCount = lines.size,
            charCount = text.length,
            previewSnippet = lines.take(8).joinToString("\n").take(420),
            byteSize = bytes.size,
        )
    }

    /**
     * Gate Step 1 (requesting a server fee quote):
     * All on-device transcoding (Collada -> glTF -> multi-LOD LLMesh, image -> `.j2c`,
     * BVH -> `.anim`, WAV -> Ogg Vorbis) MUST have completed cleanly with a non-empty encoded payload.
     */
    fun isPayloadReadyForQuote(
        kind: UploadAssetKind,
        meshStage: MeshConversionStage,
        inspection: AssetInspection?,
        rawBytes: ByteArray?,
        parseError: String?,
    ): Boolean {
        if (parseError != null) return false
        return when (kind) {
            UploadAssetKind.MESH -> {
                val mesh = inspection as? AssetInspection.Mesh ?: return false
                val stageOk = if (mesh.isColladaSource) {
                    meshStage == MeshConversionStage.GLTF_READY && mesh.glbBytes != null
                } else {
                    meshStage == MeshConversionStage.DIRECT_GLTF_READY
                }
                stageOk && mesh.llMeshBytes.isNotEmpty()
            }

            UploadAssetKind.IMAGE -> {
                val img = inspection as? AssetInspection.Image ?: return false
                img.encodedJ2cBytes?.isNotEmpty() == true
            }

            UploadAssetKind.ANIMATION -> {
                val anim = inspection as? AssetInspection.Animation ?: return false
                anim.encodedAnimBytes?.isNotEmpty() == true
            }

            UploadAssetKind.SOUND -> {
                val snd = inspection as? AssetInspection.Sound ?: return false
                snd.encodedVorbisBytes?.isNotEmpty() == true && snd.warningIssue == null && snd.warning == null
            }

            UploadAssetKind.MATERIAL -> inspection is AssetInspection.Material && rawBytes?.isNotEmpty() == true

            UploadAssetKind.TEXT -> inspection is AssetInspection.Text && rawBytes?.isNotEmpty() == true
        }
    }

    /**
     * Gate Step 2 (confirming payment and uploading the binary payload):
     * Requires BOTH completed on-device transcoding ([isPayloadReadyForQuote]) AND an active
     * server [UploadQuoteState.Quoted] with sufficient L$ balance when `uploadPrice > 0`.
     */
    fun isReadyForGridUpload(
        kind: UploadAssetKind,
        meshStage: MeshConversionStage,
        inspection: AssetInspection?,
        rawBytes: ByteArray?,
        parseError: String?,
        quoteState: UploadQuoteState = UploadQuoteState.Idle,
        balanceLinden: Int? = null,
    ): Boolean {
        if (!isPayloadReadyForQuote(kind, meshStage, inspection, rawBytes, parseError)) return false
        val quote = (quoteState as? UploadQuoteState.Quoted)?.quote ?: return false
        if (quote.uploaderUrl.isBlank()) return false
        if (quote.uploadPrice > 0) {
            if (balanceLinden == null || balanceLinden < quote.uploadPrice) return false
        }
        return true
    }

    fun formatByteSize(
        bytes: Int,
        locale: Locale = Locale.getDefault(),
    ): String = LocaleFormatters.formatByteSize(bytes, locale = locale)

    /**
     * Resolve the fee to display for an asset upload:
     * - If a simulator quote is active (`Quoted`, `Confirming`, `Uploading`), return `quote.uploadPrice`
     *   (including `0` on free OpenSimulator grids).
     * - Otherwise return `null` so the UI renders a placeholder / prompts for a server fee quote
     *   rather than displaying a synthetic L$10 estimate.
     */
    fun quoteFeeForDisplay(kind: UploadAssetKind, quoteState: UploadQuoteState): Int? = when (quoteState) {
        is UploadQuoteState.Quoted -> quoteState.quote.uploadPrice

        is UploadQuoteState.Confirming -> quoteState.quote.uploadPrice

        is UploadQuoteState.Uploading -> quoteState.quote.uploadPrice

        UploadQuoteState.Idle,
        UploadQuoteState.Quoting,
        is UploadQuoteState.Expired,
        is UploadQuoteState.Failed,
        -> null
    }

    /** Transition after receiving a simulator upload fee quote result. */
    fun transitionAfterQuoteResult(result: Result<AssetUploadQuote>): UploadQuoteState = result.fold(
        onSuccess = { UploadQuoteState.Confirming(it) },
        onFailure = { err ->
            val detail = err.message?.takeIf { it.isNotBlank() }
            UploadQuoteState.Failed(
                message = detail.orEmpty(),
                reason = UploadQuoteFailureReason.QuoteFetchFailed(detail),
            )
        },
    )

    /** Transition when the user cancels or dismisses the payment confirmation modal. */
    fun transitionAfterCancel(current: UploadQuoteState): UploadQuoteState = when (current) {
        is UploadQuoteState.Confirming -> UploadQuoteState.Quoted(current.quote)
        else -> current
    }

    /**
     * Transition after an upload attempt fails. Traverses the cause chain so coroutine stacktrace
     * recovery cloning [UploadQuoteExpiredException] still routes to [UploadQuoteState.Expired].
     */
    fun transitionAfterUploadFailure(error: Throwable): UploadQuoteState {
        val expired = generateSequence<Throwable>(error) { it.cause }
            .firstOrNull { it is UploadQuoteExpiredException }
        if (expired != null) {
            val detail = expired.message?.takeIf { it.isNotBlank() }
            return UploadQuoteState.Expired(
                message = detail.orEmpty(),
                reason = UploadQuoteFailureReason.QuoteExpired(detail),
            )
        }
        val detail = error.message?.takeIf { it.isNotBlank() }
        return UploadQuoteState.Failed(
            message = detail.orEmpty(),
            reason = UploadQuoteFailureReason.UploadFailed(detail),
        )
    }

    /**
     * Returns true when `upload_error_text` should attach a polite live region. When [quoteState]
     * is already displaying the exact same failure or expiry message through the live-region
     * `quote_error_text` node, suppress the duplicate live region so TalkBack announces it once.
     */
    fun shouldAnnounceUploadErrorLiveRegion(
        uploadError: String?,
        quoteState: UploadQuoteState,
    ): Boolean {
        if (uploadError.isNullOrBlank()) return false
        val quoteTrayMessage = when (quoteState) {
            is UploadQuoteState.Failed -> quoteState.message
            is UploadQuoteState.Expired -> quoteState.message
            else -> null
        }
        return quoteTrayMessage != uploadError
    }

    /** Validate whether the current session L$ balance can cover [quotedFeeLinden]. */
    fun validateUploadFeeBalance(
        quotedFeeLinden: Int,
        currentBalance: Int?,
    ): PaymentValidationResult = LindenPaymentModalDefaults.evaluateAssetUploadFee(quotedFeeLinden, currentBalance)

    /** True when [error] or any cause in its chain is an [UploadQuoteExpiredException]. */
    fun isQuoteExpiredError(error: Throwable): Boolean = generateSequence<Throwable>(error) { it.cause }.any { it is UploadQuoteExpiredException }

    /**
     * Strip encoded payload byte arrays from [inspection] once the payload has been spooled to
     * disk or uploaded, preserving all display and metadata fields (`encodedWidthPx`,
     * `encodedHeightPx`, `durationSec`, `isLslScript`, `isSluaScript`, `isGridUploadable`, etc.).
     */
    fun stripEncodedBytes(inspection: AssetInspection): AssetInspection = when (inspection) {
        is AssetInspection.Image -> inspection.copy(encodedJ2cBytes = null)

        is AssetInspection.Animation -> inspection.copy(encodedAnimBytes = null)

        is AssetInspection.Sound -> inspection.copy(encodedVorbisBytes = null)

        is AssetInspection.Material,
        is AssetInspection.Text,
        is AssetInspection.Mesh,
        -> inspection
    }

    /** Summarize counts, per-kind distribution, and combined quoted fee across a bulk queue. */
    fun summarizeBulkQueue(items: List<BulkUploadItem>): BulkQueueSummary {
        var compatible = 0
        var skipped = 0
        var uploaded = 0
        var failed = 0
        var preparing = 0
        var quoted = 0
        var quotedFeeSum = 0
        var allUploadableQuoted = true
        val typeCounts = linkedMapOf<UploadAssetKind, Int>()

        for (item in items) {
            when (item.status) {
                BulkUploadItemStatus.PREPARING -> preparing++

                BulkUploadItemStatus.UPLOADED -> uploaded++

                BulkUploadItemStatus.FAILED -> failed++

                BulkUploadItemStatus.SKIPPED -> skipped++

                BulkUploadItemStatus.READY,
                BulkUploadItemStatus.QUOTING,
                BulkUploadItemStatus.QUOTED,
                BulkUploadItemStatus.UPLOADING,
                -> Unit
            }
            if (item.isUploadableNow) {
                compatible++
                val itemKind = item.kind
                if (itemKind != null) {
                    typeCounts[itemKind] = (typeCounts[itemKind] ?: 0) + 1
                }
                val q = item.quote
                if (q != null) {
                    quoted++
                    quotedFeeSum += q.uploadPrice
                } else {
                    allUploadableQuoted = false
                }
            } else if (item.status != BulkUploadItemStatus.PREPARING &&
                item.status != BulkUploadItemStatus.UPLOADED &&
                item.status != BulkUploadItemStatus.SKIPPED
            ) {
                skipped++
            }
        }
        val totalQuotedFee = if (compatible > 0 && allUploadableQuoted) quotedFeeSum else null
        return BulkQueueSummary(
            totalCount = items.size,
            compatibleCount = compatible,
            skippedCount = skipped,
            uploadedCount = uploaded,
            failedCount = failed,
            preparingCount = preparing,
            quotedCount = quoted,
            totalQuotedFeeLinden = totalQuotedFee,
            typeCounts = typeCounts,
        )
    }

    /** Format a human-readable asset type breakdown (e.g. `"2 Images, 1 Sound, 1 Animation"`). */
    fun formatBulkTypeBreakdown(
        items: List<BulkUploadItem>,
        labelForKind: (UploadAssetKind) -> String = { it.shortLabel },
    ): String {
        val counts = linkedMapOf<UploadAssetKind, Int>()
        for (item in items) {
            if (!item.isUploadableNow) continue
            val k = item.kind ?: continue
            counts[k] = (counts[k] ?: 0) + 1
        }
        return counts.entries.joinToString(", ") { (kind, count) ->
            "$count ${labelForKind(kind)}"
        }
    }

    /** Compute remaining L$ balance after a quoted batch upload, or null when either value is unknown. */
    fun remainingBalanceForBatch(balanceLinden: Int?, totalFeeLinden: Int?): Int? {
        if (balanceLinden == null || totalFeeLinden == null) return null
        return balanceLinden - totalFeeLinden
    }

    /** Compute L$ shortfall when a quoted batch fee exceeds the live balance, or 0 otherwise. */
    fun balanceShortfallForBatch(balanceLinden: Int?, totalFeeLinden: Int?): Int {
        if (balanceLinden == null || totalFeeLinden == null) return 0
        return (totalFeeLinden - balanceLinden).coerceAtLeast(0)
    }

    /**
     * Gate batch payment confirmation: requires at least one compatible quoted item and
     * sufficient resident L$ balance when `totalPriceLinden > 0`.
     */
    fun isBatchReadyForConfirmation(
        items: List<BulkUploadItem>,
        quoteState: BatchUploadQuoteState,
        balanceLinden: Int?,
    ): Boolean {
        val quoted = quoteState as? BatchUploadQuoteState.Quoted ?: return false
        if (quoted.compatibleCount <= 0 || quoted.itemQuotes.isEmpty()) return false
        val uploadable = items.filter { it.isUploadableNow }
        if (uploadable.isEmpty()) return false
        if (uploadable.any { quoted.itemQuotes[it.id] == null }) return false
        return validateUploadFeeBalance(quoted.totalPriceLinden, balanceLinden) is PaymentValidationResult.Valid
    }

    /** Transition batch quote state when the user cancels or dismisses the payment modal. */
    fun transitionBatchAfterCancel(current: BatchUploadQuoteState): BatchUploadQuoteState = when (current) {
        is BatchUploadQuoteState.Confirming -> BatchUploadQuoteState.Quoted(
            itemQuotes = current.itemQuotes,
            totalPriceLinden = current.totalPriceLinden,
            compatibleCount = current.compatibleCount,
        )

        else -> current
    }

    private fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0

    fun formatDuration(
        sec: Float?,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (sec == null || !sec.isFinite() || abs(sec) > 86400f) return UNKNOWN_PLACEHOLDER
        return LocaleFormatters.formatDurationSeconds(sec, decimals = 2, locale = locale)
    }

    suspend fun requestSingleAssetUploadQuote(
        session: ViewerSession,
        kind: UploadAssetKind,
        inspection: AssetInspection?,
        cleanName: String,
        cleanDesc: String,
        targetFolderId: UUID?,
        permMask: Int,
        meshIncompleteMsg: String,
        meshUploadOptions: MeshUploadOptions? = null,
        textureTranscoder: (suspend (index: Int, rawBytes: ByteArray) -> ByteArray)? = null,
        onMeshPreparedForQuote: ((AssetInspection.Mesh) -> Unit)? = null,
    ): AssetUploadQuote = when (kind) {
        UploadAssetKind.MESH -> {
            val mesh = inspection as? AssetInspection.Mesh ?: error(meshIncompleteMsg)
            val effectiveOptions = meshUploadOptions ?: mesh.meshUploadOptions
            val (meshWithTextures, activeTextures) = resolveMeshEmbeddedTexturesForUpload(
                mesh = mesh,
                includeTextures = effectiveOptions.includeTextures,
                textureTranscoder = textureTranscoder,
            )
            val resources = MeshUploadEncoder.buildAssetResources(
                model = meshWithTextures.parsedModel,
                llMeshBytes = meshWithTextures.llMeshBytes,
                boundsSize = meshWithTextures.lodPackage.boundsSize,
                embeddedTextures = activeTextures,
                options = effectiveOptions,
                resolvedFaces = mesh.lodPackage.resolvedFaces,
            )
            val serializedResourcesXml = MeshUploadEncoder.serializeAssetResourcesXml(resources)
            onMeshPreparedForQuote?.invoke(
                meshWithTextures.copy(
                    meshUploadOptions = effectiveOptions,
                    quotedAssetResourcesXml = serializedResourcesXml,
                ),
            )
            session.requestMeshUploadQuote(
                name = cleanName,
                assetResources = resources,
                description = cleanDesc,
                targetFolderId = targetFolderId,
                nextOwnerMask = permMask,
            )
        }

        UploadAssetKind.IMAGE -> session.requestTextureUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = permMask,
        )

        UploadAssetKind.ANIMATION -> session.requestAnimationUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = permMask,
        )

        UploadAssetKind.SOUND -> session.requestSoundUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = permMask,
        )

        UploadAssetKind.MATERIAL -> session.requestMaterialUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = permMask,
        )

        UploadAssetKind.TEXT -> {
            val textInfo = inspection as? AssetInspection.Text
            if (textInfo?.isScript == true) {
                session.requestScriptUploadQuote(
                    name = cleanName,
                    description = cleanDesc,
                    targetFolderId = targetFolderId,
                    nextOwnerMask = permMask,
                )
            } else {
                session.requestNotecardUploadQuote(
                    name = cleanName,
                    description = cleanDesc,
                    targetFolderId = targetFolderId,
                    nextOwnerMask = permMask,
                )
            }
        }
    }

    fun resolveSingleAssetPayloadBytes(
        kind: UploadAssetKind,
        inspection: AssetInspection?,
        rawBytes: ByteArray?,
    ): ByteArray? = when (kind) {
        UploadAssetKind.MESH -> {
            val mesh = inspection as? AssetInspection.Mesh
            if (mesh == null) {
                null
            } else {
                mesh.quotedAssetResourcesXml ?: run {
                    val effectiveOptions = mesh.meshUploadOptions
                    val activeTextures = if (effectiveOptions.includeTextures) {
                        mesh.transcodedEmbeddedTextures ?: mesh.embeddedTextures
                    } else {
                        emptyList()
                    }
                    val resources = MeshUploadEncoder.buildAssetResources(
                        model = mesh.parsedModel,
                        llMeshBytes = mesh.llMeshBytes,
                        boundsSize = mesh.lodPackage.boundsSize,
                        embeddedTextures = activeTextures,
                        options = effectiveOptions,
                    )
                    MeshUploadEncoder.serializeAssetResourcesXml(resources)
                }
            }
        }

        UploadAssetKind.IMAGE -> (inspection as? AssetInspection.Image)?.encodedJ2cBytes

        UploadAssetKind.ANIMATION -> (inspection as? AssetInspection.Animation)?.encodedAnimBytes

        UploadAssetKind.SOUND -> (inspection as? AssetInspection.Sound)?.encodedVorbisBytes

        UploadAssetKind.MATERIAL -> rawBytes

        UploadAssetKind.TEXT -> {
            val textInfo = inspection as? AssetInspection.Text
            if (rawBytes == null) {
                null
            } else if (textInfo?.isScript == true) {
                rawBytes
            } else {
                NotecardParser.ensureLindenNotecard(rawBytes)
            }
        }
    }
}
