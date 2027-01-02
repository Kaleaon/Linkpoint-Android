package app.linkpoint.core.audio

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundFlags
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Plays sound channels. [channel] numbers are chosen by [SoundScene]; the backend reports a finished one-shot with [SoundScene.onChannelFinished]. */
interface SoundBackend {
    fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float)

    /**
     * Starts a channel with an explicit [nonSpatial] hint (true for worn local HUD sounds that
     * bypass 3D attenuation, binaural HRTF filtering, and OS Spatializer routing). Defaults to
     * delegating to the 5-argument [play] for backward compatibility with stereo-only backends.
     */
    fun play(
        channel: Int,
        soundId: UUID,
        loop: Boolean,
        left: Float,
        right: Float,
        nonSpatial: Boolean,
    ) = play(channel, soundId, loop, left, right)

    fun setVolume(channel: Int, left: Float, right: Float)
    fun stop(channel: Int)

    /**
     * Optional: updates whether an active [channel] loops. Returns `true` if the backend accepted
     * the loop-state change (so a previously looping channel finishes at the end of its current
     * cycle and reports [SoundScene.onChannelFinished]), or `false` if unsupported.
     */
    fun setLoop(channel: Int, loop: Boolean): Boolean = false

    /**
     * Optional: registers a [listener] invoked (on any thread) when a looping channel wraps from
     * the end of its buffer back to the beginning. Returns `true` if the backend actively reports
     * loop wraps, or `false` if unsupported (so [SoundScene] falls back to releasing pending sync
     * slaves when a master channel starts).
     */
    fun setOnLoopWrapped(listener: (Int) -> Unit): Boolean = false

    /**
     * Optional 3D listener pose update (region coordinates, Second Life Z-up).
     * Software binaural HRTF and spatializer backends override this to transform 3D sources into ear space.
     */
    fun setListenerPose(listener: Listener) = Unit

    /**
     * Optional environmental acoustics snapshot (underwater submersion, indoor enclosure, room size,
     * and weather precipitation intensity). Default is a no-op for stereo-only backends.
     */
    fun setAcousticEnvironment(environment: AcousticEnvironmentState) = Unit

    /** Optional: receives per-channel 3D world and listener-relative coordinates plus attenuated gain. */
    fun setChannelSpatial(channel: Int, spatial: ChannelSpatialState) = Unit

    /**
     * Optional 3D source pose update for a channel (world position, attenuated scalar gain,
     * distance, and listener-relative azimuth/elevation). Default is a no-op for stereo-only backends.
     */
    fun setSourcePose(channel: Int, pose: SpatialSourcePose) = Unit

    /** Optional: suspends backend playback, sensors, and render threads during background pause. */
    fun suspend() = Unit

    /** Optional: resumes backend after a prior [suspend]. */
    fun resume() = Unit
}

/** Where sound data comes from. [request] must be cheap to call repeatedly (it is called every tick for sounds not yet ready). */
interface SoundAssets {
    /** Requests [soundId]; returns whether a fetch entry exists or was created for it. */
    fun request(soundId: UUID): Boolean
    fun isReady(soundId: UUID): Boolean
}

/** Snapshot of an actively playing or telemetry-tracked 3D sound source for UI diagnostics, radar, and 1-tap object muting. */
data class ActiveSoundInfo(
    val objectId: UUID?,
    val ownerId: UUID?,
    val soundId: UUID,
    val label: String,
    val distanceMeters: Float,
    val loudness: Float,
    val looping: Boolean,
    val azimuthRad: Float = 0f,
    val elevationRad: Float = 0f,
    val sourceCategory: SoundSourceCategory = SoundSourceCategory.OBJECT,
    val nonSpatial: Boolean = false,
) {
    /** Stable session-scoped mixer key: emitter [objectId] when attached to an object, falling back to [soundId]. */
    val sourceKey: UUID get() = objectId?.takeIf { it != NULL_UUID } ?: soundId

    private companion object {
        private val NULL_UUID = UUID(0L, 0L)
    }
}

/**
 * Immutable snapshot of session-scoped per-source 3D audio overrides (local client only; never sent
 * to the simulator mute list).
 */
data class SoundSourceOverrides(
    val gains: Map<UUID, Float> = emptyMap(),
    val muted: Set<UUID> = emptySet(),
) {
    /** Effective gain multiplier in `0f..1f` for [sourceKey] (defaults to `1f`). */
    fun gainFor(sourceKey: UUID): Float = gains[sourceKey] ?: 1f

    /** Whether [sourceKey] is currently silenced by a local session mute. */
    fun isMuted(sourceKey: UUID): Boolean = sourceKey in muted

    /** True when at least one per-source gain adjustment or session mute override is active. */
    val hasOverrides: Boolean get() = gains.isNotEmpty() || muted.isNotEmpty()
}

/** High-level emitter category for Sound Explorer filtering. */
enum class SoundSourceCategory {
    AVATAR,
    OBJECT,
}

/** Source filter applied in Sound Explorer. */
enum class SoundExplorerFilter {
    ALL,
    AVATARS,
    OBJECTS,
}

/**
 * Recorded entry in [SoundScene]'s bounded rolling history log, retained after playback ends so
 * residents can inspect, preview locally, locate, or blacklist brief one-shot sounds.
 */
data class SoundHistoryEntry(
    val id: Long,
    val soundId: UUID,
    val objectId: UUID?,
    val ownerId: UUID?,
    val label: String,
    val sourceCategory: SoundSourceCategory,
    val worldPosition: Vec3,
    val distanceMeters: Float,
    val looping: Boolean,
    val active: Boolean,
    val timestampMs: Long,
)

/**
 * Applies source category filtering and optional repeated-asset deduplication (keeping the newest
 * entry per [SoundHistoryEntry.soundId] while preserving active status if any matching instance is
 * currently playing).
 */
fun filterSoundHistory(
    entries: List<SoundHistoryEntry>,
    filter: SoundExplorerFilter = SoundExplorerFilter.ALL,
    deduplicateRepeatedAssets: Boolean = false,
): List<SoundHistoryEntry> {
    val filtered = when (filter) {
        SoundExplorerFilter.ALL -> entries
        SoundExplorerFilter.AVATARS -> entries.filter { it.sourceCategory == SoundSourceCategory.AVATAR }
        SoundExplorerFilter.OBJECTS -> entries.filter { it.sourceCategory == SoundSourceCategory.OBJECT }
    }
    if (!deduplicateRepeatedAssets) return filtered
    val activeSoundIds = HashSet<UUID>()
    for (entry in filtered) {
        if (entry.active) {
            val _ = activeSoundIds.add(entry.soundId)
        }
    }
    val seen = HashSet<UUID>()
    val result = ArrayList<SoundHistoryEntry>(filtered.size)
    for (entry in filtered) {
        if (seen.add(entry.soundId)) {
            result += if (!entry.active && entry.soundId in activeSoundIds) entry.copy(active = true) else entry
        }
    }
    return result
}

/**
 * Temporary local audition preview emitter for Build Studio's Sound tab.
 *
 * Evaluated through [SpatialAudio] against the live [Listener] (camera/avatar) so builders can
 * audition distance and `llSetSoundRadius` cube rolloff locally before deploying an LSL script.
 */
data class LocalSoundAudition(
    val localId: Long,
    val objectId: UUID?,
    val position: Vec3?,
    val soundId: UUID,
    val gain: Float,
    val radius: Float,
    val flags: Int = SoundFlags.LOOP,
)

/**
 * Decides, several times a second, which sounds are audible and how loud, and drives a [SoundBackend] accordingly.
 *
 * Sources: sounds that objects carry in their updates (looping or play-once), sounds attached by AttachedSound messages, and
 * one-shot triggers. Each is placed in the region (linksets and attachments through their parents), run through
 * [SpatialAudio] against the [Listener], filtered against [mutedIds] and [blacklistedSoundIds], and only the loudest
 * [maxChannels] are played; others are stopped and come back when they are loud enough again.
 */
class SoundScene(
    private val backend: SoundBackend,
    private val assets: SoundAssets,
    private val clock: () -> Long = System::currentTimeMillis,
    @Volatile var maxChannels: Int = 16,
    private val mutedIds: () -> Set<UUID> = { emptySet() },
    private val blacklistedSoundIds: () -> Set<UUID> = { emptySet() },
    private val maxHistoryEntries: Int = DEFAULT_MAX_HISTORY_ENTRIES,
    private val localAvatarId: () -> UUID? = { null },
    @Volatile var griefGuard: GriefGuardCoordinator? = null,
    private val quarantinedObjectAndOwnerIds: () -> Set<UUID> = { emptySet() },
    private val muteNonHud3dSounds: () -> Boolean = { false },
) {
    /** 0..1, applied on top of everything. */
    @Volatile var masterVolume: Float = 1f

    @Volatile var enabled: Boolean = true

    /**
     * When true, [tick] continues evaluating spatial source poses into [activeSources] even when
     * audio is muted (`!enabled || masterVolume <= 0f`) while not paused, without emitting backend
     * playback ops or requesting `.ogg` sound assets.
     */
    @Volatile var telemetryEnabled: Boolean = false

    /** Configurable 3D distance rolloff, underwater rolloff multiplier, and Doppler shift factors. */
    @Volatile var spatialAudioConfig: SpatialAudioConfig = SpatialAudioConfig.DEFAULT

    private sealed class Key {
        data class Obj(val id: UUID) : Key()
        data class Shot(val n: Long) : Key()
        data object Audition : Key()
    }
    private class Channel(
        val key: Key,
        val id: Int,
        val soundId: UUID,
        var loop: Boolean,
        val historyEntryId: Long,
        val nonSpatial: Boolean = false,
        val activeShot: Shot? = null,
        var generation: Long = 0L,
        var syncedMasterEpoch: Long = 0L,
    )
    private class Shot(
        val n: Long,
        val soundId: UUID,
        val objectId: UUID?,
        val ownerId: UUID?,
        val position: Vec3,
        val gain: Float,
        val createdAt: Long,
    )
    private class Candidate(
        val key: Key,
        val objectId: UUID?,
        val ownerId: UUID?,
        val label: String,
        val sourceCategory: SoundSourceCategory,
        val soundId: UUID,
        val loop: Boolean,
        val worldPosition: Vec3,
        val params: SpatialParams,
        val pose: SpatialSourcePose,
        val nonSpatial: Boolean,
        val shot: Shot? = null,
        val generation: Long = 0L,
        val flags: Int = 0,
    ) {
        val isSyncMaster: Boolean get() = flags and SoundFlags.SYNC_MASTER != 0
        val isSyncSlave: Boolean get() = !isSyncMaster && (flags and SoundFlags.SYNC_SLAVE != 0)
        val isSyncPending: Boolean get() = !isSyncMaster && (flags and SoundFlags.SYNC_PENDING != 0)
        val isSyncSlaveOrPending: Boolean get() = isSyncSlave || isSyncPending
    }

    private class AttachedEntry(
        val event: SoundEvent.Attached,
        val recordedAt: Long,
        var resolvedOnce: Boolean = false,
        val baselineObjectSoundId: UUID? = null,
        val generation: Long = 0L,
    )

    private class StopOverride(
        var suppressedSoundId: UUID?,
    )

    private sealed class BackendOp {
        data class ListenerPose(val listener: Listener) : BackendOp()
        data class AcousticEnvironment(val environment: AcousticEnvironmentState) : BackendOp()
        data class Stop(val channel: Int) : BackendOp()
        data class SetLoop(val channel: Int, val loop: Boolean) : BackendOp()
        data class Volume(val channel: Int, val left: Float, val right: Float) : BackendOp()
        data class Play(
            val channel: Int,
            val soundId: UUID,
            val loop: Boolean,
            val left: Float,
            val right: Float,
            val nonSpatial: Boolean,
        ) : BackendOp()
        data class Spatial(val channel: Int, val spatial: ChannelSpatialState) : BackendOp()
        data class SourcePose(val channel: Int, val pose: SpatialSourcePose) : BackendOp()
    }

    private val lock = Any()
    private val backendLock = Any()
    private val shots = ArrayList<Shot>()
    private val channels = HashMap<Key, Channel>()
    private val channelKeys = HashMap<Int, Key>()
    private var nextChannel = 1
    private var nextShot = 1L
    private var nextHistoryId = 1L
    private var nextAttachedGeneration = 1L

    private val backendReportsLoopWraps: Boolean = backend.setOnLoopWrapped(::onChannelLoopWrapped)
    private var activeSyncMasterChannel: Int? = null
    private var activeSyncMasterKey: Key.Obj? = null
    private var preferredSyncMasterObjectId: UUID? = null
    private var syncMasterEpoch: Long = 0L
    private var syncWrapPendingRelease: Boolean = false

    /** Play-once object sounds that have already played: object -> sound. Cleared when the object stops carrying that sound. */
    private val playedOnce = HashMap<UUID, UUID>()

    /** Object sounds explicitly stopped by the user: object -> sound. Cleared when the object stops/changes sound or on [stopAll]. */
    private val manuallyStoppedObjectSounds = HashMap<UUID, UUID>()

    /** Per-object stop overrides from [SoundFlags.STOP] that suppress stale [SimObject.sound] until soundId changes or a non-stop event arrives. */
    private val stoppedObjectSounds = LinkedHashMap<UUID, StopOverride>()

    /** Latest non-stopped [SimObject.sound] UUID observed per object in [tick]. */
    private val lastObjectSoundId = HashMap<UUID, UUID>()

    /** Bounded per-object FIFO queue for [SoundFlags.QUEUE] attached clips waiting for the active channel to finish. */
    private val attachedQueues = LinkedHashMap<UUID, ArrayDeque<SoundEvent.Attached>>()
    private val attached = LinkedHashMap<UUID, AttachedEntry>()
    private val gainChanges = LinkedHashMap<UUID, Float>()
    private val sourceGains = LinkedHashMap<UUID, Float>()
    private val sessionMutedSources = LinkedHashSet<UUID>()
    private val history = ArrayDeque<SoundHistoryEntry>()
    private val lastObjectPositions = HashMap<UUID, Vec3>()
    private var lastTickTimeMs: Long? = null
    private var paused: Boolean = false
    private var _localAudition: LocalSoundAudition? = null

    @Volatile private var _activeSources: List<ActiveSoundInfo> = emptyList()

    @Volatile private var _soundHistory: List<SoundHistoryEntry> = emptyList()

    @Volatile private var _sourceOverrides: SoundSourceOverrides = SoundSourceOverrides()

    @Volatile private var knownLocalHudIds: Set<UUID> = emptySet()

    val activeChannels: Int get() = synchronized(lock) { channels.size }
    val activeSources: List<ActiveSoundInfo> get() = _activeSources
    val soundHistory: List<SoundHistoryEntry> get() = _soundHistory
    val sourceOverrides: SoundSourceOverrides get() = _sourceOverrides
    val localAudition: LocalSoundAudition? get() = synchronized(lock) { _localAudition }
    internal val pendingShotCount: Int get() = synchronized(lock) { shots.size }

    /**
     * Installs or updates a temporary local spatial audition preview emitter for Build Studio.
     * Passing `null` (or a zero sound UUID) stops any active audition channel immediately.
     */
    fun setLocalAudition(audition: LocalSoundAudition?) {
        val normalized = audition?.takeIf { it.soundId != NULL_UUID }?.let {
            it.copy(
                gain = if (it.gain.isFinite()) it.gain.coerceIn(0f, 1f) else 0f,
                radius = if (it.radius.isFinite()) it.radius.coerceAtLeast(0f) else 0f,
            )
        }
        val ops = ArrayList<BackendOp>(1)
        synchronized(backendLock) {
            synchronized(lock) {
                _localAudition = normalized
                if (normalized == null) {
                    val existing = channels.remove(Key.Audition)
                    if (existing != null) {
                        val _ = channelKeys.remove(existing.id)
                        ops += BackendOp.Stop(existing.id)
                    }
                } else if (enabled && masterVolume.coerceIn(0f, 1f) > 0f && !assets.isReady(normalized.soundId)) {
                    assets.request(normalized.soundId)
                }
            }
            dispatchBackendOps(ops)
        }
    }

    /** Stops and clears any active Build Studio local audition preview immediately. */
    fun clearLocalAudition() {
        setLocalAudition(null)
    }

    private fun buildLocalAuditionCandidate(
        listener: Listener,
        scene: SceneStore,
        effectiveMaster: Float,
        audioConfig: SpatialAudioConfig,
        underwater: Boolean,
        telemetryOnly: Boolean,
    ): Candidate? {
        val activeAudition = _localAudition ?: return null
        if (activeAudition.soundId == NULL_UUID) return null
        val primObj = scene.get(activeAudition.localId)
        val auditionPos = primObj?.let { scene.worldTransform(it)?.first } ?: activeAudition.position ?: return null
        if (!auditionPos.x.isFinite() || !auditionPos.y.isFinite() || !auditionPos.z.isFinite()) return null
        val auditionLoops = (activeAudition.flags and SoundFlags.LOOP) != 0
        if (telemetryOnly) {
            val pose = SpatialAudio.computeSourcePose(
                listener = listener,
                source = auditionPos,
                gain = activeAudition.gain,
                radius = activeAudition.radius,
                masterVolume = effectiveMaster,
                config = audioConfig,
                underwater = underwater,
            ) ?: return null
            val p = SpatialParams(pose.gain, pose.gain, pose.distance, true)
            return Candidate(
                key = Key.Audition,
                objectId = activeAudition.objectId,
                ownerId = null,
                label = "Build Studio Audition",
                sourceCategory = SoundSourceCategory.OBJECT,
                soundId = activeAudition.soundId,
                loop = auditionLoops,
                worldPosition = auditionPos,
                params = p,
                pose = pose,
                nonSpatial = false,
                flags = activeAudition.flags,
            )
        }
        val p = scale(
            SpatialAudio.spatialize(
                listener = listener,
                source = auditionPos,
                gain = activeAudition.gain,
                radius = activeAudition.radius,
                config = audioConfig,
                underwater = underwater,
            ),
            effectiveMaster,
        )
        if (!p.audible) return null
        if (!assets.isReady(activeAudition.soundId)) {
            assets.request(activeAudition.soundId)
            return null
        }
        val pose = SpatialAudio.computeSourcePose(
            listener = listener,
            source = auditionPos,
            gain = activeAudition.gain,
            radius = activeAudition.radius,
            masterVolume = effectiveMaster,
            config = audioConfig,
            underwater = underwater,
        ) ?: SpatialSourcePose(auditionPos, p.loudness, p.distance, 0f, 0f)
        return Candidate(
            key = Key.Audition,
            objectId = activeAudition.objectId,
            ownerId = null,
            label = "Build Studio Audition",
            sourceCategory = SoundSourceCategory.OBJECT,
            soundId = activeAudition.soundId,
            loop = auditionLoops,
            worldPosition = auditionPos,
            params = p,
            pose = pose,
            nonSpatial = false,
            flags = activeAudition.flags,
        )
    }

    private fun buildActiveSoundList(
        chosen: List<Candidate>,
        silencedBySession: List<ActiveSoundInfo>,
    ): List<ActiveSoundInfo> {
        val activeList = ArrayList<ActiveSoundInfo>(chosen.size + silencedBySession.size)
        for (c in chosen) {
            activeList += ActiveSoundInfo(
                objectId = c.objectId,
                ownerId = c.ownerId,
                soundId = c.soundId,
                label = c.label,
                distanceMeters = c.params.distance,
                loudness = c.params.loudness,
                looping = c.loop,
                azimuthRad = c.pose.azimuthRad,
                elevationRad = c.pose.elevationRad,
                sourceCategory = c.sourceCategory,
                nonSpatial = c.nonSpatial,
            )
        }
        if (silencedBySession.isNotEmpty()) {
            val _ = activeList.addAll(silencedBySession)
        }
        return activeList
    }

    /**
     * Sets a session-scoped per-source gain multiplier in `0f..1f` for [sourceKey] (object UUID,
     * falling back to sound UUID for unattached one-shots). Passing a positive gain also clears
     * any active session mute on [sourceKey] so dragging a slider restores audio immediately.
     */
    fun setSourceGain(sourceKey: UUID, gain: Float) {
        if (!gain.isFinite()) return
        val clamped = gain.coerceIn(0f, 1f)
        synchronized(lock) {
            if (clamped >= 1f - SOURCE_GAIN_UNITY_EPSILON) {
                val _ = sourceGains.remove(sourceKey)
            } else {
                putBounded(sourceGains, sourceKey, clamped)
            }
            if (clamped > 0f) {
                val _ = sessionMutedSources.remove(sourceKey)
            }
            publishSourceOverridesLocked()
        }
    }

    /** Toggles local session mute for [sourceKey] and returns the new muted state. */
    fun toggleSessionMute(sourceKey: UUID): Boolean = synchronized(lock) {
        val nextMuted = sourceKey !in sessionMutedSources
        if (nextMuted) {
            val _ = sessionMutedSources.add(sourceKey)
            while (sessionMutedSources.size > MAX_METADATA_ENTRIES) {
                val it = sessionMutedSources.iterator()
                if (it.hasNext()) {
                    val _ = it.next()
                    it.remove()
                }
            }
        } else {
            val _ = sessionMutedSources.remove(sourceKey)
        }
        publishSourceOverridesLocked()
        nextMuted
    }

    /** Clears all session-scoped per-source gain multipliers and session mutes. */
    fun resetSourceOverrides() {
        synchronized(lock) {
            if (sourceGains.isEmpty() && sessionMutedSources.isEmpty()) return
            sourceGains.clear()
            sessionMutedSources.clear()
            _sourceOverrides = SoundSourceOverrides()
        }
    }

    /** Restores a previously captured [SoundSourceOverrides] snapshot atomically. */
    fun restoreSourceOverrides(overrides: SoundSourceOverrides) {
        synchronized(lock) {
            sourceGains.clear()
            sessionMutedSources.clear()
            for ((sourceKey, rawGain) in overrides.gains) {
                if (!rawGain.isFinite()) continue
                val clamped = rawGain.coerceIn(0f, 1f)
                if (clamped < 1f - SOURCE_GAIN_UNITY_EPSILON) {
                    putBounded(sourceGains, sourceKey, clamped)
                }
            }
            for (sourceKey in overrides.muted) {
                val _ = sessionMutedSources.remove(sourceKey)
                val _ = sessionMutedSources.add(sourceKey)
                while (sessionMutedSources.size > MAX_METADATA_ENTRIES) {
                    val it = sessionMutedSources.iterator()
                    if (it.hasNext()) {
                        val _ = it.next()
                        it.remove()
                    }
                }
            }
            publishSourceOverridesLocked()
        }
    }

    private fun publishSourceOverridesLocked() {
        _sourceOverrides = if (sourceGains.isEmpty() && sessionMutedSources.isEmpty()) {
            SoundSourceOverrides()
        } else {
            SoundSourceOverrides(
                gains = LinkedHashMap(sourceGains),
                muted = LinkedHashSet(sessionMutedSources),
            )
        }
    }

    fun onEvent(e: SoundEvent) {
        val blacklisted = blacklistedSoundIds()
        val quarantined = quarantinedObjectAndOwnerIds()
        val muted = mutedIds()
        val canFetchAssets = enabled && masterVolume.coerceIn(0f, 1f) > 0f
        synchronized(lock) {
            when (e) {
                is SoundEvent.Trigger -> {
                    val isHud = e.objectId in knownLocalHudIds
                    val blocked = e.soundId in blacklisted ||
                        e.objectId in muted ||
                        e.objectId in quarantined ||
                        e.ownerId in muted ||
                        e.ownerId in quarantined
                    if (!paused && !blocked && (canFetchAssets || telemetryEnabled)) {
                        val incident = griefGuard?.recordSoundTrigger(
                            objectId = e.objectId,
                            ownerId = e.ownerId,
                            soundId = e.soundId,
                            position = e.position,
                            isLocalHud = isHud,
                        )
                        if (incident == null) {
                            shots += Shot(nextShot++, e.soundId, e.objectId, e.ownerId, e.position, e.gain, clock())
                            if (canFetchAssets) {
                                assets.request(e.soundId)
                            }
                        }
                    }
                }

                is SoundEvent.Attached -> {
                    if (e.flags and SoundFlags.STOP != 0) {
                        if (preferredSyncMasterObjectId == e.objectId) {
                            preferredSyncMasterObjectId = null
                        }
                        val _ = manuallyStoppedObjectSounds.remove(e.objectId)
                        val _ = gainChanges.remove(e.objectId)
                        val _ = attached.remove(e.objectId)
                        val _ = attachedQueues.remove(e.objectId)
                        val _ = playedOnce.remove(e.objectId)
                        val suppressed = lastObjectSoundId[e.objectId]
                            ?: channels[Key.Obj(e.objectId)]?.soundId
                            ?: e.soundId.takeIf { it != NULL_UUID }
                        putBounded(stoppedObjectSounds, e.objectId, StopOverride(suppressed))
                    } else {
                        val normalizedOwnerId = e.ownerId?.takeUnless { it == NULL_UUID }
                        val blocked = e.objectId in muted ||
                            e.objectId in quarantined ||
                            (normalizedOwnerId != null && (normalizedOwnerId in muted || normalizedOwnerId in quarantined))
                        if (!blocked) {
                            val _ = manuallyStoppedObjectSounds.remove(e.objectId)
                            val _ = stoppedObjectSounds.remove(e.objectId)
                            val isQueued = e.flags and SoundFlags.QUEUE != 0
                            val hasActiveChannel = Key.Obj(e.objectId) in channels
                            val existingAttached = attached[e.objectId]
                            val hasPendingAttached = existingAttached != null && (
                                existingAttached.event.flags and SoundFlags.LOOP != 0 ||
                                    playedOnce[e.objectId] != existingAttached.event.soundId
                                )
                            if (isQueued && (hasActiveChannel || hasPendingAttached)) {
                                val queue = attachedQueues[e.objectId] ?: ArrayDeque()
                                if (queue.size < MAX_QUEUED_SOUNDS_PER_OBJECT) {
                                    queue.addLast(e)
                                    putBounded(attachedQueues, e.objectId, queue)
                                    if (!paused && canFetchAssets && e.soundId !in blacklisted) {
                                        assets.request(e.soundId)
                                    }
                                }
                            } else {
                                if (e.flags and SoundFlags.SYNC_MASTER != 0) {
                                    preferredSyncMasterObjectId = e.objectId
                                } else if (preferredSyncMasterObjectId == e.objectId) {
                                    preferredSyncMasterObjectId = null
                                }
                                val _ = gainChanges.remove(e.objectId)
                                val _ = playedOnce.remove(e.objectId)
                                val _ = attachedQueues.remove(e.objectId)
                                putBounded(
                                    attached,
                                    e.objectId,
                                    AttachedEntry(
                                        event = e,
                                        recordedAt = clock(),
                                        baselineObjectSoundId = lastObjectSoundId[e.objectId],
                                        generation = nextAttachedGeneration++,
                                    ),
                                )
                                if (!paused && canFetchAssets && e.soundId !in blacklisted) {
                                    assets.request(e.soundId)
                                }
                            }
                        }
                    }
                }

                is SoundEvent.GainChange -> putBounded(gainChanges, e.objectId, e.gain)

                is SoundEvent.Preload -> {
                    if (!paused && canFetchAssets) {
                        e.soundIds.filterNot { it in blacklisted }.forEach { assets.request(it) }
                    }
                }
            }
        }
    }

    /**
     * Suspends active 3D playback and suppresses sound asset fetches and one-shot accumulation
     * while preserving bounded attached-sound, gain-change, and sound history metadata for foreground resume.
     */
    fun pause() {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                paused = true
                for (c in channels.values) ops += BackendOp.Stop(c.id)
                channels.clear()
                channelKeys.clear()
                clearSyncMasterLocked()
                shots.clear()
                _activeSources = emptyList()
                markAllHistoryInactiveLocked()
                publishHistoryLocked()
            }
            dispatchBackendOps(ops)
        }
    }

    /** Resumes 3D sound event handling and allows subsequent [tick] calls to restore active loops. */
    fun resume() {
        synchronized(lock) {
            paused = false
        }
    }

    /** The backend reports a finished one-shot (looped channels never finish on their own). */
    fun onChannelFinished(channel: Int) {
        synchronized(lock) {
            val key = channelKeys.remove(channel) ?: return
            val removed = channels.remove(key)
            if (channel == activeSyncMasterChannel) {
                clearSyncMasterLocked()
            }
            if (key is Key.Obj) {
                val queue = attachedQueues[key.id]
                val nextEvent = queue?.removeFirstOrNull()
                if (queue != null && queue.isEmpty()) {
                    val _ = attachedQueues.remove(key.id)
                }
                if (nextEvent != null) {
                    if (nextEvent.flags and SoundFlags.SYNC_MASTER != 0) {
                        preferredSyncMasterObjectId = key.id
                    } else if (preferredSyncMasterObjectId == key.id) {
                        preferredSyncMasterObjectId = null
                    }
                    val _ = gainChanges.remove(key.id)
                    val _ = playedOnce.remove(key.id)
                    putBounded(
                        attached,
                        key.id,
                        AttachedEntry(
                            event = nextEvent,
                            recordedAt = clock(),
                            resolvedOnce = true,
                            baselineObjectSoundId = lastObjectSoundId[key.id],
                            generation = nextAttachedGeneration++,
                        ),
                    )
                }
            }
            if (removed != null) {
                updateHistoryLocked(removed.historyEntryId) { it.copy(active = false) }
                publishHistoryLocked()
            }
        }
    }

    /** The backend reports that a looping [channel] wrapped from the end of its buffer back to the start. */
    fun onChannelLoopWrapped(channel: Int) {
        synchronized(lock) {
            if (channel == activeSyncMasterChannel && channel in channelKeys) {
                syncWrapPendingRelease = true
            }
        }
    }

    private fun clearSyncMasterLocked() {
        activeSyncMasterChannel = null
        activeSyncMasterKey = null
        syncWrapPendingRelease = false
    }

    /**
     * Stops active channels and queued playback for [soundId] without clearing the recorded sound
     * history log. Currently playing looping object sounds matching [soundId] remain stopped until
     * the object stops/changes its sound or [stopAll] resets the scene.
     */
    fun stopSound(soundId: UUID) {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                for (c in channels.values.toList()) {
                    if (c.soundId == soundId) {
                        ops += BackendOp.Stop(c.id)
                        val _ = channels.remove(c.key)
                        val _ = channelKeys.remove(c.id)
                        if (c.id == activeSyncMasterChannel) {
                            clearSyncMasterLocked()
                        }
                        updateHistoryLocked(c.historyEntryId) { it.copy(active = false) }
                        if (c.key is Key.Obj) {
                            manuallyStoppedObjectSounds[c.key.id] = c.soundId
                            if (preferredSyncMasterObjectId == c.key.id) {
                                preferredSyncMasterObjectId = null
                            }
                        }
                    }
                }
                val _ = shots.removeAll { it.soundId == soundId }
                val attachedIt = attached.entries.iterator()
                while (attachedIt.hasNext()) {
                    if (attachedIt.next().value.event.soundId == soundId) {
                        attachedIt.remove()
                    }
                }
                val queueIt = attachedQueues.entries.iterator()
                while (queueIt.hasNext()) {
                    val queue = queueIt.next().value
                    val _ = queue.removeAll { it.soundId == soundId }
                    if (queue.isEmpty()) {
                        queueIt.remove()
                    }
                }
                _activeSources = _activeSources.filterNot { it.soundId == soundId }
                publishHistoryLocked()
            }
            dispatchBackendOps(ops)
        }
    }

    /**
     * Stops all active channels and queued playback without clearing the recorded sound history
     * log. Currently playing looping object sounds remain stopped until the object stops/changes
     * its sound or [stopAll] resets the scene.
     */
    fun stopActiveSounds() {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                for (c in channels.values) {
                    ops += BackendOp.Stop(c.id)
                    if (c.key is Key.Obj) {
                        manuallyStoppedObjectSounds[c.key.id] = c.soundId
                    }
                }
                channels.clear()
                channelKeys.clear()
                clearSyncMasterLocked()
                preferredSyncMasterObjectId = null
                shots.clear()
                attached.clear()
                attachedQueues.clear()
                _activeSources = emptyList()
                markAllHistoryInactiveLocked()
                publishHistoryLocked()
            }
            dispatchBackendOps(ops)
        }
    }

    fun stopAll() {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                for (c in channels.values) ops += BackendOp.Stop(c.id)
                channels.clear()
                channelKeys.clear()
                clearSyncMasterLocked()
                preferredSyncMasterObjectId = null
                syncMasterEpoch = 0L
                shots.clear()
                attached.clear()
                attachedQueues.clear()
                gainChanges.clear()
                sourceGains.clear()
                sessionMutedSources.clear()
                playedOnce.clear()
                manuallyStoppedObjectSounds.clear()
                stoppedObjectSounds.clear()
                lastObjectSoundId.clear()
                lastObjectPositions.clear()
                lastTickTimeMs = null
                _localAudition = null
                history.clear()
                _activeSources = emptyList()
                _soundHistory = emptyList()
                _sourceOverrides = SoundSourceOverrides()
            }
            dispatchBackendOps(ops)
        }
    }

    /** Re-evaluate everything for the current [listener], [scene], and [environment]. */
    fun tick(
        listener: Listener,
        scene: SceneStore,
        environment: AcousticEnvironmentState = AcousticEnvironmentState.DRY,
    ) {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                val master = masterVolume.coerceIn(0f, 1f)
                val playbackActive = !paused && enabled && master > 0f
                val telemetryOnly = !paused && !playbackActive && telemetryEnabled
                if (!playbackActive && !telemetryOnly) {
                    for (c in channels.values) ops += BackendOp.Stop(c.id)
                    channels.clear()
                    channelKeys.clear()
                    clearSyncMasterLocked()
                    shots.clear()
                    lastObjectPositions.clear()
                    lastTickTimeMs = null
                    _activeSources = emptyList()
                    markAllHistoryInactiveLocked()
                    publishHistoryLocked()
                } else {
                    if (telemetryOnly) {
                        for (c in channels.values) ops += BackendOp.Stop(c.id)
                        channels.clear()
                        channelKeys.clear()
                        clearSyncMasterLocked()
                        markAllHistoryInactiveLocked()
                    }
                    val effectiveMaster = if (telemetryOnly) 1f else master
                    val now = clock()
                    val dtSec = lastTickTimeMs?.let { prev -> (now - prev) / 1000f }
                    lastTickTimeMs = now
                    val audioConfig = spatialAudioConfig.sanitized()
                    val underwater = environment.underwaterDepthFactor > 0f
                    val currentObjectPositions = HashMap<UUID, Vec3>()
                    val muted = mutedIds()
                    val quarantined = quarantinedObjectAndOwnerIds()
                    val blacklisted = blacklistedSoundIds()
                    val panicMuteNonHud = muteNonHud3dSounds()
                    val selfLocalId = localAvatarId()?.let { scene.findByFullId(it)?.localId }
                    val localHudSnapshot = HashSet<UUID>()
                    val wanted = ArrayList<Candidate>()
                    val silencedBySession = ArrayList<ActiveSoundInfo>()

                    // ---- object sounds: AttachedSound events take precedence over stale SimObject.sound updates
                    val seen = HashSet<UUID>()
                    fun consider(
                        o: SimObject,
                        soundId: UUID,
                        flags: Int,
                        baseGain: Float,
                        radius: Float,
                        generation: Long = 0L,
                        eventOwnerId: UUID? = null,
                    ) {
                        val id = o.fullId ?: return
                        val loops = flags and SoundFlags.LOOP != 0
                        val _ = seen.add(id)
                        val effectiveOwnerId = eventOwnerId?.takeUnless { it == NULL_UUID }
                            ?: o.ownerId?.takeUnless { it == NULL_UUID }
                            ?: o.sound?.ownerId?.takeUnless { it == NULL_UUID }
                        val nonSpatial = isLocalHud(scene, o, selfLocalId)
                        if (nonSpatial) {
                            val _ = localHudSnapshot.add(id)
                        }
                        if (!nonSpatial && panicMuteNonHud) return
                        if (
                            id in muted ||
                            id in quarantined ||
                            (effectiveOwnerId != null && (effectiveOwnerId in muted || effectiveOwnerId in quarantined)) ||
                            soundId in blacklisted
                        ) {
                            return
                        }
                        if (manuallyStoppedObjectSounds[id] == soundId) return
                        val pos = scene.worldTransform(o)?.first ?: return
                        currentObjectPositions[id] = pos
                        val sourceVelocity = if (nonSpatial) {
                            Vec3.ZERO
                        } else {
                            computeClampedVelocity(lastObjectPositions[id], pos, dtSec)
                        }
                        val rawGain = (gainChanges[id] ?: baseGain)
                        val sourceMuted = id in sessionMutedSources
                        val sourceMultiplier = sourceGains[id] ?: 1f
                        val gain = if (sourceMuted) 0f else rawGain * sourceMultiplier
                        val activeChannel = channels[Key.Obj(id)]
                        val stillPlayingOneShot = activeChannel != null && activeChannel.soundId == soundId
                        val effectiveLoops = loops && attachedQueues[id].isNullOrEmpty()
                        if (!effectiveLoops && playedOnce[id] == soundId && !stillPlayingOneShot) return
                        if (sourceMuted || sourceMultiplier <= 0f) {
                            // Keep locally silenced in-range emitters visible in activeSources so the
                            // Live Spatial Mixer can unmute or raise them without consuming a backend channel.
                            if (!telemetryOnly || !nonSpatial) {
                                val baselineAudible = if (nonSpatial) {
                                    nonSpatialParams(rawGain, effectiveMaster).audible
                                } else {
                                    scale(
                                        SpatialAudio.spatialize(
                                            listener = listener,
                                            source = pos,
                                            gain = rawGain,
                                            radius = radius,
                                            config = audioConfig,
                                            underwater = underwater,
                                        ),
                                        effectiveMaster,
                                    ).audible
                                }
                                if (baselineAudible) {
                                    val baselinePose = if (nonSpatial) {
                                        SpatialSourcePose(listener.position, 0f, 0f, 0f, 0f)
                                    } else {
                                        SpatialAudio.computeSourcePose(
                                            listener = listener,
                                            source = pos,
                                            gain = rawGain,
                                            radius = radius,
                                            masterVolume = effectiveMaster,
                                            sourceVelocity = sourceVelocity,
                                            config = audioConfig,
                                            underwater = underwater,
                                        )
                                            ?: SpatialSourcePose(pos, 0f, (pos - listener.position).length(), 0f, 0f)
                                    }
                                    val label = o.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                                        ?: "Object ${id.toString().take(8)}"
                                    val category = classifySourceCategory(o, scene, id, effectiveOwnerId)
                                    silencedBySession += ActiveSoundInfo(
                                        objectId = id,
                                        ownerId = effectiveOwnerId,
                                        soundId = soundId,
                                        label = label,
                                        distanceMeters = baselinePose.distance,
                                        loudness = 0f,
                                        looping = effectiveLoops,
                                        azimuthRad = baselinePose.azimuthRad,
                                        elevationRad = baselinePose.elevationRad,
                                        sourceCategory = category,
                                        nonSpatial = nonSpatial,
                                    )
                                }
                            }
                            return
                        }
                        if (telemetryOnly) {
                            if (nonSpatial) return
                            val pose = SpatialAudio.computeSourcePose(
                                listener = listener,
                                source = pos,
                                gain = gain,
                                radius = radius,
                                masterVolume = effectiveMaster,
                                sourceVelocity = sourceVelocity,
                                config = audioConfig,
                                underwater = underwater,
                            ) ?: return
                            val p = SpatialParams(pose.gain, pose.gain, pose.distance, true)
                            val label = o.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "Object ${id.toString().take(8)}"
                            val category = classifySourceCategory(o, scene, id, effectiveOwnerId)
                            wanted += Candidate(
                                Key.Obj(id),
                                id,
                                effectiveOwnerId,
                                label,
                                category,
                                soundId,
                                effectiveLoops,
                                pos,
                                p,
                                pose,
                                false,
                                generation = generation,
                                flags = flags,
                            )
                            return
                        }
                        val p = if (nonSpatial) {
                            nonSpatialParams(gain, effectiveMaster)
                        } else {
                            scale(
                                SpatialAudio.spatialize(
                                    listener = listener,
                                    source = pos,
                                    gain = gain,
                                    radius = radius,
                                    config = audioConfig,
                                    underwater = underwater,
                                ),
                                effectiveMaster,
                            )
                        }
                        if (!p.audible) return
                        if (!stillPlayingOneShot && !assets.isReady(soundId)) {
                            assets.request(soundId)
                            return
                        }
                        val pose = if (nonSpatial) {
                            SpatialSourcePose(listener.position, p.loudness, 0f, 0f, 0f)
                        } else {
                            SpatialAudio.computeSourcePose(
                                listener = listener,
                                source = pos,
                                gain = gain,
                                radius = radius,
                                masterVolume = effectiveMaster,
                                sourceVelocity = sourceVelocity,
                                config = audioConfig,
                                underwater = underwater,
                            )
                                ?: SpatialSourcePose(pos, p.loudness, p.distance, 0f, 0f)
                        }
                        val label = o.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "Object ${id.toString().take(8)}"
                        val category = classifySourceCategory(o, scene, id, effectiveOwnerId)
                        wanted += Candidate(
                            Key.Obj(id),
                            id,
                            effectiveOwnerId,
                            label,
                            category,
                            soundId,
                            effectiveLoops,
                            pos,
                            p,
                            pose,
                            nonSpatial,
                            generation = generation,
                            flags = flags,
                        )
                    }
                    val it = attached.entries.iterator()
                    while (it.hasNext()) {
                        val (objId, entry) = it.next()
                        val o = scene.findByFullId(objId)
                        if (o == null) {
                            if (entry.resolvedOnce || now - entry.recordedAt > ATTACHED_WAIT_TIMEOUT_MS) {
                                it.remove()
                                val _ = attachedQueues.remove(objId)
                                val _ = gainChanges.remove(objId)
                                val _ = playedOnce.remove(objId)
                                val _ = manuallyStoppedObjectSounds.remove(objId)
                                val _ = stoppedObjectSounds.remove(objId)
                            }
                            continue
                        }
                        val a = entry.event
                        val loops = a.flags and SoundFlags.LOOP != 0
                        val finishedOneShot = !loops &&
                            playedOnce[objId] == a.soundId &&
                            channels[Key.Obj(objId)]?.soundId != a.soundId
                        val currentObjectSound = o.sound
                        if (
                            finishedOneShot &&
                            currentObjectSound != null &&
                            !currentObjectSound.stopped &&
                            currentObjectSound.soundId != entry.baselineObjectSoundId &&
                            currentObjectSound.soundId != a.soundId
                        ) {
                            it.remove()
                            continue
                        }
                        entry.resolvedOnce = true
                        consider(
                            o = o,
                            soundId = a.soundId,
                            flags = a.flags,
                            baseGain = gainChanges[objId] ?: a.gain,
                            radius = currentObjectSound?.radius ?: 0f,
                            generation = entry.generation,
                            eventOwnerId = a.ownerId,
                        )
                    }
                    val activeObjectSoundIds = HashSet<UUID>()
                    for (o in scene.withSound()) {
                        val s = o.sound ?: continue
                        val id = o.fullId ?: continue
                        if (s.stopped) {
                            val _ = stoppedObjectSounds.remove(id)
                            val _ = lastObjectSoundId.remove(id)
                            if (id !in seen) {
                                val _ = playedOnce.remove(id)
                                val _ = manuallyStoppedObjectSounds.remove(id)
                            }
                            continue
                        }
                        val _ = activeObjectSoundIds.add(id)
                        lastObjectSoundId[id] = s.soundId
                        if (id in seen) continue
                        val stopOverride = stoppedObjectSounds[id]
                        if (stopOverride != null) {
                            val suppressed = stopOverride.suppressedSoundId
                            if (suppressed == null) {
                                stopOverride.suppressedSoundId = s.soundId
                                continue
                            }
                            if (suppressed == s.soundId) {
                                continue
                            }
                            val _ = stoppedObjectSounds.remove(id)
                        }
                        consider(
                            o = o,
                            soundId = s.soundId,
                            flags = s.flags,
                            baseGain = s.gain,
                            radius = s.radius,
                            eventOwnerId = s.ownerId,
                        )
                    }
                    val _ = lastObjectSoundId.keys.retainAll(activeObjectSoundIds)
                    val _ = stoppedObjectSounds.keys.retainAll(activeObjectSoundIds)
                    val staleQueueIt = attachedQueues.entries.iterator()
                    while (staleQueueIt.hasNext()) {
                        val objId = staleQueueIt.next().key
                        if (objId !in attached && Key.Obj(objId) !in channels && scene.findByFullId(objId) == null) {
                            staleQueueIt.remove()
                        }
                    }
                    // a play-once or manually stopped sound that went away may play again if it comes back
                    val _ = playedOnce.keys.retainAll(seen)
                    val _ = manuallyStoppedObjectSounds.keys.retainAll(seen)
                    lastObjectPositions.clear()
                    lastObjectPositions.putAll(currentObjectPositions)

                    // ---- Build Studio temporary local audition preview
                    buildLocalAuditionCandidate(
                        listener = listener,
                        scene = scene,
                        effectiveMaster = effectiveMaster,
                        audioConfig = audioConfig,
                        underwater = underwater,
                        telemetryOnly = telemetryOnly,
                    )?.let { wanted += it }

                    // ---- one-shots
                    val shotIter = shots.iterator()
                    while (shotIter.hasNext()) {
                        val sh = shotIter.next()
                        if (now - sh.createdAt > ONE_SHOT_PATIENCE_MS) {
                            shotIter.remove()
                            continue
                        }
                        if (
                            (sh.objectId != null && (sh.objectId in muted || sh.objectId in quarantined)) ||
                            (sh.ownerId != null && (sh.ownerId in muted || sh.ownerId in quarantined)) ||
                            sh.soundId in blacklisted
                        ) {
                            shotIter.remove()
                            continue
                        }
                        val shObj = sh.objectId?.let { scene.findByFullId(it) }
                        val nonSpatial = isLocalHud(scene, shObj, selfLocalId)
                        if (nonSpatial && sh.objectId != null) {
                            val _ = localHudSnapshot.add(sh.objectId)
                        }
                        if (!nonSpatial && panicMuteNonHud) {
                            shotIter.remove()
                            continue
                        }
                        val sourceKey = sh.objectId?.takeIf { it != NULL_UUID } ?: sh.soundId
                        val sourceMuted = sourceKey in sessionMutedSources
                        val sourceMultiplier = sourceGains[sourceKey] ?: 1f
                        if (sourceMuted || sourceMultiplier <= 0f) {
                            shotIter.remove()
                            continue
                        }
                        val effectiveShotGain = sh.gain * sourceMultiplier
                        if (telemetryOnly) {
                            if (nonSpatial) {
                                shotIter.remove()
                                continue
                            }
                            val pose = SpatialAudio.computeSourcePose(
                                listener = listener,
                                source = sh.position,
                                gain = effectiveShotGain,
                                masterVolume = effectiveMaster,
                                config = audioConfig,
                                underwater = underwater,
                            )
                            if (pose == null) {
                                shotIter.remove()
                                continue
                            }
                            val p = SpatialParams(pose.gain, pose.gain, pose.distance, true)
                            val label = shObj?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
                                ?: "Sound ${sh.soundId.toString().take(8)}"
                            val category = classifySourceCategory(shObj, scene, sh.objectId, sh.ownerId)
                            wanted += Candidate(Key.Shot(sh.n), sh.objectId, sh.ownerId, label, category, sh.soundId, false, sh.position, p, pose, false)
                            shotIter.remove()
                            continue
                        }
                        val p = if (nonSpatial) {
                            nonSpatialParams(effectiveShotGain, effectiveMaster)
                        } else {
                            scale(
                                SpatialAudio.spatialize(
                                    listener = listener,
                                    source = sh.position,
                                    gain = effectiveShotGain,
                                    config = audioConfig,
                                    underwater = underwater,
                                ),
                                effectiveMaster,
                            )
                        }
                        if (!p.audible) {
                            shotIter.remove()
                            continue
                        } // out of earshot when it went off: it never will be audible
                        if (!assets.isReady(sh.soundId)) {
                            assets.request(sh.soundId)
                            continue
                        }
                        val pose = if (nonSpatial) {
                            SpatialSourcePose(listener.position, p.loudness, 0f, 0f, 0f)
                        } else {
                            SpatialAudio.computeSourcePose(
                                listener = listener,
                                source = sh.position,
                                gain = effectiveShotGain,
                                masterVolume = effectiveMaster,
                                config = audioConfig,
                                underwater = underwater,
                            )
                                ?: SpatialSourcePose(sh.position, p.loudness, p.distance, 0f, 0f)
                        }
                        val label = shObj?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
                            ?: "Sound ${sh.soundId.toString().take(8)}"
                        val category = classifySourceCategory(shObj, scene, sh.objectId, sh.ownerId)
                        wanted += Candidate(Key.Shot(sh.n), sh.objectId, sh.ownerId, label, category, sh.soundId, false, sh.position, p, pose, nonSpatial, sh)
                    }
                    // Retain already-playing triggered one-shots across ticks until finished, muted, out of earshot, or evicted.
                    for (channel in channels.values) {
                        val sh = channel.activeShot ?: continue
                        if (channel.key !is Key.Shot) continue
                        if (
                            (sh.objectId != null && (sh.objectId in muted || sh.objectId in quarantined)) ||
                            (sh.ownerId != null && (sh.ownerId in muted || sh.ownerId in quarantined)) ||
                            sh.soundId in blacklisted
                        ) {
                            continue
                        }
                        val shObj = sh.objectId?.let { scene.findByFullId(it) }
                        val nonSpatial = channel.nonSpatial
                        if (nonSpatial && sh.objectId != null) {
                            val _ = localHudSnapshot.add(sh.objectId)
                        }
                        if (!nonSpatial && panicMuteNonHud) {
                            continue
                        }
                        val sourceKey = sh.objectId?.takeIf { it != NULL_UUID } ?: sh.soundId
                        val sourceMuted = sourceKey in sessionMutedSources
                        val sourceMultiplier = sourceGains[sourceKey] ?: 1f
                        if (sourceMuted || sourceMultiplier <= 0f) {
                            continue
                        }
                        val effectiveShotGain = sh.gain * sourceMultiplier
                        val p = if (nonSpatial) {
                            nonSpatialParams(effectiveShotGain, effectiveMaster)
                        } else {
                            scale(
                                SpatialAudio.spatialize(
                                    listener = listener,
                                    source = sh.position,
                                    gain = effectiveShotGain,
                                    config = audioConfig,
                                    underwater = underwater,
                                ),
                                effectiveMaster,
                            )
                        }
                        if (!p.audible) continue
                        val pose = if (nonSpatial) {
                            SpatialSourcePose(listener.position, p.loudness, 0f, 0f, 0f)
                        } else {
                            SpatialAudio.computeSourcePose(
                                listener = listener,
                                source = sh.position,
                                gain = effectiveShotGain,
                                masterVolume = effectiveMaster,
                                config = audioConfig,
                                underwater = underwater,
                            )
                                ?: SpatialSourcePose(sh.position, p.loudness, p.distance, 0f, 0f)
                        }
                        val label = shObj?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
                            ?: "Sound ${sh.soundId.toString().take(8)}"
                        val category = classifySourceCategory(shObj, scene, sh.objectId, sh.ownerId)
                        wanted += Candidate(channel.key, sh.objectId, sh.ownerId, label, category, sh.soundId, false, sh.position, p, pose, nonSpatial, sh)
                    }

                    knownLocalHudIds = if (localHudSnapshot.isEmpty()) emptySet() else localHudSnapshot

                    // ---- enforce SYNC_MASTER / SYNC_SLAVE / SYNC_PENDING and choose the loudest
                    fun pickSyncMaster(masters: List<Candidate>): Candidate? {
                        if (masters.isEmpty()) return null
                        preferredSyncMasterObjectId?.let { prefId ->
                            masters.firstOrNull { it.objectId == prefId }?.let { return it }
                        }
                        activeSyncMasterKey?.let { activeKey ->
                            masters.firstOrNull { it.key == activeKey }?.let { return it }
                        }
                        return masters.maxByOrNull { it.params.loudness }
                    }

                    fun isContinuingMaster(cand: Candidate): Boolean {
                        val existing = channels[cand.key] ?: return false
                        if (existing.id != activeSyncMasterChannel) return false
                        if (existing.soundId != cand.soundId || existing.nonSpatial != cand.nonSpatial) return false
                        val unlooping = existing.loop && !cand.loop &&
                            existing.generation == cand.generation &&
                            cand.key is Key.Obj &&
                            !attachedQueues[cand.key.id].isNullOrEmpty()
                        return unlooping || (existing.loop == cand.loop && (cand.loop || existing.generation == cand.generation))
                    }

                    var chosen: List<Candidate>
                    var chosenMaster: Candidate? = null
                    if (telemetryOnly) {
                        chosen = wanted.sortedByDescending { it.params.loudness }.take(maxChannels)
                    } else {
                        val masterCandidates = wanted.filter { it.isSyncMaster }
                        if (masterCandidates.isEmpty()) {
                            chosen = wanted
                                .filterNot { it.isSyncSlaveOrPending }
                                .sortedByDescending { it.params.loudness }
                                .take(maxChannels)
                            clearSyncMasterLocked()
                        } else {
                            val selectedMaster = pickSyncMaster(masterCandidates)!!
                            val masterContinues = isContinuingMaster(selectedMaster)
                            val releasePendingSlaves = if (masterContinues) {
                                syncWrapPendingRelease || !backendReportsLoopWraps
                            } else {
                                !backendReportsLoopWraps
                            }
                            val eligibleWanted = wanted.filter { cand ->
                                if (!cand.isSyncSlaveOrPending) {
                                    true
                                } else if (releasePendingSlaves) {
                                    true
                                } else if (!masterContinues) {
                                    false
                                } else {
                                    val existing = channels[cand.key]
                                    existing != null &&
                                        existing.syncedMasterEpoch == syncMasterEpoch &&
                                        existing.soundId == cand.soundId &&
                                        existing.nonSpatial == cand.nonSpatial &&
                                        !(cand.isSyncPending && existing.generation != cand.generation)
                                }
                            }
                            chosen = eligibleWanted.sortedByDescending { it.params.loudness }.take(maxChannels)
                            chosenMaster = pickSyncMaster(chosen.filter { it.isSyncMaster })
                            if (chosenMaster == null) {
                                // Master was evicted from maxChannels (possibly by louder slaves);
                                // re-evaluate without sync slaves so a master can still claim a slot.
                                chosen = wanted
                                    .filterNot { it.isSyncSlaveOrPending }
                                    .sortedByDescending { it.params.loudness }
                                    .take(maxChannels)
                                chosenMaster = pickSyncMaster(chosen.filter { it.isSyncMaster })
                            }
                            if (chosenMaster == null) {
                                clearSyncMasterLocked()
                            } else if (isContinuingMaster(chosenMaster)) {
                                if (syncWrapPendingRelease) {
                                    syncWrapPendingRelease = false
                                }
                            } else {
                                syncMasterEpoch++
                                syncWrapPendingRelease = false
                            }
                        }
                    }
                    if (!telemetryOnly) {
                        ops += BackendOp.ListenerPose(listener)
                        ops += BackendOp.AcousticEnvironment(environment)
                        val chosenKeys = chosen.map { it.key }.toSet()
                        for (c in channels.values.toList()) {
                            if (c.key !in chosenKeys) {
                                ops += BackendOp.Stop(c.id)
                                val _ = channels.remove(c.key)
                                val _ = channelKeys.remove(c.id)
                                if (c.id == activeSyncMasterChannel) {
                                    clearSyncMasterLocked()
                                }
                                updateHistoryLocked(c.historyEntryId) { it.copy(active = false) }
                            }
                        }
                        for (cand in chosen) {
                            val existing = channels[cand.key]
                            val unloopObjectId = if (
                                existing != null &&
                                existing.soundId == cand.soundId &&
                                existing.nonSpatial == cand.nonSpatial &&
                                existing.loop &&
                                !cand.loop &&
                                existing.generation == cand.generation &&
                                cand.key is Key.Obj &&
                                !attachedQueues[cand.key.id].isNullOrEmpty()
                            ) {
                                cand.key.id
                            } else {
                                null
                            }
                            val slaveNeedsFreshSyncStart = existing != null &&
                                cand.isSyncSlaveOrPending &&
                                (
                                    existing.syncedMasterEpoch != syncMasterEpoch ||
                                        (cand.isSyncPending && existing.generation != cand.generation)
                                    )
                            if (
                                existing != null &&
                                !slaveNeedsFreshSyncStart &&
                                existing.soundId == cand.soundId &&
                                existing.nonSpatial == cand.nonSpatial &&
                                (
                                    unloopObjectId != null ||
                                        (existing.loop == cand.loop && (cand.loop || existing.generation == cand.generation))
                                    )
                            ) {
                                existing.generation = cand.generation
                                if (!cand.isSyncSlaveOrPending) {
                                    existing.syncedMasterEpoch = 0L
                                }
                                if (chosenMaster != null && cand.key == chosenMaster.key) {
                                    activeSyncMasterChannel = existing.id
                                    activeSyncMasterKey = cand.key as? Key.Obj
                                }
                                if (unloopObjectId != null) {
                                    existing.loop = false
                                    playedOnce[unloopObjectId] = existing.soundId
                                    ops += BackendOp.SetLoop(existing.id, false)
                                }
                                ops += BackendOp.Volume(existing.id, cand.params.left, cand.params.right)
                                if (!cand.nonSpatial) {
                                    val spatial = SpatialAudio.channelSpatialState(
                                        listener = listener,
                                        source = cand.worldPosition,
                                        distance = cand.params.distance,
                                        attenuation = cand.params.loudness,
                                    )
                                    ops += BackendOp.Spatial(existing.id, spatial)
                                    ops += BackendOp.SourcePose(existing.id, cand.pose)
                                }
                                updateHistoryLocked(existing.historyEntryId) {
                                    it.copy(
                                        label = cand.label,
                                        worldPosition = cand.worldPosition,
                                        distanceMeters = cand.params.distance,
                                        looping = existing.loop,
                                        active = true,
                                    )
                                }
                                continue
                            }
                            if (existing != null) {
                                ops += BackendOp.Stop(existing.id)
                                val _ = channels.remove(cand.key)
                                val _ = channelKeys.remove(existing.id) // the object switched sounds
                                if (existing.id == activeSyncMasterChannel) {
                                    clearSyncMasterLocked()
                                }
                                updateHistoryLocked(existing.historyEntryId) { it.copy(active = false) }
                            }
                            val id = nextChannel++
                            val historyEntryId = recordHistoryLocked(
                                soundId = cand.soundId,
                                objectId = cand.objectId,
                                ownerId = cand.ownerId,
                                label = cand.label,
                                sourceCategory = cand.sourceCategory,
                                worldPosition = cand.worldPosition,
                                distanceMeters = cand.params.distance,
                                looping = cand.loop,
                                active = true,
                                timestampMs = now,
                            )
                            val ch = Channel(
                                key = cand.key,
                                id = id,
                                soundId = cand.soundId,
                                loop = cand.loop,
                                historyEntryId = historyEntryId,
                                nonSpatial = cand.nonSpatial,
                                activeShot = cand.shot,
                                generation = cand.generation,
                                syncedMasterEpoch = if (cand.isSyncSlaveOrPending) syncMasterEpoch else 0L,
                            )
                            channels[cand.key] = ch
                            channelKeys[id] = cand.key
                            if (chosenMaster != null && cand.key == chosenMaster.key) {
                                activeSyncMasterChannel = id
                                activeSyncMasterKey = cand.key as? Key.Obj
                            }
                            ops += BackendOp.Play(id, cand.soundId, cand.loop, cand.params.left, cand.params.right, cand.nonSpatial)
                            if (!cand.nonSpatial) {
                                val spatial = SpatialAudio.channelSpatialState(
                                    listener = listener,
                                    source = cand.worldPosition,
                                    distance = cand.params.distance,
                                    attenuation = cand.params.loudness,
                                )
                                ops += BackendOp.Spatial(id, spatial)
                                ops += BackendOp.SourcePose(id, cand.pose)
                            }
                            when (val k = cand.key) {
                                is Key.Shot -> {
                                    val _ = shots.removeAll { it.n == k.n }
                                }

                                is Key.Obj -> if (!cand.loop) playedOnce[k.id] = cand.soundId

                                Key.Audition -> Unit
                            }
                        }
                    }
                    _activeSources = buildActiveSoundList(chosen, silencedBySession)
                    publishHistoryLocked()
                }
            }
            dispatchBackendOps(ops)
        }
    }

    private fun classifySourceCategory(
        obj: SimObject?,
        scene: SceneStore,
        objectId: UUID?,
        ownerId: UUID?,
    ): SoundSourceCategory {
        if (obj != null) {
            if (obj.isAvatar || obj.attachmentPoint != 0) return SoundSourceCategory.AVATAR
            var cur: SimObject = obj
            var depth = 0
            while (cur.parentId != 0L && depth++ < MAX_PARENT_DEPTH) {
                val parent = scene.get(cur.parentId) ?: break
                if (parent.isAvatar) return SoundSourceCategory.AVATAR
                cur = parent
            }
            return SoundSourceCategory.OBJECT
        }
        return if (objectId != null && ownerId != null && objectId == ownerId) {
            SoundSourceCategory.AVATAR
        } else {
            SoundSourceCategory.OBJECT
        }
    }

    private fun recordHistoryLocked(
        soundId: UUID,
        objectId: UUID?,
        ownerId: UUID?,
        label: String,
        sourceCategory: SoundSourceCategory,
        worldPosition: Vec3,
        distanceMeters: Float,
        looping: Boolean,
        active: Boolean,
        timestampMs: Long,
    ): Long {
        val entryId = nextHistoryId++
        val entry = SoundHistoryEntry(
            id = entryId,
            soundId = soundId,
            objectId = objectId,
            ownerId = ownerId,
            label = label,
            sourceCategory = sourceCategory,
            worldPosition = worldPosition,
            distanceMeters = distanceMeters,
            looping = looping,
            active = active,
            timestampMs = timestampMs,
        )
        history.addFirst(entry)
        val cap = maxHistoryEntries.coerceAtLeast(1)
        while (history.size > cap) {
            val _ = history.removeLast()
        }
        return entryId
    }

    private fun updateHistoryLocked(
        entryId: Long,
        transform: (SoundHistoryEntry) -> SoundHistoryEntry,
    ) {
        for (index in history.indices) {
            val current = history[index]
            if (current.id == entryId) {
                history[index] = transform(current)
                return
            }
        }
    }

    private fun markAllHistoryInactiveLocked() {
        for (index in history.indices) {
            val current = history[index]
            if (current.active) {
                history[index] = current.copy(active = false)
            }
        }
    }

    private fun publishHistoryLocked() {
        _soundHistory = history.toList()
    }

    private fun dispatchBackendOps(ops: List<BackendOp>) {
        for (op in ops) {
            when (op) {
                is BackendOp.ListenerPose -> backend.setListenerPose(op.listener)

                is BackendOp.AcousticEnvironment -> backend.setAcousticEnvironment(op.environment)

                is BackendOp.Stop -> backend.stop(op.channel)

                is BackendOp.SetLoop -> {
                    if (!backend.setLoop(op.channel, op.loop) && !op.loop) {
                        backend.stop(op.channel)
                        onChannelFinished(op.channel)
                    }
                }

                is BackendOp.Volume -> backend.setVolume(op.channel, op.left, op.right)

                is BackendOp.Play -> backend.play(op.channel, op.soundId, op.loop, op.left, op.right, op.nonSpatial)

                is BackendOp.Spatial -> backend.setChannelSpatial(op.channel, op.spatial)

                is BackendOp.SourcePose -> backend.setSourcePose(op.channel, op.pose)
            }
        }
    }

    private fun <K, V> putBounded(map: LinkedHashMap<K, V>, key: K, value: V) {
        val _ = map.remove(key)
        map[key] = value
        if (map.size > MAX_METADATA_ENTRIES) {
            val it = map.entries.iterator()
            if (it.hasNext()) {
                val _ = it.next()
                it.remove()
            }
        }
    }

    private fun isLocalHud(scene: SceneStore, obj: SimObject?, selfLocalId: Long?): Boolean {
        if (obj == null || selfLocalId == null) return false
        val attachRoot = scene.attachmentRoot(obj) ?: return false
        return attachRoot.parentId == selfLocalId && AttachmentPoint.isHud(attachRoot.attachmentPoint)
    }

    private fun nonSpatialParams(gain: Float, master: Float): SpatialParams {
        val level = (gain.coerceIn(0f, 1f) * master).coerceIn(0f, 1f)
        return if (level >= 0.002f) {
            SpatialParams(left = level, right = level, distance = 0f, audible = true)
        } else {
            SpatialParams(left = 0f, right = 0f, distance = 0f, audible = false)
        }
    }

    private fun computeClampedVelocity(previous: Vec3?, current: Vec3, dtSec: Float?): Vec3 {
        if (previous == null || dtSec == null || !dtSec.isFinite()) return Vec3.ZERO
        if (dtSec < MIN_VELOCITY_DT_SEC || dtSec > MAX_VELOCITY_DT_SEC) return Vec3.ZERO
        val delta = current - previous
        val distance = delta.length()
        if (!distance.isFinite() || distance >= TELEPORT_JUMP_DISTANCE_METERS) return Vec3.ZERO
        val raw = delta * (1f / dtSec)
        val speed = raw.length()
        if (!speed.isFinite()) return Vec3.ZERO
        return if (speed > MAX_TRACKED_VELOCITY_MPS) raw * (MAX_TRACKED_VELOCITY_MPS / speed) else raw
    }

    private fun scale(p: SpatialParams, m: Float) = if (m >= 1f) p else p.copy(left = p.left * m, right = p.right * m, audible = p.audible && p.loudness * m >= 0.002f)

    companion object {
        const val ONE_SHOT_PATIENCE_MS = 8_000L
        const val ATTACHED_WAIT_TIMEOUT_MS = 60_000L
        const val MAX_METADATA_ENTRIES = 512
        const val MAX_QUEUED_SOUNDS_PER_OBJECT = 8
        const val DEFAULT_MAX_HISTORY_ENTRIES = 100
        const val MAX_TRACKED_VELOCITY_MPS = 120f
        const val TELEPORT_JUMP_DISTANCE_METERS = 32f
        private const val MIN_VELOCITY_DT_SEC = 1e-3f
        private const val MAX_VELOCITY_DT_SEC = 2.0f
        private const val SOURCE_GAIN_UNITY_EPSILON = 1e-4f
        private const val MAX_PARENT_DEPTH = 8
        private val NULL_UUID = UUID(0L, 0L)
    }
}

/** Sound happenings the simulator reports, in viewer terms. Positions are region-local metres. */
sealed class SoundEvent {
    /** A one-shot sound at a place (llTriggerSound and friends). */
    data class Trigger(val soundId: UUID, val objectId: UUID, val ownerId: UUID, val position: Vec3, val gain: Float) : SoundEvent()

    /** A sound attached to an object (llPlaySound / llLoopSound); [flags] are [app.linkpoint.core.scene.SoundFlags]. */
    data class Attached(
        val soundId: UUID,
        val objectId: UUID,
        val gain: Float,
        val flags: Int,
        val ownerId: UUID? = null,
    ) : SoundEvent()
    data class GainChange(val objectId: UUID, val gain: Float) : SoundEvent()

    /** Sounds worth fetching before they are triggered. */
    data class Preload(val soundIds: List<UUID>) : SoundEvent()
}
