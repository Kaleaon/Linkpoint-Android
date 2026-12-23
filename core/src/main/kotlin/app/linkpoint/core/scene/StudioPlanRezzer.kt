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
import app.linkpoint.core.model.UploadedAssetResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.UUID

/** Physics and rendering flags applied to a rezzed prim via `ObjectFlagUpdate`. */
data class StudioPlanFlags(
    val usePhysics: Boolean = false,
    val isTemporary: Boolean = false,
    val isPhantom: Boolean = false,
    val castShadows: Boolean = false,
)

/** Embedded local texture payload inside a `.pfs` studio plan. */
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

/** Single prim definition inside a locally authored `.pfs` PrimForge Studio plan. */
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
)

/** Locally authored `.pfs` PrimForge Studio plan ready to stream to a connected parcel. */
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
                    seen += te.default.textureId
                }
                for (faceIdx in te.explicitFaces) {
                    val faceTex = te.face(faceIdx).textureId
                    if (LocalTextureRegistry.isLocalTextureId(faceTex)) {
                        seen += faceTex
                    }
                }
            }
            prim.lightImage?.texture?.let { spotlightTex ->
                if (LocalTextureRegistry.isLocalTextureId(spotlightTex)) {
                    seen += spotlightTex
                }
            }
        }
        return seen.toList()
    }
}

/** Typed validation and parse failure reasons emitted by [StudioPlanCodec]. */
sealed interface StudioPlanParseFailure {
    data object EmptyFile : StudioPlanParseFailure
    data object InvalidJson : StudioPlanParseFailure
    data class UnsupportedSchemaVersion(val version: Int, val expectedVersion: Int) : StudioPlanParseFailure
    data class RootIndexOutOfRange(val rootIndex: Int, val primCount: Int) : StudioPlanParseFailure
    data object InvalidLocalTextureId : StudioPlanParseFailure
}

/**
 * [IllegalArgumentException] carrying a typed [StudioPlanParseFailure] so UI layers can render
 * localized parse diagnostics without relying on raw English exception messages.
 */
class StudioPlanParseException(
    val failure: StudioPlanParseFailure,
    cause: Throwable? = null,
) : IllegalArgumentException(failure.toString(), cause)

/** JSON codec for `.pfs` (PrimForge Studio) plan files. */
object StudioPlanCodec {
    const val CURRENT_SCHEMA_VERSION: Int = 1

    /** Maximum `.pfs` studio plan payload size accepted when importing from SAF (16 MiB). */
    const val MAX_PLAN_BYTES: Long = 16L * 1024L * 1024L

    private val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    /** Parse a UTF-8 JSON `.pfs` studio plan payload. */
    fun parse(rawJson: String): StudioPlan {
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
            throw StudioPlanParseException(
                StudioPlanParseFailure.UnsupportedSchemaVersion(
                    version = version,
                    expectedVersion = CURRENT_SCHEMA_VERSION,
                ),
            )
        }
        val planName = root["name"]?.jsonPrimitive?.content?.trim().orEmpty().ifBlank { "Studio Plan" }
        val primArray = root["prims"]?.jsonArray ?: JsonArray(emptyList())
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

    /** Encode a [StudioPlan] into canonical `.pfs` JSON text. */
    fun encode(plan: StudioPlan): String {
        val obj = buildJsonObject {
            put("version", CURRENT_SCHEMA_VERSION)
            put("name", plan.name)
            put("rootIndex", plan.rootIndex)
            put(
                "prims",
                buildJsonArray {
                    for (prim in plan.prims) {
                        add(encodePrim(prim))
                    }
                },
            )
            if (plan.localTextures.isNotEmpty()) {
                put(
                    "localTextures",
                    buildJsonArray {
                        for (tex in plan.localTextures) {
                            add(
                                buildJsonObject {
                                    put("localTextureId", tex.localTextureId.toString())
                                    put("name", tex.name)
                                    put("imageBytesBase64", Base64.getEncoder().encodeToString(tex.imageBytes))
                                },
                            )
                        }
                    },
                )
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj)
    }

    private fun parsePrim(obj: JsonObject, index: Int): StudioPlanPrim {
        val name = obj["name"]?.jsonPrimitive?.content?.take(63)?.ifBlank { "Prim ${index + 1}" }
            ?: "Prim ${index + 1}"
        val description = obj["description"]?.jsonPrimitive?.content?.take(127).orEmpty()
        val params = obj["params"]?.jsonObject?.let(::parsePrimParams) ?: PrimParams()
        val presetName = obj["preset"]?.jsonPrimitive?.content
        val preset = PrimPreset.entries.firstOrNull { it.name.equals(presetName, ignoreCase = true) }
            ?: inferPreset(params)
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
        val bytes = if (encoded.isBlank()) ByteArray(0) else Base64.getDecoder().decode(encoded)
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

    private fun inferPreset(params: PrimParams): PrimPreset {
        val profile = params.profileCurve and 0x0F
        return PrimPreset.entries.firstOrNull {
            it.pathCurve == params.pathCurve && it.profileCurve == profile
        } ?: PrimPreset.BOX
    }

    private fun encodePrim(prim: StudioPlanPrim): JsonObject = buildJsonObject {
        put("name", prim.name)
        put("description", prim.description)
        put("preset", prim.preset.name)
        put("params", encodePrimParams(prim.params))
        put("positionOffset", encodeVec3(prim.positionOffset))
        put("rotation", encodeQuat(prim.rotation))
        put("scale", encodeVec3(prim.scale))
        put(
            "flags",
            buildJsonObject {
                put("usePhysics", prim.flags.usePhysics)
                put("isTemporary", prim.flags.isTemporary)
                put("isPhantom", prim.flags.isPhantom)
                put("castShadows", prim.flags.castShadows)
            },
        )
        prim.light?.let { l ->
            put(
                "light",
                buildJsonObject {
                    put("colorR", l.colorR)
                    put("colorG", l.colorG)
                    put("colorB", l.colorB)
                    put("intensity", l.intensity)
                    put("radius", l.radius)
                    put("falloff", l.falloff)
                    put("cutoff", l.cutoff)
                },
            )
        }
        prim.lightImage?.let { li ->
            put(
                "lightImage",
                buildJsonObject {
                    put("texture", li.texture.toString())
                    put("fov", li.fov)
                    put("focus", li.focus)
                    put("ambiance", li.ambiance)
                },
            )
        }
        prim.flexible?.let { fl ->
            put(
                "flexible",
                buildJsonObject {
                    put("softness", fl.softness)
                    put("gravity", fl.gravity)
                    put("drag", fl.drag)
                    put("wind", fl.wind)
                    put("tension", fl.tension)
                    put("force", encodeVec3(fl.force))
                },
            )
        }
        prim.textures?.let { te ->
            put("textures", encodeTextureEntry(te))
        }
    }

    private fun encodePrimParams(p: PrimParams): JsonObject = buildJsonObject {
        put("pathCurve", p.pathCurve)
        put("profileCurve", p.profileCurve)
        put("pathBegin", p.pathBegin)
        put("pathEnd", p.pathEnd)
        put("pathScaleX", p.pathScaleX)
        put("pathScaleY", p.pathScaleY)
        put("shearX", p.shearX)
        put("shearY", p.shearY)
        put("twist", p.twist)
        put("twistBegin", p.twistBegin)
        put("radiusOffset", p.radiusOffset)
        put("taperX", p.taperX)
        put("taperY", p.taperY)
        put("revolutions", p.revolutions)
        put("skew", p.skew)
        put("profileBegin", p.profileBegin)
        put("profileEnd", p.profileEnd)
        put("profileHollow", p.profileHollow)
    }

    private fun encodeTextureEntry(te: TextureEntry): JsonObject = buildJsonObject {
        put("default", encodeFaceAppearance(te.default))
        if (te.explicitFaces.isNotEmpty()) {
            put(
                "faces",
                buildJsonObject {
                    for (idx in te.explicitFaces.sorted()) {
                        put(idx.toString(), encodeFaceAppearance(te.face(idx)))
                    }
                },
            )
        }
    }

    private fun encodeFaceAppearance(f: FaceAppearance): JsonObject = buildJsonObject {
        put("textureId", f.textureId.toString())
        put(
            "color",
            buildJsonArray {
                for (i in 0 until 4) {
                    add(JsonPrimitive(f.color.getOrNull(i) ?: 1f))
                }
            },
        )
        put("repeatU", f.repeatU)
        put("repeatV", f.repeatV)
        put("glow", f.glow)
        put("offsetU", f.offsetU)
        put("offsetV", f.offsetV)
        put("rotation", f.rotation)
        put("fullbright", f.fullbright)
        put("materialId", f.materialId.toString())
        put("bumpiness", f.bumpiness)
        put("shininess", f.shininess)
        put("texGen", f.texGen)
        put("hasMedia", f.hasMedia)
        put("mediaReservedFlags", f.mediaReservedFlags)
    }

    private fun encodeVec3(v: Vec3): JsonArray = buildJsonArray {
        add(JsonPrimitive(v.x))
        add(JsonPrimitive(v.y))
        add(JsonPrimitive(v.z))
    }

    private fun encodeQuat(q: Quat): JsonArray = buildJsonArray {
        add(JsonPrimitive(q.x))
        add(JsonPrimitive(q.y))
        add(JsonPrimitive(q.z))
        add(JsonPrimitive(q.w))
    }
}

/** Reasons why a `.pfs` studio plan cannot be rezzed in the current parcel right now. */
sealed interface StudioPlanPreflightBlocker {
    data object NotConnected : StudioPlanPreflightBlocker
    data object RlvaRezRestricted : StudioPlanPreflightBlocker
    data object EmptyPlan : StudioPlanPreflightBlocker
    data object ParcelUnavailable : StudioPlanPreflightBlocker
    data object ParcelCreateDenied : StudioPlanPreflightBlocker
    data class InsufficientPrimCapacity(val required: Int, val available: Int) : StudioPlanPreflightBlocker
}

/** Result of evaluating parcel permissions, prim capacity, and advisory Land Impact before rezzing a [StudioPlan]. */
data class StudioPlanPreflightResult(
    val parcelName: String?,
    val canCreateObjects: Boolean,
    val remainingPrims: Int?,
    val requiredPrims: Int,
    val blockers: List<StudioPlanPreflightBlocker>,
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
 * Evaluate whether [plan] can be rezzed in [parcel] under standard Second Life / OpenSim parcel
 * creation permissions (`ParcelFlags.CREATE_OBJECTS`, `ParcelFlags.CREATE_GROUP_OBJECTS`,
 * direct parcel ownership, and `ParcelGroupPowers.LAND_ALLOW_CREATE`) plus remaining prim capacity
 * (`maxPrims - totalPrims`), and attach parametric advisory Land Impact and optional offline
 * target parcel budget evaluation. Group-based creation permissions require the matching parcel
 * group to be active (`activeGroupId`) because `ObjectAdd` sends only the active group tag.
 */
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
): StudioPlanPreflightResult {
    val blockers = ArrayList<StudioPlanPreflightBlocker>()
    val requiredPrims = plan.prims.size
    val advisoryLandImpact = OfflineLandImpactEstimator.estimateStudioPlan(plan)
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
    if (requiredPrims <= 0) {
        blockers += StudioPlanPreflightBlocker.EmptyPlan
    }

    if (parcel == null || parcel.localId < 0) {
        blockers += StudioPlanPreflightBlocker.ParcelUnavailable
        return StudioPlanPreflightResult(
            parcelName = null,
            canCreateObjects = false,
            remainingPrims = null,
            requiredPrims = requiredPrims,
            blockers = blockers,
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
    if (!canCreate) {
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
        advisoryLandImpact = advisoryLandImpact,
        offlineBudgetEvaluation = offlineBudgetEvaluation,
    )
}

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

/** Fee quote summary for local textures referenced by a [StudioPlan]. */
data class StudioPlanTextureQuoteSummary(
    val quotesByLocalId: Map<UUID, AssetUploadQuote>,
    val totalUploadPrice: Int,
    val missingPayloadIds: List<UUID>,
)

/** High-level execution stage emitted during live streaming of a [StudioPlan]. */
enum class StudioPlanRezPhase {
    PREFLIGHT,
    UPLOADING_TEXTURES,
    REZZING_PRIMS,
    LINKING,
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
)

/** Typed reasons why streaming a [StudioPlan] was interrupted by a disconnect. */
sealed interface StudioPlanRezInterruptionReason {
    data class DisconnectedBeforeTextureUpload(val textureIndex: Int, val totalTextures: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedAfterRezzingPrims(val rezzedCount: Int, val totalPrims: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedAwaitingObjectUpdate(val primName: String) : StudioPlanRezInterruptionReason
    data class DisconnectedAfterRezzingPrim(val primName: String) : StudioPlanRezInterruptionReason
    data class DisconnectedBeforeLinking(val rezzedCount: Int) : StudioPlanRezInterruptionReason
    data object ConnectionLost : StudioPlanRezInterruptionReason
}

/** Typed reasons why streaming a [StudioPlan] failed while connected. */
sealed interface StudioPlanRezFailureReason {
    data class RezBlockedBySession(val primName: String) : StudioPlanRezFailureReason
    data class ObjectUpdateTimedOut(val primName: String) : StudioPlanRezFailureReason
    data object UnexpectedError : StudioPlanRezFailureReason
}

/** Terminal outcome of running [StudioPlanRezCoordinator.rezPlan]. */
sealed interface StudioPlanRezOutcome {
    data class Completed(
        val rezzedCount: Int,
        val linked: Boolean,
        val uploadedTexturesCount: Int,
        val localIds: List<Long>,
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
 * [ViewerSession]'s existing public live-build and upload APIs via [ViewerSessionStudioPlanAdapter].
 */
interface StudioPlanRezSession {
    val state: StateFlow<ConnectionState>
    val parcel: StateFlow<ParcelInfo?>
    val agentPosition: StateFlow<Vec3?>
    val selfId: UUID?
    val activeGroupId: StateFlow<UUID?>
    val groups: StateFlow<List<GroupInfo>>
    val rlvaAllowsRez: Boolean
    val localTextures: LocalTextureRegistry
    val scene: SceneStore
    val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>>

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

    fun rezPrim(preset: PrimPreset, addFlags: Long = 0L): Vec3?
    fun inspectObject(localId: Long)
    fun deselectObject(localId: Long)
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
    fun linkObjects(localIds: List<Long>)
}

/** Direct adapter from a live [ViewerSession] to [StudioPlanRezSession]. */
class ViewerSessionStudioPlanAdapter(
    private val session: ViewerSession,
) : StudioPlanRezSession {
    override val state: StateFlow<ConnectionState> get() = session.state
    override val parcel: StateFlow<ParcelInfo?> get() = session.parcel
    override val agentPosition: StateFlow<Vec3?> get() = session.agentPosition
    override val selfId: UUID? get() = session.selfId
    override val activeGroupId: StateFlow<UUID?> get() = session.activeGroupId
    override val groups: StateFlow<List<GroupInfo>> get() = session.groups
    override val rlvaAllowsRez: Boolean get() = session.rlva.canRez()
    override val localTextures: LocalTextureRegistry get() = session.localTextures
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

    override fun linkObjects(localIds: List<Long>) = session.linkObjects(localIds)
}

/**
 * Connected one-shot streaming coordinator for `.pfs` studio plans.
 *
 * Streams prims sequentially through [StudioPlanRezSession], uploads and promotes optional local
 * textures via `NewFileAgentInventory` + [LocalTextureRegistry.promoteTexture], sanitizes all
 * outgoing `TextureEntry` payloads via [LocalTextureRegistry.sanitizeForSimulator], links multi-prim
 * builds with the root prim first, and halts cleanly on cancellation or mid-stream disconnect.
 */
class StudioPlanRezCoordinator(
    private val session: StudioPlanRezSession,
    private val rezObjectTimeoutMs: Long = DEFAULT_REZ_OBJECT_TIMEOUT_MS,
) {
    /** Evaluate current parcel eligibility and remaining prim capacity for [plan]. */
    fun evaluatePreflight(plan: StudioPlan): StudioPlanPreflightResult = evaluateStudioPlanPreflight(
        connectionState = session.state.value,
        parcel = session.parcel.value,
        selfId = session.selfId,
        activeGroupId = session.activeGroupId.value,
        groups = session.groups.value,
        rlvaAllowsRez = session.rlvaAllowsRez,
        plan = plan,
    )

    /**
     * Request server upload fee quotes for all uploadable synthetic local textures referenced by [plan].
     * No texture bytes are uploaded and no L$ is charged during quoting.
     */
    suspend fun quoteLocalTextureUploads(plan: StudioPlan): StudioPlanTextureQuoteSummary {
        val referenced = plan.referencedLocalTextureIds()
        if (referenced.isEmpty()) {
            return StudioPlanTextureQuoteSummary(
                quotesByLocalId = emptyMap(),
                totalUploadPrice = 0,
                missingPayloadIds = emptyList(),
            )
        }
        val embeddedById = plan.localTextures.associateBy { it.localTextureId }
        val quotes = LinkedHashMap<UUID, AssetUploadQuote>()
        val missing = ArrayList<UUID>()
        var totalPrice = 0
        for (localTexId in referenced) {
            currentCoroutineContext().ensureActive()
            val payload = resolveLocalTexturePayload(localTexId, embeddedById)
            if (payload == null) {
                missing += localTexId
                continue
            }
            val quote = session.requestTextureUploadQuote(
                name = payload.name,
                description = "Uploaded from ${plan.name}",
            )
            quotes[localTexId] = quote
            totalPrice += quote.uploadPrice
        }
        return StudioPlanTextureQuoteSummary(
            quotesByLocalId = quotes,
            totalUploadPrice = totalPrice,
            missingPayloadIds = missing,
        )
    }

    /**
     * Stream [plan] sequentially to the currently connected parcel.
     *
     * Never transmits synthetic local texture UUIDs over the wire. Halts immediately on coroutine
     * cancellation or disconnect and reports how many prims were already rezzed in-world.
     */
    suspend fun rezPlan(
        plan: StudioPlan,
        uploadLocalTextures: Boolean = true,
        prequotedUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        anchorOverride: Vec3? = null,
        onProgress: (StudioPlanRezProgress) -> Unit = {},
    ): StudioPlanRezOutcome {
        val preflight = evaluatePreflight(plan)
        if (!preflight.canRez) {
            return StudioPlanRezOutcome.Blocked(preflight)
        }

        val referencedLocalIds = plan.referencedLocalTextureIds()
        val embeddedById = plan.localTextures.associateBy { it.localTextureId }
        val uploadQueue = if (uploadLocalTextures) {
            referencedLocalIds.mapNotNull { id -> resolveLocalTexturePayload(id, embeddedById) }
        } else {
            emptyList()
        }

        val totalSteps = uploadQueue.size + plan.prims.size + if (plan.prims.size >= 2) 1 else 0
        var completedSteps = 0
        var uploadedTexturesCount = 0
        val promotedTextureMap = LinkedHashMap<UUID, UUID>()
        val rezzedLocalIds = ArrayList<Long>(plan.prims.size)

        return try {
            // Phase 1: Optional local texture upload & in-memory promotion.
            for ((index, payload) in uploadQueue.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedLocalIds.size,
                        localIds = rezzedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeTextureUpload(
                            textureIndex = index + 1,
                            totalTextures = uploadQueue.size,
                        ),
                    )
                }
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.UPLOADING_TEXTURES,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedLocalIds.size,
                        totalPrimsCount = plan.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = uploadQueue.size,
                        activeLabel = payload.name,
                    ),
                )
                val uploaded = session.uploadTexture(
                    name = payload.name,
                    imageBytes = payload.imageBytes,
                    description = "Uploaded from ${plan.name}",
                    quote = prequotedUploads[payload.localTextureId],
                )
                val _ = session.localTextures.promoteTexture(
                    localTextureId = payload.localTextureId,
                    serverAssetId = uploaded.assetId,
                )
                promotedTextureMap[payload.localTextureId] = uploaded.assetId
                uploadedTexturesCount += 1
                completedSteps += 1
            }

            // Compute base rez anchor near the avatar (2m ahead defaults if no override).
            val basePos = anchorOverride ?: session.agentPosition.value ?: Vec3(128f, 128f, 30f)
            val knownLocalIds = HashSet<Long>()
            session.scene.forEachObject { obj -> knownLocalIds += obj.localId }

            // Phase 2: Sequential prim streaming.
            for ((index, prim) in plan.prims.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedLocalIds.size,
                        localIds = rezzedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                            rezzedCount = rezzedLocalIds.size,
                            totalPrims = plan.prims.size,
                        ),
                    )
                }
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.REZZING_PRIMS,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedLocalIds.size,
                        totalPrimsCount = plan.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = uploadQueue.size,
                        activeLabel = prim.name,
                    ),
                )

                val rezTarget = session.rezPrim(
                    preset = prim.preset,
                    addFlags = SimObject.FLAGS_CREATE_SELECTED,
                ) ?: return StudioPlanRezOutcome.Failed(
                    rezzedCount = rezzedLocalIds.size,
                    localIds = rezzedLocalIds.toList(),
                    failureReason = StudioPlanRezFailureReason.RezBlockedBySession(primName = prim.name),
                )

                val matched = awaitNextRezzedPrim(
                    knownLocalIds = knownLocalIds,
                    rezTarget = rezTarget,
                    preset = prim.preset,
                ) ?: return if (session.state.value != ConnectionState.CONNECTED) {
                    StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedLocalIds.size,
                        localIds = rezzedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate(
                            primName = prim.name,
                        ),
                    )
                } else {
                    StudioPlanRezOutcome.Failed(
                        rezzedCount = rezzedLocalIds.size,
                        localIds = rezzedLocalIds.toList(),
                        failureReason = StudioPlanRezFailureReason.ObjectUpdateTimedOut(primName = prim.name),
                    )
                }

                val assignedLocalId = matched.localId
                knownLocalIds += assignedLocalId
                rezzedLocalIds += assignedLocalId

                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedLocalIds.size,
                        localIds = rezzedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim(
                            primName = prim.name,
                        ),
                    )
                }

                // Apply shape, transform, metadata, flags, features, and sanitized textures in order.
                session.updateObjectShape(assignedLocalId, prim.params)
                val targetPosition = Vec3(
                    x = (basePos.x + prim.positionOffset.x).coerceIn(0f, 256f),
                    y = (basePos.y + prim.positionOffset.y).coerceIn(0f, 256f),
                    z = (basePos.z + prim.positionOffset.z).coerceIn(0f, 4096f),
                )
                session.editObjectTransform(
                    localId = assignedLocalId,
                    position = targetPosition,
                    rotationXyz = prim.rotation.toPackedXyz(),
                    scale = prim.scale,
                )
                session.renameObject(assignedLocalId, prim.name, prim.description)
                session.updateObjectFlags(
                    localId = assignedLocalId,
                    usePhysics = prim.flags.usePhysics,
                    isTemporary = prim.flags.isTemporary,
                    isPhantom = prim.flags.isPhantom,
                    castShadows = prim.flags.castShadows,
                )
                prim.light?.let { light ->
                    session.updateObjectLight(assignedLocalId, light)
                }
                prim.lightImage?.let { lightImage ->
                    val resolvedTex = resolveTextureUuidForWire(lightImage.texture, promotedTextureMap)
                    val safeLightImage = lightImage.copy(texture = resolvedTex)
                    if (safeLightImage.isSpotlight) {
                        session.updateObjectLightImage(assignedLocalId, safeLightImage)
                    }
                }
                prim.flexible?.let { flexible ->
                    session.updateObjectFlexible(assignedLocalId, flexible)
                }
                prim.textures?.let { rawTe ->
                    val resolvedTe = applyPromotedTextures(rawTe, promotedTextureMap)
                    val sanitizedTe = session.localTextures.sanitizeForSimulator(assignedLocalId, resolvedTe)
                    session.updateObjectTextureEntry(assignedLocalId, sanitizedTe)
                }
                if (matched.needsDeselect) {
                    session.deselectObject(assignedLocalId)
                }

                completedSteps += 1
            }

            // Phase 3: Link multi-prim plan with root prim first.
            var linked = false
            if (rezzedLocalIds.size >= 2) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedLocalIds.size,
                        localIds = rezzedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedLocalIds.size,
                        ),
                    )
                }
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.LINKING,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedLocalIds.size,
                        totalPrimsCount = plan.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = uploadQueue.size,
                        activeLabel = plan.name,
                    ),
                )
                val rootIdx = plan.rootIndex.coerceIn(0, rezzedLocalIds.lastIndex)
                val rootFirstIds = buildRootFirstLinkOrder(rezzedLocalIds, rootIdx)
                session.linkObjects(rootFirstIds)
                linked = true
            }

            StudioPlanRezOutcome.Completed(
                rezzedCount = rezzedLocalIds.size,
                linked = linked,
                uploadedTexturesCount = uploadedTexturesCount,
                localIds = rezzedLocalIds.toList(),
            )
        } catch (_: CancellationException) {
            StudioPlanRezOutcome.Cancelled(
                rezzedCount = rezzedLocalIds.size,
                localIds = rezzedLocalIds.toList(),
            )
        } catch (e: Exception) {
            if (session.state.value != ConnectionState.CONNECTED) {
                StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedLocalIds.size,
                    localIds = rezzedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    cause = e,
                )
            } else {
                StudioPlanRezOutcome.Failed(
                    rezzedCount = rezzedLocalIds.size,
                    localIds = rezzedLocalIds.toList(),
                    failureReason = StudioPlanRezFailureReason.UnexpectedError,
                    cause = e,
                )
            }
        }
    }

    private fun resolveLocalTexturePayload(
        localTexId: UUID,
        embeddedById: Map<UUID, StudioPlanLocalTexture>,
    ): StudioPlanLocalTexture? {
        embeddedById[localTexId]?.takeIf { it.imageBytes.isNotEmpty() }?.let { return it }
        val entry = session.localTextures.get(localTexId) ?: return null
        if (entry.pngBytes.isEmpty()) return null
        return StudioPlanLocalTexture(
            localTextureId = localTexId,
            name = entry.displayName.ifBlank { "Studio Texture" },
            imageBytes = entry.pngBytes,
        )
    }

    private data class MatchedRezzedPrim(
        val localId: Long,
        val needsDeselect: Boolean,
    )

    private suspend fun awaitNextRezzedPrim(
        knownLocalIds: Set<Long>,
        rezTarget: Vec3,
        preset: PrimPreset,
    ): MatchedRezzedPrim? {
        val inspectedLocalIds = HashSet<Long>()
        findMatchingRezzedPrim(
            knownLocalIds = knownLocalIds,
            rezTarget = rezTarget,
            preset = preset,
            objectProperties = session.objectProperties.value,
            inspectedLocalIds = inspectedLocalIds,
        )?.let { return it }
        return try {
            withTimeout(rezObjectTimeoutMs) {
                var matched: MatchedRezzedPrim? = null
                val _ = combine(
                    session.state,
                    session.scene.structuralRevision,
                    session.objectProperties,
                ) { connState, _, props ->
                    connState to props
                }.first { (connState, props) ->
                    if (connState != ConnectionState.CONNECTED) {
                        true
                    } else {
                        matched = findMatchingRezzedPrim(
                            knownLocalIds = knownLocalIds,
                            rezTarget = rezTarget,
                            preset = preset,
                            objectProperties = props,
                            inspectedLocalIds = inspectedLocalIds,
                        )
                        matched != null
                    }
                }
                matched
            }
        } catch (_: TimeoutCancellationException) {
            null
        }
    }

    private fun findMatchingRezzedPrim(
        knownLocalIds: Set<Long>,
        rezTarget: Vec3,
        preset: PrimPreset,
        objectProperties: Map<UUID, ObjectPropertiesInfo>,
        inspectedLocalIds: MutableSet<Long>,
    ): MatchedRezzedPrim? {
        val selfId = session.selfId
        val maxDistSq = REZ_MATCH_RADIUS_METERS * REZ_MATCH_RADIUS_METERS

        var bestCreateSelected: SimObject? = null
        var bestCreateSelectedDistSq = Float.POSITIVE_INFINITY
        val nearbyUnknownOwner = ArrayList<SimObject>()
        var bestFallback: SimObject? = null
        var bestFallbackDistSq = Float.POSITIVE_INFINITY

        session.scene.forEachObject { obj ->
            if (
                obj.pcode != PCode.PRIM ||
                obj.parentId != 0L ||
                obj.attachmentPoint != 0 ||
                obj.localId in knownLocalIds
            ) {
                return@forEachObject
            }
            val distSq = distanceSquared(obj.position, rezTarget)
            if (distSq > maxDistSq) return@forEachObject

            val knownOwner = resolveKnownOwner(obj, objectProperties)
            if (knownOwner != null && knownOwner != selfId) return@forEachObject

            if ((obj.updateFlags and SimObject.FLAGS_CREATE_SELECTED) != 0L) {
                if (distSq < bestCreateSelectedDistSq) {
                    bestCreateSelected = obj
                    bestCreateSelectedDistSq = distSq
                }
                return@forEachObject
            }

            if (knownOwner == null) {
                nearbyUnknownOwner += obj
            } else if (selfId != null && knownOwner == selfId && matchesPresetShapeCurve(obj.params, preset)) {
                if (distSq < bestFallbackDistSq) {
                    bestFallback = obj
                    bestFallbackDistSq = distSq
                }
            }
        }

        bestCreateSelected?.let { matched ->
            return MatchedRezzedPrim(localId = matched.localId, needsDeselect = true)
        }
        bestFallback?.let { matched ->
            return MatchedRezzedPrim(
                localId = matched.localId,
                needsDeselect = matched.localId in inspectedLocalIds,
            )
        }

        if (selfId != null && nearbyUnknownOwner.isNotEmpty()) {
            var inspectedAny = false
            for (candidate in nearbyUnknownOwner) {
                if (inspectedLocalIds.add(candidate.localId)) {
                    session.inspectObject(candidate.localId)
                    inspectedAny = true
                }
            }
            if (inspectedAny) {
                val updatedProps = session.objectProperties.value
                var bestAfterInspect: SimObject? = null
                var bestAfterInspectDistSq = Float.POSITIVE_INFINITY
                for (candidate in nearbyUnknownOwner) {
                    val refreshed = session.scene.get(candidate.localId) ?: candidate
                    if (
                        refreshed.pcode != PCode.PRIM ||
                        refreshed.parentId != 0L ||
                        refreshed.attachmentPoint != 0 ||
                        refreshed.localId in knownLocalIds
                    ) {
                        continue
                    }
                    val distSq = distanceSquared(refreshed.position, rezTarget)
                    if (distSq > maxDistSq) continue
                    val knownOwner = resolveKnownOwner(refreshed, updatedProps)
                    if (knownOwner == selfId && matchesPresetShapeCurve(refreshed.params, preset)) {
                        if (distSq < bestAfterInspectDistSq) {
                            bestAfterInspect = refreshed
                            bestAfterInspectDistSq = distSq
                        }
                    }
                }
                bestAfterInspect?.let { matched ->
                    return MatchedRezzedPrim(
                        localId = matched.localId,
                        needsDeselect = matched.localId in inspectedLocalIds,
                    )
                }
            }
        }
        return null
    }

    private fun resolveKnownOwner(
        obj: SimObject,
        objectProperties: Map<UUID, ObjectPropertiesInfo>,
    ): UUID? {
        val propsOwner = obj.fullId?.let { objectProperties[it]?.ownerId }
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        val sceneOwner = obj.ownerId
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        return propsOwner ?: sceneOwner
    }

    private fun matchesPresetShapeCurve(params: PrimParams, preset: PrimPreset): Boolean = params.pathCurve == preset.pathCurve &&
        (params.profileCurve and 0x0F) == (preset.profileCurve and 0x0F)

    private fun distanceSquared(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz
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
    ): UUID {
        promotedMap[uuid]?.let { return it }
        return if (LocalTextureRegistry.isLocalTextureId(uuid)) Llsd.NIL_UUID else uuid
    }

    companion object {
        const val DEFAULT_REZ_OBJECT_TIMEOUT_MS: Long = 10_000L
        const val REZ_MATCH_RADIUS_METERS: Float = 6.0f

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
