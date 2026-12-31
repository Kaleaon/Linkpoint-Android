package app.linkpoint.core.scene

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * JSON codec for [CameraBookmark] persistence. Malformed payloads decode to an empty list,
 * blank-named entries are dropped, numeric fields are clamped to rig limits, and the list is
 * capped at [CameraBookmark.MAX_SAVED_BOOKMARKS].
 */
object CameraBookmarkCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encode(bookmarks: List<CameraBookmark>): String {
        val arr = buildJsonArray {
            for (b in bookmarks.take(CameraBookmark.MAX_SAVED_BOOKMARKS)) {
                val name = b.name.trim().take(CameraBookmark.MAX_NAME_LENGTH)
                if (name.isEmpty()) continue
                add(
                    buildJsonObject {
                        put("id", b.id)
                        put("name", name)
                        put("yaw", b.yaw.toDouble())
                        put("pitch", b.pitch.toDouble())
                        put("distance", b.distance.toDouble())
                        put("fovDegrees", b.fovDegrees.toDouble())
                        put("mode", b.mode.name)
                        b.focusTarget?.let { put("focusTarget", vecToJson(it)) }
                        put("freeOffset", vecToJson(b.freeOffset))
                        put("rollDegrees", b.rollDegrees.toDouble())
                        b.dofFocusDistanceMeters
                            ?.takeIf { it.isFinite() }
                            ?.coerceIn(
                                CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS,
                                CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS,
                            )?.let { put("dofFocusDistanceMeters", it.toDouble()) }
                        b.flycamEyePosition?.let { put("flycamEyePosition", vecToJson(it)) }
                    },
                )
            }
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<CameraBookmark> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(raw.trim()) }.getOrNull() ?: return emptyList()
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> root["items"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        val out = ArrayList<CameraBookmark>(minOf(arr.size, CameraBookmark.MAX_SAVED_BOOKMARKS))
        for (elem in arr) {
            if (out.size >= CameraBookmark.MAX_SAVED_BOOKMARKS) break
            val obj = elem as? JsonObject ?: continue
            val name = obj.stringOrNull("name")?.trim()?.take(CameraBookmark.MAX_NAME_LENGTH)
            if (name.isNullOrEmpty()) continue
            val yaw = obj.floatOrNull("yaw") ?: continue
            val pitch = obj.floatOrNull("pitch") ?: continue
            val distance = obj.floatOrNull("distance") ?: continue
            out += CameraBookmark(
                id = obj.stringOrNull("id")?.trim()?.take(64).orEmpty().ifEmpty { name },
                name = name,
                yaw = CameraRig.wrapAngle(yaw),
                pitch = pitch.coerceIn(-1.42f, 1.42f),
                distance = distance.coerceIn(CameraRig.MIN_DISTANCE, CameraRig.UNCONSTRAINED_MAX_DISTANCE),
                fovDegrees = (obj.floatOrNull("fovDegrees") ?: obj.floatOrNull("fov") ?: 60f)
                    .coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES),
                mode = CameraMode.entries.firstOrNull { it.name == obj.stringOrNull("mode") }
                    ?: CameraMode.ORBIT,
                focusTarget = (obj["focusTarget"] as? JsonObject)?.let { vecFromJson(it) },
                freeOffset = (obj["freeOffset"] as? JsonObject)?.let { vecFromJson(it) } ?: Vec3.ZERO,
                rollDegrees = (obj.floatOrNull("rollDegrees") ?: 0f)
                    .coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES),
                dofFocusDistanceMeters = obj.floatOrNull("dofFocusDistanceMeters")
                    ?.coerceIn(
                        CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS,
                        CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS,
                    ),
                flycamEyePosition = (obj["flycamEyePosition"] as? JsonObject)?.let { vecFromJson(it) },
            )
        }
        return out
    }

    private fun vecToJson(v: Vec3): JsonObject = buildJsonObject {
        put("x", v.x.toDouble())
        put("y", v.y.toDouble())
        put("z", v.z.toDouble())
    }

    private fun vecFromJson(obj: JsonObject): Vec3? {
        val x = obj.floatOrNull("x") ?: return null
        val y = obj.floatOrNull("y") ?: return null
        val z = obj.floatOrNull("z") ?: return null
        return Vec3(
            x.coerceIn(-MAX_COORD, MAX_COORD),
            y.coerceIn(-MAX_COORD, MAX_COORD),
            z.coerceIn(-MAX_COORD, MAX_COORD),
        )
    }

    private fun JsonObject.stringOrNull(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun JsonObject.floatOrNull(key: String): Float? = runCatching { this[key]?.jsonPrimitive?.doubleOrNull?.toFloat() }.getOrNull()
        ?.takeIf { it.isFinite() }

    private const val MAX_COORD = 4096f
}
