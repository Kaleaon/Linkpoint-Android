package app.linkpoint.core.scene

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * Persisted reconciliation record for a single prim in a synced PrimForge Studio (`.pfs`) project.
 *
 * Keyed by [localPrimId] (matching [LocalScenePrim.localId]) within a [StudioBuildSyncManifest].
 */
@Serializable
data class StudioBuildSyncPrimRecord(
    val localPrimId: Long,
    val gridFullId: String,
    val lastGridLocalId: Long? = null,
    val lastSyncedPropertyHash: String,
    val lastLivePropertyHash: String? = null,
    val isLinksetRoot: Boolean = false,
    val updatedAtUtc: String = Instant.now().toString(),
) {
    fun gridFullUuidOrNull(): UUID? = runCatching { UUID.fromString(gridFullId.trim()) }.getOrNull()
}

/**
 * Per-account, per-project, per-region sync manifest mapping local `.pfs` prim IDs to live grid
 * object UUIDs, last-synced property hashes, and promoted asset UUIDs.
 */
@Serializable
data class StudioBuildSyncManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val accountScope: String,
    val projectId: String,
    val projectName: String,
    val regionId: String,
    val regionName: String = "",
    val anchorPosition: List<Float>? = null,
    val promotedTextures: Map<String, String> = emptyMap(),
    val promotedMaterials: Map<String, String> = emptyMap(),
    val prims: Map<Long, StudioBuildSyncPrimRecord> = emptyMap(),
    val updatedAtUtc: String = Instant.now().toString(),
) {
    fun anchorVec3OrNull(): Vec3? {
        val anchor = anchorPosition ?: return null
        if (anchor.size < 3) return null
        return Vec3(anchor[0], anchor[1], anchor[2])
    }

    fun promotedTextureUuids(): Map<UUID, UUID> = parseUuidMap(promotedTextures)

    fun promotedMaterialUuids(): Map<UUID, UUID> = parseUuidMap(promotedMaterials)

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1

        private fun parseUuidMap(raw: Map<String, String>): Map<UUID, UUID> {
            if (raw.isEmpty()) return emptyMap()
            val out = LinkedHashMap<UUID, UUID>(raw.size)
            for ((k, v) in raw) {
                val keyUuid = runCatching { UUID.fromString(k) }.getOrNull() ?: continue
                val valUuid = runCatching { UUID.fromString(v) }.getOrNull() ?: continue
                out[keyUuid] = valUuid
            }
            return out
        }
    }
}

/** Persistence contract for per-account, per-project [StudioBuildSyncManifest] records. */
interface StudioBuildSyncManifestStore {
    fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest?
    fun save(manifest: StudioBuildSyncManifest)
    fun delete(accountScope: String, projectId: String, regionId: String): Boolean
    fun listForAccount(accountScope: String): List<StudioBuildSyncManifest>
}

/**
 * Pure-JVM on-disk implementation of [StudioBuildSyncManifestStore] using per-account
 * subdirectories and atomic temp-file + `fd.sync()` + rename writes.
 */
class FileStudioBuildSyncManifestStore(
    private val rootDir: File,
) : StudioBuildSyncManifestStore {
    private val lock = Any()

    override fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest? {
        val safeAccount = sanitizeKey(accountScope)
        val safeProject = sanitizeKey(projectId)
        val safeRegion = sanitizeKey(regionId)
        if (safeAccount.isEmpty() || safeProject.isEmpty() || safeRegion.isEmpty()) return null
        return synchronized(lock) {
            val target = manifestFileLocked(safeAccount, safeProject, safeRegion)
            if (!target.isFile) return@synchronized null
            runCatching {
                manifestJson.decodeFromString(
                    StudioBuildSyncManifest.serializer(),
                    target.readText(Charsets.UTF_8),
                )
            }.getOrNull()
        }
    }

    override fun save(manifest: StudioBuildSyncManifest) {
        val safeAccount = sanitizeKey(manifest.accountScope)
        val safeProject = sanitizeKey(manifest.projectId)
        val safeRegion = sanitizeKey(manifest.regionId)
        require(safeAccount.isNotEmpty()) { "accountScope must not be blank" }
        require(safeProject.isNotEmpty()) { "projectId must not be blank" }
        require(safeRegion.isNotEmpty()) { "regionId must not be blank" }
        synchronized(lock) {
            val target = manifestFileLocked(safeAccount, safeProject, safeRegion)
            val parent = target.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                throw IllegalStateException("Unable to create sync manifest directory '${parent.absolutePath}'")
            }
            val temp = File(parent, "${target.name}.tmp")
            val payload = manifestJson.encodeToString(manifest).toByteArray(Charsets.UTF_8)
            FileOutputStream(temp).use { fos ->
                fos.write(payload)
                fos.flush()
                fos.fd.sync()
            }
            moveReplacing(temp, target)
        }
    }

    override fun delete(accountScope: String, projectId: String, regionId: String): Boolean {
        val safeAccount = sanitizeKey(accountScope)
        val safeProject = sanitizeKey(projectId)
        val safeRegion = sanitizeKey(regionId)
        if (safeAccount.isEmpty() || safeProject.isEmpty() || safeRegion.isEmpty()) return false
        return synchronized(lock) {
            val target = manifestFileLocked(safeAccount, safeProject, safeRegion)
            val deleted = target.exists() && target.delete()
            val dir = target.parentFile
            if (dir != null && dir.isDirectory && dir.listFiles()?.isEmpty() == true) {
                val _ = dir.delete()
            }
            deleted
        }
    }

    override fun listForAccount(accountScope: String): List<StudioBuildSyncManifest> {
        val safeAccount = sanitizeKey(accountScope)
        if (safeAccount.isEmpty()) return emptyList()
        return synchronized(lock) {
            val dir = File(rootDir, safeAccount)
            if (!dir.isDirectory) return@synchronized emptyList()
            dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".json") }
                ?.sortedBy { it.name }
                ?.mapNotNull { file ->
                    runCatching {
                        manifestJson.decodeFromString(
                            StudioBuildSyncManifest.serializer(),
                            file.readText(Charsets.UTF_8),
                        )
                    }.getOrNull()
                }
                .orEmpty()
        }
    }

    private fun manifestFileLocked(safeAccount: String, safeProject: String, safeRegion: String): File = File(File(rootDir, safeAccount), "${safeProject}__$safeRegion.json")

    private fun moveReplacing(source: File, target: File) {
        try {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        private val SAFE_KEY_REGEX = Regex("[^A-Za-z0-9._-]")

        private val manifestJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        fun sanitizeKey(raw: String): String = raw.trim().replace(SAFE_KEY_REGEX, "_").take(128)
    }
}

/** In-memory [StudioBuildSyncManifestStore] useful for unit tests and ephemeral sessions. */
class InMemoryStudioBuildSyncManifestStore : StudioBuildSyncManifestStore {
    private val lock = Any()
    private val entries = LinkedHashMap<Triple<String, String, String>, StudioBuildSyncManifest>()

    override fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest? = synchronized(lock) {
        entries[Triple(accountScope.trim(), projectId.trim(), regionId.trim())]
    }

    override fun save(manifest: StudioBuildSyncManifest) {
        synchronized(lock) {
            entries[Triple(manifest.accountScope.trim(), manifest.projectId.trim(), manifest.regionId.trim())] = manifest
        }
    }

    override fun delete(accountScope: String, projectId: String, regionId: String): Boolean = synchronized(lock) {
        entries.remove(Triple(accountScope.trim(), projectId.trim(), regionId.trim())) != null
    }

    override fun listForAccount(accountScope: String): List<StudioBuildSyncManifest> = synchronized(lock) {
        val trimmed = accountScope.trim()
        entries.values.filter { it.accountScope.trim() == trimmed }
    }
}

/** Deterministic region identity key derived from [RegionInfo]. */
fun canonicalRegionIdentity(region: RegionInfo?): String {
    if (region == null) return "unknown-region"
    region.regionId?.let { id ->
        if (id.mostSignificantBits != 0L || id.leastSignificantBits != 0L) {
            return "region-$id"
        }
    }
    if (region.handle != 0L) {
        return "handle-${java.lang.Long.toUnsignedString(region.handle)}"
    }
    val cleanName = region.name?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return if (cleanName.isNotEmpty()) "name-$cleanName" else "unknown-region"
}

/**
 * Deterministic SHA-256 hash of all wire-applied properties for a [LocalScenePrim] at
 * [targetPosition], used to detect local `.pfs` edits between sync runs.
 */
internal fun computeProjectPrimHash(
    prim: LocalScenePrim,
    targetPosition: Vec3,
    promotedTextures: Map<UUID, UUID> = emptyMap(),
    promotedMaterials: Map<UUID, UUID> = emptyMap(),
): String {
    val sb = StringBuilder(512)
    sb.append("v1|name=").append(prim.name.take(63))
    sb.append("|pos=").append(formatVec3(targetPosition))
    sb.append("|rot=").append(formatQuat(prim.rotation.normalized()))
    sb.append("|scale=").append(formatVec3(Vec3(prim.sx, prim.sy, prim.sz)))
    sb.append("|flags=").append(prim.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|click=").append(prim.clickAction)
    sb.append("|animesh=").append(prim.isAnimesh)
    appendPrimParams(sb, prim.params)
    appendLight(sb, prim.light)
    appendLightImage(sb, prim.lightImage, promotedTextures)
    appendFlexible(sb, prim.flexible)
    appendPhysics(sb, prim.physicsData)
    appendReflectionProbe(sb, prim.reflectionProbe)
    appendTextureEntry(sb, prim.textures, promotedTextures)
    appendMaterialIds(sb, prim.materialIds, promotedMaterials)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Deterministic SHA-256 hash of the wire-observable [SimObject] state currently in [SceneStore],
 * used to detect remote live edits (drift) before overwriting an existing prim.
 */
internal fun computeLiveObjectHash(obj: SimObject): String {
    val sb = StringBuilder(512)
    sb.append("v1|pos=").append(formatVec3(obj.position))
    sb.append("|rot=").append(formatQuat(obj.rotation.normalized()))
    sb.append("|scale=").append(formatVec3(obj.scale))
    sb.append("|flags=").append(obj.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|click=").append(obj.clickAction)
    sb.append("|animesh=").append(obj.isAnimesh)
    appendPrimParams(sb, obj.params)
    appendLight(sb, obj.light)
    appendLightImage(sb, obj.lightImage, emptyMap())
    appendFlexible(sb, obj.flexible)
    appendPhysics(sb, obj.physicsData)
    appendReflectionProbe(sb, obj.reflectionProbe)
    appendTextureEntry(sb, obj.textures, emptyMap())
    appendMaterialIds(sb, obj.materialIds, emptyMap())
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

private const val WIRE_OBJECT_FLAGS_MASK: Long = 0x00000001L or 0x00000010L or 0x00000400L or 0x00800000L

private fun formatFloat(v: Float): String {
    val clean = if (v == 0f) 0f else v
    return String.format(Locale.ROOT, "%.4f", clean)
}

private fun formatVec3(v: Vec3): String = "${formatFloat(v.x)},${formatFloat(v.y)},${formatFloat(v.z)}"

private fun formatQuat(q: Quat): String {
    // Canonicalize sign since q and -q represent the same rotation.
    val sign = if (q.w < 0f || (q.w == 0f && (q.z < 0f || (q.z == 0f && (q.y < 0f || (q.y == 0f && q.x < 0f)))))) -1f else 1f
    return "${formatFloat(q.x * sign)},${formatFloat(q.y * sign)},${formatFloat(q.z * sign)},${formatFloat(q.w * sign)}"
}

private fun appendPrimParams(sb: StringBuilder, p: PrimParams) {
    sb.append("|shape=")
        .append(p.pathCurve).append(',')
        .append(p.profileCurve).append(',')
        .append(formatFloat(p.pathBegin)).append(',')
        .append(formatFloat(p.pathEnd)).append(',')
        .append(formatFloat(p.pathScaleX)).append(',')
        .append(formatFloat(p.pathScaleY)).append(',')
        .append(formatFloat(p.shearX)).append(',')
        .append(formatFloat(p.shearY)).append(',')
        .append(formatFloat(p.twist)).append(',')
        .append(formatFloat(p.twistBegin)).append(',')
        .append(formatFloat(p.radiusOffset)).append(',')
        .append(formatFloat(p.taperX)).append(',')
        .append(formatFloat(p.taperY)).append(',')
        .append(formatFloat(p.revolutions)).append(',')
        .append(formatFloat(p.skew)).append(',')
        .append(formatFloat(p.profileBegin)).append(',')
        .append(formatFloat(p.profileEnd)).append(',')
        .append(formatFloat(p.profileHollow))
}

private fun appendLight(sb: StringBuilder, l: LightParams?) {
    sb.append("|light=")
    if (l == null) {
        sb.append("none")
    } else {
        sb.append(formatFloat(l.colorR)).append(',')
            .append(formatFloat(l.colorG)).append(',')
            .append(formatFloat(l.colorB)).append(',')
            .append(formatFloat(l.intensity)).append(',')
            .append(formatFloat(l.radius)).append(',')
            .append(formatFloat(l.falloff)).append(',')
            .append(formatFloat(l.cutoff))
    }
}

private fun appendLightImage(sb: StringBuilder, li: LightImageParams?, promotedTextures: Map<UUID, UUID>) {
    sb.append("|lightImage=")
    if (li == null) {
        sb.append("none")
    } else {
        val tex = promotedTextures[li.texture] ?: li.texture
        sb.append(tex).append(',')
            .append(formatFloat(li.fov)).append(',')
            .append(formatFloat(li.focus)).append(',')
            .append(formatFloat(li.ambiance))
    }
}

private fun appendFlexible(sb: StringBuilder, f: FlexibleParams?) {
    sb.append("|flex=")
    if (f == null) {
        sb.append("none")
    } else {
        sb.append(f.softness).append(',')
            .append(formatFloat(f.gravity)).append(',')
            .append(formatFloat(f.drag)).append(',')
            .append(formatFloat(f.wind)).append(',')
            .append(formatFloat(f.tension)).append(',')
            .append(formatVec3(f.force))
    }
}

private fun appendPhysics(sb: StringBuilder, p: ObjectPhysicsData?) {
    sb.append("|phys=")
    if (p == null) {
        sb.append("none")
    } else {
        val c = p.clamped()
        sb.append(c.physicsShapeType).append(',')
            .append(formatFloat(c.density)).append(',')
            .append(formatFloat(c.friction)).append(',')
            .append(formatFloat(c.restitution)).append(',')
            .append(formatFloat(c.gravityMultiplier))
    }
}

private fun appendReflectionProbe(sb: StringBuilder, r: ReflectionProbeParams?) {
    sb.append("|probe=")
    if (r == null) {
        sb.append("none")
    } else {
        sb.append(formatFloat(r.ambiance)).append(',')
            .append(formatFloat(r.clipDistance)).append(',')
            .append(r.isBox).append(',')
            .append(r.isDynamic).append(',')
            .append(r.isMirror)
    }
}

private fun appendTextureEntry(sb: StringBuilder, te: TextureEntry?, promotedTextures: Map<UUID, UUID>) {
    sb.append("|te=")
    if (te == null) {
        sb.append("none")
        return
    }
    appendFace(sb, te.default, promotedTextures)
    for (idx in te.explicitFaces.sorted()) {
        sb.append(';').append(idx).append(':')
        appendFace(sb, te.face(idx), promotedTextures)
    }
}

private fun appendFace(sb: StringBuilder, f: FaceAppearance, promotedTextures: Map<UUID, UUID>) {
    val tex = promotedTextures[f.textureId] ?: f.textureId
    sb.append(tex).append(',')
        .append(formatFloat(f.color.getOrNull(0) ?: 1f)).append(',')
        .append(formatFloat(f.color.getOrNull(1) ?: 1f)).append(',')
        .append(formatFloat(f.color.getOrNull(2) ?: 1f)).append(',')
        .append(formatFloat(f.color.getOrNull(3) ?: 1f)).append(',')
        .append(formatFloat(f.repeatU)).append(',')
        .append(formatFloat(f.repeatV)).append(',')
        .append(formatFloat(f.glow)).append(',')
        .append(formatFloat(f.offsetU)).append(',')
        .append(formatFloat(f.offsetV)).append(',')
        .append(formatFloat(f.rotation)).append(',')
        .append(f.fullbright).append(',')
        .append(f.materialId).append(',')
        .append(f.bumpiness).append(',')
        .append(f.shininess).append(',')
        .append(f.texGen)
}

private fun appendMaterialIds(sb: StringBuilder, materialIds: List<UUID>, promotedMaterials: Map<UUID, UUID>) {
    sb.append("|mats=")
    if (materialIds.isEmpty()) {
        sb.append("none")
    } else {
        for ((idx, id) in materialIds.withIndex()) {
            if (idx > 0) sb.append(',')
            sb.append(promotedMaterials[id] ?: id)
        }
    }
}

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
