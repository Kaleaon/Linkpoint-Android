package app.linkpoint.core.sim

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PARAMS_LIGHT
import app.linkpoint.core.scene.PARAMS_LIGHT_IMAGE
import app.linkpoint.core.scene.PARAMS_REFLECTION_PROBE
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.PARAMS_SCULPT
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.REFLECTION_PROBE_PAYLOAD_SIZE
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WIRE_OVERRIDE_TEXTURE_SLOTS
import app.linkpoint.core.scene.parseRenderMaterialParams
import app.linkpoint.core.scene.renderMaterialPayload
import app.linkpoint.core.util.XmlSupport
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.util.Locale
import java.util.UUID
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
    val physicalMaterial: Int = PhysicalMaterial.WOOD,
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
    val flattenedPrimCount: Int = 0,
    val brokenCycleCount: Int = 0,
) {
    val hasNormalizationWarnings: Boolean get() = flattenedPrimCount > 0 || brokenCycleCount > 0
}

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
    private const val DYN_ATTRS_NAMESPACE = "Linkpoint"
    private const val DYN_ATTRS_KEY_MATERIAL_OVERRIDES = "faceMaterialOverrides"
    private const val DYN_ATTRS_KEY_LEGACY_MATERIALS = "faceLegacyMaterials"
    private val ZERO_UUID = UUID(0L, 0L)

    private val ASSET_PREFIX_UUID_REGEX =
        Regex("""^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:_(.+))?$""")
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
                addRef(te.default.materialId, ASSET_TYPE_MATERIAL)
                for (faceIdx in te.explicitFaces) {
                    val face = te.face(faceIdx)
                    addRef(face.textureId, ASSET_TYPE_TEXTURE)
                    addRef(face.materialId, ASSET_TYPE_MATERIAL)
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
            for (item in prim.taskInventory) {
                addRef(item.assetId, item.assetType)
            }
        }
        return refs
    }

    private data class NormalizedLinkset(
        val root: LocalScenePrim,
        val children: List<LocalScenePrim>,
    )

    private data class LinksetNormalizationPlan(
        val groups: List<NormalizedLinkset>,
        val flattenedPrimCount: Int,
        val brokenCycleCount: Int,
    )

    private fun normalizeLinksets(prims: List<LocalScenePrim>): LinksetNormalizationPlan {
        val primById = LinkedHashMap<Long, LocalScenePrim>(prims.size)
        for (prim in prims) {
            primById[prim.localId] = prim
        }
        val effectiveParent = LinkedHashMap<Long, Long?>(primById.size)
        for ((id, prim) in primById) {
            effectiveParent[id] = if (prim.parentId != 0L && prim.parentId in primById) prim.parentId else null
        }

        // Detect and deterministically break every parent cycle by promoting the lowest localId in the cycle.
        val visitState = HashMap<Long, Int>(primById.size) // 0 = unvisited, 1 = visiting, 2 = done
        var brokenCycleCount = 0
        for (startId in primById.keys) {
            if ((visitState[startId] ?: 0) != 0) continue
            val path = ArrayList<Long>()
            val indexInPath = HashMap<Long, Int>()
            var curr: Long? = startId
            while (curr != null && (visitState[curr] ?: 0) == 0) {
                indexInPath[curr] = path.size
                path.add(curr)
                visitState[curr] = 1
                curr = effectiveParent[curr]
            }
            if (curr != null && visitState[curr] == 1) {
                val cycleStart = indexInPath.getValue(curr)
                var promotedRootId = path[cycleStart]
                for (i in (cycleStart + 1) until path.size) {
                    if (path[i] < promotedRootId) promotedRootId = path[i]
                }
                effectiveParent[promotedRootId] = null
                brokenCycleCount++
            }
            for (nodeId in path) {
                visitState[nodeId] = 2
            }
        }

        val roots = ArrayList<LocalScenePrim>()
        val childrenByParent = LinkedHashMap<Long, MutableList<LocalScenePrim>>()
        for ((id, prim) in primById) {
            val parentId = effectiveParent[id]
            if (parentId == null) {
                roots.add(if (prim.parentId == 0L) prim else prim.copy(parentId = 0L))
            } else {
                childrenByParent.getOrPut(parentId) { ArrayList() }.add(prim)
            }
        }

        var flattenedPrimCount = 0
        val groups = ArrayList<NormalizedLinkset>(roots.size)
        for (root in roots) {
            val flattenedChildren = ArrayList<LocalScenePrim>()
            fun collectDescendants(
                parentId: Long,
                depth: Int,
                parentOffset: Vec3,
                parentRot: Quat,
            ) {
                val direct = childrenByParent[parentId]
                    ?.sortedWith(compareBy<LocalScenePrim> { it.linkOrder }.thenBy { it.localId })
                    ?: return
                for (child in direct) {
                    val childOffset = Vec3(child.x, child.y, child.z)
                    val childRot = child.rotation.normalized()
                    val (composedOffset, composedRot) = if (depth == 1) {
                        childOffset to childRot
                    } else {
                        flattenedPrimCount++
                        (parentOffset + parentRot.rotate(childOffset)) to (parentRot * childRot).normalized()
                    }
                    val normalizedChild = if (depth == 1) {
                        child
                    } else {
                        child.copy(
                            x = composedOffset.x,
                            y = composedOffset.y,
                            z = composedOffset.z,
                            rotation = composedRot,
                            parentId = root.localId,
                        )
                    }
                    flattenedChildren.add(normalizedChild)
                    collectDescendants(child.localId, depth + 1, composedOffset, composedRot)
                }
            }
            collectDescendants(root.localId, 1, Vec3.ZERO, Quat.IDENTITY)
            groups.add(NormalizedLinkset(root = root, children = flattenedChildren))
        }
        return LinksetNormalizationPlan(
            groups = groups,
            flattenedPrimCount = flattenedPrimCount,
            brokenCycleCount = brokenCycleCount,
        )
    }

    fun exportOar(
        regionName: String,
        prims: List<LocalScenePrim>,
        output: OutputStream,
        assets: Map<UUID, OarArchiveAsset> = emptyMap(),
    ): OarExportResult {
        val nonEmptyAssets = assets.values.filter { it.data.isNotEmpty() }
        val plan = normalizeLinksets(prims)
        var writtenPrimCount = 0
        val bytesWritten = OpenSimTarArchive.writeGzip(output) { tar ->
            writtenPrimCount = writeOarTar(tar, regionName, plan.groups, nonEmptyAssets)
        }
        return OarExportResult(
            primCount = writtenPrimCount,
            bytesWritten = bytesWritten,
            assetCount = nonEmptyAssets.size,
            flattenedPrimCount = plan.flattenedPrimCount,
            brokenCycleCount = plan.brokenCycleCount,
        )
    }

    private fun writeOarTar(
        tar: OpenSimTarArchive.TarWriter,
        regionName: String,
        groups: List<NormalizedLinkset>,
        nonEmptyAssets: List<OarArchiveAsset>,
    ): Int {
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

        var writtenPrimCount = 0
        groups.forEachIndexed { idx, group ->
            val objXml = serializeSceneObjectGroup(group.root, group.children)
            val fileName = "objects/${sanitizeFileName(group.root.name)}_${idx + 1}_${group.root.fullId}.xml"
            tar.add(fileName, objXml.toByteArray(Charsets.UTF_8))
            writtenPrimCount += 1 + group.children.size
        }

        for (asset in nonEmptyAssets) {
            val suffix = asset.extension.trim().ifEmpty { assetFileSuffixForType(asset.assetType) }
            val assetPath = "assets/${asset.assetId}_$suffix"
            tar.add(assetPath, asset.data)
        }
        return writtenPrimCount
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

        OpenSimTarArchive.forEachGzipEntry(
            input = input,
            maxEntries = limits.maxEntries,
            maxTotalDecompressedBytes = limits.maxTotalDecompressedBytes,
            strictEof = true,
            archiveLabel = "OAR",
            onMaxEntriesExceeded = { maxEntries ->
                OarLimitExceededException(
                    limitType = OarLimitType.MAX_ENTRIES,
                    limitValue = maxEntries.toLong(),
                    message = "OAR archive exceeds maximum tar entry count ($maxEntries)",
                )
            },
            onMaxDecompressedBytesExceeded = { maxBytes ->
                OarLimitExceededException(
                    limitType = OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES,
                    limitValue = maxBytes,
                    message = "OAR archive exceeds maximum decompressed size ($maxBytes bytes)",
                )
            },
            onMalformedPath = ::OarMalformedPathException,
        ) { entry ->
            val entryName = entry.name
            val size = entry.size
            val lower = entryName.lowercase(Locale.ROOT)
            val isDirectory = entry.isDirectory
            val isAssetEntry = lower.startsWith("assets/") && !isDirectory
            val isSettingsXml = !isDirectory && lower.startsWith("settings/") && lower.endsWith(".xml")
            val isObjectXml = !isDirectory && lower.startsWith("objects/") && lower.endsWith(".xml")

            if (!isAssetEntry && !isSettingsXml && !isObjectXml) {
                entry.skip()
                return@forEachGzipEntry
            }

            if (isAssetEntry) {
                assetEntryCount++
                val fileName = entryName.substringAfterLast('/')
                val match = ASSET_PREFIX_UUID_REGEX.matchEntire(fileName)
                val assetId = match?.groupValues?.get(1)?.let(OpenSimTarArchive::parseUuidOrNull)
                val priorSize = if (assetId != null) assets[assetId]?.data?.size?.toLong() ?: 0L else 0L
                val isNewAsset = assetId != null && assetId !in assets
                val fitsEntryBudget = size > 0L && size <= limits.maxEntryBytes
                val fitsAssetCount = !isNewAsset || assets.size < limits.maxAssetCount
                val fitsAssetBytes = size <= limits.maxAssetBytes &&
                    (loadedAssetBytes - priorSize) <= limits.maxAssetBytes - size

                if (assetId == null || !fitsEntryBudget || !fitsAssetCount || !fitsAssetBytes) {
                    entry.skip()
                    skippedAssetCount++
                    return@forEachGzipEntry
                }

                val data = entry.readBytes(
                    requireFull = true,
                    truncatedMessage = "Truncated OAR asset entry '$entryName'",
                )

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
                return@forEachGzipEntry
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

            val data = entry.readBytes()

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
        return OarImportResult(
            prims = prims,
            assetEntryCount = assetEntryCount,
            regionName = regionName,
            assets = assets,
            loadedAssetCount = assets.size,
            skippedAssetCount = skippedAssetCount,
        )
    }

    internal fun validateAndNormalizeEntryPath(rawPath: String): String = OpenSimTarArchive.validateAndNormalizeEntryPath(
        rawPath = rawPath,
        archiveLabel = "OAR",
        onMalformedPath = ::OarMalformedPathException,
    )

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
        append("<Material>${prim.physicalMaterial and PhysicalMaterial.MASK}</Material>")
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
        if (prim.mediaEntries.isNotEmpty()) {
            val llsdPayload = prim.mediaEntries.map { it?.let(ObjectMedia::serializeEntry) }
            val llsdXml = stripXmlProlog(Llsd.toXml(llsdPayload))
            append("<Media>${escapeXml(llsdXml)}</Media>")
        }
        append("</Shape>")

        append("<Scale><X>${prim.sx}</X><Y>${prim.sy}</Y><Z>${prim.sz}</Z></Scale>")
        append("<ParentID>${prim.parentId}</ParentID>")
        append("<Flags>${formatObjectFlags(prim.updateFlags)}</Flags>")
        prim.textureAnim?.let { anim ->
            append("<TextureAnimation>${Base64.Default.encode(encodeTextureAnim(anim))}</TextureAnimation>")
        }
        prim.particles?.let { particles ->
            append("<ParticleSystem>${Base64.Default.encode(particles.encode())}</ParticleSystem>")
        }
        prim.physicsData?.clamped()?.let { phys ->
            append("<PhysicsShapeType>${phys.physicsShapeType}</PhysicsShapeType>")
            append("<Density>${phys.density}</Density>")
            append("<Friction>${phys.friction}</Friction>")
            append("<Restitution>${phys.restitution}</Restitution>")
            append("<GravityModifier>${phys.gravityMultiplier}</GravityModifier>")
        }
        prim.inspectInfo?.let { info ->
            info.creatorId?.let { append("<CreatorID><Guid>$it</Guid></CreatorID>") }
            info.ownerId?.let { append("<OwnerID><Guid>$it</Guid></OwnerID>") }
            info.groupId?.let { append("<GroupID><Guid>$it</Guid></GroupID>") }
            info.lastOwnerId?.let { append("<LastOwnerID><Guid>$it</Guid></LastOwnerID>") }
            append("<Description>${escapeXml(info.description)}</Description>")
            append("<TouchName>${escapeXml(info.touchName)}</TouchName>")
            append("<SitName>${escapeXml(info.sitName)}</SitName>")
            append("<CreationDate>${info.creationDate}</CreationDate>")
            append("<ObjectSaleType>${info.saleType}</ObjectSaleType>")
            append("<SalePrice>${info.salePrice}</SalePrice>")
            append("<BaseMask>${info.baseMask}</BaseMask>")
            append("<OwnerMask>${info.ownerMask}</OwnerMask>")
            append("<GroupMask>${info.groupMask}</GroupMask>")
            append("<EveryoneMask>${info.everyoneMask}</EveryoneMask>")
            append("<NextOwnerMask>${info.nextOwnerMask}</NextOwnerMask>")
        }
        if (prim.taskInventory.isNotEmpty()) {
            append("<TaskInventory>")
            for (item in prim.taskInventory) {
                append(serializeTaskInventoryItem(item))
            }
            append("</TaskInventory>")
        }
        serializeDynAttrs(prim)?.let { append(it) }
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
        val physicalMaterial = childInt(partEl, "Material")?.and(PhysicalMaterial.MASK) ?: PhysicalMaterial.WOOD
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
        val textureAnim = decodeBase64Child(partEl, "TextureAnimation")?.takeIf { it.isNotEmpty() }?.let { bytes ->
            runCatching { TextureAnimParams.parse(bytes) }.getOrNull()
        }
        val physicsData = parsePhysicsData(partEl)
        val inspectInfo = parseInspectInfo(partEl, fullId, name)
        val taskInventory = parseTaskInventory(partEl, fullId)
        val mediaEntries = parseMediaEntries(shapeEl, partEl)
        val (faceMaterialOverrides, faceLegacyMaterials) = parseDynAttrs(partEl)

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
            physicsData = physicsData,
            sculpt = sculpt,
            reflectionProbe = extra.reflectionProbe,
            textureAnim = textureAnim,
            particles = particles,
            isAnimesh = extra.isAnimesh,
            pcode = pcode,
            physicalMaterial = physicalMaterial,
            clickAction = clickAction,
            updateFlags = updateFlags,
            text = text,
            textColor = textColor,
            mediaEntries = mediaEntries,
            inspectInfo = inspectInfo,
            taskInventory = taskInventory,
            faceMaterialOverrides = faceMaterialOverrides,
            faceLegacyMaterials = faceLegacyMaterials,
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
        val xml = XmlSupport.decodeXmlBytes(data)
        return try {
            XmlSupport.newSafeDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid or unsafe XML in OAR entry '$entryName': ${e.message}", e)
        }
    }

    private fun childText(parent: Element?, tag: String): String? = XmlSupport.firstChildByTag(parent, tag)?.textContent

    private fun childInt(parent: Element?, tag: String): Int? = childText(parent, tag)?.trim()?.toIntOrNull()

    private fun childLong(parent: Element?, tag: String): Long? = childText(parent, tag)?.trim()?.toLongOrNull()

    private fun childFloat(parent: Element?, tag: String): Float? = childText(parent, tag)?.trim()?.toFloatOrNull()

    private fun childBool(parent: Element?, tag: String): Boolean? = when (childText(parent, tag)?.trim()?.lowercase(Locale.ROOT)) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    private fun serializeTaskInventoryItem(item: TaskInventoryItem): String = buildString {
        append("<TaskInventoryItem>")
        append("<AssetID><Guid>${item.assetId ?: ZERO_UUID}</Guid></AssetID>")
        append("<BasePermissions>${item.baseMask}</BasePermissions>")
        append("<CreationDate>${item.creationDate}</CreationDate>")
        append("<CreatorID><Guid>${item.creatorId ?: ZERO_UUID}</Guid></CreatorID>")
        append("<Description>${escapeXml(item.description)}</Description>")
        append("<EveryonePermissions>${item.everyoneMask}</EveryonePermissions>")
        append("<Flags>${item.flags}</Flags>")
        append("<GroupID><Guid>${item.groupId ?: ZERO_UUID}</Guid></GroupID>")
        append("<GroupPermissions>${item.groupMask}</GroupPermissions>")
        append("<InvType>${item.invType}</InvType>")
        append("<ItemID><Guid>${item.itemId}</Guid></ItemID>")
        append("<OldItemID><Guid>${item.itemId}</Guid></OldItemID>")
        append("<LastOwnerID><Guid>${item.lastOwnerId ?: ZERO_UUID}</Guid></LastOwnerID>")
        append("<Name>${escapeXml(item.name)}</Name>")
        append("<NextPermissions>${item.nextOwnerMask}</NextPermissions>")
        append("<OwnerID><Guid>${item.ownerId ?: ZERO_UUID}</Guid></OwnerID>")
        append("<CurrentPermissions>${item.ownerMask}</CurrentPermissions>")
        append("<ParentID><Guid>${item.parentId}</Guid></ParentID>")
        append("<ParentPartID><Guid>${item.parentId}</Guid></ParentPartID>")
        append("<PermsGranter><Guid>$ZERO_UUID</Guid></PermsGranter>")
        append("<PermsMask>0</PermsMask>")
        append("<Type>${item.assetType}</Type>")
        append("<OwnerChanged>false</OwnerChanged>")
        append("<SalePrice>${item.salePrice}</SalePrice>")
        append("<SaleType>${item.saleType}</SaleType>")
        append("<GroupOwned>${item.groupOwned}</GroupOwned>")
        append("</TaskInventoryItem>")
    }

    private fun parsePhysicsData(partEl: Element): ObjectPhysicsData? {
        val shapeEl = XmlSupport.firstChildByTag(partEl, "PhysicsShapeType")
        val densityEl = XmlSupport.firstChildByTag(partEl, "Density")
        val frictionEl = XmlSupport.firstChildByTag(partEl, "Friction")
        val restitutionEl = XmlSupport.firstChildByTag(partEl, "Restitution")
        val gravityEl = XmlSupport.firstChildByTag(partEl, "GravityModifier")
            ?: XmlSupport.firstChildByTag(partEl, "GravityMultiplier")
        if (shapeEl == null && densityEl == null && frictionEl == null && restitutionEl == null && gravityEl == null) {
            return null
        }
        val shapeType = shapeEl?.textContent?.trim()?.toIntOrNull() ?: ObjectPhysicsData.PHYSICS_SHAPE_PRIM
        val density = densityEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?: ObjectPhysicsData.DEFAULT_DENSITY
        val friction = frictionEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?: ObjectPhysicsData.DEFAULT_FRICTION
        val restitution = restitutionEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?: ObjectPhysicsData.DEFAULT_RESTITUTION
        val gravity = gravityEl?.textContent?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?: ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER
        return ObjectPhysicsData(
            physicsShapeType = shapeType,
            density = density,
            friction = friction,
            restitution = restitution,
            gravityMultiplier = gravity,
        ).clamped()
    }

    private fun parseInspectInfo(partEl: Element, fullId: UUID, name: String): ObjectInspectInfo? {
        val hasAny = INSPECT_TAGS.any { XmlSupport.firstChildByTag(partEl, it) != null }
        if (!hasAny) return null
        return ObjectInspectInfo(
            objectId = fullId,
            creatorId = parseGuidChild(partEl, "CreatorID")?.takeUnless { it == ZERO_UUID },
            ownerId = parseGuidChild(partEl, "OwnerID")?.takeUnless { it == ZERO_UUID },
            groupId = parseGuidChild(partEl, "GroupID")?.takeUnless { it == ZERO_UUID },
            lastOwnerId = parseGuidChild(partEl, "LastOwnerID")?.takeUnless { it == ZERO_UUID },
            baseMask = childLong(partEl, "BaseMask") ?: 0L,
            ownerMask = childLong(partEl, "OwnerMask") ?: 0L,
            groupMask = childLong(partEl, "GroupMask") ?: 0L,
            everyoneMask = childLong(partEl, "EveryoneMask") ?: 0L,
            nextOwnerMask = childLong(partEl, "NextOwnerMask") ?: 0L,
            saleType = childInt(partEl, "ObjectSaleType") ?: 0,
            salePrice = childInt(partEl, "SalePrice") ?: 0,
            name = name,
            description = childText(partEl, "Description").orEmpty(),
            touchName = childText(partEl, "TouchName").orEmpty(),
            sitName = childText(partEl, "SitName").orEmpty(),
            creationDate = childLong(partEl, "CreationDate") ?: 0L,
        )
    }

    private fun parseTaskInventory(partEl: Element, partFullId: UUID): List<TaskInventoryItem> {
        val invEl = XmlSupport.firstChildByTag(partEl, "TaskInventory") ?: return emptyList()
        val itemElements = XmlSupport.childElementsByTag(invEl, "TaskInventoryItem")
        if (itemElements.isEmpty()) return emptyList()
        val items = ArrayList<TaskInventoryItem>(itemElements.size)
        for (el in itemElements) {
            val itemId = parseGuidChild(el, "ItemID") ?: ZERO_UUID
            val parentId = parseGuidChild(el, "ParentID")
                ?: parseGuidChild(el, "ParentPartID")
                ?: partFullId
            val assetId = parseGuidChild(el, "AssetID")?.takeUnless { it == ZERO_UUID }
            items.add(
                TaskInventoryItem(
                    itemId = itemId,
                    parentId = parentId,
                    assetId = assetId,
                    name = childText(el, "Name").orEmpty(),
                    description = childText(el, "Description").orEmpty(),
                    assetType = childInt(el, "Type") ?: 0,
                    invType = childInt(el, "InvType") ?: 0,
                    flags = childLong(el, "Flags") ?: 0L,
                    ownerMask = childLong(el, "CurrentPermissions") ?: childLong(el, "OwnerMask") ?: 0L,
                    nextOwnerMask = childLong(el, "NextPermissions") ?: childLong(el, "NextOwnerMask") ?: 0L,
                    ownerId = parseGuidChild(el, "OwnerID")?.takeUnless { it == ZERO_UUID },
                    baseMask = childLong(el, "BasePermissions") ?: childLong(el, "BaseMask") ?: 0L,
                    groupMask = childLong(el, "GroupPermissions") ?: childLong(el, "GroupMask") ?: 0L,
                    everyoneMask = childLong(el, "EveryonePermissions") ?: childLong(el, "EveryoneMask") ?: 0L,
                    groupId = parseGuidChild(el, "GroupID")?.takeUnless { it == ZERO_UUID },
                    creatorId = parseGuidChild(el, "CreatorID")?.takeUnless { it == ZERO_UUID },
                    lastOwnerId = parseGuidChild(el, "LastOwnerID")?.takeUnless { it == ZERO_UUID },
                    saleType = childInt(el, "SaleType") ?: 0,
                    salePrice = childInt(el, "SalePrice") ?: 0,
                    creationDate = childInt(el, "CreationDate") ?: 0,
                    groupOwned = childBool(el, "GroupOwned") ?: false,
                ),
            )
        }
        return items
    }

    private fun parseMediaEntries(shapeEl: Element?, partEl: Element): List<MediaEntry?> {
        val mediaEl = XmlSupport.firstChildByTag(shapeEl, "Media")
            ?: XmlSupport.firstChildByTag(partEl, "Media")
            ?: return emptyList()
        val inlineLlsd = XmlSupport.firstChildByTag(mediaEl, "llsd")
        val parsed = if (inlineLlsd != null) {
            parseLlsdDomElement(inlineLlsd)
        } else {
            val raw = mediaEl.textContent?.trim().orEmpty()
            if (raw.isEmpty()) return emptyList()
            runCatching { Llsd.parseXml(raw) }.getOrNull()
        }
        val list = parsed.asLlsdList() ?: return emptyList()
        return list.map { item -> item.asLlsdMap()?.let(ObjectMedia::parseEntry) }
    }

    private fun serializeDynAttrs(prim: LocalScenePrim): String? {
        if (prim.faceMaterialOverrides.isEmpty() && prim.faceLegacyMaterials.isEmpty()) return null
        val storeMap = LinkedHashMap<String, Any?>()
        if (prim.faceMaterialOverrides.isNotEmpty()) {
            val overridesMap = LinkedHashMap<String, Any?>(prim.faceMaterialOverrides.size)
            for ((faceIdx, override) in prim.faceMaterialOverrides.entries.sortedBy { it.key }) {
                overridesMap[faceIdx.toString()] = encodeMaterialOverrideMap(override)
            }
            storeMap[DYN_ATTRS_KEY_MATERIAL_OVERRIDES] = overridesMap
        }
        if (prim.faceLegacyMaterials.isNotEmpty()) {
            val legacyMap = LinkedHashMap<String, Any?>(prim.faceLegacyMaterials.size)
            for ((faceIdx, legacy) in prim.faceLegacyMaterials.entries.sortedBy { it.key }) {
                legacyMap[faceIdx.toString()] = LegacyMaterialCodec.encodeMaterialMap(legacy)
            }
            storeMap[DYN_ATTRS_KEY_LEGACY_MATERIALS] = legacyMap
        }
        val llsdBody = stripXmlProlog(Llsd.toXml(storeMap))
        return "<DynAttrs><RStore><Name>$DYN_ATTRS_NAMESPACE</Name><Store>$llsdBody</Store></RStore></DynAttrs>"
    }

    private fun encodeMaterialOverrideMap(override: MaterialOverride): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        override.baseColor?.takeIf { it.size >= 4 }?.let { bc ->
            map["bc"] = List(4) { i -> bc[i].toDouble() }
        }
        override.emissive?.takeIf { it.size >= 3 }?.let { ec ->
            map["ec"] = List(3) { i -> ec[i].toDouble() }
        }
        override.metallicFactor?.let { map["mf"] = it.toDouble() }
        override.roughnessFactor?.let { map["rf"] = it.toDouble() }
        override.alphaMode?.let { mode ->
            map["am"] = when (mode) {
                AlphaMode.OPAQUE -> 0
                AlphaMode.BLEND -> 1
                AlphaMode.MASK -> 2
            }
        }
        override.alphaCutoff?.let { map["ac"] = it.toDouble() }
        override.doubleSided?.let { map["ds"] = it }
        if (override.textures.isNotEmpty()) {
            map["tex"] = override.textures
        }
        if (override.transforms.isNotEmpty()) {
            map["ti"] = WIRE_OVERRIDE_TEXTURE_SLOTS.map { slot ->
                val xform = override.transforms[slot]
                if (xform == null || xform.isEmpty) {
                    null
                } else {
                    LinkedHashMap<String, Any?>().apply {
                        if (xform.offsetU != null || xform.offsetV != null) {
                            put("o", listOf(xform.offsetU?.toDouble(), xform.offsetV?.toDouble()))
                        }
                        if (xform.scaleU != null || xform.scaleV != null) {
                            put("s", listOf(xform.scaleU?.toDouble(), xform.scaleV?.toDouble()))
                        }
                        xform.rotation?.let { put("r", it.toDouble()) }
                    }
                }
            }
        }
        override.ior?.let { map["ior"] = it.toDouble() }
        override.specularFactor?.let { map["sf"] = it.toDouble() }
        override.specularColorFactor?.takeIf { it.size >= 3 }?.let { sc ->
            map["sc"] = List(3) { i -> sc[i].toDouble() }
        }
        return map
    }

    private fun parseDynAttrs(partEl: Element): Pair<Map<Int, MaterialOverride>, Map<Int, LegacyMaterial>> {
        val dynAttrsEl = XmlSupport.firstChildByTag(partEl, "DynAttrs") ?: return emptyMap<Int, MaterialOverride>() to emptyMap()
        var linkpointStoreEl: Element? = null
        for (rStore in XmlSupport.childElementsByTag(dynAttrsEl, "RStore")) {
            val storeName = childText(rStore, "Name")?.trim()
            if (storeName == DYN_ATTRS_NAMESPACE) {
                linkpointStoreEl = XmlSupport.firstChildByTag(rStore, "Store")
                break
            }
        }
        val storeEl = linkpointStoreEl ?: return emptyMap<Int, MaterialOverride>() to emptyMap()
        val inlineLlsd = XmlSupport.firstChildByTag(storeEl, "llsd")
        val parsed = if (inlineLlsd != null) {
            parseLlsdDomElement(inlineLlsd)
        } else {
            val raw = storeEl.textContent?.trim().orEmpty()
            if (raw.isEmpty()) null else runCatching { Llsd.parseXml(raw) }.getOrNull()
        }
        val storeMap = parsed.asLlsdMap() ?: return emptyMap<Int, MaterialOverride>() to emptyMap()

        val overrides = LinkedHashMap<Int, MaterialOverride>()
        storeMap[DYN_ATTRS_KEY_MATERIAL_OVERRIDES].asLlsdMap()?.let { rawOverrides ->
            for ((k, v) in rawOverrides) {
                val faceIdx = k.toIntOrNull()?.takeIf { it >= 0 } ?: continue
                val entryMap = v.asLlsdMap() ?: continue
                overrides[faceIdx] = MaterialOverride.parse(entryMap)
            }
        }

        val legacyMaterials = LinkedHashMap<Int, LegacyMaterial>()
        storeMap[DYN_ATTRS_KEY_LEGACY_MATERIALS].asLlsdMap()?.let { rawLegacy ->
            for ((k, v) in rawLegacy) {
                val faceIdx = k.toIntOrNull()?.takeIf { it >= 0 } ?: continue
                val entryMap = v.asLlsdMap() ?: continue
                legacyMaterials[faceIdx] = LegacyMaterialCodec.decodeMaterialMap(entryMap)
            }
        }
        return overrides to legacyMaterials
    }

    private fun parseLlsdDomElement(el: Element): Any? = when (el.tagName) {
        "llsd" -> XmlSupport.childElements(el).firstOrNull()?.let(::parseLlsdDomElement)

        "undef" -> null

        "boolean" -> {
            val t = el.textContent?.trim()?.lowercase(Locale.ROOT)
            t == "1" || t == "true"
        }

        "integer" -> el.textContent?.trim()?.toIntOrNull() ?: 0

        "real" -> el.textContent?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0

        "string" -> el.textContent.orEmpty()

        "uuid" -> el.textContent?.trim()?.let(OpenSimTarArchive::parseUuidOrNull) ?: ZERO_UUID

        "binary" -> {
            val cleaned = el.textContent.orEmpty().filterNot { it.isWhitespace() }
            if (cleaned.isEmpty()) ByteArray(0) else runCatching { Base64.Default.decode(cleaned) }.getOrDefault(ByteArray(0))
        }

        "array" -> XmlSupport.childElements(el).map(::parseLlsdDomElement)

        "map" -> {
            val children = XmlSupport.childElements(el)
            val map = LinkedHashMap<String, Any?>()
            var i = 0
            while (i + 1 < children.size) {
                val keyEl = children[i]
                if (keyEl.tagName == "key") {
                    map[keyEl.textContent.orEmpty()] = parseLlsdDomElement(children[i + 1])
                    i += 2
                } else {
                    i += 1
                }
            }
            map
        }

        else -> null
    }

    private fun stripXmlProlog(xml: String): String {
        val trimmed = xml.trimStart()
        return if (trimmed.startsWith("<?xml")) {
            val end = trimmed.indexOf("?>")
            if (end >= 0) trimmed.substring(end + 2).trimStart() else trimmed
        } else {
            trimmed
        }
    }

    private val INSPECT_TAGS = listOf(
        "CreatorID",
        "OwnerID",
        "GroupID",
        "LastOwnerID",
        "Description",
        "TouchName",
        "SitName",
        "CreationDate",
        "ObjectSaleType",
        "SalePrice",
        "BaseMask",
        "OwnerMask",
        "GroupMask",
        "EveryoneMask",
        "NextOwnerMask",
    )

    private fun parseGuidChild(parent: Element?, tag: String): UUID? {
        val wrapper = XmlSupport.firstChildByTag(parent, tag) ?: return null
        val guidText = childText(wrapper, "Guid") ?: wrapper.textContent
        return guidText?.let(OpenSimTarArchive::parseUuidOrNull)
    }

    private fun decodeBase64Child(parent: Element?, tag: String): ByteArray? {
        val raw = childText(parent, tag)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val cleaned = raw.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        return runCatching { Base64.Default.decode(cleaned) }.getOrNull()
    }

    private fun escapeXml(value: String): String = XmlSupport.escapeXml(value, escapeQuotes = true)

    private fun sanitizeFileName(value: String): String = value.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "object" }
}
