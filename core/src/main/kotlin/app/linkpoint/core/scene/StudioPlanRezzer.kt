package app.linkpoint.core.scene

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.time.Instant
import java.util.UUID
import java.util.logging.Logger
import kotlin.io.encoding.Base64

/** Physics and rendering flags applied to a rezzed prim via `ObjectFlagUpdate`. */
data class StudioPlanFlags(
    val usePhysics: Boolean = false,
    val isTemporary: Boolean = false,
    val isPhantom: Boolean = false,
    val castShadows: Boolean = false,
) {
    fun toUpdateFlags(): Long {
        var flags = 0L
        if (usePhysics) flags = flags or FLAG_USE_PHYSICS
        if (isTemporary) flags = flags or FLAG_TEMPORARY
        if (isPhantom) flags = flags or FLAG_PHANTOM
        if (castShadows) flags = flags or FLAG_CAST_SHADOWS
        return flags
    }

    companion object {
        const val FLAG_USE_PHYSICS: Long = 0x00000001L
        const val FLAG_TEMPORARY: Long = 0x00000010L
        const val FLAG_PHANTOM: Long = 0x00000400L
        const val FLAG_CAST_SHADOWS: Long = 0x00800000L

        fun fromUpdateFlags(updateFlags: Long): StudioPlanFlags = StudioPlanFlags(
            usePhysics = (updateFlags and FLAG_USE_PHYSICS) != 0L,
            isTemporary = (updateFlags and FLAG_TEMPORARY) != 0L,
            isPhantom = (updateFlags and FLAG_PHANTOM) != 0L,
            castShadows = (updateFlags and FLAG_CAST_SHADOWS) != 0L,
        )
    }
}

/** Embedded local texture payload inside a legacy JSON `.pfs` studio plan. */
data class StudioPlanLocalTexture(
    val localTextureId: UUID,
    val name: String,
    val imageBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is StudioPlanLocalTexture &&
        localTextureId == other.localTextureId &&
        name == other.name &&
        imageBytes.contentEquals(other.imageBytes)

    override fun hashCode(): Int {
        var result = localTextureId.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + imageBytes.contentHashCode()
        return result
    }
}

/** Single prim definition inside a legacy JSON `.pfs` studio plan. */
data class StudioPlanPrim(
    val name: String = "Object",
    val description: String = "",
    val preset: PrimPreset = PrimPreset.BOX,
    val params: PrimParams = PrimParams(),
    val positionOffset: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val scale: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    val flags: StudioPlanFlags = StudioPlanFlags(),
    val light: LightParams? = null,
    val lightImage: LightImageParams? = null,
    val flexible: FlexibleParams? = null,
    val textures: TextureEntry? = null,
    val sculpt: SculptInfo? = null,
    val physicsData: ObjectPhysicsData? = null,
    val materialIds: List<UUID> = emptyList(),
)

/** Legacy JSON `.pfs` studio plan model retained for read-only backward compatibility. */
data class StudioPlan(
    val name: String,
    val prims: List<StudioPlanPrim>,
    val rootIndex: Int = 0,
    val localTextures: List<StudioPlanLocalTexture> = emptyList(),
) {
    /** Distinct synthetic local texture UUIDs referenced across all prim faces and spotlights. */
    fun referencedLocalTextureIds(): List<UUID> {
        val seen = LinkedHashSet<UUID>()
        for (prim in prims) {
            prim.textures?.let { te ->
                if (LocalTextureRegistry.isLocalTextureId(te.default.textureId)) {
                    val _ = seen.add(te.default.textureId)
                }
                for (faceIdx in te.explicitFaces) {
                    val faceTex = te.face(faceIdx).textureId
                    if (LocalTextureRegistry.isLocalTextureId(faceTex)) {
                        val _ = seen.add(faceTex)
                    }
                }
            }
            prim.lightImage?.texture?.let { spotlightTex ->
                if (LocalTextureRegistry.isLocalTextureId(spotlightTex)) {
                    val _ = seen.add(spotlightTex)
                }
            }
        }
        return seen.toList()
    }

    /** Convert this legacy [StudioPlan] into the unified [PrimforgeProject] model. */
    fun toPrimforgeProject(): PrimforgeProject {
        val effectiveRoot = if (prims.isEmpty()) 0 else rootIndex.coerceIn(0, prims.lastIndex)
        val rootLocalId = (effectiveRoot + 1).toLong()
        val rootPrim = prims.getOrNull(effectiveRoot)
        val rootPos = rootPrim?.positionOffset ?: Vec3.ZERO
        val rootRot = rootPrim?.rotation?.normalized() ?: Quat.IDENTITY
        val invRootRot = rootRot.inverse().normalized()
        val convertedPrims = prims.mapIndexed { idx, prim ->
            val localId = (idx + 1).toLong()
            val isChild = prims.size > 1 && idx != effectiveRoot
            val localPos = if (isChild) {
                invRootRot.rotate(prim.positionOffset - rootPos)
            } else {
                prim.positionOffset
            }
            val localRot = if (isChild) {
                (invRootRot * prim.rotation.normalized()).normalized()
            } else {
                prim.rotation.normalized()
            }
            val effectiveParams = if (prim.params == PrimParams() && prim.preset != PrimPreset.BOX) {
                prim.params.copy(
                    pathCurve = prim.preset.pathCurve,
                    profileCurve = prim.preset.profileCurve,
                )
            } else {
                prim.params
            }
            val inspectInfo = prim.description.takeIf { it.isNotBlank() }?.let { desc ->
                ObjectPropertiesInfo(
                    objectId = UUID(0L, localId),
                    name = prim.name.take(63),
                    description = desc.take(127),
                )
            }
            LocalScenePrim(
                localId = localId,
                name = prim.name.take(63),
                x = localPos.x,
                y = localPos.y,
                z = localPos.z,
                sx = prim.scale.x,
                sy = prim.scale.y,
                sz = prim.scale.z,
                parentId = if (isChild) rootLocalId else 0L,
                linkOrder = idx,
                rotation = localRot,
                params = effectiveParams,
                textures = prim.textures,
                materialIds = prim.materialIds,
                light = prim.light,
                lightImage = prim.lightImage,
                flexible = prim.flexible,
                physicsData = prim.physicsData,
                sculpt = prim.sculpt,
                updateFlags = prim.flags.toUpdateFlags(),
                inspectInfo = inspectInfo,
            )
        }
        val bundledAssets = LinkedHashMap<UUID, PfsBundledAsset>(localTextures.size)
        for (tex in localTextures) {
            bundledAssets[tex.localTextureId] = PfsBundledAsset(
                id = tex.localTextureId,
                extension = "png",
                bytes = tex.imageBytes,
                kind = PfsAssetKind.TEXTURE,
            )
        }
        val deterministicId = UUID.nameUUIDFromBytes(
            "legacy-studio-plan:$name:${prims.size}".toByteArray(Charsets.UTF_8),
        ).toString()
        return PrimforgeProject(
            manifest = PfsManifest(
                projectId = deterministicId,
                projectName = name,
            ),
            regionName = name,
            prims = convertedPrims,
            assets = bundledAssets,
        )
    }
}

/** Index of the linkset root prim within [PrimforgeProject.prims]. */
fun PrimforgeProject.rootPrimIndex(): Int {
    if (prims.isEmpty()) return 0
    val explicitRoot = prims.indexOfFirst { it.parentId == 0L }
    return if (explicitRoot >= 0) explicitRoot else 0
}

/** Infer the closest [PrimPreset] matching [params]'s path/profile curves. */
fun inferPrimPreset(params: PrimParams): PrimPreset {
    val profile = params.profileCurve and 0x0F
    return PrimPreset.entries.firstOrNull {
        it.pathCurve == params.pathCurve && it.profileCurve == profile
    } ?: PrimPreset.BOX
}

/**
 * Unified `.pfs` loader backed by [PrimforgeProjectCodec.read] for canonical binary ZIP `.pfs`
 * archives, with a read-only legacy JSON fallback for older `.pfs` fixtures.
 *
 * Legacy JSON encoding has been retired; all `.pfs` exports use [PrimforgeProjectCodec.write].
 */
object StudioPlanCodec {
    const val CURRENT_SCHEMA_VERSION: Int = 1
    private val SCHEMA_VERSION_REGEX = Regex("""schemaVersion\s+(\d+)\s+is newer than supported version\s+(\d+)""")

    /** Maximum `.pfs` studio plan payload size accepted when importing from SAF (16 MiB). */
    const val MAX_PLAN_BYTES: Long = 16L * 1024L * 1024L

    /**
     * Decode a `.pfs` binary [InputStream] into a [PrimforgeProject] under [limits].
     *
     * Canonical `.pfs` ZIP archives (`PK\x03\x04` / `PK\x05\x06`) are decoded via
     * [PrimforgeProjectCodec.read]. Legacy UTF-8 JSON fixtures starting with `{` are decoded via
     * the read-only [parse] fallback and converted to [PrimforgeProject].
     */
    fun readProject(
        input: InputStream,
        limits: PfsReadLimits = PfsReadLimits(),
    ): PrimforgeProject {
        val pushback = PushbackInputStream(input, 4)
        val header = ByteArray(4)
        val bytesRead = readFullyUpTo(pushback, header)
        if (bytesRead <= 0) {
            throw StudioPlanParseException(StudioPlanParseFailure.EmptyFile)
        }
        pushback.unread(header, 0, bytesRead)

        val isZipHeader = bytesRead >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            (
                (header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                    (header[2] == 0x05.toByte() && header[3] == 0x06.toByte())
                )

        if (isZipHeader) {
            return try {
                PrimforgeProjectCodec.read(input = pushback, limits = limits).project
            } catch (e: StudioPlanParseException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                val versionMatch = SCHEMA_VERSION_REGEX.find(msg)
                if (versionMatch != null) {
                    val actual = versionMatch.groupValues[1].toIntOrNull() ?: 0
                    val expected = versionMatch.groupValues[2].toIntOrNull() ?: PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION
                    throw StudioPlanParseException(StudioPlanParseFailure.UnsupportedSchemaVersion(actual, expected), e)
                }
                throw StudioPlanParseException(StudioPlanParseFailure.InvalidArchive, e)
            }
        }

        // Read-only legacy JSON fallback bounded by limits.maxTotalUncompressedBytes and limits.maxPrims.
        val rawBytes = readBoundedBytes(pushback, limits.maxTotalUncompressedBytes)
        val rawText = String(rawBytes, Charsets.UTF_8)
        return parse(rawText, maxPrims = limits.maxPrims).toPrimforgeProject()
    }

    /** Read-only legacy UTF-8 JSON `.pfs` studio plan parser retained for backward compatibility. */
    fun parse(rawJson: String, maxPrims: Int = PfsReadLimits().maxPrims): StudioPlan {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            throw StudioPlanParseException(StudioPlanParseFailure.EmptyFile)
        }
        val root = try {
            Json.parseToJsonElement(trimmed).jsonObject
        } catch (e: Exception) {
            throw StudioPlanParseException(StudioPlanParseFailure.InvalidJson, e)
        }
        val version = root["version"]?.jsonPrimitive?.intOrNull ?: CURRENT_SCHEMA_VERSION
        if (version != CURRENT_SCHEMA_VERSION) {
            throw StudioPlanParseException(StudioPlanParseFailure.UnsupportedSchemaVersion(version, CURRENT_SCHEMA_VERSION))
        }
        val planName = root["name"]?.jsonPrimitive?.content?.trim().orEmpty().ifBlank { "Studio Plan" }
        val primArray = root["prims"]?.jsonArray ?: JsonArray(emptyList())
        if (primArray.size > maxPrims) {
            throw StudioPlanParseException(StudioPlanParseFailure.PrimLimitExceeded(primArray.size, maxPrims))
        }
        val prims = primArray.mapIndexed { idx, el ->
            parsePrim(el.jsonObject, idx)
        }
        val rootIndex = root["rootIndex"]?.jsonPrimitive?.intOrNull ?: 0
        if (prims.isNotEmpty() && rootIndex !in prims.indices) {
            throw StudioPlanParseException(
                StudioPlanParseFailure.RootIndexOutOfRange(
                    rootIndex = rootIndex,
                    primCount = prims.size,
                ),
            )
        }
        val localTextures = root["localTextures"]?.jsonArray?.map { el ->
            parseLocalTexture(el.jsonObject)
        }.orEmpty()
        return StudioPlan(
            name = planName,
            prims = prims,
            rootIndex = if (prims.isEmpty()) 0 else rootIndex,
            localTextures = localTextures,
        )
    }

    private fun readFullyUpTo(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n.toLong()
            if (total > maxBytes) {
                throw StudioPlanParseException(StudioPlanParseFailure.InvalidArchive)
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun parsePrim(obj: JsonObject, index: Int): StudioPlanPrim {
        val name = obj["name"]?.jsonPrimitive?.content?.take(63)?.ifBlank { "Prim ${index + 1}" }
            ?: "Prim ${index + 1}"
        val description = obj["description"]?.jsonPrimitive?.content?.take(127).orEmpty()
        val params = obj["params"]?.jsonObject?.let(::parsePrimParams) ?: PrimParams()
        val presetName = obj["preset"]?.jsonPrimitive?.content
        val preset = PrimPreset.entries.firstOrNull { it.name.equals(presetName, ignoreCase = true) }
            ?: inferPrimPreset(params)
        val positionOffset = obj["positionOffset"]?.jsonArray?.let(::parseVec3) ?: Vec3.ZERO
        val rotation = obj["rotation"]?.jsonArray?.let(::parseQuat) ?: Quat.IDENTITY
        val scale = obj["scale"]?.jsonArray?.let(::parseVec3) ?: Vec3(0.5f, 0.5f, 0.5f)
        val flags = obj["flags"]?.jsonObject?.let { f ->
            StudioPlanFlags(
                usePhysics = f["usePhysics"]?.jsonPrimitive?.booleanOrNull ?: false,
                isTemporary = f["isTemporary"]?.jsonPrimitive?.booleanOrNull ?: false,
                isPhantom = f["isPhantom"]?.jsonPrimitive?.booleanOrNull ?: false,
                castShadows = f["castShadows"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        } ?: StudioPlanFlags()
        val light = obj["light"]?.jsonObject?.let { l ->
            LightParams(
                colorR = l["colorR"]?.jsonPrimitive?.floatOrNull ?: 1f,
                colorG = l["colorG"]?.jsonPrimitive?.floatOrNull ?: 1f,
                colorB = l["colorB"]?.jsonPrimitive?.floatOrNull ?: 1f,
                intensity = l["intensity"]?.jsonPrimitive?.floatOrNull ?: 1f,
                radius = l["radius"]?.jsonPrimitive?.floatOrNull ?: 10f,
                falloff = l["falloff"]?.jsonPrimitive?.floatOrNull ?: 0.75f,
                cutoff = l["cutoff"]?.jsonPrimitive?.floatOrNull ?: 0f,
            )
        }
        val lightImage = obj["lightImage"]?.jsonObject?.let { li ->
            val texId = parseUuid(li["texture"]?.jsonPrimitive?.content) ?: Llsd.NIL_UUID
            LightImageParams(
                texture = texId,
                fov = li["fov"]?.jsonPrimitive?.floatOrNull ?: LightImageParams.DEFAULT.fov,
                focus = li["focus"]?.jsonPrimitive?.floatOrNull ?: 0f,
                ambiance = li["ambiance"]?.jsonPrimitive?.floatOrNull ?: 0f,
            )
        }
        val flexible = obj["flexible"]?.jsonObject?.let { fl ->
            FlexibleParams(
                softness = fl["softness"]?.jsonPrimitive?.intOrNull ?: 2,
                gravity = fl["gravity"]?.jsonPrimitive?.floatOrNull ?: 0.3f,
                drag = fl["drag"]?.jsonPrimitive?.floatOrNull ?: 2.0f,
                wind = fl["wind"]?.jsonPrimitive?.floatOrNull ?: 0.0f,
                tension = fl["tension"]?.jsonPrimitive?.floatOrNull ?: 1.0f,
                force = fl["force"]?.jsonArray?.let(::parseVec3) ?: Vec3.ZERO,
            )
        }
        val textures = obj["textures"]?.jsonObject?.let(::parseTextureEntry)
        return StudioPlanPrim(
            name = name,
            description = description,
            preset = preset,
            params = params,
            positionOffset = positionOffset,
            rotation = rotation,
            scale = scale,
            flags = flags,
            light = light,
            lightImage = lightImage,
            flexible = flexible,
            textures = textures,
        )
    }

    private fun parsePrimParams(obj: JsonObject): PrimParams = PrimParams(
        pathCurve = obj["pathCurve"]?.jsonPrimitive?.intOrNull ?: 0x10,
        profileCurve = obj["profileCurve"]?.jsonPrimitive?.intOrNull ?: 1,
        pathBegin = obj["pathBegin"]?.jsonPrimitive?.floatOrNull ?: 0f,
        pathEnd = obj["pathEnd"]?.jsonPrimitive?.floatOrNull ?: 1f,
        pathScaleX = obj["pathScaleX"]?.jsonPrimitive?.floatOrNull ?: 1f,
        pathScaleY = obj["pathScaleY"]?.jsonPrimitive?.floatOrNull ?: 1f,
        shearX = obj["shearX"]?.jsonPrimitive?.floatOrNull ?: 0f,
        shearY = obj["shearY"]?.jsonPrimitive?.floatOrNull ?: 0f,
        twist = obj["twist"]?.jsonPrimitive?.floatOrNull ?: 0f,
        twistBegin = obj["twistBegin"]?.jsonPrimitive?.floatOrNull ?: 0f,
        radiusOffset = obj["radiusOffset"]?.jsonPrimitive?.floatOrNull ?: 0f,
        taperX = obj["taperX"]?.jsonPrimitive?.floatOrNull ?: 0f,
        taperY = obj["taperY"]?.jsonPrimitive?.floatOrNull ?: 0f,
        revolutions = obj["revolutions"]?.jsonPrimitive?.floatOrNull ?: 1f,
        skew = obj["skew"]?.jsonPrimitive?.floatOrNull ?: 0f,
        profileBegin = obj["profileBegin"]?.jsonPrimitive?.floatOrNull ?: 0f,
        profileEnd = obj["profileEnd"]?.jsonPrimitive?.floatOrNull ?: 1f,
        profileHollow = obj["profileHollow"]?.jsonPrimitive?.floatOrNull ?: 0f,
    )

    private fun parseTextureEntry(obj: JsonObject): TextureEntry {
        val defaultFace = obj["default"]?.jsonObject?.let(::parseFaceAppearance)
            ?: FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
        val faces = LinkedHashMap<Int, FaceAppearance>()
        obj["faces"]?.jsonObject?.forEach { (key, value) ->
            val idx = key.toIntOrNull()
            if (idx != null && idx >= 0) {
                faces[idx] = parseFaceAppearance(value.jsonObject)
            }
        }
        return TextureEntry(default = defaultFace, faces = faces)
    }

    private fun parseFaceAppearance(obj: JsonObject): FaceAppearance {
        val textureId = parseUuid(obj["textureId"]?.jsonPrimitive?.content) ?: FaceAppearance.BLANK_ID
        val colorArr = obj["color"]?.jsonArray
        val color = if (colorArr != null && colorArr.size >= 4) {
            floatArrayOf(
                colorArr[0].jsonPrimitive.floatOrNull ?: 1f,
                colorArr[1].jsonPrimitive.floatOrNull ?: 1f,
                colorArr[2].jsonPrimitive.floatOrNull ?: 1f,
                colorArr[3].jsonPrimitive.floatOrNull ?: 1f,
            )
        } else {
            floatArrayOf(1f, 1f, 1f, 1f)
        }
        return FaceAppearance(
            textureId = textureId,
            color = color,
            repeatU = obj["repeatU"]?.jsonPrimitive?.floatOrNull ?: 1f,
            repeatV = obj["repeatV"]?.jsonPrimitive?.floatOrNull ?: 1f,
            glow = obj["glow"]?.jsonPrimitive?.floatOrNull ?: 0f,
            offsetU = obj["offsetU"]?.jsonPrimitive?.floatOrNull ?: 0f,
            offsetV = obj["offsetV"]?.jsonPrimitive?.floatOrNull ?: 0f,
            rotation = obj["rotation"]?.jsonPrimitive?.floatOrNull ?: 0f,
            fullbright = obj["fullbright"]?.jsonPrimitive?.booleanOrNull ?: false,
            materialId = parseUuid(obj["materialId"]?.jsonPrimitive?.content) ?: FaceAppearance.NULL_ID,
            bumpiness = obj["bumpiness"]?.jsonPrimitive?.intOrNull ?: 0,
            shininess = obj["shininess"]?.jsonPrimitive?.intOrNull ?: 0,
            texGen = obj["texGen"]?.jsonPrimitive?.intOrNull ?: FaceAppearance.TEX_GEN_DEFAULT,
            hasMedia = obj["hasMedia"]?.jsonPrimitive?.booleanOrNull ?: false,
            mediaReservedFlags = obj["mediaReservedFlags"]?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    private fun parseLocalTexture(obj: JsonObject): StudioPlanLocalTexture {
        val id = parseUuid(obj["localTextureId"]?.jsonPrimitive?.content)
            ?: throw StudioPlanParseException(StudioPlanParseFailure.InvalidLocalTextureId)
        val name = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty().ifBlank { "Studio Texture" }
        val encoded = obj["imageBytesBase64"]?.jsonPrimitive?.content.orEmpty()
        val bytes = if (encoded.isBlank()) ByteArray(0) else Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(encoded)
        return StudioPlanLocalTexture(localTextureId = id, name = name, imageBytes = bytes)
    }

    private fun parseVec3(arr: JsonArray): Vec3 {
        val x = arr.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 0f
        val y = arr.getOrNull(1)?.jsonPrimitive?.floatOrNull ?: 0f
        val z = arr.getOrNull(2)?.jsonPrimitive?.floatOrNull ?: 0f
        return Vec3(x, y, z)
    }

    private fun parseQuat(arr: JsonArray): Quat {
        val x = arr.getOrNull(0)?.jsonPrimitive?.floatOrNull ?: 0f
        val y = arr.getOrNull(1)?.jsonPrimitive?.floatOrNull ?: 0f
        val z = arr.getOrNull(2)?.jsonPrimitive?.floatOrNull ?: 0f
        val w = arr.getOrNull(3)?.jsonPrimitive?.floatOrNull ?: 1f
        return Quat(x, y, z, w).normalized()
    }

    private fun parseUuid(raw: String?): UUID? = if (raw.isNullOrBlank()) {
        null
    } else {
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
    }
}

/** Categories of `.pfs` prim properties that SL/OpenSim wire messages or the target region cannot apply. */
enum class StudioPlanCompatibilityWarningKind {
    HOVER_TEXT,
    PARTICLES,
    TEXTURE_ANIMATION,
    SCULPT_ASSET,
    STAGED_CONTENTS,
    MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY,
    MISSING_RENDER_MATERIALS_CAPABILITY,
    MISSING_OBJECT_MEDIA_CAPABILITY,
}

/** Deterministic preflight compatibility warning for one non-wire-editable `.pfs` property class. */
data class StudioPlanCompatibilityWarning(
    val kind: StudioPlanCompatibilityWarningKind,
    val affectedPrimCount: Int,
    val affectedPrimNames: List<String>,
)

/** Deterministic preflight compatibility summary computed before rezzing a [PrimforgeProject]. */
data class StudioPlanCompatibilitySummary(
    val warnings: List<StudioPlanCompatibilityWarning> = emptyList(),
) {
    val hasWarnings: Boolean get() = warnings.isNotEmpty()
}

/**
 * Compute a deterministic preflight compatibility summary identifying `.pfs` prim properties
 * that Second Life or OpenSimulator wire messages cannot apply directly without LSL scripts
 * (hover text, particle systems, texture animations), dedicated uploads (sculpts, staged task
 * inventory), or region capabilities that the target simulator does not advertise.
 */
fun evaluateProjectCompatibility(
    project: PrimforgeProject,
    hasModifyMaterialParamsCapability: Boolean = true,
    hasRenderMaterialsCapability: Boolean = true,
    hasObjectMediaCapability: Boolean = true,
): StudioPlanCompatibilitySummary {
    val hoverTextPrims = ArrayList<String>()
    val particlePrims = ArrayList<String>()
    val textureAnimPrims = ArrayList<String>()
    val sculptPrims = ArrayList<String>()
    val stagedContentsPrims = ArrayList<String>()
    val missingPbrCapPrims = ArrayList<String>()
    val missingLegacyMatCapPrims = ArrayList<String>()
    val missingMediaCapPrims = ArrayList<String>()

    for (prim in project.prims) {
        val label = prim.name.ifBlank { "Prim #${prim.localId}" }
        if (!prim.text.isNullOrBlank()) {
            val _ = hoverTextPrims.add(label)
        }
        if (prim.particles != null) {
            val _ = particlePrims.add(label)
        }
        if (prim.textureAnim != null) {
            val _ = textureAnimPrims.add(label)
        }
        if (prim.sculpt != null) {
            val _ = sculptPrims.add(label)
        }
        if (prim.taskInventory.isNotEmpty()) {
            val _ = stagedContentsPrims.add(label)
        }
        if (!hasModifyMaterialParamsCapability &&
            (prim.faceMaterialOverrides.isNotEmpty() || prim.materialIds.any { it != Llsd.NIL_UUID })
        ) {
            val _ = missingPbrCapPrims.add(label)
        }
        if (!hasRenderMaterialsCapability && prim.faceLegacyMaterials.isNotEmpty()) {
            val _ = missingLegacyMatCapPrims.add(label)
        }
        if (!hasObjectMediaCapability && prim.mediaEntries.any { it != null }) {
            val _ = missingMediaCapPrims.add(label)
        }
    }

    val warnings = ArrayList<StudioPlanCompatibilityWarning>()
    if (hoverTextPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.HOVER_TEXT,
            affectedPrimCount = hoverTextPrims.size,
            affectedPrimNames = hoverTextPrims,
        )
    }
    if (particlePrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.PARTICLES,
            affectedPrimCount = particlePrims.size,
            affectedPrimNames = particlePrims,
        )
    }
    if (textureAnimPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.TEXTURE_ANIMATION,
            affectedPrimCount = textureAnimPrims.size,
            affectedPrimNames = textureAnimPrims,
        )
    }
    if (sculptPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.SCULPT_ASSET,
            affectedPrimCount = sculptPrims.size,
            affectedPrimNames = sculptPrims,
        )
    }
    if (stagedContentsPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.STAGED_CONTENTS,
            affectedPrimCount = stagedContentsPrims.size,
            affectedPrimNames = stagedContentsPrims,
        )
    }
    if (missingPbrCapPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY,
            affectedPrimCount = missingPbrCapPrims.size,
            affectedPrimNames = missingPbrCapPrims,
        )
    }
    if (missingLegacyMatCapPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.MISSING_RENDER_MATERIALS_CAPABILITY,
            affectedPrimCount = missingLegacyMatCapPrims.size,
            affectedPrimNames = missingLegacyMatCapPrims,
        )
    }
    if (missingMediaCapPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.MISSING_OBJECT_MEDIA_CAPABILITY,
            affectedPrimCount = missingMediaCapPrims.size,
            affectedPrimNames = missingMediaCapPrims,
        )
    }
    return StudioPlanCompatibilitySummary(warnings = warnings)
}

/** Reasons why a `.pfs` studio plan cannot be rezzed in the current parcel right now. */
sealed interface StudioPlanPreflightBlocker {
    data object NotConnected : StudioPlanPreflightBlocker

    /**
     * No rez anchor could be resolved (no explicit override, no persisted manifest
     * anchor, and no live agent position). Rez fails closed instead of fabricating
     * a region-centre anchor, which is wrong on non-256m regions and silently
     * rezzes away from the user.
     */
    data object AnchorUnavailable : StudioPlanPreflightBlocker
    data object RlvaRezRestricted : StudioPlanPreflightBlocker
    data object RlvaEditRestricted : StudioPlanPreflightBlocker
    data object EmptyPlan : StudioPlanPreflightBlocker
    data object ParcelUnavailable : StudioPlanPreflightBlocker
    data object ParcelCreateDenied : StudioPlanPreflightBlocker
    data class InsufficientPrimCapacity(val required: Int, val available: Int) : StudioPlanPreflightBlocker
    data class LinksetLimitExceeded(
        val primCount: Int,
        val maxPrims: Int = LinksetRules.MAX_LINKSET_PRIMS,
    ) : StudioPlanPreflightBlocker
    data class LinksetDistanceExceeded(
        val maxDistanceMeters: Float,
        val maxAllowedMeters: Float = LinksetRules.MAX_LINK_DISTANCE_METERS,
    ) : StudioPlanPreflightBlocker
    data class InPlaceUpdateApprovalRequired(val updateCount: Int) : StudioPlanPreflightBlocker
}

/** Result of evaluating parcel permissions, prim capacity, wire compatibility, and advisory Land Impact before rezzing. */
data class StudioPlanPreflightResult(
    val parcelName: String?,
    val canCreateObjects: Boolean,
    val remainingPrims: Int?,
    val requiredPrims: Int,
    val blockers: List<StudioPlanPreflightBlocker>,
    val compatibility: StudioPlanCompatibilitySummary = StudioPlanCompatibilitySummary(),
    val advisoryLandImpact: AdvisoryLandImpactEstimate = AdvisoryLandImpactEstimate.EMPTY,
    val offlineBudgetEvaluation: ParcelBudgetEvaluation? = null,
) {
    val canRez: Boolean get() = blockers.isEmpty()

    /** True when connected remaining parcel capacity is known and advisory estimated Land Impact exceeds it. */
    val exceedsConnectedRemainingCapacity: Boolean
        get() = remainingPrims != null && advisoryLandImpact.landImpact > remainingPrims

    /** True when either connected remaining capacity or the optional offline target budget is exceeded. */
    val hasAdvisoryLandImpactWarning: Boolean
        get() = exceedsConnectedRemainingCapacity || offlineBudgetEvaluation?.isOverBudget == true
}

/**
 * Evaluate whether [project] can be rezzed or reconciled in [parcel] under standard Second Life /
 * OpenSim parcel creation permissions (`ParcelFlags.CREATE_OBJECTS`,
 * `ParcelFlags.CREATE_GROUP_OBJECTS`, direct parcel ownership, and
 * `ParcelGroupPowers.LAND_ALLOW_CREATE`) plus remaining prim capacity (`maxPrims - totalPrims`),
 * and attach parametric advisory Land Impact and optional offline target parcel budget evaluation.
 * Group-based creation permissions require the matching parcel group to be active (`activeGroupId`)
 * because `ObjectAdd` sends only the active group tag.
 *
 * When reconciling an existing build, pass [requiredNewPrims] so capacity is checked against
 * only newly-rezzed prims rather than already-live prims being updated in place.
 */
fun evaluateStudioProjectPreflight(
    connectionState: ConnectionState,
    parcel: ParcelInfo?,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    rlvaAllowsRez: Boolean,
    project: PrimforgeProject,
    requiredNewPrims: Int = project.prims.size,
    isGodlike: Boolean = false,
    targetParcelBudget: Int? = null,
    anchorAvailable: Boolean = true,
    hasModifyMaterialParamsCapability: Boolean = true,
    hasRenderMaterialsCapability: Boolean = true,
    hasObjectMediaCapability: Boolean = true,
    rlvaAllowsEdit: Boolean = true,
): StudioPlanPreflightResult {
    val blockers = ArrayList<StudioPlanPreflightBlocker>()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val compatibility = evaluateProjectCompatibility(
        project = project,
        hasModifyMaterialParamsCapability = if (isConnected) hasModifyMaterialParamsCapability else true,
        hasRenderMaterialsCapability = if (isConnected) hasRenderMaterialsCapability else true,
        hasObjectMediaCapability = if (isConnected) hasObjectMediaCapability else true,
    )
    val requiredPrims = requiredNewPrims.coerceAtLeast(0)
    val advisoryLandImpact = OfflineLandImpactEstimator.estimatePrimforgeProject(project)
    val offlineBudgetEvaluation = OfflineLandImpactEstimator.evaluateBudget(
        estimate = advisoryLandImpact,
        targetBudget = targetParcelBudget,
    )

    if (connectionState != ConnectionState.CONNECTED) {
        blockers += StudioPlanPreflightBlocker.NotConnected
    }
    if (!rlvaAllowsRez) {
        blockers += StudioPlanPreflightBlocker.RlvaRezRestricted
    }
    if (!rlvaAllowsEdit) {
        blockers += StudioPlanPreflightBlocker.RlvaEditRestricted
    }
    if (!anchorAvailable) {
        blockers += StudioPlanPreflightBlocker.AnchorUnavailable
    }
    if (project.prims.isEmpty()) {
        blockers += StudioPlanPreflightBlocker.EmptyPlan
    } else if (project.prims.size >= 2) {
        val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(project.prims.size)
        for (prim in project.prims) {
            primsByLocalId[prim.localId] = prim
        }
        val linksetsByRoot = LinksetRules.groupProjectPrimsByLinksetRoot(project.prims)
        for (members in linksetsByRoot.values) {
            if (members.size > LinksetRules.MAX_LINKSET_PRIMS) {
                blockers += StudioPlanPreflightBlocker.LinksetLimitExceeded(primCount = members.size, maxPrims = LinksetRules.MAX_LINKSET_PRIMS)
                // Count blocker is sufficient; skip O(n^2) pairwise span check on oversized imported groups.
                continue
            }
            if (members.size >= 2) {
                val spanMeters = LinksetRules.measureProjectLinksetSpanMeters(members = members, primsByLocalId = primsByLocalId)
                if (!spanMeters.isFinite() || spanMeters > LinksetRules.MAX_LINK_DISTANCE_METERS) {
                    blockers += StudioPlanPreflightBlocker.LinksetDistanceExceeded(maxDistanceMeters = spanMeters, maxAllowedMeters = LinksetRules.MAX_LINK_DISTANCE_METERS)
                }
            }
        }
    }

    if (parcel == null || parcel.localId < 0) {
        blockers += StudioPlanPreflightBlocker.ParcelUnavailable
        return StudioPlanPreflightResult(
            parcelName = null,
            canCreateObjects = false,
            remainingPrims = null,
            requiredPrims = requiredPrims,
            blockers = blockers,
            compatibility = compatibility,
            advisoryLandImpact = advisoryLandImpact,
            offlineBudgetEvaluation = offlineBudgetEvaluation,
        )
    }

    val canCreate = canCreateObjectsOnParcel(
        parcel = parcel,
        selfId = selfId,
        activeGroupId = activeGroupId,
        groups = groups,
        isGodlike = isGodlike,
    )
    if (!canCreate && requiredPrims > 0) {
        blockers += StudioPlanPreflightBlocker.ParcelCreateDenied
    }

    val remainingPrims = if (parcel.maxPrims != null && parcel.totalPrims != null) {
        (parcel.maxPrims - parcel.totalPrims).coerceAtLeast(0)
    } else {
        null
    }
    if (remainingPrims != null && requiredPrims > remainingPrims) {
        blockers += StudioPlanPreflightBlocker.InsufficientPrimCapacity(
            required = requiredPrims,
            available = remainingPrims,
        )
    }

    return StudioPlanPreflightResult(
        parcelName = parcel.name.takeIf { it.isNotBlank() },
        canCreateObjects = canCreate,
        remainingPrims = remainingPrims,
        requiredPrims = requiredPrims,
        blockers = blockers,
        compatibility = compatibility,
        advisoryLandImpact = advisoryLandImpact,
        offlineBudgetEvaluation = offlineBudgetEvaluation,
    )
}

/** Legacy [StudioPlan] overload delegating to [evaluateStudioProjectPreflight]. */
fun evaluateStudioPlanPreflight(
    connectionState: ConnectionState,
    parcel: ParcelInfo?,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    rlvaAllowsRez: Boolean,
    plan: StudioPlan,
    isGodlike: Boolean = false,
    targetParcelBudget: Int? = null,
    anchorAvailable: Boolean = true,
    rlvaAllowsEdit: Boolean = true,
): StudioPlanPreflightResult = evaluateStudioProjectPreflight(
    connectionState = connectionState,
    parcel = parcel,
    selfId = selfId,
    activeGroupId = activeGroupId,
    groups = groups,
    rlvaAllowsRez = rlvaAllowsRez,
    project = plan.toPrimforgeProject(),
    requiredNewPrims = plan.prims.size,
    isGodlike = isGodlike,
    targetParcelBudget = targetParcelBudget,
    anchorAvailable = anchorAvailable,
    rlvaAllowsEdit = rlvaAllowsEdit,
)

private fun resolveProjectLinksetRootId(
    prim: LocalScenePrim,
    primsByLocalId: Map<Long, LocalScenePrim>,
): Long = LinksetRules.resolveProjectLinksetRootId(prim, primsByLocalId)

private fun UUID?.isNonNil(): Boolean = this != null && (mostSignificantBits != 0L || leastSignificantBits != 0L)

private fun canCreateObjectsOnParcel(
    parcel: ParcelInfo,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    isGodlike: Boolean,
): Boolean {
    if (isGodlike) return true
    if (selfId.isNonNil() && !parcel.isGroupOwned && parcel.ownerId == selfId) return true
    if ((parcel.parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L) return true
    if ((parcel.parcelFlags and ParcelFlags.CREATE_GROUP_OBJECTS) != 0L) {
        val parcelGroup = parcel.groupId?.takeIf { it.isNonNil() }
            ?: parcel.ownerId?.takeIf { parcel.isGroupOwned && it.isNonNil() }
        if (parcelGroup != null && parcelGroup == activeGroupId) {
            return true
        }
    }
    if (parcel.isGroupOwned) {
        val ownerGroup = parcel.ownerId
        if (ownerGroup.isNonNil() && ownerGroup == activeGroupId) {
            val owningGroup = groups.firstOrNull { it.id == ownerGroup }
            if (owningGroup != null && (owningGroup.powers and ParcelGroupPowers.LAND_ALLOW_CREATE) != 0L) {
                return true
            }
        }
    }
    return false
}

/** Fee quote summary for bundled/local textures and glTF PBR materials referenced by a project. */
data class StudioPlanTextureQuoteSummary(
    val quotesByLocalId: Map<UUID, AssetUploadQuote>,
    val totalUploadPrice: Int,
    val missingPayloadIds: List<UUID>,
    val materialQuotesByLocalId: Map<UUID, AssetUploadQuote> = emptyMap(),
    val missingMaterialPayloadIds: List<UUID> = emptyList(),
)

/** Per-prim reconciliation classification computed before executing a sync run. */
enum class StudioBuildReconcileActionKind {
    REZ_NEW,
    UPDATE_IN_PLACE,
    SKIP_UNCHANGED,
    CONFLICT_REMOTE_DRIFT,
}

/** Single prim's deterministic reconciliation action. */
data class StudioBuildReconcileItem(
    val prim: LocalScenePrim,
    val kind: StudioBuildReconcileActionKind,
    val existingFullId: UUID? = null,
    val existingLocalId: Long? = null,
    val targetPosition: Vec3,
    val targetRotation: Quat = prim.rotation.normalized(),
    val projectPropertyHash: String,
    val livePropertyHash: String? = null,
)

/** Persisted manifest prim that was removed from the `.pfs` project since the last sync. */
data class StudioBuildRemovedPrimItem(
    val localPrimId: Long,
    val manifestRecord: StudioBuildSyncPrimRecord,
    val existingFullId: UUID? = null,
    val existingLocalId: Long? = null,
    val liveParentId: Long = 0L,
    val isLiveInScene: Boolean = false,
)

/** Deterministic reconciliation diff between a `.pfs` [PrimforgeProject], manifest, and live [SceneStore]. */
data class StudioBuildReconcilePlan(
    val projectId: String,
    val regionId: String,
    val anchorPosition: Vec3,
    val items: List<StudioBuildReconcileItem>,
    val removedItems: List<StudioBuildRemovedPrimItem> = emptyList(),
) {
    val newCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.REZ_NEW }
    val updateCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE }
    val unchangedCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED }
    val conflictCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT }
    val removedCount: Int get() = removedItems.size
    val liveRemovedCount: Int get() = removedItems.count { it.isLiveInScene }
    val hasConflicts: Boolean get() = conflictCount > 0
    val hasRemovals: Boolean get() = removedItems.isNotEmpty()
    val primsToRezCount: Int get() = newCount
    val conflictedItems: List<StudioBuildReconcileItem>
        get() = items.filter { it.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT }
}

/** Live progress snapshot displayed in the foreground Rez Studio Plan modal. */
data class StudioPlanRezProgress(
    val phase: StudioPlanRezPhase,
    val currentStep: Int,
    val totalSteps: Int,
    val rezzedPrimsCount: Int,
    val totalPrimsCount: Int,
    val uploadedTexturesCount: Int = 0,
    val totalTexturesCount: Int = 0,
    val activeLabel: String = "",
    val updatedPrimsCount: Int = 0,
    val uploadedMaterialsCount: Int = 0,
    val totalMaterialsCount: Int = 0,
)

/** Typed reasons why streaming a `.pfs` project was interrupted by a disconnect. */
sealed interface StudioPlanRezInterruptionReason {
    data class DisconnectedBeforeTextureUpload(val textureIndex: Int, val totalTextures: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedBeforeMaterialUpload(val materialIndex: Int, val totalMaterials: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedAfterRezzingPrims(val rezzedCount: Int, val totalPrims: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedAwaitingObjectUpdate(val primName: String) : StudioPlanRezInterruptionReason
    data class DisconnectedAfterRezzingPrim(val primName: String) : StudioPlanRezInterruptionReason
    data class DisconnectedBeforeLinking(val rezzedCount: Int) : StudioPlanRezInterruptionReason
    data object ConnectionLost : StudioPlanRezInterruptionReason
}

/** Typed reasons why streaming a `.pfs` project failed while connected. */
sealed interface StudioPlanRezFailureReason {
    /**
     * Bundled-asset upload was requested but referenced texture/material payloads could not be
     * resolved. Rez fails closed before any upload fee or prim, rather than silently dropping
     * the missing assets and rezzing sanitized faces. Turning upload off remains the explicit
     * opt-out that rezzes with sanitized (NIL/original) faces.
     */
    data class MissingBundledAssetPayload(
        val missingTextureIds: List<UUID>,
        val missingMaterialIds: List<UUID>,
    ) : StudioPlanRezFailureReason

    data class RezBlockedBySession(val primName: String) : StudioPlanRezFailureReason
    data class ObjectUpdateTimedOut(val primName: String) : StudioPlanRezFailureReason
    data object UnexpectedError : StudioPlanRezFailureReason
}

/** Terminal outcome of running [StudioPlanRezCoordinator.rezOrReconcileProject] or [StudioPlanRezCoordinator.rezPlan]. */
sealed interface StudioPlanRezOutcome {
    data class Completed(
        val rezzedCount: Int,
        val linked: Boolean,
        val uploadedTexturesCount: Int,
        val localIds: List<Long>,
        val updatedCount: Int = 0,
        val skippedCount: Int = 0,
        val uploadedMaterialsCount: Int = 0,
        val deletedCount: Int = 0,
        val untrackedCount: Int = 0,
        val unconfirmedDelinkCount: Int = 0,
        val unconfirmedLinksetCount: Int = 0,
        val skippedLinksetCount: Int = 0,
    ) : StudioPlanRezOutcome {
        val hasLinksetWarnings: Boolean
            get() = unconfirmedDelinkCount > 0 || unconfirmedLinksetCount > 0 || skippedLinksetCount > 0
    }

    data class ConflictDetected(
        val conflicts: List<StudioBuildReconcileItem>,
        val pendingNewCount: Int,
        val pendingUpdateCount: Int,
        val unchangedCount: Int,
    ) : StudioPlanRezOutcome

    data class Cancelled(
        val rezzedCount: Int,
        val localIds: List<Long>,
    ) : StudioPlanRezOutcome

    data class Interrupted(
        val rezzedCount: Int,
        val localIds: List<Long>,
        val interruptionReason: StudioPlanRezInterruptionReason,
        val cause: Throwable? = null,
    ) : StudioPlanRezOutcome

    data class Blocked(
        val preflight: StudioPlanPreflightResult,
    ) : StudioPlanRezOutcome

    data class Failed(
        val rezzedCount: Int,
        val localIds: List<Long>,
        val failureReason: StudioPlanRezFailureReason,
        val cause: Throwable? = null,
    ) : StudioPlanRezOutcome
}

/**
 * Minimal session contract required by [StudioPlanRezCoordinator], backed directly by
 * [ViewerSession]'s existing public live-build, PBR material, and upload APIs via
 * [ViewerSessionStudioPlanAdapter].
 */
interface StudioPlanRezSession : PrimRezSession {
    val parcel: StateFlow<ParcelInfo?>
    val region: StateFlow<RegionInfo?>
    val regionSizeX: Float
        get() = region.value?.regionSizeX ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    val regionSizeY: Float
        get() = region.value?.regionSizeY ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    val agentPosition: StateFlow<Vec3?>
    val activeGroupId: StateFlow<UUID?>
    val groups: StateFlow<List<GroupInfo>>
    val rlvaAllowsRez: Boolean
    val rlvaAllowsEdit: Boolean
        get() = true
    val localTextures: LocalTextureRegistry
    val capabilities: StateFlow<Map<String, String>>
        get() = DEFAULT_STUDIO_CAPABILITIES
    val hasModifyMaterialParamsCapability: Boolean
        get() = !capabilities.value[CAP_MODIFY_MATERIAL_PARAMS].isNullOrBlank()
    val hasRenderMaterialsCapability: Boolean
        get() = !capabilities.value[CAP_RENDER_MATERIALS].isNullOrBlank()
    val hasObjectMediaCapability: Boolean
        get() = !capabilities.value[CAP_OBJECT_MEDIA].isNullOrBlank()

    suspend fun requestTextureUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
    ): AssetUploadQuote

    suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult

    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
    ): AssetUploadQuote

    suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult

    fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean
    fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = true
    suspend fun flushMaterialUpdates(): Boolean
    suspend fun commitFacesMaterialEdit(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean = true
    suspend fun commitLegacyFaceMaterials(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    ): Boolean = true
    suspend fun commitLegacyFaceMaterialsBatch(
        entries: List<LegacyMaterialPutEntry>,
        legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    ): Boolean {
        val grouped = LinkedHashMap<Pair<Long, LegacyMaterial?>, MutableList<Int>>()
        for (entry in entries) {
            grouped.getOrPut(entry.localId to entry.material) { ArrayList() } += entry.face
        }
        var allOk = true
        for ((key, faces) in grouped) {
            if (!commitLegacyFaceMaterials(key.first, faces, key.second, legacyMaterialFetcher)) {
                allOk = false
            }
        }
        return allOk
    }
    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = Result.success(emptyList())
    suspend fun updateObjectMedia(
        localId: Long,
        faceEntries: Map<Int, MediaEntry?>,
    ): Result<List<MediaEntry?>> {
        var lastResult: Result<List<MediaEntry?>> = Result.success(emptyList())
        val facesToClear = ArrayList<Int>()
        for ((faceIdx, entry) in faceEntries.entries.sortedBy { it.key }) {
            if (entry != null) {
                lastResult = updateObjectMedia(localId, listOf(faceIdx), entry)
                if (lastResult.isFailure) return lastResult
            } else {
                facesToClear += faceIdx
            }
        }
        if (facesToClear.isNotEmpty()) {
            lastResult = updateObjectMedia(localId, facesToClear, null)
        }
        return lastResult
    }

    fun updateObjectShape(localId: Long, params: PrimParams)
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null)
    fun renameObject(localId: Long, name: String, description: String)
    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    )
    fun updateObjectLight(localId: Long, params: LightParams?)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?)
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry)
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData)
    fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?)
    fun updateObjectAnimesh(localId: Long, enabled: Boolean)
    fun updateObjectClickAction(localId: Long, clickAction: Int)
    fun updateObjectMaterial(localId: Long, material: Int) {}
    fun linkObjects(localIds: List<Long>)
    fun delinkObjects(localIds: List<Long>)
    fun deleteObject(localId: Long)

    companion object {
        const val CAP_MODIFY_MATERIAL_PARAMS: String = "ModifyMaterialParams"
        const val CAP_RENDER_MATERIALS: String = "RenderMaterials"
        const val CAP_OBJECT_MEDIA: String = "ObjectMedia"

        private val DEFAULT_STUDIO_CAPABILITIES: StateFlow<Map<String, String>> = MutableStateFlow(
            mapOf(
                CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
                CAP_RENDER_MATERIALS to "https://cap.invalid/RenderMaterials",
                CAP_OBJECT_MEDIA to "https://cap.invalid/ObjectMedia",
            ),
        ).asStateFlow()
    }
}

/** Direct adapter from a live [ViewerSession] to [StudioPlanRezSession]. */
class ViewerSessionStudioPlanAdapter(
    private val session: ViewerSession,
) : StudioPlanRezSession {
    override val state: StateFlow<ConnectionState> get() = session.state
    override val parcel: StateFlow<ParcelInfo?> get() = session.parcel
    override val region: StateFlow<RegionInfo?> get() = session.region
    override val regionSizeX: Float
        get() = session.region.value?.regionSizeX ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    override val regionSizeY: Float
        get() = session.region.value?.regionSizeY ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    override val agentPosition: StateFlow<Vec3?> get() = session.agentPosition
    override val selfId: UUID? get() = session.selfId
    override val activeGroupId: StateFlow<UUID?> get() = session.activeGroupId
    override val groups: StateFlow<List<GroupInfo>> get() = session.groups
    override val rlvaAllowsRez: Boolean get() = session.rlva.canRez()
    override val rlvaAllowsEdit: Boolean get() = session.rlva.canEdit()
    override val localTextures: LocalTextureRegistry get() = session.localTextures
    override val capabilities: StateFlow<Map<String, String>> get() = session.capabilities
    override val scene: SceneStore get() = session.scene
    override val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>> get() = session.objectProperties

    override suspend fun requestTextureUploadQuote(
        name: String,
        description: String,
    ): AssetUploadQuote = session.requestTextureUploadQuote(name = name, description = description)

    override suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadTexture(
        name = name,
        imageBytes = imageBytes,
        description = description,
        quote = quote,
    )

    override suspend fun requestMaterialUploadQuote(
        name: String,
        description: String,
    ): AssetUploadQuote = session.requestMaterialUploadQuote(name = name, description = description)

    override suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadMaterialAsset(
        name = name,
        gltfMaterialBytes = gltfMaterialBytes,
        description = description,
        quote = quote,
    )

    override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = session.queueFaceMaterialApply(objectId, side, assetId)

    override fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean = session.queueFaceMaterialModify(objectId, side, material)

    override suspend fun flushMaterialUpdates(): Boolean = session.flushMaterialUpdates()

    override suspend fun commitFacesMaterialEdit(
        objectId: UUID,
        sides: Collection<Int>,
        material: GltfMaterial,
    ): Boolean = session.commitFacesMaterialEdit(objectId, sides, material)

    override suspend fun commitLegacyFaceMaterials(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        legacyMaterialFetcher: LegacyMaterialFetcher?,
    ): Boolean = session.commitLegacyFaceMaterials(localId, faceIndices, material, legacyMaterialFetcher)

    override suspend fun commitLegacyFaceMaterialsBatch(
        entries: List<LegacyMaterialPutEntry>,
        legacyMaterialFetcher: LegacyMaterialFetcher?,
    ): Boolean = session.commitLegacyFaceMaterialsBatch(entries, legacyMaterialFetcher)

    override suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = session.updateObjectMedia(localId, faceIndices, entry)

    override suspend fun updateObjectMedia(
        localId: Long,
        faceEntries: Map<Int, MediaEntry?>,
    ): Result<List<MediaEntry?>> = session.updateObjectMedia(localId, faceEntries)

    override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = session.rezPrim(preset, addFlags)

    override fun inspectObject(localId: Long) = session.inspectObject(localId)

    override fun deselectObject(localId: Long) = session.deselectObject(localId)

    override fun updateObjectShape(localId: Long, params: PrimParams) = session.updateObjectShape(localId, params)

    override fun editObjectTransform(
        localId: Long,
        position: Vec3?,
        rotationXyz: Vec3?,
        scale: Vec3?,
    ) = session.editObjectTransform(localId, position, rotationXyz, scale)

    override fun renameObject(localId: Long, name: String, description: String) = session.renameObject(localId, name, description)

    override fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) = session.updateObjectFlags(localId, usePhysics, isTemporary, isPhantom, castShadows)

    override fun updateObjectLight(localId: Long, params: LightParams?) = session.updateObjectLight(localId, params)

    override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = session.updateObjectLightImage(localId, params)

    override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = session.updateObjectFlexible(localId, params)

    override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = session.updateObjectTextureEntry(localId, textureEntry)

    override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = session.updateObjectPhysics(localId, physics)

    override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) = session.updateObjectReflectionProbe(localId, params)

    override fun updateObjectAnimesh(localId: Long, enabled: Boolean) = session.updateObjectAnimesh(localId, enabled)

    override fun updateObjectClickAction(localId: Long, clickAction: Int) = session.updateObjectClickAction(localId, clickAction)

    override fun updateObjectMaterial(localId: Long, material: Int) = session.updateObjectMaterial(localId, material)

    override fun linkObjects(localIds: List<Long>) = session.linkObjects(localIds)

    override fun delinkObjects(localIds: List<Long>) = session.delinkObjects(localIds)

    override fun deleteObject(localId: Long) {
        val _ = session.deleteObject(localId)
    }
}

/**
 * Connected streaming and reconciliation coordinator for `.pfs` [PrimforgeProject] packages.
 *
 * Streams prims sequentially through [StudioPlanRezSession], uploads and promotes bundled/local
 * textures and glTF PBR materials, applies full wire-supported properties (shape, transform,
 * flags, lighting, flexible, legacy textures, PBR materials, physics, reflection probes, animesh,
 * click action), persists per-prim sync manifests for idempotent resume and in-place reconciliation,
 * detects remote live drift before overwriting live edits, and links multi-prim builds root-first.
 */
class StudioPlanRezCoordinator(
    private val session: StudioPlanRezSession,
    private val rezObjectTimeoutMs: Long = DEFAULT_REZ_OBJECT_TIMEOUT_MS,
    private val manifestStore: StudioBuildSyncManifestStore? = null,
    private val accountScope: String = "",
    private val manifestIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
) {
    private val primCorrelator = RezzedPrimCorrelator(
        session = session,
        rezObjectTimeoutMs = rezObjectTimeoutMs,
    )

    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
    }

    private sealed interface AssetQuoteRequest {
        data class Texture(val localId: UUID, val name: String) : AssetQuoteRequest
        data class Material(val localId: UUID) : AssetQuoteRequest
    }

    private sealed interface AssetQuoteOutcome {
        data class Texture(val localId: UUID, val quote: AssetUploadQuote) : AssetQuoteOutcome
        data class Material(val localId: UUID, val quote: AssetUploadQuote) : AssetQuoteOutcome
    }

    private class PhaseDisconnectedException(
        val interruptionReason: StudioPlanRezInterruptionReason,
    ) : RuntimeException()

    /** Inspect whether a local sync manifest exists for [project] on the current region without binding. */
    fun findMatchingManifest(project: PrimforgeProject): StudioBuildSyncManifest? {
        val store = manifestStore ?: return null
        if (accountScope.isBlank()) return null
        return store.load(accountScope, project.manifest.projectId, canonicalRegionIdentity(session.region.value))
    }

    /** Load the existing persisted sync manifest for [project] only when [provenance] is verified. */
    fun loadManifest(
        project: PrimforgeProject,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
    ): StudioBuildSyncManifest? = findMatchingManifest(project)?.takeIf { it.matchesProvenance(provenance) }

    /**
     * Resolve the rez anchor: explicit [anchorOverride] first, then the persisted
     * manifest anchor, then the live agent position. Returns null when none is
     * known; callers must fail closed rather than fabricate a region centre.
     */
    private fun resolveAnchor(
        anchorOverride: Vec3?,
        manifest: StudioBuildSyncManifest?,
    ): Vec3? = anchorOverride ?: manifest?.anchorVec3OrNull() ?: session.agentPosition.value

    /** Evaluate current parcel eligibility, remaining prim capacity, and wire compatibility for [project]. */
    fun evaluatePreflight(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        anchorOverride: Vec3? = null,
    ): StudioPlanPreflightResult {
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        val requiredNewPrims = if (verifiedManifest != null) {
            planReconciliation(project, verifiedManifest, provenance = provenance, anchorOverride = anchorOverride)?.primsToRezCount
                ?: project.prims.size
        } else {
            project.prims.size
        }
        return evaluateStudioProjectPreflight(
            connectionState = session.state.value,
            parcel = session.parcel.value,
            selfId = session.selfId,
            activeGroupId = session.activeGroupId.value,
            groups = session.groups.value,
            rlvaAllowsRez = session.rlvaAllowsRez,
            rlvaAllowsEdit = session.rlvaAllowsEdit,
            project = project,
            requiredNewPrims = requiredNewPrims,
            anchorAvailable = resolveAnchor(anchorOverride, verifiedManifest) != null,
            hasModifyMaterialParamsCapability = session.hasModifyMaterialParamsCapability,
            hasRenderMaterialsCapability = session.hasRenderMaterialsCapability,
            hasObjectMediaCapability = session.hasObjectMediaCapability,
        )
    }

    /** Legacy [StudioPlan] preflight delegate. */
    fun evaluatePreflight(plan: StudioPlan): StudioPlanPreflightResult = evaluatePreflight(plan.toPrimforgeProject(), manifest = null)

    /**
     * Compute a deterministic reconciliation plan comparing [project] against [manifest] and
     * live [SceneStore] state. Returns null when no anchor can be resolved (see
     * [resolveAnchor]); there is no fabricated region-centre fallback.
     */
    fun planReconciliation(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        anchorOverride: Vec3? = null,
        promotedTextures: Map<UUID, UUID>? = null,
        promotedMaterials: Map<UUID, UUID>? = null,
        relativeToRoot: Boolean = true,
    ): StudioBuildReconcilePlan? {
        val regionId = canonicalRegionIdentity(session.region.value)
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        val effectivePromotedTextures = promotedTextures ?: verifiedManifest?.promotedTextureUuids().orEmpty()
        val effectivePromotedMaterials = promotedMaterials ?: verifiedManifest?.promotedMaterialUuids().orEmpty()
        val anchor = resolveAnchor(anchorOverride, verifiedManifest) ?: return null

        val primsByLocalId = HashMap<Long, LocalScenePrim>(project.prims.size)
        for (prim in project.prims) {
            primsByLocalId[prim.localId] = prim
        }
        val rootIdx = project.rootPrimIndex()
        val rootOrigin = if (relativeToRoot && project.prims.isNotEmpty()) {
            resolveLocalScenePrimWorldTransform(project.prims[rootIdx], primsByLocalId).position
        } else {
            Vec3.ZERO
        }

        val items = ArrayList<StudioBuildReconcileItem>(project.prims.size)
        for (prim in project.prims) {
            val worldTransform = resolveLocalScenePrimWorldTransform(prim, primsByLocalId)
            val targetPos = computeTargetPosition(anchor, rootOrigin, worldTransform.position)
            val targetRot = worldTransform.rotation
            val projectHash = computeProjectPrimHash(
                prim = prim,
                targetPosition = targetPos,
                targetRotation = targetRot,
                promotedTextures = effectivePromotedTextures,
                promotedMaterials = effectivePromotedMaterials,
            )
            val record = verifiedManifest?.prims?.get(prim.localId)
            val fullUuid = record?.gridFullUuidOrNull()
            val liveObj = fullUuid?.let { session.scene.findByFullId(it) }
                ?: record?.lastGridLocalId?.let { session.scene.get(it) }?.takeIf {
                    fullUuid == null || it.fullId == fullUuid
                }

            if (record == null || liveObj == null) {
                items += StudioBuildReconcileItem(
                    prim = prim,
                    kind = StudioBuildReconcileActionKind.REZ_NEW,
                    targetPosition = targetPos,
                    targetRotation = targetRot,
                    projectPropertyHash = projectHash,
                )
            } else {
                val liveProps = liveObj.fullId?.let { session.objectProperties.value[it] }
                val currentLiveHash = computeLiveObjectHash(liveObj, session.scene, liveProps)
                val matchesLiveV3 = currentLiveHash == record.lastLivePropertyHash
                val matchesLiveV2 = !matchesLiveV3 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV2(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV1 = !matchesLiveV3 && !matchesLiveV2 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV1(liveObj, session.scene) == record.lastLivePropertyHash
                val remoteChanged = record.lastLivePropertyHash != null && !matchesLiveV3 && !matchesLiveV2 && !matchesLiveV1
                val localChanged = projectHash != record.lastSyncedPropertyHash
                val kind = when {
                    remoteChanged -> StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT
                    localChanged -> StudioBuildReconcileActionKind.UPDATE_IN_PLACE
                    else -> StudioBuildReconcileActionKind.SKIP_UNCHANGED
                }
                items += StudioBuildReconcileItem(
                    prim = prim,
                    kind = kind,
                    existingFullId = liveObj.fullId ?: fullUuid,
                    existingLocalId = liveObj.localId,
                    targetPosition = targetPos,
                    targetRotation = targetRot,
                    projectPropertyHash = projectHash,
                    livePropertyHash = currentLiveHash,
                )
            }
        }
        val projectLocalIds = HashSet<Long>(project.prims.size)
        for (prim in project.prims) {
            val _ = projectLocalIds.add(prim.localId)
        }
        val removedItems = ArrayList<StudioBuildRemovedPrimItem>()
        if (verifiedManifest != null) {
            for ((localPrimId, record) in verifiedManifest.prims) {
                if (localPrimId in projectLocalIds) continue
                val fullUuid = record.gridFullUuidOrNull()
                val liveObj = fullUuid?.let { session.scene.findByFullId(it) }
                    ?: record.lastGridLocalId?.let { session.scene.get(it) }?.takeIf {
                        fullUuid == null || it.fullId == fullUuid
                    }
                removedItems += StudioBuildRemovedPrimItem(
                    localPrimId = localPrimId,
                    manifestRecord = record,
                    existingFullId = liveObj?.fullId ?: fullUuid,
                    existingLocalId = liveObj?.localId,
                    liveParentId = liveObj?.parentId ?: 0L,
                    isLiveInScene = liveObj != null,
                )
            }
        }
        return StudioBuildReconcilePlan(
            projectId = project.manifest.projectId,
            regionId = regionId,
            anchorPosition = anchor,
            items = items,
            removedItems = removedItems,
        )
    }

    /**
     * Request server upload fee quotes for all un-promoted bundled/local textures and glTF PBR
     * materials referenced by [project]. No asset bytes are uploaded and no L$ is charged.
     */
    suspend fun quoteAssetUploads(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
    ): StudioPlanTextureQuoteSummary {
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        val alreadyPromotedTextures = verifiedManifest?.promotedTextureUuids().orEmpty()
        val alreadyPromotedMaterials = verifiedManifest?.promotedMaterialUuids().orEmpty()

        val uploadPlan = project.planAssetUploads(
            includePbrMaterials = session.hasModifyMaterialParamsCapability,
            includeLegacyMaterials = session.hasRenderMaterialsCapability,
        )
        val referencedTextures = uploadPlan.textureIds.filterNot { it in alreadyPromotedTextures }
        val referencedMaterials = uploadPlan.materialIds.filterNot { it in alreadyPromotedMaterials }

        val missingTextures = ArrayList<UUID>()
        val quoteRequests = ArrayList<AssetQuoteRequest>(referencedTextures.size + referencedMaterials.size)

        for (texId in referencedTextures) {
            currentCoroutineContext().ensureActive()
            val payload = resolveTexturePayload(texId, project)
            if (payload == null) {
                missingTextures += texId
            } else {
                quoteRequests += AssetQuoteRequest.Texture(texId, payload.name)
            }
        }

        val missingMaterials = ArrayList<UUID>()
        for (matId in referencedMaterials) {
            currentCoroutineContext().ensureActive()
            val hasPayload = matId in project.pbrMaterials ||
                project.assets[matId]?.bytes?.isNotEmpty() == true
            if (!hasPayload) {
                missingMaterials += matId
            } else {
                quoteRequests += AssetQuoteRequest.Material(matId)
            }
        }

        val uploadDescription = "Uploaded from ${project.manifest.projectName}"
        val quoteOutcomes = mapBoundedParallel(
            items = quoteRequests,
            maxConcurrency = assetBatchConcurrency,
        ) { _, request ->
            currentCoroutineContext().ensureActive()
            when (request) {
                is AssetQuoteRequest.Texture -> AssetQuoteOutcome.Texture(
                    localId = request.localId,
                    quote = session.requestTextureUploadQuote(
                        name = request.name,
                        description = uploadDescription,
                    ),
                )

                is AssetQuoteRequest.Material -> AssetQuoteOutcome.Material(
                    localId = request.localId,
                    quote = session.requestMaterialUploadQuote(
                        name = "Material ${request.localId.toString().take(8)}",
                        description = uploadDescription,
                    ),
                )
            }
        }

        val textureQuotes = LinkedHashMap<UUID, AssetUploadQuote>()
        val materialQuotes = LinkedHashMap<UUID, AssetUploadQuote>()
        var totalPrice = 0
        for (outcome in quoteOutcomes) {
            when (outcome) {
                is AssetQuoteOutcome.Texture -> {
                    textureQuotes[outcome.localId] = outcome.quote
                    totalPrice += outcome.quote.uploadPrice
                }

                is AssetQuoteOutcome.Material -> {
                    materialQuotes[outcome.localId] = outcome.quote
                    totalPrice += outcome.quote.uploadPrice
                }
            }
        }

        return StudioPlanTextureQuoteSummary(
            quotesByLocalId = textureQuotes,
            totalUploadPrice = totalPrice,
            missingPayloadIds = missingTextures,
            materialQuotesByLocalId = materialQuotes,
            missingMaterialPayloadIds = missingMaterials,
        )
    }

    /** Legacy [StudioPlan] texture quoting delegate. */
    suspend fun quoteLocalTextureUploads(plan: StudioPlan): StudioPlanTextureQuoteSummary = quoteAssetUploads(plan.toPrimforgeProject(), manifest = null)

    /**
     * Stream or reconcile [project] against the currently connected parcel.
     *
     * - Enforces parcel preflight, RLVa rez restrictions, and remaining prim capacity.
     * - Detects remote live drift via the persisted [StudioBuildSyncManifest] before overwriting.
     * - Uploads and promotes un-promoted textures and glTF PBR materials without ever transmitting
     *   synthetic local UUIDs over the wire.
     * - Persists each confirmed prim UUID and property hash to [manifestStore] immediately so
     *   interrupted runs resume without creating duplicate prims.
     */
    suspend fun rezOrReconcileProject(
        project: PrimforgeProject,
        uploadBundledAssets: Boolean = true,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        prequotedMaterialUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        anchorOverride: Vec3? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        deletionPolicy: StudioBuildDeletionPolicy = StudioBuildDeletionPolicy.UNTRACK_ONLY,
        relativeToRoot: Boolean = true,
        manifestProvenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        approveInPlaceUpdates: Boolean = false,
        onProgress: (StudioPlanRezProgress) -> Unit = {},
    ): StudioPlanRezOutcome {
        val regionInfo = session.region.value
        val regionId = canonicalRegionIdentity(regionInfo)
        val existingManifestOnDisk = findMatchingManifest(project)
        val initialManifest = existingManifestOnDisk?.takeIf { it.matchesProvenance(manifestProvenance) }
        val persistProjectId = if (initialManifest == null && existingManifestOnDisk != null) {
            UUID.randomUUID().toString()
        } else {
            project.manifest.projectId
        }
        val activeProvenanceToken = initialManifest?.provenanceToken?.takeIf { it.isNotBlank() }
            ?: StudioBuildSyncManifest.generateProvenanceToken()
        val initialPromotedTextures = LinkedHashMap<UUID, UUID>(initialManifest?.promotedTextureUuids().orEmpty())
        val initialPromotedMaterials = LinkedHashMap<UUID, UUID>(initialManifest?.promotedMaterialUuids().orEmpty())

        val initialPlan = planReconciliation(
            project = project,
            manifest = initialManifest,
            provenance = manifestProvenance,
            anchorOverride = anchorOverride,
            promotedTextures = initialPromotedTextures,
            promotedMaterials = initialPromotedMaterials,
            relativeToRoot = relativeToRoot,
        ) ?: return StudioPlanRezOutcome.Blocked(
            evaluateStudioProjectPreflight(
                connectionState = session.state.value,
                parcel = session.parcel.value,
                selfId = session.selfId,
                activeGroupId = session.activeGroupId.value,
                groups = session.groups.value,
                rlvaAllowsRez = session.rlvaAllowsRez,
                rlvaAllowsEdit = session.rlvaAllowsEdit,
                project = project,
                requiredNewPrims = project.prims.size,
                anchorAvailable = false,
                hasModifyMaterialParamsCapability = session.hasModifyMaterialParamsCapability,
                hasRenderMaterialsCapability = session.hasRenderMaterialsCapability,
                hasObjectMediaCapability = session.hasObjectMediaCapability,
            ),
        )

        val preflight = evaluateStudioProjectPreflight(
            connectionState = session.state.value,
            parcel = session.parcel.value,
            selfId = session.selfId,
            activeGroupId = session.activeGroupId.value,
            groups = session.groups.value,
            rlvaAllowsRez = session.rlvaAllowsRez,
            rlvaAllowsEdit = session.rlvaAllowsEdit,
            project = project,
            requiredNewPrims = initialPlan.primsToRezCount,
            hasModifyMaterialParamsCapability = session.hasModifyMaterialParamsCapability,
            hasRenderMaterialsCapability = session.hasRenderMaterialsCapability,
            hasObjectMediaCapability = session.hasObjectMediaCapability,
        )
        if (!preflight.canRez) {
            return StudioPlanRezOutcome.Blocked(preflight)
        }
        if (initialPlan.updateCount > 0 && !approveInPlaceUpdates) {
            return StudioPlanRezOutcome.Blocked(
                preflight.copy(blockers = preflight.blockers + StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(initialPlan.updateCount)),
            )
        }

        if (initialPlan.hasConflicts && conflictResolution == StudioBuildConflictResolution.PAUSE_ON_CONFLICT) {
            return StudioPlanRezOutcome.ConflictDetected(
                conflicts = initialPlan.conflictedItems,
                pendingNewCount = initialPlan.newCount,
                pendingUpdateCount = initialPlan.updateCount,
                unchangedCount = initialPlan.unchangedCount,
            )
        }

        val bundledTextureIds: Set<UUID> = buildSet {
            for ((assetId, asset) in project.assets) {
                if (asset.kind == PfsAssetKind.TEXTURE) {
                    val _ = add(assetId)
                }
            }
        }
        val bundledMaterialIds: Set<UUID> = buildSet {
            val _ = addAll(project.pbrMaterials.keys)
            for ((assetId, asset) in project.assets) {
                if (asset.kind == PfsAssetKind.GLTF_MATERIAL) {
                    val _ = add(assetId)
                }
            }
        }

        val uploadPlan = project.planAssetUploads(
            includePbrMaterials = session.hasModifyMaterialParamsCapability,
            includeLegacyMaterials = session.hasRenderMaterialsCapability,
        )
        val texturePayloadsById = if (uploadBundledAssets) {
            uploadPlan.textureIds
                .filterNot { it in initialPromotedTextures }
                .associateWith { id -> resolveTexturePayload(id, project) }
        } else {
            emptyMap()
        }
        val missingTextureIds = texturePayloadsById.filterValues { it == null }.keys.toList()
        val textureUploadQueue = texturePayloadsById.values.filterNotNull()

        val referencedMaterialIds = if (uploadBundledAssets) {
            uploadPlan.materialIds
                .filterNot { it in initialPromotedMaterials }
        } else {
            emptyList()
        }
        val missingMaterialIds = referencedMaterialIds.filterNot {
            it in project.pbrMaterials || project.assets[it]?.bytes?.isNotEmpty() == true
        }
        val materialUploadQueue = referencedMaterialIds - missingMaterialIds.toSet()

        // Fail closed before Phase 1: a missing payload must not become a silently
        // sanitized face/material on a completed rez, and no upload fee is spent first.
        if (missingTextureIds.isNotEmpty() || missingMaterialIds.isNotEmpty()) {
            return StudioPlanRezOutcome.Failed(
                rezzedCount = 0,
                localIds = emptyList(),
                failureReason = StudioPlanRezFailureReason.MissingBundledAssetPayload(
                    missingTextureIds = missingTextureIds,
                    missingMaterialIds = missingMaterialIds,
                ),
            )
        }

        val primActionsCount = initialPlan.items.count { item ->
            item.kind == StudioBuildReconcileActionKind.REZ_NEW ||
                item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                (
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT &&
                        conflictResolution == StudioBuildConflictResolution.OVERWRITE_REMOTE
                    )
        }
        val willNeedLink = project.prims.size >= 2 && initialPlan.primsToRezCount > 0
        val totalSteps = (textureUploadQueue.size + materialUploadQueue.size + primActionsCount + if (willNeedLink) 1 else 0)
            .coerceAtLeast(1)

        val stateLock = Any()
        var completedSteps = 0
        var lastReportedStep = 0
        var uploadedTexturesCount = 0
        var uploadedMaterialsCount = 0
        var rezzedCount = 0
        var updatedCount = 0
        var skippedCount = 0
        var deletedCount = 0
        var untrackedCount = 0
        var manifestDirty = false
        val promotedTextureMap = LinkedHashMap<UUID, UUID>(initialPromotedTextures)
        val promotedMaterialMap = LinkedHashMap<UUID, UUID>(initialPromotedMaterials)
        val trackedLocalIds = ArrayList<Long>(project.prims.size)
        val liveLocalIdsByProjectPrim = LinkedHashMap<Long, Long>(project.prims.size)
        val newlyRezzedLocalIds = HashSet<Long>()
        val deferredFlagFinalizations = ArrayList<Pair<Long, StudioPlanFlags>>()
        val pendingDeselectLocalIds = ArrayList<Long>()
        val syncedProjectPrimIds = HashSet<Long>()
        val manifestPrims = LinkedHashMap<Long, StudioBuildSyncPrimRecord>(initialManifest?.prims.orEmpty())

        fun emitProgressLocked(
            phase: StudioPlanRezPhase,
            activeLabel: String,
            forCompletion: Boolean = false,
        ) {
            val rawStep = if (forCompletion) completedSteps else completedSteps + 1
            val step = rawStep.coerceAtLeast(lastReportedStep).coerceIn(1, totalSteps)
            lastReportedStep = step
            onProgress(
                StudioPlanRezProgress(
                    phase = phase,
                    currentStep = step,
                    totalSteps = totalSteps,
                    rezzedPrimsCount = rezzedCount,
                    totalPrimsCount = project.prims.size,
                    uploadedTexturesCount = uploadedTexturesCount,
                    totalTexturesCount = textureUploadQueue.size,
                    activeLabel = activeLabel,
                    updatedPrimsCount = updatedCount,
                    uploadedMaterialsCount = uploadedMaterialsCount,
                    totalMaterialsCount = materialUploadQueue.size,
                ),
            )
        }

        suspend fun persistManifestSnapshot(force: Boolean = false) {
            val store = manifestStore ?: return
            if (accountScope.isBlank()) return
            val snapshot = synchronized(stateLock) {
                if (!force && !manifestDirty) return
                manifestDirty = false
                StudioBuildSyncManifest(
                    accountScope = accountScope,
                    projectId = persistProjectId,
                    projectName = project.manifest.projectName,
                    regionId = regionId,
                    regionName = regionInfo?.name.orEmpty(),
                    anchorPosition = listOf(initialPlan.anchorPosition.x, initialPlan.anchorPosition.y, initialPlan.anchorPosition.z),
                    promotedTextures = promotedTextureMap.entries.associate { it.key.toString() to it.value.toString() },
                    promotedMaterials = promotedMaterialMap.entries.associate { it.key.toString() to it.value.toString() },
                    prims = manifestPrims.toMap(),
                    updatedAtUtc = Instant.now().toString(),
                    provenanceToken = activeProvenanceToken,
                )
            }
            withContext(NonCancellable) {
                withContext(manifestIoDispatcher) {
                    store.save(snapshot)
                }
            }
        }

        return try {
            // Phase 1: Upload and promote un-promoted bundled/local textures with bounded concurrency.
            if (textureUploadQueue.isNotEmpty()) {
                val _ = mapBoundedParallel(
                    items = textureUploadQueue,
                    maxConcurrency = assetBatchConcurrency,
                ) { index, payload ->
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        throw PhaseDisconnectedException(
                            StudioPlanRezInterruptionReason.DisconnectedBeforeTextureUpload(
                                textureIndex = index + 1,
                                totalTextures = textureUploadQueue.size,
                            ),
                        )
                    }
                    synchronized(stateLock) {
                        emitProgressLocked(StudioPlanRezPhase.UPLOADING_TEXTURES, payload.name)
                    }
                    val uploaded = session.uploadTexture(
                        name = payload.name,
                        imageBytes = payload.imageBytes,
                        description = "Uploaded from ${project.manifest.projectName}",
                        quote = prequotedTextureUploads[payload.localTextureId],
                    )
                    val _ = session.localTextures.promoteTexture(
                        localTextureId = payload.localTextureId,
                        serverAssetId = uploaded.assetId,
                    )
                    synchronized(stateLock) {
                        promotedTextureMap[payload.localTextureId] = uploaded.assetId
                        uploadedTexturesCount += 1
                        completedSteps += 1
                        manifestDirty = true
                        emitProgressLocked(
                            phase = StudioPlanRezPhase.UPLOADING_TEXTURES,
                            activeLabel = payload.name,
                            forCompletion = true,
                        )
                    }
                }
                persistManifestSnapshot()
            }

            // Phase 2: Upload and promote bundled glTF 2.0 PBR materials after all Phase 1 textures complete.
            if (materialUploadQueue.isNotEmpty()) {
                val promotedTexturesSnapshot = synchronized(stateLock) { promotedTextureMap.toMap() }
                val _ = mapBoundedParallel(
                    items = materialUploadQueue,
                    maxConcurrency = assetBatchConcurrency,
                ) { index, matId ->
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        throw PhaseDisconnectedException(
                            StudioPlanRezInterruptionReason.DisconnectedBeforeMaterialUpload(
                                materialIndex = index + 1,
                                totalMaterials = materialUploadQueue.size,
                            ),
                        )
                    }
                    val matName = "Material ${matId.toString().take(8)}"
                    synchronized(stateLock) {
                        emitProgressLocked(StudioPlanRezPhase.UPLOADING_MATERIALS, matName)
                    }
                    val gltfBytes = resolveMaterialBytesForUpload(
                        matId = matId,
                        project = project,
                        resolvedPbrMaterials = uploadPlan.resolvedPbrMaterials,
                        promotedTextureMap = promotedTexturesSnapshot,
                        bundledTextureIds = bundledTextureIds,
                    )
                        ?: error("Bundled material payload missing at upload time: $matId")
                    val uploaded = session.uploadMaterialAsset(
                        name = matName,
                        gltfMaterialBytes = gltfBytes,
                        description = "Uploaded from ${project.manifest.projectName}",
                        quote = prequotedMaterialUploads[matId],
                    )
                    synchronized(stateLock) {
                        promotedMaterialMap[matId] = uploaded.assetId
                        uploadedMaterialsCount += 1
                        completedSteps += 1
                        manifestDirty = true
                        emitProgressLocked(
                            phase = StudioPlanRezPhase.UPLOADING_MATERIALS,
                            activeLabel = matName,
                            forCompletion = true,
                        )
                    }
                }
                persistManifestSnapshot()
            }

            // Recompute hashes with newly promoted texture/material UUIDs so manifest records match.
            val reconcilePlan = if (uploadedTexturesCount > 0 || uploadedMaterialsCount > 0) {
                // anchorOverride is the already-resolved anchor, so this cannot be null;
                // fall back to the initial plan rather than re-anchoring if it ever is.
                planReconciliation(
                    project = project,
                    manifest = initialManifest,
                    anchorOverride = initialPlan.anchorPosition,
                    promotedTextures = promotedTextureMap,
                    promotedMaterials = promotedMaterialMap,
                    relativeToRoot = relativeToRoot,
                ) ?: initialPlan
            } else {
                initialPlan
            }

            val knownLocalIds = HashSet<Long>()
            session.scene.forEachObject { obj -> val _ = knownLocalIds.add(obj.localId) }

            // Phase 3: Sequential prim rez / in-place reconciliation.
            // Order in-place updates so linkset roots apply before their linked children,
            // ensuring parent world transforms in SceneStore are updated before converting
            // child transforms to parent-relative space.
            val pendingMaterials = PendingMaterialBatches()
            val deferredSyncHashTargets = LinkedHashMap<Long, String>()
            val phase3Items = orderPhase3Items(
                items = reconcilePlan.items,
                conflictResolution = conflictResolution,
            )
            for (item in phase3Items) {
                val prim = item.prim
                val isRoot = prim.parentId == 0L

                when (item.kind) {
                    StudioBuildReconcileActionKind.SKIP_UNCHANGED -> {
                        item.existingLocalId?.let { existingId ->
                            trackedLocalIds += existingId
                            liveLocalIdsByProjectPrim[prim.localId] = existingId
                        }
                        skippedCount += 1
                        continue
                    }

                    StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT -> {
                        if (conflictResolution != StudioBuildConflictResolution.OVERWRITE_REMOTE) {
                            item.existingLocalId?.let { existingId ->
                                trackedLocalIds += existingId
                                liveLocalIdsByProjectPrim[prim.localId] = existingId
                            }
                            skippedCount += 1
                            continue
                        }
                        // Fall through to in-place update when explicitly overriding remote drift.
                    }

                    StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
                    StudioBuildReconcileActionKind.REZ_NEW,
                    -> Unit
                }

                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                            rezzedCount = rezzedCount,
                            totalPrims = project.prims.size,
                        ),
                    )
                }

                val isInPlaceUpdate = item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT

                if (isInPlaceUpdate && item.existingLocalId != null) {
                    val existingLocalId = item.existingLocalId
                    onProgress(
                        StudioPlanRezProgress(
                            phase = StudioPlanRezPhase.UPDATING_PRIMS,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            rezzedPrimsCount = rezzedCount,
                            totalPrimsCount = project.prims.size,
                            uploadedTexturesCount = uploadedTexturesCount,
                            totalTexturesCount = textureUploadQueue.size,
                            activeLabel = prim.name,
                            updatedPrimsCount = updatedCount,
                            uploadedMaterialsCount = uploadedMaterialsCount,
                            totalMaterialsCount = materialUploadQueue.size,
                        ),
                    )
                    val applyResult = applyPrimProperties(
                        localId = existingLocalId,
                        fullId = item.existingFullId,
                        prim = prim,
                        targetPosition = item.targetPosition,
                        targetRotation = item.targetRotation,
                        promotedTextureMap = promotedTextureMap,
                        promotedMaterialMap = promotedMaterialMap,
                        bundledTextureIds = bundledTextureIds,
                        bundledMaterialIds = bundledMaterialIds,
                        projectPbrMaterials = uploadPlan.resolvedPbrMaterials,
                        isInPlaceUpdate = true,
                        pendingMaterials = pendingMaterials,
                    )
                    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
                    if (flags.usePhysics || flags.isTemporary) {
                        deferredFlagFinalizations += existingLocalId to flags
                    }
                    trackedLocalIds += existingLocalId
                    liveLocalIdsByProjectPrim[prim.localId] = existingLocalId
                    val _ = syncedProjectPrimIds.add(prim.localId)
                    updatedCount += 1
                    completedSteps += 1

                    val updatedLiveObj = session.scene.get(existingLocalId)
                    val resolvedFullId = updatedLiveObj?.fullId ?: item.existingFullId
                    if (resolvedFullId != null) {
                        val updatedProps = session.objectProperties.value[resolvedFullId]
                        val syncedHash = if (applyResult.immediatePropertiesApplied && !applyResult.hasDeferredMaterials) {
                            item.projectPropertyHash
                        } else {
                            ""
                        }
                        if (applyResult.immediatePropertiesApplied && applyResult.hasDeferredMaterials) {
                            deferredSyncHashTargets[prim.localId] = item.projectPropertyHash
                        }
                        manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                            localPrimId = prim.localId,
                            gridFullId = resolvedFullId.toString(),
                            lastGridLocalId = existingLocalId,
                            lastSyncedPropertyHash = syncedHash,
                            lastLivePropertyHash = updatedLiveObj?.let {
                                computeLiveObjectHash(it, session.scene, updatedProps)
                            },
                            isLinksetRoot = isRoot,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                        if (!applyResult.hasDeferredMaterials) {
                            persistManifestSnapshot()
                        }
                    }
                } else {
                    // REZ_NEW
                    onProgress(
                        StudioPlanRezProgress(
                            phase = StudioPlanRezPhase.REZZING_PRIMS,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            rezzedPrimsCount = rezzedCount,
                            totalPrimsCount = project.prims.size,
                            uploadedTexturesCount = uploadedTexturesCount,
                            totalTexturesCount = textureUploadQueue.size,
                            activeLabel = prim.name,
                            updatedPrimsCount = updatedCount,
                            uploadedMaterialsCount = uploadedMaterialsCount,
                            totalMaterialsCount = materialUploadQueue.size,
                        ),
                    )
                    val preset = inferPrimPreset(prim.params)
                    val rezTarget = primCorrelator.rezPrim(
                        preset = preset,
                        addFlags = SimObject.FLAGS_CREATE_SELECTED,
                    ) ?: return StudioPlanRezOutcome.Failed(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        failureReason = StudioPlanRezFailureReason.RezBlockedBySession(primName = prim.name),
                    )

                    val matched = primCorrelator.awaitNextRezzedPrim(
                        knownLocalIds = knownLocalIds,
                        rezTarget = rezTarget,
                        preset = preset,
                    ) ?: return if (session.state.value != ConnectionState.CONNECTED) {
                        StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate(
                                primName = prim.name,
                            ),
                        )
                    } else {
                        StudioPlanRezOutcome.Failed(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            failureReason = StudioPlanRezFailureReason.ObjectUpdateTimedOut(primName = prim.name),
                        )
                    }

                    val assignedLocalId = matched.localId
                    val _ = knownLocalIds.add(assignedLocalId)
                    trackedLocalIds += assignedLocalId
                    liveLocalIdsByProjectPrim[prim.localId] = assignedLocalId
                    val _ = newlyRezzedLocalIds.add(assignedLocalId)
                    rezzedCount += 1

                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        // Persist the confirmed prim UUID with an empty synced property hash so retry updates
                        // properties in place without duplicating the prim.
                        val liveObj = session.scene.get(assignedLocalId)
                        liveObj?.fullId?.let { fullId ->
                            manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                                localPrimId = prim.localId,
                                gridFullId = fullId.toString(),
                                lastGridLocalId = assignedLocalId,
                                lastSyncedPropertyHash = "",
                                lastLivePropertyHash = computeLiveObjectHash(
                                    liveObj,
                                    session.scene,
                                    session.objectProperties.value[fullId],
                                ),
                                isLinksetRoot = isRoot,
                                updatedAtUtc = Instant.now().toString(),
                            )
                            manifestDirty = true
                            persistManifestSnapshot()
                        }
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim(
                                primName = prim.name,
                            ),
                        )
                    }

                    val liveBeforeApply = session.scene.get(assignedLocalId)
                    val applyResult = applyPrimProperties(
                        localId = assignedLocalId,
                        fullId = liveBeforeApply?.fullId,
                        prim = prim,
                        targetPosition = item.targetPosition,
                        targetRotation = item.targetRotation,
                        promotedTextureMap = promotedTextureMap,
                        promotedMaterialMap = promotedMaterialMap,
                        bundledTextureIds = bundledTextureIds,
                        bundledMaterialIds = bundledMaterialIds,
                        projectPbrMaterials = uploadPlan.resolvedPbrMaterials,
                        isInPlaceUpdate = false,
                        pendingMaterials = pendingMaterials,
                    )
                    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
                    if (flags.usePhysics || flags.isTemporary) {
                        deferredFlagFinalizations += assignedLocalId to flags
                    }
                    if (matched.needsDeselect) {
                        pendingDeselectLocalIds += assignedLocalId
                    }

                    val _ = syncedProjectPrimIds.add(prim.localId)
                    val liveAfterApply = session.scene.get(assignedLocalId)
                    val confirmedFullId = liveAfterApply?.fullId ?: liveBeforeApply?.fullId
                    if (confirmedFullId != null) {
                        val confirmedProps = session.objectProperties.value[confirmedFullId]
                        val syncedHash = if (applyResult.immediatePropertiesApplied && !applyResult.hasDeferredMaterials) {
                            item.projectPropertyHash
                        } else {
                            ""
                        }
                        if (applyResult.immediatePropertiesApplied && applyResult.hasDeferredMaterials) {
                            deferredSyncHashTargets[prim.localId] = item.projectPropertyHash
                        }
                        manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                            localPrimId = prim.localId,
                            gridFullId = confirmedFullId.toString(),
                            lastGridLocalId = assignedLocalId,
                            lastSyncedPropertyHash = syncedHash,
                            lastLivePropertyHash = liveAfterApply?.let {
                                computeLiveObjectHash(it, session.scene, confirmedProps)
                            },
                            isLinksetRoot = isRoot,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                        if (!applyResult.hasDeferredMaterials) {
                            persistManifestSnapshot()
                        }
                    }
                    completedSteps += 1
                }
            }

            // Phase 3.25: Flush cross-prim material batches before Phase 4 delinking, linking, and
            // deferred physics/temporary flag finalization. Base PBR Apply chunks always flush
            // before any PBR override Modify chunks, followed by sequential RenderMaterials PUTs.
            if (pendingMaterials.isNotEmpty()) {
                fun refreshDeferredLiveHashes() {
                    for (projectPrimId in deferredSyncHashTargets.keys) {
                        val existingRecord = manifestPrims[projectPrimId] ?: continue
                        val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) } ?: continue
                        val refreshedProps = liveObj.fullId?.let { session.objectProperties.value[it] }
                        val refreshedLiveHash = computeLiveObjectHash(liveObj, session.scene, refreshedProps)
                        if (existingRecord.lastLivePropertyHash != refreshedLiveHash) {
                            manifestPrims[projectPrimId] = existingRecord.copy(
                                lastLivePropertyHash = refreshedLiveHash,
                                updatedAtUtc = Instant.now().toString(),
                            )
                            manifestDirty = true
                        }
                    }
                }

                val failedMaterialPrimIds = HashSet<Long>()
                for (chunk in pendingMaterials.pbrApplies.chunked(MAX_MATERIAL_UPDATES)) {
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        refreshDeferredLiveHashes()
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                                rezzedCount = rezzedCount,
                                totalPrims = project.prims.size,
                            ),
                        )
                    }
                    val chunkQueuedPrimIds = LinkedHashSet<Long>()
                    for (entry in chunk) {
                        if (session.queueFaceMaterialApply(entry.objectId, entry.side, entry.assetId)) {
                            val _ = chunkQueuedPrimIds.add(entry.projectPrimId)
                        } else {
                            val _ = failedMaterialPrimIds.add(entry.projectPrimId)
                        }
                    }
                    if (chunkQueuedPrimIds.isNotEmpty() && !session.flushMaterialUpdates()) {
                        val _ = failedMaterialPrimIds.addAll(chunkQueuedPrimIds)
                    }
                }

                for (chunk in pendingMaterials.pbrOverrides.chunked(MAX_MATERIAL_UPDATES)) {
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        refreshDeferredLiveHashes()
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                                rezzedCount = rezzedCount,
                                totalPrims = project.prims.size,
                            ),
                        )
                    }
                    val chunkQueuedPrimIds = LinkedHashSet<Long>()
                    for (entry in chunk) {
                        if (session.queueFaceMaterialModify(entry.objectId, entry.side, entry.material)) {
                            val _ = chunkQueuedPrimIds.add(entry.projectPrimId)
                        } else {
                            val _ = failedMaterialPrimIds.add(entry.projectPrimId)
                        }
                    }
                    if (chunkQueuedPrimIds.isNotEmpty() && !session.flushMaterialUpdates()) {
                        val _ = failedMaterialPrimIds.addAll(chunkQueuedPrimIds)
                    }
                }

                for (chunk in pendingMaterials.legacyMaterials.chunked(MAX_LEGACY_MATERIAL_PUT_ENTRIES)) {
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        refreshDeferredLiveHashes()
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                                rezzedCount = rezzedCount,
                                totalPrims = project.prims.size,
                            ),
                        )
                    }
                    val committed = session.commitLegacyFaceMaterialsBatch(chunk.map { it.entry })
                    if (!committed) {
                        for (itemEntry in chunk) {
                            val _ = failedMaterialPrimIds.add(itemEntry.projectPrimId)
                        }
                    }
                }

                for ((projectPrimId, targetHash) in deferredSyncHashTargets) {
                    if (projectPrimId in failedMaterialPrimIds) continue
                    val existingRecord = manifestPrims[projectPrimId] ?: continue
                    val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) }
                    val refreshedProps = liveObj?.fullId?.let { session.objectProperties.value[it] }
                    manifestPrims[projectPrimId] = existingRecord.copy(
                        lastSyncedPropertyHash = targetHash,
                        lastLivePropertyHash = liveObj?.let {
                            computeLiveObjectHash(it, session.scene, refreshedProps)
                        } ?: existingRecord.lastLivePropertyHash,
                        updatedAtUtc = Instant.now().toString(),
                    )
                    manifestDirty = true
                }
                if (manifestDirty) {
                    persistManifestSnapshot()
                }
            }

            // Phase 3.5: Process manifest prims removed from project.prims according to deletionPolicy.
            if (reconcilePlan.removedItems.isNotEmpty()) {
                val survivingLiveIds = liveLocalIdsByProjectPrim.values.toSet()
                when (deletionPolicy) {
                    StudioBuildDeletionPolicy.UNTRACK_ONLY -> {
                        for (removed in reconcilePlan.removedItems) {
                            if (manifestPrims.remove(removed.localPrimId) != null) {
                                untrackedCount += 1
                                manifestDirty = true
                            }
                        }
                        if (manifestDirty) {
                            persistManifestSnapshot()
                        }
                    }

                    StudioBuildDeletionPolicy.DELETE_REMOTE -> {
                        for (removed in reconcilePlan.removedItems) {
                            currentCoroutineContext().ensureActive()
                            if (session.state.value != ConnectionState.CONNECTED || canonicalRegionIdentity(session.region.value) != regionId) {
                                return StudioPlanRezOutcome.Interrupted(
                                    rezzedCount = rezzedCount,
                                    localIds = trackedLocalIds.toList(),
                                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                                )
                            }
                            // Region-local IDs can be reused while earlier phase-3 work is in flight.
                            // Only the persisted global UUID proves which object the user chose to delete.
                            val expectedFullId = removed.manifestRecord.gridFullUuidOrNull()
                                ?.takeUnless { it == UUID(0L, 0L) } ?: continue
                            val liveObj = session.scene.findByFullId(expectedFullId)
                                ?.takeIf { it.fullId == expectedFullId && session.scene.get(it.localId)?.fullId == expectedFullId }
                            if (liveObj == null) {
                                // A missing or replaced previously observed target is ambiguous; retain
                                // its manifest record for a later reconciliation instead of untracking it.
                                if (removed.isLiveInScene ||
                                    removed.manifestRecord.lastGridLocalId?.let { session.scene.get(it) } != null
                                ) {
                                    continue
                                }
                                if (manifestPrims.remove(removed.localPrimId) != null) {
                                    untrackedCount += 1
                                    manifestDirty = true
                                }
                                persistManifestSnapshot()
                                continue
                            }
                            val liveId = liveObj.localId
                            val liveChildren = findLiveChildren(liveId)
                            val isChild = liveObj.parentId != 0L
                            if (isChild || liveChildren.isNotEmpty()) {
                                val idsToDelink = when {
                                    isChild && liveChildren.isNotEmpty() -> listOf(liveId) + liveChildren
                                    isChild -> listOf(liveId)
                                    else -> liveChildren
                                }
                                if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                                session.delinkObjects(idsToDelink)
                                val _ = awaitPrimSafeToDelete(liveId, survivingLiveIds)
                            }
                            if (session.state.value != ConnectionState.CONNECTED || canonicalRegionIdentity(session.region.value) != regionId) {
                                return StudioPlanRezOutcome.Interrupted(
                                    rezzedCount = rezzedCount,
                                    localIds = trackedLocalIds.toList(),
                                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                                )
                            }
                            // Revalidate after the asynchronous delink acknowledgement.
                            // A replacement at the same local ID must not receive a delete.
                            if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                            if (!isPrimSafeToDelete(liveId, survivingLiveIds)) {
                                // Never call deleteObject while SceneStore still shows the prim linked
                                // to a parent or surviving project prims.
                                continue
                            }
                            if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                            session.deleteObject(liveId)
                            val _ = manifestPrims.remove(removed.localPrimId)
                            deletedCount += 1
                            manifestDirty = true
                            persistManifestSnapshot()
                        }
                    }
                }
            }

            // Phase 4: Delink detached or re-parented prims, then partition project.prims into
            // independent linksets by parentId and link every unlinked linkset.
            val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(project.prims.size)
            for (prim in project.prims) {
                primsByLocalId[prim.localId] = prim
            }
            val delinkIds = ArrayList<Long>()
            for (prim in project.prims) {
                val liveId = liveLocalIdsByProjectPrim[prim.localId] ?: continue
                val liveObj = session.scene.get(liveId) ?: continue
                if (liveObj.parentId == 0L) continue
                val targetRootProjectId = resolveProjectLinksetRootId(prim, primsByLocalId)
                if (targetRootProjectId == prim.localId) {
                    // Detached (parentId == 0L) or promoted to root: must delink from stale parent.
                    delinkIds += liveId
                } else {
                    val targetRootLiveId = liveLocalIdsByProjectPrim[targetRootProjectId]
                    if (targetRootLiveId == null || liveObj.parentId != targetRootLiveId) {
                        // Re-parented to a different linkset root: must delink before re-linking.
                        delinkIds += liveId
                    }
                }
            }
            val delinkedLocalIds = HashSet<Long>(delinkIds.size)
            val unconfirmedDelinkLocalIds = HashSet<Long>()
            var emittedLinkingProgress = false
            if (delinkIds.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.LINKING,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedCount,
                        totalPrimsCount = project.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = textureUploadQueue.size,
                        activeLabel = project.manifest.projectName,
                        updatedPrimsCount = updatedCount,
                        uploadedMaterialsCount = uploadedMaterialsCount,
                        totalMaterialsCount = materialUploadQueue.size,
                    ),
                )
                emittedLinkingProgress = true
                session.delinkObjects(delinkIds)
                val confirmedDelinkIds = awaitPrimsDelinked(delinkIds, regionId)
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                val _ = delinkedLocalIds.addAll(confirmedDelinkIds)
                for (id in delinkIds) {
                    if (id !in confirmedDelinkIds) {
                        val _ = unconfirmedDelinkLocalIds.add(id)
                    }
                }
            }

            val linksetGroups = buildLinksetGroups(project.prims, liveLocalIdsByProjectPrim)
            val linksetsNeedingLink = linksetGroups.filter { group ->
                val rootLiveId = group.first()
                group.any { it in newlyRezzedLocalIds || it in delinkedLocalIds } ||
                    group.drop(1).any { childLiveId ->
                        val liveChild = session.scene.get(childLiveId)
                        liveChild == null || liveChild.parentId != rootLiveId
                    }
            }
            val eligibleLinksetsNeedingLink = linksetsNeedingLink.filterNot { group ->
                hasMemberParentedToOtherRoot(group)
            }
            val skippedLinksetCount = linksetsNeedingLink.size - eligibleLinksetsNeedingLink.size
            val confirmedLinkedLocalIds = HashSet<Long>()
            val unconfirmedLinkLocalIds = HashSet<Long>()
            var confirmedLinksetCount = 0
            var unconfirmedLinksetCount = 0
            if (eligibleLinksetsNeedingLink.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                if (!emittedLinkingProgress) {
                    onProgress(
                        StudioPlanRezProgress(
                            phase = StudioPlanRezPhase.LINKING,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            rezzedPrimsCount = rezzedCount,
                            totalPrimsCount = project.prims.size,
                            uploadedTexturesCount = uploadedTexturesCount,
                            totalTexturesCount = textureUploadQueue.size,
                            activeLabel = project.manifest.projectName,
                            updatedPrimsCount = updatedCount,
                            uploadedMaterialsCount = uploadedMaterialsCount,
                            totalMaterialsCount = materialUploadQueue.size,
                        ),
                    )
                }
                for (rootFirstIds in eligibleLinksetsNeedingLink) {
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                                rezzedCount = rezzedCount,
                            ),
                        )
                    }
                    session.linkObjects(rootFirstIds)
                    val linkConfirmed = awaitLinksetConfirmed(rootFirstIds, regionId)
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                        )
                    }
                    if (linkConfirmed) {
                        confirmedLinksetCount += 1
                        val _ = confirmedLinkedLocalIds.addAll(rootFirstIds)
                    } else {
                        unconfirmedLinksetCount += 1
                        val _ = unconfirmedLinkLocalIds.addAll(rootFirstIds)
                    }
                }
            }
            val linked = confirmedLinksetCount > 0 && unconfirmedLinksetCount == 0 && skippedLinksetCount == 0

            // Phase 5: Apply deferred physics/temporary flags after linking (or immediately for single-prim builds).
            for ((localId, flags) in deferredFlagFinalizations) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    )
                }
                session.updateObjectFlags(
                    localId = localId,
                    usePhysics = flags.usePhysics,
                    isTemporary = flags.isTemporary,
                    isPhantom = flags.isPhantom,
                    castShadows = flags.castShadows,
                )
            }

            // Capture final canonical world-space live hashes after Phase 4 delinking/linking and
            // Phase 5 deferred flag finalization complete, persisting only if any record changed.
            if (syncedProjectPrimIds.isNotEmpty() ||
                confirmedLinkedLocalIds.isNotEmpty() ||
                delinkedLocalIds.isNotEmpty() ||
                deferredFlagFinalizations.isNotEmpty()
            ) {
                val flagFinalizedLocalIds = if (deferredFlagFinalizations.isNotEmpty()) {
                    deferredFlagFinalizations.mapTo(HashSet()) { it.first }
                } else {
                    emptySet()
                }
                for ((projectPrimId, liveLocalId) in liveLocalIdsByProjectPrim) {
                    if (liveLocalId in unconfirmedDelinkLocalIds || liveLocalId in unconfirmedLinkLocalIds) {
                        continue
                    }
                    val shouldRefresh = projectPrimId in syncedProjectPrimIds ||
                        liveLocalId in confirmedLinkedLocalIds ||
                        liveLocalId in delinkedLocalIds ||
                        liveLocalId in flagFinalizedLocalIds
                    if (!shouldRefresh) continue
                    val existingRecord = manifestPrims[projectPrimId] ?: continue
                    val liveObj = session.scene.get(liveLocalId) ?: continue
                    val finalProps = liveObj.fullId?.let { session.objectProperties.value[it] }
                    val finalLiveHash = computeLiveObjectHash(liveObj, session.scene, finalProps)
                    if (existingRecord.lastLivePropertyHash != finalLiveHash) {
                        manifestPrims[projectPrimId] = existingRecord.copy(
                            lastLivePropertyHash = finalLiveHash,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                    }
                }
                if (manifestDirty) {
                    persistManifestSnapshot()
                }
            }

            // Deselect create-selected/inspected prims only after linking and flag finalization complete.
            for (localId in pendingDeselectLocalIds) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    break
                }
                session.deselectObject(localId)
            }

            StudioPlanRezOutcome.Completed(
                rezzedCount = rezzedCount,
                linked = linked,
                uploadedTexturesCount = uploadedTexturesCount,
                localIds = trackedLocalIds.toList(),
                updatedCount = updatedCount,
                skippedCount = skippedCount,
                uploadedMaterialsCount = uploadedMaterialsCount,
                deletedCount = deletedCount,
                untrackedCount = untrackedCount,
                unconfirmedDelinkCount = unconfirmedDelinkLocalIds.size,
                unconfirmedLinksetCount = unconfirmedLinksetCount,
                skippedLinksetCount = skippedLinksetCount,
            )
        } catch (e: PhaseDisconnectedException) {
            StudioPlanRezOutcome.Interrupted(
                rezzedCount = rezzedCount,
                localIds = trackedLocalIds.toList(),
                interruptionReason = e.interruptionReason,
            )
        } catch (_: CancellationException) {
            StudioPlanRezOutcome.Cancelled(
                rezzedCount = rezzedCount,
                localIds = trackedLocalIds.toList(),
            )
        } catch (e: Exception) {
            if (session.state.value != ConnectionState.CONNECTED) {
                StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    cause = e,
                )
            } else {
                StudioPlanRezOutcome.Failed(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    failureReason = StudioPlanRezFailureReason.UnexpectedError,
                    cause = e,
                )
            }
        } finally {
            persistManifestSnapshot()
        }
    }

    /** Legacy [StudioPlan] streaming delegate. */
    suspend fun rezPlan(
        plan: StudioPlan,
        uploadLocalTextures: Boolean = true,
        prequotedUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        anchorOverride: Vec3? = null,
        onProgress: (StudioPlanRezProgress) -> Unit = {},
    ): StudioPlanRezOutcome = rezOrReconcileProject(
        project = plan.toPrimforgeProject(),
        uploadBundledAssets = uploadLocalTextures,
        prequotedTextureUploads = prequotedUploads,
        anchorOverride = anchorOverride,
        relativeToRoot = false,
        onProgress = onProgress,
    )

    private data class PendingPbrApply(
        val projectPrimId: Long,
        val objectId: UUID,
        val side: Int,
        val assetId: UUID,
    )

    private data class PendingPbrOverride(
        val projectPrimId: Long,
        val objectId: UUID,
        val side: Int,
        val material: GltfMaterial,
    )

    private data class PendingLegacyMaterial(
        val projectPrimId: Long,
        val entry: LegacyMaterialPutEntry,
    )

    private class PendingMaterialBatches {
        val pbrApplies = ArrayList<PendingPbrApply>()
        val pbrOverrides = ArrayList<PendingPbrOverride>()
        val legacyMaterials = ArrayList<PendingLegacyMaterial>()

        fun isNotEmpty(): Boolean = pbrApplies.isNotEmpty() || pbrOverrides.isNotEmpty() || legacyMaterials.isNotEmpty()
    }

    private data class PrimPropertyApplyResult(
        val immediatePropertiesApplied: Boolean,
        val hasDeferredMaterials: Boolean,
    )

    private suspend fun applyPrimProperties(
        localId: Long,
        fullId: UUID?,
        prim: LocalScenePrim,
        targetPosition: Vec3,
        targetRotation: Quat,
        promotedTextureMap: Map<UUID, UUID>,
        promotedMaterialMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        bundledMaterialIds: Set<UUID>,
        projectPbrMaterials: Map<UUID, GltfMaterial>,
        isInPlaceUpdate: Boolean,
        pendingMaterials: PendingMaterialBatches,
    ): PrimPropertyApplyResult {
        val liveObjBeforeApply = if (isInPlaceUpdate) session.scene.get(localId) else null
        val liveOverridesBeforeApply = if (isInPlaceUpdate) {
            session.scene.overridesFor(localId).orEmpty()
        } else {
            emptyMap()
        }
        val liveLegacyBeforeApply = if (isInPlaceUpdate) {
            session.scene.localLegacyMaterialsFor(localId).orEmpty()
        } else {
            emptyMap()
        }

        session.updateObjectShape(localId, prim.params)
        val (wirePosition, wireRotation) = resolveWireTransform(
            localId = localId,
            targetWorldPosition = targetPosition,
            targetWorldRotation = targetRotation,
        )
        session.editObjectTransform(
            localId = localId,
            position = wirePosition,
            rotationXyz = wireRotation.toPackedXyz(),
            scale = Vec3(prim.sx, prim.sy, prim.sz),
        )
        session.renameObject(
            localId,
            prim.name.take(63),
            prim.inspectInfo?.description?.take(127).orEmpty(),
        )
        val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
        session.updateObjectFlags(
            localId = localId,
            usePhysics = false,
            isTemporary = false,
            isPhantom = flags.isPhantom,
            castShadows = flags.castShadows,
        )
        if (prim.light != null || isInPlaceUpdate) {
            session.updateObjectLight(localId, prim.light)
        }
        val lightImage = prim.lightImage
        if (lightImage != null) {
            val resolvedTex = resolveTextureUuidForWire(
                uuid = lightImage.texture,
                promotedMap = promotedTextureMap,
                bundledTextureIds = bundledTextureIds,
            )
            val safeLightImage = lightImage.copy(texture = resolvedTex)
            if (safeLightImage.isSpotlight) {
                session.updateObjectLightImage(localId, safeLightImage)
            } else if (isInPlaceUpdate) {
                session.updateObjectLightImage(localId, null)
            }
        } else if (isInPlaceUpdate) {
            session.updateObjectLightImage(localId, null)
        }
        if (prim.flexible != null || isInPlaceUpdate) {
            session.updateObjectFlexible(localId, prim.flexible)
        }
        prim.textures?.let { rawTe ->
            val resolvedTe = applyPromotedTextures(rawTe, promotedTextureMap)
            val disallowedBundledTextureIds = bundledTextureIds - promotedTextureMap.values.toSet()
            val sanitizedTe = session.localTextures.sanitizeForSimulator(
                localId = localId,
                textureEntry = resolvedTe,
                disallowedIds = disallowedBundledTextureIds,
            )
            session.updateObjectTextureEntry(localId, sanitizedTe)
        }
        if (prim.physicsData != null || isInPlaceUpdate) {
            session.updateObjectPhysics(localId, prim.physicsData ?: ObjectPhysicsData.DEFAULT)
        }
        if (prim.reflectionProbe != null || isInPlaceUpdate) {
            session.updateObjectReflectionProbe(localId, prim.reflectionProbe)
        }
        if (prim.isAnimesh || isInPlaceUpdate) {
            session.updateObjectAnimesh(localId, prim.isAnimesh)
        }
        val physicalMaterial = prim.physicalMaterial and PhysicalMaterial.MASK
        if (physicalMaterial != PhysicalMaterial.WOOD || isInPlaceUpdate) {
            session.updateObjectMaterial(localId, physicalMaterial)
        }
        if (prim.clickAction != ClickAction.TOUCH || isInPlaceUpdate) {
            session.updateObjectClickAction(localId, prim.clickAction)
        }

        var immediatePropertiesApplied = true
        var hasDeferredMaterials = false

        // 1. Base PBR materials first (also resets faces whose overrides were removed on in-place updates).
        if (fullId != null && session.hasModifyMaterialParamsCapability) {
            val liveMaterialIds = liveObjBeforeApply?.materialIds.orEmpty()
            val maxLiveOverrideFace = liveOverridesBeforeApply.keys.maxOrNull() ?: -1
            val faceCount = maxOf(prim.materialIds.size, liveMaterialIds.size, maxLiveOverrideFace + 1)
            for (faceIdx in 0 until faceCount) {
                val rawMatId = prim.materialIds.getOrNull(faceIdx) ?: Llsd.NIL_UUID
                val promotedMatId = promotedMaterialMap[rawMatId]
                val resolvedMatId = promotedMatId ?: rawMatId
                if (resolvedMatId == Llsd.NIL_UUID) {
                    if (isInPlaceUpdate) {
                        val hadLiveMaterial = liveMaterialIds.getOrNull(faceIdx)
                            .let { it != null && it != Llsd.NIL_UUID }
                        val hadLiveOverride = liveOverridesBeforeApply[faceIdx] != null
                        if (hadLiveMaterial || hadLiveOverride || faceIdx < prim.materialIds.size) {
                            pendingMaterials.pbrApplies += PendingPbrApply(
                                projectPrimId = prim.localId,
                                objectId = fullId,
                                side = faceIdx,
                                assetId = Llsd.NIL_UUID,
                            )
                            hasDeferredMaterials = true
                        }
                    }
                    continue
                }
                if (LocalTextureRegistry.isLocalTextureId(resolvedMatId) ||
                    (promotedMatId == null && rawMatId in bundledMaterialIds)
                ) {
                    logger.warning(
                        "Skipping unresolved local or unpromoted bundled PBR material UUID $resolvedMatId on prim '${prim.name}' face $faceIdx",
                    )
                    continue
                }
                pendingMaterials.pbrApplies += PendingPbrApply(
                    projectPrimId = prim.localId,
                    objectId = fullId,
                    side = faceIdx,
                    assetId = resolvedMatId,
                )
                hasDeferredMaterials = true
            }

            // 2. Per-face PBR overrides after base PBR materials (flushed in separate Modify batches).
            for ((faceIdx, override) in prim.faceMaterialOverrides.entries.sortedBy { it.key }) {
                if (faceIdx < 0) continue
                val baseMaterial = prim.materialIds.getOrNull(faceIdx)
                    ?.let { projectPbrMaterials[it] }
                    ?.let {
                        sanitizeGltfMaterialTexturesForWire(
                            material = it,
                            promotedTextureMap = promotedTextureMap,
                            bundledTextureIds = bundledTextureIds,
                            primName = prim.name,
                            faceIdx = faceIdx,
                        )
                    }
                val sanitizedOverride = sanitizeMaterialOverrideForWire(
                    override = override,
                    promotedTextureMap = promotedTextureMap,
                    bundledTextureIds = bundledTextureIds,
                    primName = prim.name,
                    faceIdx = faceIdx,
                )
                val resolvedMaterial = buildWireOverrideGltfMaterial(baseMaterial, sanitizedOverride)
                if (LocalTextureRegistry.containsSyntheticUuid(resolvedMaterial)) {
                    logger.warning(
                        "Skipping PBR override with synthetic local texture UUID on prim '${prim.name}' face $faceIdx",
                    )
                    continue
                }
                pendingMaterials.pbrOverrides += PendingPbrOverride(
                    projectPrimId = prim.localId,
                    objectId = fullId,
                    side = faceIdx,
                    material = resolvedMaterial,
                )
                hasDeferredMaterials = true
            }
        }

        // 3. Legacy Blinn-Phong materials (clear removed faces on in-place updates, then apply current faces grouped by material).
        if (session.hasRenderMaterialsCapability) {
            val facesByLegacyMaterial = LinkedHashMap<LegacyMaterial, MutableList<Int>>()
            val desiredLegacyFaces = HashSet<Int>(prim.faceLegacyMaterials.size)
            for ((faceIdx, legacyMat) in prim.faceLegacyMaterials.entries.sortedBy { it.key }) {
                if (faceIdx < 0) continue
                val _ = desiredLegacyFaces.add(faceIdx)
                val sanitizedLegacy = sanitizeLegacyMaterialForWire(
                    material = legacyMat,
                    promotedTextureMap = promotedTextureMap,
                    bundledTextureIds = bundledTextureIds,
                    primName = prim.name,
                    faceIdx = faceIdx,
                )
                if (LocalTextureRegistry.containsSyntheticUuid(sanitizedLegacy)) {
                    logger.warning(
                        "Skipping legacy material with synthetic local texture UUID on prim '${prim.name}' face $faceIdx",
                    )
                    continue
                }
                facesByLegacyMaterial.getOrPut(sanitizedLegacy) { ArrayList() } += faceIdx
            }
            if (isInPlaceUpdate) {
                val facesToClear = LinkedHashSet<Int>()
                val liveTe = liveObjBeforeApply?.textures
                if (liveObjBeforeApply != null && liveTe != null) {
                    val _ = facesToClear.addAll(
                        collectLegacyMaterialFacesToClear(
                            liveObj = liveObjBeforeApply,
                            liveTe = liveTe,
                            desiredLegacyFaces = desiredLegacyFaces,
                        ),
                    )
                }
                for (faceIdx in liveLegacyBeforeApply.keys) {
                    if (faceIdx >= 0 && faceIdx !in desiredLegacyFaces) {
                        val _ = facesToClear.add(faceIdx)
                    }
                }
                for (faceIdx in facesToClear.sorted()) {
                    pendingMaterials.legacyMaterials += PendingLegacyMaterial(
                        projectPrimId = prim.localId,
                        entry = LegacyMaterialPutEntry(
                            localId = localId,
                            face = faceIdx,
                            material = null,
                        ),
                    )
                    hasDeferredMaterials = true
                }
            }
            for ((sanitizedLegacy, faces) in facesByLegacyMaterial) {
                for (faceIdx in faces) {
                    pendingMaterials.legacyMaterials += PendingLegacyMaterial(
                        projectPrimId = prim.localId,
                        entry = LegacyMaterialPutEntry(
                            localId = localId,
                            face = faceIdx,
                            material = sanitizedLegacy,
                        ),
                    )
                    hasDeferredMaterials = true
                }
            }
        }

        // 4. Per-face prim media (consolidate all configured and cleared faces into a single ObjectMedia POST per prim).
        if (session.hasObjectMediaCapability) {
            val liveMedia = liveObjBeforeApply?.mediaEntries.orEmpty()
            val mediaFaceCount = maxOf(prim.mediaEntries.size, liveMedia.size)
            val mediaFaceUpdates = LinkedHashMap<Int, MediaEntry?>()
            for (faceIdx in 0 until mediaFaceCount) {
                val desired = prim.mediaEntries.getOrNull(faceIdx)
                val live = liveMedia.getOrNull(faceIdx)
                if (desired != null) {
                    mediaFaceUpdates[faceIdx] = desired
                } else if (isInPlaceUpdate && live != null) {
                    mediaFaceUpdates[faceIdx] = null
                }
            }
            if (mediaFaceUpdates.isNotEmpty()) {
                val result = session.updateObjectMedia(localId, mediaFaceUpdates)
                if (result.isFailure) {
                    immediatePropertiesApplied = false
                }
            }
        }

        return PrimPropertyApplyResult(
            immediatePropertiesApplied = immediatePropertiesApplied,
            hasDeferredMaterials = hasDeferredMaterials,
        )
    }

    private fun sanitizeGltfMaterialTexturesForWire(
        material: GltfMaterial,
        promotedTextureMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        primName: String,
        faceIdx: Int,
    ): GltfMaterial {
        val rewrittenTextures = LinkedHashMap<TextureSlot, UUID>(material.textures.size)
        for ((slot, texId) in material.textures) {
            val resolved = resolveOptionalTextureUuidForWire(
                uuid = texId,
                promotedMap = promotedTextureMap,
                bundledTextureIds = bundledTextureIds,
                primName = primName,
                faceIdx = faceIdx,
                contextLabel = "PBR base $slot",
            )
            if (resolved != null) {
                rewrittenTextures[slot] = resolved
            }
        }
        val rewrittenSpec = material.specularTextureId?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base specular")
        }
        val rewrittenSpecColor = material.specularColorTextureId?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base specular color")
        }
        val rewrittenTransmission = material.transmissionTextureId?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base transmission")
        }
        val rewrittenThickness = material.thicknessTextureId?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base thickness")
        }
        return material.copy(
            textures = rewrittenTextures,
            specularTextureId = rewrittenSpec,
            specularColorTextureId = rewrittenSpecColor,
            transmissionTextureId = rewrittenTransmission,
            thicknessTextureId = rewrittenThickness,
        )
    }

    private fun sanitizeMaterialOverrideForWire(
        override: MaterialOverride,
        promotedTextureMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        primName: String,
        faceIdx: Int,
    ): MaterialOverride {
        if (override.textures.isEmpty()) return override
        val sanitizedTextures = override.textures.mapIndexed { slotIdx, texId ->
            texId?.let {
                resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR override slot $slotIdx")
            }
        }
        return override.copy(textures = sanitizedTextures)
    }

    private fun sanitizeLegacyMaterialForWire(
        material: LegacyMaterial,
        promotedTextureMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        primName: String,
        faceIdx: Int,
    ): LegacyMaterial {
        val resolvedNorm = material.normMap?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "legacy normal map")
        }
        val resolvedSpec = material.specMap?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "legacy specular map")
        }
        return material.copy(
            normMap = resolvedNorm,
            specMap = resolvedSpec,
        )
    }

    private fun resolveOptionalTextureUuidForWire(
        uuid: UUID,
        promotedMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        primName: String,
        faceIdx: Int,
        contextLabel: String,
    ): UUID? {
        if (uuid == Llsd.NIL_UUID) return null
        promotedMap[uuid]?.let { promoted ->
            return promoted.takeUnless { it == Llsd.NIL_UUID || LocalTextureRegistry.isLocalTextureId(it) }
        }
        if (LocalTextureRegistry.isLocalTextureId(uuid) || uuid in bundledTextureIds) {
            logger.warning(
                "Skipping unresolved local or unpromoted bundled texture UUID $uuid ($contextLabel) on prim '$primName' face $faceIdx",
            )
            return null
        }
        return uuid
    }

    private fun buildWireOverrideGltfMaterial(
        base: GltfMaterial?,
        override: MaterialOverride,
    ): GltfMaterial = ResolvedPbr.resolve(base, override).toGltfMaterial()

    private fun resolveWireTransform(
        localId: Long,
        targetWorldPosition: Vec3,
        targetWorldRotation: Quat,
    ): Pair<Vec3, Quat> {
        val liveObj = session.scene.get(localId)
        if (liveObj != null && liveObj.parentId != 0L) {
            val parentObj = session.scene.get(liveObj.parentId)
            val parentWorld = parentObj?.let { session.scene.worldTransform(it) }
            if (parentWorld != null) {
                val (pPos, pRot) = parentWorld
                val pRotInv = pRot.normalized().inverse()
                val localPos = pRotInv.rotate(targetWorldPosition - pPos)
                val localRot = (pRotInv * targetWorldRotation.normalized()).normalized()
                return localPos to localRot
            }
        }
        return targetWorldPosition to targetWorldRotation.normalized()
    }

    private fun orderPhase3Items(
        items: List<StudioBuildReconcileItem>,
        conflictResolution: StudioBuildConflictResolution,
    ): List<StudioBuildReconcileItem> {
        fun isInPlaceUpdateItem(item: StudioBuildReconcileItem): Boolean = item.existingLocalId != null && (
            item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                (
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT &&
                        conflictResolution == StudioBuildConflictResolution.OVERWRITE_REMOTE
                    )
            )

        if (items.size < 2 || items.none(::isInPlaceUpdateItem)) return items

        val primsByLocalId = HashMap<Long, LocalScenePrim>(items.size)
        for (item in items) {
            primsByLocalId[item.prim.localId] = item.prim
        }

        fun linksetDepth(item: StudioBuildReconcileItem): Int {
            if (!isInPlaceUpdateItem(item)) return 0
            var depth = 0
            var cur = item.prim
            val visited = HashSet<Long>()
            while (cur.parentId != 0L && visited.add(cur.localId) && depth < 8) {
                depth += 1
                cur = primsByLocalId[cur.parentId] ?: break
            }
            if (depth == 0) {
                var liveId = item.existingLocalId?.let { session.scene.get(it)?.parentId } ?: 0L
                val liveVisited = HashSet<Long>()
                while (liveId != 0L && liveVisited.add(liveId) && depth < 8) {
                    depth += 1
                    liveId = session.scene.get(liveId)?.parentId ?: 0L
                }
            }
            return depth
        }

        return items.sortedBy(::linksetDepth)
    }

    private fun buildLinksetGroups(
        prims: List<LocalScenePrim>,
        liveLocalIdsByProjectPrim: Map<Long, Long>,
    ): List<List<Long>> {
        if (prims.size < 2 || liveLocalIdsByProjectPrim.size < 2) return emptyList()
        val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(prims.size)
        for (prim in prims) {
            primsByLocalId[prim.localId] = prim
        }
        val childrenByRoot = LinkedHashMap<Long, ArrayList<LocalScenePrim>>()
        for (prim in prims) {
            if (prim.localId !in liveLocalIdsByProjectPrim) continue
            val rootLocalId = resolveLinksetRootId(prim, primsByLocalId)
            val members = childrenByRoot.getOrPut(rootLocalId) { ArrayList() }
            if (prim.localId != rootLocalId) {
                members += prim
            }
        }
        val groups = ArrayList<List<Long>>()
        for ((rootLocalId, childPrims) in childrenByRoot) {
            if (childPrims.isEmpty()) continue
            val rootLiveId = liveLocalIdsByProjectPrim[rootLocalId] ?: continue
            // Stable ascending sort by linkOrder preserves original project.prims order on ties
            // (including legacy projects where all prims use the default linkOrder == 0).
            val orderedChildren = childPrims.sortedBy { it.linkOrder }
            val group = ArrayList<Long>(orderedChildren.size + 1)
            group += rootLiveId
            for (childPrim in orderedChildren) {
                liveLocalIdsByProjectPrim[childPrim.localId]?.let { group += it }
            }
            if (group.size >= 2) {
                groups += group
            }
        }
        return groups
    }

    private fun findLiveChildren(parentLocalId: Long): List<Long> {
        val children = ArrayList<Long>()
        session.scene.forEachObject { obj ->
            if (obj.parentId == parentLocalId) {
                children += obj.localId
            }
        }
        return children
    }

    private fun isPrimSafeToDelete(targetLocalId: Long, survivingLiveIds: Set<Long>): Boolean {
        val live = session.scene.get(targetLocalId) ?: return true
        if (live.parentId != 0L) return false
        var hasLinkedChild = false
        session.scene.forEachObject { obj ->
            if (obj.parentId == targetLocalId) {
                if (obj.localId in survivingLiveIds || obj.localId != targetLocalId) {
                    hasLinkedChild = true
                }
            }
        }
        return !hasLinkedChild
    }

    private suspend fun awaitPrimSafeToDelete(targetLocalId: Long, survivingLiveIds: Set<Long>): Boolean {
        if (isPrimSafeToDelete(targetLocalId, survivingLiveIds)) return true
        return withTimeoutOrNull(rezObjectTimeoutMs) {
            val _ = combine(
                session.state,
                session.scene.structuralRevision,
            ) { connState, _ ->
                connState
            }.first { connState ->
                connState != ConnectionState.CONNECTED || isPrimSafeToDelete(targetLocalId, survivingLiveIds)
            }
            session.state.value == ConnectionState.CONNECTED && isPrimSafeToDelete(targetLocalId, survivingLiveIds)
        } ?: false
    }

    private fun isPrimDelinkedInScene(localId: Long): Boolean {
        val live = session.scene.get(localId) ?: return true
        return live.parentId == 0L
    }

    private suspend fun awaitPrimsDelinked(
        localIds: Collection<Long>,
        expectedRegionId: String,
    ): Set<Long> {
        if (localIds.isEmpty()) return emptySet()
        val allDelinked = { localIds.all { isPrimDelinkedInScene(it) } }
        if (!allDelinked()) {
            val _ = withTimeoutOrNull(rezObjectTimeoutMs) {
                val _ = combine(
                    session.state,
                    session.region,
                    session.scene.structuralRevision,
                ) { connState, regionInfo, _ ->
                    connState to regionInfo
                }.first { (connState, regionInfo) ->
                    connState != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(regionInfo) != expectedRegionId ||
                        allDelinked()
                }
            }
        }
        if (session.state.value != ConnectionState.CONNECTED ||
            canonicalRegionIdentity(session.region.value) != expectedRegionId
        ) {
            return emptySet()
        }
        return localIds.filterTo(HashSet()) { isPrimDelinkedInScene(it) }
    }

    private fun hasMemberParentedToOtherRoot(rootFirstIds: List<Long>): Boolean {
        if (rootFirstIds.isEmpty()) return false
        val rootLiveId = rootFirstIds.first()
        val liveRoot = session.scene.get(rootLiveId)
        if (liveRoot != null && liveRoot.parentId != 0L) return true
        for (childLiveId in rootFirstIds.drop(1)) {
            val liveChild = session.scene.get(childLiveId)
            if (liveChild != null && liveChild.parentId != 0L && liveChild.parentId != rootLiveId) {
                return true
            }
        }
        return false
    }

    private fun isLinksetConfirmedInScene(rootFirstIds: List<Long>): Boolean {
        if (rootFirstIds.size < 2) return true
        val rootLiveId = rootFirstIds.first()
        return rootFirstIds.drop(1).all { childLiveId ->
            session.scene.get(childLiveId)?.parentId == rootLiveId
        }
    }

    private suspend fun awaitLinksetConfirmed(
        rootFirstIds: List<Long>,
        expectedRegionId: String,
    ): Boolean {
        if (isLinksetConfirmedInScene(rootFirstIds)) return true
        return withTimeoutOrNull(rezObjectTimeoutMs) {
            val _ = combine(
                session.state,
                session.region,
                session.scene.structuralRevision,
            ) { connState, regionInfo, _ ->
                connState to regionInfo
            }.first { (connState, regionInfo) ->
                connState != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(regionInfo) != expectedRegionId ||
                    isLinksetConfirmedInScene(rootFirstIds)
            }
            session.state.value == ConnectionState.CONNECTED &&
                canonicalRegionIdentity(session.region.value) == expectedRegionId &&
                isLinksetConfirmedInScene(rootFirstIds)
        } ?: false
    }

    private fun resolveLinksetRootId(
        prim: LocalScenePrim,
        primsByLocalId: Map<Long, LocalScenePrim>,
    ): Long = resolveProjectLinksetRootId(prim, primsByLocalId)

    private fun computeTargetPosition(anchor: Vec3, rootOrigin: Vec3, worldPosition: Vec3): Vec3 {
        val maxX = session.regionSizeX.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
        val maxY = session.regionSizeY.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
        return Vec3(
            x = (anchor.x + (worldPosition.x - rootOrigin.x)).coerceIn(0f, maxX),
            y = (anchor.y + (worldPosition.y - rootOrigin.y)).coerceIn(0f, maxY),
            z = (anchor.z + (worldPosition.z - rootOrigin.z)).coerceIn(0f, MAX_REGION_Z),
        )
    }

    private fun resolveTexturePayload(
        texId: UUID,
        project: PrimforgeProject,
    ): StudioPlanLocalTexture? {
        val bundled = project.assets[texId]
        if (bundled != null && bundled.kind == PfsAssetKind.TEXTURE && bundled.bytes.isNotEmpty()) {
            return StudioPlanLocalTexture(
                localTextureId = texId,
                name = "Texture ${texId.toString().take(8)}",
                imageBytes = bundled.bytes,
            )
        }
        val entry = session.localTextures.get(texId) ?: return null
        if (entry.pngBytes.isEmpty()) return null
        return StudioPlanLocalTexture(
            localTextureId = texId,
            name = entry.displayName.ifBlank { "Studio Texture" },
            imageBytes = entry.pngBytes,
        )
    }

    private fun resolveMaterialBytesForUpload(
        matId: UUID,
        project: PrimforgeProject,
        resolvedPbrMaterials: Map<UUID, GltfMaterial>,
        promotedTextureMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
    ): ByteArray? {
        val material = resolvedPbrMaterials[matId]
            ?: project.pbrMaterials[matId]
            ?: project.assets[matId]
                ?.takeIf { it.bytes.isNotEmpty() }
                ?.let { asset ->
                    runCatching { GltfMaterial.parseGltf(String(asset.bytes, Charsets.UTF_8)) }.getOrNull()
                }
            ?: return null
        val rewrittenTextures = LinkedHashMap<TextureSlot, UUID>(material.textures.size)
        for ((slot, texId) in material.textures) {
            val resolved = resolveTextureUuidForWire(texId, promotedTextureMap, bundledTextureIds)
            if (resolved != Llsd.NIL_UUID) {
                rewrittenTextures[slot] = resolved
            }
        }
        val rewrittenSpec = material.specularTextureId
            ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val rewrittenSpecColor = material.specularColorTextureId
            ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val rewrittenTransmission = material.transmissionTextureId
            ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val rewrittenThickness = material.thicknessTextureId
            ?.let { resolveTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val cleanMaterial = material.copy(
            textures = rewrittenTextures,
            specularTextureId = rewrittenSpec,
            specularColorTextureId = rewrittenSpecColor,
            transmissionTextureId = rewrittenTransmission,
            thicknessTextureId = rewrittenThickness,
        )
        return cleanMaterial.toGltfJson().toByteArray(Charsets.UTF_8)
    }

    private fun applyPromotedTextures(
        entry: TextureEntry,
        promotedMap: Map<UUID, UUID>,
    ): TextureEntry {
        if (promotedMap.isEmpty()) return entry
        val nextDefaultTex = promotedMap[entry.default.textureId] ?: entry.default.textureId
        val nextDefault = if (nextDefaultTex != entry.default.textureId) {
            entry.default.copy(textureId = nextDefaultTex)
        } else {
            entry.default
        }
        val nextFaces = HashMap<Int, FaceAppearance>(entry.explicitFaces.size)
        var changed = nextDefault !== entry.default
        for (faceIdx in entry.explicitFaces) {
            val face = entry.face(faceIdx)
            val promoted = promotedMap[face.textureId]
            if (promoted != null && promoted != face.textureId) {
                nextFaces[faceIdx] = face.copy(textureId = promoted)
                changed = true
            } else {
                nextFaces[faceIdx] = face
            }
        }
        return if (changed) TextureEntry(default = nextDefault, faces = nextFaces) else entry
    }

    private fun resolveTextureUuidForWire(
        uuid: UUID,
        promotedMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
    ): UUID {
        promotedMap[uuid]?.let { promoted ->
            return promoted.takeUnless { LocalTextureRegistry.isLocalTextureId(it) } ?: Llsd.NIL_UUID
        }
        return if (LocalTextureRegistry.isLocalTextureId(uuid) || uuid in bundledTextureIds) {
            Llsd.NIL_UUID
        } else {
            uuid
        }
    }

    private fun collectLegacyMaterialFacesToClear(
        liveObj: SimObject,
        liveTe: TextureEntry,
        desiredLegacyFaces: Set<Int>,
    ): List<Int> {
        val candidateFaces = if (liveTe.default.materialId != FaceAppearance.NULL_ID) {
            val faceCount = liveObj.resolvedFaceCount()
            val set = LinkedHashSet<Int>(faceCount + liveTe.explicitFaces.size)
            for (faceIdx in 0 until faceCount) {
                val _ = set.add(faceIdx)
            }
            for (faceIdx in liveTe.explicitFaces) {
                if (faceIdx >= 0) {
                    val _ = set.add(faceIdx)
                }
            }
            set.sorted()
        } else {
            liveTe.explicitFaces.filter { it >= 0 }.sorted()
        }
        val toClear = ArrayList<Int>()
        for (faceIdx in candidateFaces) {
            if (faceIdx !in desiredLegacyFaces && liveTe.face(faceIdx).materialId != FaceAppearance.NULL_ID) {
                toClear += faceIdx
            }
        }
        return toClear
    }

    companion object {
        private val logger: Logger = Logger.getLogger(StudioPlanRezCoordinator::class.java.name)
        const val DEFAULT_REZ_OBJECT_TIMEOUT_MS: Long = RezzedPrimCorrelator.DEFAULT_REZ_OBJECT_TIMEOUT_MS
        const val REZ_MATCH_RADIUS_METERS: Float = RezzedPrimCorrelator.DEFAULT_REZ_MATCH_RADIUS_METERS
        const val MAX_REGION_Z: Float = 4096f
        const val MAX_LINKSET_PRIMS: Int = LinksetRules.MAX_LINKSET_PRIMS
        private const val MAX_LEGACY_MATERIAL_PUT_ENTRIES: Int = 255

        /** Reorder [localIds] so the prim at [rootIndex] is placed first for `ObjectLink`. */
        fun buildRootFirstLinkOrder(localIds: List<Long>, rootIndex: Int): List<Long> {
            if (localIds.size < 2) return localIds
            val clampedRoot = rootIndex.coerceIn(0, localIds.lastIndex)
            val ordered = ArrayList<Long>(localIds.size)
            ordered += localIds[clampedRoot]
            for (i in localIds.indices) {
                if (i != clampedRoot) {
                    ordered += localIds[i]
                }
            }
            return ordered
        }
    }
}
