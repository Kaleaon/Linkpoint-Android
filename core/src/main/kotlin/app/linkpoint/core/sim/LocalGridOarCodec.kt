package app.linkpoint.core.sim

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PARAMS_LIGHT
import app.linkpoint.core.scene.PARAMS_LIGHT_IMAGE
import app.linkpoint.core.scene.PARAMS_REFLECTION_PROBE
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.PARAMS_SCULPT
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.REFLECTION_PROBE_PAYLOAD_SIZE
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.parseRenderMaterialParams
import app.linkpoint.core.scene.renderMaterialPayload
import app.linkpoint.core.util.XmlSupport
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt

/** Snapshot of a scene prim hosted by [LocalGridServer] or imported from an OAR/PFS archive. */
data class LocalScenePrim(
    val localId: Long,
    val name: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val sx: Float,
    val sy: Float,
    val sz: Float,
    val fullId: UUID = UUID(0x1234, localId),
    val parentId: Long = 0L,
    val linkOrder: Int = 0,
    val rotation: Quat = Quat.IDENTITY,
    val params: PrimParams = PrimParams(),
    val textures: TextureEntry? = null,
    val materialIds: List<UUID> = emptyList(),
    val light: LightParams? = null,
    val lightImage: LightImageParams? = null,
    val flexible: FlexibleParams? = null,
    val physicsData: ObjectPhysicsData? = null,
    val sculpt: SculptInfo? = null,
    val reflectionProbe: ReflectionProbeParams? = null,
    val textureAnim: TextureAnimParams? = null,
    val particles: ParticleParams? = null,
    val isAnimesh: Boolean = false,
    val pcode: Int = PCode.PRIM,
    val clickAction: Int = ClickAction.TOUCH,
    val updateFlags: Long = 0L,
    val text: String? = null,
    val textColor: Int = SimObject.DEFAULT_TEXT_COLOR,
    val mediaEntries: List<MediaEntry?> = emptyList(),
    val inspectInfo: ObjectInspectInfo? = null,
    val taskInventory: List<TaskInventoryItem> = emptyList(),
    val faceMaterialOverrides: Map<Int, MaterialOverride> = emptyMap(),
    val faceLegacyMaterials: Map<Int, LegacyMaterial> = emptyMap(),
)

/** Raw asset payload stored under `assets/` inside an OpenSim `.oar` archive. */
data class OarArchiveAsset(
    val assetId: UUID,
    val assetType: Int,
    val extension: String,
    val path: String,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OarArchiveAsset) return false
        return assetId == other.assetId &&
            assetType == other.assetType &&
            extension == other.extension &&
            path == other.path &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = assetId.hashCode()
        result = 31 * result + assetType
        result = 31 * result + extension.hashCode()
        result = 31 * result + path.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/** Summary returned by [LocalGridOarCodec.importOar]. */
data class OarImportResult(
    val prims: List<LocalScenePrim>,
    val assetEntryCount: Int,
    val regionName: String?,
    val assets: Map<UUID, OarArchiveAsset> = emptyMap(),
    val loadedAssetCount: Int = assets.size,
    val skippedAssetCount: Int = (assetEntryCount - loadedAssetCount).coerceAtLeast(0),
)

/** Summary returned by [LocalGridOarCodec.exportOar]. */
data class OarExportResult(
    val primCount: Int,
    val bytesWritten: Long,
    val assetCount: Int = 0,
)

/** Limit category exceeded while importing an `.oar` archive. */
enum class OarLimitType {
    MAX_ENTRIES,
    MAX_ENTRY_BYTES,
    MAX_TOTAL_DECOMPRESSED_BYTES,
    MAX_PRIMS,
}

/**
 * Thrown by [LocalGridOarCodec.importOar] when an `.oar` archive exceeds a configured
 * [OarReadLimits] bound. Extends [IllegalArgumentException] for caller compatibility.
 */
class OarLimitExceededException(
    val limitType: OarLimitType,
    val limitValue: Long,
    message: String,
) : IllegalArgumentException(message)

/**
 * Thrown by [LocalGridOarCodec.importOar] when a tar entry path attempts directory traversal
 * or uses an illegal path format or tar link type. Extends [IllegalArgumentException].
 */
class OarMalformedPathException(
    val entryPath: String,
    message: String,
) : IllegalArgumentException(message)

/** Decompression safety bounds enforced when reading `.oar` archives. */
data class OarReadLimits(
    val maxEntries: Int = LocalGridOarCodec.MAX_TAR_ENTRIES,
    val maxEntryBytes: Long = LocalGridOarCodec.MAX_ENTRY_BYTES,
    val maxTotalDecompressedBytes: Long = LocalGridOarCodec.MAX_TOTAL_DECOMPRESSED_BYTES,
    val maxPrims: Int = LocalGridOarCodec.MAX_IMPORT_PRIMS,
    val maxAssetBytes: Long = LocalGridOarCodec.MAX_TOTAL_ASSET_BYTES,
    val maxAssetCount: Int = LocalGridOarCodec.MAX_TAR_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxEntryBytes > 0L) { "maxEntryBytes must be positive" }
        require(maxTotalDecompressedBytes > 0L) { "maxTotalDecompressedBytes must be positive" }
        require(maxPrims > 0) { "maxPrims must be positive" }
        require(maxAssetBytes > 0L) { "maxAssetBytes must be positive" }
        require(maxAssetCount > 0) { "maxAssetCount must be positive" }
    }
}

/**
 * Pure-JVM OpenSim Region Archive (`.oar`, gzip-compressed POSIX ustar tar) exporter and importer
 * for [LocalGridServer].
 */
object LocalGridOarCodec {
    const val MAX_ENTRY_BYTES = 16L * 1024L * 1024L
    const val MAX_TOTAL_DECOMPRESSED_BYTES = 64L * 1024L * 1024L
    const val MAX_TOTAL_ASSET_BYTES = 64L * 1024L * 1024L
    const val MAX_TAR_ENTRIES = 10_000
    const val MAX_IMPORT_PRIMS = 4_096

    const val ASSET_TYPE_TEXTURE = 0
    const val ASSET_TYPE_SOUND = 1
    const val ASSET_TYPE_LANDMARK = 3
    const val ASSET_TYPE_CLOTHING = 5
    const val ASSET_TYPE_OBJECT = 6
    const val ASSET_TYPE_NOTECARD = 7
    const val ASSET_TYPE_LSL = 10
    const val ASSET_TYPE_BODYPART = 13
    const val ASSET_TYPE_ANIMATION = 20
    const val ASSET_TYPE_GESTURE = 21
    const val ASSET_TYPE_MESH = 49
    const val ASSET_TYPE_MATERIAL = 57

    private const val CUT_STEP = 0.00002f
    private const val PARAMS_SCULPT_ALT = 0x60
    private val ZERO_UUID = UUID(0L, 0L)

    private val ASSET_PREFIX_UUID_REGEX =
        Regex("""^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:_(.+))?$""")
    private val DRIVE_PREFIX_REGEX = Regex("""^[A-Za-z]:""")
    private val WHITESPACE_REGEX = Regex("""[\s,]+""")

    private val FLAG_BITS_TO_NAMES: List<Pair<Long, String>> = listOf(
        0x00000001L to "Physics",
        0x00000002L to "CreateSelected",
        0x00000004L to "ObjectModify",
        0x00000008L to "ObjectCopy",
        0x00000010L to "TemporaryOnRez",
        0x00000020L to "ObjectMove",
        0x00000080L to "Touch",
        0x00000400L to "Phantom",
        0x00800000L to "CastShadows",
    )

    private val FLAG_NAMES_TO_BITS: Map<String, Long> = buildMap {
        put("none", 0L)
        for ((bit, name) in FLAG_BITS_TO_NAMES) {
            put(name.lowercase(Locale.ROOT), bit)
        }
        put("usephysics", 0x00000001L)
        put("scripted", 0x00000004L)
        put("temporary", 0x00000010L)
        put("handletouch", 0x00000080L)
    }

    /**
     * Collects all asset UUIDs referenced by [prims] (face textures, sculpt/mesh assets,
     * projector light images, particle textures, PBR materials, overrides, and legacy normal/spec maps),
     * mapped to their inferred OpenSim asset type code.
     */
    fun collectReferencedAssetTypes(prims: List<LocalScenePrim>): Map<UUID, Int> {
        val refs = LinkedHashMap<UUID, Int>()
        fun addRef(id: UUID?, assetType: Int) {
            if (id == null || id == ZERO_UUID || id == FaceAppearance.BLANK_ID) return
            val existing = refs[id]
            if (existing == null || (existing == ASSET_TYPE_TEXTURE && assetType != ASSET_TYPE_TEXTURE)) {
                refs[id] = assetType
            }
        }
        for (prim in prims) {
            prim.textures?.let { te ->
                addRef(te.default.textureId, ASSET_TYPE_TEXTURE)
                for (faceIdx in te.explicitFaces) {
                    addRef(te.face(faceIdx).textureId, ASSET_TYPE_TEXTURE)
                }
            }
            prim.sculpt?.let { sculpt ->
                val type = if (sculpt.kind == SculptKind.MESH) ASSET_TYPE_MESH else ASSET_TYPE_TEXTURE
                addRef(sculpt.assetId, type)
            }
            addRef(prim.lightImage?.texture, ASSET_TYPE_TEXTURE)
            addRef(prim.particles?.textureId, ASSET_TYPE_TEXTURE)
            for (matId in prim.materialIds) {
                addRef(matId, ASSET_TYPE_MATERIAL)
            }
            for (override in prim.faceMaterialOverrides.values) {
                for (texId in override.textures) {
                    addRef(texId, ASSET_TYPE_TEXTURE)
                }
            }
            for (legacy in prim.faceLegacyMaterials.values) {
                addRef(legacy.normMap, ASSET_TYPE_TEXTURE)
                addRef(legacy.specMap, ASSET_TYPE_TEXTURE)
            }
        }
        return refs
    }

    fun exportOar(
        regionName: String,
        prims: List<LocalScenePrim>,
        output: OutputStream,
        assets: Map<UUID, OarArchiveAsset> = emptyMap(),
    ): OarExportResult {
        val nonEmptyAssets = assets.values.filter { it.data.isNotEmpty() }
        val counted = CountingOutputStream(output)
        // The bounded buffer also holds the gzip constructor's 10-byte header, so any caller
        // write failure occurs after we acquire the deflater and can release it in finally.
        val buffered = BufferedOutputStream(counted, EXPORT_BUFFER_BYTES)
        val gzip = ExportGzipStream(buffered)
        try {
            writeOarTar(TarWriter(gzip), regionName, prims, nonEmptyAssets)
            gzip.finish()
            buffered.flush()
        } finally {
            // Release the owned deflater on both paths. Do not call close(): it would try to
            // finish a failed archive and close the caller's stream.
            gzip.release()
        }
        output.flush()
        return OarExportResult(
            primCount = prims.size,
            bytesWritten = counted.bytesWritten,
            assetCount = nonEmptyAssets.size,
        )
    }

    private fun writeOarTar(
        tar: TarWriter,
        regionName: String,
        prims: List<LocalScenePrim>,
        nonEmptyAssets: List<OarArchiveAsset>,
    ) {
        val archiveXml = buildString {
            append("""<?xml version="1.0" encoding="utf-8"?>""")
            append("""<archive major_version="0" minor_version="8">""")
            append("""<creation_info><datetime>${System.currentTimeMillis() / 1000L}</datetime>""")
            append("""<id>${UUID.randomUUID()}</id></creation_info>""")
            append("""<assets_included>${nonEmptyAssets.isNotEmpty()}</assets_included></archive>""")
        }
        tar.add("archive.xml", archiveXml.toByteArray(Charsets.UTF_8))

        val settingsXml = """<?xml version="1.0" encoding="utf-8"?>""" +
            "<RegionSettings><RegionName>${escapeXml(regionName)}</RegionName></RegionSettings>"
        tar.add("settings/${sanitizeFileName(regionName)}.xml", settingsXml.toByteArray(Charsets.UTF_8))

        val primById = prims.associateBy { it.localId }
        val childrenByParent = LinkedHashMap<Long, MutableList<LocalScenePrim>>()
        val roots = ArrayList<LocalScenePrim>()
        for (prim in prims) {
            if (prim.parentId != 0L && prim.parentId != prim.localId && prim.parentId in primById) {
                childrenByParent.getOrPut(prim.parentId) { ArrayList() }.add(prim)
            } else {
                roots.add(prim)
            }
        }

        roots.forEachIndexed { idx, root ->
            val children = childrenByParent[root.localId]
                ?.sortedWith(compareBy<LocalScenePrim> { it.linkOrder }.thenBy { it.localId })
                .orEmpty()
            val objXml = serializeSceneObjectGroup(root, children)
            val fileName = "objects/${sanitizeFileName(root.name)}_${idx + 1}_${root.fullId}.xml"
            tar.add(fileName, objXml.toByteArray(Charsets.UTF_8))
        }

        for (asset in nonEmptyAssets) {
            val suffix = asset.extension.trim().ifEmpty { assetFileSuffixForType(asset.assetType) }
            val assetPath = "assets/${asset.assetId}_$suffix"
            tar.add(assetPath, asset.data)
        }

        tar.finish()
    }

    fun importOar(
        input: InputStream,
        limits: OarReadLimits = OarReadLimits(),
    ): OarImportResult {
        val prims = ArrayList<LocalScenePrim>()
        val assets = LinkedHashMap<UUID, OarArchiveAsset>()
        var loadedAssetBytes = 0L
        var assetEntryCount = 0
        var skippedAssetCount = 0
        var regionName: String? = null
        var nextLocalId = 100L
        var entryCount = 0
        val skipScratch = ByteArray(4096)

        BoundedInputStream(GZIPInputStream(input), limits.maxTotalDecompressedBytes).use { bounded ->
            val header = ByteArray(512)
            while (true) {
                val read = readFully(bounded, header)
                if (read != header.size) {
                    throw EOFException("Truncated OAR tar header or missing end marker ($read/${header.size} bytes)")
                }
                if (header.all { it.toInt() == 0 }) {
                    // Accept one complete TAR end block for compatibility with older writers.
                    // Consume zero record padding through EOF so gzip validates CRC and size.
                    validateTarEnd(bounded, skipScratch)
                    break
                }

                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_ENTRIES,
                        limitValue = limits.maxEntries.toLong(),
                        message = "OAR archive exceeds maximum tar entry count (${limits.maxEntries})",
                    )
                }

                val namePart = extractString(header, 0, 100)
                val prefixPart = extractString(header, 345, 155)
                val rawEntryName = if (prefixPart.isNotEmpty()) "$prefixPart/$namePart" else namePart
                val typeFlag = header[156].toInt().toChar()
                val sizeOctal = extractString(header, 124, 12).trim()
                val size = parseTarSize(sizeOctal, rawEntryName)
                val pad = (512L - (size % 512L)) % 512L
                val remainingBudget = limits.maxTotalDecompressedBytes - bounded.totalBytesRead
                if (size > remainingBudget || pad > remainingBudget - size) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = limits.maxTotalDecompressedBytes,
                        message = "OAR archive exceeds maximum decompressed size (${limits.maxTotalDecompressedBytes} bytes)",
                    )
                }

                val entryName = validateAndNormalizeEntryPath(rawEntryName)
                if (typeFlag == '1' || typeFlag == '2') {
                    throw OarMalformedPathException(rawEntryName, "OAR archive entry '$rawEntryName' must not be a tar link")
                }

                val lower = entryName.lowercase(Locale.ROOT)
                val isDirectory = typeFlag == '5' || entryName.endsWith("/")
                val isAssetEntry = lower.startsWith("assets/") && !isDirectory
                val isSettingsXml = !isDirectory && lower.startsWith("settings/") && lower.endsWith(".xml")
                val isObjectXml = !isDirectory && lower.startsWith("objects/") && lower.endsWith(".xml")

                if (!isAssetEntry && !isSettingsXml && !isObjectXml) {
                    if (size > 0L) skipFully(bounded, size, skipScratch, entryName)
                    if (pad > 0L) skipFully(bounded, pad, skipScratch, entryName)
                    continue
                }

                if (isAssetEntry) {
                    assetEntryCount++
                    val fileName = entryName.substringAfterLast('/')
                    val match = ASSET_PREFIX_UUID_REGEX.matchEntire(fileName)
                    val assetId = match?.groupValues?.get(1)?.let(::parseUuidOrNull)
                    val priorSize = if (assetId != null) assets[assetId]?.data?.size?.toLong() ?: 0L else 0L
                    val isNewAsset = assetId != null && assetId !in assets
                    val fitsEntryBudget = size > 0L && size <= limits.maxEntryBytes
                    val fitsAssetCount = !isNewAsset || assets.size < limits.maxAssetCount
                    val fitsAssetBytes = size <= limits.maxAssetBytes &&
                        (loadedAssetBytes - priorSize) <= limits.maxAssetBytes - size

                    if (assetId == null || !fitsEntryBudget || !fitsAssetCount || !fitsAssetBytes) {
                        if (size > 0L) skipFully(bounded, size, skipScratch, entryName)
                        if (pad > 0L) skipFully(bounded, pad, skipScratch, entryName)
                        skippedAssetCount++
                        continue
                    }

                    val data = ByteArray(size.toInt())
                    if (readFully(bounded, data) != data.size) {
                        throw EOFException("Truncated OAR asset entry '$entryName'")
                    }
                    if (pad > 0L) skipFully(bounded, pad, skipScratch, entryName)

                    val suffix = match.groupValues[2].trim()
                    val assetType = inferAssetTypeFromFileSuffix(suffix.lowercase(Locale.ROOT))
                    assets[assetId] = OarArchiveAsset(
                        assetId = assetId,
                        assetType = assetType,
                        extension = suffix.ifEmpty { assetFileSuffixForType(assetType) },
                        path = entryName,
                        data = data,
                    )
                    loadedAssetBytes = loadedAssetBytes - priorSize + size
                    continue
                }

                if (isObjectXml && size > 0L && prims.size >= limits.maxPrims) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_PRIMS,
                        limitValue = limits.maxPrims.toLong(),
                        message = "OAR archive exceeds maximum prim count (${limits.maxPrims})",
                    )
                }

                if (size > limits.maxEntryBytes) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_ENTRY_BYTES,
                        limitValue = limits.maxEntryBytes,
                        message = "OAR archive entry '$entryName' exceeds maximum entry size (${limits.maxEntryBytes} bytes)",
                    )
                }

                val data = if (size > 0L) {
                    val buf = ByteArray(size.toInt())
                    if (readFully(bounded, buf) != buf.size) {
                        throw EOFException("Truncated OAR XML entry '$entryName'")
                    }
                    buf
                } else {
                    ByteArray(0)
                }
                if (pad > 0L) skipFully(bounded, pad, skipScratch, entryName)

                when {
                    isSettingsXml && data.isNotEmpty() -> {
                        val doc = parseSafeXml(data, entryName)
                        val name = childText(doc.documentElement, "RegionName")?.trim()
                        if (!name.isNullOrEmpty()) {
                            regionName = name
                        }
                    }

                    isObjectXml && data.isNotEmpty() -> {
                        val doc = parseSafeXml(data, entryName)
                        val parsedGroup = parseSceneObjectGroup(
                            doc = doc,
                            entryName = entryName,
                            nextLocalIdProvider = { nextLocalId++ },
                            remainingPrimBudget = limits.maxPrims - prims.size,
                            maxPrims = limits.maxPrims,
                        )
                        prims.addAll(parsedGroup)
                    }
                }
            }
        }
        return OarImportResult(
            prims = prims,
            assetEntryCount = assetEntryCount,
            regionName = regionName,
            assets = assets,
            loadedAssetCount = assets.size,
            skippedAssetCount = skippedAssetCount,
        )
    }

    internal fun validateAndNormalizeEntryPath(rawPath: String): String {
        if (rawPath.indexOf('\u0000') >= 0) {
            throw OarMalformedPathException(rawPath, "OAR archive entry path contains NUL byte")
        }
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            throw OarMalformedPathException(rawPath, "OAR archive entry path is empty")
        }
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains('\\') || DRIVE_PREFIX_REGEX.containsMatchIn(trimmed)) {
            throw OarMalformedPathException(rawPath, "OAR archive entry path '$rawPath' must be relative and use POSIX separators")
        }
        val normalized = trimmed.removePrefix("./")
        val segments = normalized.split('/')
        for (segment in segments) {
            if (segment == "..") {
                throw OarMalformedPathException(rawPath, "OAR archive entry path '$rawPath' contains parent directory traversal")
            }
        }
        return normalized
    }

    fun assetFileSuffixForType(assetType: Int): String = when (assetType) {
        ASSET_TYPE_TEXTURE -> "texture.jp2"
        ASSET_TYPE_SOUND -> "sound.ogg"
        ASSET_TYPE_LANDMARK -> "landmark.txt"
        ASSET_TYPE_CLOTHING -> "clothing.txt"
        ASSET_TYPE_OBJECT -> "object.xml"
        ASSET_TYPE_NOTECARD -> "notecard.txt"
        ASSET_TYPE_LSL -> "lsltext.lsl"
        ASSET_TYPE_BODYPART -> "bodypart.txt"
        ASSET_TYPE_ANIMATION -> "animation.bvh"
        ASSET_TYPE_GESTURE -> "gesture.txt"
        ASSET_TYPE_MESH -> "mesh.llmesh"
        ASSET_TYPE_MATERIAL -> "prmat.dat"
        else -> "asset.bin"
    }

    internal fun inferAssetTypeFromFileSuffix(suffix: String): Int = when {
        suffix.contains("texture") || suffix.endsWith(".jp2") || suffix.endsWith(".j2k") || suffix.endsWith(".png") -> ASSET_TYPE_TEXTURE
        suffix.contains("sound") || suffix.endsWith(".ogg") -> ASSET_TYPE_SOUND
        suffix.contains("landmark") -> ASSET_TYPE_LANDMARK
        suffix.contains("clothing") -> ASSET_TYPE_CLOTHING
        suffix.contains("object") -> ASSET_TYPE_OBJECT
        suffix.contains("notecard") -> ASSET_TYPE_NOTECARD
        suffix.contains("lsl") || suffix.contains("script") -> ASSET_TYPE_LSL
        suffix.contains("bodypart") -> ASSET_TYPE_BODYPART
        suffix.contains("animation") || suffix.endsWith(".bvh") -> ASSET_TYPE_ANIMATION
        suffix.contains("gesture") -> ASSET_TYPE_GESTURE
        suffix.contains("mesh") || suffix.endsWith(".llmesh") -> ASSET_TYPE_MESH
        suffix.contains("prmat") || suffix.contains("material") || suffix.endsWith(".gltf") -> ASSET_TYPE_MATERIAL
        else -> ASSET_TYPE_TEXTURE
    }

    private fun serializeSceneObjectGroup(
        root: LocalScenePrim,
        children: List<LocalScenePrim>,
    ): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>""")
        append("<SceneObjectGroup><RootPart>")
        val rootLinkNum = if (children.isEmpty()) 0 else 1
        append(serializeSceneObjectPart(root, rootPos = root, isRoot = true, linkNum = rootLinkNum))
        append("</RootPart>")
        if (children.isEmpty()) {
            append("<OtherParts />")
        } else {
            append("<OtherParts>")
            children.forEachIndexed { idx, child ->
                val linkNum = if (child.linkOrder > 0) child.linkOrder else idx + 2
                append("<Part>")
                append(serializeSceneObjectPart(child, rootPos = root, isRoot = false, linkNum = linkNum))
                append("</Part>")
            }
            append("</OtherParts>")
        }
        append("</SceneObjectGroup>")
    }

    private fun serializeSceneObjectPart(
        prim: LocalScenePrim,
        rootPos: LocalScenePrim,
        isRoot: Boolean,
        linkNum: Int,
    ): String = buildString {
        val p = prim.params
        val pathBegin = (p.pathBegin / CUT_STEP).roundToInt().coerceIn(0, 50_000)
        val pathEnd = (50_000 - (p.pathEnd / CUT_STEP).roundToInt()).coerceIn(0, 50_000)
        val pathScaleX = (200 - (p.pathScaleX * 100f).roundToInt()).coerceIn(0, 255)
        val pathScaleY = (200 - (p.pathScaleY * 100f).roundToInt()).coerceIn(0, 255)
        fun s8(v: Float): Int = (v * 100f).roundToInt().coerceIn(-128, 127)
        val revolutions = ((p.revolutions - 1f) / 0.015f).roundToInt().coerceIn(0, 255)
        val profileBegin = (p.profileBegin / CUT_STEP).roundToInt().coerceIn(0, 50_000)
        val profileEnd = (50_000 - (p.profileEnd / CUT_STEP).roundToInt()).coerceIn(0, 50_000)
        val profileHollow = (p.profileHollow / CUT_STEP).roundToInt().coerceIn(0, 50_000)

        append("<SceneObjectPart>")
        append("<UUID><Guid>${prim.fullId}</Guid></UUID>")
        append("<LocalId>${prim.localId}</LocalId>")
        append("<Name>${escapeXml(prim.name)}</Name>")
        append("<GroupPosition><X>${rootPos.x}</X><Y>${rootPos.y}</Y><Z>${rootPos.z}</Z></GroupPosition>")
        if (isRoot) {
            append("<OffsetPosition><X>${rootPos.x}</X><Y>${rootPos.y}</Y><Z>${rootPos.z}</Z></OffsetPosition>")
        } else {
            append("<OffsetPosition><X>${prim.x}</X><Y>${prim.y}</Y><Z>${prim.z}</Z></OffsetPosition>")
        }
        append(
            "<RotationOffset><X>${prim.rotation.x}</X><Y>${prim.rotation.y}</Y>" +
                "<Z>${prim.rotation.z}</Z><W>${prim.rotation.w}</W></RotationOffset>",
        )
        val colorR = (prim.textColor ushr 16) and 0xFF
        val colorG = (prim.textColor ushr 8) and 0xFF
        val colorB = prim.textColor and 0xFF
        val colorA = (prim.textColor ushr 24) and 0xFF
        append("<Color><R>$colorR</R><G>$colorG</G><B>$colorB</B><A>$colorA</A></Color>")
        append("<Text>${escapeXml(prim.text.orEmpty())}</Text>")
        append("<LinkNum>$linkNum</LinkNum>")
        append("<ClickAction>${prim.clickAction}</ClickAction>")

        append("<Shape>")
        append("<ProfileCurve>${p.profileCurve and 0xFF}</ProfileCurve>")
        prim.textures?.let { te ->
            append("<TextureEntry>${Base64.Default.encode(te.serialize())}</TextureEntry>")
        }
        append("<PathBegin>$pathBegin</PathBegin>")
        append("<PathCurve>${p.pathCurve and 0xFF}</PathCurve>")
        append("<PathEnd>$pathEnd</PathEnd>")
        append("<PathRadiusOffset>${s8(p.radiusOffset)}</PathRadiusOffset>")
        append("<PathRevolutions>$revolutions</PathRevolutions>")
        append("<PathScaleX>$pathScaleX</PathScaleX>")
        append("<PathScaleY>$pathScaleY</PathScaleY>")
        append("<PathShearX>${s8(p.shearX)}</PathShearX>")
        append("<PathShearY>${s8(p.shearY)}</PathShearY>")
        append("<PathSkew>${s8(p.skew)}</PathSkew>")
        append("<PathTaperX>${s8(p.taperX)}</PathTaperX>")
        append("<PathTaperY>${s8(p.taperY)}</PathTaperY>")
        append("<PathTwist>${s8(p.twist)}</PathTwist>")
        append("<PathTwistBegin>${s8(p.twistBegin)}</PathTwistBegin>")
        append("<PCode>${prim.pcode and 0xFF}</PCode>")
        append("<ProfileBegin>$profileBegin</ProfileBegin>")
        append("<ProfileEnd>$profileEnd</ProfileEnd>")
        append("<ProfileHollow>$profileHollow</ProfileHollow>")
        append("<State>0</State>")
        append("<ProfileShape>${profileShapeName(p.profileCurve and 7)}</ProfileShape>")
        append("<HollowShape>Same</HollowShape>")
        val sculptUuid = prim.sculpt?.assetId ?: ZERO_UUID
        val sculptType = prim.sculpt?.type ?: 0
        append("<SculptTexture><Guid>$sculptUuid</Guid></SculptTexture>")
        append("<SculptType>$sculptType</SculptType>")
        encodeExtraParams(prim)?.let { extra ->
            append("<ExtraParams>${Base64.Default.encode(extra)}</ExtraParams>")
        }
        append("</Shape>")

        append("<Scale><X>${prim.sx}</X><Y>${prim.sy}</Y><Z>${prim.sz}</Z></Scale>")
        append("<ParentID>${prim.parentId}</ParentID>")
        append("<Flags>${formatObjectFlags(prim.updateFlags)}</Flags>")
        append("</SceneObjectPart>")
    }

    private fun parseSceneObjectGroup(
        doc: Document,
        entryName: String,
        nextLocalIdProvider: () -> Long,
        remainingPrimBudget: Int,
        maxPrims: Int,
    ): List<LocalScenePrim> {
        val rootEl = doc.documentElement ?: return emptyList()
        val groupEl = when (rootEl.tagName) {
            "SceneObjectGroup" -> rootEl
            else -> XmlSupport.firstChildByTag(rootEl, "SceneObjectGroup") ?: rootEl
        }
        val rootPartWrapper = XmlSupport.firstChildByTag(groupEl, "RootPart")
        val rootPartEl = XmlSupport.firstChildByTag(rootPartWrapper, "SceneObjectPart")
            ?: XmlSupport.firstChildByTag(groupEl, "SceneObjectPart")
            ?: return emptyList()

        val result = ArrayList<LocalScenePrim>()
        if (result.size >= remainingPrimBudget) {
            throw OarLimitExceededException(
                limitType = OarLimitType.MAX_PRIMS,
                limitValue = maxPrims.toLong(),
                message = "OAR archive exceeds maximum prim count ($maxPrims)",
            )
        }

        val rootLocalId = nextLocalIdProvider()
        val fallbackName = entryName.substringAfterLast('/').substringBeforeLast('.')
        val rootPrim = parseSceneObjectPart(
            partEl = rootPartEl,
            localId = rootLocalId,
            parentId = 0L,
            defaultLinkOrder = 0,
            isRoot = true,
            fallbackName = fallbackName,
        )
        result += rootPrim

        val otherPartsEl = XmlSupport.firstChildByTag(groupEl, "OtherParts")
        if (otherPartsEl != null) {
            val childPartElements = ArrayList<Element>()
            for (child in XmlSupport.childElements(otherPartsEl)) {
                when (child.tagName) {
                    "Part" -> XmlSupport.firstChildByTag(child, "SceneObjectPart")?.let { childPartElements += it }
                    "SceneObjectPart" -> childPartElements += child
                }
            }
            childPartElements.forEachIndexed { idx, childPartEl ->
                if (result.size >= remainingPrimBudget) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_PRIMS,
                        limitValue = maxPrims.toLong(),
                        message = "OAR archive exceeds maximum prim count ($maxPrims)",
                    )
                }
                val childLocalId = nextLocalIdProvider()
                result += parseSceneObjectPart(
                    partEl = childPartEl,
                    localId = childLocalId,
                    parentId = rootLocalId,
                    defaultLinkOrder = idx + 2,
                    isRoot = false,
                    fallbackName = "$fallbackName-part-${idx + 2}",
                )
            }
        }
        return result
    }

    private fun parseSceneObjectPart(
        partEl: Element,
        localId: Long,
        parentId: Long,
        defaultLinkOrder: Int,
        isRoot: Boolean,
        fallbackName: String,
    ): LocalScenePrim {
        val parsedUuid = parseGuidChild(partEl, "UUID")
        val fullId =
            if (parsedUuid != null && parsedUuid != ZERO_UUID && parsedUuid.mostSignificantBits != 0x1234L) {
                parsedUuid
            } else {
                UUID(0x1234, localId)
            }
        val name = childText(partEl, "Name")?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackName

        val posEl = if (isRoot) {
            XmlSupport.firstChildByTag(partEl, "GroupPosition")
                ?: XmlSupport.firstChildByTag(partEl, "OffsetPosition")
        } else {
            XmlSupport.firstChildByTag(partEl, "OffsetPosition")
        }
        val (x, y, z) = if (isRoot) {
            val rawX = childFloat(posEl, "X")?.takeIf { it.isFinite() } ?: 128f
            val rawY = childFloat(posEl, "Y")?.takeIf { it.isFinite() } ?: 128f
            val rawZ = childFloat(posEl, "Z")?.takeIf { it.isFinite() } ?: (LocalGridServer.TERRAIN_HEIGHT + 1f)
            Triple(rawX.coerceIn(0f, 256f), rawY.coerceIn(0f, 256f), rawZ.coerceIn(0f, 4096f))
        } else {
            val rawX = childFloat(posEl, "X")?.takeIf { it.isFinite() } ?: 0f
            val rawY = childFloat(posEl, "Y")?.takeIf { it.isFinite() } ?: 0f
            val rawZ = childFloat(posEl, "Z")?.takeIf { it.isFinite() } ?: 0f
            Triple(rawX.coerceIn(-256f, 256f), rawY.coerceIn(-256f, 256f), rawZ.coerceIn(-256f, 256f))
        }

        val scaleEl = XmlSupport.firstChildByTag(partEl, "Scale")
        val sx = childFloat(scaleEl, "X")?.takeIf { it.isFinite() }?.coerceIn(0.01f, 64f) ?: 1f
        val sy = childFloat(scaleEl, "Y")?.takeIf { it.isFinite() }?.coerceIn(0.01f, 64f) ?: 1f
        val sz = childFloat(scaleEl, "Z")?.takeIf { it.isFinite() }?.coerceIn(0.01f, 64f) ?: 1f

        val rotEl = XmlSupport.firstChildByTag(partEl, "RotationOffset")
        val rotation = parseRotation(rotEl)

        val text = childText(partEl, "Text")?.takeIf { it.isNotEmpty() }
        val textColor = parseColor(XmlSupport.firstChildByTag(partEl, "Color"))
        val clickAction = childInt(partEl, "ClickAction")?.coerceIn(0, 255) ?: ClickAction.TOUCH
        val updateFlags = parseObjectFlags(childText(partEl, "Flags"))
        val linkOrder = if (isRoot) {
            0
        } else {
            childInt(partEl, "LinkNum")?.takeIf { it > 0 } ?: defaultLinkOrder
        }

        val shapeEl = XmlSupport.firstChildByTag(partEl, "Shape")
        val pcode = (childInt(shapeEl, "PCode") ?: childInt(partEl, "PCode"))?.coerceIn(0, 255) ?: PCode.PRIM
        val params = parseShapeParams(shapeEl)
        val textures = decodeBase64Child(shapeEl, "TextureEntry")?.takeIf { it.isNotEmpty() }?.let { bytes ->
            runCatching { TextureEntry.parse(bytes) }.getOrNull()
        }
        val extra = decodeBase64Child(shapeEl, "ExtraParams")?.takeIf { it.isNotEmpty() }?.let(::decodeExtraParams)
            ?: DecodedExtraParams()

        val sculptFromShape = run {
            val tex = parseGuidChild(shapeEl, "SculptTexture")
            val type = childInt(shapeEl, "SculptType") ?: 0
            if (tex != null && tex != ZERO_UUID && type != 0) SculptInfo(tex, type and 0xFF) else null
        }
        val sculpt = extra.sculpt ?: sculptFromShape

        val particles = decodeBase64Child(partEl, "ParticleSystem")?.takeIf { it.isNotEmpty() }?.let { bytes ->
            runCatching { ParticleParams.parse(bytes, 0, bytes.size) }.getOrNull()
        }

        return LocalScenePrim(
            localId = localId,
            name = name,
            x = x,
            y = y,
            z = z,
            sx = sx,
            sy = sy,
            sz = sz,
            fullId = fullId,
            parentId = parentId,
            linkOrder = linkOrder,
            rotation = rotation,
            params = params,
            textures = textures,
            materialIds = extra.materialIds,
            light = extra.light,
            lightImage = extra.lightImage,
            flexible = extra.flexible,
            sculpt = sculpt,
            reflectionProbe = extra.reflectionProbe,
            particles = particles,
            isAnimesh = extra.isAnimesh,
            pcode = pcode,
            clickAction = clickAction,
            updateFlags = updateFlags,
            text = text,
            textColor = textColor,
        )
    }

    private fun parseShapeParams(shapeEl: Element?): PrimParams {
        if (shapeEl == null) return PrimParams()
        fun s8(tag: String, default: Float = 0f): Float {
            val raw = childInt(shapeEl, tag) ?: return default
            return raw.toByte().toInt() * 0.01f
        }
        val pathCurve = childInt(shapeEl, "PathCurve")?.and(0xFF) ?: 0x10
        val profileCurve = childInt(shapeEl, "ProfileCurve")?.and(0xFF) ?: 1
        val pathBegin = (childInt(shapeEl, "PathBegin") ?: 0).coerceIn(0, 50_000) * CUT_STEP
        val pathEnd = (50_000 - (childInt(shapeEl, "PathEnd") ?: 0).coerceIn(0, 50_000)) * CUT_STEP
        val pathScaleX = (200 - (childInt(shapeEl, "PathScaleX") ?: 100).coerceIn(0, 255)) * 0.01f
        val pathScaleY = (200 - (childInt(shapeEl, "PathScaleY") ?: 100).coerceIn(0, 255)) * 0.01f
        val shearX = s8("PathShearX")
        val shearY = s8("PathShearY")
        val twist = s8("PathTwist")
        val twistBegin = s8("PathTwistBegin")
        val radiusOffset = s8("PathRadiusOffset")
        val taperX = s8("PathTaperX")
        val taperY = s8("PathTaperY")
        val revolutions = (childInt(shapeEl, "PathRevolutions") ?: 0).coerceIn(0, 255) * 0.015f + 1f
        val skew = s8("PathSkew")
        val profileBegin = (childInt(shapeEl, "ProfileBegin") ?: 0).coerceIn(0, 50_000) * CUT_STEP
        val profileEnd = (50_000 - (childInt(shapeEl, "ProfileEnd") ?: 0).coerceIn(0, 50_000)) * CUT_STEP
        val profileHollow = (childInt(shapeEl, "ProfileHollow") ?: 0).coerceIn(0, 50_000) * CUT_STEP
        return PrimParams(
            pathCurve = pathCurve,
            profileCurve = profileCurve,
            pathBegin = pathBegin,
            pathEnd = pathEnd,
            pathScaleX = pathScaleX,
            pathScaleY = pathScaleY,
            shearX = shearX,
            shearY = shearY,
            twist = twist,
            twistBegin = twistBegin,
            radiusOffset = radiusOffset,
            taperX = taperX,
            taperY = taperY,
            revolutions = revolutions,
            skew = skew,
            profileBegin = profileBegin,
            profileEnd = profileEnd,
            profileHollow = profileHollow,
        )
    }

    private fun encodeExtraParams(obj: LocalScenePrim): ByteArray? {
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        obj.flexible?.let { blocks += FlexibleParams.EXTRA_PARAM_FLEXIBLE to it.encode() }
        obj.light?.let { blocks += PARAMS_LIGHT to it.encode() }
        obj.lightImage?.let { blocks += PARAMS_LIGHT_IMAGE to it.encode() }
        obj.sculpt?.let { sculpt ->
            blocks += PARAMS_SCULPT to sculpt.encode()
        }
        if (obj.isAnimesh) {
            blocks += ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH to ExtendedMeshFlags.encode(true)
        }
        if (obj.materialIds.isNotEmpty() && obj.materialIds.size <= 255) {
            blocks += PARAMS_RENDER_MATERIAL to renderMaterialPayload(obj.materialIds)
        }
        obj.reflectionProbe?.let { blocks += PARAMS_REFLECTION_PROBE to it.encode() }
        if (blocks.isEmpty()) return null
        val writer = WireWriter().u8(blocks.size)
        for ((type, payload) in blocks) {
            writer.u16(type).u32(payload.size.toLong()).bytes(payload)
        }
        return writer.toByteArray()
    }

    private data class DecodedExtraParams(
        val sculpt: SculptInfo? = null,
        val flexible: FlexibleParams? = null,
        val isAnimesh: Boolean = false,
        val materialIds: List<UUID> = emptyList(),
        val light: LightParams? = null,
        val lightImage: LightImageParams? = null,
        val reflectionProbe: ReflectionProbeParams? = null,
    )

    private fun decodeExtraParams(bytes: ByteArray): DecodedExtraParams {
        if (bytes.isEmpty()) return DecodedExtraParams()
        var pos = 0
        val count = bytes[pos++].toInt() and 0xFF
        var sculpt: SculptInfo? = null
        var flexible: FlexibleParams? = null
        var isAnimesh = false
        var materialIds: List<UUID> = emptyList()
        var light: LightParams? = null
        var lightImage: LightImageParams? = null
        var reflectionProbe: ReflectionProbeParams? = null

        repeat(count) {
            if (pos + 6 > bytes.size) return DecodedExtraParams(sculpt, flexible, isAnimesh, materialIds, light, lightImage, reflectionProbe)
            val type = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
            val lenLong = (bytes[pos + 2].toLong() and 0xFFL) or
                ((bytes[pos + 3].toLong() and 0xFFL) shl 8) or
                ((bytes[pos + 4].toLong() and 0xFFL) shl 16) or
                ((bytes[pos + 5].toLong() and 0xFFL) shl 24)
            pos += 6
            if (lenLong < 0L || lenLong > (bytes.size - pos).toLong()) {
                return DecodedExtraParams(sculpt, flexible, isAnimesh, materialIds, light, lightImage, reflectionProbe)
            }
            val len = lenLong.toInt()
            when (type) {
                FlexibleParams.EXTRA_PARAM_FLEXIBLE -> if (len >= 16) {
                    flexible = FlexibleParams.parse(bytes.copyOfRange(pos, pos + 16))
                }

                PARAMS_SCULPT, PARAMS_SCULPT_ALT -> if (len >= 17) {
                    val uuid = readBigEndianUuid(bytes, pos)
                    val sculptType = bytes[pos + 16].toInt() and 0xFF
                    sculpt = SculptInfo(uuid, sculptType)
                }

                ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH -> if (len >= 4) {
                    isAnimesh = ExtendedMeshFlags.isAnimesh(bytes.copyOfRange(pos, pos + len))
                }

                PARAMS_LIGHT -> if (len >= 16) {
                    light = LightParams.parse(bytes.copyOfRange(pos, pos + 16))
                }

                PARAMS_LIGHT_IMAGE -> if (len >= 28) {
                    lightImage = LightImageParams.parse(bytes.copyOfRange(pos, pos + 28))
                }

                PARAMS_RENDER_MATERIAL -> if (len >= 1) {
                    materialIds = runCatching {
                        parseRenderMaterialParams(bytes.copyOfRange(pos, pos + len))
                    }.getOrDefault(emptyList())
                }

                PARAMS_REFLECTION_PROBE -> if (len >= REFLECTION_PROBE_PAYLOAD_SIZE) {
                    reflectionProbe = ReflectionProbeParams.parse(
                        bytes.copyOfRange(pos, pos + REFLECTION_PROBE_PAYLOAD_SIZE),
                    )
                }
            }
            pos += len
        }
        return DecodedExtraParams(sculpt, flexible, isAnimesh, materialIds, light, lightImage, reflectionProbe)
    }

    private fun readBigEndianUuid(data: ByteArray, offset: Int): UUID {
        var msb = 0L
        var lsb = 0L
        for (i in 0 until 8) msb = (msb shl 8) or (data[offset + i].toLong() and 0xFFL)
        for (i in 8 until 16) lsb = (lsb shl 8) or (data[offset + i].toLong() and 0xFFL)
        return UUID(msb, lsb)
    }

    private fun parseRotation(rotEl: Element?): Quat {
        if (rotEl == null) return Quat.IDENTITY
        val x = childFloat(rotEl, "X")?.takeIf { it.isFinite() } ?: return Quat.IDENTITY
        val y = childFloat(rotEl, "Y")?.takeIf { it.isFinite() } ?: return Quat.IDENTITY
        val z = childFloat(rotEl, "Z")?.takeIf { it.isFinite() } ?: return Quat.IDENTITY
        val w = childFloat(rotEl, "W")?.takeIf { it.isFinite() } ?: return Quat.IDENTITY
        val lenSq = x * x + y * y + z * z + w * w
        if (lenSq <= 1e-8f) return Quat.IDENTITY
        return Quat(x, y, z, w).normalized()
    }

    private fun parseColor(colorEl: Element?): Int {
        if (colorEl == null) return SimObject.DEFAULT_TEXT_COLOR
        val r = childInt(colorEl, "R")?.coerceIn(0, 255) ?: return SimObject.DEFAULT_TEXT_COLOR
        val g = childInt(colorEl, "G")?.coerceIn(0, 255) ?: return SimObject.DEFAULT_TEXT_COLOR
        val b = childInt(colorEl, "B")?.coerceIn(0, 255) ?: return SimObject.DEFAULT_TEXT_COLOR
        val a = childInt(colorEl, "A")?.coerceIn(0, 255) ?: return SimObject.DEFAULT_TEXT_COLOR
        return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    private fun formatObjectFlags(flags: Long): String {
        if (flags == 0L) return "None"
        val tokens = ArrayList<String>()
        var remaining = flags
        for ((bit, name) in FLAG_BITS_TO_NAMES) {
            if ((remaining and bit) != 0L) {
                tokens += name
                remaining = remaining and bit.inv()
            }
        }
        if (remaining != 0L) {
            tokens += remaining.toString()
        }
        return tokens.joinToString(" ")
    }

    private fun parseObjectFlags(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        var bits = 0L
        for (token in text.split(WHITESPACE_REGEX)) {
            if (token.isEmpty()) continue
            val lower = token.lowercase(Locale.ROOT)
            val named = FLAG_NAMES_TO_BITS[lower]
            if (named != null) {
                bits = bits or named
            } else {
                val parsed = if (lower.startsWith("0x")) {
                    lower.removePrefix("0x").toLongOrNull(16)
                } else {
                    token.toLongOrNull()
                }
                if (parsed != null) {
                    bits = bits or parsed
                }
            }
        }
        return bits
    }

    private fun profileShapeName(profileLowNibble: Int): String = when (profileLowNibble) {
        0 -> "Circle"
        1 -> "Square"
        2 -> "IsometricTriangle"
        3 -> "EquilateralTriangle"
        4 -> "RightTriangle"
        else -> "HalfCircle"
    }

    private fun parseSafeXml(data: ByteArray, entryName: String): Document {
        val xml = decodeXmlBytes(data)
        return try {
            XmlSupport.newSafeDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid or unsafe XML in OAR entry '$entryName': ${e.message}", e)
        }
    }

    private fun decodeXmlBytes(data: ByteArray): String {
        if (data.size >= 2) {
            val b0 = data[0].toInt() and 0xFF
            val b1 = data[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(data, 2, data.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(data, 2, data.size - 2, Charsets.UTF_16BE)
        }
        if (data.size >= 3 &&
            (data[0].toInt() and 0xFF) == 0xEF &&
            (data[1].toInt() and 0xFF) == 0xBB &&
            (data[2].toInt() and 0xFF) == 0xBF
        ) {
            return String(data, 3, data.size - 3, Charsets.UTF_8)
        }
        return String(data, Charsets.UTF_8)
    }

    private fun childText(parent: Element?, tag: String): String? = XmlSupport.firstChildByTag(parent, tag)?.textContent

    private fun childInt(parent: Element?, tag: String): Int? = childText(parent, tag)?.trim()?.toIntOrNull()

    private fun childFloat(parent: Element?, tag: String): Float? = childText(parent, tag)?.trim()?.toFloatOrNull()

    private fun parseGuidChild(parent: Element?, tag: String): UUID? {
        val wrapper = XmlSupport.firstChildByTag(parent, tag) ?: return null
        val guidText = childText(wrapper, "Guid") ?: wrapper.textContent
        return guidText?.let(::parseUuidOrNull)
    }

    private fun decodeBase64Child(parent: Element?, tag: String): ByteArray? {
        val raw = childText(parent, tag)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val cleaned = raw.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        return runCatching { Base64.Default.decode(cleaned) }.getOrNull()
    }

    private fun parseUuidOrNull(raw: String): UUID? = try {
        UUID.fromString(raw.trim())
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun parseTarSize(sizeOctal: String, entryName: String): Long {
        if (sizeOctal.isEmpty()) return 0L
        if (sizeOctal.startsWith('-')) {
            throw IllegalArgumentException("Negative tar entry size '$sizeOctal' for '$entryName'")
        }
        if (!sizeOctal.all { it in '0'..'7' }) {
            throw IllegalArgumentException("Invalid tar entry size '$sizeOctal' for '$entryName'")
        }
        return sizeOctal.toLongOrNull(8)
            ?: throw IllegalArgumentException("Tar entry size overflow '$sizeOctal' for '$entryName'")
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long,
    ) : InputStream() {
        var totalBytesRead: Long = 0L
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) {
                totalBytesRead += 1L
                if (totalBytesRead > maxBytes) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = maxBytes,
                        message = "OAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                    )
                }
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val remaining = maxBytes - totalBytesRead
            val maxToRead = if (remaining <= 0L) 1 else minOf(len.toLong(), remaining + 1L).toInt()
            val n = delegate.read(b, off, maxToRead)
            if (n > 0) {
                totalBytesRead += n.toLong()
                if (totalBytesRead > maxBytes) {
                    throw OarLimitExceededException(
                        limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                        limitValue = maxBytes,
                        message = "OAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                    )
                }
            }
            return n
        }

        override fun close() {
            delegate.close()
        }
    }

    private fun escapeXml(value: String): String = XmlSupport.escapeXml(value, escapeQuotes = true)

    private fun sanitizeFileName(value: String): String = value.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "object" }

    private fun extractString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = (offset + maxLen).coerceAtMost(buf.size)
        while (end < limit && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun readFully(input: InputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val n = input.read(dest, total, dest.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, count: Long, scratch: ByteArray, entryName: String) {
        var remaining = count
        while (remaining > 0L) {
            val n = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n < 0) throw EOFException("Truncated OAR tar entry or padding '$entryName' ($remaining bytes missing)")
            remaining -= n
        }
    }

    private fun validateTarEnd(input: InputStream, scratch: ByteArray) {
        while (true) {
            val n = input.read(scratch)
            if (n < 0) return
            for (i in 0 until n) {
                if (scratch[i].toInt() != 0) throw IOException("Nonzero data follows OAR tar end marker")
            }
        }
    }

    private class CountingOutputStream(private val output: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(value: Int) {
            output.write(value)
            bytesWritten += 1L
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.write(bytes, offset, length)
            bytesWritten += length.toLong()
        }
    }

    private const val EXPORT_BUFFER_BYTES = 8192

    private class ExportGzipStream(output: OutputStream) : GZIPOutputStream(output, EXPORT_BUFFER_BYTES) {
        fun release() {
            def.end()
        }
    }

    private class TarWriter(private val out: OutputStream) {

        fun add(name: String, data: ByteArray) {
            val h = ByteArray(512)
            fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            if (nameBytes.size <= 99) {
                put(0, name)
            } else {
                val split = name.lastIndexOf('/')
                if (split in 1..154 && name.length - split - 1 <= 99) {
                    put(0, name.substring(split + 1))
                    put(345, name.substring(0, split))
                } else {
                    put(0, name.take(99))
                }
            }
            put(100, "0000644\u0000")
            put(108, "0000000\u0000")
            put(116, "0000000\u0000")
            put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
            put(136, String.format(Locale.ROOT, "%011o\u0000", System.currentTimeMillis() / 1000L))
            put(156, "0")
            put(257, "ustar\u000000")
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            put(148, String.format(Locale.ROOT, "%06o\u0000 ", h.sumOf { it.toInt() and 0xFF }))
            out.write(h)
            out.write(data)
            val rem = (512 - data.size % 512) % 512
            if (rem > 0) out.write(ByteArray(rem))
        }

        fun finish() {
            out.write(ByteArray(1024))
        }
    }
}
