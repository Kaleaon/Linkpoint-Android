package app.linkpoint.viewer

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.data.DebugSettingEntry
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingRollback
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.SettingsImportResult
import app.linkpoint.viewer.data.SettingsRollbackSnapshot
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.alwaysShowFriends
import app.linkpoint.viewer.data.antiSpamEnabled
import app.linkpoint.viewer.data.antiSpamEventThreshold
import app.linkpoint.viewer.data.antiSpamIncludeOwnObjects
import app.linkpoint.viewer.data.antiSpamNewlineCap
import app.linkpoint.viewer.data.antiSpamWindowSeconds
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.autoAcceptFriendTp
import app.linkpoint.viewer.data.autoAwayOnBackground
import app.linkpoint.viewer.data.autoAwayTimeoutSeconds
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMutedEnabled
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabled
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.autoSendDictatedChat
import app.linkpoint.viewer.data.avatarGroupTitleMode
import app.linkpoint.viewer.data.avatarNameplateBriefSeconds
import app.linkpoint.viewer.data.avatarNameplateMode
import app.linkpoint.viewer.data.avatarPhysicsDetail
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.biometricPaymentConfirmEnabled
import app.linkpoint.viewer.data.biometricPaymentThresholdLinden
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.data.busyAutoDeclineInventory
import app.linkpoint.viewer.data.busyAutoDeclineTp
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDecline
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.chatAiDigestEnabled
import app.linkpoint.viewer.data.chatAiDigestUnreadThreshold
import app.linkpoint.viewer.data.chatAiOptOutThreadIds
import app.linkpoint.viewer.data.chatAiSmartReplyAutoSend
import app.linkpoint.viewer.data.chatAiSmartReplyEnabled
import app.linkpoint.viewer.data.chatAiWifiOnly
import app.linkpoint.viewer.data.chatAllowMuPose
import app.linkpoint.viewer.data.chatAutoCloseOoc
import app.linkpoint.viewer.data.chatAutoReplaceEnabled
import app.linkpoint.viewer.data.chatAutoSplitLongMessages
import app.linkpoint.viewer.data.chatBarCommandLineEnabled
import app.linkpoint.viewer.data.chatFontSize
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.chatTranslationAutoThreadIds
import app.linkpoint.viewer.data.chatTranslationLocalAuto
import app.linkpoint.viewer.data.chatTranslationTargetLanguage
import app.linkpoint.viewer.data.chatTranslationWifiOnly
import app.linkpoint.viewer.data.colorizeContactSetNameplates
import app.linkpoint.viewer.data.compactGroupsSlot
import app.linkpoint.viewer.data.developerModeEnabled
import app.linkpoint.viewer.data.disableCameraConstraints
import app.linkpoint.viewer.data.displayNameFormat
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.frameRateCapKey
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.gamepadRumbleEnabled
import app.linkpoint.viewer.data.gpuSkinningEnabled
import app.linkpoint.viewer.data.handheldGyroEnabled
import app.linkpoint.viewer.data.hapticFeedbackEnabled
import app.linkpoint.viewer.data.highlightFriendsNameplates
import app.linkpoint.viewer.data.hudToolbarLayoutSettings
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.inputConfigRaw
import app.linkpoint.viewer.data.inspectDebugSetting
import app.linkpoint.viewer.data.inspectDebugSettings
import app.linkpoint.viewer.data.isChatTranslationFollowingAppLanguage
import app.linkpoint.viewer.data.loadAvatarOverrideRecords
import app.linkpoint.viewer.data.loadCameraBookmarks
import app.linkpoint.viewer.data.loadCameraRails
import app.linkpoint.viewer.data.loadChatAiOptOutThreadIds
import app.linkpoint.viewer.data.loadChatAutoReplaceLists
import app.linkpoint.viewer.data.loadChatRecentEmojis
import app.linkpoint.viewer.data.loadChatTranslationAutoThreadIds
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadKeywordAlertConfig
import app.linkpoint.viewer.data.loadRlvaTrustPolicy
import app.linkpoint.viewer.data.loadRlvaTrustedOwners
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.loadSavedGraphicsPresets
import app.linkpoint.viewer.data.loadVoiceProcessingSettings
import app.linkpoint.viewer.data.lodFactor
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.maxDrawnObjects
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.musicBeatHapticsEnabled
import app.linkpoint.viewer.data.musicBeatHapticsIntensity
import app.linkpoint.viewer.data.navigationLayoutSettings
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneContentUris
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.data.notifyGroupChat
import app.linkpoint.viewer.data.notifyIncomingVoiceCalls
import app.linkpoint.viewer.data.notifyInventoryOffers
import app.linkpoint.viewer.data.notifyLocalChat
import app.linkpoint.viewer.data.notifyMcpApprovals
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.notifyRadarAlerts
import app.linkpoint.viewer.data.notifyVipFriendIm
import app.linkpoint.viewer.data.notifyWorldAlerts
import app.linkpoint.viewer.data.performanceMonitorEnabled
import app.linkpoint.viewer.data.playTypingAnimation
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.data.quickPrefsLayoutSettings
import app.linkpoint.viewer.data.quickTouchEnabled
import app.linkpoint.viewer.data.radarAlertChatRange
import app.linkpoint.viewer.data.radarAlertDrawDistance
import app.linkpoint.viewer.data.radarAlertLocalChat
import app.linkpoint.viewer.data.radarAlertRegion
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.radarAlertToast
import app.linkpoint.viewer.data.radialPieMenuEnabled
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.renderFriendsOnly
import app.linkpoint.viewer.data.resetDebugSetting
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.resolveChatTranslationTargetLanguage
import app.linkpoint.viewer.data.restoreDebugSettingRollback
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.data.rlvaOwnerVerificationMode
import app.linkpoint.viewer.data.sendImTypingIndicators
import app.linkpoint.viewer.data.sendLocalTypingIndicators
import app.linkpoint.viewer.data.serverDmHistorySyncEnabled
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.shadowResolutionScale
import app.linkpoint.viewer.data.showChatTimestampSeconds
import app.linkpoint.viewer.data.showChatTimestamps
import app.linkpoint.viewer.data.showOwnNameplate
import app.linkpoint.viewer.data.showRenderStats
import app.linkpoint.viewer.data.stereoPreviewEnabled
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.data.vipFriendsSkipAutoReply
import app.linkpoint.viewer.data.voiceHardwarePttBinding
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.data.vsyncModeKey
import app.linkpoint.viewer.data.worldHapticsEnabled
import app.linkpoint.viewer.data.worldHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsQuietMode
import app.linkpoint.viewer.data.writeDebugSetting
import app.linkpoint.viewer.data.xrHeadTrackingEnabled
import app.linkpoint.viewer.data.xrIpdMm
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.VSyncMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Cohesive feature controller for categorized settings backup, restore, scoped reset,
 * rollback, and live preference store resynchronization, delegated from [ViewerHost].
 */
class ViewerHostSettingsBackupController(
    private val host: ViewerHost,
) {
    fun reloadPreferencesFromStore(syncActiveGrid: Boolean = false) {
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
        val resolvedPalette = ViewerHostBridge.resolvePaletteKey(prefs.paletteKey)
        val resolvedLayoutKey = ViewerHostBridge.resolveLayoutPackKey(prefs.layoutKey)
        host.palette.value = resolvedPalette
        host.customTheme.value = CustomThemeJsonCodec.parsePersistedOrNull(prefs.customThemeJson)
        host.layout.value = resolvedLayoutKey
        val reloadedLayout = host.layoutPackController.reloadFromStore(resolvedLayoutKey, resolvedPalette)
        host.inventoryPaneCoordinator.disposeAllSecondaryPanes()
        host.zenModeActive.value = reloadedLayout.zen
        host.crtEffectsEnabled.value = prefs.crtEffectsEnabled
        host.glassEffectsEnabled.value = prefs.glassEffectsEnabled
        host.largeTypeEnabled.value = prefs.largeTypeEnabled
        host.compactDensityEnabled.value = prefs.compactDensityEnabled
        host.navigationLayoutSettings.value = prefs.navigationLayoutSettings
        host.compactGroupsSlot.value = prefs.compactGroupsSlot
        host.desktopFloatersEnabled.value = prefs.desktopFloatersEnabled
        host.reduceMotionEnabled.value = prefs.reduceMotionEnabled
        host.showFavoritesBar.value = prefs.showFavoritesBar
        host.miniMapState.value = host.miniMapState.value.copy(
            visible = prefs.miniMapVisible,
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
        host.dynamicSkyIbl.value = prefs.dynamicSkyIbl
        host.pbrMaterialsEnabled.value = prefs.pbrMaterialsEnabled
        host.shadowDetail.value = prefs.shadowDetail
        host.shadowResolutionScale.value = prefs.shadowResolutionScale
        host.glowOn.value = prefs.glowOn
        host.showHoverText.value = prefs.showHoverText
        host.showAvatarNameplates.value = prefs.showAvatarNameplates
        host.avatarNameplateMode.value = prefs.avatarNameplateMode
        host.avatarNameplateBriefSeconds.value = prefs.avatarNameplateBriefSeconds
        host.avatarGroupTitleMode.value = prefs.avatarGroupTitleMode
        host.showOwnNameplate.value = prefs.showOwnNameplate
        host.highlightFriendsNameplates.value = prefs.highlightFriendsNameplates
        host.colorizeContactSetNameplates.value = prefs.colorizeContactSetNameplates
        host.showChatBubbles.value = prefs.showChatBubbles
        host.chatBubbleOpacity.value = prefs.chatBubbleOpacity
        host.chatBubbleFadeSeconds.value = prefs.chatBubbleFadeSeconds
        host.showObjectChatBubbles.value = prefs.showObjectChatBubbles
        host.chatFontSize.value = prefs.chatFontSize
        host.showChatTimestamps.value = prefs.showChatTimestamps
        host.showChatTimestampSeconds.value = prefs.showChatTimestampSeconds
        host.showPropertyLines.value = prefs.showPropertyLines
        host.showLandOwners.value = prefs.showLandOwners
        host.banLineMode.value = prefs.banLineMode
        host.renderDebugFilter.value = host.renderDebugFilter.value.copy(
            renderFriendsOnly = prefs.renderFriendsOnly,
            showPropertyLines = prefs.showPropertyLines,
            showLandOwners = prefs.showLandOwners,
            banLineMode = prefs.banLineMode,
        )
        host.syncPrivacyShieldFromPrefs()
        host.antiAliasingMode.value = prefs.antiAliasingMode
        host.ssaoQuality.value = prefs.ssaoQuality
        host.ssrEnabled.value = prefs.ssrEnabled
        host.vramBudgetMb.value = prefs.vramBudgetMb
        host.applyRenderMemoryBudget(prefs.vramBudgetMb)
        host.applyMaxTextureDimension(prefs.maxTextureDimension)
        host.maxAvatarComplexity.value = prefs.maxAvatarComplexity
        host.avatarPhysicsDetail.value = prefs.avatarPhysicsDetail
        host.alwaysShowFriends.value = prefs.alwaysShowFriends
        host.renderFriendsOnly.value = prefs.renderFriendsOnly
        val reloadedAvatarOverrides = prefs.loadAvatarOverrideRecords(activeGridScope)
        host.avatarOverrideRecords.value = reloadedAvatarOverrides
        host.avatarOverrides.value = reloadedAvatarOverrides.mapValues { it.value.override }
        host.stereoPreviewEnabled.value = prefs.stereoPreviewEnabled
        host.gpuSkinningEnabled.value = prefs.gpuSkinningEnabled
        host.drawDistanceMeters.value = prefs.drawDistanceMeters
        host.maxDrawnObjects.value = prefs.maxDrawnObjects
        host.lodFactor.value = prefs.lodFactor
        host.dynamicResolutionEnabled.value = prefs.dynamicResolutionEnabled
        host.batterySaverEnabled.value = prefs.batterySaverEnabled
        host.displayPowerMonitor.updateAppBatterySaver(prefs.batterySaverEnabled)
        host.vsyncMode.value = VSyncMode.byKey(prefs.vsyncModeKey)
        host._frameRateCap.value = FrameRateCap.byKey(prefs.frameRateCapKey)
        host.predictiveTexturePreloading.value = prefs.predictiveTexturePreloading
        host.keepWorldSceneInBackground.value = prefs.keepWorldSceneInBackground
        host.pictureInPictureEnabled.value = prefs.pictureInPictureEnabled
        host.showRenderStats.value = prefs.showRenderStats
        host.showLagMeter.value = prefs.showLagMeter
        host.telemetryVerbosity.value = prefs.telemetryVerbosity
        host.xrIpdMm.value = prefs.xrIpdMm
        host.xrHeadTrackingEnabled.value = prefs.xrHeadTrackingEnabled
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
        host.weatherSettings.value = WeatherPreset.fromKey(prefs.weatherPresetKey).toSettings()
        host.cinematicLook.value = prefs.loadCinematicLook()
        host.savedLookPresets.value = prefs.loadSavedLookPresets()
        host.customPosePresets.value = AvatarPoser.parsePresets(prefs.savedPosePresetsJson)

        // Controls & Audio
        host.worldInput.updateConfig(InputConfig.parse(prefs.inputConfigRaw))
        host.movementControlStyle.value = prefs.movementControlStyle
        host.joystickHorizontalMode.value = prefs.joystickHorizontalMode
        host.thumbstickPlacement.value = prefs.thumbstickPlacement
        host.doubleTapLandAction.value = prefs.doubleTapLandAction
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
        if (!prefs.hapticFeedbackEnabled || !prefs.worldHapticsEnabled || prefs.worldHapticsQuietMode || prefs.worldHapticsIntensity <= 0f) {
            host.worldHaptics.cancelAll()
        }
        host.autoSendDictatedChat.value = prefs.autoSendDictatedChat
        host.playTypingAnimation.value = prefs.playTypingAnimation
        host.sendLocalTypingIndicators.value = prefs.sendLocalTypingIndicators
        host.sendImTypingIndicators.value = prefs.sendImTypingIndicators
        host.syncTypingSettingsToSession()
        host.chatBarCommandLineEnabled.value = prefs.chatBarCommandLineEnabled
        host.chatAllowMuPose.value = prefs.chatAllowMuPose
        host.chatAutoCloseOoc.value = prefs.chatAutoCloseOoc
        host.chatAutoSplitLongMessages.value = prefs.chatAutoSplitLongMessages
        host.syncChatOutboundOptionsToSession()
        host.chatAutoReplaceEnabled.value = prefs.chatAutoReplaceEnabled
        host.chatAutoReplaceLists.value = prefs.loadChatAutoReplaceLists()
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
        host.audioSettings.value = AudioSettings.load(prefs)
        host.uiSounds.onSettingsChanged(host.audioSettings.value)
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
        host.radarAlertChatRange.value = prefs.radarAlertChatRange
        host.radarAlertDrawDistance.value = prefs.radarAlertDrawDistance
        host.radarAlertRegion.value = prefs.radarAlertRegion
        host.radarAlertLocalChat.value = prefs.radarAlertLocalChat
        host.radarAlertToast.value = prefs.radarAlertToast
        host.radarAlertSound.value = prefs.radarAlertSound
        host.friendPresenceToast.value = prefs.friendPresenceToast
        host.friendPresenceLocalChat.value = prefs.friendPresenceLocalChat
        host.friendPresenceSound.value = prefs.friendPresenceSound
        host.notifyIncomingVoiceCalls.value = prefs.notifyIncomingVoiceCalls
        host.notifyMissedVoiceCalls.value = prefs.notifyMissedVoiceCalls
        host.notifyAppUpdates.value = prefs.notifyAppUpdates
        host.keywordAlertConfig.value = prefs.loadKeywordAlertConfig()
        syncNotificationTonesFromPrefs()
        host.rlvaEnabled.value = prefs.rlvaEnabled
        host.rlvaOwnerVerificationMode.value = prefs.rlvaOwnerVerificationMode
        val reloadedRlvaOwners = prefs.loadRlvaTrustedOwners(activeGridScope)
        host.rlvaTrustedOwners.value = reloadedRlvaOwners
        val reloadedRlvaPolicy = prefs.loadRlvaTrustPolicy(activeGridScope)
        host.rlvaTrustPolicy.value = reloadedRlvaPolicy
        host.session.setRlvaEnabled(prefs.rlvaEnabled)
        host.session.setRlvaOwnerVerificationMode(prefs.rlvaOwnerVerificationMode)
        host.session.setRlvaTrustedOwners(reloadedRlvaOwners)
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
        host.setSyncAndroidDndToBusy(prefs.syncAndroidDndToBusy)
        host.session.updatePresenceConfig(
            host.session.presenceConfig.value.copy(
                awayMessage = prefs.awayMessage,
                busyMessage = prefs.busyMessage,
                busyAutoDeclineTp = prefs.busyAutoDeclineTp,
                autoAcceptFriendTp = prefs.autoAcceptFriendTp,
                busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDecline,
                busyAutoDeclineInventory = prefs.busyAutoDeclineInventory,
                autoAwayTimeoutSeconds = prefs.autoAwayTimeoutSeconds,
                autoAwayOnBackground = prefs.autoAwayOnBackground,
                autoResponseEnabled = prefs.autoResponseEnabled,
                autoResponseMessage = prefs.autoResponseMessage,
                autoResponseNonFriendsEnabled = prefs.autoResponseNonFriendsEnabled,
                autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessage,
                autoResponseMutedEnabled = prefs.autoResponseMutedEnabled,
                autoResponseMutedMessage = prefs.autoResponseMutedMessage,
                vipFriendsSkipAutoReply = prefs.vipFriendsSkipAutoReply,
            ),
        )

        // Advanced & Storage (preserves disk caches and Keystore secrets)
        host.developerModeEnabled.value = prefs.developerModeEnabled
        host.performanceMonitorEnabled.value = prefs.performanceMonitorEnabled
        host.biometricPaymentConfirmEnabled.value = prefs.biometricPaymentConfirmEnabled
        host.biometricPaymentThresholdLinden.value = prefs.biometricPaymentThresholdLinden
        host.biometricSavedAccountUnlockEnabled.value = prefs.biometricSavedAccountUnlockEnabled
        host.autoBackupSettingsEnabled.value = prefs.autoBackupSettingsEnabled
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

    private fun syncNotificationTonesFromPrefs() {
        val prefs = host.prefs
        val defaultNotificationConstant = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI?.toString()
        val defaultRingtoneConstant = android.provider.Settings.System.DEFAULT_RINGTONE_URI?.toString()

        val previousTones = host.notificationToneUris.value
        val rawReloadedTones = BackgroundNotificationChannel.entries.associateWith { ch ->
            prefs.notificationToneUri(ch.channelId)
        }
        val optimisticReloadedTones = BackgroundNotificationChannel.entries.associateWith { ch ->
            normalizeNotificationToneUri(
                toneUri = rawReloadedTones[ch],
                systemDefaultUri = defaultNotificationConstant,
            )
        }
        host.notificationToneUris.value = optimisticReloadedTones
        for (channel in BackgroundNotificationChannel.entries) {
            val previousTone = normalizeNotificationToneUri(
                toneUri = previousTones[channel],
                systemDefaultUri = defaultNotificationConstant,
            )
            val optimisticNext = optimisticReloadedTones[channel]
            if (previousTone != optimisticNext) {
                val channelKey = channel.channelId
                val rawTargetTone = rawReloadedTones[channel]
                val seq = host.nextToneRequestSeq(channelKey)
                host.enqueueToneRotation(channelKey) {
                    val defaultNotificationUri = runCatching {
                        android.media.RingtoneManager.getDefaultUri(
                            android.media.RingtoneManager.TYPE_NOTIFICATION,
                        )?.toString()
                    }.getOrNull()
                    val cleanPrevious = normalizeNotificationToneUri(
                        toneUri = previousTone,
                        systemDefaultUri = defaultNotificationUri,
                    )
                    val cleanNext = normalizeNotificationToneUri(
                        toneUri = rawTargetTone,
                        systemDefaultUri = defaultNotificationUri,
                    )
                    if (cleanPrevious == cleanNext) {
                        if (host.isLatestToneRequest(channelKey, seq)) {
                            host.notificationToneUris.update { it + (channel to cleanNext) }
                        }
                        return@enqueueToneRotation
                    }
                    val previousRevision = (
                        host.notificationChannelRevisions.value[channel]
                            ?: prefs.notificationChannelRevision(channel.channelId)
                        ).coerceAtLeast(1)
                    var persisted = false
                    host.withToneRotationLock {
                        if (host.isLatestToneRequest(channelKey, seq)) {
                            prefs.setNotificationToneUri(channel.channelId, cleanNext)
                            host.notificationToneUris.update { it + (channel to cleanNext) }
                            persisted = true
                        }
                    }
                    val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                        context = host.app,
                        prefs = prefs,
                        channel = channel,
                        previousRevision = previousRevision,
                        toneUri = cleanNext,
                        rotateChannel = host.backgroundNotifications::rotateChannelTone,
                        onDndOverrideLost = host::recordDndOverrideLostChannelIds,
                    )
                    host.notificationChannelRevisions.update { it + (channel to result.newRevision) }
                    releaseReplacedToneGrant(
                        persisted = persisted,
                        cleanPrevious = cleanPrevious,
                        cleanNext = cleanNext,
                    )
                }
            }
        }

        val previousVoiceTone = normalizeNotificationToneUri(
            toneUri = host.incomingVoiceCallRingtoneUri.value,
            systemDefaultUri = defaultRingtoneConstant,
        )
        val rawReloadedVoiceTone = prefs.incomingVoiceCallRingtoneUri
        val optimisticVoiceTone = normalizeNotificationToneUri(
            toneUri = rawReloadedVoiceTone,
            systemDefaultUri = defaultRingtoneConstant,
        )
        host.incomingVoiceCallRingtoneUri.value = optimisticVoiceTone
        if (previousVoiceTone != optimisticVoiceTone) {
            val channelKey = app.linkpoint.viewer.data.Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID
            val seq = host.nextToneRequestSeq(channelKey)
            host.enqueueToneRotation(channelKey) {
                val defaultRingtoneUri = runCatching {
                    android.media.RingtoneManager.getDefaultUri(
                        android.media.RingtoneManager.TYPE_RINGTONE,
                    )?.toString()
                }.getOrNull()
                val cleanPrevious = normalizeNotificationToneUri(
                    toneUri = previousVoiceTone,
                    systemDefaultUri = defaultRingtoneUri,
                )
                val cleanNext = normalizeNotificationToneUri(
                    toneUri = rawReloadedVoiceTone,
                    systemDefaultUri = defaultRingtoneUri,
                )
                if (cleanPrevious == cleanNext) {
                    if (host.isLatestToneRequest(channelKey, seq)) {
                        host.incomingVoiceCallRingtoneUri.value = cleanNext
                    }
                    return@enqueueToneRotation
                }
                val previousRevision = host.incomingVoiceCallChannelRevision.value
                    .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
                var persisted = false
                host.withToneRotationLock {
                    if (host.isLatestToneRequest(channelKey, seq)) {
                        prefs.incomingVoiceCallRingtoneUri = cleanNext
                        host.incomingVoiceCallRingtoneUri.value = cleanNext
                        persisted = true
                    }
                }
                val result = NotificationChannelRotationCoordinator.rotateIncomingVoiceCallChannel(
                    context = host.app,
                    prefs = prefs,
                    previousRevision = previousRevision,
                    toneUri = cleanNext,
                    onDndOverrideLost = host::recordDndOverrideLostChannelIds,
                )
                host.incomingVoiceCallChannelRevision.value = result.newRevision
                releaseReplacedToneGrant(
                    persisted = persisted,
                    cleanPrevious = cleanPrevious,
                    cleanNext = cleanNext,
                )
            }
        }

        val previousMissedVoiceTone = normalizeNotificationToneUri(
            toneUri = host.missedVoiceCallToneUri.value,
            systemDefaultUri = defaultNotificationConstant,
        )
        val rawReloadedMissedVoiceTone = prefs.missedVoiceCallToneUri
        val optimisticMissedVoiceTone = normalizeNotificationToneUri(
            toneUri = rawReloadedMissedVoiceTone,
            systemDefaultUri = defaultNotificationConstant,
        )
        host.missedVoiceCallToneUri.value = optimisticMissedVoiceTone
        if (previousMissedVoiceTone != optimisticMissedVoiceTone) {
            val channelKey = app.linkpoint.viewer.data.Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID
            val seq = host.nextToneRequestSeq(channelKey)
            host.enqueueToneRotation(channelKey) {
                val defaultNotificationUri = runCatching {
                    android.media.RingtoneManager.getDefaultUri(
                        android.media.RingtoneManager.TYPE_NOTIFICATION,
                    )?.toString()
                }.getOrNull()
                val cleanPrevious = normalizeNotificationToneUri(
                    toneUri = previousMissedVoiceTone,
                    systemDefaultUri = defaultNotificationUri,
                )
                val cleanNext = normalizeNotificationToneUri(
                    toneUri = rawReloadedMissedVoiceTone,
                    systemDefaultUri = defaultNotificationUri,
                )
                if (cleanPrevious == cleanNext) {
                    if (host.isLatestToneRequest(channelKey, seq)) {
                        host.missedVoiceCallToneUri.value = cleanNext
                    }
                    return@enqueueToneRotation
                }
                val previousRevision = host.missedVoiceCallChannelRevision.value
                    .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
                var persisted = false
                host.withToneRotationLock {
                    if (host.isLatestToneRequest(channelKey, seq)) {
                        prefs.missedVoiceCallToneUri = cleanNext
                        host.missedVoiceCallToneUri.value = cleanNext
                        persisted = true
                    }
                }
                val result = NotificationChannelRotationCoordinator.rotateMissedVoiceCallChannel(
                    context = host.app,
                    prefs = prefs,
                    previousRevision = previousRevision,
                    toneUri = cleanNext,
                    onDndOverrideLost = host::recordDndOverrideLostChannelIds,
                )
                host.missedVoiceCallChannelRevision.value = result.newRevision
                releaseReplacedToneGrant(
                    persisted = persisted,
                    cleanPrevious = cleanPrevious,
                    cleanNext = cleanNext,
                )
            }
        }

        val previousAppUpdatesTone = normalizeNotificationToneUri(
            toneUri = host.appUpdatesToneUri.value,
            systemDefaultUri = defaultNotificationConstant,
        )
        val rawReloadedAppUpdatesTone = prefs.appUpdatesToneUri
        val optimisticAppUpdatesTone = normalizeNotificationToneUri(
            toneUri = rawReloadedAppUpdatesTone,
            systemDefaultUri = defaultNotificationConstant,
        )
        host.appUpdatesToneUri.value = optimisticAppUpdatesTone
        if (previousAppUpdatesTone != optimisticAppUpdatesTone) {
            val channelKey = app.linkpoint.viewer.data.Prefs.APP_UPDATES_TONE_CHANNEL_ID
            val seq = host.nextToneRequestSeq(channelKey)
            host.enqueueToneRotation(channelKey) {
                val defaultNotificationUri = runCatching {
                    android.media.RingtoneManager.getDefaultUri(
                        android.media.RingtoneManager.TYPE_NOTIFICATION,
                    )?.toString()
                }.getOrNull()
                val cleanPrevious = normalizeNotificationToneUri(
                    toneUri = previousAppUpdatesTone,
                    systemDefaultUri = defaultNotificationUri,
                )
                val cleanNext = normalizeNotificationToneUri(
                    toneUri = rawReloadedAppUpdatesTone,
                    systemDefaultUri = defaultNotificationUri,
                )
                if (cleanPrevious == cleanNext) {
                    if (host.isLatestToneRequest(channelKey, seq)) {
                        host.appUpdatesToneUri.value = cleanNext
                    }
                    return@enqueueToneRotation
                }
                val previousRevision = host.appUpdatesChannelRevision.value
                    .coerceAtLeast(app.linkpoint.viewer.update.UpdateNotifications.DEFAULT_CHANNEL_REVISION)
                var persisted = false
                host.withToneRotationLock {
                    if (host.isLatestToneRequest(channelKey, seq)) {
                        prefs.appUpdatesToneUri = cleanNext
                        host.appUpdatesToneUri.value = cleanNext
                        persisted = true
                    }
                }
                val result = NotificationChannelRotationCoordinator.rotateAppUpdatesChannel(
                    context = host.app,
                    prefs = prefs,
                    previousRevision = previousRevision,
                    toneUri = cleanNext,
                    onDndOverrideLost = host::recordDndOverrideLostChannelIds,
                )
                host.appUpdatesChannelRevision.value = result.newRevision
                releaseReplacedToneGrant(
                    persisted = persisted,
                    cleanPrevious = cleanPrevious,
                    cleanNext = cleanNext,
                )
            }
        }
    }

    private fun releaseReplacedToneGrant(
        persisted: Boolean,
        cleanPrevious: String?,
        cleanNext: String?,
    ) {
        if (cleanPrevious == cleanNext) return
        val _ = host.safUriGrantReleaser.releaseIfUnreferenced(cleanPrevious)
        if (!persisted) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(cleanNext)
        }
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

    fun importSettingsBackup(
        document: SettingsBackupDocument,
        selectedCategories: Set<SettingsCategory>,
    ): SettingsImportResult {
        host.advanceAllToneRequestSeqs()
        val result = host.prefs.importSettingsBackup(
            document = document,
            selectedCategories = selectedCategories,
            syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
        )
        host.safUriGrantReleaser.registerRollbackHold(
            token = result.rollbackSnapshot,
            uris = result.rollbackSnapshot.notificationToneContentUris(),
        )
        reloadPreferencesFromStore(
            syncActiveGrid = SettingsCategory.GRIDS_NAVIGATION in result.appliedCategories,
        )
        host.bugReporter.recordBreadcrumb(
            "settings",
            "Restored ${result.appliedEntryCount} settings across ${result.appliedCategories.size} categories",
        )
        return result
    }

    fun resetSettingsCategories(categories: Set<SettingsCategory>): SettingsRollbackSnapshot {
        host.advanceAllToneRequestSeqs()
        val rollback = host.prefs.resetSettingsCategories(
            categories = categories,
            syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
        )
        host.safUriGrantReleaser.registerRollbackHold(
            token = rollback,
            uris = rollback.notificationToneContentUris(),
        )
        reloadPreferencesFromStore(
            syncActiveGrid = SettingsCategory.GRIDS_NAVIGATION in categories,
        )
        host.bugReporter.recordBreadcrumb(
            "settings",
            "Reset ${categories.size} settings categories (${rollback.totalAffectedEntries} stored entries)",
        )
        return rollback
    }

    fun restoreSettingsRollback(snapshot: SettingsRollbackSnapshot) {
        host.advanceAllToneRequestSeqs()
        host.prefs.restoreSettingsRollback(
            snapshot = snapshot,
            syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
        )
        reloadPreferencesFromStore(
            syncActiveGrid = SettingsCategory.GRIDS_NAVIGATION in snapshot.categories,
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
        host.advanceAllToneRequestSeqs()
        val result = host.prefs.writeDebugSetting(
            key = key,
            value = value,
            syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
        )
        if (result is DebugSettingWriteResult.Success) {
            host.safUriGrantReleaser.registerRollbackHold(
                token = result.rollback,
                uris = result.rollback.notificationToneContentUris(),
            )
            reloadPreferencesFromStore(
                syncActiveGrid = result.category == SettingsCategory.GRIDS_NAVIGATION && result.key == "grid",
            )
            host.bugReporter.recordBreadcrumb(
                "debug_settings",
                "Edited debug setting ${result.key} (${result.valueType.wireName})",
            )
        }
        return result
    }

    fun resetDebugSetting(key: String): DebugSettingResetResult {
        host.advanceAllToneRequestSeqs()
        val result = host.prefs.resetDebugSetting(
            key = key,
            syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
        )
        if (result is DebugSettingResetResult.Success) {
            host.safUriGrantReleaser.registerRollbackHold(
                token = result.rollback,
                uris = result.rollback.notificationToneContentUris(),
            )
            reloadPreferencesFromStore(
                syncActiveGrid = result.category == SettingsCategory.GRIDS_NAVIGATION && result.key == "grid",
            )
            host.bugReporter.recordBreadcrumb(
                "debug_settings",
                "Reset debug setting ${result.key} to default",
            )
        }
        return result
    }

    fun restoreDebugSettingRollback(rollback: DebugSettingRollback): Boolean {
        host.advanceAllToneRequestSeqs()
        val restored = host.prefs.restoreDebugSettingRollback(
            rollback = rollback,
            syncActiveGridCacheKey = !host.isPrimarySessionActiveOrReconnecting(),
        )
        if (restored) {
            reloadPreferencesFromStore(
                syncActiveGrid = rollback.category == SettingsCategory.GRIDS_NAVIGATION && rollback.key == "grid",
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
