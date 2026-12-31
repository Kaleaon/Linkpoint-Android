package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.renameObjectResult
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.sendChatResult
import app.linkpoint.core.teleportResult
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.world.GraphicsPreset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Live bridge connecting [app.linkpoint.core.mcp.McpLocalServer] tools & resources to [ViewerHost],
 * [app.linkpoint.core.ViewerSession], full-app UI navigation, session lifecycle, graphics/settings,
 * dynamic weather, cinematic photography, avatar posing, and the live [McpAppTestRunner] QA harness.
 */
class McpSessionBridgeImpl(
    internal val host: ViewerHost,
) : McpSessionBridge {

    override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
        val session = host.session
        return when (toolName) {
            "get_avatar_status" -> McpExecutionResult(text = buildSessionStatusJson())

            "get_nearby_avatars" -> McpExecutionResult(text = buildNearbyAvatarsJson())

            "search_scene_objects" -> searchSceneObjects(arguments)

            "get_recent_chat" -> {
                val limit = (arguments.argInt("limit") ?: 20).coerceIn(1, 50)
                McpExecutionResult(text = buildRecentChatJson(limit))
            }

            "get_inventory_summary" -> inventorySummary(arguments)

            "get_camera_and_weather" -> McpExecutionResult(text = buildWeatherAndLookJson())

            "get_app_state" -> McpExecutionResult(text = buildAppStateJson())

            "get_app_diagnostics" -> McpExecutionResult(
                text = buildAppDiagnosticsJson(
                    includeBreadcrumbs = arguments.argBoolean("includeBreadcrumbs") ?: true,
                    includeMeshScan = arguments.argBoolean("includeMeshScan") ?: false,
                ),
            )

            "list_saved_accounts" -> McpExecutionResult(text = buildSavedAccountsJson())

            // ---- Full App Control & Lifecycle ----
            "navigate_app" -> navigateApp(arguments)

            "manage_session" -> manageSession(arguments)

            "configure_viewer_settings" -> configureViewerSettings(arguments)

            // ---- App Testing & Verification ----
            "capture_viewport_and_scene" -> captureViewportAndScene(arguments)

            "run_app_test_suite" -> {
                val suite = arguments.argTrimmed("suite").ifEmpty { "all" }
                val includeNet = arguments.argBoolean("includeNetworkProbe") ?: false
                val restoreRoute = arguments.argBoolean("restoreOriginalRoute") ?: true
                val report = McpAppTestRunner.run(
                    host = host,
                    suite = suite,
                    includeNetworkProbe = includeNet,
                    restoreOriginalRoute = restoreRoute,
                )
                McpExecutionResult(isError = false, text = report.toJsonObject().toString())
            }

            "assert_app_state" -> assertAppState(arguments)

            // ---- Navigation & Locomotion ----
            "walk_to_position" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val x = arguments.argFloat("x")
                    ?: return McpExecutionResult(isError = true, text = "Missing numeric argument 'x'")
                val y = arguments.argFloat("y")
                    ?: return McpExecutionResult(isError = true, text = "Missing numeric argument 'y'")
                val z = arguments.argFloat("z")
                val label = arguments.argString("label")?.take(48)
                val ok = host.startWalkToWaypoint(x, y, z, label)
                if (ok) {
                    McpExecutionResult(text = "Autopilot walking to (${x.toInt()}, ${y.toInt()}${z?.let { ", ${it.toInt()}" } ?: ""}).")
                } else {
                    McpExecutionResult(isError = true, text = "Could not start autopilot.")
                }
            }

            "control_movement" -> controlMovement(arguments)

            "stop_movement" -> {
                host.stopWalkToWaypoint("Stopped by MCP agent")
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.setMovement(0, 0, 0, fly = false, fromAutoPilot = false)
                }
                McpExecutionResult(text = "Avatar movement and autopilot stopped.")
            }

            "teleport_to_slurl" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val rawDest = arguments.argTrimmed("destination")
                if (rawDest.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Missing 'destination' argument.")
                }
                val parsed = SlurlParser.parse(rawDest)
                if (parsed != null) {
                    session.teleportResult(parsed.region, parsed.x.toFloat(), parsed.y.toFloat(), parsed.z.toFloat())
                        .toMcpErrorOrNull()?.let { return it }
                    McpExecutionResult(text = "Teleport initiated to ${parsed.region} (${parsed.x}, ${parsed.y}, ${parsed.z}).")
                } else {
                    session.teleportResult(rawDest).toMcpErrorOrNull()?.let { return it }
                    McpExecutionResult(text = "Teleport initiated to region '$rawDest'.")
                }
            }

            "teleport_history_action" -> teleportHistoryAction(arguments)

            "sit_or_stand" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val action = arguments.argLower("action")
                when (action) {
                    "stand" -> {
                        val ok = session.standUp()
                        if (ok) {
                            McpExecutionResult(text = "Stand-up requested.")
                        } else {
                            McpExecutionResult(isError = true, text = "Stand-up blocked (check RLVa @unsit lock).")
                        }
                    }

                    "sit" -> {
                        val rawUuid = arguments.argTrimmed("targetUuid")
                        val targetId = runCatching { UUID.fromString(rawUuid) }.getOrNull()
                            ?: return McpExecutionResult(isError = true, text = "Valid 'targetUuid' is required for action='sit'.")
                        val ok = session.sitOn(targetId)
                        if (ok) {
                            McpExecutionResult(text = "Sit requested on object $targetId.")
                        } else {
                            McpExecutionResult(isError = true, text = "Sit blocked (check RLVa @sit lock).")
                        }
                    }

                    else -> McpExecutionResult(isError = true, text = "Argument 'action' must be 'sit' or 'stand'.")
                }
            }

            "set_camera_preset" -> {
                val preset = arguments.argLower("preset")
                val valid = setOf("behind", "shoulder", "front", "left", "right", "overhead", "reset")
                if (preset !in valid) {
                    return McpExecutionResult(isError = true, text = "Unknown preset '$preset'. Use one of: ${valid.joinToString(", ")}")
                }
                val mouselookForced = session.rlva.maxCameraDistanceMeters()?.let {
                    it <= CameraRig.MOUSELOOK_LOCK_MAX_DISTANCE
                } == true
                if (mouselookForced) {
                    return McpExecutionResult(
                        isError = true,
                        text = "Camera preset '$preset' is blocked while RLVa forces mouselook (@camdistmax).",
                    )
                }
                host.requestCameraPreset(preset)
                McpExecutionResult(text = "Camera preset '$preset' applied.")
            }

            // ---- Social & Appearance ----
            "send_local_chat" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val rawMsg = arguments.argTrimmed("message")
                if (rawMsg.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Chat 'message' cannot be empty.")
                }
                val message = rawMsg.take(250)
                val channel = arguments.argInt("channel") ?: 0
                val range = arguments.argLowerOrNull("range") ?: "say"
                val chatType = when (range) {
                    "whisper" -> 0
                    "shout" -> 2
                    else -> 1
                }
                session.sendChatResult(message, chatType = chatType, channel = channel)
                    .toMcpErrorOrNull()
                    ?.let { return it }
                McpExecutionResult(text = "Sent $range on channel $channel (${message.length} chars).")
            }

            "send_social_message" -> sendSocialMessage(arguments)

            "wear_or_detach_inventory" -> wearOrDetachInventory(arguments)

            "apply_avatar_pose" -> {
                val presetName = arguments.argLower("preset")
                if (presetName == "reset" || presetName == "off" || presetName == "clear") {
                    host.avatarPoser.resetAvatarPose()
                    McpExecutionResult(text = "Avatar Poser reset and disabled.")
                } else {
                    val preset = AvatarPoser.BUILT_IN_PRESETS.firstOrNull {
                        it.id.equals(presetName, ignoreCase = true) || it.name.equals(presetName, ignoreCase = true)
                    } ?: return McpExecutionResult(
                        isError = true,
                        text = "Unknown pose preset '$presetName'. Try relaxed, wave, heroic, editorial, or reset.",
                    )
                    host.avatarPoser.applyPosePreset(preset)
                    McpExecutionResult(text = "Applied Avatar Poser preset '${preset.name}'.")
                }
            }

            "select_ao_set" -> selectAoSetTool(arguments)

            "trigger_hud_macro" -> triggerHudMacroTool(arguments)

            // ---- Weather & Cinematic Photography ----
            "set_weather" -> {
                if (!session.rlva.canSetEnvironment()) {
                    return McpExecutionResult(isError = true, text = "Weather change blocked by active RLVa @setenv restriction.")
                }
                val presetKey = arguments.argTrimmed("preset")
                val preset = WeatherPreset.entries.firstOrNull {
                    it.name.equals(presetKey, ignoreCase = true) ||
                        it.label.replace(" ", "_").equals(presetKey, ignoreCase = true)
                } ?: return McpExecutionResult(
                    isError = true,
                    text = "Unknown weather preset '$presetKey'. Try clear, light_rain, thunderstorm, gentle_snow, blizzard, misty_fog, or northern_lights.",
                )
                val intensity = arguments.argFloat("intensity")
                var next = preset.toSettings()
                if (intensity != null) {
                    next = next.copy(intensity = intensity.coerceIn(0f, 1f))
                }
                host.auroraWeather.updateWeatherSettings(next)
                McpExecutionResult(text = "Dynamic weather set to '${preset.label}' (intensity ${(next.intensity * 100).toInt()}%).")
            }

            "set_eep_environment" -> setEepEnvironmentTool(arguments)

            "set_cinematic_look" -> {
                if (host.rlvaEnabled.value && !session.rlva.canSetEnvironment()) {
                    return McpExecutionResult(
                        isError = true,
                        text = "Cinematic look change blocked by active RLVa @setenv restriction.",
                    )
                }
                var current = host.cinematicLook.value
                arguments.argNonBlank("filter")?.let { filterKey ->
                    val parsed = PhotoLookFilter.entries.firstOrNull {
                        it.name.equals(filterKey, ignoreCase = true) ||
                            it.label.replace(" ", "_").equals(filterKey, ignoreCase = true)
                    } ?: return McpExecutionResult(isError = true, text = "Unknown look filter '$filterKey'.")
                    current = current.copy(lookFilter = parsed)
                }
                arguments.argNonBlank("backdrop")?.let { bdKey ->
                    val parsed = StudioBackdropMode.entries.firstOrNull {
                        it.name.equals(bdKey, ignoreCase = true) ||
                            it.label.replace(" ", "_").equals(bdKey, ignoreCase = true)
                    } ?: return McpExecutionResult(isError = true, text = "Unknown studio backdrop '$bdKey'.")
                    current = current.copy(studioBackdrop = parsed)
                }
                arguments.argBoolean("dofEnabled")?.let { dof ->
                    current = current.copy(dofEnabled = dof)
                }
                arguments.argFloat("focusDistanceMeters")?.let { focus ->
                    current = current.copy(dofFocusDistanceMeters = focus.coerceIn(0.6f, 64f))
                }
                host.auroraWeather.updateCinematicLook(current)
                McpExecutionResult(
                    text = "Cinematic look updated: filter=${current.lookFilter.label}, backdrop=${current.studioBackdrop.label}, dof=${current.dofEnabled}.",
                )
            }

            // ---- World Building ----
            "rez_prim" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                if (!session.rlva.canRez()) {
                    return McpExecutionResult(isError = true, text = "Rezzing objects is blocked by active RLVa @rez restriction.")
                }
                val shape = arguments.argLower("shape")
                val preset = when (shape) {
                    "box", "cube" -> PrimPreset.BOX
                    "sphere", "ball" -> PrimPreset.SPHERE
                    "cylinder" -> PrimPreset.CYLINDER
                    "prism" -> PrimPreset.PRISM
                    "torus" -> PrimPreset.TORUS
                    else -> return McpExecutionResult(isError = true, text = "Unsupported shape '$shape'. Use box, sphere, cylinder, prism, or torus.")
                }
                if (!session.rezPrim(preset)) {
                    return McpExecutionResult(isError = true, text = "Rezzing objects is blocked by active RLVa @rez restriction.")
                }
                McpExecutionResult(text = "Rezzed ${preset.label} 2m ahead of avatar.")
            }

            "rename_object" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val localId = arguments.argLong("localId")
                    ?: return McpExecutionResult(isError = true, text = "Missing integer 'localId'.")
                val name = arguments.argTrimmedOrNull("name")?.take(63).orEmpty()
                if (name.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Missing non-empty 'name'.")
                }
                val desc = arguments.argTrimmedOrNull("description")?.take(127).orEmpty()
                session.renameObjectResult(localId, name, desc).toMcpErrorOrNull()?.let { return it }
                McpExecutionResult(text = "Renamed object #$localId to '$name'.")
            }

            // ---- Emergency full-MCP: UI automation & diagnostics ----
            "capture_ui" -> captureUiTool(arguments)

            "get_ui_tree" -> getUiTreeTool(arguments)

            "ui_interact" -> uiInteractTool(arguments)

            "get_diagnostics_bundle" -> diagnosticsBundleTool(arguments)

            "get_mcp_status" -> McpExecutionResult(text = buildMcpStatusJson())

            "trigger_bug_report" -> triggerBugReportTool(arguments)

            "edit_object" -> editObjectTool(arguments)

            "voice_media_control" -> voiceMediaControlTool(arguments)

            "get_social_summary" -> McpExecutionResult(text = buildSocialSummaryJson())

            else -> McpExecutionResult(isError = true, text = "Unhandled MCP tool: $toolName")
        }
    }

    override suspend fun readResource(uri: String): McpExecutionResult = when (uri) {
        "linkpoint://app/state" -> McpExecutionResult(text = buildAppStateJson())
        "linkpoint://app/diagnostics" -> McpExecutionResult(text = buildAppDiagnosticsJson(includeBreadcrumbs = true, includeMeshScan = false))
        "linkpoint://app/render-stats" -> McpExecutionResult(text = buildRenderStatsJson())
        "linkpoint://session/status" -> McpExecutionResult(text = buildSessionStatusJson())
        "linkpoint://region/current" -> McpExecutionResult(text = buildRegionJson())
        "linkpoint://scene/nearby-avatars" -> McpExecutionResult(text = buildNearbyAvatarsJson())
        "linkpoint://scene/nearby-objects" -> searchSceneObjects(buildJsonObject { put("limit", 25) })
        "linkpoint://chat/recent" -> McpExecutionResult(text = buildRecentChatJson(25))
        "linkpoint://rlva/restrictions" -> McpExecutionResult(text = buildRlvaJson())
        "linkpoint://weather/current" -> McpExecutionResult(text = buildWeatherAndLookJson())
        "linkpoint://app/ui-tree" -> getUiTreeTool(buildJsonObject { put("includeDiagnostics", true) })
        "linkpoint://app/mcp-status" -> McpExecutionResult(text = buildMcpStatusJson())
        else -> McpExecutionResult(isError = true, text = "Unknown resource URI: $uri")
    }

    override fun onKillSwitchTriggered() {
        host.stopWalkToWaypoint("Halted by MCP Kill Switch")
        if (host.session.state.value == ConnectionState.CONNECTED) {
            host.session.setMovement(0, 0, 0, fly = false, fromAutoPilot = false)
        }
    }

    private suspend fun controlMovement(arguments: JsonObject): McpExecutionResult = applyMcpMovement(
        session = host.session,
        arguments = arguments,
        onSetHoverHeight = { h -> host.setLocalHoverHeight(h, syncImmediately = true) },
        onStopWalkToWaypoint = { reason -> host.stopWalkToWaypoint(reason) },
    )

    companion object {
        internal const val TAG = "McpSessionBridgeImpl"

        fun resolveGraphicsPreset(
            raw: String,
            recommendedPreset: GraphicsPreset,
        ): GraphicsPreset? = resolveMcpGraphicsPreset(raw = raw, recommendedPreset = recommendedPreset)

        suspend fun applyMcpMovement(
            session: ViewerSession,
            arguments: JsonObject,
            onSetHoverHeight: (Float) -> Unit = {},
            onStopWalkToWaypoint: (String) -> Unit = {},
        ): McpExecutionResult = applyMcpMovementInternal(
            session = session,
            arguments = arguments,
            onSetHoverHeight = onSetHoverHeight,
            onStopWalkToWaypoint = onStopWalkToWaypoint,
        )

        fun isTrashFolderOrDescendant(
            inv: InventoryState,
            folderId: UUID,
        ): Boolean = isMcpTrashFolderOrDescendant(inv = inv, folderId = folderId)

        fun isCurrentOutfitFolderOrDescendant(
            inv: InventoryState,
            folderId: UUID,
        ): Boolean = isMcpCurrentOutfitFolderOrDescendant(inv = inv, folderId = folderId)

        fun resolveOutfitFolderByQuery(
            inv: InventoryState,
            myOutfitsId: UUID?,
            query: String,
        ): InventoryFolder? = resolveMcpOutfitFolderByQuery(inv = inv, myOutfitsId = myOutfitsId, query = query)

        fun resolvePersonalItemByQuery(
            inv: InventoryState,
            query: String,
            preferredWornItemIds: Set<UUID> = emptySet(),
            includeCurrentOutfit: Boolean = false,
        ): InventoryItem? = resolveMcpPersonalItemByQuery(
            inv = inv,
            query = query,
            preferredWornItemIds = preferredWornItemIds,
            includeCurrentOutfit = includeCurrentOutfit,
        )

        fun resolveDetachItemByQuery(
            inv: InventoryState,
            query: String,
            preferredWornItemIds: Set<UUID> = emptySet(),
        ): InventoryItem? = resolveMcpDetachItemByQuery(
            inv = inv,
            query = query,
            preferredWornItemIds = preferredWornItemIds,
        )

        fun attachInventoryItemForMcpWear(
            session: ViewerSession,
            item: InventoryItem,
        ): OutfitActionResult = attachInventoryItemForMcpWearInternal(session = session, item = item)

        suspend fun executeWearOrDetachInventory(
            arguments: JsonObject,
            isConnected: () -> Boolean,
            canOpenInventory: () -> Boolean = { true },
            inventory: () -> InventoryState,
            myOutfitsFolderId: () -> UUID?,
            wornItemIds: () -> Set<UUID>,
            fetchFolder: suspend (UUID) -> Unit,
            wearOutfitFolder: suspend (UUID, Boolean) -> OutfitActionResult,
            attachItem: (InventoryItem) -> OutfitActionResult,
            takeOffOrDetachItem: (InventoryItem) -> OutfitActionResult,
            resolveAttachmentPointName: (UUID) -> String?,
            detachItemById: (UUID, String) -> OutfitActionResult,
        ): McpExecutionResult = executeMcpWearOrDetachInventory(
            arguments = arguments,
            isConnected = isConnected,
            canOpenInventory = canOpenInventory,
            inventory = inventory,
            myOutfitsFolderId = myOutfitsFolderId,
            wornItemIds = wornItemIds,
            fetchFolder = fetchFolder,
            wearOutfitFolder = wearOutfitFolder,
            attachItem = attachItem,
            takeOffOrDetachItem = takeOffOrDetachItem,
            resolveAttachmentPointName = resolveAttachmentPointName,
            detachItemById = detachItemById,
        )
    }
}
