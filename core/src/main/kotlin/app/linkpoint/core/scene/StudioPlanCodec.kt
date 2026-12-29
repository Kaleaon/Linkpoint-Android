package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.sim.PfsImportResult
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PfsSchemaMigration
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.UUID
import kotlin.io.encoding.Base64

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
     * Decode a `.pfs` binary [InputStream] into a [PfsImportResult] under [limits].
     *
     * Canonical `.pfs` ZIP archives (`PK\x03\x04` / `PK\x05\x06`) are decoded via
     * [PrimforgeProjectCodec.read] using [migrations]. Legacy UTF-8 JSON fixtures are decoded via
     * the read-only [parse] fallback, converted to [PrimforgeProject], and checked for missing
     * referenced assets.
     */
    fun readProjectResult(
        input: InputStream,
        limits: PfsReadLimits = PfsReadLimits(),
        migrations: List<PfsSchemaMigration> = PrimforgeProjectCodec.DEFAULT_MIGRATIONS,
    ): PfsImportResult {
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
                PrimforgeProjectCodec.read(
                    input = pushback,
                    limits = limits,
                    migrations = migrations,
                )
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

        // Read-only legacy JSON fallback bounded by PfsReadLimits.
        val maxJsonBytes = minOf(limits.maxEntryBytes, limits.maxTotalUncompressedBytes)
        val rawBytes = readBoundedBytes(pushback, maxJsonBytes)
        val rawText = String(rawBytes, Charsets.UTF_8)
        val project = parse(rawText, maxPrims = limits.maxPrims).toPrimforgeProject()
        val missingAssetIds = PrimforgeProjectCodec.collectMissingAssetIds(
            prims = project.prims,
            pbrMaterials = project.pbrMaterials,
            bundledIds = project.assets.keys,
        )
        return PfsImportResult(
            project = project,
            missingAssetIds = missingAssetIds,
            appliedMigrations = emptyList(),
        )
    }

    /**
     * Decode a `.pfs` binary [InputStream] into a [PrimforgeProject] under [limits].
     *
     * Delegates to [readProjectResult] and returns the decoded [PrimforgeProject].
     */
    fun readProject(
        input: InputStream,
        limits: PfsReadLimits = PfsReadLimits(),
    ): PrimforgeProject = readProjectResult(input = input, limits = limits).project

    /** Read-only legacy UTF-8 JSON `.pfs` studio plan parser retained for backward compatibility. */
    fun parse(rawJson: String, maxPrims: Int = PfsReadLimits().maxPrims): StudioPlan {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            throw StudioPlanParseException(StudioPlanParseFailure.EmptyFile)
        }
        return try {
            val root = Json.parseToJsonElement(trimmed).jsonObject
            val version = root.optionalInt("version") ?: CURRENT_SCHEMA_VERSION
            if (version != CURRENT_SCHEMA_VERSION) {
                throw StudioPlanParseException(StudioPlanParseFailure.UnsupportedSchemaVersion(version, CURRENT_SCHEMA_VERSION))
            }
            val planName = root.optionalString("name")?.trim().orEmpty().ifBlank { "Studio Plan" }
            val primArray = root.optionalArray("prims") ?: JsonArray(emptyList())
            if (primArray.size > maxPrims) {
                throw StudioPlanParseException(StudioPlanParseFailure.PrimLimitExceeded(primArray.size, maxPrims))
            }
            val prims = primArray.mapIndexed { idx, el ->
                parsePrim(el.jsonObject, idx)
            }
            val rootIndex = root.optionalInt("rootIndex") ?: 0
            if (prims.isNotEmpty() && rootIndex !in prims.indices) {
                throw StudioPlanParseException(
                    StudioPlanParseFailure.RootIndexOutOfRange(
                        rootIndex = rootIndex,
                        primCount = prims.size,
                    ),
                )
            }
            val localTextures = root.optionalArray("localTextures")?.map { el ->
                parseLocalTexture(el.jsonObject)
            }.orEmpty()
            StudioPlan(
                name = planName,
                prims = prims,
                rootIndex = if (prims.isEmpty()) 0 else rootIndex,
                localTextures = localTextures,
            )
        } catch (e: StudioPlanParseException) {
            throw e
        } catch (e: Exception) {
            throw StudioPlanParseException(StudioPlanParseFailure.InvalidJson, e)
        }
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
        val name = obj.optionalString("name")?.take(63)?.ifBlank { "Prim ${index + 1}" }
            ?: "Prim ${index + 1}"
        val description = obj.optionalString("description")?.take(127).orEmpty()
        val params = obj.optionalObject("params")?.let(::parsePrimParams) ?: PrimParams()
        val presetName = obj.optionalString("preset")
        val preset = PrimPreset.entries.firstOrNull { it.name.equals(presetName, ignoreCase = true) }
            ?: inferPrimPreset(params)
        val positionOffset = obj.optionalArray("positionOffset")?.let(::parseVec3) ?: Vec3.ZERO
        val rotation = obj.optionalArray("rotation")?.let(::parseQuat) ?: Quat.IDENTITY
        val scale = obj.optionalArray("scale")?.let(::parseVec3) ?: Vec3(0.5f, 0.5f, 0.5f)
        val flags = obj.optionalObject("flags")?.let { f ->
            StudioPlanFlags(
                usePhysics = f.optionalBoolean("usePhysics") ?: false,
                isTemporary = f.optionalBoolean("isTemporary") ?: false,
                isPhantom = f.optionalBoolean("isPhantom") ?: false,
                castShadows = f.optionalBoolean("castShadows") ?: false,
            )
        } ?: StudioPlanFlags()
        val light = obj.optionalObject("light")?.let { l ->
            LightParams(
                colorR = l.optionalFloat("colorR") ?: 1f,
                colorG = l.optionalFloat("colorG") ?: 1f,
                colorB = l.optionalFloat("colorB") ?: 1f,
                intensity = l.optionalFloat("intensity") ?: 1f,
                radius = l.optionalFloat("radius") ?: 10f,
                falloff = l.optionalFloat("falloff") ?: 0.75f,
                cutoff = l.optionalFloat("cutoff") ?: 0f,
            )
        }
        val lightImage = obj.optionalObject("lightImage")?.let { li ->
            val texId = parseUuid(li.optionalString("texture")) ?: Llsd.NIL_UUID
            LightImageParams(
                texture = texId,
                fov = li.optionalFloat("fov") ?: LightImageParams.DEFAULT.fov,
                focus = li.optionalFloat("focus") ?: 0f,
                ambiance = li.optionalFloat("ambiance") ?: 0f,
            )
        }
        val flexible = obj.optionalObject("flexible")?.let { fl ->
            FlexibleParams(
                softness = fl.optionalInt("softness") ?: 2,
                gravity = fl.optionalFloat("gravity") ?: 0.3f,
                drag = fl.optionalFloat("drag") ?: 2.0f,
                wind = fl.optionalFloat("wind") ?: 0.0f,
                tension = fl.optionalFloat("tension") ?: 1.0f,
                force = fl.optionalArray("force")?.let(::parseVec3) ?: Vec3.ZERO,
            )
        }
        val textures = obj.optionalObject("textures")?.let(::parseTextureEntry)
        val sculpt = obj.optionalObject("sculpt")?.let { sc ->
            parseUuid(sc.optionalString("assetId"))?.let { assetId ->
                SculptInfo(
                    assetId = assetId,
                    type = sc.optionalInt("type") ?: 1,
                )
            }
        }
        val physicsData = obj.optionalObject("physicsData")?.let { pd ->
            ObjectPhysicsData(
                physicsShapeType = pd.optionalInt("physicsShapeType") ?: ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                density = pd.optionalFloat("density") ?: ObjectPhysicsData.DEFAULT_DENSITY,
                friction = pd.optionalFloat("friction") ?: ObjectPhysicsData.DEFAULT_FRICTION,
                restitution = pd.optionalFloat("restitution") ?: ObjectPhysicsData.DEFAULT_RESTITUTION,
                gravityMultiplier = pd.optionalFloat("gravityMultiplier") ?: ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER,
            )
        }
        val materialIds = obj.optionalArray("materialIds")?.mapNotNull { el ->
            if (el is JsonNull) null else parseUuid(el.jsonPrimitive.contentOrNull)
        }.orEmpty()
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
            sculpt = sculpt,
            physicsData = physicsData,
            materialIds = materialIds,
        )
    }

    private fun parsePrimParams(obj: JsonObject): PrimParams = PrimParams(
        pathCurve = obj.optionalInt("pathCurve") ?: 0x10,
        profileCurve = obj.optionalInt("profileCurve") ?: 1,
        pathBegin = obj.optionalFloat("pathBegin") ?: 0f,
        pathEnd = obj.optionalFloat("pathEnd") ?: 1f,
        pathScaleX = obj.optionalFloat("pathScaleX") ?: 1f,
        pathScaleY = obj.optionalFloat("pathScaleY") ?: 1f,
        shearX = obj.optionalFloat("shearX") ?: 0f,
        shearY = obj.optionalFloat("shearY") ?: 0f,
        twist = obj.optionalFloat("twist") ?: 0f,
        twistBegin = obj.optionalFloat("twistBegin") ?: 0f,
        radiusOffset = obj.optionalFloat("radiusOffset") ?: 0f,
        taperX = obj.optionalFloat("taperX") ?: 0f,
        taperY = obj.optionalFloat("taperY") ?: 0f,
        revolutions = obj.optionalFloat("revolutions") ?: 1f,
        skew = obj.optionalFloat("skew") ?: 0f,
        profileBegin = obj.optionalFloat("profileBegin") ?: 0f,
        profileEnd = obj.optionalFloat("profileEnd") ?: 1f,
        profileHollow = obj.optionalFloat("profileHollow") ?: 0f,
    )

    private fun parseTextureEntry(obj: JsonObject): TextureEntry {
        val defaultFace = obj.optionalObject("default")?.let(::parseFaceAppearance)
            ?: FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
        val faces = LinkedHashMap<Int, FaceAppearance>()
        obj.optionalObject("faces")?.forEach { (key, value) ->
            val idx = key.toIntOrNull()
            if (idx != null && idx >= 0) {
                faces[idx] = parseFaceAppearance(value.jsonObject)
            }
        }
        return TextureEntry(default = defaultFace, faces = faces)
    }

    private fun parseFaceAppearance(obj: JsonObject): FaceAppearance {
        val textureId = parseUuid(obj.optionalString("textureId")) ?: FaceAppearance.BLANK_ID
        val colorArr = obj.optionalArray("color")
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
            repeatU = obj.optionalFloat("repeatU") ?: 1f,
            repeatV = obj.optionalFloat("repeatV") ?: 1f,
            glow = obj.optionalFloat("glow") ?: 0f,
            offsetU = obj.optionalFloat("offsetU") ?: 0f,
            offsetV = obj.optionalFloat("offsetV") ?: 0f,
            rotation = obj.optionalFloat("rotation") ?: 0f,
            fullbright = obj.optionalBoolean("fullbright") ?: false,
            materialId = parseUuid(obj.optionalString("materialId")) ?: FaceAppearance.NULL_ID,
            bumpiness = obj.optionalInt("bumpiness") ?: 0,
            shininess = obj.optionalInt("shininess") ?: 0,
            texGen = obj.optionalInt("texGen") ?: FaceAppearance.TEX_GEN_DEFAULT,
            hasMedia = obj.optionalBoolean("hasMedia") ?: false,
            mediaReservedFlags = obj.optionalInt("mediaReservedFlags") ?: 0,
        )
    }

    private fun parseLocalTexture(obj: JsonObject): StudioPlanLocalTexture {
        val id = parseUuid(obj.optionalString("localTextureId"))
            ?: throw StudioPlanParseException(StudioPlanParseFailure.InvalidLocalTextureId)
        val name = obj.optionalString("name")?.trim().orEmpty().ifBlank { "Studio Texture" }
        val encoded = obj.optionalString("imageBytesBase64").orEmpty()
        val bytes = if (encoded.isBlank()) {
            ByteArray(0)
        } else {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(encoded)
        }
        return StudioPlanLocalTexture(localTextureId = id, name = name, imageBytes = bytes)
    }

    private fun parseVec3(arr: JsonArray): Vec3 {
        val x = arr.getOrNull(0)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 0f
        val y = arr.getOrNull(1)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 0f
        val z = arr.getOrNull(2)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 0f
        return Vec3(x, y, z)
    }

    private fun parseQuat(arr: JsonArray): Quat {
        val x = arr.getOrNull(0)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 0f
        val y = arr.getOrNull(1)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 0f
        val z = arr.getOrNull(2)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 0f
        val w = arr.getOrNull(3)?.nonNullElement()?.jsonPrimitive?.floatOrNull ?: 1f
        return Quat(x, y, z, w).normalized()
    }

    private fun JsonElement.nonNullElement(): JsonElement? = takeUnless { it is JsonNull }

    private fun JsonObject.optionalObject(key: String): JsonObject? = this[key]?.nonNullElement()?.jsonObject

    private fun JsonObject.optionalArray(key: String): JsonArray? = this[key]?.nonNullElement()?.jsonArray

    private fun JsonObject.optionalString(key: String): String? = this[key]?.nonNullElement()?.jsonPrimitive?.contentOrNull

    private fun JsonObject.optionalInt(key: String): Int? = this[key]?.nonNullElement()?.jsonPrimitive?.intOrNull

    private fun JsonObject.optionalFloat(key: String): Float? = this[key]?.nonNullElement()?.jsonPrimitive?.floatOrNull

    private fun JsonObject.optionalBoolean(key: String): Boolean? = this[key]?.nonNullElement()?.jsonPrimitive?.booleanOrNull

    private fun parseUuid(raw: String?): UUID? = if (raw.isNullOrBlank()) {
        null
    } else {
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
    }
}
