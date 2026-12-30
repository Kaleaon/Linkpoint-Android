package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.DanceBarInterval
import app.linkpoint.core.tools.DanceDeckController
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.DanceQueueItem
import app.linkpoint.core.tools.DanceSyncEffect
import app.linkpoint.core.tools.DanceSyncRole
import app.linkpoint.core.tools.DanceTransition
import app.linkpoint.core.tools.SyncedGroupDanceCoordinator
import app.linkpoint.core.tools.SyncedGroupDanceState
import app.linkpoint.viewer.audio.BeatClockSnapshot
import app.linkpoint.viewer.audio.BeatClockSource
import app.linkpoint.viewer.audio.ParcelAudioBeatProcessor
import app.linkpoint.viewer.audio.ParcelBeatHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToLong

/**
 * Cohesive delegate owning the shared [ParcelBeatHub], beat-locked [DanceDeckController],
 * and opt-in [SyncedGroupDanceCoordinator] for [ViewerHost].
 */
internal class ViewerHostDanceDeckController(
    private val sessionProvider: () -> ViewerSession,
    private val hapticsController: ViewerHostHapticsController,
    private val selfDisplayNameProvider: () -> String,
) : DanceDeckFacade {
    private val stateLock = Any()
    private val deck = DanceDeckController()
    private val syncCoordinator = SyncedGroupDanceCoordinator()

    private val _danceDeckState = MutableStateFlow(deck.currentState())
    override val danceDeckState: StateFlow<DanceDeckState> = _danceDeckState.asStateFlow()

    private val _syncedGroupDanceState = MutableStateFlow(syncCoordinator.currentState())
    override val syncedGroupDanceState: StateFlow<SyncedGroupDanceState> = _syncedGroupDanceState.asStateFlow()

    @Volatile
    private var danceDeckBeatDemandActive: Boolean = false

    @Volatile
    private var danceDeckVisible: Boolean = false

    private var scopeRef: CoroutineScope? = null
    private var manualTickerJob: Job? = null
    private var lastProcessedChatEntryId: Long = 0L
    private var chatCursorEpoch: Long = 0L

    /** Shared parcel beat hub serving both music beat haptics and the Dance Deck. */
    val parcelBeatHub: ParcelBeatHub = ParcelBeatHub(
        isHapticsDemandActive = { hapticsController.isMusicBeatDispatchAllowed() },
        isDanceDeckDemandActive = { danceDeckBeatDemandActive || danceDeckVisible },
        onHapticsBeat = { strength -> hapticsController.dispatchMusicBeatPulse(strength) },
        onDanceBeatTick = { _, _, bpm, _, _ ->
            handleBeatTick(bpm = bpm)
        },
    )

    val parcelAudioBeatProcessor: ParcelAudioBeatProcessor
        get() = parcelBeatHub.parcelAudioBeatProcessor

    val beatClock: StateFlow<BeatClockSnapshot>
        get() = parcelBeatHub.clockState

    fun attachObservers(scope: CoroutineScope, session: ViewerSession) {
        scopeRef = scope
        scope.launch {
            session.chat.collect { entries ->
                if (entries.isEmpty()) return@collect
                var selfId: UUID? = null
                var parcelId: String? = null
                var resolvedContext = false
                val (startCursor, startEpoch) = synchronized(stateLock) {
                    lastProcessedChatEntryId to chatCursorEpoch
                }
                val updatedCursor = entries.forEachNewLiveChatEntry(startCursor) { entry ->
                    if (entry.kind == ChatKind.IM && !entry.outgoing && SyncedGroupDanceCoordinator.isDanceSyncPayload(entry.text)) {
                        val fromId = entry.fromId ?: return@forEachNewLiveChatEntry
                        if (!resolvedContext) {
                            selfId = session.selfId
                            parcelId = currentParcelScopeKey(session)
                            resolvedContext = true
                        }
                        val effect = synchronized(stateLock) {
                            syncCoordinator.onIncomingMessage(
                                fromAgentId = fromId,
                                fromName = entry.fromName,
                                messageText = entry.text,
                                currentParcelId = parcelId,
                                selfId = selfId,
                            )
                        }
                        if (effect != null) {
                            applySyncEffect(effect)
                        }
                    }
                }
                synchronized(stateLock) {
                    if (chatCursorEpoch == startEpoch) {
                        lastProcessedChatEntryId = updatedCursor
                    }
                }
            }
        }
        scope.launch {
            session.state.collect { connState ->
                if (connState != ConnectionState.CONNECTED) {
                    onDisconnected()
                }
            }
        }
    }

    /** Marks whether the Dance Deck tab is currently visible so live BPM detection activates while open. */
    override fun setDanceDeckVisible(visible: Boolean) {
        danceDeckVisible = visible
    }

    fun onMusicPlaybackInactive() {
        hapticsController.onMusicPlaybackInactive()
        parcelBeatHub.onPlaybackInactive()
    }

    override fun addDance(item: InventoryItem) {
        val assetId = item.assetId ?: item.id
        val entry = DanceQueueItem(
            itemId = item.id,
            assetId = assetId,
            name = item.name.ifBlank { "Dance" },
        )
        val transition = synchronized(stateLock) { deck.addDance(entry) }
        applyDeckTransition(transition)
    }

    override fun removeDance(assetId: UUID) {
        val transition = synchronized(stateLock) { deck.removeDance(assetId) }
        applyDeckTransition(transition)
    }

    override fun moveDance(fromIndex: Int, toIndex: Int) {
        val transition = synchronized(stateLock) { deck.moveDance(fromIndex, toIndex) }
        applyDeckTransition(transition)
    }

    override fun setBarInterval(interval: DanceBarInterval) {
        val transition = synchronized(stateLock) { deck.setBarInterval(interval) }
        applyDeckTransition(transition)
    }

    override fun playDanceNow(assetId: UUID) {
        val transition = synchronized(stateLock) { deck.selectDanceNow(assetId) }
        applyDeckTransition(transition, broadcastIfHost = true)
    }

    override fun togglePlayback() {
        val transition = synchronized(stateLock) {
            val cur = deck.currentState()
            when {
                !cur.isPlaying -> deck.start()
                cur.isPaused -> deck.resume()
                else -> deck.pause()
            }
        }
        applyDeckTransition(transition, broadcastIfHost = true)
    }

    fun setPlaying(playing: Boolean) {
        val transition = synchronized(stateLock) {
            if (playing) deck.start() else deck.stop()
        }
        applyDeckTransition(transition, broadcastIfHost = playing)
    }

    override fun recordTapTempo() {
        val snap = parcelBeatHub.recordTapTempo()
        refreshManualTicker(snap)
    }

    override fun clearManualTempo() {
        val snap = parcelBeatHub.clearManualTempo()
        refreshManualTicker(snap)
    }

    override fun startSyncedGroupDance() {
        val session = sessionProvider()
        val selfId = session.selfId ?: Messages.NULL_UUID
        val parcelId = currentParcelScopeKey(session)
        val bpm = parcelBeatHub.clockState.value.bpm
        val effect = synchronized(stateLock) {
            val interval = deck.currentState().barInterval
            syncCoordinator.startHosting(
                selfId = selfId,
                selfName = selfDisplayNameProvider(),
                parcelId = parcelId,
                bpm = bpm,
                interval = interval,
            )
        }
        applySyncEffect(effect)
    }

    override fun inviteNearbyToSyncedDance(peerId: UUID, peerName: String) {
        val session = sessionProvider()
        val selfId = session.selfId ?: Messages.NULL_UUID
        val effect = synchronized(stateLock) {
            val curDeck = deck.currentState()
            syncCoordinator.invitePeer(
                peerId = peerId,
                peerName = peerName,
                selfId = selfId,
                currentDanceIndex = curDeck.activeIndex.coerceAtLeast(0),
                currentDanceAssetId = curDeck.activePlayingAssetId,
                currentDanceName = curDeck.activePlayingName.orEmpty(),
            )
        }
        applySyncEffect(effect)
    }

    override fun acceptSyncedDanceInvite() {
        val session = sessionProvider()
        val selfId = session.selfId ?: Messages.NULL_UUID
        val effect = synchronized(stateLock) {
            syncCoordinator.acceptPendingInvite(
                selfId = selfId,
                selfName = selfDisplayNameProvider(),
            )
        }
        applySyncEffect(effect)
    }

    override fun declineSyncedDanceInvite() {
        val effect = synchronized(stateLock) {
            syncCoordinator.declinePendingInvite()
        }
        applySyncEffect(effect)
    }

    override fun leaveSyncedGroupDance() {
        val session = sessionProvider()
        val selfId = session.selfId ?: Messages.NULL_UUID
        val effect = synchronized(stateLock) {
            syncCoordinator.leaveSession(selfId = selfId)
        }
        applySyncEffect(effect)
    }

    private fun handleBeatTick(bpm: Float) {
        val transition = synchronized(stateLock) {
            val syncRole = syncCoordinator.currentState().role
            if (syncRole == DanceSyncRole.MEMBER) {
                // Members follow host SYNC packets, falling back to solo if host leaves.
                return
            }
            deck.onBeatTick()
        }
        applyDeckTransition(transition, broadcastIfHost = transition.switchedDance, bpmOverride = bpm)
    }

    private fun applyDeckTransition(
        transition: DanceTransition,
        broadcastIfHost: Boolean = false,
        bpmOverride: Float? = null,
    ) {
        _danceDeckState.value = transition.state
        danceDeckBeatDemandActive = transition.state.isActivelyTrackingBeats
        refreshManualTicker(parcelBeatHub.clockState.value)

        val session = sessionProvider()
        if (transition.animationUpdates.isNotEmpty() && session.state.value == ConnectionState.CONNECTED) {
            session.sendAnimations(transition.animationUpdates)
        }

        if (broadcastIfHost && transition.state.isPlaying) {
            val selfId = session.selfId ?: Messages.NULL_UUID
            val bpm = bpmOverride ?: parcelBeatHub.clockState.value.bpm
            val effect = synchronized(stateLock) {
                if (syncCoordinator.currentState().role == DanceSyncRole.HOST) {
                    syncCoordinator.broadcastBarTransition(
                        selfId = selfId,
                        bpm = bpm,
                        interval = transition.state.barInterval,
                        danceIndex = transition.state.activeIndex.coerceAtLeast(0),
                        danceAssetId = transition.state.activePlayingAssetId,
                        danceName = transition.state.activePlayingName.orEmpty(),
                    )
                } else {
                    null
                }
            }
            if (effect != null) {
                applySyncEffect(effect)
            }
        }
    }

    private fun applySyncEffect(effect: DanceSyncEffect) {
        _syncedGroupDanceState.value = effect.state
        val session = sessionProvider()
        if (session.state.value == ConnectionState.CONNECTED) {
            for (msg in effect.outboundMessages) {
                session.sendInstantMessage(
                    toId = msg.toAgentId,
                    text = msg.payload,
                    peerName = msg.toDisplayName,
                )
            }
        }
        if (effect.applySyncedDanceIndex != null || effect.applySyncedDanceAssetId != null) {
            val deckTransition = synchronized(stateLock) {
                deck.applySyncedTransition(
                    targetAssetId = effect.applySyncedDanceAssetId,
                    targetIndex = effect.applySyncedDanceIndex ?: 0,
                    interval = effect.applySyncedInterval ?: deck.currentState().barInterval,
                )
            }
            applyDeckTransition(deckTransition, broadcastIfHost = false)
        }
    }

    /**
     * Resets all account- and session-scoped Dance Deck queue, sync coordinator, manual tempo
     * ticker, and chat sync cursor state on session teardown, grid switch, or account removal.
     */
    fun reset() {
        val (deckState, syncState) = synchronized(stateLock) {
            manualTickerJob?.cancel()
            manualTickerJob = null
            danceDeckBeatDemandActive = false
            lastProcessedChatEntryId = 0L
            chatCursorEpoch += 1L
            val deckTransition = deck.reset()
            val syncEffect = syncCoordinator.leaveSession(
                selfId = sessionProvider().selfId ?: Messages.NULL_UUID,
            )
            deckTransition.state to syncEffect.state
        }
        _danceDeckState.value = deckState
        _syncedGroupDanceState.value = syncState
        parcelBeatHub.onPlaybackInactive()
    }

    private fun refreshManualTicker(clockSnapshot: BeatClockSnapshot) {
        synchronized(stateLock) {
            val shouldRun = danceDeckBeatDemandActive &&
                clockSnapshot.source == BeatClockSource.MANUAL_TAP &&
                clockSnapshot.hasTempo
            if (!shouldRun) {
                manualTickerJob?.cancel()
                manualTickerJob = null
                return
            }
            val scope = scopeRef ?: return
            if (manualTickerJob?.isActive == true) return
            manualTickerJob = scope.launch {
                while (isActive) {
                    val snap = parcelBeatHub.clockState.value
                    if (!danceDeckBeatDemandActive || snap.source != BeatClockSource.MANUAL_TAP || !snap.hasTempo) {
                        break
                    }
                    val intervalMs = (60_000f / snap.bpm).roundToLong().coerceIn(333L, 1_000L)
                    delay(intervalMs)
                    if (!danceDeckBeatDemandActive) break
                    val _ = parcelBeatHub.advanceManualBeatTick()
                }
            }
        }
    }

    private fun onDisconnected() {
        val (deckState, syncState) = synchronized(stateLock) {
            manualTickerJob?.cancel()
            manualTickerJob = null
            danceDeckBeatDemandActive = false
            val deckTransition = deck.stop()
            val syncEffect = syncCoordinator.leaveSession(
                selfId = sessionProvider().selfId ?: Messages.NULL_UUID,
            )
            deckTransition.state to syncEffect.state
        }
        _danceDeckState.value = deckState
        _syncedGroupDanceState.value = syncState
        parcelBeatHub.onPlaybackInactive()
    }

    private fun currentParcelScopeKey(session: ViewerSession): String {
        val regionHandle = session.region.value?.handle ?: 0L
        val parcelLocalId = session.parcel.value?.localId ?: 0
        return if (regionHandle == 0L && parcelLocalId == 0) "" else "$regionHandle:$parcelLocalId"
    }
}
