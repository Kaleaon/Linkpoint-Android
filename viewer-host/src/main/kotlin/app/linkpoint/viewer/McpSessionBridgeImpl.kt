package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.editObjectTransformResult
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.renameObjectResult
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sendInstantMessageResult
import app.linkpoint.core.teleportResult
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.math.sqrt

/**
 * Names of transform axis groups that were provided incompletely (1 or 2 of 3 axes).
 * A group with 0 axes was not provided and is preserved by the session API; a group
 * with all 3 axes is complete. Anything in between needs the object's current values
 * from the scene snapshot to fill the missing axes.
 */
fun incompleteTransformGroups(
    positionAxisCount: Int,
    rotationAxisCount: Int,
    scaleAxisCount: Int,
): List<String> = buildList {
    if (positionAxisCount in 1..2) add("position (x/y/z)")
    if (rotationAxisCount in 1..2) add("rotation (rotationX/Y/Z)")
    if (scaleAxisCount in 1..2) add("scale (scaleX/Y/Z)")
}

/**
 * Live bridge connecting [app.linkpoint.core.mcp.McpLocalServer] tools & resources to [ViewerHost],
 * [app.linkpoint.core.ViewerSession], full-app UI navigation, session lifecycle, graphics/settings,
 * dynamic weather, cinematic photography, avatar posing, and the live [McpAppTestRunner] QA harness.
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
                if (channel == 0 && !session.rlva.canSendChat(0)) {
                    return McpExecutionResult(isError = true, text = "Local chat is blocked by active RLVa @sendchat restriction.")
                }
                session.sendChat(message, chatType = chatType, channel = channel)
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

    // ---- Full App Control Implementations ------------------------------------------------------

    private suspend fun navigateApp(arguments: JsonObject): McpExecutionResult {
        val rawTab = arguments.argUpperOrNull("tab")
        val rawMore = arguments.argUpperOrNull("moreScreen")
        val rawTool = arguments.argUpperOrNull("worldTool")
        val zenMode = arguments.argBoolean("zenMode")
        val rawOverlay = arguments.argUpperOrNull("startupOverlay")

        val validTabs = setOf("CHAT", "PEOPLE", "RADAR", "MAP", "WORLD", "MORE")
        if (rawTab != null && rawTab !in validTabs) {
            return McpExecutionResult(isError = true, text = "Unknown tab '$rawTab'. Use one of: ${validTabs.joinToString(", ")}")
        }
        val validOverlays = setOf("NONE", "SETTINGS", "CONTROLS", "DEVELOPER_SETTINGS", "DIAGNOSTICS", "MCP_AGENT")
        if (rawOverlay != null && rawOverlay !in validOverlays) {
            return McpExecutionResult(isError = true, text = "Unknown startupOverlay '$rawOverlay'. Use one of: ${validOverlays.joinToString(", ")}")
        }

        val clearMore = rawMore == "NONE"
        val effectiveTab = if (!rawMore.isNullOrBlank() && rawTab == null) "MORE" else rawTab
        val effectiveMore = if (clearMore) null else rawMore
        val stamp = host.requestAppNavigation(
            tab = effectiveTab,
            moreScreen = effectiveMore,
            clearMoreScreen = clearMore,
            worldTool = rawTool,
            zenMode = zenMode,
            startupOverlay = rawOverlay,
        )

        // Wait until Compose consumes the request stamp from each requested pending* flow
        // and reports the matching active* route (unmounted destinations leave pending*
        // unconsumed so settled honestly reports false).
        fun settledNow(): Boolean {
            if (effectiveTab != null) {
                if (host.pendingTabNavigation.value?.first == stamp) return false
                if (!host.activeAppTab.value.equals(effectiveTab, ignoreCase = true)) return false
            }
            if (clearMore) {
                if (host.pendingMoreNavigation.value?.first == stamp) return false
                if (host.activeMoreSubscreen.value != null) return false
            }
            if (effectiveMore != null) {
                if (host.pendingMoreNavigation.value?.first == stamp) return false
                if (!(host.activeMoreSubscreen.value ?: "NONE").equals(effectiveMore, ignoreCase = true)) {
                    return false
                }
            }
            if (rawTool != null) {
                if (host.pendingWorldToolNavigation.value?.first == stamp) return false
                if (!host.activeWorldToolName.value.equals(rawTool, ignoreCase = true)) return false
            }
            if (zenMode != null) {
                if (host.pendingZenModeRequest.value?.first == stamp) return false
                if (host.zenModeActive.value != zenMode) return false
            }
            if (rawOverlay != null) {
                if (host.pendingStartupOverlayNavigation.value?.first == stamp) return false
                if (!host.activeStartupOverlay.value.equals(rawOverlay, ignoreCase = true)) return false
            }
            return true
        }
        var settled = settledNow()
        var waitedMs = 0L
        while (!settled && waitedMs < 500L) {
            delay(25L)
            waitedMs += 25L
            settled = settledNow()
        }
        return McpExecutionResult(
            text = buildJsonObject {
                put("navigated", true)
                put("settled", settled)
                put("connectionState", host.session.state.value.name)
                put("activeTab", host.activeAppTab.value)
                put("activeMoreScreen", host.activeMoreSubscreen.value ?: "NONE")
                put("activeWorldTool", host.activeWorldToolName.value)
                put("zenMode", host.zenModeActive.value)
                put("startupOverlay", host.activeStartupOverlay.value)
            }.toString(),
        )
    }

    private suspend fun manageSession(arguments: JsonObject): McpExecutionResult {
        val action = arguments.argLower("action")
        val gridKeyArg = arguments.argTrimmedOrNull("gridKey")
        val residentNameArg = arguments.argTrimmedOrNull("residentName")
        val passwordArg = arguments.argString("password").orEmpty()
        val startLocationArg = arguments.argTrimmedOrNull("startLocation")
        val shareableArg = arguments.argBoolean("shareable") ?: false

        return when (action) {
            "start_local_grid" -> {
                host.startLocalGrid(shareable = shareableArg)
                repeat(15) {
                    val st = LocalGridRuntime.status.value
                    if (st is LocalGridStatus.Hosting || st is LocalGridStatus.Failed) return@repeat
                    delay(100L)
                }
                when (val st = LocalGridRuntime.status.value) {
                    is LocalGridStatus.Hosting -> McpExecutionResult(
                        text = buildJsonObject {
                            put("status", "Hosting")
                            put("loginUrl", st.loginUrl)
                            put("shareable", st.shareable)
                        }.toString(),
                    )

                    is LocalGridStatus.Failed -> McpExecutionResult(isError = true, text = "Local grid failed: ${st.message}")

                    else -> McpExecutionResult(text = "{\"status\":\"Starting\",\"shareable\":$shareableArg}")
                }
            }

            "stop_local_grid" -> {
                host.stopLocalGrid()
                McpExecutionResult(text = "Local region server stopped.")
            }

            "logout" -> {
                if (host.session.state.value == ConnectionState.DISCONNECTED) {
                    McpExecutionResult(text = "Already disconnected.")
                } else {
                    host.logout()
                    McpExecutionResult(text = "Logout initiated.")
                }
            }

            "switch_alt" -> {
                val accounts = host.savedAccounts.value
                val match = accounts.firstOrNull { acc ->
                    (residentNameArg == null || acc.residentName.equals(residentNameArg, ignoreCase = true)) &&
                        (gridKeyArg == null || acc.gridKey.equals(gridKeyArg, ignoreCase = true))
                } ?: return McpExecutionResult(isError = true, text = "No matching saved account profile found.")
                if (!host.prefs.tosAccepted(match.gridKey)) {
                    return McpExecutionResult(isError = true, text = "Terms of Service not yet accepted for grid '${match.gridKey}'.")
                }
                host.switchToSavedAccount(match)
                McpExecutionResult(text = "Switching session to saved account '${match.residentName}' on '${match.gridLabel}'.")
            }

            "login_saved" -> {
                if (host.session.state.value != ConnectionState.DISCONNECTED) {
                    return McpExecutionResult(isError = true, text = "Already connected or connecting; logout first or use switch_alt.")
                }
                val accounts = host.savedAccounts.value
                val match = accounts.firstOrNull { acc ->
                    (residentNameArg == null || acc.residentName.equals(residentNameArg, ignoreCase = true)) &&
                        (gridKeyArg == null || acc.gridKey.equals(gridKeyArg, ignoreCase = true))
                } ?: return McpExecutionResult(isError = true, text = "No saved account found matching criteria.")
                val storedPwd = host.prefs.savedPassword(match.gridKey, match.residentName)
                if (storedPwd.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "No encrypted Keystore password saved for '${match.residentName}'.")
                }
                val targetGrid = Grid.byKey(match.gridKey, host.customGrids.value)
                if (!host.prefs.tosAccepted(targetGrid.key)) {
                    return McpExecutionResult(isError = true, text = "Terms of Service must be accepted on LoginScreen for '${targetGrid.label}'.")
                }
                host.login(
                    grid = targetGrid,
                    name = match.residentName,
                    password = storedPwd,
                    remember = true,
                    start = startLocationArg ?: match.startLocation,
                    mfaToken = "",
                    savePassword = true,
                    tosAccepted = true,
                )
                McpExecutionResult(text = "Login initiated with saved credentials for '${match.residentName}' on '${targetGrid.label}'.")
            }

            "login_credentials" -> {
                if (host.session.state.value != ConnectionState.DISCONNECTED) {
                    return McpExecutionResult(isError = true, text = "Already connected or connecting; logout first or use switch_alt.")
                }
                val resolvedName = residentNameArg?.takeIf { it.isNotBlank() }
                    ?: return McpExecutionResult(isError = true, text = "Missing 'residentName'.")
                if (passwordArg.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Missing 'password'.")
                }
                val targetGrid = Grid.byKey(gridKeyArg ?: host.prefs.gridKey, host.customGrids.value)
                if (!host.prefs.tosAccepted(targetGrid.key)) {
                    return McpExecutionResult(isError = true, text = "Terms of Service must be accepted on LoginScreen for '${targetGrid.label}'.")
                }
                host.login(
                    grid = targetGrid,
                    name = resolvedName,
                    password = passwordArg,
                    remember = true,
                    start = startLocationArg ?: host.prefs.startLocation,
                    mfaToken = "",
                    savePassword = false,
                    tosAccepted = true,
                )
                McpExecutionResult(text = "Login initiated for '$resolvedName' on '${targetGrid.label}'.")
            }

            else -> McpExecutionResult(
                isError = true,
                text = "Unsupported manage_session action '$action'. Use login_saved, login_credentials, switch_alt, logout, start_local_grid, or stop_local_grid.",
            )
        }
    }

    private fun configureViewerSettings(arguments: JsonObject): McpExecutionResult {
        if (arguments.argBoolean("rlvaEnabled") == false) {
            return McpExecutionResult(isError = true, text = "Disabling RLVa is not permitted via MCP; toggle RLVa interactively in the app.")
        }
        val applied = ArrayList<String>()

        arguments.argNonBlank("renderBackend")?.let { raw ->
            val backend = when (raw.lowercase()) {
                "filament", "pbr" -> RenderEngineBackend.FILAMENT

                "gles", "opengl_es", "opengles", "lumiya" -> RenderEngineBackend.OPENGL_ES

                else -> RenderEngineBackend.entries.firstOrNull {
                    it.key.equals(raw, true) || it.name.equals(raw, true)
                } ?: return McpExecutionResult(isError = true, text = "Unknown renderBackend '$raw'. Use 'filament' or 'opengl_es'.")
            }
            host.setRenderEngineBackend(backend)
            applied += "renderBackend=${backend.shortLabel}"
        }

        arguments.argNonBlank("graphicsPreset")?.let { raw ->
            val isRecommended = raw.equals("recommended", ignoreCase = true)
            val preset = resolveGraphicsPreset(raw, host.recommendedGraphicsPreset)
                ?: return McpExecutionResult(isError = true, text = "Unknown graphicsPreset '$raw'. Use low, medium, high, ultra, or recommended.")
            if (isRecommended) {
                host.resetGraphicsToRecommended()
            } else {
                host.applyGraphicsPreset(preset)
            }
            applied += if (isRecommended) {
                "graphicsPreset=${preset.label} (recommended)"
            } else {
                "graphicsPreset=${preset.label}"
            }
        }

        arguments.argBoolean("showRenderStats")?.let { v ->
            host.setShowRenderStats(v)
            applied += "showRenderStats=$v"
        }
        arguments.argBoolean("developerMode")?.let { v ->
            host.setDeveloperModeEnabled(v)
            applied += "developerMode=$v"
        }
        arguments.argBoolean("performanceMonitor")?.let { v ->
            host.setPerformanceMonitorEnabled(v)
            applied += "performanceMonitor=$v"
        }
        arguments.argFloat("drawDistanceMeters")?.let { meters ->
            val clamped = meters.coerceIn(32f, 512f)
            host.setDrawDistanceMeters(clamped)
            applied += "drawDistanceMeters=${clamped.toInt()}"
        }
        arguments.argNonBlank("palette")?.let { key ->
            host.setPalette(key)
            applied += "palette=${host.palette.value}"
        }
        arguments.argNonBlank("layout")?.let { key ->
            host.setLayout(key)
            applied += "layout=${host.layout.value}"
        }
        arguments.argBoolean("rlvaEnabled")?.let { v ->
            host.setRlvaEnabled(v)
            applied += "rlvaEnabled=$v"
        }
        arguments.argBoolean("miniMapVisible")?.let { v ->
            host.setMiniMapVisible(v)
            applied += "miniMapVisible=$v"
        }
        arguments.argBoolean("aoEnabled")?.let { v ->
            host.setAoEnabled(v)
            applied += "aoEnabled=$v"
        }
        arguments.argFloat("localHoverHeight")?.let { z ->
            host.setLocalHoverHeight(z, syncImmediately = true)
            applied += "localHoverHeight=${host.localHoverHeight.value}"
        }
        arguments.argBoolean("privacyShieldEnabled")?.let { v ->
            host.setPrivacyShieldManualEnabled(v)
            applied += "privacyShieldEnabled=$v"
        }
        arguments.argBoolean("spokenReadoutEnabled")?.let { v ->
            host.setSpokenReadoutEnabled(v)
            applied += "spokenReadoutEnabled=$v"
        }

        if (applied.isEmpty()) {
            return McpExecutionResult(isError = true, text = "No recognized setting fields were supplied.")
        }
        return McpExecutionResult(text = "Updated settings: ${applied.joinToString(", ")}")
    }

    private suspend fun captureViewportAndScene(arguments: JsonObject): McpExecutionResult {
        val includeScene = arguments.argBoolean("includeScene") ?: true
        val includeSnapshot = arguments.argBoolean("includeSnapshot") ?: true
        val resolveMissingNames = arguments.argBoolean("resolveMissingNames") ?: false

        val bundle = host.captureFullSceneForBugReport(
            includeScene = includeScene,
            includeSnapshot = includeSnapshot,
            resolveMissingNames = resolveMissingNames,
        )
        val snap = bundle.snapshot
        val b64 = if (includeSnapshot && snap != null && snap.jpegBytes.isNotEmpty()) {
            Base64.Default.encode(snap.jpegBytes)
        } else {
            null
        }
        val payload = buildJsonObject {
            put("sceneObjectCount", bundle.sceneObjectCount)
            put("sceneDrawnCount", bundle.sceneDrawnCount)
            put("hasViewportImage", b64 != null)
            put("imageWidthPx", snap?.width ?: 0)
            put("imageHeightPx", snap?.height ?: 0)
            put("activeBackend", host.renderBackendStatus.value.activeBackend.shortLabel)
            if (includeScene) {
                put("sceneMarkdown", bundle.sceneReportMarkdown.take(16_000))
                put("sceneJson", bundle.sceneReportJson)
            }
        }.toString()

        return McpExecutionResult(
            text = payload,
            imageBase64 = b64,
            imageMimeType = if (b64 != null) snap?.mimeType ?: "image/jpeg" else null,
        )
    }

    private suspend fun assertAppState(arguments: JsonObject): McpExecutionResult {
        val failures = ArrayList<String>()
        val actualConn = host.session.state.value.name
        val actualTab = host.activeAppTab.value
        val actualMore = host.activeMoreSubscreen.value ?: "NONE"
        val actualRegion = host.session.region.value?.name ?: "—"
        val actualBackend = host.renderBackendStatus.value.activeBackend.shortLabel

        arguments.argNonBlank("expectedConnectionState")?.let { exp ->
            if (!actualConn.equals(exp, ignoreCase = true)) {
                failures += "Expected connectionState=$exp but was $actualConn"
            }
        }
        arguments.argNonBlank("expectedTab")?.let { exp ->
            if (!actualTab.equals(exp, ignoreCase = true)) {
                failures += "Expected activeTab=$exp but was $actualTab"
            }
        }
        arguments.argNonBlank("expectedMoreScreen")?.let { exp ->
            if (!actualMore.equals(exp, ignoreCase = true)) {
                failures += "Expected activeMoreScreen=$exp but was $actualMore"
            }
        }
        arguments.argNonBlank("expectedRegionContains")?.let { exp ->
            if (!actualRegion.contains(exp, ignoreCase = true)) {
                failures += "Expected regionName containing '$exp' but was '$actualRegion'"
            }
        }
        arguments.argNonBlank("expectedRenderBackend")?.let { exp ->
            val backendObj = host.renderBackendStatus.value.activeBackend
            val matches = backendObj.key.equals(exp, true) ||
                backendObj.shortLabel.equals(exp, true) ||
                backendObj.name.equals(exp, true)
            if (!matches) {
                failures += "Expected renderBackend=$exp but was $actualBackend"
            }
        }
        if (arguments.argBoolean("requireZeroShaderErrors") == true) {
            val failedShaders = MobileMaterialCompiler.records.value.filter { !it.error.isNullOrBlank() }
            if (failedShaders.isNotEmpty()) {
                failures += "Found ${failedShaders.size} failed shader(s): ${failedShaders.joinToString { it.name }}"
            }
        }
        if (arguments.argBoolean("requireNoActiveRecoveryError") == true) {
            host.errorRecoveryManager.activeError.value?.let { err ->
                failures += "Active recovery error [${err.code}]: ${err.message}"
            }
        }
        var uiTextFound: Boolean? = null
        var uiTestTagFound: Boolean? = null
        val expectedUiText = arguments.argNonBlank("expectedUiText")
        val expectedUiTestTag = arguments.argNonBlank("expectedUiTestTag")
        if (expectedUiText != null || expectedUiTestTag != null) {
            val denial = subCapabilityDenial("get_ui_tree", "UI assertions blocked", "assert_app_state")
            if (denial != null) {
                failures += denial
            } else {
                val tree = try {
                    ViewerHostBridge.mcpUiTree(maxNodes = 1000, maxDepth = 64, includeDiagnostics = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += "UI tree unavailable for UI assertions: ${e.message ?: e::class.simpleName}"
                    null
                }
                if (tree != null) {
                    if (expectedUiText != null) {
                        uiTextFound = mcpUiTreeContainsText(tree.nodes, expectedUiText)
                        if (uiTextFound != true) {
                            failures += "Expected UI text containing '$expectedUiText' was not found in the UI tree"
                        }
                    }
                    if (expectedUiTestTag != null) {
                        uiTestTagFound = mcpUiTreeContainsTestTag(tree.nodes, expectedUiTestTag)
                        if (uiTestTagFound != true) {
                            failures += "Expected UI testTag '$expectedUiTestTag' was not found in the UI tree"
                        }
                    }
                }
            }
        }

        val passed = failures.isEmpty()
        val body = buildJsonObject {
            put("passed", passed)
            put(
                "actual",
                buildJsonObject {
                    put("connectionState", actualConn)
                    put("activeTab", actualTab)
                    put("activeMoreScreen", actualMore)
                    put("regionName", actualRegion)
                    put("renderBackend", actualBackend)
                    uiTextFound?.let { put("uiTextFound", it) }
                    uiTestTagFound?.let { put("uiTestTagFound", it) }
                },
            )
            put("failures", buildJsonArray { failures.forEach { add(JsonPrimitive(it)) } })
        }.toString()
        return McpExecutionResult(isError = !passed, text = body)
    }

    private suspend fun controlMovement(arguments: JsonObject): McpExecutionResult = applyMcpMovement(
        session = host.session,
        arguments = arguments,
        onSetHoverHeight = { h -> host.setLocalHoverHeight(h, syncImmediately = true) },
        onStopWalkToWaypoint = { reason -> host.stopWalkToWaypoint(reason) },
    )

    companion object {
        private const val TAG = "McpSessionBridgeImpl"

        fun resolveGraphicsPreset(
            raw: String,
            recommendedPreset: GraphicsPreset,
        ): GraphicsPreset? {
            val normalized = raw.trim().lowercase(Locale.ROOT)
            if (normalized.isEmpty()) return null
            return when (normalized) {
                "recommended" -> recommendedPreset

                "medium", "balanced" -> GraphicsPreset.MID

                else -> GraphicsPreset.entries.firstOrNull {
                    it.key.equals(normalized, ignoreCase = true) ||
                        it.name.equals(normalized, ignoreCase = true) ||
                        it.label.equals(normalized, ignoreCase = true)
                }
            }
        }

        suspend fun applyMcpMovement(
            session: app.linkpoint.core.ViewerSession,
            arguments: JsonObject,
            onSetHoverHeight: (Float) -> Unit = {},
            onStopWalkToWaypoint: (String) -> Unit = {},
        ): McpExecutionResult {
            if (session.state.value != ConnectionState.CONNECTED) {
                return McpExecutionResult(isError = true, text = "Not connected to a region.")
            }
            arguments.argFloat("hoverHeightMeters")?.let(onSetHoverHeight)
            val action = arguments.argLower("action")
            val flyRequested = arguments.argBoolean("fly") ?: session.isFlying.value
            val durationMs = arguments.argLong("durationMs")?.coerceIn(50L, 3000L)

            var forward = 0
            var strafe = 0
            var up = 0
            var turn = 0
            var fly = flyRequested

            when (action) {
                "forward" -> forward = 1

                "back", "backward" -> forward = -1

                "left", "strafe_left" -> strafe = 1

                "right", "strafe_right" -> strafe = -1

                "up", "ascend" -> {
                    up = 1
                    fly = true
                }

                "down", "descend" -> up = -1

                "turn_left" -> turn = 1

                "turn_right" -> turn = -1

                "fly_on" -> {
                    if (!session.rlva.canFly()) {
                        return McpExecutionResult(isError = true, text = "Flying is restricted by active RLVa @fly lock.")
                    }
                    session.setFlying(true)
                    return McpExecutionResult(text = "Applied locomotion 'fly_on' (fly=true).")
                }

                "fly_off" -> {
                    session.setFlying(false)
                    return McpExecutionResult(text = "Applied locomotion 'fly_off' (fly=false).")
                }

                "stop" -> {
                    onStopWalkToWaypoint("Stopped by MCP agent")
                    session.setMovement(0, 0, 0, fly = false, fromAutoPilot = false)
                    return McpExecutionResult(text = "Movement stopped.")
                }

                else -> return McpExecutionResult(
                    isError = true,
                    text = "Unsupported action '$action'. Use forward, back, left, right, up, down, turn_left, turn_right, fly_on, fly_off, or stop.",
                )
            }

            if (fly && !session.rlva.canFly()) {
                return McpExecutionResult(isError = true, text = "Flying is restricted by active RLVa @fly lock.")
            }

            session.setMovement(forward = forward, strafe = strafe, up = up, fly = fly, turn = turn, fromAutoPilot = false)
            if (durationMs != null && (forward != 0 || strafe != 0 || up != 0 || turn != 0)) {
                delay(durationMs)
                session.setMovement(0, 0, 0, fly = fly, turn = 0, fromAutoPilot = false)
                return McpExecutionResult(text = "Executed movement '$action' for ${durationMs}ms (fly=$fly).")
            }
            return McpExecutionResult(text = "Applied locomotion '$action' (fly=$fly).")
        }

        fun isTrashFolderOrDescendant(
            inv: InventoryState,
            folderId: UUID,
        ): Boolean {
            val trashId = inv.trashFolderId()
            return inv.folders[folderId]?.typeDefault == 14 ||
                folderId == trashId ||
                inv.isFolderInTrash(folderId) ||
                (trashId != null && inv.isInSubtree(folderId, trashId))
        }

        fun isCurrentOutfitFolderOrDescendant(
            inv: InventoryState,
            folderId: UUID,
        ): Boolean {
            val cofId = inv.currentOutfitFolderId()
            return folderId == cofId || inv.isCurrentOutfitFolder(folderId)
        }

        fun resolveOutfitFolderByQuery(
            inv: InventoryState,
            myOutfitsId: UUID?,
            query: String,
        ): InventoryFolder? {
            val trimmed = query.trim()
            if (myOutfitsId == null || trimmed.isEmpty()) return null
            val candidates = inv.folders.values.filter { folder ->
                folder.id != myOutfitsId &&
                    inv.isInSubtree(folder.id, myOutfitsId) &&
                    !isTrashFolderOrDescendant(inv, folder.id) &&
                    !isCurrentOutfitFolderOrDescendant(inv, folder.id) &&
                    !inv.isLibraryFolder(folder.id) &&
                    folder.name.contains(trimmed, ignoreCase = true)
            }
            if (candidates.isEmpty()) return null
            return candidates.minWith(
                compareBy<InventoryFolder>(
                    { if (it.name.trim().equals(trimmed, ignoreCase = true)) 0 else 1 },
                    { it.name.lowercase(Locale.ROOT) },
                    { it.name },
                    { it.id.toString() },
                ),
            )
        }

        fun resolvePersonalItemByQuery(
            inv: InventoryState,
            query: String,
            preferredWornItemIds: Set<UUID> = emptySet(),
            includeCurrentOutfit: Boolean = false,
        ): InventoryItem? {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return null
            val candidates = ArrayList<Pair<InventoryItem, Int>>()
            for ((folderId, folderItems) in inv.items) {
                if (inv.isLibraryFolder(folderId)) continue
                if (isTrashFolderOrDescendant(inv, folderId)) continue
                val folderInCurrentOutfit = isCurrentOutfitFolderOrDescendant(inv, folderId)
                if (!includeCurrentOutfit && folderInCurrentOutfit) continue
                for (item in folderItems) {
                    if (inv.isLibraryItem(item)) continue
                    if (inv.isItemOrTargetInTrash(item)) continue
                    val inCurrentOutfit = folderInCurrentOutfit || inv.isItemInCurrentOutfit(item)
                    if (!includeCurrentOutfit && inCurrentOutfit) continue
                    if (item.assetType == ViewerSession.AT_LINK_FOLDER) continue
                    if (!item.name.contains(trimmed, ignoreCase = true)) continue
                    val effectiveType = inv.effectiveAssetType(item)
                    if (effectiveType != 5 && effectiveType != 6 && effectiveType != 13 && effectiveType != 49 && effectiveType != ViewerSession.AT_LINK) continue
                    candidates.add(item to effectiveType)
                }
            }
            if (candidates.isEmpty()) return null
            return candidates.minWith(
                compareBy<Pair<InventoryItem, Int>>(
                    { (item, _) -> if (preferredWornItemIds.isEmpty() || isWornInventoryMatch(inv, item, preferredWornItemIds)) 0 else 1 },
                    { (item, _) -> if (item.name.trim().equals(trimmed, ignoreCase = true)) 0 else 1 },
                    { (_, effectiveType) -> if (effectiveType == ViewerSession.AT_LINK) 1 else 0 },
                    { (item, _) -> if (inv.isItemInCurrentOutfit(item)) 1 else 0 },
                    { (item, _) -> item.name.lowercase(Locale.ROOT) },
                    { (item, _) -> item.name },
                    { (item, _) -> item.id.toString() },
                ),
            ).first
        }

        fun resolveDetachItemByQuery(
            inv: InventoryState,
            query: String,
            preferredWornItemIds: Set<UUID> = emptySet(),
        ): InventoryItem? = resolvePersonalItemByQuery(
            inv = inv,
            query = query,
            preferredWornItemIds = preferredWornItemIds,
            includeCurrentOutfit = true,
        )

        private fun isWornInventoryMatch(
            inv: InventoryState,
            item: InventoryItem,
            wornItemIds: Set<UUID>,
        ): Boolean {
            if (wornItemIds.isEmpty()) return false
            val targetId = inv.linkTargetId(item)
            return item.id in wornItemIds || targetId in wornItemIds
        }

        fun attachInventoryItemForMcpWear(
            session: ViewerSession,
            item: InventoryItem,
        ): OutfitActionResult = session.attachInventoryItemResult(item, attachmentPt = 0, add = true)

        suspend fun executeWearOrDetachInventory(
            arguments: JsonObject,
            isConnected: () -> Boolean,
            inventory: () -> InventoryState,
            myOutfitsFolderId: () -> UUID?,
            wornItemIds: () -> Set<UUID>,
            fetchFolder: suspend (UUID) -> Unit,
            wearOutfitFolder: suspend (UUID, Boolean) -> OutfitActionResult,
            attachItem: (InventoryItem) -> OutfitActionResult,
            takeOffOrDetachItem: (InventoryItem) -> OutfitActionResult,
            resolveAttachmentPointName: (UUID) -> String?,
            detachItemById: (UUID, String) -> OutfitActionResult,
        ): McpExecutionResult {
            if (!isConnected()) {
                return McpExecutionResult(isError = true, text = "Not connected to a region.")
            }
            val action = arguments.argLower("action")
            val itemUuid = arguments.argTrimmedOrNull("itemUuid")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            val folderUuid = arguments.argTrimmedOrNull("folderUuid")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            val query = arguments.argTrimmed("query")
            val replaceOutfit = arguments.argBoolean("replaceOutfit") ?: true

            return when (action) {
                "wear_item" -> {
                    val inv = inventory()
                    val item = itemUuid?.let { inv.findItem(it) }
                        ?: resolvePersonalItemByQuery(inv, query)
                        ?: return McpExecutionResult(isError = true, text = "Matching inventory item not found.")
                    val result = attachItem(item)
                    if (result.isSuccess) {
                        McpExecutionResult(text = "Applied '${item.name}' to avatar.")
                    } else {
                        McpExecutionResult(isError = true, text = result.toUserMessage())
                    }
                }

                "detach_item" -> {
                    var inv = inventory()
                    var wornIds = wornItemIds()
                    var item = itemUuid?.let { inv.findItem(it) }
                        ?: resolveDetachItemByQuery(inv, query, preferredWornItemIds = wornIds)
                    var fetchErrorMessage: String? = null
                    if (itemUuid == null && query.isNotEmpty() && (item == null || !isWornInventoryMatch(inv, item, wornIds))) {
                        val cofId = inv.currentOutfitFolderId()
                        if (cofId != null && cofId !in inv.loaded) {
                            try {
                                fetchFolder(cofId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                fetchErrorMessage = e.message?.takeIf { it.isNotBlank() } ?: "Could not load Current Outfit folder."
                            }
                            inv = inventory()
                            wornIds = wornItemIds()
                            item = resolveDetachItemByQuery(inv, query, preferredWornItemIds = wornIds)
                        }
                    }
                    val result = if (item != null) {
                        takeOffOrDetachItem(item)
                    } else if (itemUuid != null) {
                        val pointName = resolveAttachmentPointName(itemUuid).orEmpty()
                        detachItemById(itemUuid, pointName)
                    } else {
                        return McpExecutionResult(isError = true, text = fetchErrorMessage ?: "Matching inventory item not found.")
                    }
                    if (result.isSuccess) {
                        McpExecutionResult(text = "Removed/detached '${item?.name ?: itemUuid}'.")
                    } else {
                        McpExecutionResult(isError = true, text = result.toUserMessage())
                    }
                }

                "wear_outfit" -> {
                    var inv = inventory()
                    if (folderUuid != null) {
                        if (isCurrentOutfitFolderOrDescendant(inv, folderUuid)) {
                            return McpExecutionResult(isError = true, text = "Current Outfit cannot be worn as an outfit folder.")
                        }
                        if (isTrashFolderOrDescendant(inv, folderUuid)) {
                            return McpExecutionResult(isError = true, text = "Restore this folder from Trash before wearing it as an outfit.")
                        }
                        if (inv.folders[folderUuid] == null) {
                            val myOutfitsId = myOutfitsFolderId()
                            if (myOutfitsId != null && myOutfitsId !in inv.loaded) {
                                try {
                                    fetchFolder(myOutfitsId)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Best-effort prefetch of My Outfits; fall back to wearOutfitFolderResult(folderUuid).
                                }
                                inv = inventory()
                                if (isCurrentOutfitFolderOrDescendant(inv, folderUuid)) {
                                    return McpExecutionResult(isError = true, text = "Current Outfit cannot be worn as an outfit folder.")
                                }
                                if (isTrashFolderOrDescendant(inv, folderUuid)) {
                                    return McpExecutionResult(isError = true, text = "Restore this folder from Trash before wearing it as an outfit.")
                                }
                            }
                        }
                        val folderLabel = inv.folders[folderUuid]?.name?.takeIf { it.isNotBlank() }
                            ?: query.takeIf { it.isNotBlank() }
                            ?: folderUuid.toString()
                        val result = try {
                            wearOutfitFolder(folderUuid, replaceOutfit)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            return McpExecutionResult(
                                isError = true,
                                text = e.message?.takeIf { it.isNotBlank() } ?: "Could not wear outfit '$folderLabel'.",
                            )
                        }
                        return if (result.isSuccess) {
                            McpExecutionResult(text = "Wearing outfit folder '$folderLabel' (replace=$replaceOutfit).")
                        } else {
                            McpExecutionResult(isError = true, text = result.toUserMessage())
                        }
                    }

                    if (query.isEmpty()) {
                        return McpExecutionResult(isError = true, text = "Matching outfit folder not found.")
                    }

                    var fetchErrorMessage: String? = null
                    val myOutfitsIdBefore = myOutfitsFolderId()
                    if (myOutfitsIdBefore != null && myOutfitsIdBefore !in inv.loaded) {
                        try {
                            fetchFolder(myOutfitsIdBefore)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            fetchErrorMessage = e.message?.takeIf { it.isNotBlank() } ?: "Could not load My Outfits folder."
                        }
                        inv = inventory()
                    }

                    val folder = resolveOutfitFolderByQuery(inv, myOutfitsFolderId(), query)
                        ?: return McpExecutionResult(isError = true, text = fetchErrorMessage ?: "Matching outfit folder not found.")
                    val result = try {
                        wearOutfitFolder(folder.id, replaceOutfit)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return McpExecutionResult(
                            isError = true,
                            text = e.message?.takeIf { it.isNotBlank() } ?: "Could not wear outfit '${folder.name}'.",
                        )
                    }
                    if (result.isSuccess) {
                        McpExecutionResult(text = "Wearing outfit folder '${folder.name}' (replace=$replaceOutfit).")
                    } else {
                        McpExecutionResult(isError = true, text = result.toUserMessage())
                    }
                }

                else -> McpExecutionResult(isError = true, text = "Unsupported action '$action'. Use wear_item, detach_item, or wear_outfit.")
            }
        }
    }

    private fun teleportHistoryAction(arguments: JsonObject): McpExecutionResult {
        val session = host.session
        val action = arguments.argLower("action")
        val recent = host.recentTeleportLocations.value

        return when (action) {
            "list" -> {
                val query = arguments.argString("query").orEmpty()
                val filtered = TeleportHistoryFilter.filter(recent, query)
                McpExecutionResult(
                    text = buildJsonObject {
                        put("count", filtered.size)
                        put(
                            "entries",
                            buildJsonArray {
                                filtered.forEachIndexed { idx, entry ->
                                    add(
                                        buildJsonObject {
                                            put("index", idx)
                                            put("regionName", entry.regionName)
                                            put("x", entry.x.toInt())
                                            put("y", entry.y.toInt())
                                            put("z", entry.z.toInt())
                                            put("timestampMs", entry.timestampMs)
                                        },
                                    )
                                }
                            },
                        )
                    }.toString(),
                )
            }

            "back" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                if (!session.rlva.canTeleportLocation()) {
                    return McpExecutionResult(isError = true, text = "Teleport blocked by active RLVa restriction.")
                }
                if (session.teleportBack()) {
                    McpExecutionResult(text = "Teleport Back initiated.")
                } else {
                    McpExecutionResult(isError = true, text = "No earlier teleport history location available.")
                }
            }

            "forward" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                if (!session.rlva.canTeleportLocation()) {
                    return McpExecutionResult(isError = true, text = "Teleport blocked by active RLVa restriction.")
                }
                if (session.teleportForward()) {
                    McpExecutionResult(text = "Teleport Forward initiated.")
                } else {
                    McpExecutionResult(isError = true, text = "No forward teleport history location available.")
                }
            }

            "home" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                checkMcpTeleportHomeRlvaAllowed(session.rlva)?.let { return it }
                session.teleportHome()
                McpExecutionResult(text = "Teleport Home initiated.")
            }

            "teleport_recent" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                if (!session.rlva.canTeleportLocation()) {
                    return McpExecutionResult(isError = true, text = "Teleport blocked by active RLVa restriction.")
                }
                val idx = arguments.argInt("index")
                val regionQuery = arguments.argTrimmedOrNull("regionName")
                    ?: arguments.argTrimmedOrNull("query")
                val target = when {
                    idx != null -> recent.getOrNull(idx)
                    !regionQuery.isNullOrBlank() -> TeleportHistoryFilter.filter(recent, regionQuery).firstOrNull()
                    else -> recent.firstOrNull()
                } ?: return McpExecutionResult(isError = true, text = "No matching recent teleport history entry found.")
                host.teleportToHistoryLocation(target)
                McpExecutionResult(text = "Teleporting to recent location ${target.displayLabel}.")
            }

            else -> McpExecutionResult(
                isError = true,
                text = "Unsupported teleport_history_action '$action'. Use list, back, forward, home, or teleport_recent.",
            )
        }
    }

    private fun sendSocialMessage(arguments: JsonObject): McpExecutionResult {
        val session = host.session
        val mode = arguments.argLower("mode")
        return when (mode) {
            "presence" -> {
                val pRaw = arguments.argTrimmed("presence")
                val status = PresenceStatus.entries.firstOrNull {
                    it.name.equals(pRaw, true) || it.label.equals(pRaw, true)
                } ?: return McpExecutionResult(isError = true, text = "Unknown presence '$pRaw'. Use online, away, or busy.")
                host.setPresenceStatus(status)
                McpExecutionResult(text = "Presence status updated to '${status.label}'.")
            }

            "im" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val msg = arguments.argTrimmedOrNull("message")?.take(1024).orEmpty()
                if (msg.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Message cannot be empty.")
                }
                val rawUuid = arguments.argTrimmedOrNull("targetUuid")
                val recipientName = arguments.argTrimmedOrNull("recipientName")
                val targetId = rawUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    ?: recipientName?.let { q ->
                        session.friends.value.firstOrNull { it.name?.contains(q, ignoreCase = true) == true }?.id
                            ?: session.nearby.value.firstOrNull { it.name?.contains(q, ignoreCase = true) == true }?.id
                    }
                    ?: return McpExecutionResult(isError = true, text = "Could not resolve resident targetUuid or recipientName.")
                if (!host.canSendImTo(targetId, recipientName)) {
                    return McpExecutionResult(isError = true, text = "Instant messaging is restricted by active RLVa @sendim lock.")
                }
                session.sendInstantMessageResult(targetId, msg, peerName = recipientName).toMcpErrorOrNull()?.let { return it }
                McpExecutionResult(text = "Sent IM to $targetId (${msg.length} chars).")
            }

            "group_chat" -> {
                if (session.state.value != ConnectionState.CONNECTED) {
                    return McpExecutionResult(isError = true, text = "Not connected to a region.")
                }
                val msg = arguments.argTrimmedOrNull("message")?.take(1024).orEmpty()
                if (msg.isEmpty()) {
                    return McpExecutionResult(isError = true, text = "Message cannot be empty.")
                }
                val rawUuid = arguments.argTrimmedOrNull("targetUuid")
                val groupName = arguments.argTrimmedOrNull("recipientName")
                val groupId = rawUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    ?: groupName?.let { q ->
                        session.groups.value.firstOrNull { it.name.contains(q, ignoreCase = true) }?.id
                    }
                    ?: return McpExecutionResult(isError = true, text = "Could not resolve group targetUuid or group name.")
                if (!host.canSendImTo(groupId)) {
                    return McpExecutionResult(isError = true, text = "Group chat is restricted by active RLVa @sendim lock.")
                }
                session.sendGroupChat(groupId, msg)
                McpExecutionResult(text = "Sent group chat to $groupId (${msg.length} chars).")
            }

            else -> McpExecutionResult(isError = true, text = "Unsupported social mode '$mode'. Use im, group_chat, or presence.")
        }
    }

    private suspend fun wearOrDetachInventory(arguments: JsonObject): McpExecutionResult {
        val session = host.session
        return executeWearOrDetachInventory(
            arguments = arguments,
            isConnected = { session.state.value == ConnectionState.CONNECTED },
            inventory = { session.inventory.value },
            myOutfitsFolderId = { session.myOutfitsFolderId() },
            wornItemIds = {
                val ids = HashSet<UUID>(session.wornAttachmentIds.value)
                for (wearables in session.wornWearables.value.values) {
                    for (wearable in wearables) {
                        val _ = ids.add(wearable.itemId)
                    }
                }
                ids
            },
            fetchFolder = { folderId -> session.fetchInventoryFolder(folderId) },
            wearOutfitFolder = { folderId, replace -> session.wearOutfitFolderResult(folderId, replace = replace) },
            attachItem = { item -> attachInventoryItemForMcpWear(session, item) },
            takeOffOrDetachItem = { item -> session.takeOffOrDetachItemResult(item) },
            resolveAttachmentPointName = { itemId -> session.resolveAttachmentPointName(itemId) },
            detachItemById = { itemId, pointName -> session.detachInventoryItemResult(itemId, pointName) },
        )
    }

    private fun triggerHudMacroTool(arguments: JsonObject): McpExecutionResult {
        val macroId = arguments.argNonBlank("macroId")
        val macroName = arguments.argNonBlank("macroName")
        if (macroId == null && macroName == null) {
            return McpExecutionResult(
                isError = true,
                text = "Specify 'macroId' or 'macroName' to trigger a saved HUD tap macro.",
            )
        }
        val result = when {
            macroId != null -> host.triggerHudTapMacroById(macroId)
            else -> host.triggerHudTapMacroByName(macroName!!)
        }
        return McpExecutionResult(
            isError = !result.succeeded,
            text = result.message,
        )
    }

    private fun selectAoSetTool(arguments: JsonObject): McpExecutionResult {
        val setIdArg = arguments.argTrimmed("setId")
        val setNameArg = arguments.argTrimmed("setName")
        val enabledArg = arguments.argBoolean("enabled")

        val profile = host.aoProfile.value
        val matchedSet = when {
            setIdArg.isNotEmpty() -> profile.sets.firstOrNull { it.id == setIdArg }

            setNameArg.isNotEmpty() -> profile.sets.firstOrNull {
                it.name.equals(setNameArg, ignoreCase = true)
            } ?: profile.sets.firstOrNull {
                it.name.contains(setNameArg, ignoreCase = true)
            }

            else -> null
        }

        if ((setIdArg.isNotEmpty() || setNameArg.isNotEmpty()) && matchedSet == null) {
            return McpExecutionResult(
                isError = true,
                text = "AO set '${setNameArg.ifEmpty { setIdArg }}' not found.",
            )
        }

        if (matchedSet != null) {
            host.selectAoSet(matchedSet.id)
        }
        if (enabledArg != null) {
            host.setAoEnabled(enabledArg)
        }
        val activeName = host.aoProfile.value.activeSet().name
        val activeEnabled = host.aoProfile.value.enabled
        return McpExecutionResult(
            text = "AO set '$activeName' selected (enabled=$activeEnabled).",
        )
    }

    private suspend fun setEepEnvironmentTool(arguments: JsonObject): McpExecutionResult {
        val session = host.session
        if (!session.rlva.canSetEnvironment()) {
            return McpExecutionResult(
                isError = true,
                text = "EEP environment change blocked by active RLVa @setenv restriction.",
            )
        }

        val mode = arguments.argLower("mode")
            .ifEmpty { "preset" }
        val presetArg = arguments.argTrimmed("preset")
        val itemUuidArg = arguments.argTrimmed("itemUuid")

        return when (mode) {
            "shared", "region" -> {
                host.auroraWeather.useSharedEnvironment()
                McpExecutionResult(text = "Reverted to shared parcel/region EEP environment.")
            }

            "inventory" -> {
                val tree = session.inventory.value
                val targetItem = if (itemUuidArg.isNotEmpty()) {
                    runCatching { UUID.fromString(itemUuidArg) }.getOrNull()?.let { tree.findItem(it) }
                } else if (presetArg.isNotEmpty()) {
                    tree.items.values.asSequence().flatten().firstOrNull { item ->
                        item.assetType == 56 &&
                            item.name.contains(presetArg, ignoreCase = true)
                    }
                } else {
                    null
                }
                if (targetItem == null) {
                    return McpExecutionResult(
                        isError = true,
                        text = "EEP settings item '${presetArg.ifEmpty { itemUuidArg }}' not found in loaded inventory.",
                    )
                }
                val parsed = runCatching { host.auroraWeather.applyInventorySettingsLocally(targetItem) }.getOrNull()
                if (parsed != null) {
                    McpExecutionResult(text = "Applied inventory EEP environment '${targetItem.name}'.")
                } else {
                    McpExecutionResult(
                        isError = true,
                        text = "Could not apply inventory EEP settings '${targetItem.name}'.",
                    )
                }
            }

            else -> {
                val skyName = presetArg.ifEmpty { "Midday" }
                if (skyName.equals("region", ignoreCase = true) || skyName.equals("shared", ignoreCase = true)) {
                    host.auroraWeather.useSharedEnvironment()
                    return McpExecutionResult(text = "Reverted to shared parcel/region EEP environment.")
                }
                val (azDeg, elDeg) = when (skyName.lowercase()) {
                    "sunrise" -> 90f to 8f
                    "midday", "noon" -> 180f to 62f
                    "sunset" -> 270f to 8f
                    "midnight", "night" -> 0f to -30f
                    else -> null to null
                }
                host.auroraWeather.setPhototoolsSkyPreset(
                    preset = skyName,
                    azimuthDeg = azDeg,
                    elevationDeg = elDeg,
                    activeAssetId = null,
                )
                McpExecutionResult(text = "Applied local EEP sky preset '$skyName'.")
            }
        }
    }

    // ---- Emergency full-MCP implementations ----------------------------------------------------

    private fun uiToolError(e: Exception): McpExecutionResult = McpExecutionResult(isError = true, text = e.message ?: "UI automation failed (${e::class.simpleName}).")

    private suspend fun captureUiTool(arguments: JsonObject): McpExecutionResult {
        val capture = try {
            ViewerHostBridge.mcpUiCapture(
                redactSensitive = arguments.argBoolean("redactSensitive") ?: true,
                redactChat = arguments.argBoolean("redactChat") ?: false,
                maxWidthPx = (arguments.argInt("maxWidthPx") ?: 1080).coerceIn(160, 4096),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return uiToolError(e)
        }
        val payload = buildJsonObject {
            put("widthPx", capture.widthPx)
            put("heightPx", capture.heightPx)
            put("sourceWidthPx", capture.sourceWidthPx)
            put("sourceHeightPx", capture.sourceHeightPx)
            put("method", capture.method)
            put("redactionsApplied", capture.redactions.size)
            put(
                "redactionReasons",
                buildJsonObject {
                    capture.redactions.groupingBy { it.reason }.eachCount()
                        .forEach { (reason, count) -> put(reason, count) }
                },
            )
            put("chatRedactionRequested", capture.chatRedactionRequested)
            put("chatRedactionApplied", capture.chatRedactionApplied)
            capture.limitation?.let { put("limitation", it) }
            put("activeTab", host.activeAppTab.value)
            put("activeMoreScreen", host.activeMoreSubscreen.value ?: "NONE")
        }.toString()
        return McpExecutionResult(
            text = payload,
            imageBase64 = Base64.Default.encode(capture.jpegBytes),
            imageMimeType = "image/jpeg",
        )
    }

    private suspend fun getUiTreeTool(arguments: JsonObject): McpExecutionResult {
        val tree = try {
            ViewerHostBridge.mcpUiTree(
                maxNodes = (arguments.argInt("maxNodes") ?: 400).coerceIn(1, 2000),
                maxDepth = (arguments.argInt("maxDepth") ?: 32).coerceIn(1, 64),
                includeDiagnostics = arguments.argBoolean("includeDiagnostics") ?: true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return uiToolError(e)
        }
        return McpExecutionResult(text = tree.toJsonObject().toString())
    }

    private suspend fun uiInteractTool(arguments: JsonObject): McpExecutionResult {
        val action = arguments.argLower("action")
        if (action.isEmpty()) {
            return McpExecutionResult(
                isError = true,
                text = "ui_interact requires 'action': tap, long_press, swipe, scroll, text, back, wait_for, or focus.",
            )
        }
        // Fail closed while any MCP approval overlay is pending: those prompts
        // render globally on non-MCP screens, so mutating automated input could
        // tap Approve on its own ASK-guarded tool call.
        if (host.mcpPolicy.pendingApprovals.value.isNotEmpty() && action in UI_INTERACT_PENDING_APPROVAL_BLOCKED_ACTIONS) {
            return McpExecutionResult(
                isError = true,
                text = "Policy error: ui_interact '$action' is blocked while an MCP approval " +
                    "prompt is pending. Pending MCP approval prompts require human interaction " +
                    "and cannot be driven by automated input.",
            )
        }
        // The MCP Agent screen holds the permission/profile/approval controls.
        // Automated input there would let an agent grant itself Full Control,
        // so mutating ui_interact actions are refused while it is showing;
        // wait_for/back stay available for diagnostics and exit.
        val mcpControlScreenShowing =
            host.activeMoreSubscreen.value.equals("MCP_AGENT", ignoreCase = true) ||
                host.activeStartupOverlay.value.equals("MCP_AGENT", ignoreCase = true)
        if (mcpControlScreenShowing && action in setOf("tap", "long_press", "swipe", "scroll", "text", "focus")) {
            return McpExecutionResult(
                isError = true,
                text = "ui_interact '$action' is refused while the MCP Agent control " +
                    "screen is showing: permission, profile, and approval controls " +
                    "are user-only and cannot be driven by automated input. " +
                    "Navigate away first (navigate_app / back).",
            )
        }
        val selectorContentDescription = arguments.argNonBlank("contentDescription")
        val result = try {
            ViewerHostBridge.mcpUiInteract(
                McpUiInteractRequest(
                    action = action,
                    selector = McpUiSelector(
                        text = arguments.argNonBlank("text"),
                        contentDescription = selectorContentDescription,
                        testTag = arguments.argNonBlank("testTag"),
                    ),
                    x = arguments.argFloat("x"),
                    y = arguments.argFloat("y"),
                    x2 = arguments.argFloat("x2"),
                    y2 = arguments.argFloat("y2"),
                    value = arguments.argString("value"),
                    direction = arguments.argNonBlank("direction"),
                    timeoutMs = (arguments.argLong("timeoutMs") ?: 5_000L).coerceIn(0L, 30_000L),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return uiToolError(e)
        }
        var imageBase64: String? = null
        val captureError = if (arguments.argBoolean("captureAfter") == true) {
            runSubCapability("capture_ui", "captureAfter omitted", "ui_interact") {
                // Let the UI settle one frame-ish beat before capturing the result.
                delay(150L)
                val capture = ViewerHostBridge.mcpUiCapture(
                    redactSensitive = true,
                    redactChat = false,
                    maxWidthPx = 1080,
                )
                imageBase64 = Base64.Default.encode(capture.jpegBytes)
            }
        } else {
            null
        }
        var treeJson: JsonObject? = null
        val treeError = if (arguments.argBoolean("treeAfter") == true) {
            runSubCapability("get_ui_tree", "treeAfter omitted") {
                delay(150L)
                treeJson = ViewerHostBridge.mcpUiTree(
                    maxNodes = 400,
                    maxDepth = 32,
                    includeDiagnostics = true,
                ).toJsonObject()
            }
        } else {
            null
        }
        val payload = buildJsonObject {
            put("success", result.success)
            put("action", result.action)
            put("message", result.message)
            result.matchedNodeId?.let { put("matchedNodeId", it) }
            result.matchedLabel?.let { put("matchedLabel", it) }
            result.method?.let { put("method", it) }
            put("activeTab", host.activeAppTab.value)
            put("activeMoreScreen", host.activeMoreSubscreen.value ?: "NONE")
            captureError?.let { put("captureAfterError", it) }
            treeJson?.let { put("uiTree", it) }
            treeError?.let { put("treeAfterError", it) }
        }.toString()
        return McpExecutionResult(
            isError = !result.success,
            text = payload,
            imageBase64 = imageBase64,
            imageMimeType = if (imageBase64 != null) "image/jpeg" else null,
        )
    }

    private fun subCapabilityDenial(toolName: String, subject: String, caller: String? = null): String? {
        val perm = host.mcpPolicy.permissionFor(toolName)
        if (perm == McpToolPermission.ALLOW) return null
        val suffix = caller?.let { "; $it does not bypass $toolName approval." } ?: "."
        return "$subject: $toolName permission is ${perm.name} (not ALLOW)$suffix"
    }

    private inline fun runSubCapability(
        toolName: String,
        subject: String,
        caller: String? = null,
        block: () -> Unit,
    ): String? {
        subCapabilityDenial(toolName, subject, caller)?.let { return it }
        return try {
            block()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e::class.simpleName
        }
    }

    private suspend fun diagnosticsBundleTool(arguments: JsonObject): McpExecutionResult {
        val includeUiCapture = arguments.argBoolean("includeUiCapture") ?: true
        val includeViewport = arguments.argBoolean("includeViewport") ?: true
        val includeTree = arguments.argBoolean("includeTree") ?: true

        var uiCapture: McpUiCaptureResult? = null
        val uiCaptureError = if (includeUiCapture) {
            runSubCapability("capture_ui", "UI capture omitted", "the bundle") {
                uiCapture = ViewerHostBridge.mcpUiCapture(redactSensitive = true, redactChat = false, maxWidthPx = 720)
            }
        } else {
            null
        }
        var treeJson: JsonObject? = null
        val treeError = if (includeTree) {
            runSubCapability("get_ui_tree", "UI tree omitted") {
                treeJson = ViewerHostBridge.mcpUiTree(maxNodes = 600, maxDepth = 32, includeDiagnostics = true)
                    .toJsonObject()
            }
        } else {
            null
        }
        var viewportJson: JsonObject? = null
        var viewportImageBase64: String? = null
        val viewportError = if (includeViewport) {
            runSubCapability("capture_viewport_and_scene", "Viewport capture omitted", "the bundle") {
                val bundle = host.captureFullSceneForBugReport(
                    includeScene = false,
                    includeSnapshot = true,
                    resolveMissingNames = false,
                )
                val snap = bundle.snapshot
                viewportImageBase64 = snap?.jpegBytes?.takeIf { it.isNotEmpty() }?.let { Base64.Default.encode(it) }
                viewportJson = buildJsonObject {
                    put("sceneObjectCount", bundle.sceneObjectCount)
                    put("sceneDrawnCount", bundle.sceneDrawnCount)
                    put("hasViewportImage", viewportImageBase64 != null)
                    put("imageWidthPx", snap?.width ?: 0)
                    put("imageHeightPx", snap?.height ?: 0)
                    put("activeBackend", host.renderBackendStatus.value.activeBackend.shortLabel)
                }
            }
        } else {
            null
        }
        // McpExecutionResult carries one image: UI capture wins, viewport is the fallback.
        val attachedImage = when {
            uiCapture != null -> "ui"
            viewportImageBase64 != null -> "viewport"
            else -> "none"
        }
        val payload = buildJsonObject {
            put("appState", Json.parseToJsonElement(buildAppStateJson()))
            put(
                "diagnostics",
                Json.parseToJsonElement(
                    buildAppDiagnosticsJson(includeBreadcrumbs = true, includeMeshScan = false),
                ),
            )
            put("mcpStatus", Json.parseToJsonElement(buildMcpStatusJson()))
            if (includeUiCapture) {
                put(
                    "uiCapture",
                    buildJsonObject {
                        put("captured", uiCapture != null)
                        uiCapture?.let { capture ->
                            put("widthPx", capture.widthPx)
                            put("heightPx", capture.heightPx)
                            put("method", capture.method)
                            put("redactionsApplied", capture.redactions.size)
                            capture.limitation?.let { put("limitation", it) }
                        }
                        uiCaptureError?.let { put("error", it) }
                    },
                )
            }
            if (includeTree) {
                treeJson?.let { put("uiTree", it) }
                treeError?.let { put("uiTreeError", it) }
            }
            if (includeViewport) {
                viewportJson?.let { put("viewport", it) }
                viewportError?.let { put("viewportError", it) }
            }
            put("attachedImage", attachedImage)
            if (uiCapture != null && viewportImageBase64 != null) {
                put(
                    "attachedImageNote",
                    "Only one image fits an MCP result; the UI capture is attached and the " +
                        "viewport image is metadata-only here. Use capture_viewport_and_scene for it.",
                )
            }
        }.toString()
        return McpExecutionResult(
            text = payload,
            imageBase64 = uiCapture?.let { Base64.Default.encode(it.jpegBytes) } ?: viewportImageBase64,
            imageMimeType = if (attachedImage != "none") "image/jpeg" else null,
        )
    }

    private fun buildMcpStatusJson(): String {
        val policy = host.mcpPolicy
        val permissions = policy.permissions.value
        val relay = host.mcpRelayState.value
        return buildJsonObject {
            put("mcpStatus", host.mcpStatus.value.wireName)
            put("accessScope", host.mcpAccessScope.value.name)
            put("killSwitchEngaged", policy.killSwitchEngaged.value)
            put("fullControlActive", policy.fullControlActive.value)
            put("approvalTimeoutMs", policy.approvalTimeoutMs.value)
            put("pendingApprovalCount", policy.pendingApprovals.value.size)
            put("auditLogCount", policy.auditLog.value.size)
            put(
                "permissionSummary",
                buildJsonObject {
                    permissions.values.groupingBy { it.name }.eachCount()
                        .toSortedMap()
                        .forEach { (permission, count) -> put(permission, count) }
                },
            )
            put(
                "permissions",
                buildJsonObject {
                    permissions.toSortedMap().forEach { (tool, permission) ->
                        put(tool, permission.name)
                    }
                },
            )
            put("relayActive", relay.active)
            put("relayConnected", relay.connected)
            put("relayStatus", relay.statusText)
            put("uiAutomationActivityRegistered", ViewerHostBridge.mcpUiIsActivityRegistered())
            put("connectionState", host.session.state.value.name)
            put("activeTab", host.activeAppTab.value)
            put("activeMoreScreen", host.activeMoreSubscreen.value ?: "NONE")
        }.toString()
    }

    private fun triggerBugReportTool(arguments: JsonObject): McpExecutionResult {
        val title = arguments.argTrimmedOrNull("title")
            ?.takeIf { it.isNotBlank() }
            ?.take(160)
            ?: "MCP-triggered bug report"
        val detail = arguments.argTrimmedOrNull("detail")?.take(4000).orEmpty()
        val route = "tab=${host.activeAppTab.value} " +
            "moreScreen=${host.activeMoreSubscreen.value ?: "NONE"} " +
            "worldTool=${host.activeWorldToolName.value} " +
            "startupOverlay=${host.activeStartupOverlay.value} " +
            "connectionState=${host.session.state.value.name} " +
            "region=${host.session.region.value?.name ?: "—"}"
        val report = host.bugReporter.captureEvent(
            severity = BugReportSeverity.USER_FEEDBACK,
            title = title,
            message = detail.ifEmpty { title },
            details = "Triggered via MCP trigger_bug_report. Route: $route",
            userNotes = detail,
        ) ?: return McpExecutionResult(
            isError = true,
            text = "Bug reporter declined the report (auto-capture gate).",
        )
        return McpExecutionResult(
            text = buildJsonObject {
                put("captured", true)
                put("reportId", report.id)
                put("title", report.title)
                put("route", route)
                put("bugReportCount", host.bugReporter.reports.value.size)
            }.toString(),
        )
    }

    private fun editObjectTool(arguments: JsonObject): McpExecutionResult {
        val session = host.session
        if (session.state.value != ConnectionState.CONNECTED) {
            return McpExecutionResult(isError = true, text = "Not connected to a region.")
        }
        val action = arguments.argLower("action")
        val localId = arguments.argLong("localId")
            ?: return McpExecutionResult(isError = true, text = "Missing integer 'localId'.")
        return when (action) {
            // move/rotate/scale/set_transform are accepted aliases for transform.
            "transform", "move", "rotate", "scale", "set_transform" -> {
                val current = session.scene.snapshot().firstOrNull { it.localId == localId }
                val positionAxisCount = listOf("x", "y", "z").count { arguments.argFloat(it) != null }
                val rotationAxisCount = listOf("rotationX", "rotationY", "rotationZ")
                    .count { arguments.argFloat(it) != null }
                val scaleAxisCount = listOf("scaleX", "scaleY", "scaleZ")
                    .count { arguments.argFloat(it) != null }
                val hasPosition = positionAxisCount > 0
                val hasRotation = rotationAxisCount > 0
                val hasScale = scaleAxisCount > 0
                if (!hasPosition && !hasRotation && !hasScale) {
                    return McpExecutionResult(
                        isError = true,
                        text = "transform requires at least one of x/y/z, rotationX/Y/Z, or scaleX/Y/Z.",
                    )
                }
                if (current == null) {
                    // Without the object in the scene snapshot there are no current
                    // values to fill missing axes from, so a partial group would
                    // silently default them to 0 (scale: 1) and move/resize the
                    // object somewhere unintended. Complete groups are fine, and
                    // omitted groups are preserved by editObjectTransform.
                    val incomplete = incompleteTransformGroups(
                        positionAxisCount,
                        rotationAxisCount,
                        scaleAxisCount,
                    )
                    if (incomplete.isNotEmpty()) {
                        return McpExecutionResult(
                            isError = true,
                            text = "transform for object #$localId has incomplete " +
                                "${incomplete.joinToString()} and the object is not in the scene " +
                                "snapshot, so missing axes would default to 0/1. Provide complete " +
                                "axis groups or refresh the scene first.",
                        )
                    }
                }
                val position = if (hasPosition) {
                    Vec3(
                        x = arguments.argFloat("x") ?: current?.position?.x ?: 0f,
                        y = arguments.argFloat("y") ?: current?.position?.y ?: 0f,
                        z = arguments.argFloat("z") ?: current?.position?.z ?: 0f,
                    )
                } else {
                    null
                }
                // Session API takes packed quaternion xyz components, not degrees.
                val rotation = if (hasRotation) {
                    Vec3(
                        x = arguments.argFloat("rotationX") ?: current?.rotation?.x ?: 0f,
                        y = arguments.argFloat("rotationY") ?: current?.rotation?.y ?: 0f,
                        z = arguments.argFloat("rotationZ") ?: current?.rotation?.z ?: 0f,
                    )
                } else {
                    null
                }
                val scale = if (hasScale) {
                    Vec3(
                        x = arguments.argFloat("scaleX") ?: current?.scale?.x ?: 1f,
                        y = arguments.argFloat("scaleY") ?: current?.scale?.y ?: 1f,
                        z = arguments.argFloat("scaleZ") ?: current?.scale?.z ?: 1f,
                    )
                } else {
                    null
                }
                session.editObjectTransformResult(
                    localId = localId,
                    position = position,
                    rotationXyz = rotation,
                    scale = scale,
                ).toMcpErrorOrNull()?.let { return it }
                McpExecutionResult(
                    text = buildJsonObject {
                        put("action", "transform")
                        put("localId", localId)
                        put("foundInScene", current != null)
                        position?.let {
                            put(
                                "position",
                                buildJsonObject {
                                    put("x", it.x.toDouble())
                                    put("y", it.y.toDouble())
                                    put("z", it.z.toDouble())
                                },
                            )
                        }
                        rotation?.let {
                            put(
                                "rotationPackedXyz",
                                buildJsonObject {
                                    put("x", it.x.toDouble())
                                    put("y", it.y.toDouble())
                                    put("z", it.z.toDouble())
                                },
                            )
                            put(
                                "rotationNote",
                                "rotationX/Y/Z are packed quaternion components per the session API, not degrees.",
                            )
                        }
                        scale?.let {
                            put(
                                "scale",
                                buildJsonObject {
                                    put("x", it.x.toDouble())
                                    put("y", it.y.toDouble())
                                    put("z", it.z.toDouble())
                                },
                            )
                        }
                    }.toString(),
                )
            }

            "delete" -> {
                session.deleteObject(localId)
                McpExecutionResult(text = "Delete requested for object #$localId.")
            }

            "take" -> {
                session.takeObject(localId)
                McpExecutionResult(text = "Take requested for object #$localId.")
            }

            "return" -> {
                session.returnObject(localId)
                McpExecutionResult(text = "Return-to-owner requested for object #$localId.")
            }

            else -> McpExecutionResult(
                isError = true,
                text = "Unknown edit_object action '$action'. Use transform, delete, take, or return.",
            )
        }
    }

    private fun voiceMediaControlTool(arguments: JsonObject): McpExecutionResult {
        val action = arguments.argLower("action")
        var applied: Boolean? = null
        when (action) {
            "toggle_mute" -> host.toggleVoiceMute()

            "voice_mute" -> host.session.voice.setMicrophoneMuted(true)

            "voice_unmute" -> host.session.voice.setMicrophoneMuted(false)

            "toggle_speaker" -> applied = host.toggleVoiceSpeakerphone()

            "toggle_master_mute" -> host.toggleMasterMute()

            "hang_up", "voice_leave" -> host.hangUpVoiceCall()

            "ptt_on" -> host.setVoicePttEnabled(true)

            "ptt_off" -> host.setVoicePttEnabled(false)

            else -> return McpExecutionResult(
                isError = true,
                text = "Unknown voice_media_control action '$action'. Use toggle_mute, " +
                    "toggle_speaker, toggle_master_mute, hang_up, ptt_on, or ptt_off.",
            )
        }
        val voice = host.session.voice
        return McpExecutionResult(
            text = buildJsonObject {
                put("action", action)
                applied?.let { put("applied", it) }
                put("voiceState", voice.state.value.toString())
                put("microphoneMuted", voice.microphoneMuted.value)
                put("pttEnabled", voice.pttEnabled.value)
                put("pttActive", voice.pttActive.value)
                put("masterMuted", host.audioSettings.value.masterMuted)
            }.toString(),
        )
    }

    private fun buildSocialSummaryJson(): String {
        val session = host.session
        val friends = session.friends.value
        return buildJsonObject {
            put("connectionState", session.state.value.name)
            put("friendCount", friends.size)
            put("friendsOnlineCount", friends.count { it.online == true })
            put("groupCount", session.groups.value.size)
            put("balanceLindens", session.balance.value?.toString() ?: "—")
            put("notificationCount", session.notifications.value.size)
            put("unreadNotificationCount", session.unreadNotificationCount.value)
            put("unreadImCount", session.unreadImCounts.value.values.sum())
            put("unreadGroupChatCount", session.unreadGroupCounts.value.values.sum())
            put("unreadLocalChatCount", session.unreadLocalChat.value)
            put("unreadNoticeCount", session.unreadNoticeCount.value)
            put("nearbyAvatarCount", session.nearby.value.size)
        }.toString()
    }

    // ---- Resource & Status JSON Builders --------------------------------------------------------

    private fun buildAppStateJson(): String {
        val s = host.session
        val backend = host.renderBackendStatus.value
        val stats = host.latestWorldStats.value
        val relay = host.mcpRelayState.value
        val localGrid = LocalGridRuntime.status.value
        return buildJsonObject {
            put("connectionState", s.state.value.name)
            put("regionName", s.region.value?.name ?: "—")
            put("avatarName", s.selfName?.takeIf { it.isNotBlank() } ?: "—")
            put("activeTab", host.activeAppTab.value)
            put("activeMoreScreen", host.activeMoreSubscreen.value ?: "NONE")
            put("activeWorldTool", host.activeWorldToolName.value)
            put("zenMode", host.zenModeActive.value)
            put("startupOverlay", host.activeStartupOverlay.value)
            put("renderBackend", backend.activeBackend.shortLabel)
            put("renderBackendRequested", backend.requestedBackend.shortLabel)
            put("showRenderStats", host.showRenderStats.value)
            put("liveFps", stats.fps)
            put("drawnObjects", stats.drawn)
            put("objectsInRegion", stats.objectsInRegion)
            put("vramUsedMb", stats.vramUsedMb)
            put("recentTeleportCount", host.recentTeleportLocations.value.size)
            put("mcpAccessScope", host.mcpAccessScope.value.name)
            put("mcpRelayConnected", relay.connected)
            put("mcpRelayStatus", relay.statusText)
            put("localGridStatus", localGrid.wireName)
        }.toString()
    }

    private fun buildRenderStatsJson(): String {
        val stats = host.latestWorldStats.value
        val backend = host.renderBackendStatus.value
        val avatarComplexity = host.avatarComplexitySummarySnapshot()
        val liveSnapshot = host.currentActiveWorldRenderEngine()?.let { renderer ->
            try {
                renderer.captureSceneDiagnostics(
                    includeMeshIntegrityCheck = false,
                    includeAllRegionObjects = false,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val _ = runCatching {
                    Log.w(
                        TAG,
                        "Failed to capture live render diagnostics for MCP render-stats; falling back to cached stats: ${t.message ?: t::class.java.simpleName}",
                        t,
                    )
                }
                null
            }?.let { snap ->
                if (snap.avatarComplexity == null && avatarComplexity != null) {
                    snap.copy(avatarComplexity = avatarComplexity)
                } else {
                    snap
                }
            }
        }
        val diagnosticsSnapshot = liveSnapshot ?: run {
            val region = host.session.region.value
            val sim = host.session.simTelemetry.value
            val trackedGpuMb = if (stats.trackedGpuMemoryMb > 0) stats.trackedGpuMemoryMb else stats.vramUsedMb
            val frameTelemetry = FramePerformanceTelemetry(
                fps = stats.fps,
                targetFps = stats.targetFps,
                meanFrameMs = stats.frameTimeMs,
                cpuFrameMs = stats.cpuFrameMs,
                gpuFrameMs = stats.gpuFrameMs,
                p50FrameMs = stats.p50FrameMs,
                p95FrameMs = stats.p95FrameMs,
                p99FrameMs = stats.p99FrameMs,
                jankFrames = stats.jankFrames,
                sampleCount = stats.frameSampleCount,
                jankPercent = stats.jankPercent,
                uiToSwapMs = 0f,
                source = FramePerformanceTelemetry.SOURCE_RENDER_LOOP,
                syncPhaseMs = stats.syncPhaseMs,
                avatarSkinPhaseMs = stats.avatarSkinPhaseMs,
                uiPhaseMs = stats.uiPhaseMs,
                swapPhaseMs = stats.swapPhaseMs,
                drawCalls = stats.drawCalls,
                triangleCount = stats.triangleCount,
                textureMemoryMb = stats.textureMemoryMb,
                geometryMemoryMb = stats.geometryMemoryMb,
                shadowBufferMemoryMb = stats.shadowBufferMemoryMb,
                trackedGpuMemoryMb = trackedGpuMb,
                nativePssMb = stats.nativePssMb,
                graphicsPssMb = stats.graphicsPssMb,
                totalPssMb = stats.totalPssMb,
                gpuDurationMeanMs = stats.gpuDurationMeanMs,
                gpuDurationP50Ms = stats.gpuDurationP50Ms,
                gpuDurationP95Ms = stats.gpuDurationP95Ms,
                gpuDurationSampleCount = stats.gpuDurationSampleCount,
                gpuDurationSource = stats.gpuDurationSource,
            )
            val thermalGovernor = stats.thermalGovernor ?: ThermalGovernorTelemetry(
                budgetTier = stats.budgetTier ?: if (stats.batterySaverActive) "CONSERVE" else "FULL",
                emaFrameTimeMs = if (stats.emaFrameTimeMs > 0f) stats.emaFrameTimeMs else stats.frameTimeMs,
                targetFrameTimeMs = if (stats.targetFps > 0) 1000f / stats.targetFps else 16.67f,
                thermalPressure = stats.thermalPressure ?: "NONE",
                thermalHeadroom = stats.thermalHeadroom,
                thermalHeadroomTier = stats.thermalHeadroomTier ?: "NORMAL",
                effectiveBatterySaver = stats.batterySaverActive,
                androidGameMode = stats.androidGameMode ?: "UNSUPPORTED",
                preferPowerEfficiency = stats.preferPowerEfficiency || stats.batterySaverActive,
                gpuOverloaded = stats.gpuOverloaded ?: false,
            )
            val pipelineTelemetry = RenderPipelineTelemetry(
                backendLabel = stats.engineLabel,
                maxRenderScalePercent = stats.maxRenderScalePercent,
                skipFrameIdleCount = stats.skipFrameIdleCount,
                skipFrameSpuriousCount = stats.skipFrameSpuriousCount,
                skipFrameDisplayStuffedCount = stats.skipFrameDisplayStuffedCount,
                skipFrameReclaimMemoryCount = stats.skipFrameReclaimMemoryCount,
            )
            val cameraEye = host.currentCameraEyePosition() ?: Vec3.ZERO
            SceneDiagnosticsSnapshot(
                regionName = region?.name ?: "Unknown Region",
                cameraEye = cameraEye,
                cameraLookAt = Vec3.ZERO,
                cameraMode = stats.engineLabel,
                fovDegrees = 60f,
                drawDistanceMeters = host.drawDistanceMeters.value,
                waterHeight = region?.waterHeight ?: 20f,
                filter = RenderDebugFilter(mouselookSelfVisibility = host.mouselookSelfVisibility.value),
                drawnCount = stats.drawn,
                inSightTotalCount = stats.drawn,
                regionObjectCount = stats.objectsInRegion,
                avatarsCount = stats.avatars,
                attachmentsCount = stats.attachments,
                particlesCount = stats.particles,
                lightsCount = stats.lights,
                skyEnabled = false,
                cloudsActive = false,
                starsActive = false,
                terrainActive = false,
                waterActive = false,
                materialStatuses = runCatching { MobileMaterialCompiler.records.value }.getOrDefault(emptyList()),
                objects = emptyList(),
                pipelineTelemetry = pipelineTelemetry,
                frameTelemetry = frameTelemetry,
                uiFrameTelemetry = stats.uiFrameTelemetry,
                assetTelemetry = host.assetPipelineTelemetrySnapshot(),
                networkTelemetry = host.networkTelemetrySnapshot(),
                networkDiagnosticsTelemetry = host.networkDiagnosticsTelemetrySnapshot(),
                textureDecodeTelemetry = host.textureDecodeTelemetrySnapshot(),
                streamerStats = host.textureStreamerTelemetrySnapshot(),
                simTelemetry = sim.takeIf { it.hasLiveSample },
                thermalGovernor = thermalGovernor,
                avatarComplexity = avatarComplexity,
                gpuTextureEvictions = stats.gpuTextureEvictions,
                gpuTextureEvictedBytes = stats.gpuTextureEvictedBytes,
            )
        }
        val diagnosticsRoot = Json.parseToJsonElement(
            SceneDiagnosticsFormatter.toJson(diagnosticsSnapshot, prettyPrint = false),
        ).jsonObject
        return buildJsonObject {
            for ((k, v) in diagnosticsRoot) {
                put(k, v)
            }
            put("engineLabel", stats.engineLabel)
            put("activeBackend", backend.activeBackend.shortLabel)
            put("detectedGles", "${backend.detectedGlesMajor}.${backend.detectedGlesMinor}")
            put("fps", stats.fps)
            put("targetFps", stats.targetFps)
            put("frameTimeMs", stats.frameTimeMs.toDouble())
            put("objectsInRegion", stats.objectsInRegion)
            put("drawn", stats.drawn)
            put("culled", stats.culled)
            put("avatars", stats.avatars)
            put("jellyDolls", stats.jellyDolls)
            put("attachments", stats.attachments)
            put("particles", stats.particles)
            put("gpuSkinned", stats.gpuSkinned)
            put("waterPrims", stats.waterPrims)
            put("meshesPending", stats.meshesPending)
            put("meshesFailed", stats.meshesFailed)
            put("texturesPending", stats.texturesPending)
            put("vramUsedMb", stats.vramUsedMb)
            put("sunShadowsActive", stats.sunShadowsActive)
            put("dynamicSkyIbl", stats.dynamicSkyIbl)
            put("iblRebuilds", stats.iblRebuilds)
            put("reflectionsRebuilds", stats.reflectionsRebuilds)
            put("vsyncStatus", stats.vsyncStatus)
            put("maxRenderScalePercent", stats.maxRenderScalePercent)
        }.toString()
    }

    private fun buildAppDiagnosticsJson(includeBreadcrumbs: Boolean, includeMeshScan: Boolean): String {
        val records = MobileMaterialCompiler.records.value
        val failedShaders = records.filter { !it.error.isNullOrBlank() }
        val recoveryErr = host.errorRecoveryManager.activeError.value
        val telemetry = host.errorRecoveryManager.telemetryLogs.value
        val cacheOverview = host.caches.overview()
        return buildJsonObject {
            put("networkOnline", host.networkMonitor.isOnline.value)
            put("renderBackend", host.renderBackendStatus.value.activeBackend.shortLabel)
            put("shaderCount", records.size)
            put("shaderFailedCount", failedShaders.size)
            put(
                "shaders",
                buildJsonArray {
                    for (rec in records) {
                        add(
                            buildJsonObject {
                                put("name", rec.name)
                                put("source", rec.source)
                                put("sizeBytes", rec.sizeBytes)
                                put("compileMs", rec.compileMs)
                                rec.error?.let { put("error", it) }
                            },
                        )
                    }
                },
            )
            if (recoveryErr != null) {
                put(
                    "activeRecoveryError",
                    buildJsonObject {
                        put("code", recoveryErr.code)
                        put("category", recoveryErr.category)
                        put("message", recoveryErr.message)
                        put("attempts", recoveryErr.attempts)
                    },
                )
            }
            put("telemetryCount", telemetry.size)
            put(
                "telemetryRecent",
                buildJsonArray {
                    for (t in telemetry.take(15)) {
                        add(
                            buildJsonObject {
                                put("code", t.code)
                                put("category", t.category)
                                put("message", t.message)
                            },
                        )
                    }
                },
            )
            put("bugReportCount", host.bugReporter.reports.value.size)
            put("cacheBytes", cacheOverview.totalBytesUsed)
            put("cacheLimitMb", host.cacheTotalLimitMb.value)
            if (includeBreadcrumbs) {
                put(
                    "breadcrumbs",
                    buildJsonArray {
                        for (b in host.bugReporter.recentBreadcrumbs(25)) {
                            add(
                                buildJsonObject {
                                    put("timestampMs", b.timestampMs)
                                    put("category", b.category)
                                    put("message", b.message)
                                },
                            )
                        }
                    },
                )
            }
            if (includeMeshScan && host.session.state.value == ConnectionState.CONNECTED) {
                val scan = host.scanLoaded3DMeshes(includePrimsAndAvatar = true)
                put(
                    "meshScan",
                    buildJsonObject {
                        put("totalAssetsScanned", scan.totalAssetsScanned)
                        put("flaggedCount", scan.flaggedCount)
                        put("reversedNormalsCount", scan.reversedNormalsCount)
                        put("invertedUvsCount", scan.invertedUvsCount)
                        put("negativeScalingCount", scan.negativeScalingCount)
                    },
                )
            }
        }.toString()
    }

    private fun buildSavedAccountsJson(): String {
        val custom = host.customGrids.value
        val localStatus = LocalGridRuntime.status.value
        return buildJsonObject {
            put(
                "savedAccounts",
                buildJsonArray {
                    for (acc in host.savedAccounts.value) {
                        val hasPwd = host.prefs.savedPassword(acc.gridKey, acc.residentName).isNotEmpty()
                        add(
                            buildJsonObject {
                                put("gridKey", acc.gridKey)
                                put("gridLabel", acc.gridLabel)
                                put("residentName", acc.residentName)
                                put("startLocation", acc.startLocation)
                                put("lastLoginMs", acc.lastLoginMs)
                                put("hasSavedPassword", hasPwd)
                            },
                        )
                    }
                },
            )
            put(
                "grids",
                buildJsonArray {
                    for (g in Grid.ALL + custom) {
                        add(
                            buildJsonObject {
                                put("key", g.key)
                                put("label", g.label)
                                put("loginUrl", g.loginUrl)
                                put("tosAccepted", host.prefs.tosAccepted(g.key))
                            },
                        )
                    }
                },
            )
            put(
                "localGrid",
                buildJsonObject {
                    put("status", localStatus.wireName)
                    if (localStatus is LocalGridStatus.Hosting) {
                        put("loginUrl", localStatus.loginUrl)
                        put("shareable", localStatus.shareable)
                    }
                },
            )
        }.toString()
    }

    private fun buildSessionStatusJson(): String {
        val s = host.session
        val r = s.region.value
        val p = s.agentPosition.value
        val rlvaCount = s.rlvaRestrictions.value.size
        return buildJsonObject {
            put("connectionState", s.state.value.name)
            put("regionName", r?.name ?: "—")
            if (p != null) {
                put(
                    "position",
                    buildJsonObject {
                        put("x", p.x.toDouble())
                        put("y", p.y.toDouble())
                        put("z", p.z.toDouble())
                    },
                )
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
        val myZ = s.agentPosition.value?.z ?: 0f
        return buildJsonObject {
            put("count", list.size)
            put(
                "avatars",
                buildJsonArray {
                    for (av in list.take(40)) {
                        add(
                            buildJsonObject {
                                put("id", av.id.toString())
                                put("name", av.name ?: "Resident")
                                put("distanceMeters", av.distance ?: 0.0)
                                put("x", av.x.toDouble())
                                put("y", av.y.toDouble())
                                put("z", av.z.toDouble())
                                put("altitudeDelta", (av.z.toFloat() - myZ).toDouble())
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    private fun searchSceneObjects(arguments: JsonObject): McpExecutionResult {
        val s = host.session
        val query = arguments.argTrimmed("query")
        val maxDist = arguments.argDouble("maxDistanceMeters")?.coerceIn(1.0, 4096.0)
        val limit = (arguments.argInt("limit") ?: 25).coerceIn(1, 50)
        val rp = s.agentPosition.value
        val myX = rp?.x ?: 128f
        val myY = rp?.y ?: 128f
        val myZ = rp?.z ?: 30f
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
                if (maxDist != null && dist > maxDist) return@mapNotNull null
                val name = obj.fullId?.let { propsMap[it]?.name }
                    ?.takeIf { it.isNotBlank() }
                    ?: obj.text?.lineSequence()?.firstOrNull()?.trim()?.take(48)?.takeIf { it.isNotEmpty() }
                    ?: "Object #${obj.localId}"
                if (query.isNotEmpty() && !name.contains(query, ignoreCase = true)) return@mapNotNull null
                Triple(obj, name, Triple(wt, dist, obj.fullId?.toString().orEmpty()))
            }
            .sortedBy { it.third.second }
            .take(limit)
            .toList()

        val payload = buildJsonObject {
            put("count", matches.size)
            put("queryEmpty", query.isEmpty())
            put("distanceLimitApplied", maxDist != null)
            put(
                "objects",
                buildJsonArray {
                    for ((obj, name, info) in matches) {
                        val (wt, dist, uuidStr) = info
                        add(
                            buildJsonObject {
                                put("localId", obj.localId)
                                put("uuid", uuidStr)
                                put("name", name)
                                put("distanceMeters", dist)
                                put("x", wt.x.toDouble())
                                put("y", wt.y.toDouble())
                                put("z", wt.z.toDouble())
                            },
                        )
                    }
                },
            )
        }.toString()
        return McpExecutionResult(text = payload)
    }

    private fun buildRecentChatJson(limit: Int): String {
        val entries = host.session.chat.value.takeLast(limit)
        return buildJsonObject {
            put("count", entries.size)
            put(
                "messages",
                buildJsonArray {
                    for (c in entries) {
                        add(
                            buildJsonObject {
                                put("from", c.fromName)
                                put("text", c.text)
                                put("kind", c.kind.name)
                                put("timeMs", c.timestampMs)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    private fun inventorySummary(arguments: JsonObject): McpExecutionResult {
        if (!host.session.rlva.canOpenInventory()) {
            return McpExecutionResult(
                isError = true,
                text = "Inventory access is blocked by active RLVa @showinv restriction.",
            )
        }
        val inv = host.session.inventory.value
        val query = arguments.argTrimmed("query")
        val limit = (arguments.argInt("limit") ?: 20).coerceIn(1, 30)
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
            put(
                "topFolders",
                buildJsonArray {
                    for (f in topFolders) {
                        add(
                            buildJsonObject {
                                put("id", f.id.toString())
                                put("name", f.name)
                            },
                        )
                    }
                },
            )
            if (query.isNotEmpty()) {
                put(
                    "matches",
                    buildJsonArray {
                        for (item in matchingItems) {
                            add(
                                buildJsonObject {
                                    put("id", item.id.toString())
                                    put("name", item.name)
                                    put("assetType", item.assetType)
                                },
                            )
                        }
                    },
                )
            }
        }.toString()
        return McpExecutionResult(text = payload)
    }

    private fun buildRlvaJson(): String {
        val s = host.session
        val list = s.rlvaRestrictions.value
        return buildJsonObject {
            put("enabled", s.rlva.enabled)
            put("canRez", s.rlva.canRez())
            put("canSendLocalChat", s.rlva.canSendChat(0))
            put("canFly", s.rlva.canFly())
            put("canShowMinimap", s.rlva.canShowMinimap())
            put("canShowNames", s.rlva.canShowNames())
            put("canShowLocation", s.rlva.canShowLocation())
            s.rlva.maxCameraDistanceMeters()?.let { put("maxCameraDistanceMeters", it.toDouble()) }
            put(
                "restrictions",
                buildJsonArray {
                    for (r in list) {
                        add(
                            buildJsonObject {
                                put("behaviour", r.behaviour)
                                put("option", r.option)
                                put("objectName", r.objectName)
                            },
                        )
                    }
                },
            )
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

private val UI_INTERACT_PENDING_APPROVAL_BLOCKED_ACTIONS = setOf(
    "tap",
    "long_press",
    "double_tap",
    "text",
    "type_text",
    "swipe",
    "scroll",
    "back",
    "focus",
    "key",
)

private fun JsonObject.argString(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
private fun JsonObject.argTrimmedOrNull(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.trim()
private fun JsonObject.argTrimmed(key: String): String = argTrimmedOrNull(key).orEmpty()
private fun JsonObject.argNonBlank(key: String): String? = argTrimmedOrNull(key)?.ifEmpty { null }
private fun JsonObject.argLowerOrNull(key: String): String? = argTrimmedOrNull(key)?.lowercase()
private fun JsonObject.argLower(key: String): String = argLowerOrNull(key).orEmpty()
private fun JsonObject.argUpperOrNull(key: String): String? = argTrimmedOrNull(key)?.uppercase()
private fun JsonObject.argBoolean(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull
private fun JsonObject.argInt(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull
private fun JsonObject.argLong(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull
private fun JsonObject.argDouble(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
private fun JsonObject.argFloat(key: String): Float? = this[key]?.jsonPrimitive?.doubleOrNull?.toFloat()
