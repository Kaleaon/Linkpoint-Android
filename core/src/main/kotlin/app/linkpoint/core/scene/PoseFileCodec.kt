package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import java.util.UUID
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2

/** Supported editable pose file formats for SAF import and export. */
enum class PoseFileFormat {
    LINKPOINT_JSON,
    FIRESTORM_XML,
}

/** Result of decoding a Linkpoint JSON or Firestorm LLSD XML pose file. */
data class DecodedPoseFile(
    val name: String?,
    val rotations: Map<String, BoneRotationDeg>,
    val positions: Map<String, BonePositionOffset>,
    val skippedBoneCount: Int = 0,
    val format: PoseFileFormat,
) {
    val activeBoneCount: Int
        get() {
            val bones = HashSet<String>(rotations.size + positions.size)
            val _ = bones.addAll(rotations.keys)
            val _ = bones.addAll(positions.keys)
            return bones.size
        }
}

/**
 * Pure-Kotlin codec for editable Avatar Poser Studio pose files:
 * - Linkpoint JSON (`PosePreset` schema)
 * - Firestorm LLSD XML (`FSFloaterPoser::savePoseToXml` / `loadPoseFromXml` schema)
 */
object PoseFileCodec {
    /** Hard 2 MiB file size ceiling to prevent UI stalls or memory spikes during SAF import. */
    const val MAX_POSE_FILE_BYTES: Long = 2L * 1024L * 1024L

    private const val RAD_TO_DEG: Double = 180.0 / PI
    private const val DEG_TO_RAD: Double = PI / 180.0

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = false
    }

    private val metadataXmlKeys: Set<String> = setOf(
        "version",
        "creator",
        "name",
        "title",
        "description",
        "comment",
        "notes",
        "date",
        "created",
        "bones",
        "joints",
        "pose",
    )

    private val knownSkeletonBones: Set<String> = buildSet {
        for ((index, joint) in AvatarRig.JOINTS.withIndex()) {
            if (!AvatarRig.isCollisionVolume(index)) {
                val _ = add(joint.name)
            }
        }
        for (group in PoseBoneGroup.entries) {
            for (joint in group.joints) {
                val _ = add(joint.boneName)
            }
        }
    }

    /** Returns true when [boneName] matches a known Second Life skeleton bone case-sensitively. */
    fun isKnownSkeletonBone(boneName: String): Boolean = boneName in knownSkeletonBones

    /** Serialize a [PosePreset] into pretty-printed Linkpoint JSON. */
    fun encodeJson(preset: PosePreset): String {
        val sanitized = preset.copy(
            rotations = preset.rotations
                .filterKeys(::isKnownSkeletonBone)
                .mapValues { it.value.clamped() }
                .filterValues { !it.isZero },
            positions = preset.positions
                .filterKeys(::isKnownSkeletonBone)
                .mapValues { (bone, pos) -> pos.clamped(BonePositionOffset.maxOffsetMetersForBone(bone)) }
                .filterValues { !it.isZero },
            builtIn = false,
        )
        return json.encodeToString(sanitized)
    }

    /**
     * Serialize rotations and positions into a Firestorm-compatible LLSD XML pose file
     * (`FSFloaterPoser::savePoseToXml` schema: Euler rotations in radians `[roll, pitch, yaw]`
     * and position offsets in meters `[x, y, z]`).
     */
    fun encodeFirestormXml(
        name: String,
        rotations: Map<String, BoneRotationDeg>,
        positions: Map<String, BonePositionOffset> = emptyMap(),
    ): String {
        val root = LinkedHashMap<String, Any>()
        root["version"] = 1
        val cleanName = name.trim().take(64)
        if (cleanName.isNotEmpty()) {
            root["name"] = cleanName
        }

        val allBones = LinkedHashSet<String>()
        for (bone in rotations.keys) {
            if (isKnownSkeletonBone(bone)) {
                val _ = allBones.add(bone)
            }
        }
        for (bone in positions.keys) {
            if (isKnownSkeletonBone(bone)) {
                val _ = allBones.add(bone)
            }
        }

        for (bone in allBones.sorted()) {
            val rot = rotations[bone]?.clamped()?.takeUnless { it.isZero }
            val pos = positions[bone]
                ?.clamped(BonePositionOffset.maxOffsetMetersForBone(bone))
                ?.takeUnless { it.isZero }
            if (rot == null && pos == null) continue

            val boneMap = LinkedHashMap<String, Any>()
            boneMap["enabled"] = true
            if (rot != null) {
                boneMap["rotation"] = listOf(
                    rot.rollDeg.toDouble() * DEG_TO_RAD,
                    rot.pitchDeg.toDouble() * DEG_TO_RAD,
                    rot.yawDeg.toDouble() * DEG_TO_RAD,
                )
            }
            if (pos != null) {
                boneMap["position"] = listOf(
                    pos.x.toDouble(),
                    pos.y.toDouble(),
                    pos.z.toDouble(),
                )
            }
            root[bone] = boneMap
        }
        return Llsd.toXml(root)
    }

    /**
     * Auto-detect and decode either a Linkpoint JSON pose file or a Firestorm LLSD XML pose file.
     * Unknown bone names and malformed bone entries are skipped gracefully without failing valid bones.
     */
    fun decode(
        raw: String,
        fallbackName: String? = null,
    ): Result<DecodedPoseFile> {
        val trimmed = raw.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pose file is empty."))
        }
        if (trimmed.toByteArray(Charsets.UTF_8).size.toLong() > MAX_POSE_FILE_BYTES) {
            return Result.failure(IllegalArgumentException("Pose file exceeds the 2 MiB size limit."))
        }
        return when {
            trimmed.startsWith("<") -> decodeFirestormXml(trimmed, fallbackName)

            trimmed.startsWith("{") || trimmed.startsWith("[") -> decodeJson(trimmed, fallbackName)

            else -> Result.failure(
                IllegalArgumentException("Unsupported pose file format. Expected a Linkpoint JSON or Firestorm XML pose file."),
            )
        }
    }

    private fun decodeJson(
        raw: String,
        fallbackName: String?,
    ): Result<DecodedPoseFile> = runCatching {
        val element = json.parseToJsonElement(raw)
        val presetObj: JsonObject = when (element) {
            is JsonObject -> element

            is JsonArray -> element.firstOrNull() as? JsonObject
                ?: throw IllegalArgumentException("JSON pose file does not contain a pose object.")

            else -> throw IllegalArgumentException("JSON pose file must be a JSON object.")
        }

        val hasPresetFields = "rotations" in presetObj || "positions" in presetObj
        if (!hasPresetFields) {
            throw IllegalArgumentException("JSON pose file is missing rotations and positions fields.")
        }

        val parsedPreset = if ("id" in presetObj && "name" in presetObj && "rotations" in presetObj) {
            json.decodeFromJsonElement<PosePreset>(presetObj)
        } else {
            val nameVal = (presetObj["name"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: cleanFallbackName(fallbackName)
                ?: "Imported Pose"
            val rots = presetObj["rotations"]?.let {
                json.decodeFromJsonElement<Map<String, BoneRotationDeg>>(it)
            }.orEmpty()
            val pos = presetObj["positions"]?.let {
                json.decodeFromJsonElement<Map<String, BonePositionOffset>>(it)
            }.orEmpty()
            PosePreset(
                id = UUID.randomUUID().toString().take(8),
                name = nameVal,
                rotations = rots,
                positions = pos,
            )
        }

        val validRotations = LinkedHashMap<String, BoneRotationDeg>()
        val validPositions = LinkedHashMap<String, BonePositionOffset>()
        val skippedBones = HashSet<String>()

        for ((bone, rot) in parsedPreset.rotations) {
            if (!isKnownSkeletonBone(bone)) {
                val _ = skippedBones.add(bone)
                continue
            }
            val clamped = rot.clamped()
            if (!clamped.isZero) {
                validRotations[bone] = clamped
            }
        }
        for ((bone, pos) in parsedPreset.positions) {
            if (!isKnownSkeletonBone(bone)) {
                val _ = skippedBones.add(bone)
                continue
            }
            val clamped = pos.clamped(BonePositionOffset.maxOffsetMetersForBone(bone))
            if (!clamped.isZero) {
                validPositions[bone] = clamped
            }
        }

        if (validRotations.isEmpty() && validPositions.isEmpty()) {
            throw IllegalArgumentException("No supported avatar bone transforms were found in this JSON pose file.")
        }

        DecodedPoseFile(
            name = parsedPreset.name.trim().takeIf { it.isNotEmpty() } ?: cleanFallbackName(fallbackName),
            rotations = validRotations,
            positions = validPositions,
            skippedBoneCount = skippedBones.size,
            format = PoseFileFormat.LINKPOINT_JSON,
        )
    }

    private fun decodeFirestormXml(
        raw: String,
        fallbackName: String?,
    ): Result<DecodedPoseFile> = runCatching {
        val parsed = Llsd.parseXml(raw)
        val rootMap = parsed as? Map<*, *>
            ?: throw IllegalArgumentException("Firestorm XML pose root must be an LLSD map.")

        val poseName = (rootMap["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: (rootMap["title"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanFallbackName(fallbackName)

        // Support both flat Firestorm root maps (bone names directly under root) and nested "bones"/"joints" maps.
        val boneContainer: Map<*, *> = (rootMap["bones"] as? Map<*, *>)
            ?: (rootMap["joints"] as? Map<*, *>)
            ?: rootMap

        val validRotations = LinkedHashMap<String, BoneRotationDeg>()
        val validPositions = LinkedHashMap<String, BonePositionOffset>()
        var skippedBones = 0

        for ((rawKey, rawValue) in boneContainer) {
            val boneName = rawKey as? String ?: continue
            val boneMap = rawValue as? Map<*, *> ?: continue
            if (boneName in metadataXmlKeys && !isKnownSkeletonBone(boneName)) {
                continue
            }
            if (!isKnownSkeletonBone(boneName)) {
                skippedBones++
                continue
            }
            val enabledFlag = boneMap["enabled"]
            if (enabledFlag is Boolean && !enabledFlag) {
                continue
            }

            var parsedAnyValidForBone = false
            boneMap["rotation"]?.let { rotValue ->
                parseRotationValue(rotValue)?.clamped()?.takeUnless { it.isZero }?.let { rot ->
                    validRotations[boneName] = rot
                    parsedAnyValidForBone = true
                }
            }
            boneMap["position"]?.let { posValue ->
                parsePositionValue(posValue, boneName)?.takeUnless { it.isZero }?.let { pos ->
                    validPositions[boneName] = pos
                    parsedAnyValidForBone = true
                }
            }
            if (!parsedAnyValidForBone && ("rotation" in boneMap || "position" in boneMap)) {
                val rotPresent = boneMap["rotation"] != null
                val posPresent = boneMap["position"] != null
                val rotMalformed = rotPresent && parseRotationValue(boneMap["rotation"]) == null
                val posMalformed = posPresent && parsePositionValue(boneMap["position"], boneName) == null
                if (rotMalformed || posMalformed) {
                    skippedBones++
                }
            }
        }

        if (validRotations.isEmpty() && validPositions.isEmpty()) {
            throw IllegalArgumentException("No supported avatar bone transforms were found in this Firestorm XML pose file.")
        }

        DecodedPoseFile(
            name = poseName,
            rotations = validRotations,
            positions = validPositions,
            skippedBoneCount = skippedBones,
            format = PoseFileFormat.FIRESTORM_XML,
        )
    }

    private fun parseRotationValue(value: Any?): BoneRotationDeg? {
        val list = value as? List<*> ?: return null
        val nums = list.mapNotNull { toFiniteDouble(it) }
        if (nums.size != list.size) return null
        return when (nums.size) {
            3 -> BoneRotationDeg(
                pitchDeg = (nums[1] * RAD_TO_DEG).toFloat(),
                yawDeg = (nums[2] * RAD_TO_DEG).toFloat(),
                rollDeg = (nums[0] * RAD_TO_DEG).toFloat(),
            )

            4 -> quatToBoneRotationDeg(
                x = nums[0].toFloat(),
                y = nums[1].toFloat(),
                z = nums[2].toFloat(),
                w = nums[3].toFloat(),
            )

            else -> null
        }
    }

    private fun parsePositionValue(value: Any?, boneName: String): BonePositionOffset? {
        val list = value as? List<*> ?: return null
        if (list.size != 3) return null
        val x = toFiniteDouble(list[0]) ?: return null
        val y = toFiniteDouble(list[1]) ?: return null
        val z = toFiniteDouble(list[2]) ?: return null
        return BonePositionOffset(
            x = x.toFloat(),
            y = y.toFloat(),
            z = z.toFloat(),
        ).clamped(BonePositionOffset.maxOffsetMetersForBone(boneName))
    }

    private fun toFiniteDouble(v: Any?): Double? = when (v) {
        is Double -> v.takeIf { it.isFinite() }
        is Float -> v.toDouble().takeIf { it.isFinite() }
        is Int -> v.toDouble()
        is Long -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        else -> null
    }

    /** Convert quaternion (x, y, z, w) matching `qYaw * qPitch * qRoll` back to [BoneRotationDeg]. */
    private fun quatToBoneRotationDeg(x: Float, y: Float, z: Float, w: Float): BoneRotationDeg {
        val norm = kotlin.math.sqrt(x * x + y * y + z * z + w * w)
        if (norm < 1e-6f) return BoneRotationDeg.ZERO
        val qx = (x / norm).toDouble()
        val qy = (y / norm).toDouble()
        val qz = (z / norm).toDouble()
        val qw = (w / norm).toDouble()

        val sinrCosp = 2.0 * (qw * qx + qy * qz)
        val cosrCosp = 1.0 - 2.0 * (qx * qx + qy * qy)
        val rollRad = atan2(sinrCosp, cosrCosp)

        val sinp = (2.0 * (qw * qy - qz * qx)).coerceIn(-1.0, 1.0)
        val pitchRad = asin(sinp)

        val sinyCosp = 2.0 * (qw * qz + qx * qy)
        val cosyCosp = 1.0 - 2.0 * (qy * qy + qz * qz)
        val yawRad = atan2(sinyCosp, cosyCosp)

        return BoneRotationDeg(
            pitchDeg = (pitchRad * RAD_TO_DEG).toFloat(),
            yawDeg = (yawRad * RAD_TO_DEG).toFloat(),
            rollDeg = (rollRad * RAD_TO_DEG).toFloat(),
        )
    }

    private fun cleanFallbackName(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val base = trimmed.substringAfterLast('/').substringBeforeLast('.').trim()
        return base.take(32).takeIf { it.isNotEmpty() }
    }
}
