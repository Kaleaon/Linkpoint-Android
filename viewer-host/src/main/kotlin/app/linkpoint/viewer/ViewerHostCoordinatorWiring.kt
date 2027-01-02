package app.linkpoint.viewer

import android.os.SystemClock
import app.linkpoint.core.OutgoingTypingSettings
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.audio.SoundRadarVoiceCaption
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.InventoryActionLogic
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

internal fun createViewerHostSession(runtime: ViewerHostRuntime): ViewerSession = with(runtime) {
    ViewerSession(
        capabilityHttp, scope,
        socks5ProxyProvider = { with(runtime.host) { _proxyConfig.value.activeSocks5UdpProxy() } },
        parcelMediaAutoPlayEnabled = { with(runtime.host) { prefs.mediaAutoPlayEnable } },
        tentativeAutoPlay = { with(runtime.host) { prefs.mediaTentativeAutoPlay } },
        mirrorScriptDebugToLocalChat = { with(runtime.host) { prefs.scriptDebugMirrorToLocalChat } },
        mirrorObjectChatToLocalChat = { with(runtime.host) { prefs.scriptDebugMirrorObjectChat } },
        gesturesEnabled = { with(runtime.host) { prefs.gesturesEnabled } },
        defaultCreationPermissions = { with(runtime.host) { defaultCreationPermissions.value } },
        muteCacheStore = prefs.muteCacheStore,
        notificationStore = prefs.notificationStore,
        assetDiskCache = caches.meshesAssets,
        textureDiskCache = caches.textures,
        networkMonitor = networkMonitor,
        errorRecoveryManager = errorRecoveryManager,
        monotonicClock = SystemClock::elapsedRealtime,
        isGroupMuted = { with(runtime.host) { isGroupMuted(it) } },
        endpointPolicy = endpointPolicy,
        initialDisplayNameFormat = prefs.displayNameFormat,
        deviceTier = deviceTier,
        maxChatEntries = prefs.deviceTierDefaults.maxChatEntries,
        maxGroupChatPerSession = prefs.deviceTierDefaults.maxGroupChatEntriesPerSession,
        maxRetainedGroupChatSessions = prefs.deviceTierDefaults.maxRetainedGroupChatSessions,
        maxRetainedConferenceChatSessions = prefs.deviceTierDefaults.maxRetainedConferenceChatSessions,
        maxTotalGroupAndConferenceChatEntries = prefs.deviceTierDefaults.maxTotalGroupAndConferenceChatEntries,
        presenceNoticeFormatter = AndroidPresenceNoticeFormatter(app),
        eventQueueHttp = eventQueueHttp,
        initialChatOutboundOptions = ChatOutboundOptions(
            allowMuPose = prefs.chatAllowMuPose,
            autoCloseOoc = prefs.chatAutoCloseOoc,
            autoSplitLongMessages = prefs.chatAutoSplitLongMessages,
        ),
        initialTypingSettings = OutgoingTypingSettings(
            playTypingAnimation = prefs.playTypingAnimation,
            sendLocalTypingIndicators = prefs.sendLocalTypingIndicators,
            sendImTypingIndicators = prefs.sendImTypingIndicators,
        ),
        initialAlwaysFlyAfterTeleport = prefs.alwaysFlyAfterTeleport,
        studioLocalAssets = studioLocalAssetStore,
        onBeforeInventoryReset = { resetSnapshot ->
            with(runtime.host) {
                val _ = persistInventorySnapshotFromResetAsync(resetSnapshot)
            }
        },
        onNotecardCached = { event ->
            with(runtime.host) {
                val _ = recordCachedNotecardFromSessionEventAsync(event)
            }
        },
        initialLocalMeshMaxTotalBytes = memoryBudgetProfile.localMeshCacheBytes,
        initialSettingsAssetCacheBytes = memoryBudgetProfile.settingsAssetCacheBytes,
    ).apply {
        lslPreprocessorConfigProvider = { runtime.host.lslPreprocessorConfig.value }
        lslLocalIncludeReader = { folderUri, includeName -> lslFolders.readSafLslInclude(includeName, folderUri) }
    }
}

internal fun createViewerHostSoundController(runtime: ViewerHostRuntime, domain: ViewerHostAudioVoiceDomainImpl): SoundController = with(runtime) {
    with(domain) {
        SoundController(
            context = app,
            session = session,
            sounds = sounds,
            scope = scope,
            settings = audioSettings,
            soundStageDir = File(caches.rootDirectory(), "sound_stage"),
            powerProfile = session.powerProfile,
            maxPcmCacheBytes = memoryBudgetProfile.soundPcmCacheBytes,
            headTrackingHub = headTrackingHub,
            voiceAudioRoutingState = voiceEngine.audioRoutingState,
            blacklistedSoundIds = { with(runtime.host) { assetBlacklistStoreRef?.state?.value?.soundIds ?: emptySet() } },
            quarantinedObjectAndOwnerIds = { with(runtime.host) { assetBlacklistStoreRef?.state?.value?.objectAndAvatarIds ?: emptySet() } },
            muteNonHud3dSounds = { with(runtime.host) { griefPanicShieldControllerRef?.state?.value?.effectiveMuteNonHud3dSounds == true } },
            policyGate = systemAudioPolicyGate,
            audioFocusCoordinator = audioFocusCoordinator,
            appInForeground = appInForeground,
            isAppInForeground = { with(runtime.host) { appInForeground.value } },
            isVoiceOrRingingActive = ::isVoiceOrRingingActive,
            weatherSettings = { with(runtime.host) { weatherSettings.value } },
            maxBinauralSources = prefs.deviceTierDefaults.maxBinauralAudioSources,
            resolveVoiceSpeakerName = { id -> with(runtime.host) { session.knownName(id) } },
            formatFallbackSpeakerLabel = { id -> with(runtime.host) { localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_SOUND_RADAR_UNKNOWN_SPEAKER), id.toString().take(8)) } },
            voiceRadarCaptionsProvider = {
                with(runtime.host) {
                    val captionState = voiceLiveCaptions.state.value
                    if (!captionState.supported || !captionState.enabled || !captionState.layoutMode.showsEdgePills) {
                        emptyMap()
                    } else {
                        val nowMs = System.currentTimeMillis()
                        captionState.activeSpeakerCaptions(nowMs = nowMs).mapValues { (_, segment) ->
                            SoundRadarVoiceCaption(
                                text = segment.formattedCaptionText(
                                    translationEnabled = captionState.translationEnabled,
                                    displayMode = captionState.displayMode,
                                    compact = true,
                                ),
                                timestampMs = segment.timestampMs,
                                isFinal = segment.isFinal,
                                speakerName = segment.speakerName,
                            )
                        }
                    }
                }
            },
            allowVoiceRadarNamesProvider = {
                with(runtime.host) {
                    val rlvaAllowsNames = !(rlvaEnabled.value && !session.rlva.canShowNames())
                    rlvaAllowsNames && !privacyShieldState.value.isActive
                }
            },
            allowVoiceRadarCaptionsProvider = {
                with(runtime.host) {
                    val rlvaCanReceiveChat = !rlvaEnabled.value || session.rlva.canReceiveChat()
                    rlvaCanReceiveChat && !privacyShieldState.value.isActive
                }
            },
        ).also { soundControllerRef = it }
    }
}

internal fun createViewerHostForegroundAlertRouter(runtime: ViewerHostRuntime, domain: ViewerHostNotificationsDomainImpl): ForegroundAlertRouter = with(runtime) {
    with(domain) {
        ForegroundAlertRouter(
            scope = scope,
            chat = session.chat,
            groupChat = session.groupChat,
            conferenceChat = session.conferenceChat,
            offers = session.offers,
            dialogs = session.dialogs,
            scriptPermissions = session.scriptPermissions,
            paymentNotices = session.paymentNotices,
            groupNotices = session.groupNotices,
            playSound = { effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
                with(runtime.host) {
                    playUiSound(
                        effect = effect,
                        senderId = senderId,
                        respectDoNotDisturb = respectDoNotDisturb,
                        bypassSystemDnd = bypassSystemDnd,
                        channel = channel?.toNotificationChannel(),
                        cooldownBucket = cooldownBucket,
                        allowWhenBubbleOnly = true,
                    )
                }
            },
            radarPresenceEvents = session.radarPresenceEvents,
            resolveWatchlistEntry = { avatarId ->
                with(runtime.host) {
                    val canShowNames = !privacyShieldState.value.isActive && (!rlvaEnabled.value || session.rlva.canShowNames())
                    if (canShowNames && canShowNearby.value) {
                        safetyWatchlistStore.activeEntry(avatarId)
                    } else {
                        null
                    }
                }
            },
            shouldPlayRadarPresenceSound = { event ->
                with(runtime.host) {
                    val canShowNames = !privacyShieldState.value.isActive && (!rlvaEnabled.value || session.rlva.canShowNames())
                    val watchlistEntry = safetyWatchlistStore.activeEntry(event.avatarId)
                    !RadarAlertFormatter.shouldSuppress(
                        event = event,
                        mutedIds = session.mutedIds.value,
                        chatRangeEnabled = radarAlertChatRange.value,
                        drawDistanceEnabled = radarAlertDrawDistance.value,
                        regionEnabled = radarAlertRegion.value,
                        youngAvatarEnabled = radarAlertYoungAvatarEnabled.value,
                        canShowNames = canShowNames,
                        canShowNearby = canShowNearby.value,
                        watchlistEntry = watchlistEntry,
                    )
                }
            },
            keywordMatcherProvider = { runtime.host.currentKeywordMatcher() },
            scriptTeleportRequests = session.scriptTeleportRequests,
            isGroupMuted = { with(runtime.host) { isGroupMuted(it) } },
            groupNotificationRuleProvider = { groupId -> with(runtime.host) { groupNotificationRule(groupId) } },
            isGroupUntilRelogSnoozed = { groupId -> with(runtime.host) { isGroupUntilRelogSnoozed(groupId) } },
            selfNameProvider = { session.selfName },
            mcpPendingApprovals = mcpPolicy.pendingApprovals,
            isMcpApprovalsEnabled = { with(runtime.host) { notifyMcpApprovals.value } },
            isInPictureInPictureMode = { with(runtime.host) { isInPictureInPictureMode.value } },
            isPrivacyShieldActive = { with(runtime.host) { privacyShieldState.value.isActive } },
            experiencePermissions = session.experiencePermissions,
            onSpokenAlert = spokenReadout::onAlertEvent,
            shouldSpeakRadarPresence = { event ->
                with(runtime.host) {
                    val canShowNames = !privacyShieldState.value.isActive && (!rlvaEnabled.value || session.rlva.canShowNames())
                    val watchlistEntry = safetyWatchlistStore.activeEntry(event.avatarId)
                    !RadarAlertFormatter.shouldSuppress(
                        event = event,
                        mutedIds = session.mutedIds.value,
                        chatRangeEnabled = radarAlertChatRange.value,
                        drawDistanceEnabled = radarAlertDrawDistance.value,
                        regionEnabled = radarAlertRegion.value,
                        youngAvatarEnabled = radarAlertYoungAvatarEnabled.value,
                        canShowNames = canShowNames,
                        canShowNearby = canShowNearby.value,
                        watchlistEntry = watchlistEntry,
                    )
                }
            },
            isAppInForeground = { with(runtime.host) { appInForeground.value } },
            isConversationOpenInBubble = { with(runtime.host) { backgroundNotifications.isConversationOpenInBubble(it) } },
            isVipFriend = { with(runtime.host) { it in vipFriendIds.value } },
            moneyChangeSoundThresholdProvider = { with(runtime.host) { audioSettings.value.moneyChangeSoundThreshold } },
            playCompanionSound = { accountScope, effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
                with(runtime.host) {
                    playUiSound(
                        effect = effect,
                        senderId = senderId,
                        respectDoNotDisturb = respectDoNotDisturb,
                        bypassSystemDnd = bypassSystemDnd,
                        channel = channel?.toNotificationChannel(),
                        cooldownBucket = cooldownBucket,
                        allowWhenBubbleOnly = true,
                        accountScope = accountScope,
                    )
                }
            },
            companionFilterPolicy = companionAlertFilterPolicy,
            reconnectRestoreWatermark = session.reconnectRestoreWatermark,
            isPrimaryDoNotDisturb = { session.doNotDisturb.value },
        )
    }
}

internal fun createViewerHostPreTeleportReadinessCoordinator(runtime: ViewerHostRuntime, domain: ViewerHostWorldNavigationDomainImpl): PreTeleportReadinessCoordinator = with(runtime) {
    with(domain) {
        PreTeleportReadinessCoordinator(
            scope = scope,
            currentRegionProvider = { with(runtime.host) { session.region.value } },
            deviceTierProvider = { with(runtime.host) { deviceTier } },
            mapBlocksProvider = { with(runtime.host) { session.mapBlocks.value } },
            mapBlocksFetchedAtMsProvider = { with(runtime.host) { session.mapBlocksFetchedAtMs.value } },
            probeByGridCoords = { gridX, gridY, timeoutMs ->
                with(runtime.host) {
                    if (session.state.value != ConnectionState.CONNECTED) {
                        null
                    } else {
                        session.requestMapBlocks(gridX, gridX, gridY, gridY)
                        withTimeoutOrNull(timeoutMs) {
                            session.mapBlocks
                                .drop(1)
                                .mapNotNull { blocks -> blocks[gridX to gridY] }
                                .first()
                        } ?: session.mapBlocks.value[gridX to gridY]
                    }
                }
            },
            probeByRegionName = { regionName, timeoutMs ->
                with(runtime.host) {
                    if (session.state.value != ConnectionState.CONNECTED) {
                        null
                    } else {
                        val results = session.searchRegionsByName(regionName, timeoutMs = timeoutMs)
                        results.firstOrNull { it.name.equals(regionName, ignoreCase = true) }
                            ?: results.singleOrNull()
                    }
                }
            },
            onArmSafeArrival = { regionName ->
                with(runtime.host) {
                    setSafeArrivalOverrideActive(active = true, targetRegionName = regionName)
                }
            },
            onDeferHopStop = { stopId ->
                with(runtime.host) {
                    val _ = hopItineraryController.deferStopAndAdvance(stopId)
                }
            },
            onBeforeSafeArrivalTeleport = { enableCrowdDiet ->
                with(runtime.host) {
                    if (enableCrowdDiet && tryOnSandboxController.session.value == null) {
                        val _ = crowdDietController.startCrowdDiet(
                            preset = CrowdDietPreset.UNDER_80K_ARC,
                            complexityReport = resolveSelfAvatarComplexity(),
                        )
                    }
                }
            },
        )
    }
}

internal fun createViewerHostEventReadyKitCoordinator(runtime: ViewerHostRuntime, domain: ViewerHostWorldNavigationDomainImpl): EventReadyKitCoordinator = with(runtime) {
    with(domain) {
        EventReadyKitCoordinator(
            scope = scope,
            isConnected = { with(runtime.host) { session.state.value == ConnectionState.CONNECTED } },
            currentGridScope = { with(runtime.host) { prefs.resolveGridScope(activeGridCacheKey.value) } },
            normalizeGridScope = prefs::resolveGridScope,
            currentRegionFlow = session.region,
            equipOutfit = { folderId, awaitWearablesSync ->
                with(runtime.host) {
                    shortcutOutfitEquipCoordinator.launchEquip(
                        folderId = folderId,
                        awaitWearablesSync = awaitWearablesSync,
                    )
                }
            },
            findLookPreset = { presetId ->
                with(runtime.host) {
                    savedLookPresets.value.firstOrNull { it.id == presetId }
                }
            },
            applyLookPreset = { preset ->
                with(runtime.host) {
                    auroraWeather.applySavedLookPreset(preset)
                }
            },
            requestTeleport = { request ->
                with(runtime.host) {
                    preTeleportReadinessCoordinator.requestTeleport(request)
                }
            },
            executeTeleport = { regionName, x, y, z ->
                with(runtime.host) {
                    session.teleport(regionName = regionName, x = x, y = y, z = z)
                }
            },
            resolveInviteTargets = { friendIds ->
                with(runtime.host) {
                    val friendsById = session.friends.value.associateBy { it.id }
                    val online = ArrayList<Pair<UUID, String>>()
                    val offline = ArrayList<Pair<UUID, String>>()
                    for (id in friendIds) {
                        val friend = friendsById[id]
                        val name = friend?.name?.takeIf { it.isNotBlank() }
                            ?: session.knownName(id)?.takeIf { it.isNotBlank() }
                            ?: id.toString().take(8)
                        if (friend?.online == true) {
                            online += id to name
                        } else {
                            offline += id to name
                        }
                    }
                    online to offline
                }
            },
            startTeleportRally = { title, onlineTargets, offlineTargets, message, sendOfflineSlurl ->
                with(runtime.host) {
                    teleportRallyController.startTeleportRally(
                        title = title,
                        onlineTargets = onlineTargets,
                        offlineTargets = offlineTargets,
                        message = message,
                        sendOfflineSlurl = sendOfflineSlurl,
                    )
                }
            },
            postNotice = { message ->
                with(runtime.host) {
                    session.postErrorNotice(
                        message = message,
                        expectedUserError = true,
                    )
                }
            },
            formatMissingOutfitNotice = { label ->
                with(runtime.host) {
                    LocalizedContextProvider.wrap(app).getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_MISSING_OUTFIT_NOTICE),
                        label,
                    )
                }
            },
            formatMissingLookPresetNotice = { name ->
                with(runtime.host) {
                    LocalizedContextProvider.wrap(app).getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_MISSING_LOOK_NOTICE),
                        name,
                    )
                }
            },
            formatInviteMessage = { eventTitle ->
                with(runtime.host) {
                    val localized = LocalizedContextProvider.wrap(app)
                    if (eventTitle.isNotBlank()) {
                        localized.getString(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_INVITE_MESSAGE_WITH_TITLE),
                            eventTitle,
                        )
                    } else {
                        localized.getString(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_INVITE_MESSAGE_DEFAULT),
                        )
                    }
                }
            },
            navigateToWorld = { with(runtime.host) { requestAppNavigation(tab = "WORLD") } },
        )
    }
}

internal fun createViewerHostRoleplayController(runtime: ViewerHostRuntime): RoleplaySessionController = with(runtime) {
    RoleplaySessionController(
        scope = scope,
        isConnected = { with(runtime.host) { session.state.value == ConnectionState.CONNECTED } },
        canOpenInventory = { with(runtime.host) { !rlvaEnabled.value || session.rlva.canOpenInventory() } },
        wearOutfitFolder = { folderId, replace ->
            with(runtime.host) {
                val owner = roleplayController.accountScope.value
                val res = session.wearOutfitFolderResult(folderId, replace)
                if (res.isSuccess && roleplayController.isCurrentScope(owner)) {
                    recordOutfitWear(folderId, fallbackName = session.inventory.value.folders[folderId]?.name)
                }
                res
            }
        },
        selectAoSet = { setId ->
            with(runtime.host) {
                val exists = aoProfile.value.sets.any { it.id == setId }
                if (exists) {
                    selectAoSet(setId)
                }
                exists
            }
        },
        sendTitlerCommand = { channel, command ->
            with(runtime.host) {
                session.sendChat(text = command, chatType = 1, channel = channel)
            }
        },
        formatOutfitOutcome = { result ->
            with(runtime.host) {
                val localizedContext = LocalizedContextProvider.wrap(app)
                InventoryActionLogic.formatOutfitActionOutcome(
                    context = localizedContext,
                    result = result,
                    fallbackErrorMessage = ViewerHostBridge.getString(localizedContext, ViewerHostStringKey.OUTFITS_ACTION_FAILED),
                ) { ok -> ok.toUserMessage() }
            }
        },
        formatSwitchOutcomeSummary = { outcome ->
            with(runtime.host) {
                val localizedContext = LocalizedContextProvider.wrap(app)
                if (outcome.hasPartialFailures) {
                    ViewerHostBridge.getString(
                        localizedContext,
                        ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_PARTIAL,
                        outcome.persona.displayName,
                        outcome.failures.joinToString("; ") { it.toUiText().asString(localizedContext) },
                    )
                } else {
                    ViewerHostBridge.getString(
                        localizedContext,
                        ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_DONE,
                        outcome.persona.displayName,
                    )
                }
            }
        },
        onSwitchOutcomePublished = { outcome, summary ->
            with(runtime.host) {
                if (outcome.hasPartialFailures) {
                    session.postErrorNotice(message = summary, expectedUserError = true)
                } else {
                    session.appendSystemMessage(summary)
                }
            }
        },
        loadPersonas = { avatarId, gridScope ->
            with(runtime.host) {
                prefs.loadRoleplayPersonas(avatarId, gridScope)
            }
        },
        savePersonas = { avatarId, state, gridScope ->
            with(runtime.host) {
                prefs.saveRoleplayPersonas(
                    avatarId = avatarId,
                    state = state,
                    gridScope = gridScope,
                )
            }
        },
        resolveAvatarId = ::resolveRoleplayAvatarId,
        resolveGridScope = { with(runtime.host) { activeGridCacheKey.value } },
        syncChatOutboundOptions = { runtime.host.syncChatOutboundOptionsToSession() },
    )
}

internal fun createViewerHostBoxUnpackCoordinator(runtime: ViewerHostRuntime, domain: ViewerHostInventoryAppearanceDomainImpl): BoxUnpackCoordinator = with(runtime) {
    with(domain) {
        BoxUnpackCoordinator(
            scope = scope,
            gateway = object : BoxUnpackGateway {
                override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED
                override fun selfId(): UUID? = session.selfId
                override fun activeGroupId(): UUID? = session.activeGroupId.value
                override fun sceneSnapshot(): List<SimObject> = session.scene.snapshot()
                override fun objectProperties(): Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value
                override fun taskInventoryStates(): Map<UUID, TaskInventoryLoadState> = session.taskInventoryStates.value
                override fun taskInventories(): Map<UUID, List<TaskInventoryItem>> = session.taskInventories.value
                override val inventoryDeliveries get() = session.inventoryDeliveries
                override fun folderItemIds(folderId: UUID): Set<UUID> = session.inventory.value.items[folderId].orEmpty().mapTo(HashSet()) { it.id }
                override fun resolveInventoryItem(item: InventoryItem): InventoryItem = session.inventory.value.resolveItem(item)
                override fun isWritableUnpackParent(item: InventoryItem): Boolean = isWritableUnpackParentFolder(session.inventory.value, item)
                override fun receivedItemsOrObjectsFolderId(): UUID = resolvePersonalUnpackFallbackFolderId(
                    session.inventory.value,
                    session.receivedItemsOrObjectsFolderId(),
                )
                override fun objectsFolderId(): UUID? = session.inventory.value.personalSystemFolderId(6)
                    ?: session.inventory.value.rootId
                override fun canRez(): Boolean = !rlvaEnabled.value || session.rlva.canRez()
                override fun canOpenInventory(): Boolean = !rlvaEnabled.value || session.rlva.canOpenInventory()
                override fun canEditObject(localId: Long, objectId: UUID?): Boolean = !rlvaEnabled.value ||
                    session.canEditObjectByRlva(localId = localId, objectId = objectId, rlvaEnabled = rlvaEnabled.value)
                override fun rezInventoryItem(item: InventoryItem): Vec3 = session.rezInventoryItem(item)
                override fun inspectObject(localId: Long) = session.inspectObject(localId)
                override fun requestTaskInventory(localId: Long) = session.requestTaskInventory(localId)
                override suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID = session.createInventoryFolderAsync(parentId, name)
                override suspend fun removeInventoryFolderAsync(folderId: UUID) = session.removeInventoryFolderAsync(folderId)
                override fun captureTaskInventoryTransferFence(localId: Long, objectId: UUID) = session.captureTaskInventoryTransferFence(localId, objectId)
                override fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) = session.copyTaskInventoryToFolder(localId, folderId, itemId)
                override suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean) = session.fetchInventoryFolder(folderId, force = force)
                override fun sceneContext(): BoxUnpackSceneContext? {
                    if (!isConnected()) return null
                    val agent = session.selfId ?: return null
                    val sessionId = session.currentSessionId ?: return null
                    val handle = session.region.value?.handle?.takeIf { it != 0L } ?: return null
                    return BoxUnpackSceneContext(agent, sessionId, handle)
                }

                override fun takeObjectIfCurrent(localId: Long, fullId: UUID, context: BoxUnpackSceneContext): Boolean = session.takeObjectIfCurrent(localId, fullId, context.agentId, context.sessionId, context.regionHandle)
                override suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = session.wearFolderOutfitItemsResult(folderId)
                override suspend fun tryOnFolderOutfitItemsResult(folderId: UUID, demoName: String): OutfitActionResult = tryOnSandboxController.tryOnFolder(folderId, demoName) {
                    session.wearFolderOutfitItemsResult(folderId)
                }
            },
            messages = BoxUnpackMessages(
                unpackedItemFallback = { with(runtime.host) { ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.UNPACK_FALLBACK_ITEM) } },
                unpackedObjectFallback = { with(runtime.host) { ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.UNPACK_FALLBACK_OBJECT) } },
                itemFallback = { with(runtime.host) { ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.NOTECARD_ASSET_TYPE_ITEM) } },
            ),
            onUnpackSucceeded = {
                with(runtime.host) {
                    playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
                }
            },
        )
    }
}
