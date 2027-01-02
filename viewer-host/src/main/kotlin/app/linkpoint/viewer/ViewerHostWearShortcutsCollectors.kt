package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionPublisher
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import app.linkpoint.viewer.wear.WearOpaqueImTokenStore
import app.linkpoint.viewer.wear.WearOutfitSwitchStatusStore
import app.linkpoint.viewer.wear.WearPresencePublisher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
internal fun ViewerHost.wireWearAndShortcutCollectors() {
    registerWearCompanionSnapshotProviders()
    // Push throttled SessionPresenceSnapshot updates from ViewerService to the Glance widget
    // and Quick Settings tiles whenever region, online friends, unread IMs, voice, or away state changes.
    scope.launch {
        val corePresenceFlow = kotlinx.coroutines.flow.combine(
            session.state,
            session.region,
            session.friends,
            session.chatUnreadState,
        ) { state, region, friends, unread ->
            PresenceCoreState(
                connectionState = state,
                regionName = region?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName,
                onlineFriendsCount = friends.count { it.online == true },
                unreadImCount = unread.messagesTotal,
            )
        }
        val controlsFlow = kotlinx.coroutines.flow.combine(
            session.voice.state,
            session.voice.voiceContinuityActive,
            session.voice.microphoneMuted,
            session.presenceConfig,
        ) { voiceState, voiceContinuityActive, micMuted, presenceCfg ->
            PresenceControlsState(
                voiceActive = voiceState == VoiceSessionState.CONNECTED ||
                    voiceState == VoiceSessionState.CONNECTING ||
                    voiceContinuityActive,
                voiceMuted = micMuted,
                presenceStatus = presenceCfg.status,
            )
        }
        val privacyPolicyFlow = kotlinx.coroutines.flow.combine(
            privacyShieldState.map { it.isActive }.distinctUntilChanged(),
            rlvaEnabled,
            session.rlvaRestrictions,
        ) { shieldActive, rlvaOn, _ ->
            PrivacyShieldPolicy.resolveNotificationPrivacy(
                privacyShieldActive = shieldActive,
                canShowNames = !rlvaOn || session.rlva.canShowNames(),
                canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
            )
        }.distinctUntilChanged()
        kotlinx.coroutines.flow.combine(corePresenceFlow, controlsFlow, privacyPolicyFlow) { core, controls, privacyPolicy ->
            Triple(core, controls, privacyPolicy)
        }.collect { (core, controls, privacyPolicy) ->
            val _ = ViewerService.publishPresenceSnapshot(
                context = app,
                connectionState = core.connectionState,
                regionName = core.regionName,
                onlineFriendsCount = core.onlineFriendsCount,
                unreadImCount = core.unreadImCount,
                voiceActive = controls.voiceActive,
                voiceMuted = controls.voiceMuted,
                presenceStatus = controls.presenceStatus,
                privacyPolicy = privacyPolicy,
            )
        }
    }
    val wearPrivacyPolicyFlow = kotlinx.coroutines.flow.combine(
        privacyShieldState.map { it.isActive }.distinctUntilChanged(),
        rlvaEnabled,
        session.rlvaRestrictions,
        canShowNearby,
    ) { shieldActive, rlvaOn, _, showNearby ->
        WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = shieldActive,
            canShowNames = !rlvaOn || session.rlva.canShowNames(),
            canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
            canShowNearby = showNearby,
            canOpenInventory = !rlvaOn || session.rlva.canOpenInventory(),
            canReceiveChat = !rlvaOn || session.rlva.canReceiveChat(),
        )
    }.distinctUntilChanged()
    scope.launch {
        session.state.collect { state ->
            if (state == ConnectionState.CONNECTED) {
                val _ = WearPresencePublisher.ensureWatchConnectedOrProbe(app)
            } else {
                WearOpaqueImTokenStore.invalidateAll()
            }
        }
    }
    scope.launch {
        combine(session.state, wearPrivacyPolicyFlow) { state, policy ->
            state == ConnectionState.CONNECTED && !policy.privacyShieldActive && policy.hideNames
        }.distinctUntilChanged().collect { shouldHoldTokens ->
            if (!shouldHoldTokens) {
                WearOpaqueImTokenStore.invalidateAll()
            }
        }
    }
    val wearLocationContextFlow = combine(
        session.region,
        session.parcel,
    ) { region, parcel ->
        val regionName = region?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName
        val parcelName = parcel?.name?.takeIf { it.isNotBlank() }
        regionName to parcelName
    }.distinctUntilChanged()
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    session.chat,
                    session.unreadImCounts,
                    wearPrivacyPolicyFlow,
                    wearLocationContextFlow,
                ) { state, chat, unreadCounts, privacyPolicy, (regionName, parcelName) ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastPrivacyPolicy = privacyPolicy
                    val snapshot = WearCompanionSnapshotMapper.mapUnreadIms(
                        connectionState = state,
                        chatEntries = chat,
                        unreadImCounts = unreadCounts,
                        knownNameLookup = { id -> session.knownName(id) },
                        privacyPolicy = privacyPolicy,
                        regionName = regionName,
                        parcelName = parcelName,
                    )
                    snapshot to (privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishUnreadIms(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    visibleNearby,
                    wearPrivacyPolicyFlow,
                ) { state, nearby, privacyPolicy ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastPrivacyPolicy = privacyPolicy
                    val snapshot = WearCompanionSnapshotMapper.mapNearbyRadar(
                        connectionState = state,
                        nearby = nearby,
                        knownNameLookup = { id -> session.knownName(id) },
                        privacyPolicy = privacyPolicy,
                    )
                    snapshot to (privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishNearbyRadar(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastLanguageTag: String? = null
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    allRoutines,
                    quickRoutineStatus,
                    appLanguageTag,
                    wearPrivacyPolicyFlow,
                ) { state, routines, status, languageTag, privacyPolicy ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val localeChanged = lastLanguageTag != null && lastLanguageTag != languageTag
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastLanguageTag = languageTag
                    lastPrivacyPolicy = privacyPolicy
                    val localizedContext = resolveLocalizedContext(
                        languageTag = languageTag,
                        forceTarget = localeChanged,
                    )
                    val snapshot = WearCompanionSnapshotMapper.mapRoutines(
                        connectionState = state,
                        routines = routines,
                        status = status,
                        context = localizedContext,
                        privacyPolicy = privacyPolicy,
                    )
                    snapshot to (localeChanged || privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishRoutinesState(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    session.offers,
                    wearPrivacyPolicyFlow,
                ) { state, offers, privacyPolicy ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastPrivacyPolicy = privacyPolicy
                    val snapshot = WearCompanionSnapshotMapper.mapPendingOffers(
                        connectionState = state,
                        offers = offers,
                        privacyPolicy = privacyPolicy,
                    )
                    snapshot to (privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishPendingOffers(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    session.outfitsInventorySnapshot,
                    wearPrivacyPolicyFlow,
                    session.isOutfitMutationBusy,
                    session.activeOutfitOperationFolderId,
                ) { state, outfits, privacyPolicy, isOutfitMutationBusy, activeOutfitOperationFolderId ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastPrivacyPolicy = privacyPolicy
                    if (state != ConnectionState.CONNECTED ||
                        privacyPolicy.privacyShieldActive ||
                        privacyPolicy.hideInventory
                    ) {
                        WearOutfitSwitchStatusStore.clear()
                    } else if (isOutfitMutationBusy) {
                        WearOutfitSwitchStatusStore.clearTerminal()
                    }
                    val snapshot = WearCompanionSnapshotMapper.mapSavedOutfits(
                        connectionState = state,
                        snapshot = outfits,
                        privacyPolicy = privacyPolicy,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        activeOutfitOperationFolderId = activeOutfitOperationFolderId,
                        switchStatus = WearOutfitSwitchStatusStore.current(),
                    )
                    snapshot to (privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishSavedOutfits(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    session.chat,
                    wearPrivacyPolicyFlow,
                    wearLocationContextFlow,
                ) { state, chat, privacyPolicy, (regionName, parcelName) ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastPrivacyPolicy = privacyPolicy
                    val snapshot = WearCompanionSnapshotMapper.mapLocalChat(
                        connectionState = state,
                        chatEntries = chat,
                        knownNameLookup = { id -> session.knownName(id) },
                        privacyPolicy = privacyPolicy,
                        regionName = regionName,
                        parcelName = parcelName,
                    )
                    snapshot to (privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishLocalChat(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    scope.launch {
        WearPresencePublisher.watchConnected.flatMapLatest { connected ->
            if (!connected) {
                emptyFlow()
            } else {
                var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
                var lastConnected: Boolean? = null
                combine(
                    session.state,
                    session.activeGestures,
                    wearPrivacyPolicyFlow,
                ) { state, gestures, privacyPolicy ->
                    val connectionTransition = isWearConnectionTransition(lastConnected, state)
                    lastConnected = state == ConnectionState.CONNECTED
                    val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                    lastPrivacyPolicy = privacyPolicy
                    val snapshot = WearCompanionSnapshotMapper.mapActiveGestures(
                        connectionState = state,
                        activeGestures = gestures,
                        privacyPolicy = privacyPolicy,
                    )
                    snapshot to (privacyChanged || connectionTransition)
                }
            }
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishActiveGestures(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
                alreadyNormalized = true,
            )
        }
    }
    // Keep Android dynamic launcher shortcuts (most recent saved account + top favorite landmark)
    // and Google Assistant App Actions shortcuts synchronized whenever savedAccounts,
    // favoriteLandmarks, allRoutines, appLanguageTag, or voiceShortcutsSyncEnabled change.
    scope.launch {
        kotlinx.coroutines.flow.combine(
            savedAccounts,
            session.favoriteLandmarks,
            allRoutines,
            appLanguageTag,
            voiceShortcutsSyncEnabled,
        ) { accounts, landmarks, routines, _, syncEnabled ->
            VoiceShortcutsCollectorState(
                accounts = accounts,
                landmarks = landmarks,
                routines = routines,
                syncEnabled = syncEnabled,
            )
        }.collect { state ->
            try {
                val summary = LauncherShortcutPublisher.publishAssistantShortcuts(
                    context = app,
                    favoriteLandmarks = state.landmarks,
                    routines = state.routines,
                    syncEnabled = state.syncEnabled,
                )
                voiceShortcutsSyncSummary.value = summary
                LauncherShortcutPublisher.publish(app, state.accounts, state.landmarks)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val _ = bugReporter.captureException(
                    throwable = t,
                    title = "Launcher shortcut sync failed",
                )
            }
            if (state.accounts.isNotEmpty() || state.landmarks.isNotEmpty()) {
                val persistenceScope = connectedPersistenceScope()
                if (persistenceScope != null && isPersistenceScopeActive(persistenceScope)) {
                    scheduleAppSearchLandmarksSync(
                        accountScope = persistenceScope.accountKey,
                        gridKey = persistenceScope.gridKey,
                        residentName = persistenceScope.residentName,
                        persistenceScope = persistenceScope,
                    )
                } else {
                    scheduleAppSearchLandmarksSync(persistenceScope = null)
                }
            }
        }
    }
}

internal fun isWearConnectionTransition(previousConnected: Boolean?, currentState: ConnectionState): Boolean {
    val currentConnected = currentState == ConnectionState.CONNECTED
    return previousConnected != null && previousConnected != currentConnected
}

private data class VoiceShortcutsCollectorState(
    val accounts: List<app.linkpoint.viewer.data.SavedAccountProfile>,
    val landmarks: List<app.linkpoint.core.model.InventoryItem>,
    val routines: List<app.linkpoint.core.mcp.QuickRoutine>,
    val syncEnabled: Boolean,
)

internal data class PresenceCoreState(
    val connectionState: ConnectionState,
    val regionName: String?,
    val onlineFriendsCount: Int,
    val unreadImCount: Int,
)

internal data class PresenceControlsState(
    val voiceActive: Boolean,
    val voiceMuted: Boolean,
    val presenceStatus: PresenceStatus,
)

/**
 * Registers pull-on-demand snapshot providers on [WearCompanionPublisher] so `publishAllLatest`
 * (used by `RequestSync`, watch reconnect, and positive connected-node probes) always computes
 * fresh, Privacy Shield and RLVa compliant payloads even while background Wear collectors were
 * suspended during watch disconnect.
 */
fun ViewerHost.registerWearCompanionSnapshotProviders() {
    WearCompanionPublisher.unreadImsProvider = { _ ->
        WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = session.state.value,
            chatEntries = session.chat.value,
            unreadImCounts = session.unreadImCounts.value,
            knownNameLookup = { id -> session.knownName(id) },
            privacyPolicy = currentWearCompanionPrivacyPolicy(),
            regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName,
            parcelName = session.parcel.value?.name?.takeIf { it.isNotBlank() },
        )
    }
    WearCompanionPublisher.nearbyRadarProvider = { _ ->
        WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = session.state.value,
            nearby = visibleNearby.value,
            knownNameLookup = { id -> session.knownName(id) },
            privacyPolicy = currentWearCompanionPrivacyPolicy(),
        )
    }
    WearCompanionPublisher.routinesProvider = { _ ->
        val localizedContext = resolveLocalizedContext(
            languageTag = appLanguageTag.value,
            forceTarget = false,
        )
        WearCompanionSnapshotMapper.mapRoutines(
            connectionState = session.state.value,
            routines = allRoutines.value,
            status = quickRoutineStatus.value,
            context = localizedContext,
            privacyPolicy = currentWearCompanionPrivacyPolicy(),
        )
    }
    WearCompanionPublisher.pendingOffersProvider = { _ ->
        WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = session.state.value,
            offers = session.offers.value,
            privacyPolicy = currentWearCompanionPrivacyPolicy(),
        )
    }
    WearCompanionPublisher.savedOutfitsProvider = { _ ->
        val state = session.state.value
        val privacyPolicy = currentWearCompanionPrivacyPolicy()
        if (state != ConnectionState.CONNECTED ||
            privacyPolicy.privacyShieldActive ||
            privacyPolicy.hideInventory
        ) {
            WearOutfitSwitchStatusStore.clear()
        }
        WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = state,
            snapshot = session.outfitsInventorySnapshot.value,
            privacyPolicy = privacyPolicy,
            isOutfitMutationBusy = session.isOutfitMutationBusy.value,
            activeOutfitOperationFolderId = session.activeOutfitOperationFolderId.value,
            switchStatus = WearOutfitSwitchStatusStore.current(),
        )
    }
    WearCompanionPublisher.localChatProvider = { _ ->
        WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = session.state.value,
            chatEntries = session.chat.value,
            knownNameLookup = { id -> session.knownName(id) },
            privacyPolicy = currentWearCompanionPrivacyPolicy(),
            regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName,
            parcelName = session.parcel.value?.name?.takeIf { it.isNotBlank() },
        )
    }
    WearCompanionPublisher.activeGesturesProvider = { _ ->
        WearCompanionSnapshotMapper.mapActiveGestures(
            connectionState = session.state.value,
            activeGestures = session.activeGestures.value,
            privacyPolicy = currentWearCompanionPrivacyPolicy(),
        )
    }
}
