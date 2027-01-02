package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.AvatarPrefetchHooks
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.login.Grid
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationContextSnapshot
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.WorldMapRoutePlanner
import app.linkpoint.viewer.data.LinkpointBackupAgent
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.autoAcceptFriendTpForAccount
import app.linkpoint.viewer.data.autoAwayOnBackgroundForAccount
import app.linkpoint.viewer.data.autoAwayTimeoutSecondsForAccount
import app.linkpoint.viewer.data.autoResponseEnabledForAccount
import app.linkpoint.viewer.data.autoResponseMessageForAccount
import app.linkpoint.viewer.data.autoResponseMutedEnabledForAccount
import app.linkpoint.viewer.data.autoResponseMutedMessageForAccount
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabledForAccount
import app.linkpoint.viewer.data.autoResponseNonFriendsMessageForAccount
import app.linkpoint.viewer.data.awayMessageForAccount
import app.linkpoint.viewer.data.busyAutoDeclineInventoryForAccount
import app.linkpoint.viewer.data.busyAutoDeclineTpForAccount
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDeclineForAccount
import app.linkpoint.viewer.data.busyMessageForAccount
import app.linkpoint.viewer.data.loadAoProfile
import app.linkpoint.viewer.data.loadAssetBlacklist
import app.linkpoint.viewer.data.loadContactSets
import app.linkpoint.viewer.data.loadMediaFilterRules
import app.linkpoint.viewer.data.loadSafetyWatchlist
import app.linkpoint.viewer.data.loadVipFriendIds
import app.linkpoint.viewer.data.loadVoiceProcessingSettings
import app.linkpoint.viewer.data.rlvaEnabledForAccount
import app.linkpoint.viewer.data.rlvaOwnerVerificationModeForAccount
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.data.setLastLogoffEpochSec
import app.linkpoint.viewer.data.vipFriendsSkipAutoReplyForAccount
import app.linkpoint.viewer.data.voicePttEnabled
import app.linkpoint.viewer.data.voicePttToggleMode
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CoilImageHttpGuard
import app.linkpoint.viewer.net.NetworkHandoverCoordinator
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.SoundStudioChunkStager
import app.linkpoint.viewer.ui.applyShapePreviewToSceneStore
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.ViewportVideoRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal fun ViewerHost.wireSessionAndRegionCollectors() {
    studioLocalAssetStore.setOnDiskEvictedListener { evictedIds ->
        localTextureController.handleStudioLocalTexturesDiskEvicted(evictedIds)
    }
    val _ = scope.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion {
        releaseResources()
    }
    wireRegionAndAudioPolicyCollectors()
    val initialAccountScope = wireUploadSpoolingCollectors()
    wireNetworkAndThermalTelemetryCollectors()
    wireDisplayMcpAndPowerLockCollectors()
    wireAppearanceAndGroupReadinessCollectors()
    wireConnectionStateTransitionCollectors()
    wireHoverAutopilotAndAoSchedulers(initialAccountScope)
}

private fun ViewerHost.wireRegionAndAudioPolicyCollectors() {
    val _ = scope.launch {
        var previousRegionHandle: Long? = null
        session.region
            .map { it?.handle }
            .distinctUntilChanged()
            .collect { handle ->
                inventorySoundPreview.stop()
                if (handle != null && previousRegionHandle != null && handle != previousRegionHandle) {
                    avatarPoserController.clearLiveAlignmentScope()
                    TerrainComposition.clearNoiseCache()
                    WorldPicker.trimMemory(aggressive = true)
                }
                if (handle != null) previousRegionHandle = handle
            }
    }
    val _ = scope.launch {
        var hasSeenState = false
        session.state.collect { state ->
            if (state == ConnectionState.CONNECTED) {
                syncFavoriteLandmarkOrderFromPrefs()
                syncUserProtectedFoldersFromPrefs()
                uiSounds.preloadConfiguredSounds()
            } else {
                inventorySoundPreview.stop()
                if (hasSeenState) {
                    commuteBriefingController.stop()
                }
                spokenReadout.clearQueue()
                documentAudioReader.stop()
            }
            hasSeenState = true
        }
    }
    val _ = scope.launch {
        chatIntelligenceController.sessionEpoch
            .drop(1)
            .collect {
                commuteBriefingController.stop()
            }
    }
    val _ = scope.launch {
        combine(
            audioSettings.map { it.spokenReadoutEnabled }.distinctUntilChanged(),
            documentAudioReader.state.map { it.isPlaying }.distinctUntilChanged(),
            commuteBriefingController.state.map { it.isActive }.distinctUntilChanged(),
        ) { spokenReadoutEnabled, documentPlaying, commuteBriefingActive ->
            spokenReadoutEnabled || documentPlaying || commuteBriefingActive
        }.distinctUntilChanged().collect { shouldListen ->
            if (shouldListen) {
                registerSpokenReadoutOutputListeners()
            } else {
                unregisterSpokenReadoutOutputListeners()
            }
        }
    }
    val _ = scope.launch {
        var initialized = false
        audioSettings.map { it.spokenReadoutEnabled }.distinctUntilChanged().collect { enabled ->
            if (initialized) {
                syncSystemAudioPolicyObservation(spokenReadoutEnabled = enabled)
            } else {
                initialized = true
            }
        }
    }
    val _ = scope.launch {
        var initialized = false
        commuteBriefingController.state.map { it.isActive }.distinctUntilChanged().collect { active ->
            if (initialized || active) {
                syncSystemAudioPolicyObservation(commuteBriefingActive = active)
            }
            initialized = true
        }
    }
    val _ = scope.launch {
        var initialized = false
        documentAudioReader.state.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
            if (initialized || playing) {
                syncSystemAudioPolicyObservation(documentAudioReaderPlaying = playing)
            }
            initialized = true
        }
    }
    val _ = scope.launch {
        systemAudioPolicyGate.policyState.collect {
            notifySystemAudioPolicyChanged()
        }
    }
    val _ = scope.launch {
        kotlinx.coroutines.flow.combine(
            audioSettings.map { it.spokenReadoutEnabled }.distinctUntilChanged(),
            spokenReadout.state.map { it.isMuted }.distinctUntilChanged(),
        ) { enabled, muted ->
            enabled to muted
        }.collect { (enabled, muted) ->
            withContext(Dispatchers.Main) {
                val _ = ViewerService.syncSpokenReadout(
                    context = app,
                    active = enabled,
                    muted = muted,
                )
            }
        }
    }
    bluetoothAudioMonitor.start()
    carModeMonitor.start()
    systemAudioPolicyGate.startObserving()
    systemAudioPolicyGate.warmUpAsync()
    dndPresenceSyncController.start()
}

private fun ViewerHost.wireUploadSpoolingCollectors(): String {
    val _ = scope.launch(Dispatchers.IO) {
        savedPasswordCount.value = prefs.savedPasswordCount()
    }
    if (prefs.mcpEnabled || prefs.externalRoutineIntentEnabled) {
        ensureMcpTokensLoadedAsync()
    }
    if (prefs.outboundEventBridgeEnabled) {
        mcpController.ensureOutboundBroadcastSecretLoadedAsync()
    }
    val _ = scope.launch(Dispatchers.IO) {
        val activeUpload = pendingInboundUpload.value
        val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
        val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
            ?: activeBulkUploadBatchDirPath
        val _ = InboundShareStager.cleanupStaleFiles(
            cacheDir = app.cacheDir,
            keepFilePath = activeStagedPath,
            keepDirPath = activeBatchDir,
        )
        val _ = BulkUploadSpooler.cleanupStaleDirs(
            cacheDir = app.cacheDir,
            keepDirPath = activeBulkUploadSpoolDirPath,
        )
        val _ = SoundStudioChunkStager.cleanupStaleFiles(cacheDir = app.cacheDir)
        val _ = ViewportVideoRecorder.cleanupOrphanClips(cacheDir = app.cacheDir)
        val _ = OfflineColladaExportHelper.cleanupStaleFiles(
            cacheDir = app.cacheDir,
            keepFilePath = activeColladaStagedExportPath,
        )
        val _ = AutoBugReporter.sweepExpiredSharedExports(File(app.cacheDir, "shared"))
        val _ = offlineOutboxStore.sweepOrphanedStagedBuilds()
        val _ = ResidentVaultCodec.cleanupStaleFiles(stagingParentDir = app.cacheDir)
        val _ = LinkpointBackupAgent.cleanupStaleFiles(filesDir = app.filesDir)
    }
    McpRuntime.quickRoutineRunner = quickRoutineRunner
    quickRoutineRunner.outboundStepDispatcher = { step, stepContext ->
        outboundEventBridge.dispatchRoutineStepAsync(step, stepContext)
    }
    val _ = scope.launch {
        automationRuleEngine.events.collect { event ->
            if (event is app.linkpoint.core.mcp.AutomationRuleEvent.Fired) {
                outboundEventBridge.mirrorRuleFiredAsync(event)
            }
        }
    }
    McpRuntime.routinesProvider = { allRoutinesState.value }
    McpRuntime.appFunctionsEnabledProvider = { mcpAppFunctionsEnabled.value }
    McpRuntime.externalRoutineIntentEnabledProvider = { externalRoutineIntentEnabled.value }
    McpRuntime.externalRoutineTriggerTokenProvider = {
        externalRoutineTriggerToken.value.ifEmpty { prefs.externalRoutineTriggerToken }
    }
    McpRuntime.isSessionConnected = { session.state.value == ConnectionState.CONNECTED }
    McpRuntime.policyController = mcpPolicy
    McpRuntime.sessionBridge = mcpBridge
    mcpController.startAppFunctionsSync()
    session.setActiveGrid(initialGrid)
    session.setMaxBandwidthKbps(prefs.maxBandwidthKbps)
    syncFavoriteLandmarkOrderFromPrefs()
    syncUserProtectedFoldersFromPrefs()
    session.voice.engine = voiceEngine
    voiceEngine.setTelecomRouteSelector { deviceType, endpointId ->
        voiceTelecomCoordinator.requestEndpointChange(deviceType, endpointId)
    }
    voiceEngine.setTelecomResumeRequester {
        voiceTelecomCoordinator.requestResumeCall()
    }
    val _ = voiceTelecomCoordinator.registerAppOnStartup()
    session.voice.setPttEnabled(prefs.voicePttEnabled)
    session.voice.setPttToggleMode(prefs.voicePttToggleMode)
    voiceLiveCaptions.startObserving(scope, session.voice)
    session.updateVoiceProcessingSettings(prefs.loadVoiceProcessingSettings())
    val initialAccountScope = activeAccountKey()
    session.setRlvaEnabled(prefs.rlvaEnabledForAccount(initialAccountScope))
    session.rlva.debugSettingBridge = ViewerHostRlvaDebugSettingBridge(this)
    session.configureLovense(lovenseConfig.value)
    session.configureLslBridge(lslBridgeConfig.value)
    session.setRlvaOwnerVerificationMode(prefs.rlvaOwnerVerificationModeForAccount(initialAccountScope))
    session.setRlvaTrustedOwners(rlvaTrustedOwners.value)
    session.setRlvaTrustPolicy(rlvaTrustPolicy.value)
    ReactivePreloadingPolicy.bindPredictivePreloader(scope, effectivePredictivePreloading, predictivePreloader)
    val avatarPrefetchEnabled = combine(
        session.powerProfile,
        _worldTabActive,
        effectivePredictivePreloading,
    ) { profile, worldActive, predictivePreload ->
        profile.avatarPrefetchEnabled && worldActive && predictivePreload
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        session.powerProfile.value.avatarPrefetchEnabled &&
            _worldTabActive.value &&
            effectivePredictivePreloading.value,
    )
    backgroundCache.start()
    backgroundCache.startAvatarPrefetcher(
        sceneProvider = { if (session.state.value == ConnectionState.CONNECTED) session.scene else null },
        selfIdProvider = { session.selfId },
        hooks = AvatarPrefetchHooks(
            requestMesh = { meshes.request(it, highPriority = auroraSettings.value.progressiveAvatarStreaming) },
            requestMaterial = { materials.request(it) },
            peekMaterial = { materials.peek(it) },
            // Warm raw J2K into disk cache + lightweight 128px preview instead of decoding
            // full 512px RGBA8 bitmaps into JVM heap for off-screen avatars.
            requestTexture = { textures.requestMip(it, TextureFetcher.AVATAR_PRELOAD_MIP_DIM) },
            requestSculpt = { sculpts.request(it) },
            requestAnim = { animations.request(it) },
        ),
        enabled = avatarPrefetchEnabled,
        maxAvatars = avatarPrefetchMaxAvatars,
    )
    try {
        worldInput.refreshConnectedGamepads()
    } catch (t: Throwable) {
        val _ = bugReporter.captureException(
            throwable = t,
            title = "Gamepad input init failed",
        )
    }
    connectivityObserver?.refreshNow()
    renderBackendProbeJob = refreshRenderBackendCapabilityAsync()
    bugReporter.networkOnlineProvider = { networkMonitor.isOnline.value }
    bugReporter.contextProvider = {
        val telemetry = captureHostTelemetryBundle()
        AutoBugReporter.SessionContextSnapshot(
            gridName = Grid.byKey(prefs.gridKey, customGrids.value).label,
            avatarName = session.selfName?.takeIf { it.isNotBlank() } ?: "—",
            regionName = session.region.value?.name ?: "—",
            connectionState = session.state.value.name,
            currentScreen = activeMoreSubscreen.value ?: activeAppTab.value,
            layoutPack = layout.value,
            palette = palette.value,
            telemetryLines = errorRecoveryManager.telemetryLogs.value.take(20).map {
                "[${it.code}] ${it.category}: ${it.message}"
            },
            pipelineTelemetry = telemetry.pipelineTelemetry,
            frameTelemetry = telemetry.frameTelemetry,
            uiFrameTelemetry = telemetry.uiFrameTelemetry,
            textureDecodeTelemetry = telemetry.textureDecodeTelemetry,
            streamerStats = telemetry.streamerStats,
            avatarComplexity = telemetry.avatarComplexity,
            thermalGovernor = telemetry.thermalGovernor,
            simTelemetry = telemetry.simTelemetry,
            assetTelemetry = telemetry.assetTelemetry,
            networkTelemetry = telemetry.networkTelemetry,
            gpuTextureEvictions = telemetry.gpuTextureEvictions,
            gpuTextureEvictedBytes = telemetry.gpuTextureEvictedBytes,
        )
    }
    return initialAccountScope
}

private fun ViewerHost.wireNetworkAndThermalTelemetryCollectors() {
    // Automatically capture breadcrumbs, flush on login & connectivity recovery, and rebind active UDP/Caps transport.
    scope.launch {
        var wasOnline = networkMonitor.isOnline.value
        networkMonitor.isOnline.collect { online ->
            if (online && !wasOnline) {
                bugReporter.recordBreadcrumb("network", "Connectivity restored")
                bugReporter.onConnectivityRestored()
            } else if (!online && wasOnline) {
                bugReporter.recordBreadcrumb("network", "Connectivity lost")
            }
            wasOnline = online
        }
    }
    val probePrimaryAndCompanionsAfterHandover: suspend () -> Unit = {
        coroutineScope {
            if (isPrimarySessionRecoveryEligible(session.state.value)) {
                val _ = launch {
                    try {
                        session.probeOrReconnectAfterHandover()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Isolate primary recovery failures so companion sessions still probe.
                    }
                }
            }
            val _ = launch {
                companionSessionManager.probeOrReconnectAfterHandover()
            }
        }
    }
    val dozeExitCoordinator = DozeExitRecoveryCoordinator(
        scope = scope,
        connectionStateProvider = {
            resolveEffectiveKeepaliveConnectionState(
                primaryState = session.state.value,
                companionState = companionSessionManager.effectiveConnectionState(),
            )
        },
        wakeAutoReconnect = {
            autoReconnectController.wakeScheduledBackoff()
            companionSessionManager.wakeScheduledAutoReconnects()
        },
        withWakeLock = { reason, timeoutMs, block ->
            powerAndWifiLocks.withWakeLock(reason, timeoutMs) {
                block()
            }
        },
        probeSession = probePrimaryAndCompanionsAfterHandover,
        onDozeExitBreadcrumb = { st ->
            bugReporter.recordBreadcrumb(
                "power",
                "Doze exit detected (state=${st.name}); waking reconnect and recovering circuit, voice, and parcel audio",
            )
        },
        isOnlineProvider = { networkMonitor.isOnline.value },
        isOfflineAudioActiveProvider = { parcelAudio.hasRecoverableStream() },
        onEvictHttpConnections = { evictAllHttpIdleConnections() },
        onVoiceHandover = {
            if (isPrimarySessionRecoveryEligible(session.state.value)) {
                session.voice.onNetworkHandover()
            }
        },
        onParcelAudioReconnect = {
            if (isPrimarySessionRecoveryEligible(session.state.value) || parcelAudio.hasRecoverableStream()) {
                withContext(Dispatchers.Main) {
                    parcelAudio.reconnectActiveStreams()
                }
            }
        },
        onFlushPendingDigests = {
            backgroundNotifications.flushPendingGroupDigestsAndAwaitIpc()
        },
    )
    connectivityObserver?.onDozeExit = { dozeExitCoordinator.onDozeExited() }
    registerExactAlarmPermissionReceiver()
    val _ = scope.launch {
        kotlinx.coroutines.flow.combine(
            kotlinx.coroutines.flow.combine(
                session.state,
                session.isAgentPaused,
                networkMonitor.isOnline,
                autoReconnectController.state,
                session.inForeground,
            ) { state, paused, online, reconnectState, inForeground ->
                ViewerHost.PrimaryKeepaliveInputs(
                    state = state,
                    agentPaused = paused,
                    online = online,
                    autoReconnectState = reconnectState,
                    inForeground = inForeground,
                )
            },
            companionSessionManager.companionAlts,
            companionSessionManager.companionAutoReconnectState,
        ) { primary, _, companionReconnectState ->
            val companionState = companionSessionManager.effectiveConnectionState()
            ViewerHost.KeepaliveSyncInputs(
                state = resolveEffectiveKeepaliveConnectionState(
                    primaryState = primary.state,
                    companionState = companionState,
                ),
                agentPaused = resolveKeepaliveAgentPaused(
                    primaryState = primary.state,
                    primaryAgentPaused = primary.agentPaused,
                    companionState = companionState,
                    companionsAllPaused = companionSessionManager.areAllConnectedSessionsPaused(),
                ),
                online = primary.online,
                autoReconnectState = resolveEffectiveAutoReconnectState(
                    primaryState = primary.autoReconnectState,
                    companionState = companionReconnectState,
                ),
                inForeground = primary.inForeground,
            )
        }.distinctUntilChanged().collect { inputs ->
            val _ = syncBackgroundPauseWakeLockForState(
                state = inputs.state,
                inForeground = inputs.inForeground,
                agentPaused = inputs.agentPaused,
                isOnline = inputs.online,
                currentlyHeld = powerAndWifiLocks.isWakeLockReasonHeld(BACKGROUND_PAUSE_WAKE_LOCK_REASON),
                locks = powerAndWifiLocks,
            )
            backgroundKeepaliveScheduler.sync(
                state = inputs.state,
                agentPaused = inputs.agentPaused,
                online = inputs.online,
                autoReconnectState = inputs.autoReconnectState,
                inForeground = inputs.inForeground,
            )
        }
    }
    NetworkHandoverCoordinator(
        scope = scope,
        networkMonitor = networkMonitor,
        connectionStateProvider = {
            resolveEffectiveKeepaliveConnectionState(
                primaryState = session.state.value,
                companionState = companionSessionManager.effectiveConnectionState(),
            )
        },
        isOfflineAudioActiveProvider = { parcelAudio.hasRecoverableStream() },
        onHandoverBreadcrumb = { gen, st ->
            if (st == ConnectionState.CONNECTED) {
                bugReporter.recordBreadcrumb(
                    "network",
                    "Network handover (gen=$gen); probing active transport, voice, and parcel audio",
                )
            } else if (st == ConnectionState.RECONNECTING) {
                bugReporter.recordBreadcrumb(
                    "network",
                    "Network restored while reconnecting (gen=$gen); probing transport",
                )
            } else if (st == ConnectionState.DISCONNECTED || st == ConnectionState.LOGGING_OUT) {
                bugReporter.recordBreadcrumb(
                    "network",
                    "Network handover while disconnected (gen=$gen); reconnecting active parcel audio",
                )
            }
        },
        withWakeLock = { reason, block ->
            powerAndWifiLocks.withWakeLock(reason) {
                block()
            }
        },
        onEvictHttpConnections = { evictAllHttpIdleConnections() },
        probeOrReconnect = probePrimaryAndCompanionsAfterHandover,
        rebindTransport = probePrimaryAndCompanionsAfterHandover,
        onVoiceHandover = {
            if (isPrimarySessionRecoveryEligible(session.state.value)) {
                session.voice.onNetworkHandover()
            }
        },
        onParcelAudioReconnect = {
            if (isPrimarySessionRecoveryEligible(session.state.value) || parcelAudio.hasRecoverableStream()) {
                withContext(Dispatchers.Main) {
                    parcelAudio.reconnectActiveStreams()
                }
            }
        },
    ).start()
    try {
        backgroundNotifications.start()
        mcpApprovalNotifications.start()
    } catch (t: Throwable) {
        val _ = bugReporter.captureException(
            throwable = t,
            title = "Background notification init failed",
        )
    }
    foregroundAlertRouter.start()
    startGroupNoticeChatLoggingBridge()
    startRadarPresenceAlertRouting()
    bindForegroundLifecycle(scope, appInForeground, session)
    applyPocketModeRuntime(_pocketModeEnabled.value)
    scope.launch {
        kotlinx.coroutines.flow.combine(
            networkMonitor.isMetered,
            cellularDataSaverMode,
            cellularDataSaverPreset,
            cellularThermalCoordinationEnabled,
        ) { metered, mode, preset, thermalEnabled ->
            Pair(metered, Triple(mode, preset, thermalEnabled))
        }.collect { (metered, _) ->
            syncCellularDataSaverRuntime()
            voiceEngine.refreshTransportStats()
            val bytes = meteredTrafficTracker.sample(
                isMeteredNow = metered,
                sessionBudgetMb = cellularDataBudgetMb.value,
                hourlyBudgetMb = cellularHourlyDataBudgetMb.value,
            )
            _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
                meteredSessionBytes = bytes,
                budgetMb = cellularDataBudgetMb.value,
            )
            _cellularHourlyBudgetWarningActive.value =
                meteredTrafficTracker.meteredTrafficSnapshot.value.forecast.projectedHourlyExceedsTarget
        }
    }
    scope.launch {
        latestWorldStats
            .map { it.thermalGovernor }
            .distinctUntilChanged()
            .collect {
                syncCellularDataSaverRuntime()
            }
    }
    val effectiveBackgroundBudgetMb = kotlinx.coroutines.flow.combine(
        cellularDataBudgetMb,
        cellularHourlyDataBudgetMb,
    ) { sessionMb, hourlyMb ->
        maxOf(sessionMb, hourlyMb)
    }.stateIn(
        scope = scope,
        started = kotlinx.coroutines.flow.SharingStarted.Eagerly,
        initialValue = maxOf(cellularDataBudgetMb.value, cellularHourlyDataBudgetMb.value),
    )
    scope.launch {
        runMeteredTrafficPollingScheduler(
            isMetered = networkMonitor.isMetered,
            connectionState = session.state,
            appInForeground = appInForeground,
            budgetMb = effectiveBackgroundBudgetMb,
            foregroundIntervalMs = METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS,
            backgroundIntervalMs = METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS,
        ) {
            voiceEngine.refreshTransportStats()
            val bytes = meteredTrafficTracker.sample(
                isMeteredNow = true,
                sessionBudgetMb = cellularDataBudgetMb.value,
                hourlyBudgetMb = cellularHourlyDataBudgetMb.value,
            )
            _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
                meteredSessionBytes = bytes,
                budgetMb = cellularDataBudgetMb.value,
            )
            _cellularHourlyBudgetWarningActive.value =
                meteredTrafficTracker.meteredTrafficSnapshot.value.forecast.projectedHourlyExceedsTarget
        }
    }
    scope.launch {
        kotlinx.coroutines.flow.combine(
            session.state,
            session.teleportSession,
        ) { connState, tp ->
            val teleportLoading = tp != null &&
                tp.active &&
                (
                    tp.phase == TeleportPhase.INITIATING ||
                        tp.phase == TeleportPhase.CONTACTING ||
                        tp.phase == TeleportPhase.PREPARING ||
                        tp.phase == TeleportPhase.ARRIVING
                    )
            val isLoading = connState == ConnectionState.CONNECTING ||
                connState == ConnectionState.RECONNECTING ||
                teleportLoading
            val interactive = connState == ConnectionState.CONNECTED && !isLoading
            isLoading to interactive
        }.collect { (isLoading, interactive) ->
            displayPowerMonitor.reportGameState(
                isLoading = isLoading,
                interactive = interactive,
            )
        }
    }
    hoverSyncDebouncer.observeSession(session)
    scope.launch {
        var lastRegionHandle: Long? = null
        var lastRecordedVisitHandle: Long? = null
        session.region.collect { region ->
            val handle = region?.handle
            if (handle != null && lastRegionHandle != null && handle != lastRegionHandle) {
                val _ = assetBlacklistStore.clearTemporary()
                griefGuard.onSessionOrRegionReset()
                J2kDecoder.resetTelemetry()
                NativeJ2kDecoder.resetTelemetry()
                if (progressiveDrawDistanceEnabled.value) {
                    progressiveDrawDistanceController.start(
                        targetDrawDistanceMeters = drawDistanceMeters.value,
                        intervalSeconds = progressiveDrawDistanceIntervalSeconds.value,
                    )
                }
            }
            if (region == null || handle == null || handle == 0L) {
                lastRecordedVisitHandle = null
            } else if (region.access != 254 && region.access != 255) {
                val currentRoute = activeContiguousRoute.value
                if (currentRoute != null) {
                    val advanced = WorldMapRoutePlanner.advanceRouteOnRegionChange(
                        route = currentRoute,
                        currentGridX = region.gridX,
                        currentGridY = region.gridY,
                    )
                    if (advanced !== currentRoute) {
                        setActiveContiguousRoute(advanced)
                    }
                }
                val regionName = region.name?.trim().orEmpty()
                if (regionName.isNotEmpty() && region.gridX >= 0 && region.gridY >= 0 && handle != lastRecordedVisitHandle) {
                    lastRecordedVisitHandle = handle
                    val accountScope = activeAccountKey()
                    val gx = region.gridX
                    val gy = region.gridY
                    val visitedAt = System.currentTimeMillis()
                    scope.launch(Dispatchers.IO) {
                        val _ = explorationPassportStore.recordVisit(
                            accountScope = accountScope,
                            gridX = gx,
                            gridY = gy,
                            regionName = regionName,
                            visitedAtEpochMs = visitedAt,
                        )
                    }
                }
            }
            lastRegionHandle = handle
        }
    }
    scope.launch {
        combine(
            session.state,
            session.region,
            session.groups,
            groupTitleRegionCoordinator.hydrationRevision,
        ) { connState, region, groups, _ ->
            Triple(connState, region, groups)
        }.collect { (connState, region, groups) ->
            val _ = groupTitleRegionCoordinator.onSessionRegionOrGroupsChanged(
                connectionState = connState,
                region = region,
                groups = groups,
            )
        }
    }
    scope.launch {
        val networkTransportFlow = networkMonitor.networkTransport
            ?: MutableStateFlow(NetworkTransport.NONE)
        val deviceContextFlow = combine(
            bluetoothAudioMonitor.state,
            networkMonitor.isOnline,
            networkMonitor.isMetered,
            networkMonitor.networkGeneration,
            networkTransportFlow,
        ) { btState, isOnline, isMetered, _, transport ->
            val effectiveTransport = when {
                !isOnline -> NetworkTransport.NONE
                transport != NetworkTransport.NONE -> transport
                isMetered -> NetworkTransport.CELLULAR
                else -> NetworkTransport.WIFI
            }
            AutomationDeviceInputs(
                bluetoothAudioConnected = btState.connected,
                bluetoothAudioDeviceLabel = btState.deviceLabel,
                networkTransport = effectiveTransport,
            )
        }
        val localClockFlow = kotlinx.coroutines.flow.flow {
            while (true) {
                val now = java.time.ZonedDateTime.now()
                emit((now.hour * 60 + now.minute) to now.dayOfWeek.value)
                val delayMs = ((60 - now.second) * 1_000L - (now.nano / 1_000_000L)).coerceAtLeast(1_000L)
                delay(delayMs)
            }
        }.distinctUntilChanged()
        val sessionInputsFlow = combine(
            session.region,
            session.parcel,
            displayPowerMonitor.telemetry,
            appInForeground,
            activeGridCacheKey,
        ) { region, parcel, telemetry, inForeground, gridScope ->
            AutomationSessionInputs(
                region = region,
                parcel = parcel,
                powerState = telemetry.powerState,
                appInForeground = inForeground,
                gridScope = gridScope,
            )
        }
        buildAutomationContextFlow(
            rulesFlow = automationRules,
            killSwitchFlow = mcpPolicy.killSwitchEngaged,
            sessionInputsFlow = sessionInputsFlow,
            deviceInputsFlow = deviceContextFlow,
            carModeActiveFlow = carModeMonitor.state.map { it.active }.distinctUntilChanged(),
            nearbyFlow = session.nearby,
            friendsFlow = session.friends,
            contactSetStateFlow = contactSetState,
            localClockFlow = localClockFlow,
            onBaselineReset = { automationRuleEngine.resetBaseline() },
        ).collect { snapshot ->
            automationRuleEngine.onContextChanged(snapshot)
        }
    }
    scope.launch {
        combine(
            session.region,
            session.parcel,
            activeGridCacheKey,
            session.state,
        ) { region, parcel, gridScope, connectionState ->
            ParcelVenueLocation(
                gridScope = gridScope,
                regionHandle = region?.handle,
                regionName = region?.name.orEmpty(),
                parcel = parcel,
                isConnected = connectionState != ConnectionState.DISCONNECTED,
            )
        }.distinctUntilChanged().collect { location ->
            parcelVenueProfileController.onLocationChanged(location)
        }
    }
    hapticsController.attachObservers(
        scope = scope,
        session = session,
        displayPowerMonitor = displayPowerMonitor,
        activeBeacon = activeBeacon,
        trackedMiniMapAvatarIdProvider = { miniMapState.value.trackedAvatarId },
        hopItineraryState = hopItineraryController.state,
        hideLocationProvider = {
            privacyShieldState.value.effectiveHideLocation(
                rlvaHidesLocation = rlvaEnabled.value && !session.rlva.canShowLocation(),
            )
        },
        locationGuardFlows = listOf(privacyShieldState, rlvaEnabled, session.rlvaRestrictions, miniMapState),
    )
    danceDeckController.attachObservers(scope, session)
    scope.launch {
        parcelAudio.state.collect { audioState ->
            performanceDeckController.onParcelAudioStateChanged(audioState)
        }
    }
}

private fun ViewerHost.wireDisplayMcpAndPowerLockCollectors() {
    scope.launch {
        displayPowerMonitor.externalDisplays.collect { displays ->
            _externalPresentationState.update { current ->
                ExternalPresentationPolicy.onAvailableDisplaysChanged(current, displays)
            }
        }
    }
    scope.launch {
        quickRoutineStatus.collect { status ->
            mcpController.onRoutineStatusUpdated(status)
        }
    }
    scope.launch {
        session.mapServerUrl.collect { mapServerUrl ->
            streamingCache.updateImageHostPolicy(
                CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                    mapServerUrl = mapServerUrl,
                    endpointPolicy = activeEndpointPolicy.get(),
                ),
            )
        }
    }
    scope.launch {
        session.isAgentPaused.collect {
            syncPowerWifiLock()
        }
    }
    scope.launch {
        session.voice.voiceContinuityActive.collect { active ->
            syncPowerWifiLock(voiceContinuityActive = active)
        }
    }
}

private fun ViewerHost.wireAppearanceAndGroupReadinessCollectors() {
    scope.launch {
        session.appearanceDraftResetRevision.drop(1).collect {
            val sid = session.selfId
            appearanceDraft.reset(selfId = sid, appearance = session.scene.avatarAppearance(sid))
            appearanceBomPreview.clearAll()
        }
    }
    scope.launch {
        session.appearanceDraftSlotInvalidations.collect { invalidation ->
            val sid = session.selfId
            appearanceDraft.invalidateSlots(
                slots = invalidation.slots,
                selfId = sid,
                appearance = session.scene.avatarAppearance(sid),
                itemIds = invalidation.itemIds,
            )
            for (slot in invalidation.slots) {
                appearanceBomPreview.clearForWearableType(slot, recompositeRemainingDirty = true)
            }
        }
    }
    appearanceBomPreview.attachDraftLifecycleObserver(appearanceDraft.state)
    scope.launch {
        var previousSyncState: AppearanceSyncState = session.appearanceSyncState.value
        session.appearanceSyncState.collect { syncState ->
            val wasActive = previousSyncState.isActive
            previousSyncState = syncState
            if (syncState is AppearanceSyncState.Idle && !wasActive) {
                return@collect
            }
            val wornShape = session.wornWearables.value[WearableType.SHAPE]?.lastOrNull()
            appearanceDraft.onSyncStateChanged(
                syncState = syncState,
                shapeItemId = wornShape?.itemId,
                shapeName = wornShape?.name,
                ownerId = session.selfId,
            )
        }
    }
    scope.launch {
        session.scene.appearanceRevision.collect {
            val sid = session.selfId
            appearanceDraft.onAppearanceUpdate(sid, session.scene.avatarAppearance(sid))
        }
    }
    scope.launch {
        var previousStackableOrders: Map<WearableType, List<UUID>>? = null
        session.wornWearables.collect { worn ->
            val currentOrders = stackableWornLayerOrders(worn)
            val previousOrders = previousStackableOrders
            previousStackableOrders = currentOrders
            if (previousOrders == null) {
                return@collect
            }
            val changedOrders = diffStackableLayerOrders(previousOrders, currentOrders)
            if (changedOrders.isEmpty()) {
                return@collect
            }
            val prevParams = appearanceDraft.state.value.previewParams
            val nextState = appearanceDraft.onWornLayerOrdersChanged(changedOrders)
            if (!nextState.previewParams.contentEquals(prevParams)) {
                applyShapePreviewToSceneStore(
                    scene = session.scene,
                    selfId = session.selfId,
                    nextParams = nextState.previewParams,
                    activeGridHoverZ = localHoverHeight.value,
                    authoritative = false,
                )
            }
            appearanceBomPreview.recompositeOwnedPreviewsForWearableTypes(changedOrders.keys)
        }
    }
    scope.launch {
        // Level-triggered, not edge-triggered: re-evaluate the flush on every
        // input that can make a queued entry ready (capabilities settling or
        // arriving, connection state, queue contents, connectivity return).
        // The previous capabilitiesSettled-only collector dropped its one
        // emission whenever the CONNECTED gate was closed at that instant,
        // caps landed after the settled flag, or a flush attempt failed --
        // stranding queued group chat with no further trigger to launch its
        // ChatSessionRequest on reconnect (Publish #615).
        combine(
            session.capabilitiesSettled,
            session.state,
            session.capabilities,
            outboundChatQueue.pendingMessages,
            networkMonitor.isOnline,
        ) { settled, state, _capabilities, pending, _online ->
            settled && state == ConnectionState.CONNECTED && pending.isNotEmpty()
        }.collect { shouldFlush ->
            if (shouldFlush) {
                try {
                    val _ = flushOutboundChatQueueOnConnect()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    // A failed flush must not kill this collector: the next
                    // input change re-triggers the flush.
                    bugReporter.recordBreadcrumb(
                        "chat",
                        "Outbound chat flush failed: ${t.javaClass.simpleName}",
                    )
                }
            }
        }
    }
    scope.launch {
        session.readyGroupSessions.collect { readyGroups ->
            if (readyGroups.isNotEmpty() && session.capabilitiesSettled.value && session.state.value == ConnectionState.CONNECTED) {
                val _ = flushOutboundChatQueueOnConnect()
            }
        }
    }
    scope.launch {
        combine(
            session.capabilitiesSettled,
            session.state,
            session.capabilities.map { it["UpdateAgentLanguage"]?.takeIf(String::isNotBlank) },
        ) { settled, state, capUrl ->
            if (settled && state == ConnectionState.CONNECTED) capUrl else null
        }.distinctUntilChanged().collect { capUrl ->
            if (capUrl != null) {
                syncAgentLanguageToSession()
            }
        }
    }
    scope.launch {
        combine(session.state, networkMonitor.isOnline) { state, isOnline ->
            state to isOnline
        }.distinctUntilChanged().collect { (state, isOnline) ->
            val _ = syncReconnectWakeLockForState(
                state = state,
                isOnline = isOnline,
                currentlyHeld = powerAndWifiLocks.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
                locks = powerAndWifiLocks,
            )
        }
    }
}

private fun ViewerHost.wireConnectionStateTransitionCollectors() {
    scope.launch {
        var seenNonDisconnectedState = false
        session.state.collect { st ->
            try {
                if (st != ConnectionState.DISCONNECTED) {
                    seenNonDisconnectedState = true
                }
                bugReporter.recordBreadcrumb("session", "Connection state -> ${st.name}")
                if (st != ConnectionState.DISCONNECTED) {
                    syncPowerWifiLock(state = st)
                }
                if (st == ConnectionState.CONNECTING) {
                    groupChatHydratedForSession.set(false)
                    connectivityObserver?.start()
                    syncForegroundService()
                }
                if (st == ConnectionState.RECONNECTING) {
                    connectivityObserver?.start()
                    syncForegroundService(statusOverride = "Reconnecting…")
                }
                if (st == ConnectionState.CONNECTED) {
                    connectivityObserver?.start()
                    wasConnected = true
                    userInitiatedLogout = false
                    lastDisconnectWasKick = false
                    autoReconnectController.cancel()
                    _observedConnected.value = true
                    lastDisconnectNotice.value = null
                    bugReporter.onLoginCompleted()
                    val selfId = session.selfId
                    appearanceDraft.bindSelfId(selfId, session.scene.avatarAppearance(selfId))
                    if (selfId != null) {
                        multiHudPersistence.bindAndHydrate(
                            avatarId = selfId,
                            gridScope = prefs.activeGridCacheKey,
                        )
                        _hudTapMacros.value = multiHudState.hudTapMacros
                        val serverHover = session.scene.avatarAppearance(selfId)?.hoverHeight?.z
                            ?.takeIf { it.isFinite() }
                            ?.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT)
                            ?: 0f
                        localHoverHeight.value = if (kotlin.math.abs(serverHover) < 0.004f) 0f else serverHover
                    }
                    val connectedScope = ensureConnectedPersistenceScope(selfId)
                    val accountKey = connectedScope.accountKey
                    val legacyAccount = connectedScope.legacyAccountKey
                    chatDrafts.bindAccount(accountKey)
                    scriptEditorDrafts.bindAccount(accountKey)
                    notecardEditorSessions.bindAccount(accountKey)
                    chatSentHistory.bindAccount(accountKey)
                    dismissedImThreads.bindAccount(accountKey)
                    imInboxTriage.bindAccount(accountKey)
                    chatNavigationState.bindAccount(accountKey)
                    lindenLedger.bindAccount(accountKey)
                    merchantReplyTemplates.bindAccount(accountKey)
                    performanceDeckController.bindAccount(accountKey)
                    hopItineraryController.bindAccount(accountKey)
                    regionTrackerController.bindAccount(accountKey)
                    groupTitleRegionCoordinator.bindAccount(accountKey)
                    hypergridPassportController.bindAccount(accountKey)
                    shoppingWishlistController.bindAccount(accountKey)
                    inventoryOrganizationController.bindAccount(accountKey)
                    landWatchdog.bindAccount(accountKey, gridScope = activeGridCacheKey.value)
                    landWatchdog.scheduleLocaleReconciliation()
                    parcelAudio.bindAccountScope(accountKey)
                    pinnedOutfitIds.value = outfitLookbookStore.loadPinnedIds(accountKey)
                    outfitTagsByFolder.value = outfitLookbookStore.loadOutfitTags(accountKey)
                    outfitColorsByFolder.value = outfitLookbookStore.loadOutfitDominantColors(accountKey)
                    outfitWearHistoryByFolder.value = outfitLookbookStore.loadOutfitWearHistory(accountKey)
                    contactSetState.value = prefs.loadContactSets(accountKey)
                    val loadedVipIds = prefs.loadVipFriendIds(accountKey)
                    vipFriendIds.value = loadedVipIds
                    session.setVipFriendIds(loadedVipIds)
                    bindRecentPeopleAccount(accountKey)
                    reloadAccountScopedSocialAndRlvaPrefs(accountKey)
                    aoProfile.value = prefs.loadAoProfile(accountKey, legacyAccount)
                    assetBlacklistStore.loadPermanent(
                        entries = prefs.loadAssetBlacklist(accountKey, legacyAccount),
                        clearTemporary = true,
                        selfAvatarId = session.selfId,
                    )
                    safetyWatchlistStore.load(
                        newEntries = prefs.loadSafetyWatchlist(accountKey, legacyAccount),
                        selfAvatarId = session.selfId,
                    )
                    latestWatchlistAlert.value = null
                    mediaDomainFilterStore.loadPermanent(
                        rules = prefs.loadMediaFilterRules(accountKey, legacyAccount),
                        clearSession = true,
                    )
                    griefGuard.onSessionOrRegionReset()
                    J2kDecoder.resetTelemetry()
                    NativeJ2kDecoder.resetTelemetry()
                    griefPanicShieldController.reset()
                    safeArrivalOverrideController.reset()
                    if (progressiveDrawDistanceEnabled.value) {
                        progressiveDrawDistanceController.start(
                            targetDrawDistanceMeters = drawDistanceMeters.value,
                            intervalSeconds = progressiveDrawDistanceIntervalSeconds.value,
                        )
                    } else {
                        progressiveDrawDistanceController.reset()
                    }
                    crowdDietController.clear()
                    preTeleportReadinessCoordinator.cancel()
                    syncForegroundService()
                    flushPendingInboundActionsOnConnect()
                    val _ = flushOutboundChatQueueOnConnect()
                    loadPendingOutboxOnConnect(accountKey)
                    val _ = scope.launch(Dispatchers.IO) {
                        ViewerHostBridge.registerScheduledGroupNoticeHost(this@wireConnectionStateTransitionCollectors)
                        ViewerHostBridge.processDueScheduledGroupNotices(app)
                    }
                    chatHydrationJob?.cancel()
                    session.setServerDmSyncEnabled(serverDmHistorySyncEnabled.value)
                    if (selfId != null) {
                        loadRoleplayPersonasForAvatar(selfId)
                    }
                    if (chatLogsEnabled.value && selfId != null) {
                        launchLocalChatHistoryHydration(
                            persistenceScope = connectedScope,
                            selfId = selfId,
                            includeGroupChat = !groupChatHydratedForSession.get(),
                        )
                    }
                }
                if (st == ConnectionState.DISCONNECTED) {
                    val closingPersistenceScope = if (session.state.value == ConnectionState.DISCONNECTED) {
                        captureAndInvalidateSessionPersistenceScope()
                    } else {
                        null
                    }
                    resetGriefProtectionIfDisconnected()
                    clearConnectedOutboxUiState()
                    safeArrivalOverrideController.reset()
                    progressiveDrawDistanceController.reset()
                    crowdDietController.clear()
                    preTeleportReadinessCoordinator.cancel()
                    shortcutOutfitEquipCoordinator.cancelPending()
                    eventReadyKitCoordinator.cancelActive()
                    chatHydrationJob?.cancel()
                    chatHydrationJob = null
                    groupChatHydratedForSession.set(false)
                    session.clearHistoricalChat()
                    errorRecoveryManager.clearActiveError()
                    // This collector can lag a fast disconnect/reconnect: if a
                    // new session is already connecting/connected, this
                    // DISCONNECTED emission is superseded and must not drain
                    // the queue the new session is about to flush, nor start
                    // a competing auto-reconnect.
                    val kickedDisconnect = isKickDisconnect(
                        hostLastDisconnectWasKick = lastDisconnectWasKick,
                        sessionLastDisconnectWasKick = session.lastDisconnectWasKick,
                    )
                    val supersededByReconnect = session.state.value != ConnectionState.DISCONNECTED
                    val reconnectAlreadyScheduled =
                        !supersededByReconnect &&
                            isAutoReconnectActive() &&
                            userWantsConnected &&
                            autoReconnect.value &&
                            !userInitiatedLogout &&
                            !kickedDisconnect
                    val canStartAutoReconnect =
                        !supersededByReconnect &&
                            wasConnected &&
                            userWantsConnected &&
                            autoReconnect.value &&
                            !userInitiatedLogout &&
                            !kickedDisconnect &&
                            canAutoReconnect()
                    val willAutoReconnect =
                        supersededByReconnect || reconnectAlreadyScheduled || canStartAutoReconnect
                    syncPowerWifiLock(
                        state = st,
                        autoReconnectActive = willAutoReconnect,
                    )
                    val drainedQueuedIds = if (!willAutoReconnect) {
                        if (seenNonDisconnectedState && !userInitiatedLogout) {
                            closingPersistenceScope?.accountKey?.let { closedAccountKey ->
                                val logoffEpochSec = (System.currentTimeMillis() / 1000L).coerceAtLeast(1L)
                                prefs.setLastLogoffEpochSec(closedAccountKey, logoffEpochSec)
                            }
                        }
                        // A reconnect can begin after the earlier supersession check.
                        // Check again under the queue lock, so newly queued chat is not
                        // removed by a delayed terminal-disconnect handler.
                        val drained = if (userInitiatedLogout || seenNonDisconnectedState) {
                            val terminalEntries = outboundChatQueue.drainAllIf {
                                session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()
                            }
                            if (userInitiatedLogout) emptyList() else terminalEntries.map { it.clientId }
                        } else {
                            emptyList()
                        }
                        if (seenNonDisconnectedState || ViewerService.isRunning) {
                            stopSessionForegroundService()
                        }
                        drained
                    } else {
                        if (SessionLifecycleTracker.shouldStopService(st, willAutoReconnect, explicitDisconnect = userInitiatedLogout)) {
                            stopSessionForegroundService()
                        }
                        emptyList()
                    }
                    val wasUserInitiatedLogout = userInitiatedLogout
                    userInitiatedLogout = false
                    lastDisconnectWasKick = false
                    // Recheck supersession here, not only at handler entry: this
                    // collector can lag a fast disconnect/reconnect, and clearing
                    // transient/account state after the new session is already
                    // connecting/connected would wipe state the CONNECTED handler
                    // just loaded (e.g. aoProfile -> default disabled AO) with no
                    // later reload to restore it. If the reconnect fails, the next
                    // DISCONNECTED emission runs this cleanup then.
                    if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                        hoverSyncDebouncer.cancel()
                        localHoverHeight.value = 0f
                        appearanceDraft.reset(selfId = null, appearance = null)
                        appearanceBomPreview.clearAll()
                        pendingTeleportPrompt.value = null
                        pendingCrossGridReminderTeleport.value = null
                        pendingMapDestination.value = null
                        pendingChatCommandPrompt.value = null
                        pendingRoutineTrigger.value = null
                        groupInspectorJob?.cancel()
                        groupInspectorState.value = null
                        parcelInspectorJob?.cancel()
                        parcelInspectorState.value = null
                        aboutLandTargetParcel.value = null
                        pendingAgentActionPrompt.value = null
                        pendingObjectImInfo.value = null
                        experienceInspectorJob?.cancel()
                        experienceInspectorState.value = null
                        classifiedInspectorJob?.cancel()
                        classifiedInspectorState.value = null
                        eventInspectorJob?.cancel()
                        eventInspectorState.value = null
                        pendingUnsupportedUriNotice.value = null
                        paymentTarget.value = null
                        inventoryShareTarget.value = null
                        pendingChatDropPayload.value = null
                        inventoryShareFeedback.value = null
                        abuseReportTarget.value = null
                        groupTarget.value = null
                        conferenceTarget.value = null
                        groupNoticeTarget.value = null
                        peopleHubTab.value = null
                        notificationDrawerOpen.value = false
                        placesDrawerOpen.value = false
                        pendingMapRegionQuery.value = null
                        mcpPolicy.resetSessionState(
                            reason = if (willAutoReconnect) "disconnect_reconnecting" else "disconnect",
                            clearAuditLog = !willAutoReconnect,
                        )
                        mcpApprovalNotifications.cancelForSessionReset()
                        roleplayController.resetSessionState()
                        voiceActionCoordinator.reset()
                        parcelVideo.dismissPopOut()
                    }
                    if (!willAutoReconnect) {
                        if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                            session.clearVoiceContinuity()
                            parcelAudio.clearReconnectMediaContinuity()
                        }
                        if (wasUserInitiatedLogout) {
                            if (seenNonDisconnectedState) {
                                if (session.state.value == ConnectionState.DISCONNECTED) {
                                    clearSessionTransientStateBridge(userInitiated = false, clearOutboundChat = false)
                                }
                            } else if (session.state.value == ConnectionState.DISCONNECTED) {
                                clearSessionNotifications()
                            }
                        } else {
                            backgroundNotifications.failTrackedDirectRepliesAfter(drainedQueuedIds) {
                                // The terminal queue drain already ran; don't clear chat
                                // again during slower notification/account cleanup.
                                if (session.state.value == ConnectionState.DISCONNECTED) {
                                    if (seenNonDisconnectedState) {
                                        clearSessionTransientStateBridge(userInitiated = false, clearOutboundChat = false)
                                    } else {
                                        clearSessionNotifications()
                                    }
                                }
                            }
                        }
                    }
                    uiSoundPolicy.resetCooldowns()
                    if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                        silencedIncomingCallId.value = null
                        incomingCallRingtone.stop()
                        VoiceCallNotifications.dismissIncomingCall(app)
                    }
                    if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                        subViews.reset()
                        boxUnpackCoordinator.reset()
                        tryOnSandboxController.clear()
                        crowdDietController.clear()
                        _activeAssetUpload.value = null
                        miniMapState.update {
                            it.copy(
                                activeWaypoint = null,
                                panOffsetX = 0f,
                                panOffsetY = 0f,
                                trackedAvatarId = null,
                            )
                        }
                        if (miniMapTrackingBeaconOwned) {
                            miniMapTrackingBeaconOwned = false
                            activeBeacon.value = null
                        }
                        clearAccountScopedState()
                        sharedRenderPool.clear()
                    }
                    if (canStartAutoReconnect) {
                        scheduleAutoReconnect()
                        syncForegroundService(
                            statusOverride = "Reconnecting…",
                            autoReconnectActive = willAutoReconnect,
                        )
                    } else if (!willAutoReconnect && seenNonDisconnectedState) {
                        syncActiveGridSelection()
                    }
                    wasConnected = false
                    _observedConnected.value = false
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                bugReporter.recordBreadcrumb(
                    "session",
                    "Connection state handler failed for ${st.name}: ${t.javaClass.simpleName}",
                )
            }
            _sessionStateCollectorProcessedCount.value += 1L
        }
    }
}

private fun ViewerHost.wireHoverAutopilotAndAoSchedulers(initialAccountScope: String) {
    // Synchronize UI hover sliders and persisted preference to authoritative server
    // AvatarAppearance.hoverHeight.z whenever no local hover override is pending.
    scope.launch {
        session.authoritativeSelfHoverHeight.collect { update ->
            val (_, serverHoverZ) = update ?: return@collect
            if (!session.hasPendingHoverHeightOverride) {
                val clamped = serverHoverZ.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT)
                val snapped = if (kotlin.math.abs(clamped) < 0.004f) 0f else clamped
                session.selfId?.let { prefs.setAvatarHoverHeight(it, snapped) }
                localHoverHeight.value = snapped
            }
        }
    }
    // Clear any floating Mini-Map waypoint beacon whenever session autopilot returns to Idle
    // (arrival, manual movement, sit, teleport, disconnect, or /stop).
    scope.launch {
        session.autoPilot.collect { ap ->
            if (ap is AutoPilotState.Idle && miniMapState.value.activeWaypoint != null) {
                miniMapState.update { it.copy(activeWaypoint = null) }
            }
        }
    }
    // Restore persisted Away/Busy, auto-away, and granular auto-response settings into ViewerSession.
    session.updatePresenceConfig(
        PresenceConfig(
            status = PresenceStatus.ONLINE,
            awayMessage = prefs.awayMessageForAccount(initialAccountScope),
            busyMessage = prefs.busyMessageForAccount(initialAccountScope),
            busyAutoDeclineTp = prefs.busyAutoDeclineTpForAccount(initialAccountScope),
            autoAcceptFriendTp = prefs.autoAcceptFriendTpForAccount(initialAccountScope),
            busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDeclineForAccount(initialAccountScope),
            busyAutoDeclineInventory = prefs.busyAutoDeclineInventoryForAccount(initialAccountScope),
            autoAwayTimeoutSeconds = prefs.autoAwayTimeoutSecondsForAccount(initialAccountScope),
            autoAwayOnBackground = prefs.autoAwayOnBackgroundForAccount(initialAccountScope),
            autoResponseEnabled = prefs.autoResponseEnabledForAccount(initialAccountScope),
            autoResponseMessage = prefs.autoResponseMessageForAccount(initialAccountScope),
            autoResponseNonFriendsEnabled = prefs.autoResponseNonFriendsEnabledForAccount(initialAccountScope),
            autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessageForAccount(initialAccountScope),
            autoResponseMutedEnabled = prefs.autoResponseMutedEnabledForAccount(initialAccountScope),
            autoResponseMutedMessage = prefs.autoResponseMutedMessageForAccount(initialAccountScope),
            vipFriendsSkipAutoReply = prefs.vipFriendsSkipAutoReplyForAccount(initialAccountScope),
        ),
    )
    session.setVipFriendIds(vipFriendIds.value)
    session.animFetcher = animations
    // Delegate local chat typing animation to client AO TYPING slot when enabled and active.
    syncTypingSettingsToSession()
    session.typingAnimationOverrideProvider = {
        val profile = aoProfile.value
        if (profile.enabled && !aoRuntime.value.yieldedToHudAo) {
            val typingAnims = profile.activeSet().animationsFor(AoSlot.TYPING)
            typingAnims.getOrNull(selectedAoIndexForSlot(AoSlot.TYPING))?.assetId
                ?: typingAnims.firstOrNull()?.assetId
        } else {
            null
        }
    }
    // Drive built-in client-side Animation Overrider whenever locomotion, region, simulator
    // animation epoch, HUD/world animation sources, local attachments, or AO profile changes.
    // On disconnects, local teleports, or simulator handoffs, invalidate stale simulator
    // playback tracking without sending a stop packet to the old or disconnected simulator.
    scope.launch {
        var lastRegionHandle: Long? = null
        var lastAnimationEpoch: Long? = null
        var wasConnected = false
        val connectionAndSimulatorFlow = combine(
            session.state,
            session.region,
            session.simulatorAnimationEpoch,
        ) { st, region, animationEpoch -> Triple(st, region?.handle, animationEpoch) }
        val simulatorAnimationInputsFlow = combine(
            session.selfAnimationSources,
            session.selfActiveAnimations,
        ) { _, activeAnims -> activeAnims }
        val aoInputsFlow = combine(
            session.locomotion,
            _aoMouselookActive,
            aoProfile,
            simulatorAnimationInputsFlow,
            session.scene.selfAttachmentRevision,
        ) { _, _, _, _, selfAttachmentRevision -> selfAttachmentRevision }
        combine(connectionAndSimulatorFlow, aoInputsFlow) { simState, _ -> simState }
            .collect { (st, regionHandle, animationEpoch) ->
                if (st == ConnectionState.CONNECTED) {
                    val regionChanged =
                        regionHandle != null && regionHandle != 0L && lastRegionHandle != null && regionHandle != lastRegionHandle
                    val epochAdvanced = lastAnimationEpoch != null && animationEpoch != lastAnimationEpoch
                    if (regionChanged || epochAdvanced) {
                        synchronized(aoLock) {
                            aoController.invalidateSimulatorState()
                        }
                    }
                    if (regionChanged) {
                        clearSessionLocalPreviewBindings()
                        handlePoseStandRegionChanged()
                    }
                    if (regionHandle != null && regionHandle != 0L) {
                        lastRegionHandle = regionHandle
                    }
                    lastAnimationEpoch = animationEpoch
                    wasConnected = true
                    evaluateAoNowInternal(allowManualStopRestart = false)
                } else {
                    if (wasConnected) {
                        handlePoseStandDisconnected()
                    }
                    wasConnected = false
                    lastRegionHandle = null
                    lastAnimationEpoch = null
                    synchronized(aoLock) {
                        aoController.invalidateSimulatorState()
                        if (aoRuntime.value.playingAssetId != null || aoRuntime.value.playingName != null ||
                            aoRuntime.value.nextReconciliationAtMs != null
                        ) {
                            aoRuntime.value = aoRuntime.value.copy(
                                playingAssetId = null,
                                playingName = null,
                                nextReconciliationAtMs = null,
                            )
                        }
                    }
                }
            }
    }
    // Recheck pending AO starts and backoff deadlines even when the active animation
    // set does not change again (including single-clip, non-cycling slots).
    scope.launch {
        aoRuntime.map { it.nextReconciliationAtMs }.distinctUntilChanged().collectLatest { deadline ->
            if (deadline == null) return@collectLatest
            while (deadline > System.currentTimeMillis()) {
                delay((deadline - System.currentTimeMillis()).coerceAtLeast(1L))
            }
            if (aoRuntime.value.nextReconciliationAtMs == deadline && session.state.value == ConnectionState.CONNECTED) {
                evaluateAoNowInternal(allowManualStopRestart = false)
            }
        }
    }
    // Event-driven per-slot cycling scheduler: wakes only when connected, foregrounded, enabled,
    // not yielded/suppressed, and the active slot has cycling enabled with at least two animations.
    scope.launch {
        runAoSlotCycleScheduler(
            connectionState = session.state,
            powerProfile = session.powerProfile,
            aoProfile = aoProfile,
            locomotion = session.locomotion,
            aoRuntime = aoRuntime,
            mouselookActive = _aoMouselookActive,
            remainingDelayMs = { slot, _ ->
                synchronized(aoLock) {
                    aoController.remainingSlotCycleMs(aoProfile.value.activeSet(), slot, System.currentTimeMillis())
                }
            },
        ) {
            if (session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled && !aoRuntime.value.yieldedToHudAo) {
                evaluateAoNow()
            }
        }
    }
}

/**
 * Reactive subscription demand derived from active [AutomationRule]s and the MCP emergency kill switch.
 *
 * Keeps automation collectors suspended when [active] is `false`, and only subscribes to the
 * minute-boundary clock or social/radar flows when enabled rules actually inspect them.
 */
data class AutomationDemand(
    val active: Boolean,
    val needsClock: Boolean,
    val needsSocial: Boolean,
) {
    companion object {
        val INACTIVE = AutomationDemand(active = false, needsClock = false, needsSocial = false)
    }
}

fun deriveAutomationDemand(
    rules: List<AutomationRule>,
    killSwitchEngaged: Boolean,
): AutomationDemand {
    if (killSwitchEngaged) return AutomationDemand.INACTIVE
    var anyEnabled = false
    var needsClock = false
    var needsSocial = false
    for (rule in rules) {
        if (!rule.enabled) continue
        anyEnabled = true
        if (rule.triggerType == AutomationTriggerType.SCHEDULE_WINDOW_START ||
            rule.conditions.any { it.type == AutomationConditionType.LOCAL_SCHEDULE }
        ) {
            needsClock = true
        }
        if (rule.triggerType.requiresSocialContext() ||
            rule.conditions.any { it.type.requiresSocialContext() }
        ) {
            needsSocial = true
        }
        if (needsClock && needsSocial) break
    }
    if (!anyEnabled) return AutomationDemand.INACTIVE
    return AutomationDemand(
        active = true,
        needsClock = needsClock,
        needsSocial = needsSocial,
    )
}

private fun AutomationTriggerType.requiresSocialContext(): Boolean = when (this) {
    AutomationTriggerType.CROWD_COUNT_HIGH,
    AutomationTriggerType.CROWD_COUNT_LOW,
    AutomationTriggerType.FRIEND_NEARBY,
    AutomationTriggerType.FRIEND_ONLINE,
    -> true

    else -> false
}

private fun AutomationConditionType.requiresSocialContext(): Boolean = when (this) {
    AutomationConditionType.CROWD_AT_LEAST,
    AutomationConditionType.CROWD_AT_MOST,
    AutomationConditionType.FRIEND_NEARBY,
    AutomationConditionType.FRIEND_ONLINE,
    -> true

    else -> false
}

data class AutomationSessionInputs(
    val region: RegionInfo? = null,
    val parcel: ParcelInfo? = null,
    val powerState: DevicePowerState = DevicePowerState(),
    val appInForeground: Boolean = true,
    val gridScope: String? = null,
)

data class AutomationDeviceInputs(
    val bluetoothAudioConnected: Boolean = false,
    val bluetoothAudioDeviceLabel: String? = null,
    val networkTransport: NetworkTransport = NetworkTransport.NONE,
)

data class AutomationSocialInputs(
    val nearbyAvatars: List<NearbyAvatar> = emptyList(),
    val friends: List<Friend> = emptyList(),
    val contactSetState: ContactSetState = ContactSetState.EMPTY,
) {
    companion object {
        val EMPTY = AutomationSocialInputs()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
fun buildAutomationContextFlow(
    rulesFlow: Flow<List<AutomationRule>>,
    killSwitchFlow: Flow<Boolean>,
    sessionInputsFlow: Flow<AutomationSessionInputs>,
    deviceInputsFlow: Flow<AutomationDeviceInputs>,
    carModeActiveFlow: Flow<Boolean>,
    nearbyFlow: Flow<List<NearbyAvatar>>,
    friendsFlow: Flow<List<Friend>>,
    contactSetStateFlow: Flow<ContactSetState>,
    localClockFlow: Flow<Pair<Int?, Int?>>,
    onBaselineReset: () -> Unit,
    snapshotBuilder: (
        AutomationSessionInputs,
        AutomationDeviceInputs,
        Boolean,
        AutomationSocialInputs,
        Pair<Int?, Int?>,
    ) -> AutomationContextSnapshot = { sessionInputs, deviceInputs, carModeActive, socialInputs, clockPair ->
        buildAutomationContextSnapshot(
            regionName = sessionInputs.region?.name,
            regionHandle = sessionInputs.region?.handle,
            regionAccess = sessionInputs.region?.access,
            parcelLocalId = sessionInputs.parcel?.localId,
            parcelName = sessionInputs.parcel?.name,
            powerState = sessionInputs.powerState,
            appInForeground = sessionInputs.appInForeground,
            gridScope = sessionInputs.gridScope,
            bluetoothAudioConnected = deviceInputs.bluetoothAudioConnected,
            bluetoothAudioDeviceLabel = deviceInputs.bluetoothAudioDeviceLabel,
            networkTransport = deviceInputs.networkTransport,
            carModeActive = carModeActive,
            nearbyAvatars = socialInputs.nearbyAvatars,
            friends = socialInputs.friends,
            contactSetState = socialInputs.contactSetState,
            localMinuteOfDay = clockPair.first,
            localDayOfWeek = clockPair.second,
        )
    },
): Flow<AutomationContextSnapshot> {
    var previousDemand: AutomationDemand? = null
    return combine(rulesFlow, killSwitchFlow) { rules, killSwitch ->
        deriveAutomationDemand(rules = rules, killSwitchEngaged = killSwitch)
    }.distinctUntilChanged().flatMapLatest { demand ->
        val prev = previousDemand
        previousDemand = demand
        if (!demand.active) {
            if (prev?.active == true) {
                onBaselineReset()
            }
            return@flatMapLatest emptyFlow()
        }
        val shouldResetBaseline = prev == null ||
            !prev.active ||
            (!prev.needsSocial && demand.needsSocial) ||
            (!prev.needsClock && demand.needsClock)
        if (shouldResetBaseline) {
            onBaselineReset()
        }
        val socialFlow = if (demand.needsSocial) {
            combine(nearbyFlow, friendsFlow, contactSetStateFlow) { nearby, friends, contactSets ->
                AutomationSocialInputs(
                    nearbyAvatars = nearby,
                    friends = friends,
                    contactSetState = contactSets,
                )
            }
        } else {
            flowOf(AutomationSocialInputs.EMPTY)
        }
        val clockFlow = if (demand.needsClock) {
            localClockFlow
        } else {
            flowOf(null to null)
        }
        combine(
            sessionInputsFlow,
            deviceInputsFlow,
            carModeActiveFlow,
            socialFlow,
            clockFlow,
        ) { sessionInputs, deviceInputs, carModeActive, socialInputs, clockPair ->
            snapshotBuilder(sessionInputs, deviceInputs, carModeActive, socialInputs, clockPair)
        }
    }
}

internal fun stackableWornLayerOrders(
    wornWearables: Map<WearableType, List<WornWearable>>,
): Map<WearableType, List<UUID>> = buildMap {
    for ((slot, layers) in wornWearables) {
        if (!slot.allowsMultipleLayers || layers.isEmpty()) continue
        put(slot, layers.map { it.itemId })
    }
}

internal fun diffStackableLayerOrders(
    previous: Map<WearableType, List<UUID>>,
    current: Map<WearableType, List<UUID>>,
): Map<WearableType, List<UUID?>> = buildMap {
    val allSlots = LinkedHashSet<WearableType>(previous.size + current.size)
    val _ = allSlots.addAll(previous.keys)
    val _ = allSlots.addAll(current.keys)
    for (slot in allSlots) {
        if (!slot.allowsMultipleLayers) continue
        val prevOrder = previous[slot].orEmpty()
        val nextOrder = current[slot].orEmpty()
        if (prevOrder != nextOrder) {
            put(slot, nextOrder)
        }
    }
}

internal fun ViewerHost.resetGriefProtectionIfDisconnected() {
    if (session.state.value == ConnectionState.DISCONNECTED) {
        griefGuard.onSessionOrRegionReset()
        griefPanicShieldController.reset()
    }
}
