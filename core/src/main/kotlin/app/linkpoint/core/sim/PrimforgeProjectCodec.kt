package app.linkpoint.core.sim

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Logical asset category stored under `assets/<uuid>.<ext>` in a `.pfs` package. */
enum class PfsAssetKind(val defaultExtension: String) {
    TEXTURE("j2k"),
    SCULPT("sculpt"),
    MESH("llmesh"),
    GLTF_MATERIAL("gltf"),
    SCRIPT("lsl"),
    NOTECARD("txt"),
    BINARY("bin"),
}

/** Raw asset payload bundled inside a `.pfs` ZIP archive. */
data class PfsBundledAsset(
    val id: UUID,
    val extension: String,
    val bytes: ByteArray,
    val kind: PfsAssetKind = PfsAssetKind.BINARY,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PfsBundledAsset) return false
        return id == other.id &&
            extension == other.extension &&
            kind == other.kind &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + extension.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/** Manifest index entry for one bundled asset inside `assets/`. */
@Serializable
data class PfsAssetIndexEntry(
    val path: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
    val kind: String = PfsAssetKind.BINARY.name,
)

/** Top-level `manifest.json` metadata stored in every `.pfs` ZIP package. */
@Serializable
data class PfsManifest(
    val schemaVersion: Int = PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION,
    val createdAtUtc: String = Instant.now().toString(),
    val updatedAtUtc: String = createdAtUtc,
    val generatorVersion: String = PrimforgeProjectCodec.DEFAULT_GENERATOR_VERSION,
    val projectId: String = UUID.randomUUID().toString(),
    val projectName: String = LocalGridServer.REGION_NAME,
    val assetIndex: Map<String, PfsAssetIndexEntry> = emptyMap(),
)

/**
 * Persisted Build Studio workspace settings stored in schema v4+ `.pfs` `scene.json`.
 *
 * Excludes transient viewport tool modes such as Edit Linked, Multi-Select, Box Select,
 * or Copy Selection active toggles.
 */
data class PfsWorkspaceSettings(
    val gridSettings: BuildGridSettings = BuildGridSettings(),
    val targetParcelBudget: Int? = null,
    val copySelectionKeepTool: Boolean = false,
    val copySelectionCenterCopy: Boolean = true,
    val copySelectionRotateCopy: Boolean = true,
) {
    /** Returns a copy with grid bounds clamped and non-positive parcel budgets rejected (`null`). */
    fun sanitized(): PfsWorkspaceSettings = copy(
        gridSettings = gridSettings.sanitized(),
        targetParcelBudget = targetParcelBudget?.takeIf { it > 0 },
    )
}

/** In-memory representation of a complete PrimForge Studio `.pfs` project package. */
data class PrimforgeProject(
    val manifest: PfsManifest,
    val regionName: String = manifest.projectName,
    val prims: List<LocalScenePrim> = emptyList(),
    val pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
    val assets: Map<UUID, PfsBundledAsset> = emptyMap(),
    val workspaceSettings: PfsWorkspaceSettings? = null,
)

/** Summary returned by [PrimforgeProjectCodec.write]. */
data class PfsExportResult(
    val primCount: Int,
    val assetCount: Int,
    val bytesWritten: Long,
)

/** Summary returned by [PrimforgeProjectCodec.read]. */
data class PfsImportResult(
    val project: PrimforgeProject,
    val missingAssetIds: Set<UUID>,
    val appliedMigrations: List<Int>,
)

/** Decompression safety bounds enforced when reading `.pfs` ZIP archives. */
data class PfsReadLimits(
    val maxEntries: Int = PrimforgeProjectCodec.MAX_ZIP_ENTRIES,
    val maxEntryBytes: Long = PrimforgeProjectCodec.MAX_ENTRY_BYTES,
    val maxTotalUncompressedBytes: Long = PrimforgeProjectCodec.MAX_TOTAL_UNCOMPRESSED_BYTES,
    val maxPrims: Int = PrimforgeProjectCodec.MAX_PRIMS,
)

/** Forward schema migration transforming raw `manifest.json` and `scene.json` documents. */
interface PfsSchemaMigration {
    val fromVersion: Int
    val toVersion: Int
    fun migrate(manifest: JsonObject, scene: JsonObject): Pair<JsonObject, JsonObject>
}

/**
 * Pure-JVM codec for versioned PrimForge Studio (`.pfs`) ZIP project packages containing:
 * - `manifest.json`: schema version, timestamps, generator version, project identity, and SHA-256 asset index.
 * - `scene.json`: full 12-group prim scene document.
 * - `assets/<uuid>.<ext>`: embedded textures, sculpts, meshes, and glTF 2.0 PBR materials.
 */
object PrimforgeProjectCodec {
    const val CURRENT_SCHEMA_VERSION = 4
    const val DEFAULT_GENERATOR_VERSION = "Linkpoint-Android/1.0"
    const val MANIFEST_ENTRY = "manifest.json"
    const val SCENE_ENTRY = "scene.json"
    const val ASSETS_PREFIX = "assets/"

    const val MAX_ZIP_ENTRIES = 10_000
    const val MAX_ENTRY_BYTES = 16L * 1024L * 1024L
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
    const val MAX_PRIMS = 16_384

    /**
     * Built-in forward migration from schema v1 to v2.
     *
     * Schema v2 adds optional per-prim `mediaEntries`, `inspectInfo`, `taskInventory`, and
     * `faceMaterialOverrides` fields that default to empty/null on v1 scene documents.
     */
    private object V1ToV2SchemaMigration : PfsSchemaMigration {
        override val fromVersion: Int = 1
        override val toVersion: Int = 2
        override fun migrate(manifest: JsonObject, scene: JsonObject): Pair<JsonObject, JsonObject> = manifest to scene
    }

    /**
     * Built-in forward migration from schema v2 to v3.
     *
     * Schema v3 adds optional per-prim `faceLegacyMaterials` maps that default to empty on v2
     * scene documents.
     */
    private object V2ToV3SchemaMigration : PfsSchemaMigration {
        override val fromVersion: Int = 2
        override val toVersion: Int = 3
        override fun migrate(manifest: JsonObject, scene: JsonObject): Pair<JsonObject, JsonObject> = manifest to scene
    }

    /**
     * Built-in forward migration from schema v3 to v4.
     *
     * Schema v4 adds optional top-level `workspaceSettings` on `scene.json` that defaults to `null`
     * (studio defaults) on v3 and earlier scene documents.
     */
    private object V3ToV4SchemaMigration : PfsSchemaMigration {
        override val fromVersion: Int = 3
        override val toVersion: Int = 4
        override fun migrate(manifest: JsonObject, scene: JsonObject): Pair<JsonObject, JsonObject> = manifest to scene
    }

    val DEFAULT_MIGRATIONS: List<PfsSchemaMigration> = listOf(
        V1ToV2SchemaMigration,
        V2ToV3SchemaMigration,
        V3ToV4SchemaMigration,
    )

    internal val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** Serializes a single [LocalScenePrim] to JSON for companion journal entries. */
    fun encodePrimJson(prim: LocalScenePrim): String = json.encodeToString(primToDto(prim))

    /** Deserializes a single [LocalScenePrim] JSON payload written by [encodePrimJson], or returns `null`. */
    fun decodePrimJson(rawJson: String): LocalScenePrim? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            dtoToPrim(json.decodeFromString<PfsPrimDto>(trimmed))
        }.getOrNull()
    }

    /** Serializes [PfsWorkspaceSettings] to JSON for companion journal entries. */
    fun encodeWorkspaceSettingsJson(settings: PfsWorkspaceSettings): String = json.encodeToString(workspaceSettingsToDto(settings))

    /** Deserializes a [PfsWorkspaceSettings] JSON payload written by [encodeWorkspaceSettingsJson], or returns `null`. */
    fun decodeWorkspaceSettingsJson(rawJson: String): PfsWorkspaceSettings? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            dtoToWorkspaceSettings(json.decodeFromString<PfsWorkspaceSettingsDto>(trimmed))
        }.getOrNull()
    }

    /** Serializes a staged task text asset payload (LSL script or notecard) to a JSON string literal. */
    fun encodeTaskTextJson(text: String): String = json.encodeToString(text)

    /** Deserializes a staged task text asset JSON string literal written by [encodeTaskTextJson], or returns `null`. */
    fun decodeTaskTextJson(rawJson: String): String? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            json.decodeFromString<String>(trimmed)
        }.getOrNull()
    }

    private val DRIVE_PREFIX_REGEX = Regex("^[A-Za-z]:")
    private val SAFE_EXT_REGEX = Regex("[^A-Za-z0-9_-]")

    fun write(project: PrimforgeProject, output: OutputStream): PfsExportResult {
        val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>()
        for ((id, asset) in project.assets) {
            val cleanExt = sanitizeExtension(asset.extension, asset.kind.defaultExtension)
            mergedAssets[id] = asset.copy(extension = cleanExt)
        }
        for ((matId, material) in project.pbrMaterials) {
            if (matId !in mergedAssets) {
                val gltfBytes = material.toGltfJson().toByteArray(Charsets.UTF_8)
                mergedAssets[matId] = PfsBundledAsset(
                    id = matId,
                    extension = PfsAssetKind.GLTF_MATERIAL.defaultExtension,
                    bytes = gltfBytes,
                    kind = PfsAssetKind.GLTF_MATERIAL,
                )
            }
        }

        val assetIndex = LinkedHashMap<String, PfsAssetIndexEntry>()
        val sortedAssetIds = mergedAssets.keys.sortedBy { it.toString() }
        for (assetId in sortedAssetIds) {
            val asset = mergedAssets.getValue(assetId)
            val relativePath = "$ASSETS_PREFIX$assetId.${asset.extension}"
            assetIndex[assetId.toString()] = PfsAssetIndexEntry(
                path = relativePath,
                sha256 = sha256Hex(asset.bytes),
                sizeBytes = asset.bytes.size.toLong(),
                kind = asset.kind.name,
            )
        }

        val finalManifest = project.manifest.copy(assetIndex = assetIndex)
        val sceneDoc = PfsSceneDocument(
            regionName = project.regionName,
            prims = project.prims.map(::primToDto),
            workspaceSettings = project.workspaceSettings?.let(::workspaceSettingsToDto),
        )

        val manifestBytes = json.encodeToString(finalManifest).toByteArray(Charsets.UTF_8)
        val sceneBytes = json.encodeToString(sceneDoc).toByteArray(Charsets.UTF_8)

        val countingOutput = NonClosingCountingOutputStream(output)
        ZipOutputStream(countingOutput).use { zip ->
            writeZipEntry(zip, MANIFEST_ENTRY, manifestBytes)
            writeZipEntry(zip, SCENE_ENTRY, sceneBytes)
            for (assetId in sortedAssetIds) {
                val asset = mergedAssets.getValue(assetId)
                val entryPath = "$ASSETS_PREFIX$assetId.${asset.extension}"
                writeZipEntry(zip, entryPath, asset.bytes)
            }
        }
        output.flush()
        return PfsExportResult(
            primCount = project.prims.size,
            assetCount = mergedAssets.size,
            bytesWritten = countingOutput.bytesWritten,
        )
    }

    /**
     * Streams ZIP bytes directly to [delegate] while counting written bytes and suppressing
     * `close()` on [delegate] so callers such as `StudioProjectStore.saveAtomic` can still call
     * `FileOutputStream.fd.sync()` before closing the file descriptor.
     */
    private class NonClosingCountingOutputStream(
        private val delegate: OutputStream,
    ) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten += 1L
        }

        override fun write(b: ByteArray) {
            delegate.write(b)
            bytesWritten += b.size.toLong()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len.toLong()
        }

        override fun flush() {
            delegate.flush()
        }

        override fun close() {
            delegate.flush()
        }
    }

    fun read(
        input: InputStream,
        limits: PfsReadLimits = PfsReadLimits(),
        migrations: List<PfsSchemaMigration> = DEFAULT_MIGRATIONS,
        targetSchemaVersion: Int = CURRENT_SCHEMA_VERSION,
    ): PfsImportResult {
        val rawEntries = readBoundedZipEntries(input, limits)

        val manifestBytes = rawEntries[MANIFEST_ENTRY]
            ?: throw IllegalArgumentException("PFS archive is missing required '$MANIFEST_ENTRY'")
        val sceneBytes = rawEntries[SCENE_ENTRY]
            ?: throw IllegalArgumentException("PFS archive is missing required '$SCENE_ENTRY'")

        var manifestObj = parseJsonObject(manifestBytes, MANIFEST_ENTRY)
        var sceneObj = parseJsonObject(sceneBytes, SCENE_ENTRY)

        val initialVersion = manifestObj["schemaVersion"]?.jsonPrimitive?.intOrNull
            ?: throw IllegalArgumentException("PFS manifest is missing integer 'schemaVersion'")
        if (initialVersion < 1) {
            throw IllegalArgumentException("PFS manifest schemaVersion must be >= 1, got $initialVersion")
        }
        if (initialVersion > targetSchemaVersion) {
            throw IllegalArgumentException(
                "PFS manifest schemaVersion $initialVersion is newer than supported version $targetSchemaVersion",
            )
        }

        val appliedMigrations = ArrayList<Int>()
        var currentVersion = initialVersion
        val migrationsByFrom = migrations.associateBy { it.fromVersion }
        while (currentVersion < targetSchemaVersion) {
            val migration = migrationsByFrom[currentVersion]
                ?: throw IllegalArgumentException(
                    "No PFS schema migration registered from version $currentVersion toward $targetSchemaVersion",
                )
            require(migration.toVersion > currentVersion && migration.toVersion <= targetSchemaVersion) {
                "Invalid PFS schema migration target ${migration.toVersion} from $currentVersion"
            }
            val (nextManifest, nextScene) = migration.migrate(manifestObj, sceneObj)
            manifestObj = withUpdatedSchemaVersion(nextManifest, migration.toVersion)
            sceneObj = nextScene
            currentVersion = migration.toVersion
            appliedMigrations += currentVersion
        }

        val manifest = json.decodeFromJsonElement<PfsManifest>(manifestObj)
        val sceneDoc = json.decodeFromJsonElement<PfsSceneDocument>(sceneObj)
        if (sceneDoc.prims.size > limits.maxPrims) {
            throw IllegalArgumentException("PFS archive exceeds maximum prim count (${limits.maxPrims})")
        }

        val bundledAssets = LinkedHashMap<UUID, PfsBundledAsset>()
        val pbrMaterials = LinkedHashMap<UUID, GltfMaterial>()

        // Load and verify indexed assets from manifest.assetIndex.
        val indexedPaths = HashSet<String>()
        for ((uuidStr, indexEntry) in manifest.assetIndex) {
            validateEntryPath(indexEntry.path)
            val assetId = parseUuidOrThrow(uuidStr, "manifest.assetIndex key")
            val bytes = rawEntries[indexEntry.path]
                ?: throw IllegalArgumentException("PFS archive is missing indexed asset '${indexEntry.path}'")
            val actualSha = sha256Hex(bytes)
            if (!actualSha.equals(indexEntry.sha256, ignoreCase = true)) {
                throw IllegalArgumentException(
                    "PFS asset '$uuidStr' SHA-256 mismatch (expected ${indexEntry.sha256}, got $actualSha)",
                )
            }
            val ext = indexEntry.path.substringAfterLast('.', PfsAssetKind.BINARY.defaultExtension)
            val kind = runCatching { PfsAssetKind.valueOf(indexEntry.kind) }
                .getOrDefault(kindFromExtension(ext))
            bundledAssets[assetId] = PfsBundledAsset(
                id = assetId,
                extension = ext,
                bytes = bytes,
                kind = kind,
            )
            indexedPaths += indexEntry.path
            if (kind == PfsAssetKind.GLTF_MATERIAL || ext.equals("gltf", ignoreCase = true)) {
                tryParseGltfMaterial(ext, bytes)?.let { pbrMaterials[assetId] = it }
            }
        }

        // Also ingest any unindexed assets/<uuid>.<ext> entries gracefully without overwriting
        // verified indexed assets or previously ingested entries with the same UUID.
        for ((entryPath, bytes) in rawEntries) {
            if (!entryPath.startsWith(ASSETS_PREFIX) || entryPath in indexedPaths) continue
            val fileName = entryPath.removePrefix(ASSETS_PREFIX)
            val dotIdx = fileName.lastIndexOf('.')
            val uuidPart = if (dotIdx > 0) fileName.substring(0, dotIdx) else fileName
            val ext = if (dotIdx > 0) fileName.substring(dotIdx + 1) else PfsAssetKind.BINARY.defaultExtension
            val assetId = runCatching { UUID.fromString(uuidPart) }.getOrNull() ?: continue
            if (assetId in bundledAssets) continue
            val kind = kindFromExtension(ext)
            bundledAssets[assetId] = PfsBundledAsset(
                id = assetId,
                extension = ext,
                bytes = bytes,
                kind = kind,
            )
            if (kind == PfsAssetKind.GLTF_MATERIAL && assetId !in pbrMaterials) {
                tryParseGltfMaterial(ext, bytes)?.let { pbrMaterials[assetId] = it }
            }
        }

        val prims = sceneDoc.prims.map(::dtoToPrim)
        val missingAssetIds = collectMissingAssetIds(prims, pbrMaterials, bundledAssets.keys)

        return PfsImportResult(
            project = PrimforgeProject(
                manifest = manifest,
                regionName = sceneDoc.regionName.ifBlank { manifest.projectName },
                prims = prims,
                pbrMaterials = pbrMaterials,
                assets = bundledAssets,
                workspaceSettings = sceneDoc.workspaceSettings?.let(::dtoToWorkspaceSettings),
            ),
            missingAssetIds = missingAssetIds,
            appliedMigrations = appliedMigrations,
        )
    }

    internal fun validateEntryPath(rawPath: String) {
        if (rawPath.isEmpty()) {
            throw IllegalArgumentException("PFS ZIP entry name must not be empty")
        }
        if ('\u0000' in rawPath || '\\' in rawPath) {
            throw IllegalArgumentException("Invalid characters in PFS ZIP entry path '$rawPath'")
        }
        if (rawPath.startsWith("/")) {
            throw IllegalArgumentException("Path traversal rejected: absolute ZIP entry path '$rawPath'")
        }
        if (DRIVE_PREFIX_REGEX.containsMatchIn(rawPath)) {
            throw IllegalArgumentException("Path traversal rejected: drive prefix in ZIP entry path '$rawPath'")
        }
        val segments = rawPath.split('/')
        for (segment in segments) {
            if (segment == "..") {
                throw IllegalArgumentException("Path traversal rejected: '..' segment in ZIP entry path '$rawPath'")
            }
        }
    }

    internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun readBoundedZipEntries(
        input: InputStream,
        limits: PfsReadLimits,
    ): LinkedHashMap<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var entryCount = 0
        var totalBytes = 0L
        val scratch = ByteArray(8192)

        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw IllegalArgumentException(
                        "PFS archive exceeds maximum ZIP entry count (${limits.maxEntries})",
                    )
                }
                val entryName = entry.name
                validateEntryPath(entryName)
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }

                val out = ByteArrayOutputStream()
                var entryBytes = 0L
                while (true) {
                    val read = zip.read(scratch)
                    if (read < 0) break
                    entryBytes += read.toLong()
                    if (entryBytes > limits.maxEntryBytes) {
                        throw IllegalArgumentException(
                            "PFS archive entry '$entryName' exceeds maximum single-entry size (${limits.maxEntryBytes} bytes)",
                        )
                    }
                    totalBytes += read.toLong()
                    if (totalBytes > limits.maxTotalUncompressedBytes) {
                        throw IllegalArgumentException(
                            "PFS archive exceeds maximum total uncompressed size (${limits.maxTotalUncompressedBytes} bytes)",
                        )
                    }
                    out.write(scratch, 0, read)
                }
                entries[entryName] = out.toByteArray()
                zip.closeEntry()
            }
        }
        return entries
    }

    private fun writeZipEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        validateEntryPath(name)
        val entry = ZipEntry(name)
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun parseJsonObject(bytes: ByteArray, entryName: String): JsonObject {
        val text = String(bytes, Charsets.UTF_8)
        return try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON in PFS entry '$entryName': ${e.message}", e)
        }
    }

    private fun withUpdatedSchemaVersion(manifestObj: JsonObject, version: Int): JsonObject = JsonObject(
        manifestObj.toMutableMap().apply {
            put("schemaVersion", JsonPrimitive(version))
        },
    )

    private fun sanitizeExtension(ext: String, fallback: String): String {
        val cleaned = ext.trim().trimStart('.').lowercase(Locale.ROOT).replace(SAFE_EXT_REGEX, "")
        return cleaned.ifEmpty { fallback }
    }

    private fun kindFromExtension(ext: String): PfsAssetKind = when (ext.lowercase(Locale.ROOT)) {
        "gltf" -> PfsAssetKind.GLTF_MATERIAL
        "j2k", "jp2", "png", "jpg", "jpeg", "webp", "tga" -> PfsAssetKind.TEXTURE
        "sculpt" -> PfsAssetKind.SCULPT
        "llmesh", "mesh", "dae", "glb" -> PfsAssetKind.MESH
        "lsl", "slua" -> PfsAssetKind.SCRIPT
        "txt", "notecard" -> PfsAssetKind.NOTECARD
        else -> PfsAssetKind.BINARY
    }

    private fun tryParseGltfMaterial(ext: String, bytes: ByteArray): GltfMaterial? {
        if (ext.equals("glb", ignoreCase = true) || hasGlbMagicHeader(bytes)) return null
        return runCatching {
            GltfMaterial.parseGltf(String(bytes, Charsets.UTF_8))
        }.getOrNull()
    }

    private fun hasGlbMagicHeader(bytes: ByteArray): Boolean = bytes.size >= 4 &&
        bytes[0] == 0x67.toByte() &&
        bytes[1] == 0x6C.toByte() &&
        bytes[2] == 0x54.toByte() &&
        bytes[3] == 0x46.toByte()

    /**
     * Builds UTF-8 [PfsBundledAsset] entries for staged script and notecard items referenced by
     * [prims] whose `assetId` has a text payload in [taskAssetTexts].
     */
    fun collectTaskInventoryTextAssets(
        prims: List<LocalScenePrim>,
        taskAssetTexts: Map<UUID, String>,
    ): Map<UUID, PfsBundledAsset> {
        if (taskAssetTexts.isEmpty()) return emptyMap()
        val out = LinkedHashMap<UUID, PfsBundledAsset>()
        for (prim in prims) {
            for (item in prim.taskInventory) {
                if (!item.isScript && !item.isNotecard) continue
                val assetId = item.assetId ?: continue
                if (assetId == FaceAppearance.NULL_ID || assetId == FaceAppearance.BLANK_ID) continue
                if (assetId in out) continue
                val text = taskAssetTexts[assetId] ?: continue
                val kind = if (item.isScript) PfsAssetKind.SCRIPT else PfsAssetKind.NOTECARD
                out[assetId] = PfsBundledAsset(
                    id = assetId,
                    extension = kind.defaultExtension,
                    bytes = text.toByteArray(Charsets.UTF_8),
                    kind = kind,
                )
            }
        }
        return out
    }

    /**
     * Extracts UTF-8 text payloads from [project]'s bundled assets for staged scripts and
     * notecards referenced in [PrimforgeProject.prims].
     */
    fun extractTaskInventoryAssetTexts(project: PrimforgeProject): Map<UUID, String> {
        if (project.assets.isEmpty()) return emptyMap()
        val out = LinkedHashMap<UUID, String>()
        for (prim in project.prims) {
            for (item in prim.taskInventory) {
                if (!item.isScript && !item.isNotecard) continue
                val assetId = item.assetId ?: continue
                if (assetId in out) continue
                val bundled = project.assets[assetId] ?: continue
                out[assetId] = String(bundled.bytes, Charsets.UTF_8)
            }
        }
        return out
    }

    data class LiveAssetReferences(
        val pbrMaterials: Map<UUID, GltfMaterial>,
        val referencedAssetIds: Set<UUID>,
    )

    /**
     * Collects all distinct external PBR material UUIDs referenced by [prims] across prim-level
     * [LocalScenePrim.materialIds], default face `materialId`, and explicit per-face `materialId`
     * values, omitting [FaceAppearance.NULL_ID] and [FaceAppearance.BLANK_ID].
     */
    fun collectReferencedMaterialIds(prims: Collection<LocalScenePrim>): Set<UUID> {
        val materialIds = LinkedHashSet<UUID>()
        fun addIfExternal(id: UUID?) {
            if (id == null || id == FaceAppearance.NULL_ID || id == FaceAppearance.BLANK_ID) return
            materialIds += id
        }
        for (prim in prims) {
            prim.textures?.let { te ->
                addIfExternal(te.default.materialId)
                for (faceIdx in te.explicitFaces) {
                    addIfExternal(te.face(faceIdx).materialId)
                }
            }
            for (matId in prim.materialIds) {
                addIfExternal(matId)
            }
        }
        return materialIds
    }

    /**
     * Performs a two-pass reference traversal over [prims] and [pbrMaterials]:
     * 1. Collects all external asset UUIDs referenced directly by [prims] (faces, `materialIds`,
     *    overrides, legacy materials, sculpt/mesh, light image, particles, and optionally
     *    `taskInventory`) and filters [pbrMaterials] to those live IDs.
     * 2. Adds texture UUIDs referenced by the surviving live [pbrMaterials] so orphaned materials
     *    cannot keep their textures alive.
     */
    fun collectLiveAssetReferences(
        prims: List<LocalScenePrim>,
        pbrMaterials: Map<UUID, GltfMaterial>,
        includeTaskInventory: Boolean = true,
    ): LiveAssetReferences {
        val referenced = LinkedHashSet<UUID>()
        fun addIfExternal(id: UUID?) {
            if (id == null || id == FaceAppearance.NULL_ID || id == FaceAppearance.BLANK_ID) return
            referenced += id
        }
        for (prim in prims) {
            prim.textures?.let { te ->
                addIfExternal(te.default.textureId)
                for (faceIdx in te.explicitFaces) {
                    addIfExternal(te.face(faceIdx).textureId)
                }
            }
            for (override in prim.faceMaterialOverrides.values) {
                for (texId in override.textures) {
                    addIfExternal(texId)
                }
            }
            for (legacyMaterial in prim.faceLegacyMaterials.values) {
                addIfExternal(legacyMaterial.normMap)
                addIfExternal(legacyMaterial.specMap)
            }
            addIfExternal(prim.sculpt?.assetId)
            addIfExternal(prim.lightImage?.texture)
            addIfExternal(prim.particles?.textureId)
            if (includeTaskInventory) {
                for (item in prim.taskInventory) {
                    addIfExternal(item.assetId)
                }
            }
        }
        referenced += collectReferencedMaterialIds(prims)
        val livePbrMaterials = LinkedHashMap<UUID, GltfMaterial>()
        for ((matId, material) in pbrMaterials) {
            if (matId in referenced) {
                livePbrMaterials[matId] = material
            }
        }
        for (material in livePbrMaterials.values) {
            for (texId in material.referencedTextureIds()) {
                addIfExternal(texId)
            }
        }
        return LiveAssetReferences(
            pbrMaterials = livePbrMaterials,
            referencedAssetIds = referenced,
        )
    }

    internal fun collectMissingAssetIds(
        prims: List<LocalScenePrim>,
        pbrMaterials: Map<UUID, GltfMaterial>,
        bundledIds: Set<UUID>,
    ): Set<UUID> {
        val live = collectLiveAssetReferences(
            prims = prims,
            pbrMaterials = pbrMaterials,
            includeTaskInventory = false,
        )
        return live.referencedAssetIds.filterTo(LinkedHashSet()) { it !in bundledIds }
    }

    private fun parseUuidOrThrow(raw: String, field: String): UUID = try {
        UUID.fromString(raw)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid UUID '$raw' in $field", e)
    }

    private fun primToDto(prim: LocalScenePrim): PfsPrimDto = PfsPrimDto(
        localId = prim.localId,
        fullId = prim.fullId.toString(),
        name = prim.name,
        parentId = prim.parentId,
        linkOrder = prim.linkOrder,
        position = PfsVec3Dto(prim.x, prim.y, prim.z),
        rotation = PfsQuatDto(prim.rotation.x, prim.rotation.y, prim.rotation.z, prim.rotation.w),
        scale = PfsVec3Dto(prim.sx, prim.sy, prim.sz),
        params = PfsPrimParamsDto(
            pathCurve = prim.params.pathCurve,
            profileCurve = prim.params.profileCurve,
            pathBegin = prim.params.pathBegin,
            pathEnd = prim.params.pathEnd,
            pathScaleX = prim.params.pathScaleX,
            pathScaleY = prim.params.pathScaleY,
            shearX = prim.params.shearX,
            shearY = prim.params.shearY,
            twist = prim.params.twist,
            twistBegin = prim.params.twistBegin,
            radiusOffset = prim.params.radiusOffset,
            taperX = prim.params.taperX,
            taperY = prim.params.taperY,
            revolutions = prim.params.revolutions,
            skew = prim.params.skew,
            profileBegin = prim.params.profileBegin,
            profileEnd = prim.params.profileEnd,
            profileHollow = prim.params.profileHollow,
        ),
        textures = prim.textures?.let { te ->
            PfsTextureEntryDto(
                defaultFace = faceToDto(te.default),
                faces = te.explicitFaces.sorted().associate { idx ->
                    idx.toString() to faceToDto(te.face(idx))
                },
            )
        },
        materialIds = prim.materialIds.map { it.toString() },
        light = prim.light?.let {
            PfsLightParamsDto(
                colorR = it.colorR,
                colorG = it.colorG,
                colorB = it.colorB,
                intensity = it.intensity,
                radius = it.radius,
                falloff = it.falloff,
                cutoff = it.cutoff,
            )
        },
        lightImage = prim.lightImage?.let {
            PfsLightImageParamsDto(
                texture = it.texture.toString(),
                fov = it.fov,
                focus = it.focus,
                ambiance = it.ambiance,
            )
        },
        flexible = prim.flexible?.let {
            PfsFlexibleParamsDto(
                softness = it.softness,
                gravity = it.gravity,
                drag = it.drag,
                wind = it.wind,
                tension = it.tension,
                force = PfsVec3Dto(it.force.x, it.force.y, it.force.z),
            )
        },
        physicsData = prim.physicsData?.let {
            PfsObjectPhysicsDataDto(
                physicsShapeType = it.physicsShapeType,
                density = it.density,
                friction = it.friction,
                restitution = it.restitution,
                gravityMultiplier = it.gravityMultiplier,
            )
        },
        sculpt = prim.sculpt?.let {
            PfsSculptInfoDto(
                assetId = it.assetId.toString(),
                type = it.type,
            )
        },
        reflectionProbe = prim.reflectionProbe?.let {
            PfsReflectionProbeParamsDto(
                ambiance = it.ambiance,
                clipDistance = it.clipDistance,
                isBox = it.isBox,
                isDynamic = it.isDynamic,
                isMirror = it.isMirror,
            )
        },
        textureAnim = prim.textureAnim?.let {
            PfsTextureAnimParamsDto(
                mode = it.mode,
                face = it.face,
                sizeX = it.sizeX,
                sizeY = it.sizeY,
                start = it.start,
                length = it.length,
                rate = it.rate,
            )
        },
        particles = prim.particles?.let {
            PfsParticleParamsDto(
                partFlags = it.partFlags,
                pattern = it.pattern,
                maxAge = it.maxAge,
                startAge = it.startAge,
                innerAngle = it.innerAngle,
                outerAngle = it.outerAngle,
                burstRate = it.burstRate,
                burstRadius = it.burstRadius,
                burstSpeedMin = it.burstSpeedMin,
                burstSpeedMax = it.burstSpeedMax,
                burstPartCount = it.burstPartCount,
                angularVelocity = PfsVec3Dto(it.angularVelocity.x, it.angularVelocity.y, it.angularVelocity.z),
                partAcceleration = PfsVec3Dto(it.partAcceleration.x, it.partAcceleration.y, it.partAcceleration.z),
                textureId = it.textureId.toString(),
                targetId = it.targetId.toString(),
                dataFlags = it.dataFlags,
                partMaxAge = it.partMaxAge,
                startColor = it.startColor.toList(),
                endColor = it.endColor.toList(),
                startScaleX = it.startScaleX,
                startScaleY = it.startScaleY,
                endScaleX = it.endScaleX,
                endScaleY = it.endScaleY,
                startGlow = it.startGlow,
                endGlow = it.endGlow,
            )
        },
        isAnimesh = prim.isAnimesh,
        pcode = prim.pcode,
        treeSpecies = prim.treeSpecies,
        physicalMaterial = prim.physicalMaterial and PhysicalMaterial.MASK,
        clickAction = prim.clickAction,
        updateFlags = prim.updateFlags,
        text = prim.text,
        textColor = prim.textColor,
        mediaEntries = prim.mediaEntries.map { entry -> entry?.let(::mediaEntryToDto) },
        inspectInfo = prim.inspectInfo?.let(::inspectInfoToDto),
        taskInventory = prim.taskInventory.map(::taskInventoryItemToDto),
        faceMaterialOverrides = prim.faceMaterialOverrides.entries
            .sortedBy { it.key }
            .associate { (faceIdx, override) -> faceIdx.toString() to materialOverrideToDto(override) },
        faceLegacyMaterials = prim.faceLegacyMaterials.entries
            .sortedBy { it.key }
            .associate { (faceIdx, material) -> faceIdx.toString() to legacyMaterialToDto(material) },
    )

    private fun dtoToPrim(dto: PfsPrimDto): LocalScenePrim = LocalScenePrim(
        localId = dto.localId,
        name = dto.name,
        x = dto.position.x,
        y = dto.position.y,
        z = dto.position.z,
        sx = dto.scale.x,
        sy = dto.scale.y,
        sz = dto.scale.z,
        fullId = dto.fullId?.let { parseUuidOrThrow(it, "prim.fullId") } ?: UUID(0x1234, dto.localId),
        parentId = dto.parentId,
        linkOrder = dto.linkOrder,
        rotation = Quat(dto.rotation.x, dto.rotation.y, dto.rotation.z, dto.rotation.w),
        params = PrimParams(
            pathCurve = dto.params.pathCurve,
            profileCurve = dto.params.profileCurve,
            pathBegin = dto.params.pathBegin,
            pathEnd = dto.params.pathEnd,
            pathScaleX = dto.params.pathScaleX,
            pathScaleY = dto.params.pathScaleY,
            shearX = dto.params.shearX,
            shearY = dto.params.shearY,
            twist = dto.params.twist,
            twistBegin = dto.params.twistBegin,
            radiusOffset = dto.params.radiusOffset,
            taperX = dto.params.taperX,
            taperY = dto.params.taperY,
            revolutions = dto.params.revolutions,
            skew = dto.params.skew,
            profileBegin = dto.params.profileBegin,
            profileEnd = dto.params.profileEnd,
            profileHollow = dto.params.profileHollow,
        ),
        textures = dto.textures?.let { te ->
            TextureEntry(
                default = dtoToFace(te.defaultFace),
                faces = te.faces.entries.mapNotNull { (k, v) ->
                    k.toIntOrNull()?.let { faceIdx -> faceIdx to dtoToFace(v) }
                }.toMap(),
            )
        },
        materialIds = dto.materialIds.map { parseUuidOrThrow(it, "prim.materialIds") },
        light = dto.light?.let {
            LightParams(
                colorR = it.colorR,
                colorG = it.colorG,
                colorB = it.colorB,
                intensity = it.intensity,
                radius = it.radius,
                falloff = it.falloff,
                cutoff = it.cutoff,
            )
        },
        lightImage = dto.lightImage?.let {
            LightImageParams(
                texture = parseUuidOrThrow(it.texture, "prim.lightImage.texture"),
                fov = it.fov,
                focus = it.focus,
                ambiance = it.ambiance,
            )
        },
        flexible = dto.flexible?.let {
            FlexibleParams(
                softness = it.softness,
                gravity = it.gravity,
                drag = it.drag,
                wind = it.wind,
                tension = it.tension,
                force = Vec3(it.force.x, it.force.y, it.force.z),
            )
        },
        physicsData = dto.physicsData?.let {
            ObjectPhysicsData(
                physicsShapeType = it.physicsShapeType,
                density = it.density,
                friction = it.friction,
                restitution = it.restitution,
                gravityMultiplier = it.gravityMultiplier,
            )
        },
        sculpt = dto.sculpt?.let {
            SculptInfo(
                assetId = parseUuidOrThrow(it.assetId, "prim.sculpt.assetId"),
                type = it.type,
            )
        },
        reflectionProbe = dto.reflectionProbe?.let {
            ReflectionProbeParams(
                ambiance = it.ambiance,
                clipDistance = it.clipDistance,
                isBox = it.isBox,
                isDynamic = it.isDynamic,
                isMirror = it.isMirror,
            )
        },
        textureAnim = dto.textureAnim?.let {
            TextureAnimParams(
                mode = it.mode,
                face = it.face,
                sizeX = it.sizeX,
                sizeY = it.sizeY,
                start = it.start,
                length = it.length,
                rate = it.rate,
            )
        },
        particles = dto.particles?.let {
            ParticleParams(
                partFlags = it.partFlags,
                pattern = it.pattern,
                maxAge = it.maxAge,
                startAge = it.startAge,
                innerAngle = it.innerAngle,
                outerAngle = it.outerAngle,
                burstRate = it.burstRate,
                burstRadius = it.burstRadius,
                burstSpeedMin = it.burstSpeedMin,
                burstSpeedMax = it.burstSpeedMax,
                burstPartCount = it.burstPartCount,
                angularVelocity = Vec3(it.angularVelocity.x, it.angularVelocity.y, it.angularVelocity.z),
                partAcceleration = Vec3(it.partAcceleration.x, it.partAcceleration.y, it.partAcceleration.z),
                textureId = parseUuidOrThrow(it.textureId, "prim.particles.textureId"),
                targetId = parseUuidOrThrow(it.targetId, "prim.particles.targetId"),
                dataFlags = it.dataFlags,
                partMaxAge = it.partMaxAge,
                startColor = floatArrayOfSize(it.startColor, 4, 1f),
                endColor = floatArrayOfSize(it.endColor, 4, 1f),
                startScaleX = it.startScaleX,
                startScaleY = it.startScaleY,
                endScaleX = it.endScaleX,
                endScaleY = it.endScaleY,
                startGlow = it.startGlow,
                endGlow = it.endGlow,
            )
        },
        isAnimesh = dto.isAnimesh,
        pcode = dto.pcode,
        treeSpecies = dto.treeSpecies,
        physicalMaterial = dto.physicalMaterial and PhysicalMaterial.MASK,
        clickAction = dto.clickAction,
        updateFlags = dto.updateFlags,
        text = dto.text,
        textColor = dto.textColor,
        mediaEntries = dto.mediaEntries.map { entry -> entry?.let(::dtoToMediaEntry) },
        inspectInfo = dto.inspectInfo?.let(::dtoToInspectInfo),
        taskInventory = dto.taskInventory.map(::dtoToTaskInventoryItem),
        faceMaterialOverrides = dto.faceMaterialOverrides.entries.mapNotNull { (k, v) ->
            k.toIntOrNull()?.let { faceIdx -> faceIdx to dtoToMaterialOverride(v) }
        }.toMap(),
        faceLegacyMaterials = dto.faceLegacyMaterials.entries.mapNotNull { (k, v) ->
            k.toIntOrNull()?.let { faceIdx -> faceIdx to dtoToLegacyMaterial(v) }
        }.toMap(),
    )

    private fun mediaEntryToDto(entry: MediaEntry): PfsMediaEntryDto = PfsMediaEntryDto(
        homeUrl = entry.homeUrl,
        currentUrl = entry.currentUrl,
        autoLoop = entry.autoLoop,
        autoPlay = entry.autoPlay,
        autoScale = entry.autoScale,
        autoZoom = entry.autoZoom,
        controls = entry.controls,
        widthPx = entry.widthPx,
        heightPx = entry.heightPx,
        altImageEnable = entry.altImageEnable,
        firstClickInteract = entry.firstClickInteract,
        whitelistEnable = entry.whitelistEnable,
        whitelist = entry.whitelist,
        permsInteract = entry.permsInteract,
        permsControl = entry.permsControl,
    )

    private fun dtoToMediaEntry(dto: PfsMediaEntryDto): MediaEntry = MediaEntry(
        homeUrl = dto.homeUrl,
        currentUrl = dto.currentUrl,
        autoLoop = dto.autoLoop,
        autoPlay = dto.autoPlay,
        autoScale = dto.autoScale,
        autoZoom = dto.autoZoom,
        controls = dto.controls,
        widthPx = dto.widthPx,
        heightPx = dto.heightPx,
        altImageEnable = dto.altImageEnable,
        firstClickInteract = dto.firstClickInteract,
        whitelistEnable = dto.whitelistEnable,
        whitelist = dto.whitelist,
        permsInteract = dto.permsInteract,
        permsControl = dto.permsControl,
    )

    private fun inspectInfoToDto(info: ObjectInspectInfo): PfsObjectInspectInfoDto = PfsObjectInspectInfoDto(
        objectId = info.objectId.toString(),
        creatorId = info.creatorId?.toString(),
        ownerId = info.ownerId?.toString(),
        groupId = info.groupId?.toString(),
        lastOwnerId = info.lastOwnerId?.toString(),
        baseMask = info.baseMask,
        ownerMask = info.ownerMask,
        groupMask = info.groupMask,
        everyoneMask = info.everyoneMask,
        nextOwnerMask = info.nextOwnerMask,
        saleType = info.saleType,
        salePrice = info.salePrice,
        name = info.name,
        description = info.description,
        touchName = info.touchName,
        sitName = info.sitName,
    )

    private fun dtoToInspectInfo(dto: PfsObjectInspectInfoDto): ObjectInspectInfo = ObjectInspectInfo(
        objectId = parseUuidOrThrow(dto.objectId, "prim.inspectInfo.objectId"),
        creatorId = dto.creatorId?.let { parseUuidOrThrow(it, "prim.inspectInfo.creatorId") },
        ownerId = dto.ownerId?.let { parseUuidOrThrow(it, "prim.inspectInfo.ownerId") },
        groupId = dto.groupId?.let { parseUuidOrThrow(it, "prim.inspectInfo.groupId") },
        lastOwnerId = dto.lastOwnerId?.let { parseUuidOrThrow(it, "prim.inspectInfo.lastOwnerId") },
        baseMask = dto.baseMask,
        ownerMask = dto.ownerMask,
        groupMask = dto.groupMask,
        everyoneMask = dto.everyoneMask,
        nextOwnerMask = dto.nextOwnerMask,
        saleType = dto.saleType,
        salePrice = dto.salePrice,
        name = dto.name,
        description = dto.description,
        touchName = dto.touchName,
        sitName = dto.sitName,
    )

    private fun taskInventoryItemToDto(item: TaskInventoryItem): PfsTaskInventoryItemDto = PfsTaskInventoryItemDto(
        itemId = item.itemId.toString(),
        parentId = item.parentId.toString(),
        assetId = item.assetId?.toString(),
        name = item.name,
        description = item.description,
        assetType = item.assetType,
        invType = item.invType,
        flags = item.flags,
        ownerMask = item.ownerMask,
        nextOwnerMask = item.nextOwnerMask,
        ownerId = item.ownerId?.toString(),
        baseMask = item.baseMask,
        groupMask = item.groupMask,
        everyoneMask = item.everyoneMask,
        groupId = item.groupId?.toString(),
    )

    private fun dtoToTaskInventoryItem(dto: PfsTaskInventoryItemDto): TaskInventoryItem = TaskInventoryItem(
        itemId = parseUuidOrThrow(dto.itemId, "prim.taskInventory.itemId"),
        parentId = parseUuidOrThrow(dto.parentId, "prim.taskInventory.parentId"),
        assetId = dto.assetId?.let { parseUuidOrThrow(it, "prim.taskInventory.assetId") },
        name = dto.name,
        description = dto.description,
        assetType = dto.assetType,
        invType = dto.invType,
        flags = dto.flags,
        ownerMask = dto.ownerMask,
        nextOwnerMask = dto.nextOwnerMask,
        ownerId = dto.ownerId?.let { parseUuidOrThrow(it, "prim.taskInventory.ownerId") },
        baseMask = dto.baseMask,
        groupMask = dto.groupMask,
        everyoneMask = dto.everyoneMask,
        groupId = dto.groupId?.let { parseUuidOrThrow(it, "prim.taskInventory.groupId") },
    )

    private fun materialOverrideToDto(override: MaterialOverride): PfsMaterialOverrideDto = PfsMaterialOverrideDto(
        baseColor = override.baseColor?.toList(),
        emissive = override.emissive?.toList(),
        metallicFactor = override.metallicFactor,
        roughnessFactor = override.roughnessFactor,
        alphaMode = override.alphaMode?.name,
        alphaCutoff = override.alphaCutoff,
        doubleSided = override.doubleSided,
        textures = override.textures.map { it?.toString() },
        transforms = override.transforms.entries
            .sortedBy { it.key.ordinal }
            .associate { (slot, xf) ->
                slot.name to PfsTextureTransformOverrideDto(
                    offsetU = xf.offsetU,
                    offsetV = xf.offsetV,
                    scaleU = xf.scaleU,
                    scaleV = xf.scaleV,
                    rotation = xf.rotation,
                )
            },
        ior = override.ior,
        specularFactor = override.specularFactor,
        specularColorFactor = override.specularColorFactor?.toList(),
    )

    private fun dtoToMaterialOverride(dto: PfsMaterialOverrideDto): MaterialOverride = MaterialOverride(
        baseColor = dto.baseColor?.let { floatArrayOfSize(it, 4, 1f) },
        emissive = dto.emissive?.let { floatArrayOfSize(it, 3, 0f) },
        metallicFactor = dto.metallicFactor,
        roughnessFactor = dto.roughnessFactor,
        alphaMode = dto.alphaMode?.let { raw -> runCatching { AlphaMode.valueOf(raw) }.getOrNull() },
        alphaCutoff = dto.alphaCutoff,
        doubleSided = dto.doubleSided,
        textures = dto.textures.map { raw ->
            raw?.let { parseUuidOrThrow(it, "prim.faceMaterialOverrides.textures") }
        },
        transforms = dto.transforms.entries.mapNotNull { (slotName, xf) ->
            val slot = runCatching { TextureSlot.valueOf(slotName) }.getOrNull() ?: return@mapNotNull null
            slot to TextureTransformOverride(
                offsetU = xf.offsetU,
                offsetV = xf.offsetV,
                scaleU = xf.scaleU,
                scaleV = xf.scaleV,
                rotation = xf.rotation,
            )
        }.toMap(),
        ior = dto.ior,
        specularFactor = dto.specularFactor,
        specularColorFactor = dto.specularColorFactor?.let { floatArrayOfSize(it, 3, 1f) },
    )

    private fun textureTransformToDto(transform: TextureTransform): PfsTextureTransformDto = PfsTextureTransformDto(
        offsetU = transform.offsetU,
        offsetV = transform.offsetV,
        scaleU = transform.scaleU,
        scaleV = transform.scaleV,
        rotation = transform.rotation,
    )

    private fun dtoToTextureTransform(dto: PfsTextureTransformDto): TextureTransform = TextureTransform(
        offsetU = dto.offsetU,
        offsetV = dto.offsetV,
        scaleU = dto.scaleU,
        scaleV = dto.scaleV,
        rotation = dto.rotation,
    )

    private fun legacyMaterialToDto(material: LegacyMaterial): PfsLegacyMaterialDto = PfsLegacyMaterialDto(
        diffuseAlphaMode = material.diffuseAlphaMode.name,
        alphaMaskCutoff = material.alphaMaskCutoff,
        normMap = material.normMap?.toString(),
        normTransform = textureTransformToDto(material.normTransform),
        specMap = material.specMap?.toString(),
        specTransform = textureTransformToDto(material.specTransform),
        specColorR = material.specColorR,
        specColorG = material.specColorG,
        specColorB = material.specColorB,
        specColorA = material.specColorA,
        specExp = material.specExp,
        envIntensity = material.envIntensity,
    )

    private fun dtoToLegacyMaterial(dto: PfsLegacyMaterialDto): LegacyMaterial = LegacyMaterial(
        diffuseAlphaMode = LegacyAlphaMode.fromLlsd(dto.diffuseAlphaMode) ?: LegacyAlphaMode.BLEND,
        alphaMaskCutoff = dto.alphaMaskCutoff.coerceIn(0, 255),
        normMap = dto.normMap?.let { parseUuidOrThrow(it, "prim.faceLegacyMaterials.normMap") },
        normTransform = dtoToTextureTransform(dto.normTransform),
        specMap = dto.specMap?.let { parseUuidOrThrow(it, "prim.faceLegacyMaterials.specMap") },
        specTransform = dtoToTextureTransform(dto.specTransform),
        specColorR = if (dto.specColorR.isFinite()) dto.specColorR.coerceIn(0f, 1f) else 1f,
        specColorG = if (dto.specColorG.isFinite()) dto.specColorG.coerceIn(0f, 1f) else 1f,
        specColorB = if (dto.specColorB.isFinite()) dto.specColorB.coerceIn(0f, 1f) else 1f,
        specColorA = if (dto.specColorA.isFinite()) dto.specColorA.coerceIn(0f, 1f) else 1f,
        specExp = dto.specExp.coerceIn(0, 255),
        envIntensity = dto.envIntensity.coerceIn(0, 255),
    )

    private fun faceToDto(face: FaceAppearance): PfsFaceAppearanceDto = PfsFaceAppearanceDto(
        textureId = face.textureId.toString(),
        color = face.color.toList(),
        repeatU = face.repeatU,
        repeatV = face.repeatV,
        glow = face.glow,
        offsetU = face.offsetU,
        offsetV = face.offsetV,
        rotation = face.rotation,
        fullbright = face.fullbright,
        materialId = face.materialId.toString(),
        bumpiness = face.bumpiness,
        shininess = face.shininess,
        texGen = face.texGen,
        hasMedia = face.hasMedia,
        mediaReservedFlags = face.mediaReservedFlags,
    )

    private fun dtoToFace(dto: PfsFaceAppearanceDto): FaceAppearance = FaceAppearance(
        textureId = parseUuidOrThrow(dto.textureId, "face.textureId"),
        color = floatArrayOfSize(dto.color, 4, 1f),
        repeatU = dto.repeatU,
        repeatV = dto.repeatV,
        glow = dto.glow,
        offsetU = dto.offsetU,
        offsetV = dto.offsetV,
        rotation = dto.rotation,
        fullbright = dto.fullbright,
        materialId = dto.materialId?.let { parseUuidOrThrow(it, "face.materialId") } ?: FaceAppearance.NULL_ID,
        bumpiness = dto.bumpiness,
        shininess = dto.shininess,
        texGen = dto.texGen,
        hasMedia = dto.hasMedia,
        mediaReservedFlags = dto.mediaReservedFlags,
    )

    private fun floatArrayOfSize(values: List<Float>, size: Int, fill: Float): FloatArray = FloatArray(size) { i ->
        values.getOrNull(i) ?: fill
    }

    private fun workspaceSettingsToDto(settings: PfsWorkspaceSettings): PfsWorkspaceSettingsDto {
        val sanitized = settings.sanitized()
        val grid = sanitized.gridSettings
        return PfsWorkspaceSettingsDto(
            gridSettings = PfsBuildGridSettingsDto(
                frame = grid.frame.name,
                snapEnabled = grid.snapEnabled,
                gridUnitMeters = grid.gridUnitMeters,
                snapToSubUnits = grid.snapToSubUnits,
                rotationStepDegrees = grid.rotationStepDegrees,
                decimalPrecision = grid.decimalPrecision,
                stretchBothSides = grid.stretchBothSides,
                stretchTextures = grid.stretchTextures,
                selectOwnedOnly = grid.selectOwnedOnly,
                selectMovableOnly = grid.selectMovableOnly,
                limitSelectDistance = grid.limitSelectDistance,
                maxSelectDistanceMeters = grid.maxSelectDistanceMeters,
                editAxisAtRoot = grid.editAxisAtRoot,
                selectBySurrounding = grid.selectBySurrounding,
            ),
            targetParcelBudget = sanitized.targetParcelBudget,
            copySelectionKeepTool = sanitized.copySelectionKeepTool,
            copySelectionCenterCopy = sanitized.copySelectionCenterCopy,
            copySelectionRotateCopy = sanitized.copySelectionRotateCopy,
        )
    }

    private fun dtoToWorkspaceSettings(dto: PfsWorkspaceSettingsDto): PfsWorkspaceSettings = PfsWorkspaceSettings(
        gridSettings = BuildGridSettings(
            frame = BuildCoordinateFrame.fromKey(dto.gridSettings.frame),
            snapEnabled = dto.gridSettings.snapEnabled,
            gridUnitMeters = dto.gridSettings.gridUnitMeters,
            snapToSubUnits = dto.gridSettings.snapToSubUnits,
            rotationStepDegrees = dto.gridSettings.rotationStepDegrees,
            decimalPrecision = dto.gridSettings.decimalPrecision,
            stretchBothSides = dto.gridSettings.stretchBothSides,
            stretchTextures = dto.gridSettings.stretchTextures,
            selectOwnedOnly = dto.gridSettings.selectOwnedOnly,
            selectMovableOnly = dto.gridSettings.selectMovableOnly,
            limitSelectDistance = dto.gridSettings.limitSelectDistance,
            maxSelectDistanceMeters = dto.gridSettings.maxSelectDistanceMeters,
            editAxisAtRoot = dto.gridSettings.editAxisAtRoot,
            selectBySurrounding = dto.gridSettings.selectBySurrounding,
        ),
        targetParcelBudget = dto.targetParcelBudget,
        copySelectionKeepTool = dto.copySelectionKeepTool,
        copySelectionCenterCopy = dto.copySelectionCenterCopy,
        copySelectionRotateCopy = dto.copySelectionRotateCopy,
    ).sanitized()

    /** Utility for comparing two [GltfMaterial] instances by value (including array channels). */
    fun materialsEqual(a: GltfMaterial, b: GltfMaterial): Boolean = a == b
}

@Serializable
internal data class PfsBuildGridSettingsDto(
    val frame: String = BuildCoordinateFrame.WORLD.name,
    val snapEnabled: Boolean = false,
    val gridUnitMeters: Float = BuildGridSettings.DEFAULT_GRID_UNIT_METERS,
    val snapToSubUnits: Boolean = false,
    val rotationStepDegrees: Float = BuildGridSettings.DEFAULT_ROTATION_STEP_DEGREES,
    val decimalPrecision: Int = BuildGridSettings.DEFAULT_DECIMAL_PRECISION,
    val stretchBothSides: Boolean = true,
    val stretchTextures: Boolean = false,
    val selectOwnedOnly: Boolean = false,
    val selectMovableOnly: Boolean = false,
    val limitSelectDistance: Boolean = true,
    val maxSelectDistanceMeters: Float = BuildGridSettings.DEFAULT_MAX_SELECT_DISTANCE_METERS,
    val editAxisAtRoot: Boolean = false,
    val selectBySurrounding: Boolean = false,
)

@Serializable
internal data class PfsWorkspaceSettingsDto(
    val gridSettings: PfsBuildGridSettingsDto = PfsBuildGridSettingsDto(),
    val targetParcelBudget: Int? = null,
    val copySelectionKeepTool: Boolean = false,
    val copySelectionCenterCopy: Boolean = true,
    val copySelectionRotateCopy: Boolean = true,
)

@Serializable
internal data class PfsSceneDocument(
    val regionName: String = LocalGridServer.REGION_NAME,
    val prims: List<PfsPrimDto> = emptyList(),
    val workspaceSettings: PfsWorkspaceSettingsDto? = null,
)

@Serializable
internal data class PfsVec3Dto(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
)

@Serializable
internal data class PfsQuatDto(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val w: Float = 1f,
)

@Serializable
internal data class PfsPrimParamsDto(
    val pathCurve: Int = 0x10,
    val profileCurve: Int = 1,
    val pathBegin: Float = 0f,
    val pathEnd: Float = 1f,
    val pathScaleX: Float = 1f,
    val pathScaleY: Float = 1f,
    val shearX: Float = 0f,
    val shearY: Float = 0f,
    val twist: Float = 0f,
    val twistBegin: Float = 0f,
    val radiusOffset: Float = 0f,
    val taperX: Float = 0f,
    val taperY: Float = 0f,
    val revolutions: Float = 1f,
    val skew: Float = 0f,
    val profileBegin: Float = 0f,
    val profileEnd: Float = 1f,
    val profileHollow: Float = 0f,
)

@Serializable
internal data class PfsFaceAppearanceDto(
    val textureId: String = FaceAppearance.BLANK_ID.toString(),
    val color: List<Float> = listOf(1f, 1f, 1f, 1f),
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val glow: Float = 0f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
    val fullbright: Boolean = false,
    val materialId: String? = null,
    val bumpiness: Int = 0,
    val shininess: Int = 0,
    val texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
    val hasMedia: Boolean = false,
    val mediaReservedFlags: Int = 0,
)

@Serializable
internal data class PfsTextureEntryDto(
    val defaultFace: PfsFaceAppearanceDto,
    val faces: Map<String, PfsFaceAppearanceDto> = emptyMap(),
)

@Serializable
internal data class PfsLightParamsDto(
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val intensity: Float,
    val radius: Float,
    val falloff: Float,
    val cutoff: Float,
)

@Serializable
internal data class PfsLightImageParamsDto(
    val texture: String,
    val fov: Float,
    val focus: Float,
    val ambiance: Float,
)

@Serializable
internal data class PfsFlexibleParamsDto(
    val softness: Int = 2,
    val gravity: Float = 0.3f,
    val drag: Float = 2.0f,
    val wind: Float = 0.0f,
    val tension: Float = 1.0f,
    val force: PfsVec3Dto = PfsVec3Dto(),
)

@Serializable
internal data class PfsObjectPhysicsDataDto(
    val physicsShapeType: Int = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
    val density: Float = ObjectPhysicsData.DEFAULT_DENSITY,
    val friction: Float = ObjectPhysicsData.DEFAULT_FRICTION,
    val restitution: Float = ObjectPhysicsData.DEFAULT_RESTITUTION,
    val gravityMultiplier: Float = ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER,
)

@Serializable
internal data class PfsSculptInfoDto(
    val assetId: String,
    val type: Int,
)

@Serializable
internal data class PfsReflectionProbeParamsDto(
    val ambiance: Float = 0f,
    val clipDistance: Float = 0f,
    val isBox: Boolean = false,
    val isDynamic: Boolean = false,
    val isMirror: Boolean = false,
)

@Serializable
internal data class PfsTextureAnimParamsDto(
    val mode: Int,
    val face: Int,
    val sizeX: Int,
    val sizeY: Int,
    val start: Float,
    val length: Float,
    val rate: Float,
)

@Serializable
internal data class PfsParticleParamsDto(
    val partFlags: Long,
    val pattern: Int,
    val maxAge: Float,
    val startAge: Float,
    val innerAngle: Float,
    val outerAngle: Float,
    val burstRate: Float,
    val burstRadius: Float,
    val burstSpeedMin: Float,
    val burstSpeedMax: Float,
    val burstPartCount: Int,
    val angularVelocity: PfsVec3Dto,
    val partAcceleration: PfsVec3Dto,
    val textureId: String,
    val targetId: String,
    val dataFlags: Long,
    val partMaxAge: Float,
    val startColor: List<Float>,
    val endColor: List<Float>,
    val startScaleX: Float,
    val startScaleY: Float,
    val endScaleX: Float,
    val endScaleY: Float,
    val startGlow: Float = 0f,
    val endGlow: Float = 0f,
)

@Serializable
internal data class PfsMediaEntryDto(
    val homeUrl: String = "",
    val currentUrl: String = "",
    val autoLoop: Boolean = false,
    val autoPlay: Boolean = false,
    val autoScale: Boolean = false,
    val autoZoom: Boolean = false,
    val controls: Int = 0,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val altImageEnable: Boolean = false,
    val firstClickInteract: Boolean = false,
    val whitelistEnable: Boolean = false,
    val whitelist: List<String> = emptyList(),
    val permsInteract: Int = ObjectMediaPlayback.PERM_ALL,
    val permsControl: Int = ObjectMediaPlayback.PERM_ALL,
)

@Serializable
internal data class PfsObjectInspectInfoDto(
    val objectId: String,
    val creatorId: String? = null,
    val ownerId: String? = null,
    val groupId: String? = null,
    val lastOwnerId: String? = null,
    val baseMask: Long = 0L,
    val ownerMask: Long = 0L,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = 0L,
    val saleType: Int = 0,
    val salePrice: Int = 0,
    val name: String = "",
    val description: String = "",
    val touchName: String = "",
    val sitName: String = "",
)

@Serializable
internal data class PfsTaskInventoryItemDto(
    val itemId: String,
    val parentId: String,
    val assetId: String? = null,
    val name: String,
    val description: String = "",
    val assetType: Int,
    val invType: Int,
    val flags: Long = 0L,
    val ownerMask: Long = 0L,
    val nextOwnerMask: Long = 0L,
    val ownerId: String? = null,
    val baseMask: Long = 0L,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val groupId: String? = null,
)

@Serializable
internal data class PfsTextureTransformOverrideDto(
    val offsetU: Float? = null,
    val offsetV: Float? = null,
    val scaleU: Float? = null,
    val scaleV: Float? = null,
    val rotation: Float? = null,
)

@Serializable
internal data class PfsMaterialOverrideDto(
    val baseColor: List<Float>? = null,
    val emissive: List<Float>? = null,
    val metallicFactor: Float? = null,
    val roughnessFactor: Float? = null,
    val alphaMode: String? = null,
    val alphaCutoff: Float? = null,
    val doubleSided: Boolean? = null,
    val textures: List<String?> = emptyList(),
    val transforms: Map<String, PfsTextureTransformOverrideDto> = emptyMap(),
    val ior: Float? = null,
    val specularFactor: Float? = null,
    val specularColorFactor: List<Float>? = null,
)

@Serializable
internal data class PfsTextureTransformDto(
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val scaleU: Float = 1f,
    val scaleV: Float = 1f,
    val rotation: Float = 0f,
)

@Serializable
internal data class PfsLegacyMaterialDto(
    val diffuseAlphaMode: String = LegacyAlphaMode.BLEND.name,
    val alphaMaskCutoff: Int = 0,
    val normMap: String? = null,
    val normTransform: PfsTextureTransformDto = PfsTextureTransformDto(),
    val specMap: String? = null,
    val specTransform: PfsTextureTransformDto = PfsTextureTransformDto(),
    val specColorR: Float = 1f,
    val specColorG: Float = 1f,
    val specColorB: Float = 1f,
    val specColorA: Float = 1f,
    val specExp: Int = LegacyMaterial.DEFAULT_SPEC_EXP,
    val envIntensity: Int = LegacyMaterial.DEFAULT_ENV_INTENSITY,
)

@Serializable
internal data class PfsPrimDto(
    val localId: Long,
    val fullId: String? = null,
    val name: String,
    val parentId: Long = 0L,
    val linkOrder: Int = 0,
    val position: PfsVec3Dto = PfsVec3Dto(),
    val rotation: PfsQuatDto = PfsQuatDto(),
    val scale: PfsVec3Dto = PfsVec3Dto(1f, 1f, 1f),
    val params: PfsPrimParamsDto = PfsPrimParamsDto(),
    val textures: PfsTextureEntryDto? = null,
    val materialIds: List<String> = emptyList(),
    val light: PfsLightParamsDto? = null,
    val lightImage: PfsLightImageParamsDto? = null,
    val flexible: PfsFlexibleParamsDto? = null,
    val physicsData: PfsObjectPhysicsDataDto? = null,
    val sculpt: PfsSculptInfoDto? = null,
    val reflectionProbe: PfsReflectionProbeParamsDto? = null,
    val textureAnim: PfsTextureAnimParamsDto? = null,
    val particles: PfsParticleParamsDto? = null,
    val isAnimesh: Boolean = false,
    val pcode: Int = PCode.PRIM,
    val treeSpecies: Int? = null,
    val physicalMaterial: Int = PhysicalMaterial.WOOD,
    val clickAction: Int = ClickAction.TOUCH,
    val updateFlags: Long = 0L,
    val text: String? = null,
    val textColor: Int = SimObject.DEFAULT_TEXT_COLOR,
    val mediaEntries: List<PfsMediaEntryDto?> = emptyList(),
    val inspectInfo: PfsObjectInspectInfoDto? = null,
    val taskInventory: List<PfsTaskInventoryItemDto> = emptyList(),
    val faceMaterialOverrides: Map<String, PfsMaterialOverrideDto> = emptyMap(),
    val faceLegacyMaterials: Map<String, PfsLegacyMaterialDto> = emptyMap(),
)
