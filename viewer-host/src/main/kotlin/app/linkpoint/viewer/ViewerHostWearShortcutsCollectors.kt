package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionPublisher
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun ViewerHost.wireWearAndShortcutCollectors() {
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
    ) { shieldActive, rlvaOn, _ ->
        WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = shieldActive,
            canShowNames = !rlvaOn || session.rlva.canShowNames(),
            canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
        )
    }.distinctUntilChanged()
    scope.launch {
        var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
        kotlinx.coroutines.flow.combine(
            session.state,
            session.chat,
            session.unreadImCounts,
            wearPrivacyPolicyFlow,
        ) { state, chat, unreadCounts, privacyPolicy ->
            val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
            lastPrivacyPolicy = privacyPolicy
            val snapshot = WearCompanionSnapshotMapper.mapUnreadIms(
                connectionState = state,
                chatEntries = chat,
                unreadImCounts = unreadCounts,
                knownNameLookup = { id -> session.knownName(id) },
                privacyPolicy = privacyPolicy,
            )
            snapshot to privacyChanged
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishUnreadIms(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
            )
        }
    }
    scope.launch {
        var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
        kotlinx.coroutines.flow.combine(
            session.state,
            session.nearby,
            wearPrivacyPolicyFlow,
        ) { state, nearby, privacyPolicy ->
            val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
            lastPrivacyPolicy = privacyPolicy
            val snapshot = WearCompanionSnapshotMapper.mapNearbyRadar(
                connectionState = state,
                nearby = nearby,
                knownNameLookup = { id -> session.knownName(id) },
                privacyPolicy = privacyPolicy,
            )
            snapshot to privacyChanged
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishNearbyRadar(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
            )
        }
    }
    scope.launch {
        var lastLanguageTag: String? = null
        kotlinx.coroutines.flow.combine(
            session.state,
            allRoutines,
            quickRoutineStatus,
            appLanguageTag,
        ) { state, routines, status, languageTag ->
            val localeChanged = lastLanguageTag != null && lastLanguageTag != languageTag
            lastLanguageTag = languageTag
            val localizedContext = resolveLocalizedContext(
                languageTag = languageTag,
                forceTarget = localeChanged,
            )
            val snapshot = WearCompanionSnapshotMapper.mapRoutines(
                connectionState = state,
                routines = routines,
                status = status,
                context = localizedContext,
            )
            snapshot to localeChanged
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishRoutinesState(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
            )
        }
    }
    scope.launch {
        var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
        kotlinx.coroutines.flow.combine(
            session.state,
            session.offers,
            wearPrivacyPolicyFlow,
        ) { state, offers, privacyPolicy ->
            val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
            lastPrivacyPolicy = privacyPolicy
            val snapshot = WearCompanionSnapshotMapper.mapPendingOffers(
                connectionState = state,
                offers = offers,
                privacyPolicy = privacyPolicy,
            )
            snapshot to privacyChanged
        }.collect { (snapshot, forceImmediate) ->
            val _ = WearCompanionPublisher.publishPendingOffers(
                context = app,
                snapshot = snapshot,
                forceImmediate = forceImmediate,
            )
        }
    }
    scope.launch {
        kotlinx.coroutines.flow.combine(
            session.state,
            session.outfitsInventorySnapshot,
        ) { state, outfits ->
            WearCompanionSnapshotMapper.mapSavedOutfits(
                connectionState = state,
                snapshot = outfits,
            )
        }.collect { snapshot ->
            val _ = WearCompanionPublisher.publishSavedOutfits(app, snapshot)
        }
    }
    // Keep Android dynamic launcher shortcuts (most recent saved account + top favorite landmark)
    // synchronized whenever savedAccounts, favoriteLandmarks, or appLanguageTag change.
    scope.launch {
        kotlinx.coroutines.flow.combine(
            savedAccounts,
            session.favoriteLandmarks,
            appLanguageTag,
        ) { accounts, landmarks, _ ->
            accounts to landmarks
        }.collect { (accounts, landmarks) ->
            try {
                LauncherShortcutPublisher.publish(app, accounts, landmarks)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val _ = bugReporter.captureException(
                    throwable = t,
                    title = "Launcher shortcut sync failed",
                )
            }
            if (accounts.isNotEmpty() || landmarks.isNotEmpty()) {
                scheduleAppSearchLandmarksSync()
            }
        }
    }
}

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
