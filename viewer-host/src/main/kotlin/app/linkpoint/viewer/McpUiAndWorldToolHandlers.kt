package app.linkpoint.viewer

import app.linkpoint.core.deleteObjectResult
import app.linkpoint.core.editObjectTransformResult
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.returnObjectResult
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sendGroupChatResult
import app.linkpoint.core.sendInstantMessageResult
import app.linkpoint.core.takeObjectResult
import app.linkpoint.core.teleportBackResult
import app.linkpoint.core.teleportForwardResult
import app.linkpoint.core.teleportHomeResult
import app.linkpoint.core.teleportToHistoryEntryResult
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.data.savedPassword
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import kotlin.io.encoding.Base64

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

// ---- Full App Control Implementations ------------------------------------------------------

internal suspend fun McpSessionBridgeImpl.navigateApp(arguments: JsonObject): McpExecutionResult {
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

internal suspend fun McpSessionBridgeImpl.manageSession(arguments: JsonObject): McpExecutionResult {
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
            if (host.biometricSavedAccountUnlockEnabled.value) {
                return McpExecutionResult(
                    isError = true,
                    text = "Switching to a saved account is not permitted via MCP while biometric saved-account unlock is enabled; unlock the account interactively in the app.",
                )
            }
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
            if (host.biometricSavedAccountUnlockEnabled.value) {
                return McpExecutionResult(
                    isError = true,
                    text = "Logging in with saved credentials is not permitted via MCP while biometric saved-account unlock is enabled; unlock the account interactively in the app.",
                )
            }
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

internal fun McpSessionBridgeImpl.configureViewerSettings(arguments: JsonObject): McpExecutionResult {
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
        val preset = McpSessionBridgeImpl.resolveGraphicsPreset(raw, host.recommendedGraphicsPreset)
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
    arguments.argBoolean("pocketModeEnabled")?.let { v ->
        host.setPocketModeEnabled(v)
        applied += "pocketModeEnabled=$v"
    }
    arguments.argNonBlank("frameRateCap")?.let { raw ->
        val cap = FrameRateCap.entries.firstOrNull { it.key.equals(raw, ignoreCase = true) }
            ?: return McpExecutionResult(
                isError = true,
                text = "Unknown frameRateCap '$raw'. Use auto, 24, 30, 45, or 60.",
            )
        host.setFrameRateCap(cap)
        applied += "frameRateCap=${cap.key}"
    }
    arguments.argNonBlank("cellularDataSaverPreset")?.let { raw ->
        val preset = CellularDataSaverPreset.entries.firstOrNull { it.key.equals(raw, ignoreCase = true) }
            ?: return McpExecutionResult(
                isError = true,
                text = "Unknown cellularDataSaverPreset '$raw'. Use balanced, strict, or ultra.",
            )
        host.setCellularDataSaverPreset(preset)
        applied += "cellularDataSaverPreset=${preset.key}"
    }

    if (applied.isEmpty()) {
        return McpExecutionResult(isError = true, text = "No recognized setting fields were supplied.")
    }
    return McpExecutionResult(text = "Updated settings: ${applied.joinToString(", ")}")
}

internal suspend fun McpSessionBridgeImpl.captureViewportAndScene(arguments: JsonObject): McpExecutionResult {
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

internal suspend fun McpSessionBridgeImpl.assertAppState(arguments: JsonObject): McpExecutionResult {
    val failures = ArrayList<String>()
    val actualConn = host.session.state.value.name
    val actualTab = host.activeAppTab.value
    val actualMore = host.activeMoreSubscreen.value ?: "NONE"
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, host.session.rlva)
    val actualRegion = RlvaPrivacyRedactor.redactRegionName(host.session.region.value?.name, privacy)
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

internal fun McpSessionBridgeImpl.teleportHistoryAction(arguments: JsonObject): McpExecutionResult {
    val session = host.session
    val action = arguments.argLower("action")
    val recent = host.recentTeleportLocations.value

    return when (action) {
        "list" -> {
            val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, session.rlva)
            val query = arguments.argString("query").orEmpty()
            val entries = RlvaPrivacyRedactor.redactTeleportHistory(
                entries = recent,
                query = query,
                policy = privacy,
            )
            McpExecutionResult(
                text = buildJsonObject {
                    put("count", entries.size)
                    put(
                        "entries",
                        buildJsonArray {
                            entries.forEach { entry ->
                                add(
                                    buildJsonObject {
                                        put("index", entry.index)
                                        put("regionName", entry.regionName)
                                        entry.x?.let { put("x", it) }
                                        entry.y?.let { put("y", it) }
                                        entry.z?.let { put("z", it) }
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
            session.teleportBackResult().toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Teleport Back initiated.")
        }

        "forward" -> {
            if (session.state.value != ConnectionState.CONNECTED) {
                return McpExecutionResult(isError = true, text = "Not connected to a region.")
            }
            session.teleportForwardResult().toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Teleport Forward initiated.")
        }

        "home" -> {
            if (session.state.value != ConnectionState.CONNECTED) {
                return McpExecutionResult(isError = true, text = "Not connected to a region.")
            }
            session.teleportHomeResult().toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Teleport Home initiated.")
        }

        "teleport_recent" -> {
            if (session.state.value != ConnectionState.CONNECTED) {
                return McpExecutionResult(isError = true, text = "Not connected to a region.")
            }
            val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, session.rlva)
            val idx = arguments.argInt("index")
            val regionQuery = if (privacy.hideLocation) {
                null
            } else {
                arguments.argTrimmedOrNull("regionName")
                    ?: arguments.argTrimmedOrNull("query")
            }
            val target = when {
                idx != null -> recent.getOrNull(idx)
                !regionQuery.isNullOrBlank() -> TeleportHistoryFilter.filter(recent, regionQuery).firstOrNull()
                else -> recent.firstOrNull()
            } ?: return McpExecutionResult(isError = true, text = "No matching recent teleport history entry found.")
            session.teleportToHistoryEntryResult(target).toMcpErrorOrNull()?.let { return it }
            val destinationLabel = if (privacy.hideLocation) {
                RlvaPrivacyRedactor.REDACTED_LOCATION
            } else {
                target.displayLabel
            }
            McpExecutionResult(text = "Teleporting to recent location $destinationLabel.")
        }

        else -> McpExecutionResult(
            isError = true,
            text = "Unsupported teleport_history_action '$action'. Use list, back, forward, home, or teleport_recent.",
        )
    }
}

internal fun McpSessionBridgeImpl.sendSocialMessage(arguments: JsonObject): McpExecutionResult {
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
            val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, session.rlva)
            val canShowNearby = host.canShowNearby.value &&
                RlvaNearbyFilter.canShowNearby(host.rlvaEnabled.value, session.rlva)
            val rlvaImRestrictedError = McpExecutionResult(
                isError = true,
                text = "Instant messaging is restricted by active RLVa lock.",
            )
            val rawUuid = arguments.argTrimmedOrNull("targetUuid")
            val recipientName = arguments.argTrimmedOrNull("recipientName")
            val explicitTargetId = rawUuid?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            val targetId = when {
                explicitTargetId != null -> explicitTargetId

                recipientName != null -> {
                    if (privacy.hideNames) {
                        return rlvaImRestrictedError
                    }
                    val visibleNearby = if (canShowNearby) host.visibleNearby.value else emptyList()
                    session.friends.value.firstOrNull { it.name?.contains(recipientName, ignoreCase = true) == true }?.id
                        ?: visibleNearby.firstOrNull { it.name?.contains(recipientName, ignoreCase = true) == true }?.id
                        ?: return if (!canShowNearby || !host.canSendImTo(null, recipientName)) {
                            rlvaImRestrictedError
                        } else {
                            McpExecutionResult(isError = true, text = "Could not resolve resident targetUuid or recipientName.")
                        }
                }

                else -> return McpExecutionResult(isError = true, text = "Could not resolve resident targetUuid or recipientName.")
            }
            if (!host.canSendImTo(targetId, recipientName)) {
                return rlvaImRestrictedError
            }
            session.sendInstantMessageResult(targetId, msg, peerName = recipientName).toMcpErrorOrNull()?.let { return it }
            val recipientDisplay = if (privacy.hideNames) {
                RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME
            } else {
                targetId.toString()
            }
            McpExecutionResult(text = "Sent IM to $recipientDisplay (${msg.length} chars).")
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
            session.sendGroupChatResult(groupId, msg).toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Sent group chat to $groupId (${msg.length} chars).")
        }

        else -> McpExecutionResult(isError = true, text = "Unsupported social mode '$mode'. Use im, group_chat, or presence.")
    }
}

internal suspend fun McpSessionBridgeImpl.wearOrDetachInventory(arguments: JsonObject): McpExecutionResult {
    val session = host.session
    return McpSessionBridgeImpl.executeWearOrDetachInventory(
        arguments = arguments,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        canOpenInventory = { !host.rlvaEnabled.value || session.rlva.canOpenInventory() },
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
        attachItem = { item -> McpSessionBridgeImpl.attachInventoryItemForMcpWear(session, item) },
        takeOffOrDetachItem = { item -> session.takeOffOrDetachItemResult(item) },
        resolveAttachmentPointName = { itemId -> session.resolveAttachmentPointName(itemId) },
        detachItemById = { itemId, pointName -> session.detachInventoryItemResult(itemId, pointName) },
    )
}

internal fun McpSessionBridgeImpl.triggerHudMacroTool(arguments: JsonObject): McpExecutionResult {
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

internal fun McpSessionBridgeImpl.selectAoSetTool(arguments: JsonObject): McpExecutionResult {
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

internal suspend fun McpSessionBridgeImpl.setEepEnvironmentTool(arguments: JsonObject): McpExecutionResult {
    val session = host.session
    if (host.rlvaEnabled.value && !session.rlva.canSetEnvironment()) {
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
            if (host.auroraWeather.useSharedEnvironment()) {
                McpExecutionResult(text = "Reverted to shared parcel/region EEP environment.")
            } else {
                McpExecutionResult(
                    isError = true,
                    text = "EEP environment change blocked by active RLVa @setenv restriction.",
                )
            }
        }

        "inventory" -> {
            if (host.rlvaEnabled.value && !session.rlva.canOpenInventory()) {
                return McpExecutionResult(
                    isError = true,
                    text = "Inventory EEP access is blocked by active RLVa @showinv restriction.",
                )
            }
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
                return if (host.auroraWeather.useSharedEnvironment()) {
                    McpExecutionResult(text = "Reverted to shared parcel/region EEP environment.")
                } else {
                    McpExecutionResult(
                        isError = true,
                        text = "EEP environment change blocked by active RLVa @setenv restriction.",
                    )
                }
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

internal suspend fun McpSessionBridgeImpl.captureUiTool(arguments: JsonObject): McpExecutionResult {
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

internal suspend fun McpSessionBridgeImpl.getUiTreeTool(arguments: JsonObject): McpExecutionResult {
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

internal suspend fun McpSessionBridgeImpl.uiInteractTool(arguments: JsonObject): McpExecutionResult {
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

internal fun McpSessionBridgeImpl.subCapabilityDenial(toolName: String, subject: String, caller: String? = null): String? {
    val perm = host.mcpPolicy.permissionFor(toolName)
    if (perm == McpToolPermission.ALLOW) return null
    val suffix = caller?.let { "; $it does not bypass $toolName approval." } ?: "."
    return "$subject: $toolName permission is ${perm.name} (not ALLOW)$suffix"
}

internal inline fun McpSessionBridgeImpl.runSubCapability(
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

internal fun McpSessionBridgeImpl.editObjectTool(arguments: JsonObject): McpExecutionResult {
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
            session.deleteObjectResult(localId).toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Delete requested for object #$localId.")
        }

        "take" -> {
            session.takeObjectResult(localId).toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Take requested for object #$localId.")
        }

        "return" -> {
            session.returnObjectResult(localId).toMcpErrorOrNull()?.let { return it }
            McpExecutionResult(text = "Return-to-owner requested for object #$localId.")
        }

        else -> McpExecutionResult(
            isError = true,
            text = "Unknown edit_object action '$action'. Use transform, delete, take, or return.",
        )
    }
}

internal fun McpSessionBridgeImpl.voiceMediaControlTool(arguments: JsonObject): McpExecutionResult {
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

internal fun JsonObject.argString(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
internal fun JsonObject.argTrimmedOrNull(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.trim()
internal fun JsonObject.argTrimmed(key: String): String = argTrimmedOrNull(key).orEmpty()
internal fun JsonObject.argNonBlank(key: String): String? = argTrimmedOrNull(key)?.ifEmpty { null }
internal fun JsonObject.argLowerOrNull(key: String): String? = argTrimmedOrNull(key)?.lowercase()
internal fun JsonObject.argLower(key: String): String = argLowerOrNull(key).orEmpty()
internal fun JsonObject.argUpperOrNull(key: String): String? = argTrimmedOrNull(key)?.uppercase()
internal fun JsonObject.argBoolean(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull
internal fun JsonObject.argInt(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull
internal fun JsonObject.argLong(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull
internal fun JsonObject.argDouble(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
internal fun JsonObject.argFloat(key: String): Float? = this[key]?.jsonPrimitive?.doubleOrNull?.toFloat()
