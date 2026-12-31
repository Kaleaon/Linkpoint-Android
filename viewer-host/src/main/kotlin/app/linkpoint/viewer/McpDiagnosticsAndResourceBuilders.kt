package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.savedPassword
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.world.MobileMaterialCompiler
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.math.sqrt

internal suspend fun McpSessionBridgeImpl.diagnosticsBundleTool(arguments: JsonObject): McpExecutionResult {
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

internal fun McpSessionBridgeImpl.buildMcpStatusJson(): String {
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

internal fun McpSessionBridgeImpl.triggerBugReportTool(arguments: JsonObject): McpExecutionResult {
    val title = arguments.argTrimmedOrNull("title")
        ?.takeIf { it.isNotBlank() }
        ?.take(160)
        ?: "MCP-triggered bug report"
    val detail = arguments.argTrimmedOrNull("detail")?.take(4000).orEmpty()
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, host.session.rlva)
    val route = "tab=${host.activeAppTab.value} " +
        "moreScreen=${host.activeMoreSubscreen.value ?: "NONE"} " +
        "worldTool=${host.activeWorldToolName.value} " +
        "startupOverlay=${host.activeStartupOverlay.value} " +
        "connectionState=${host.session.state.value.name} " +
        "region=${RlvaPrivacyRedactor.redactRegionName(host.session.region.value?.name, privacy)}"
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

internal fun McpSessionBridgeImpl.buildSocialSummaryJson(): String {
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
        put("nearbyAvatarCount", host.visibleNearby.value.size)
    }.toString()
}

// ---- Resource & Status JSON Builders --------------------------------------------------------

internal fun McpSessionBridgeImpl.buildAppStateJson(): String {
    val s = host.session
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, s.rlva)
    val backend = host.renderBackendStatus.value
    val stats = host.latestWorldStats.value
    val relay = host.mcpRelayState.value
    val localGrid = LocalGridRuntime.status.value
    return buildJsonObject {
        put("connectionState", s.state.value.name)
        put("regionName", RlvaPrivacyRedactor.redactRegionName(s.region.value?.name, privacy))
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

internal fun McpSessionBridgeImpl.buildRenderStatsJson(): String {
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
                    McpSessionBridgeImpl.TAG,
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
            mainPassDrawCalls = stats.mainPassDrawCalls,
            mainPassTriangleCount = stats.mainPassTriangleCount,
            offscreenDrawCalls = stats.offscreenDrawCalls,
            offscreenTriangleCount = stats.offscreenTriangleCount,
            drawTelemetryScope = stats.drawTelemetryScope,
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
            pboStagingBytes = stats.pboStagingBytes.coerceAtLeast(0L),
            pboUploadCount = stats.pboUploadCount.coerceAtLeast(0L),
            pboCpuFallbackCount = stats.pboCpuFallbackCount.coerceAtLeast(0L),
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
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, host.session.rlva)
    val redactedSnapshot = RlvaPrivacyRedactor.redactDiagnosticsSnapshot(diagnosticsSnapshot, privacy)
    val diagnosticsRoot = Json.parseToJsonElement(
        SceneDiagnosticsFormatter.toJson(redactedSnapshot, prettyPrint = false),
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
        put("pboStagingBytes", stats.pboStagingBytes.coerceAtLeast(0L))
        put("pboUploadCount", stats.pboUploadCount.coerceAtLeast(0L))
        put("pboCpuFallbackCount", stats.pboCpuFallbackCount.coerceAtLeast(0L))
    }.toString()
}

internal fun McpSessionBridgeImpl.buildAppDiagnosticsJson(includeBreadcrumbs: Boolean, includeMeshScan: Boolean): String {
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
            val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, host.session.rlva)
            put(
                "breadcrumbs",
                buildJsonArray {
                    for (b in host.bugReporter.recentBreadcrumbs(25)) {
                        add(
                            buildJsonObject {
                                put("timestampMs", b.timestampMs)
                                put("category", b.category)
                                put(
                                    "message",
                                    RlvaPrivacyRedactor.redactBreadcrumbMessage(
                                        category = b.category,
                                        message = b.message,
                                        policy = privacy,
                                    ),
                                )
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

internal fun McpSessionBridgeImpl.buildSavedAccountsJson(): String {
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

internal fun McpSessionBridgeImpl.buildSessionStatusJson(): String {
    val s = host.session
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, s.rlva)
    val r = s.region.value
    val p = RlvaPrivacyRedactor.redactPosition(s.agentPosition.value, privacy)
    val rlvaCount = s.rlvaRestrictions.value.size
    return buildJsonObject {
        put("connectionState", s.state.value.name)
        put("regionName", RlvaPrivacyRedactor.redactRegionName(r?.name, privacy))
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

internal fun McpSessionBridgeImpl.buildRegionJson(): String {
    val s = host.session
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, s.rlva)
    val r = s.region.value
    val parcel = s.parcel.value
    return buildJsonObject {
        put("regionName", RlvaPrivacyRedactor.redactRegionName(r?.name, privacy))
        put("handle", RlvaPrivacyRedactor.redactRegionHandle(r?.handle, privacy))
        put("waterHeight", (r?.waterHeight ?: 20f).toDouble())
        put("parcelName", RlvaPrivacyRedactor.redactParcelName(parcel?.name, privacy))
        put("parcelDescription", RlvaPrivacyRedactor.redactParcelDescription(parcel?.description, privacy))
    }.toString()
}

internal fun McpSessionBridgeImpl.buildNearbyAvatarsJson(): String {
    val s = host.session
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, s.rlva)
    val list = host.visibleNearby.value
    val myZ = s.agentPosition.value?.z ?: 0f
    return buildJsonObject {
        put("count", list.size)
        put(
            "avatars",
            buildJsonArray {
                for (av in list.take(40)) {
                    val entry = RlvaPrivacyRedactor.redactNearbyAvatar(av, myZ, privacy)
                    add(
                        buildJsonObject {
                            entry.id?.let { put("id", it) }
                            put("name", entry.name)
                            entry.distanceMeters?.let { put("distanceMeters", it) }
                            entry.x?.let { put("x", it) }
                            entry.y?.let { put("y", it) }
                            entry.z?.let { put("z", it) }
                            entry.altitudeDelta?.let { put("altitudeDelta", it) }
                        },
                    )
                }
            },
        )
    }.toString()
}

internal fun McpSessionBridgeImpl.searchSceneObjects(arguments: JsonObject): McpExecutionResult {
    val s = host.session
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, s.rlva)
    val query = arguments.argTrimmed("query")
    val requestedMaxDist = arguments.argDouble("maxDistanceMeters")?.coerceIn(1.0, 4096.0)
    val maxDist = if (privacy.hideLocation) null else requestedMaxDist
    val limit = (arguments.argInt("limit") ?: 25).coerceIn(1, 50)
    val rp = s.agentPosition.value
    val myX = rp?.x ?: 128f
    val myY = rp?.y ?: 128f
    val myZ = rp?.z ?: 30f
    val propsMap = s.objectProperties.value

    val matchedSequence = s.scene.snapshot()
        .asSequence()
        .filter { !it.isAvatar && it.parentId == 0L }
        .mapNotNull { obj ->
            val wt = s.scene.worldTransform(obj)?.first ?: obj.position
            val dx = wt.x - myX
            val dy = wt.y - myY
            val dz = wt.z - myZ
            val dist = sqrt((dx * dx + dy * dy + dz * dz).toDouble())
            if (maxDist != null && dist > maxDist) return@mapNotNull null
            val canShowHoverText = s.rlva.canShowHoverTextForObject(obj.fullId, isHud = false)
            val name = obj.fullId?.let { propsMap[it]?.name }
                ?.takeIf { it.isNotBlank() }
                ?: if (canShowHoverText) {
                    obj.text?.lineSequence()?.firstOrNull()?.trim()?.take(48)?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                ?: "Object #${obj.localId}"
            if (query.isNotEmpty() && !name.contains(query, ignoreCase = true)) return@mapNotNull null
            Triple(obj, name, Triple(wt, dist, obj.fullId?.toString().orEmpty()))
        }
    val matches = (
        if (privacy.hideLocation) {
            matchedSequence.sortedBy { it.first.localId }
        } else {
            matchedSequence.sortedBy { it.third.second }
        }
        )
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
                    val visibleDistance = RlvaPrivacyRedactor.redactDistance(dist, privacy)
                    val visiblePosition = RlvaPrivacyRedactor.redactPosition(wt, privacy)
                    add(
                        buildJsonObject {
                            put("localId", obj.localId)
                            put("uuid", uuidStr)
                            put("name", name)
                            visibleDistance?.let { put("distanceMeters", it) }
                            visiblePosition?.let { pos ->
                                put("x", pos.x.toDouble())
                                put("y", pos.y.toDouble())
                                put("z", pos.z.toDouble())
                            }
                        },
                    )
                }
            },
        )
    }.toString()
    return McpExecutionResult(text = payload)
}

internal fun McpSessionBridgeImpl.buildRecentChatJson(limit: Int): String {
    val session = host.session
    val privacy = RlvaPrivacyRedactor.resolve(host.rlvaEnabled.value, session.rlva)
    val selfId = session.selfId
    val regionName = session.region.value?.name
    val parcelName = session.parcel.value?.name
    val entries = session.chat.value.takeLast(limit)
    return buildJsonObject {
        put("count", entries.size)
        put(
            "messages",
            buildJsonArray {
                for (c in entries) {
                    val redacted = RlvaPrivacyRedactor.redactChatEntry(
                        entry = c,
                        policy = privacy,
                        selfId = selfId,
                        regionName = regionName,
                        parcelName = parcelName,
                    )
                    add(
                        buildJsonObject {
                            put("from", redacted.from)
                            put("text", redacted.text)
                            put("kind", redacted.kind.name)
                            put("timeMs", redacted.timestampMs)
                        },
                    )
                }
            },
        )
    }.toString()
}

internal fun McpSessionBridgeImpl.inventorySummary(arguments: JsonObject): McpExecutionResult {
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

internal fun McpSessionBridgeImpl.buildRlvaJson(): String {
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

internal fun McpSessionBridgeImpl.buildWeatherAndLookJson(): String {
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
