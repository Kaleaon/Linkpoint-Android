package app.linkpoint.viewer

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.data.DebugSettingEntry
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingRollback
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.ResidentStoreBackupRegistry
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.ResidentVaultInspectResult
import app.linkpoint.viewer.data.ResidentVaultRestoreResult
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.SettingsImportResult
import app.linkpoint.viewer.data.SettingsRollbackSnapshot
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.antiSpamEnabled
import app.linkpoint.viewer.data.antiSpamEventThreshold
import app.linkpoint.viewer.data.antiSpamIncludeOwnObjects
import app.linkpoint.viewer.data.antiSpamNewlineCap
import app.linkpoint.viewer.data.antiSpamWindowSeconds
import app.linkpoint.viewer.data.autoSendDictatedChat
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.biometricPaymentConfirmEnabled
import app.linkpoint.viewer.data.biometricPaymentThresholdLinden
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.data.chatAiDigestEnabled
import app.linkpoint.viewer.data.chatAiDigestUnreadThreshold
import app.linkpoint.viewer.data.chatAiOptOutThreadIds
import app.linkpoint.viewer.data.chatAiSmartReplyAutoSend
import app.linkpoint.viewer.data.chatAiSmartReplyEnabled
import app.linkpoint.viewer.data.chatAiWifiOnly
import app.linkpoint.viewer.data.chatAllowMuPose
import app.linkpoint.viewer.data.chatAutoCloseOoc
import app.linkpoint.viewer.data.chatAutoSplitLongMessages
import app.linkpoint.viewer.data.chatBarCommandLineEnabled
import app.linkpoint.viewer.data.chatFontSize
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.chatTranslationAutoThreadIds
import app.linkpoint.viewer.data.chatTranslationLocalAuto
import app.linkpoint.viewer.data.chatTranslationTargetLanguage
import app.linkpoint.viewer.data.chatTranslationWifiOnly
import app.linkpoint.viewer.data.clockDisplayMode
import app.linkpoint.viewer.data.compactGroupsSlot
import app.linkpoint.viewer.data.developerModeEnabled
import app.linkpoint.viewer.data.disableCameraConstraints
import app.linkpoint.viewer.data.displayNameFormat
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.flycamAutoLeveling
import app.linkpoint.viewer.data.flycamFeathering
import app.linkpoint.viewer.data.flycamSpeedMetersPerSec
import app.linkpoint.viewer.data.friendPresenceHistoryEnabled
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.gamepadRumbleEnabled
import app.linkpoint.viewer.data.handheldGyroEnabled
import app.linkpoint.viewer.data.hapticFeedbackEnabled
import app.linkpoint.viewer.data.hudToolbarLayoutSettings
import app.linkpoint.viewer.data.ignoredSimulatorAlerts
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.inputConfigRaw
import app.linkpoint.viewer.data.inspectDebugSetting
import app.linkpoint.viewer.data.inspectDebugSettings
import app.linkpoint.viewer.data.isChatTranslationFollowingAppLanguage
import app.linkpoint.viewer.data.keypadModeOverride
import app.linkpoint.viewer.data.lindenSalesMinThreshold
import app.linkpoint.viewer.data.loadAvatarOverrideRecords
import app.linkpoint.viewer.data.loadBuildGridSettings
import app.linkpoint.viewer.data.loadCameraBookmarks
import app.linkpoint.viewer.data.loadCameraRails
import app.linkpoint.viewer.data.loadChatAiOptOutThreadIds
import app.linkpoint.viewer.data.loadChatRecentEmojis
import app.linkpoint.viewer.data.loadChatTranslationAutoThreadIds
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadRlvaTrustPolicy
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.loadSavedGraphicsPresets
import app.linkpoint.viewer.data.loadVoiceProcessingSettings
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.migrateUnifiedLindenSalesThresholdIfNeeded
import app.linkpoint.viewer.data.musicBeatHapticsEnabled
import app.linkpoint.viewer.data.musicBeatHapticsIntensity
import app.linkpoint.viewer.data.navigationLayoutSettings
import app.linkpoint.viewer.data.notificationToneContentUris
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.data.notifyGroupChat
import app.linkpoint.viewer.data.notifyIncomingVoiceCalls
import app.linkpoint.viewer.data.notifyInventoryOffers
import app.linkpoint.viewer.data.notifyLindenSales
import app.linkpoint.viewer.data.notifyLocalChat
import app.linkpoint.viewer.data.notifyMcpApprovals
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.notifyRadarAlerts
import app.linkpoint.viewer.data.notifyScheduledGroupNotices
import app.linkpoint.viewer.data.notifyVipFriendIm
import app.linkpoint.viewer.data.notifyWorldAlerts
import app.linkpoint.viewer.data.performanceMonitorEnabled
import app.linkpoint.viewer.data.playTypingAnimation
import app.linkpoint.viewer.data.progressiveDrawDistanceEnabled
import app.linkpoint.viewer.data.quickPrefsLayoutSettings
import app.linkpoint.viewer.data.quickTouchEnabled
import app.linkpoint.viewer.data.radarAlertChatRange
import app.linkpoint.viewer.data.radarAlertDrawDistance
import app.linkpoint.viewer.data.radarAlertLocalChat
import app.linkpoint.viewer.data.radarAlertRegion
import app.linkpoint.viewer.data.radarAlertToast
import app.linkpoint.viewer.data.radarAlertYoungAvatarEnabled
import app.linkpoint.viewer.data.radarAlertYoungAvatarMaxDays
import app.linkpoint.viewer.data.radialPieMenuEnabled
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.renderFriendsOnly
import app.linkpoint.viewer.data.resetDebugSetting
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.resolveChatTranslationTargetLanguage
import app.linkpoint.viewer.data.restoreDebugSettingRollback
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.data.rezPlatformSizeMeters
import app.linkpoint.viewer.data.sendImTypingIndicators
import app.linkpoint.viewer.data.sendLocalTypingIndicators
import app.linkpoint.viewer.data.serverDmHistorySyncEnabled
import app.linkpoint.viewer.data.showChatTimestampSeconds
import app.linkpoint.viewer.data.showChatTimestamps
import app.linkpoint.viewer.data.showGroupChatInLocalChat
import app.linkpoint.viewer.data.showImsInLocalChat
import app.linkpoint.viewer.data.telemetryPausedOverride
import app.linkpoint.viewer.data.voiceHardwarePttBinding
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.data.wayfindingHapticsEnabled
import app.linkpoint.viewer.data.wayfindingHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsEnabled
import app.linkpoint.viewer.data.worldHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsQuietMode
import app.linkpoint.viewer.data.writeDebugSetting
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.OutputStream

/**
 * Cohesive feature controller for categorized settings backup, restore, scoped reset,
 * rollback, and live preference store resynchronization, delegated from [ViewerHost].
 */
class ViewerHostSettingsBackupController(
    private val host: ViewerHost,
) {
    private data class AccountChannelSnapshot(
        val scopes: Set<String> = emptySet(),
        val toneUris: Set<String> = emptySet(),
    )

    private fun snapshotSavedAccountChannels(): AccountChannelSnapshot {
        val accounts = host.prefs.loadSavedAccounts()
        val scopes = LinkedHashSet<String>(accounts.size)
        val toneUris = LinkedHashSet<String>()
        for (profile in accounts) {
            val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName).trim()
            if (scope.isNotEmpty()) {
                val _ = scopes.add(scope)
            }
            val uri = profile.notificationToneUri?.trim()
            if (!uri.isNullOrEmpty()) {
                val _ = toneUris.add(uri)
            }
        }
        return AccountChannelSnapshot(scopes = scopes, toneUris = toneUris)
    }

    fun reloadPreferencesFromStore(
        syncActiveGrid: Boolean = false,
        syncNotificationTones: Boolean = true,
        targetToneChannelKey: String? = null,
        previousPersistedTones: Map<String, String?>? = null,
        reconcileAccountNotificationChannels: Boolean = syncNotificationTones,
        previousAccountScopes: Set<String> = emptySet(),
        previousAccountToneUris: Set<String> = emptySet(),
    ) {
        val prefs = host.prefs

        // Resolve custom grids and active grid scope before loading any grid-scoped preferences
        // (including avatarOverrides, contacts, maturity, translation threads, RLVa, Lovense, and automation).
        host.customGrids.value = prefs.loadCustomGrids()
        val effectiveGridKey = if (syncActiveGrid) {
            host.syncActiveGridStateInMemory(clearUntilRelogGroupSnoozes = false).key
        } else {
            host.activeGrid.value.key
        }
        val activeGridScope = prefs.activeGridCacheKey

        // Appearance & UI
        val previousPalette = host.palette.value
        val previousLayout = host.layout.value
        val previousColorVisionMode = host.colorVisionModeKey.value
        val resolvedPalette = ViewerHostBridge.resolvePaletteKey(prefs.paletteKey)
        val resolvedLayoutKey = ViewerHostBridge.resolveLayoutPackKey(prefs.layoutKey)
        val colorVisionChanged = prefs.colorVisionModeKey != previousColorVisionMode
        host.palette.value = resolvedPalette
        host.customTheme.value = CustomThemeJsonCodec.parsePersistedOrNull(prefs.customThemeJson)
        host.layout.value = resolvedLayoutKey
        if (resolvedPalette != previousPalette || resolvedLayoutKey != previousLayout || colorVisionChanged) {
            val _ = WearPresencePublisher.publishPaletteUpdate(host.app)
            ViewerHostBridge.pushPresenceWidgetUpdate(host.app)
        }
        val reloadedLayout = host.layoutPackController.reloadFromStore(resolvedLayoutKey, resolvedPalette)
        host.inventoryPaneCoordinator.disposeAllSecondaryPanes()
        host.zenModeActive.value = reloadedLayout.zen
        host.crtEffectsEnabled.value = prefs.crtEffectsEnabled
        host.glassEffectsEnabled.value = prefs.glassEffectsEnabled
        host.largeTypeEnabled.value = prefs.largeTypeEnabled
        host.colorVisionModeKey.value = prefs.colorVisionModeKey
        host.dyslexiaReadingModeEnabled.value = prefs.dyslexiaReadingModeEnabled
        host.compactDensityEnabled.value = prefs.compactDensityEnabled
        host.navigationLayoutSettings.value = prefs.navigationLayoutSettings
        host.compactGroupsSlot.value = prefs.compactGroupsSlot
        host.desktopFloatersEnabled.value = prefs.desktopFloatersEnabled
        host.reduceMotionEnabled.value = prefs.reduceMotionEnabled
        host.telemetryPausedOverride.value = prefs.telemetryPausedOverride
        host.reloadVisualComfortFromPrefs()
        host.showFavoritesBar.value = prefs.showFavoritesBar
        host.showFavoritesBarOnChat.value = prefs.showFavoritesBarOnChat
        host.miniMapState.value = host.miniMapState.value.copy(
            visible = prefs.miniMapVisible,
            zoom = MiniMapZoom.nearestForSpan(prefs.miniMapSpanMeters),
            spanMeters = prefs.miniMapSpanMeters,
            rotateWithCamera = prefs.miniMapRotateWithCamera,
            autoCenter = prefs.miniMapAutoCenter,
            showChatRings = prefs.miniMapShowChatRings,
            showWhisperRing = prefs.miniMapShowWhisperRing,
            showChatRing = prefs.miniMapShowChatRing,
            showShoutRing = prefs.miniMapShowShoutRing,
            showObjects = prefs.miniMapShowObjects,
            showPropertyLines = prefs.miniMapShowPropertyLines,
            showParcelsForSale = prefs.miniMapShowParcelsForSale,
        )
        host.session.setDisplayNameFormat(prefs.displayNameFormat)
        val previousLanguageTag = host.appLanguageTag.value
        val previousShareLanguageWithObjects = host._shareLanguageWithObjects.value
        val restoredLanguageTag = AppLocaleController.readStoredTag(prefs)
        val restoredShareLanguageWithObjects = prefs.shareLanguageWithObjects
        host.appLanguageTag.value = restoredLanguageTag
        host._shareLanguageWithObjects.value = restoredShareLanguageWithObjects
        AppLocaleController.applyAppLocaleAndRefresh(
            context = host.app,
            languageTag = restoredLanguageTag,
            onRefresh = { ctx -> if (!ViewerHostBridge.enqueueLocaleRefresh(ctx)) LocaleRefreshCoordinator.refresh(ctx) },
        )
        if (
            restoredLanguageTag != previousLanguageTag ||
            restoredShareLanguageWithObjects != previousShareLanguageWithObjects
        ) {
            host.syncAgentLanguageToSession()
        }

        // Graphics & Phototools
        val nextBackend = RenderEngineBackend.byKey(prefs.renderEngineBackendKey)
        val nextFilamentApi = FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey)
        host.renderEngineBackend.value = nextBackend
        host.filamentGraphicsApi.value = nextFilamentApi
        val cachedVulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(host.app, allowEglProbe = false)
        val activeLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(
            prefs = prefs,
            currentAppVersion = RenderBackendProbe.currentAppVersionToken(host.app),
        )
        host.renderBackendStatus.value = RenderBackendProbe.detectDeviceGlEsVersion(host.app).let { (major, minor) ->
            RenderBackendProbe.evaluatePreFlight(
                requested = nextBackend,
                glesMajor = major,
                glesMinor = minor,
                filamentApiPreference = nextFilamentApi,
                vulkanCapability = cachedVulkanCapability,
                vulkanRuntimeFallbackActive = activeLatch != null,
                vulkanRuntimeFallbackLatch = activeLatch,
            )
        }
        if (cachedVulkanCapability.gpuRenderer.isBlank()) {
            host.refreshRenderBackendCapabilityAsync()
        }
        RenderingPrefBindings.rehydrateAll(host, prefs)
        host.chatFontSize.value = prefs.chatFontSize
        host.showChatTimestamps.value = prefs.showChatTimestamps
        host.showChatTimestampSeconds.value = prefs.showChatTimestampSeconds
        host.clockDisplayMode.value = prefs.clockDisplayMode
        host.showImsInLocalChat.value = prefs.showImsInLocalChat
        host.showGroupChatInLocalChat.value = prefs.showGroupChatInLocalChat
        val reloadedBuildGrid = prefs.loadBuildGridSettings()
        host.buildGridSettings.value = reloadedBuildGrid
        host.renderDebugFilter.value = host.renderDebugFilter.value.copy(
            renderFriendsOnly = prefs.renderFriendsOnly,
            showPropertyLines = prefs.showPropertyLines,
            showLandOwners = prefs.showLandOwners,
            banLineMode = prefs.banLineMode,
            showLightRadius = reloadedBuildGrid.showLightRadius,
            showHiddenSelection = reloadedBuildGrid.showHiddenSelection,
        )
        host.syncPrivacyShieldFromPrefs()
        host.vramBudgetMb.value = prefs.vramBudgetMb
        host.applyRenderMemoryBudget(prefs.vramBudgetMb)
        host.applyMaxTextureDimension(prefs.maxTextureDimension)
        val reloadedAvatarOverrides = prefs.loadAvatarOverrideRecords(activeGridScope)
        host.avatarOverrideRecords.value = reloadedAvatarOverrides
        host.avatarOverrides.value = reloadedAvatarOverrides.mapValues { it.value.override }
        if (!prefs.progressiveDrawDistanceEnabled) {
            host.progressiveDrawDistanceController.cancel()
        }
        host.displayPowerMonitor.updateAppBatterySaver(prefs.batterySaverEnabled)
        host.savedGraphicsPresets.value = prefs.loadSavedGraphicsPresets()
        host.cameraBookmarks.value = prefs.loadCameraBookmarks()
        host.cameraRails.value = prefs.loadCameraRails()
        host.auroraSettings.value = AuroraRenderSettings(
            godRaysEnabled = prefs.auroraGodRaysEnabled,
            godRaysIntensity = prefs.auroraGodRaysIntensity,
            skyAuroraEnabled = prefs.auroraSkyEnabled,
            skyAuroraIntensity = prefs.auroraSkyIntensity,
            skyAuroraForcePreview = host.auroraSettings.value.skyAuroraForcePreview,
            fogDensityMultiplier = prefs.auroraFogDensityMultiplier,
            bloomStrength = prefs.auroraBloomStrength,
            progressiveAvatarStreaming = prefs.auroraProgressiveAvatarStreaming,
            avatarLoadingSilhouetteMode = prefs.auroraAvatarLoadingSilhouetteMode,
        ).normalized()
        host.phototoolsSkyState.value = prefs.loadPhototoolsSkyState()
        host.cinematicLook.value = prefs.loadCinematicLook()
        host.savedLookPresets.value = prefs.loadSavedLookPresets()
        val reloadedUnifiedPresets = prefs.loadUnifiedVisualPresets()
        host.unifiedVisualPresets.value = reloadedUnifiedPresets
        if (reloadedUnifiedPresets.none { it.id == host.activeUnifiedPresetId.value }) {
            host.activeUnifiedPresetId.value = null
        }
        host.customPosePresets.value = AvatarPoser.parsePresets(prefs.savedPosePresetsJson)

        // Controls & Audio
        host.worldInput.updateConfig(InputConfig.parse(prefs.inputConfigRaw))
        host.movementControlStyle.value = prefs.movementControlStyle
        host.joystickHorizontalMode.value = prefs.joystickHorizontalMode
        host.thumbstickPlacement.value = prefs.thumbstickPlacement
        host.doubleTapLandAction.value = prefs.doubleTapLandAction
        host.alwaysFlyAfterTeleport.value = prefs.alwaysFlyAfterTeleport
        host.session.setAlwaysFlyAfterTeleport(prefs.alwaysFlyAfterTeleport)
        host.worldMapDoubleTapTeleport.value = prefs.worldMapDoubleTapTeleport
        val reloadedHudLayout = prefs.hudOverlayLayoutSettings
        host.hudOverlayLayoutSettings.value = reloadedHudLayout
        host.quickPrefsLayoutSettings.value = prefs.quickPrefsLayoutSettings
        host.hudToolbarLayoutSettings.value = prefs.hudToolbarLayoutSettings
        val _ = host.multiHudState.setGlobalLayout(
            globalScale = reloadedHudLayout.globalScale,
            paddingH = reloadedHudLayout.horizontalPadding,
            paddingTop = reloadedHudLayout.topPadding,
            paddingBottom = reloadedHudLayout.bottomPadding,
        )
        host.reloadHudClusterVisibilityFromPrefs()
        host.quickTouchEnabled.value = prefs.quickTouchEnabled
        host.radialPieMenuEnabled.value = prefs.radialPieMenuEnabled
        val prevHapticsEnabled = host.hapticFeedbackEnabled.value
        val prevEffectiveUiInteractionOn = host.audioSettings.value.effectiveUiInteractionOn
        host.hapticFeedbackEnabled.value = prefs.hapticFeedbackEnabled
        host.worldHapticsEnabled.value = prefs.worldHapticsEnabled
        host.gamepadRumbleEnabled.value = prefs.gamepadRumbleEnabled
        host.worldHapticsIntensity.value = prefs.worldHapticsIntensity
        host.worldHapticsQuietMode.value = prefs.worldHapticsQuietMode
        host.musicBeatHapticsEnabled.value = prefs.musicBeatHapticsEnabled
        host.musicBeatHapticsIntensity.value = prefs.musicBeatHapticsIntensity
        host.wayfindingHapticsEnabled.value = prefs.wayfindingHapticsEnabled
        host.wayfindingHapticsIntensity.value = prefs.wayfindingHapticsIntensity
        if (!prefs.hapticFeedbackEnabled || !prefs.worldHapticsEnabled || prefs.worldHapticsQuietMode || prefs.worldHapticsIntensity <= 0f) {
            host.worldHaptics.cancelAll()
        }
        host.autoSendDictatedChat.value = prefs.autoSendDictatedChat
        host.playTypingAnimation.value = prefs.playTypingAnimation
        host.sendLocalTypingIndicators.value = prefs.sendLocalTypingIndicators
        host.sendImTypingIndicators.value = prefs.sendImTypingIndicators
        host.syncTypingSettingsToSession()
        host.chatBarCommandLineEnabled.value = prefs.chatBarCommandLineEnabled
        host.rezPlatformSizeMeters.value = prefs.rezPlatformSizeMeters
        host.chatAllowMuPose.value = prefs.chatAllowMuPose
        host.chatAutoCloseOoc.value = prefs.chatAutoCloseOoc
        host.chatAutoSplitLongMessages.value = prefs.chatAutoSplitLongMessages
        host.syncChatOutboundOptionsToSession()
        host.recentEmojiShortcodes.value = prefs.loadChatRecentEmojis()
        val reloadedMouselookVis = prefs.mouselookSelfVisibility
        host.mouselookSelfVisibility.value = reloadedMouselookVis
        host.hideSelfInMouselook.value = reloadedMouselookVis != MouselookSelfVisibility.SHOW_ALL
        host.showHudsInMouselook.value = prefs.showHudsInMouselook
        host.renderDebugFilter.value = host.renderDebugFilter.value.copy(
            mouselookSelfVisibility = reloadedMouselookVis,
        )
        host._handheldGyroEnabled.value = prefs.handheldGyroEnabled
        host._disableCameraConstraints.value = prefs.disableCameraConstraints
        host._flycamSpeedMetersPerSec.value = prefs.flycamSpeedMetersPerSec
        host._flycamFeathering.value = prefs.flycamFeathering
        host._flycamAutoLeveling.value = prefs.flycamAutoLeveling
        val _ = prefs.migrateUnifiedLindenSalesThresholdIfNeeded()
        host.audioSettings.value = AudioSettings.load(prefs)
        host.uiSounds.onSettingsChanged(host.audioSettings.value)
        host.uiSounds.preloadConfiguredSounds(host.audioSettings.value)
        if (prevHapticsEnabled != host.hapticFeedbackEnabled.value ||
            prevEffectiveUiInteractionOn != host.audioSettings.value.effectiveUiInteractionOn
        ) {
            val _ = WearPresencePublisher.publishAudioPreferencesUpdate(host.app)
        }
        host.voiceHardwarePttBinding.value = prefs.voiceHardwarePttBinding
        host.session.updateVoiceProcessingSettings(prefs.loadVoiceProcessingSettings())

        // Grids & Navigation
        host.savedAccounts.value = prefs.loadSavedAccounts()
        host.autoReconnect.value = prefs.autoReconnect
        val restoredBandwidthKbps = prefs.maxBandwidthKbps
        host.maxBandwidthKbps.value = restoredBandwidthKbps
        host.session.setMaxBandwidthKbps(restoredBandwidthKbps)
        host.keepWifiOn.value = prefs.keepWifiOn
        host.preferredBrowserBehavior.value = prefs.preferredBrowserBehavior
        host.recentTeleportLocations.value = prefs.loadRecentTeleportLocations(effectiveGridKey)
        host.lastSyncedMaturityRating.value = prefs.loadLastSyncedMaturityRating(activeGridScope)

        // Social & AO
        host.contacts.value = prefs.loadContacts(activeGridScope)
        host.chatLogsEnabled.value = prefs.chatLogsEnabled
        host.serverDmHistorySyncEnabled.value = prefs.serverDmHistorySyncEnabled
        host.session.setServerDmSyncEnabled(prefs.serverDmHistorySyncEnabled)
        host.chatTranslationFollowsAppLanguage.value = prefs.isChatTranslationFollowingAppLanguage
        host.chatTranslationTargetLanguage.value = prefs.resolveChatTranslationTargetLanguage(host.app)
        host.chatTranslationLocalAuto.value = prefs.chatTranslationLocalAuto
        host.chatTranslationAutoThreadIds.value = prefs.loadChatTranslationAutoThreadIds(activeGridScope)
        host.reloadPersistedGroupChatSilence(activeGridScope, clearUntilRelog = false)
        host.chatTranslationWifiOnly.value = prefs.chatTranslationWifiOnly
        host.chatAiDigestEnabled.value = prefs.chatAiDigestEnabled
        host.chatAiSmartReplyEnabled.value = prefs.chatAiSmartReplyEnabled
        host.chatAiSmartReplyAutoSend.value = prefs.chatAiSmartReplyAutoSend
        host.chatAiDigestUnreadThreshold.value = prefs.chatAiDigestUnreadThreshold
        host.chatAiWifiOnly.value = prefs.chatAiWifiOnly
        host.chatAiOptOutThreadIds.value = prefs.loadChatAiOptOutThreadIds(activeGridScope)
        host.notifyPrivateIm.value = prefs.notifyPrivateIm
        host.notifyGroupChat.value = prefs.notifyGroupChat
        host.notifyLocalChat.value = prefs.notifyLocalChat
        host.notifyInventoryOffers.value = prefs.notifyInventoryOffers
        host.notifyLindenSales.value = prefs.notifyLindenSales
        host.lindenSalesMinThreshold.value = prefs.lindenSalesMinThreshold
        host.antiSpamEnabled.value = prefs.antiSpamEnabled
        host.antiSpamEventThreshold.value = prefs.antiSpamEventThreshold
        host.antiSpamWindowSeconds.value = prefs.antiSpamWindowSeconds
        host.antiSpamNewlineCap.value = prefs.antiSpamNewlineCap
        host.antiSpamIncludeOwnObjects.value = prefs.antiSpamIncludeOwnObjects
        host.syncAntiSpamConfigToGriefGuard()
        host.notifyWorldAlerts.value = prefs.notifyWorldAlerts
        host.notifyRadarAlerts.value = prefs.notifyRadarAlerts
        host.notifyMcpApprovals.value = prefs.notifyMcpApprovals
        host.notifyEventReminders.value = prefs.notifyEventReminders
        host.notifyScheduledGroupNotices.value = prefs.notifyScheduledGroupNotices
        host.radarAlertChatRange.value = prefs.radarAlertChatRange
        host.radarAlertDrawDistance.value = prefs.radarAlertDrawDistance
        host.radarAlertRegion.value = prefs.radarAlertRegion
        host.radarAlertYoungAvatarEnabled.value = prefs.radarAlertYoungAvatarEnabled
        host.radarAlertYoungAvatarMaxDays.value = prefs.radarAlertYoungAvatarMaxDays
        host.session.setYoungAvatarAlertConfig(
            enabled = prefs.radarAlertYoungAvatarEnabled,
            maxDays = prefs.radarAlertYoungAvatarMaxDays,
        )
        host.radarAlertLocalChat.value = prefs.radarAlertLocalChat
        host.radarAlertToast.value = prefs.radarAlertToast
        host.radarAlertSound.value = host.audioSettings.value.radarAlertSoundOn
        host.friendPresenceToast.value = prefs.friendPresenceToast
        host.friendPresenceLocalChat.value = prefs.friendPresenceLocalChat
        host.friendPresenceHistoryEnabled.value = prefs.friendPresenceHistoryEnabled
        if (!prefs.friendPresenceHistoryEnabled) {
            host.clearFriendPresenceHistory()
        }
        host.friendPresenceSound.value = host.audioSettings.value.friendPresenceSoundOn
        host.ignoredSimulatorAlerts.value = prefs.ignoredSimulatorAlerts
        host.notifyIncomingVoiceCalls.value = prefs.notifyIncomingVoiceCalls
        host.notifyMissedVoiceCalls.value = prefs.notifyMissedVoiceCalls
        host.notifyAppUpdates.value = prefs.notifyAppUpdates
        if (syncNotificationTones) {
            host.toneRequestCoordinator.syncFromPrefs(
                targetChannelKey = targetToneChannelKey,
                previousPersistedTones = previousPersistedTones,
            )
        }
        if (reconcileAccountNotificationChannels) {
            host.toneRequestCoordinator.reconcileAccountNotificationChannels(
                candidateRetiredAccountScopes = previousAccountScopes,
                previousAccountToneUris = previousAccountToneUris,
            )
        }
        val reloadedRlvaPolicy = prefs.loadRlvaTrustPolicy(activeGridScope)
        host.rlvaTrustPolicy.value = reloadedRlvaPolicy
        host.session.setRlvaTrustPolicy(reloadedRlvaPolicy)
        val reloadedLovenseConfig = prefs.loadLovenseConfig(activeGridScope)
        host.lovenseConfig.value = reloadedLovenseConfig
        host.session.configureLovense(reloadedLovenseConfig)
        host.reloadLslPreprocessorConfigFromPrefs()
        val reloadedLslBridgeConfig = prefs.loadLslBridgeConfig()
        host.lslBridgeConfig.value = reloadedLslBridgeConfig
        host.session.configureLslBridge(reloadedLslBridgeConfig)
        host.reloadAutomationPrefs(activeGridScope, cancelPendingTriggers = true)
        host.reloadAccountScopedPreferencesFromStore()
        host.notifyVipFriendIm.value = prefs.notifyVipFriendIm

        // Advanced & Storage (preserves disk caches and Keystore secrets)
        host.developerModeEnabled.value = prefs.developerModeEnabled
        host.keypadModeOverride.value = prefs.keypadModeOverride
        host.performanceMonitorEnabled.value = prefs.performanceMonitorEnabled
        host.biometricPaymentConfirmEnabled.value = prefs.biometricPaymentConfirmEnabled
        host.biometricPaymentThresholdLinden.value = prefs.biometricPaymentThresholdLinden
        host.biometricSavedAccountUnlockEnabled.value = prefs.biometricSavedAccountUnlockEnabled
        host.autoBackupSettingsEnabled.value = prefs.autoBackupSettingsEnabled
        host.autoBackupResidentStoresEnabled.value = prefs.autoBackupResidentStoresEnabled
        host.bugReporter.reloadPreferences()
        val scopePref = prefs.mcpAccessScope
        host.mcpAccessScope.value = scopePref
        host.mcpLanEnabled.value =
            scopePref == McpAccessScope.LAN || scopePref == McpAccessScope.REMOTE_PUBLIC
        host.mcpPublicEndpointUrl.value = prefs.mcpPublicEndpointUrl
        host.mcpRelayUrl.value = prefs.mcpRelayUrl
        host.mcpPort.value = prefs.mcpPort
        host.mcpPolicy.reloadPersistedPermissions(prefs.loadMcpToolPermissions())
        host.mcpAppFunctionsEnabled.value = prefs.mcpAppFunctionsEnabled
        host.syncAppFunctions(forcePushAll = true)

        val requestedExternal = prefs.cacheLocationExternal
        val effectiveExternal = requestedExternal && host.hasExternalCacheDir
        if (effectiveExternal != requestedExternal) {
            prefs.cacheLocationExternal = effectiveExternal
        }
        val targetLimitMb = prefs.cacheTotalLimitMb
        val targetAutoPurge = prefs.cacheAutoPurgeEnabled
        val targetMinFreeMb = prefs.cacheMinFreeDiskMb
        val bucketStates = CacheBucket.entries.associateWith { prefs.isCacheBucketEnabled(it) }
        host.cacheTotalLimitMb.value = targetLimitMb
        host.cacheAutoPurgeEnabled.value = targetAutoPurge
        host.cacheMinFreeDiskMb.value = targetMinFreeMb
        host.trackGridCacheJob(
            host.scope.launch(Dispatchers.IO) {
                host.withGridCacheLock {
                    if (syncActiveGrid) {
                        val switchedGrid = host.switchActiveGridCacheForResolvedGridLocked(
                            clearUntilRelogGroupSnoozes = false,
                        )
                        if (switchedGrid) {
                            host.reloadAccountScopedPreferencesFromStore()
                        }
                    }
                    try {
                        val _ = host.applyCacheLocationLocked(
                            requestedExternal = effectiveExternal,
                            updateOverview = false,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        prefs.cacheLocationExternal = host.caches.overview().externalLocation
                        host.bugReporter.recordBreadcrumb(
                            "settings",
                            "Cache location migration skipped during settings reload: ${t.message ?: t::class.simpleName}",
                        )
                    }
                    host.caches.setTotalLimitMb(targetLimitMb)
                    host.caches.setDiskSpacePolicy(
                        DiskSpacePolicy(
                            minFreeDiskBytes = targetMinFreeMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
                            autoPurgeEnabled = targetAutoPurge,
                        ),
                    )
                    for ((bucket, enabled) in bucketStates) {
                        host.caches.setBucketEnabled(bucket, enabled)
                    }
                    val newRoot = host.caches.rootDirectory()
                    val newStreamingEnabled = host.caches.isBucketEnabled(CacheBucket.STREAMING)
                    val newStreamingLimitBytes = host.caches.bucketLimitBytes(CacheBucket.STREAMING)
                    val needsStreamReset = host.streamingCache.willResetStreamingCache(
                        newRootDir = newRoot,
                        newStreamingLimitBytes = newStreamingLimitBytes,
                        newStreamingEnabled = newStreamingEnabled,
                    )
                    host.withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                        host.streamingCache.reconfigure(
                            newRootDir = newRoot,
                            newStreamingLimitBytes = newStreamingLimitBytes,
                            newDownloadsLimitBytes = host.caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                            newStreamingEnabled = newStreamingEnabled,
                            newDownloadsEnabled = host.caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                        )
                        host.caches.enforceGlobalBudget()
                        host.publishCacheOverview(host.caches.overview())
                    }
                }
            },
        )
    }

    fun exportSettingsBackupJson(
        categories: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
    ): String {
        val doc = host.prefs.exportSettingsBackup(
            appVersion = AppVersion.read(host.app).versionName,
            categories = categories,
        )
        return SettingsBackupCodec.encode(doc)
    }

    fun measureResidentStoreGroupBytes(): Map<ResidentStoreGroup, Long> = ResidentStoreBackupRegistry.measureGroupBytes(host.app.filesDir)

    fun exportResidentVaultToStream(
        categories: Set<SettingsCategory>,
        storeGroups: Set<ResidentStoreGroup>,
        passphrase: CharArray,
        outputStream: OutputStream,
    ) {
        val appVersion = AppVersion.read(host.app).versionName
        val settingsDoc = if (categories.isNotEmpty()) {
            host.prefs.exportSettingsBackup(
                appVersion = appVersion,
                categories = categories,
            )
        } else {
            null
        }
        ResidentVaultCodec.exportVaultToStream(
            filesDir = host.app.filesDir,
            settingsDocument = settingsDoc,
            storeGroups = storeGroups,
            passphrase = passphrase,
            outputStream = outputStream,
            stagingParentDir = host.app.cacheDir,
            appVersion = appVersion,
        )
    }

    fun inspectResidentVault(
        vaultFile: File,
        passphrase: CharArray,
    ): ResidentVaultInspectResult = ResidentVaultCodec.inspectVault(
        vaultFile = vaultFile,
        passphrase = passphrase,
        stagingParentDir = host.app.cacheDir,
    )

    fun restoreResidentVault(
        vaultFile: File,
        passphrase: CharArray,
        selectedCategories: Set<SettingsCategory>,
        selectedGroups: Set<ResidentStoreGroup>,
    ): ResidentVaultApplyOutcome {
        val vaultOutcome = ResidentVaultCodec.restoreVault(
            vaultFile = vaultFile,
            passphrase = passphrase,
            filesDir = host.app.filesDir,
            selectedGroups = selectedGroups,
            stagingParentDir = host.app.cacheDir,
        )
        return when (vaultOutcome) {
            is ResidentVaultRestoreResult.Failure -> {
                ResidentVaultApplyOutcome.Failure(vaultOutcome.error, vaultOutcome.detail)
            }

            is ResidentVaultRestoreResult.Success -> {
                val settingsImport = if (selectedCategories.isNotEmpty() && vaultOutcome.settingsDocument != null) {
                    importSettingsBackup(
                        document = requireNotNull(vaultOutcome.settingsDocument),
                        selectedCategories = selectedCategories,
                    )
                } else {
                    null
                }
                if (vaultOutcome.restoredGroups.isNotEmpty()) {
                    reloadResidentStoresFromDisk(vaultOutcome.restoredGroups)
                }
                host.bugReporter.recordBreadcrumb(
                    "settings",
                    "Restored encrypted vault (${settingsImport?.appliedEntryCount ?: 0} settings, ${vaultOutcome.restoredFileCount} resident store files)",
                )
                ResidentVaultApplyOutcome.Success(
                    settingsImport = settingsImport,
                    restoredGroups = vaultOutcome.restoredGroups,
                    restoredFileCount = vaultOutcome.restoredFileCount,
                    restoredBytes = vaultOutcome.restoredBytes,
                )
            }
        }
    }

    /**
     * Refreshes active `viewer-host` controllers from disk after a resident vault restore so
     * restored data takes effect immediately without requiring an app restart.
     */
    fun reloadResidentStoresFromDisk(restoredGroups: Set<ResidentStoreGroup>) {
        val accountKey = host.activeAccountKey()
        if (ResidentStoreGroup.CHAT_SOCIAL in restoredGroups) {
            host.groupTitleRegionCoordinator.bindAccount(accountKey)
        }
        if (ResidentStoreGroup.ECONOMY_MERCHANT in restoredGroups) {
            host.lindenLedger.bindAccount(accountKey)
            host.eventHostDeck.bindAccount(accountKey, host.activeGridCacheKey.value)
            host.merchantReplyTemplates.bindAccount(accountKey)
            host.landWatchdog.bindAccount(accountKey, gridScope = host.activeGridCacheKey.value)
        }
        if (ResidentStoreGroup.WARDROBE_INVENTORY in restoredGroups) {
            host.refreshOutfitLookbookState()
            host.shoppingWishlistController.bindAccount(accountKey)
            host.inventoryOrganizationController.bindAccount(accountKey)
        }
        if (ResidentStoreGroup.WORLD_SCRIPTING in restoredGroups) {
            host.performanceDeckController.bindAccount(accountKey)
            host.hopItineraryController.bindAccount(accountKey)
            host.regionTrackerController.bindAccount(accountKey)
            host.hypergridPassportController.bindAccount(accountKey)
            host.parcelAudio.bindAccountScope(accountKey)
        }
    }

    fun importSettingsBackup(
        document: SettingsBackupDocument,
        selectedCategories: Set<SettingsCategory>,
    ): SettingsImportResult {
        val mayAffectAccountChannels = SettingsCategory.GRIDS_NAVIGATION in selectedCategories ||
            SettingsCategory.SOCIAL_AO in selectedCategories
        val (result, previousPersistedTones, previousAccountSnapshot) = host.withToneRotationLock {
            val before = if (SettingsCategory.SOCIAL_AO in selectedCategories) {
                host.toneRequestCoordinator.snapshotPersistedTones()
            } else {
                null
            }
            val accountSnapshot = if (mayAffectAccountChannels) {
                snapshotSavedAccountChannels()
            } else {
                AccountChannelSnapshot()
            }
            val imported = host.prefs.importSettingsBackup(
                document = document,
                selectedCategories = selectedCategories,
                syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
            )
            host.safUriGrantReleaser.registerRollbackHold(
                token = imported.rollbackSnapshot,
                uris = imported.rollbackSnapshot.notificationToneContentUris(),
            )
            if (SettingsCategory.SOCIAL_AO in imported.appliedCategories) {
                host.advanceAllToneRequestSeqs()
            }
            Triple(imported, before, accountSnapshot)
        }
        val affectsAccountChannels = SettingsCategory.GRIDS_NAVIGATION in result.appliedCategories ||
            SettingsCategory.SOCIAL_AO in result.appliedCategories
        reloadPreferencesFromStore(
            syncActiveGrid = SettingsCategory.GRIDS_NAVIGATION in result.appliedCategories,
            syncNotificationTones = SettingsCategory.SOCIAL_AO in result.appliedCategories,
            previousPersistedTones = previousPersistedTones,
            reconcileAccountNotificationChannels = affectsAccountChannels,
            previousAccountScopes = previousAccountSnapshot.scopes,
            previousAccountToneUris = previousAccountSnapshot.toneUris,
        )
        host.bugReporter.recordBreadcrumb(
            "settings",
            "Restored ${result.appliedEntryCount} settings across ${result.appliedCategories.size} categories",
        )
        return result
    }

    fun resetSettingsCategories(categories: Set<SettingsCategory>): SettingsRollbackSnapshot {
        val affectsTones = SettingsCategory.SOCIAL_AO in categories
        val affectsAccountChannels = SettingsCategory.GRIDS_NAVIGATION in categories || affectsTones
        val (rollback, previousPersistedTones, previousAccountSnapshot) = host.withToneRotationLock {
            val before = if (affectsTones) {
                host.toneRequestCoordinator.snapshotPersistedTones()
            } else {
                null
            }
            val accountSnapshot = if (affectsAccountChannels) {
                snapshotSavedAccountChannels()
            } else {
                AccountChannelSnapshot()
            }
            val snapshot = host.prefs.resetSettingsCategories(
                categories = categories,
                syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
            )
            host.safUriGrantReleaser.registerRollbackHold(
                token = snapshot,
                uris = snapshot.notificationToneContentUris(),
            )
            if (affectsTones) {
                host.advanceAllToneRequestSeqs()
            }
            Triple(snapshot, before, accountSnapshot)
        }
        reloadPreferencesFromStore(
            syncActiveGrid = SettingsCategory.GRIDS_NAVIGATION in categories,
            syncNotificationTones = affectsTones,
            previousPersistedTones = previousPersistedTones,
            reconcileAccountNotificationChannels = affectsAccountChannels,
            previousAccountScopes = previousAccountSnapshot.scopes,
            previousAccountToneUris = previousAccountSnapshot.toneUris,
        )
        host.bugReporter.recordBreadcrumb(
            "settings",
            "Reset ${categories.size} settings categories (${rollback.totalAffectedEntries} stored entries)",
        )
        return rollback
    }

    fun restoreSettingsRollback(snapshot: SettingsRollbackSnapshot) {
        val affectsTones = SettingsCategory.SOCIAL_AO in snapshot.categories
        val affectsAccountChannels = SettingsCategory.GRIDS_NAVIGATION in snapshot.categories || affectsTones
        val (previousPersistedTones, previousAccountSnapshot) = host.withToneRotationLock {
            val before = if (affectsTones) {
                host.toneRequestCoordinator.snapshotPersistedTones()
            } else {
                null
            }
            val accountSnapshot = if (affectsAccountChannels) {
                snapshotSavedAccountChannels()
            } else {
                AccountChannelSnapshot()
            }
            host.prefs.restoreSettingsRollback(
                snapshot = snapshot,
                syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
            )
            if (affectsTones) {
                host.advanceAllToneRequestSeqs()
            }
            before to accountSnapshot
        }
        reloadPreferencesFromStore(
            syncActiveGrid = SettingsCategory.GRIDS_NAVIGATION in snapshot.categories,
            syncNotificationTones = affectsTones,
            previousPersistedTones = previousPersistedTones,
            reconcileAccountNotificationChannels = affectsAccountChannels,
            previousAccountScopes = previousAccountSnapshot.scopes,
            previousAccountToneUris = previousAccountSnapshot.toneUris,
        )
        host.safUriGrantReleaser.releaseRollbackHold(snapshot)
        host.bugReporter.recordBreadcrumb(
            "settings",
            "Undid settings change across ${snapshot.categories.size} categories",
        )
    }

    fun finalizeSettingsRollback(snapshot: SettingsRollbackSnapshot) {
        host.safUriGrantReleaser.releaseRollbackHold(snapshot)
    }

    fun inspectDebugSettings(): List<DebugSettingEntry> = host.prefs.inspectDebugSettings()

    fun inspectDebugSetting(key: String): DebugSettingEntry? = host.prefs.inspectDebugSetting(key)

    fun writeDebugSetting(
        key: String,
        value: TypedPrefValue,
    ): DebugSettingWriteResult {
        val toneChannelKey = host.toneRequestCoordinator.channelKeyForDebugPrefKey(key)
        val affectsAccountChannels = key == SAVED_ACCOUNT_PROFILES_KEY
        val (result, previousPersistedTones, previousAccountSnapshot) = host.withToneRotationLock {
            val before = toneChannelKey?.let { host.toneRequestCoordinator.snapshotPersistedTones(it) }
            val accountSnapshot = if (affectsAccountChannels) {
                snapshotSavedAccountChannels()
            } else {
                AccountChannelSnapshot()
            }
            val written = host.prefs.writeDebugSetting(
                key = key,
                value = value,
                syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
            )
            if (written is DebugSettingWriteResult.Success) {
                host.safUriGrantReleaser.registerRollbackHold(
                    token = written.rollback,
                    uris = written.rollback.notificationToneContentUris(),
                )
                if (toneChannelKey != null) {
                    host.toneRequestCoordinator.advanceToneRequestSeq(toneChannelKey)
                }
            }
            Triple(written, before, accountSnapshot)
        }
        if (result is DebugSettingWriteResult.Success) {
            reloadPreferencesFromStore(
                syncActiveGrid = result.category == SettingsCategory.GRIDS_NAVIGATION && result.key == "grid",
                syncNotificationTones = toneChannelKey != null,
                targetToneChannelKey = toneChannelKey,
                previousPersistedTones = previousPersistedTones,
                reconcileAccountNotificationChannels = affectsAccountChannels,
                previousAccountScopes = previousAccountSnapshot.scopes,
                previousAccountToneUris = previousAccountSnapshot.toneUris,
            )
            host.bugReporter.recordBreadcrumb(
                "debug_settings",
                "Edited debug setting ${result.key} (${result.valueType.wireName})",
            )
        }
        return result
    }

    fun resetDebugSetting(key: String): DebugSettingResetResult {
        val toneChannelKey = host.toneRequestCoordinator.channelKeyForDebugPrefKey(key)
        val affectsAccountChannels = key == SAVED_ACCOUNT_PROFILES_KEY
        val (result, previousPersistedTones, previousAccountSnapshot) = host.withToneRotationLock {
            val before = toneChannelKey?.let { host.toneRequestCoordinator.snapshotPersistedTones(it) }
            val accountSnapshot = if (affectsAccountChannels) {
                snapshotSavedAccountChannels()
            } else {
                AccountChannelSnapshot()
            }
            val reset = host.prefs.resetDebugSetting(
                key = key,
                syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
            )
            if (reset is DebugSettingResetResult.Success) {
                host.safUriGrantReleaser.registerRollbackHold(
                    token = reset.rollback,
                    uris = reset.rollback.notificationToneContentUris(),
                )
                if (toneChannelKey != null) {
                    host.toneRequestCoordinator.advanceToneRequestSeq(toneChannelKey)
                }
            }
            Triple(reset, before, accountSnapshot)
        }
        if (result is DebugSettingResetResult.Success) {
            reloadPreferencesFromStore(
                syncActiveGrid = result.category == SettingsCategory.GRIDS_NAVIGATION && result.key == "grid",
                syncNotificationTones = toneChannelKey != null,
                targetToneChannelKey = toneChannelKey,
                previousPersistedTones = previousPersistedTones,
                reconcileAccountNotificationChannels = affectsAccountChannels,
                previousAccountScopes = previousAccountSnapshot.scopes,
                previousAccountToneUris = previousAccountSnapshot.toneUris,
            )
            host.bugReporter.recordBreadcrumb(
                "debug_settings",
                "Reset debug setting ${result.key} to default",
            )
        }
        return result
    }

    fun restoreDebugSettingRollback(rollback: DebugSettingRollback): Boolean {
        val toneChannelKey = host.toneRequestCoordinator.channelKeyForDebugPrefKey(rollback.key)
        val affectsAccountChannels = rollback.key == SAVED_ACCOUNT_PROFILES_KEY
        val (restored, previousPersistedTones, previousAccountSnapshot) = host.withToneRotationLock {
            val before = toneChannelKey?.let { host.toneRequestCoordinator.snapshotPersistedTones(it) }
            val accountSnapshot = if (affectsAccountChannels) {
                snapshotSavedAccountChannels()
            } else {
                AccountChannelSnapshot()
            }
            val applied = host.prefs.restoreDebugSettingRollback(
                rollback = rollback,
                syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
            )
            if (applied && toneChannelKey != null) {
                host.toneRequestCoordinator.advanceToneRequestSeq(toneChannelKey)
            }
            Triple(applied, before, accountSnapshot)
        }
        if (restored) {
            reloadPreferencesFromStore(
                syncActiveGrid = rollback.category == SettingsCategory.GRIDS_NAVIGATION && rollback.key == "grid",
                syncNotificationTones = toneChannelKey != null,
                targetToneChannelKey = toneChannelKey,
                previousPersistedTones = previousPersistedTones,
                reconcileAccountNotificationChannels = affectsAccountChannels,
                previousAccountScopes = previousAccountSnapshot.scopes,
                previousAccountToneUris = previousAccountSnapshot.toneUris,
            )
            host.bugReporter.recordBreadcrumb(
                "debug_settings",
                "Undid debug setting change for ${rollback.key}",
            )
        }
        host.safUriGrantReleaser.releaseRollbackHold(rollback)
        return restored
    }

    fun finalizeDebugSettingRollback(rollback: DebugSettingRollback) {
        host.safUriGrantReleaser.releaseRollbackHold(rollback)
    }

    private companion object {
        private const val SAVED_ACCOUNT_PROFILES_KEY = "saved_account_profiles"
    }
}

/** Lists all allowlisted fixed and stored dynamic keys for the Debug Settings screen. */
fun ViewerHost.inspectDebugSettings(): List<DebugSettingEntry> = settingsBackupController.inspectDebugSettings()

/** Inspects a single allowlisted preference [key], or returns `null` if excluded/unknown. */
fun ViewerHost.inspectDebugSetting(key: String): DebugSettingEntry? = settingsBackupController.inspectDebugSetting(key)

/** Writes a single allowlisted preference [key], resyncs live flows, and records a breadcrumb. */
fun ViewerHost.writeDebugSetting(
    key: String,
    value: TypedPrefValue,
): DebugSettingWriteResult = settingsBackupController.writeDebugSetting(key, value)

/** Resets a single allowlisted preference [key] to default, resyncs live flows, and records a breadcrumb. */
fun ViewerHost.resetDebugSetting(key: String): DebugSettingResetResult = settingsBackupController.resetDebugSetting(key)

/** Reverts a single-key Debug Settings edit or reset using [rollback] and resyncs live flows. */
fun ViewerHost.restoreDebugSettingRollback(rollback: DebugSettingRollback): Boolean = settingsBackupController.restoreDebugSettingRollback(rollback)

/** Releases any unreferenced SAF tone read grants retained for [rollback] once Undo closes. */
fun ViewerHost.finalizeDebugSettingRollback(rollback: DebugSettingRollback) = settingsBackupController.finalizeDebugSettingRollback(rollback)

/** Outcome of applying a validated `.lpvault` archive (settings + resident stores) onto [ViewerHost]. */
sealed class ResidentVaultApplyOutcome {
    data class Success(
        val settingsImport: SettingsImportResult?,
        val restoredGroups: Set<ResidentStoreGroup>,
        val restoredFileCount: Int,
        val restoredBytes: Long,
    ) : ResidentVaultApplyOutcome()

    data class Failure(
        val error: app.linkpoint.viewer.data.ResidentVaultError,
        val detail: String,
    ) : ResidentVaultApplyOutcome()
}

/** Measures current on-disk bytes for each [ResidentStoreGroup] under `filesDir`. */
fun ViewerHost.measureResidentStoreGroupBytes(): Map<ResidentStoreGroup, Long> = settingsBackupController.measureResidentStoreGroupBytes()

/** Streams an encrypted `.lpvault` archive containing [categories] and [storeGroups] to [outputStream]. */
fun ViewerHost.exportResidentVaultToStream(
    categories: Set<SettingsCategory>,
    storeGroups: Set<ResidentStoreGroup>,
    passphrase: CharArray,
    outputStream: OutputStream,
) = settingsBackupController.exportResidentVaultToStream(
    categories = categories,
    storeGroups = storeGroups,
    passphrase = passphrase,
    outputStream = outputStream,
)

/** Unlocks and inspects an encrypted `.lpvault` archive without writing to `filesDir`. */
fun ViewerHost.inspectResidentVault(
    vaultFile: File,
    passphrase: CharArray,
): ResidentVaultInspectResult = settingsBackupController.inspectResidentVault(
    vaultFile = vaultFile,
    passphrase = passphrase,
)

/** Atomically restores selected settings categories and resident store groups from an encrypted `.lpvault` archive. */
fun ViewerHost.restoreResidentVault(
    vaultFile: File,
    passphrase: CharArray,
    selectedCategories: Set<SettingsCategory>,
    selectedGroups: Set<ResidentStoreGroup>,
): ResidentVaultApplyOutcome = settingsBackupController.restoreResidentVault(
    vaultFile = vaultFile,
    passphrase = passphrase,
    selectedCategories = selectedCategories,
    selectedGroups = selectedGroups,
)
