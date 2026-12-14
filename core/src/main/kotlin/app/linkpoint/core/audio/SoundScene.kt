package app.linkpoint.core.audio

import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundFlags
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Plays sound channels. [channel] numbers are chosen by [SoundScene]; the backend reports a finished one-shot with [SoundScene.onChannelFinished]. */
interface SoundBackend {
    fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float)
    fun setVolume(channel: Int, left: Float, right: Float)
    fun stop(channel: Int)

    /** Optional: receives the listener's 3D world pose (position, forward, up) when sound channels are active. */
    fun setListenerPose(listener: Listener) {}

    /** Optional: receives per-channel 3D world and listener-relative coordinates plus attenuated gain. */
    fun setChannelSpatial(channel: Int, spatial: ChannelSpatialState) {}
}

/** Where sound data comes from. [request] must be cheap to call repeatedly (it is called every tick for sounds not yet ready). */
interface SoundAssets {
    fun request(soundId: UUID)
    fun isReady(soundId: UUID): Boolean
}

/** Snapshot of an actively playing 3D sound source for UI diagnostics and 1-tap object muting. */
data class ActiveSoundInfo(
    val objectId: UUID?,
    val ownerId: UUID?,
    val soundId: UUID,
    val label: String,
    val distanceMeters: Float,
    val loudness: Float,
    val looping: Boolean,
)

/**
 * Decides, several times a second, which sounds are audible and how loud, and drives a [SoundBackend] accordingly.
 *
 * Sources: sounds that objects carry in their updates (looping or play-once), sounds attached by AttachedSound messages, and
 * one-shot triggers. Each is placed in the region (linksets and attachments through their parents), run through
 * [SpatialAudio] against the [Listener], filtered against [mutedIds], and only the loudest [maxChannels] are played;
 * others are stopped and come back when they are loud enough again.
 */
class SoundScene(
    private val backend: SoundBackend,
    private val assets: SoundAssets,
    private val clock: () -> Long = System::currentTimeMillis,
    var maxChannels: Int = 16,
    private val mutedIds: () -> Set<UUID> = { emptySet() },
) {
    /** 0..1, applied on top of everything. */
    @Volatile var masterVolume: Float = 1f

    @Volatile var enabled: Boolean = true

    private sealed class Key {
        data class Obj(val id: UUID) : Key()
        data class Shot(val n: Long) : Key()
    }
    private class Channel(val key: Key, val id: Int, val soundId: UUID, val loop: Boolean)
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
        val soundId: UUID,
        val loop: Boolean,
        val worldPosition: Vec3,
        val params: SpatialParams,
    )

    private class AttachedEntry(
        val event: SoundEvent.Attached,
        val recordedAt: Long,
        var resolvedOnce: Boolean = false,
    )

    private sealed class BackendOp {
        data class ListenerPose(val listener: Listener) : BackendOp()
        data class Stop(val channel: Int) : BackendOp()
        data class Volume(val channel: Int, val left: Float, val right: Float) : BackendOp()
        data class Play(val channel: Int, val soundId: UUID, val loop: Boolean, val left: Float, val right: Float) : BackendOp()
        data class Spatial(val channel: Int, val spatial: ChannelSpatialState) : BackendOp()
    }

    private val lock = Any()
    private val backendLock = Any()
    private val shots = ArrayList<Shot>()
    private val channels = HashMap<Key, Channel>()
    private val channelKeys = HashMap<Int, Key>()
    private var nextChannel = 1
    private var nextShot = 1L

    /** Play-once object sounds that have already played: object -> sound. Cleared when the object stops carrying that sound. */
    private val playedOnce = HashMap<UUID, UUID>()
    private val attached = HashMap<UUID, AttachedEntry>()
    private val gainChanges = HashMap<UUID, Float>()

    @Volatile private var _activeSources: List<ActiveSoundInfo> = emptyList()

    val activeChannels: Int get() = synchronized(lock) { channels.size }
    val activeSources: List<ActiveSoundInfo> get() = _activeSources

    fun onEvent(e: SoundEvent) {
        synchronized(lock) {
            when (e) {
                is SoundEvent.Trigger -> {
                    shots += Shot(nextShot++, e.soundId, e.objectId, e.ownerId, e.position, e.gain, clock())
                    assets.request(e.soundId)
                }

                is SoundEvent.Attached -> {
                    gainChanges.remove(e.objectId)
                    if (e.flags and SoundFlags.STOP != 0) {
                        attached.remove(e.objectId)
                        playedOnce.remove(e.objectId)
                    } else {
                        attached[e.objectId] = AttachedEntry(e, clock())
                        assets.request(e.soundId)
                    }
                }

                is SoundEvent.GainChange -> gainChanges[e.objectId] = e.gain

                is SoundEvent.Preload -> e.soundIds.forEach(assets::request)
            }
        }
    }

    /** The backend reports a finished one-shot (looped channels never finish on their own). */
    fun onChannelFinished(channel: Int) {
        synchronized(lock) {
            val key = channelKeys.remove(channel) ?: return
            channels.remove(key)
        }
    }

    fun stopAll() {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                for (c in channels.values) ops += BackendOp.Stop(c.id)
                channels.clear()
                channelKeys.clear()
                shots.clear()
                attached.clear()
                gainChanges.clear()
                playedOnce.clear()
                _activeSources = emptyList()
            }
            dispatchBackendOps(ops)
        }
    }

    /** Re-evaluate everything for the current [listener] and [scene]. */
    fun tick(listener: Listener, scene: SceneStore) {
        val ops = ArrayList<BackendOp>()
        synchronized(backendLock) {
            synchronized(lock) {
                val master = masterVolume.coerceIn(0f, 1f)
                if (!enabled || master <= 0f) {
                    for (c in channels.values) ops += BackendOp.Stop(c.id)
                    channels.clear()
                    channelKeys.clear()
                    shots.clear()
                    _activeSources = emptyList()
                } else {
                    val now = clock()
                    val muted = mutedIds()
                    val wanted = ArrayList<Candidate>()

                    // ---- object sounds: from updates, and from AttachedSound messages for objects whose update names none
                    val seen = HashSet<UUID>()
                    fun consider(o: SimObject, soundId: UUID, loops: Boolean, baseGain: Float, radius: Float) {
                        val id = o.fullId ?: return
                        seen += id
                        if (id in muted || (o.ownerId != null && o.ownerId in muted)) return
                        val pos = scene.worldTransform(o)?.first ?: return
                        val gain = (gainChanges[id] ?: baseGain)
                        if (!loops && playedOnce[id] == soundId) return
                        val p = scale(SpatialAudio.spatialize(listener, pos, gain, radius), master)
                        if (!p.audible) return
                        if (!assets.isReady(soundId)) {
                            assets.request(soundId)
                            return
                        }
                        val label = o.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "Object ${id.toString().take(8)}"
                        wanted += Candidate(Key.Obj(id), id, o.ownerId, label, soundId, loops, pos, p)
                    }
                    for (o in scene.withSound()) {
                        val s = o.sound ?: continue
                        if (s.stopped) {
                            o.fullId?.let { playedOnce.remove(it) }
                            continue
                        }
                        consider(o, s.soundId, s.loops, s.gain, s.radius)
                    }
                    val it = attached.entries.iterator()
                    while (it.hasNext()) {
                        val (objId, entry) = it.next()
                        if (objId in seen) {
                            entry.resolvedOnce = true
                            continue
                        }
                        val o = scene.findByFullId(objId)
                        if (o == null) {
                            if (entry.resolvedOnce || now - entry.recordedAt > ATTACHED_WAIT_TIMEOUT_MS) {
                                it.remove()
                                gainChanges.remove(objId)
                                playedOnce.remove(objId)
                            }
                            continue
                        }
                        entry.resolvedOnce = true
                        val a = entry.event
                        consider(o, a.soundId, a.flags and SoundFlags.LOOP != 0, gainChanges[objId] ?: a.gain, o.sound?.radius ?: 0f)
                    }
                    // a play-once sound that went away may play again if it comes back
                    playedOnce.keys.retainAll(seen)

                    // ---- one-shots
                    val shotIter = shots.iterator()
                    while (shotIter.hasNext()) {
                        val sh = shotIter.next()
                        if (now - sh.createdAt > ONE_SHOT_PATIENCE_MS) {
                            shotIter.remove()
                            continue
                        }
                        if ((sh.objectId != null && sh.objectId in muted) || (sh.ownerId != null && sh.ownerId in muted)) {
                            shotIter.remove()
                            continue
                        }
                        val p = scale(SpatialAudio.spatialize(listener, sh.position, sh.gain), master)
                        if (!p.audible) {
                            shotIter.remove()
                            continue
                        } // out of earshot when it went off: it never will be audible
                        if (!assets.isReady(sh.soundId)) {
                            assets.request(sh.soundId)
                            continue
                        }
                        val label = sh.objectId?.let { scene.findByFullId(it)?.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty) }
                            ?: "Sound ${sh.soundId.toString().take(8)}"
                        wanted += Candidate(Key.Shot(sh.n), sh.objectId, sh.ownerId, label, sh.soundId, false, sh.position, p)
                    }

                    // ---- choose the loudest, then reconcile with what is playing
                    val chosen = wanted.sortedByDescending { it.params.loudness }.take(maxChannels)
                    val chosenKeys = chosen.map { it.key }.toSet()
                    if (chosen.isNotEmpty() || channels.isNotEmpty()) {
                        ops += BackendOp.ListenerPose(listener)
                    }
                    for (c in channels.values.toList()) {
                        if (c.key !in chosenKeys) {
                            ops += BackendOp.Stop(c.id)
                            channels.remove(c.key)
                            channelKeys.remove(c.id)
                        }
                    }
                    for (cand in chosen) {
                        val spatial = SpatialAudio.channelSpatialState(
                            listener = listener,
                            source = cand.worldPosition,
                            distance = cand.params.distance,
                            attenuation = cand.params.loudness,
                        )
                        val existing = channels[cand.key]
                        if (existing != null && existing.soundId == cand.soundId) {
                            ops += BackendOp.Volume(existing.id, cand.params.left, cand.params.right)
                            ops += BackendOp.Spatial(existing.id, spatial)
                            continue
                        }
                        if (existing != null) {
                            ops += BackendOp.Stop(existing.id)
                            channels.remove(cand.key)
                            channelKeys.remove(existing.id) // the object switched sounds
                        }
                        val id = nextChannel++
                        val ch = Channel(cand.key, id, cand.soundId, cand.loop)
                        channels[cand.key] = ch
                        channelKeys[id] = cand.key
                        ops += BackendOp.Play(id, cand.soundId, cand.loop, cand.params.left, cand.params.right)
                        ops += BackendOp.Spatial(id, spatial)
                        when (val k = cand.key) {
                            is Key.Shot -> shots.removeAll { it.n == k.n }
                            is Key.Obj -> if (!cand.loop) playedOnce[k.id] = cand.soundId
                        }
                    }
                    _activeSources = chosen.map { c ->
                        ActiveSoundInfo(
                            objectId = c.objectId,
                            ownerId = c.ownerId,
                            soundId = c.soundId,
                            label = c.label,
                            distanceMeters = c.params.distance,
                            loudness = c.params.loudness,
                            looping = c.loop,
                        )
                    }
                }
            }
            dispatchBackendOps(ops)
        }
    }

    private fun dispatchBackendOps(ops: List<BackendOp>) {
        for (op in ops) {
            when (op) {
                is BackendOp.ListenerPose -> backend.setListenerPose(op.listener)
                is BackendOp.Stop -> backend.stop(op.channel)
                is BackendOp.Volume -> backend.setVolume(op.channel, op.left, op.right)
                is BackendOp.Play -> backend.play(op.channel, op.soundId, op.loop, op.left, op.right)
                is BackendOp.Spatial -> backend.setChannelSpatial(op.channel, op.spatial)
            }
        }
    }

    private fun scale(p: SpatialParams, m: Float) = if (m >= 1f) p else p.copy(left = p.left * m, right = p.right * m, audible = p.audible && p.loudness * m >= 0.002f)

    companion object {
        const val ONE_SHOT_PATIENCE_MS = 8_000L
        const val ATTACHED_WAIT_TIMEOUT_MS = 60_000L
    }
}
