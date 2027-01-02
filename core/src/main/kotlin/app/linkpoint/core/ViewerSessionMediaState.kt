package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectMediaPlayback.ParcelVideoFrameEvent
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Reactive snapshot of an observed object's Shared Media state for UI sheets.
 */
data class ObservedObjectMediaState(
    val obj: SimObject?,
    val impl: MediaImplState?,
    val properties: ObjectPropertiesInfo?,
    val isOwner: Boolean,
    val isGroupMember: Boolean,
)

/** Cohesive internal media state holder owned by [ViewerSession]. */
internal class ViewerSessionMediaState {
    val voiceRegionEntryGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    val _soundEvents = MutableSharedFlow<app.linkpoint.core.audio.SoundEvent>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val _parcelMedia = MutableStateFlow<ParcelMedia?>(null)
    val _mediaPlayback = MutableStateFlow(MediaPlayback())
    val _activeVoiceChannelLabel = MutableStateFlow<String?>(null)

    @Volatile
    var pendingOutgoingVoiceCall: PendingOutgoingVoiceCall? = null
    val _voiceProcessingSettings = MutableStateFlow(app.linkpoint.core.voice.VoiceProcessingSettings.DEFAULT)

    /** In-flight ObjectMedia fetches, by full id, so one object is never fetched twice at once. */
    val mediaFetchJobs = ConcurrentHashMap<UUID, Job>()

    /** Tail ObjectMediaNavigate POST job per object full id so rapid navigations post in FIFO order. */
    val mediaNavigateJobs = ConcurrentHashMap<UUID, Job>()

    /** Failed-fetch cooldown per object, so a dead cap does not retry on every object batch. */
    val mediaFetchCooldownUntil = ConcurrentHashMap<UUID, Long>()

    /** Playback impls, one per (object full id, face index) with media (design §6, Phase 5 playback). */
    val mediaImpls = ConcurrentHashMap<Pair<UUID, Int>, MediaImplState>()
    val _mediaImplRevision = MutableStateFlow(0L)
    val mediaImplRevision: StateFlow<Long> = _mediaImplRevision.asStateFlow()

    /** Decoded media frames waiting for the render thread to upload (bounded by count and RGBA byte budget, drop-oldest). */
    val mediaFrameQueueLock = Any()
    val mediaFrameQueue = ArrayDeque<MediaFrameEvent>()
    var mediaFrameQueueBytes: Long = 0L

    /** Decoded parcel video frames keyed by ParcelMedia.mediaId waiting for the render thread to upload. */
    val parcelVideoFrameQueueLock = Any()
    val parcelVideoFrameQueue = ArrayDeque<ParcelVideoFrameEvent>()
    var parcelVideoFrameQueueBytes: Long = 0L
    val pendingParcelVideoEvictions = LinkedHashSet<UUID>()

    @Volatile var voiceRegionEntryJob: Job? = null

    /**
     * GenericStreamingMessage dispatch (design §6, step 3a; llviewergenericmessage.cpp
     * L97–111): only method 0x4175 is handled — its LLSD Notation payload applies
     * per-face material overrides into the scene store. Any other method gets a
     * once-only warning, recorded in [unknownStreamingMethods] (core has no log sink,
     * so the set is the record). A malformed 0x4175 payload is dropped and nothing
     * is applied, matching the viewer's malformed handling.
     */
    val unknownStreamingMethods = mutableSetOf<Int>()
    val immediateAgentUpdateWake = AtomicBoolean(false)
    val lastFetchedMediaVersion = ConcurrentHashMap<UUID, app.linkpoint.core.scene.MediaVersion>()
}

internal val ViewerSession.voiceRegionEntryGeneration get() = mediaState.voiceRegionEntryGeneration
internal val ViewerSession._soundEvents get() = mediaState._soundEvents
internal val ViewerSession._activeVoiceChannelLabel get() = mediaState._activeVoiceChannelLabel
internal var ViewerSession.pendingOutgoingVoiceCall: PendingOutgoingVoiceCall?
    get() = mediaState.pendingOutgoingVoiceCall
    set(value) {
        mediaState.pendingOutgoingVoiceCall = value
    }
internal val ViewerSession._voiceProcessingSettings get() = mediaState._voiceProcessingSettings
internal val ViewerSession.mediaFetchCooldownUntil get() = mediaState.mediaFetchCooldownUntil
internal val ViewerSession.mediaImpls get() = mediaState.mediaImpls
internal val ViewerSession._mediaImplRevision get() = mediaState._mediaImplRevision
internal fun ViewerSession.bumpMediaImplRevision() {
    _mediaImplRevision.update { it + 1L }
}
internal val ViewerSession.mediaFrameQueueLock get() = mediaState.mediaFrameQueueLock
internal val ViewerSession.mediaFrameQueue get() = mediaState.mediaFrameQueue
internal var ViewerSession.mediaFrameQueueBytes: Long
    get() = mediaState.mediaFrameQueueBytes
    set(value) {
        mediaState.mediaFrameQueueBytes = value
    }
internal val ViewerSession.parcelVideoFrameQueueLock get() = mediaState.parcelVideoFrameQueueLock
internal val ViewerSession.parcelVideoFrameQueue get() = mediaState.parcelVideoFrameQueue
internal var ViewerSession.parcelVideoFrameQueueBytes: Long
    get() = mediaState.parcelVideoFrameQueueBytes
    set(value) {
        mediaState.parcelVideoFrameQueueBytes = value
    }
internal val ViewerSession.pendingParcelVideoEvictions get() = mediaState.pendingParcelVideoEvictions
internal var ViewerSession.voiceRegionEntryJob: Job?
    get() = mediaState.voiceRegionEntryJob
    set(value) {
        mediaState.voiceRegionEntryJob = value
    }
internal val ViewerSession.unknownStreamingMethods get() = mediaState.unknownStreamingMethods
internal val ViewerSession.immediateAgentUpdateWake get() = mediaState.immediateAgentUpdateWake
internal val ViewerSession.lastFetchedMediaVersion get() = mediaState.lastFetchedMediaVersion
