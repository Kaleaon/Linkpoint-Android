package app.linkpoint.viewer

import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.tools.SlurlParser
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.math.sqrt

/**
 * Live bridge connecting [app.linkpoint.core.mcp.McpLocalServer] tools & resources to [ViewerHost],
 * [app.linkpoint.core.ViewerSession], dynamic weather, cinematic photography, and avatar posing.
 */
class McpSessionBridgeImpl(
    private val host: ViewerHost,
) : McpSessionBridge {

    override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
        val session = host.session
        return when (toolName) {
            "get_avatar_status" -> McpExecutionResult(text = buildSessionStatusJson())
            "get_nearby_avatars" -> McpExecutionResult(text = buildNearbyAvatarsJson())
            "search_scene_objects" -> searchSceneObjects(arguments)
            "get_recent_chat" -> {
                val limit = (arguments["limit"]?.jsonPrimitive?.intOrNull ?: 20).coerceIn(1, 50)
                McpExecutionResult(text = buildRecentChatJson(limit))
            }
            "get_inventory_summary" -> inventorySummary(arguments)
            "get_camera_and_weather" -> McpExecutionResult(text = buildWeatherAndLookJson())

            "walk_to_position" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val x = arguments["x"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                    ?: return McpExecutionResult(isError = true, text = "Missing numeric argument 'x'")
                val y = arguments["y"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                    ?: return McpExecutionResult(isError = true, text = "Missing numeric argument 'y'")
                val z = arguments["z"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                val label = arguments["label"]?.jsonPrimitive?.contentOrNull?.take(48)
                val ok = host.startWalkToWaypoint(x, y, z, label)
                if (ok) {
                    McpExecutionResult(text = "Autopilot walking to (${x.toInt()}, ${y.toInt()}${z?.let { ", ${it.toInt()}" } ?: ""}).")
                } else {
                    McpExecutionResult(isError = true, text = "Could not start autopilot.")
                }
            }

            "stop_movement" -> {
                host.stopWalkToWaypoint("Stopped by MCP agent")
                McpExecutionResult(text = "Avatar movement and autopilot stopped.")
            }

            "teleport_to_slurl" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val rawDest = arguments["destination"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (rawDest.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Missing 'destination' argument.")
                }
                val parsed = SlurlParser.parse(rawDest)
                if (parsed != null) {
                    if (!session.rlva.canTeleportLandmark() && !session.rlva.canTeleportLocation()) {
                        return McpExecutionResult(isError = true, text = "Teleport blocked by active RLVa restriction.")
                    }
                    session.teleport(parsed.region, parsed.x.toFloat(), parsed.y.toFloat(), parsed.z.toFloat())
                    McpExecutionResult(text = "Teleport initiated to ${parsed.region} (${parsed.x}, ${parsed.y}, ${parsed.z}).")
                } else {
                    if (!session.rlva.canTeleportLocation()) {
                        return McpExecutionResult(isError = true, text = "Teleport blocked by active RLVa restriction.")
                    }
                    session.teleport(rawDest)
                    McpExecutionResult(text = "Teleport initiated to region '$rawDest'.")
                }
            }

            "sit_or_stand" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val action = arguments["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                when (action) {
                    "stand" -> {
                        val ok = session.standUp()
                        if (ok) McpExecutionResult(text = "Stand-up requested.")
                        else McpExecutionResult(isError = true, text = "Stand-up blocked (check RLVa @unsit lock).")
                    }
                    "sit" -> {
                        val rawUuid = arguments["targetUuid"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val targetId = runCatching { UUID.fromString(rawUuid) }.getOrNull()
                            ?: return McpExecutionResult(isError = true, text = "Valid 'targetUuid' is required for action='sit'.")
                        val ok = session.sitOn(targetId)
                        if (ok) McpExecutionResult(text = "Sit requested on object $targetId.")
                        else McpExecutionResult(isError = true, text = "Sit blocked (check RLVa @sit lock).")
                    }
                    else -> McpExecutionResult(isError = true, text = "Argument 'action' must be 'sit' or 'stand'.")
                }
            }

            "set_camera_preset" -> {
                val preset = arguments["preset"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                val valid = setOf("behind", "shoulder", "front", "left", "right", "overhead", "reset")
                if (preset !in valid) {
                    return McpExecutionResult(isError = true, text = "Unknown preset '$preset'. Use one of: ${valid.joinToString(", ")}")
                }
                host.requestCameraPreset(preset)
                McpExecutionResult(text = "Camera preset '$preset' applied.")
            }

            "send_local_chat" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val rawMsg = arguments["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (rawMsg.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Chat 'message' cannot be empty.")
                }
                val message = rawMsg.take(250)
                val channel = arguments["channel"]?.jsonPrimitive?.intOrNull ?: 0
                val range = arguments["range"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() ?: "say"
                val chatType = when (range) {
                    "whisper" -> 0
                    "shout" -> 2
                    else -> 1
                }
                if (channel == 0 && !session.rlva.canSendChat(0)) {
                    return McpExecutionResult(isError = true, text = "Local chat is blocked by active RLVa @sendchat restriction.")
                }
                session.sendChat(message, chatType = chatType, channel = channel)
                McpExecutionResult(text = "Sent $range on channel $channel (${message.length} chars).")
            }

            "apply_avatar_pose" -> {
                val presetName = arguments["preset"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                if (presetName == "reset" || presetName == "off" || presetName == "clear") {
                    host.resetAvatarPose()
                    McpExecutionResult(text = "Avatar Poser reset and disabled.")
                } else {
                    val preset = AvatarPoser.BUILT_IN_PRESETS.firstOrNull {
                        it.id.equals(presetName, ignoreCase = true) || it.name.equals(presetName, ignoreCase = true)
                    } ?: return McpExecutionResult(
                        isError = true,
                        text = "Unknown pose preset '$presetName'. Try relaxed, wave, heroic, editorial, or reset.",
                    )
                    host.applyPosePreset(preset)
                    McpExecutionResult(text = "Applied Avatar Poser preset '${preset.name}'.")
                }
            }

            "set_weather" -> {
                val presetKey = arguments["preset"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val preset = WeatherPreset.entries.firstOrNull {
                    it.name.equals(presetKey, ignoreCase = true) ||
                        it.label.replace(" ", "_").equals(presetKey, ignoreCase = true)
                } ?: return McpExecutionResult(
                    isError = true,
                    text = "Unknown weather preset '$presetKey'. Try clear, light_rain, thunderstorm, gentle_snow, blizzard, misty_fog, or northern_lights.",
                )
                val intensity = arguments["intensity"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                var next = preset.toSettings()
                if (intensity != null) {
                    next = next.copy(intensity = intensity.coerceIn(0f, 1f))
                }
                host.updateWeatherSettings(next)
                McpExecutionResult(text = "Dynamic weather set to '${preset.label}' (intensity ${(next.intensity * 100).toInt()}%).")
            }

            "set_cinematic_look" -> {
                var current = host.cinematicLook.value
                arguments["filter"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { filterKey ->
                    val parsed = PhotoLookFilter.entries.firstOrNull {
                        it.name.equals(filterKey, ignoreCase = true) ||
                            it.label.replace(" ", "_").equals(filterKey, ignoreCase = true)
                    } ?: return McpExecutionResult(isError = true, text = "Unknown look filter '$filterKey'.")
                    current = current.copy(lookFilter = parsed)
                }
                arguments["backdrop"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { bdKey ->
                    val parsed = StudioBackdropMode.entries.firstOrNull {
                        it.name.equals(bdKey, ignoreCase = true) ||
                            it.label.replace(" ", "_").equals(bdKey, ignoreCase = true)
                    } ?: return McpExecutionResult(isError = true, text = "Unknown studio backdrop '$bdKey'.")
                    current = current.copy(studioBackdrop = parsed)
                }
                arguments["dofEnabled"]?.jsonPrimitive?.booleanOrNull?.let { dof ->
                    current = current.copy(dofEnabled = dof)
                }
                arguments["focusDistanceMeters"]?.jsonPrimitive?.doubleOrNull?.toFloat()?.let { focus ->
                    current = current.copy(dofFocusDistanceMeters = focus.coerceIn(0.6f, 64f))
                }
                host.updateCinematicLook(current)
                McpExecutionResult(
                    text = "Cinematic look updated: filter=${current.lookFilter.label}, backdrop=${current.studioBackdrop.label}, dof=${current.dofEnabled}.",
                )
            }

            "rez_prim" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val shape = arguments["shape"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                val preset = when (shape) {
                    "box", "cube" -> PrimPreset.BOX
                    "sphere", "ball" -> PrimPreset.SPHERE
                    "cylinder" -> PrimPreset.CYLINDER
                    "prism" -> PrimPreset.PRISM
                    "torus" -> PrimPreset.TORUS
                    else -> return McpExecutionResult(isError = true, text = "Unsupported shape '$shape'. Use box, sphere, or cylinder.")
                }
                session.rezPrim(preset)
                McpExecutionResult(text = "Rezzed ${preset.label} 2m ahead of avatar.")
            }

            "rename_object" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val localId = arguments["localId"]?.jsonPrimitive?.longOrNull
                    ?: return McpExecutionResult(isError = true, text = "Missing integer 'localId'.")
                val name = arguments["name"]?.jsonPrimitive?.contentOrNull?.trim()?.take(63).orEmpty()
                if (name.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Missing non-empty 'name'.")
                }
                val desc = arguments["description"]?.jsonPrimitive?.contentOrNull?.trim()?.take(127).orEmpty()
                session.renameObject(localId, name, desc)
                McpExecutionResult(text = "Renamed object #$localId to '$name'.")
            }

            else -> McpExecutionResult(isError = true, text = "Unhandled MCP tool: $toolName")
        }
    }

    override suspend fun readResource(uri: String): McpExecutionResult = when (uri) {
        "linkpoint://session/status" -> McpExecutionResult(text = buildSessionStatusJson())
        "linkpoint://region/current" -> McpExecutionResult(text = buildRegionJson())
        "linkpoint://scene/nearby-avatars" -> McpExecutionResult(text = buildNearbyAvatarsJson())
        "linkpoint://scene/nearby-objects" -> searchSceneObjects(buildJsonObject { put("limit", 25) })
        "linkpoint://chat/recent" -> McpExecutionResult(text = buildRecentChatJson(25))
        "linkpoint://rlva/restrictions" -> McpExecutionResult(text = buildRlvaJson())
        "linkpoint://weather/current" -> McpExecutionResult(text = buildWeatherAndLookJson())
        else -> McpExecutionResult(isError = true, text = "Unknown resource URI: $uri")
    }

    override fun onKillSwitchTriggered() {
        host.stopWalkToWaypoint("Halted by MCP Kill Switch")
        if (host.session.state.value == ConnectionState.CONNECTED) {
            host.session.setMovement(0, 0, 0, fly = false, fromAutoPilot = false)
        }
    }

    private fun buildSessionStatusJson(): String {
        val s = host.session
        val r = s.region.value
        val p = r?.position
        val rlvaCount = s.rlvaRestrictions.value.size
        return buildJsonObject {
            put("connectionState", s.state.value.name)
            put("regionName", r?.name ?: "—")
            if (p != null && p.size >= 3) {
                put("position", buildJsonObject {
                    put("x", p[0].toDouble())
                    put("y", p[1].toDouble())
                    put("z", p[2].toDouble())
                })
            }
            put("rlvaEnabled", s.rlva.enabled)
            put("rlvaRestrictionCount", rlvaCount)
            put("autopilotActive", s.autoPilot.value !is AutoPilotState.Idle)
            put("poserEnabled", host.avatarPoseState.value.enabled)
        }.toString()
    }

    private fun buildRegionJson(): String {
        val s = host.session
        val r = s.region.value
        val parcel = s.parcel.value
        return buildJsonObject {
            put("regionName", r?.name ?: "—")
            put("handle", r?.handle ?: 0L)
            put("waterHeight", (r?.waterHeight ?: 20f).toDouble())
            put("parcelName", parcel?.name ?: "—")
            put("parcelDescription", parcel?.description ?: "")
        }.toString()
    }

    private fun buildNearbyAvatarsJson(): String {
        val s = host.session
        val list = s.nearby.value
        val myZ = s.region.value?.position?.getOrNull(2) ?: 0f
        return buildJsonObject {
            put("count", list.size)
            put("avatars", buildJsonArray {
                for (av in list.take(40)) {
                    add(buildJsonObject {
                        put("id", av.id.toString())
                        put("name", av.name ?: "Resident")
                        put("distanceMeters", av.distance ?: 0.0)
                        put("x", av.x.toDouble())
                        put("y", av.y.toDouble())
                        put("z", av.z.toDouble())
                        put("altitudeDelta", (av.z.toFloat() - myZ).toDouble())
                    })
                }
            })
        }.toString()
    }

    private fun searchSceneObjects(arguments: JsonObject): McpExecutionResult {
        val s = host.session
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val maxDist = (arguments["maxDistanceMeters"]?.jsonPrimitive?.doubleOrNull ?: 64.0).coerceIn(1.0, 256.0)
        val limit = (arguments["limit"]?.jsonPrimitive?.intOrNull ?: 25).coerceIn(1, 50)
        val rp = s.region.value?.position
        val myX = rp?.getOrNull(0) ?: 128f
        val myY = rp?.getOrNull(1) ?: 128f
        val myZ = rp?.getOrNull(2) ?: 30f
        val propsMap = s.objectProperties.value

        val matches = s.scene.snapshot()
            .asSequence()
            .filter { !it.isAvatar && it.parentId == 0L }
            .mapNotNull { obj ->
                val wt = s.scene.worldTransform(obj)?.first ?: obj.position
                val dx = wt.x - myX
                val dy = wt.y - myY
                val dz = wt.z - myZ
                val dist = sqrt((dx * dx + dy * dy + dz * dz).toDouble())
                if (dist > maxDist) return@mapNotNull null
                val name = obj.fullId?.let { propsMap[it]?.name }
                    ?.takeIf { it.isNotBlank() }
                    ?: obj.text?.lineSequence()?.firstOrNull()?.trim()?.take(48)
                    ?: "Object #${obj.localId}"
                if (query.isNotEmpty() && !name.contains(query, ignoreCase = true)) return@mapNotNull null
                Triple(obj, name, Triple(wt, dist, obj.fullId?.toString().orEmpty()))
            }
            .sortedBy { it.third.second }
            .take(limit)
            .toList()

        val payload = buildJsonObject {
            put("count", matches.size)
            put("objects", buildJsonArray {
                for ((obj, name, info) in matches) {
                    val (wt, dist, uuidStr) = info
                    add(buildJsonObject {
                        put("localId", obj.localId)
                        put("uuid", uuidStr)
                        put("name", name)
                        put("distanceMeters", dist)
                        put("x", wt.x.toDouble())
                        put("y", wt.y.toDouble())
                        put("z", wt.z.toDouble())
                    })
                }
            })
        }.toString()
        return McpExecutionResult(text = payload)
    }

    private fun buildRecentChatJson(limit: Int): String {
        val entries = host.session.chat.value.takeLast(limit)
        return buildJsonObject {
            put("count", entries.size)
            put("messages", buildJsonArray {
                for (c in entries) {
                    add(buildJsonObject {
                        put("from", c.fromName)
                        put("text", c.text)
                        put("kind", c.kind.name)
                        put("timeMs", c.timestampMs)
                    })
                }
            })
        }.toString()
    }

    private fun inventorySummary(arguments: JsonObject): McpExecutionResult {
        val inv = host.session.inventory.value
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val limit = (arguments["limit"]?.jsonPrimitive?.intOrNull ?: 20).coerceIn(1, 30)
        val topFolders = inv.folders.values.filter { it.parentId == inv.rootId }.take(20)
        val allItems = inv.items.values.asSequence().flatten()
        val totalItemCount = inv.items.values.sumOf { it.size }
        val matchingItems = if (query.isNotEmpty()) {
            allItems.filter { it.name.contains(query, ignoreCase = true) }.take(limit).toList()
        } else {
            emptyList()
        }
        val payload = buildJsonObject {
            put("folderCount", inv.folders.size)
            put("itemCount", totalItemCount)
            put("topFolders", buildJsonArray {
                for (f in topFolders) {
                    add(buildJsonObject {
                        put("id", f.id.toString())
                        put("name", f.name)
                    })
                }
            })
            if (query.isNotEmpty()) {
                put("matches", buildJsonArray {
                    for (item in matchingItems) {
                        add(buildJsonObject {
                            put("id", item.id.toString())
                            put("name", item.name)
                            put("assetType", item.assetType)
                        })
                    }
                })
            }
        }.toString()
        return McpExecutionResult(text = payload)
    }

    private fun buildRlvaJson(): String {
        val s = host.session
        val list = s.rlvaRestrictions.value
        return buildJsonObject {
            put("enabled", s.rlva.enabled)
            put("canSendLocalChat", s.rlva.canSendChat(0))
            put("canFly", s.rlva.canFly())
            put("canShowMinimap", s.rlva.canShowMinimap())
            put("canShowNames", s.rlva.canShowNames())
            put("canShowLocation", s.rlva.canShowLocation())
            s.rlva.maxCameraDistanceMeters()?.let { put("maxCameraDistanceMeters", it.toDouble()) }
            put("restrictions", buildJsonArray {
                for (r in list) {
                    add(buildJsonObject {
                        put("behaviour", r.behaviour)
                        put("option", r.option)
                        put("objectName", r.objectName)
                    })
                }
            })
        }.toString()
    }

    private fun buildWeatherAndLookJson(): String {
        val w = host.weatherSettings.value
        val look = host.cinematicLook.value
        return buildJsonObject {
            put("weatherEnabled", w.precipitationKind != PrecipitationKind.NONE && w.intensity > 0.01f)
            put("weatherPreset", w.preset.name)
            put("weatherKind", w.precipitationKind.name)
            put("weatherIntensity", w.intensity.toDouble())
            put("weatherLightning", w.lightningFrequency > 0.01f)
            put("lookFilter", look.lookFilter.name)
            put("studioBackdrop", look.studioBackdrop.name)
            put("isolateSelfOnly", look.isolateSelfOnly)
            put("dofEnabled", look.dofEnabled)
            put("dofFocusDistanceMeters", look.dofFocusDistanceMeters.toDouble())
            put("poserEnabled", host.avatarPoseState.value.enabled)
        }.toString()
    }
}
