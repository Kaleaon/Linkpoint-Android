package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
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
