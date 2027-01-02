package app.linkpoint.core.scene

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.EnumMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Anomaly category detected by [GriefGuardCoordinator]. */
enum class GriefGuardAnomalyKind {
    PARTICLE_FLOOD,
    SOUND_SPAM,
    AVATAR_CRASHER_ARC,
    AVATAR_ATTACHMENT_BURST,
    CHAT_FLOOD,
    IM_FLOOD,
    SCRIPT_DIALOG_FLOOD,
    OFFER_FLOOD,
    TELEPORT_LURE_FLOOD,
    NEWLINE_FLOOD,
    VISUAL_STROBE,
    ;

    val isCommunicationSpam: Boolean
        get() = when (this) {
            CHAT_FLOOD,
            IM_FLOOD,
            SCRIPT_DIALOG_FLOOD,
            OFFER_FLOOD,
            TELEPORT_LURE_FLOOD,
            NEWLINE_FLOOD,
            -> true

            PARTICLE_FLOOD,
            SOUND_SPAM,
            AVATAR_CRASHER_ARC,
            AVATAR_ATTACHMENT_BURST,
            VISUAL_STROBE,
            -> false
        }
}

/** Communication channel tracked by [GriefGuardCoordinator]'s anti-spam engine. */
enum class GriefGuardSpamChannel {
    CHAT,
    IM,
    SCRIPT_DIALOG,
    OFFER,
    TELEPORT_LURE,
    ;

    val floodAnomalyKind: GriefGuardAnomalyKind
        get() = when (this) {
            CHAT -> GriefGuardAnomalyKind.CHAT_FLOOD
            IM -> GriefGuardAnomalyKind.IM_FLOOD
            SCRIPT_DIALOG -> GriefGuardAnomalyKind.SCRIPT_DIALOG_FLOOD
            OFFER -> GriefGuardAnomalyKind.OFFER_FLOOD
            TELEPORT_LURE -> GriefGuardAnomalyKind.TELEPORT_LURE_FLOOD
        }
}

/** Typed metric payload explaining why [GriefGuardCoordinator] quarantined a source. */
sealed interface GriefGuardIncidentDetail {
    data class ParticleFlood(
        val spriteCount: Int,
        val budgetSharePercent: Int? = null,
    ) : GriefGuardIncidentDetail

    data class SoundSpam(
        val triggeredCount: Int,
        val windowSeconds: Long,
    ) : GriefGuardIncidentDetail

    data class AvatarCrasherArc(
        val arcScore: Int,
        val attachmentCount: Int,
    ) : GriefGuardIncidentDetail

    data class AvatarAttachmentBurst(
        val burstDelta: Int,
    ) : GriefGuardIncidentDetail

    data class EventFlood(
        val eventCount: Int,
        val windowSeconds: Long,
        val channel: GriefGuardSpamChannel,
    ) : GriefGuardIncidentDetail

    data class NewlineFlood(
        val newlineCount: Int,
        val channel: GriefGuardSpamChannel,
    ) : GriefGuardIncidentDetail

    data class VisualStrobe(
        val flashHz: Float,
        val sustainedMs: Long = 0L,
    ) : GriefGuardIncidentDetail
}

/** Live-updatable anti-spam thresholds matching Firestorm's rolling-window and newline rules. */
data class GriefGuardAntiSpamConfig(
    /** Master toggle for chat, IM, script dialog, offer, and teleport lure anti-spam. */
    val enabled: Boolean = true,
    /** Number of events from a single source inside [windowSeconds] that triggers quarantine. */
    val eventThreshold: Int = DEFAULT_EVENT_THRESHOLD,
    /** Rolling window length in seconds for communication event bursts. */
    val windowSeconds: Int = DEFAULT_WINDOW_SECONDS,
    /** Maximum newline characters allowed in a single chat or IM message before quarantine. */
    val newlineCap: Int = DEFAULT_NEWLINE_CAP,
    /** Whether objects owned by `selfAvatarId` are subject to anti-spam checks (Firestorm `FSUseAntiSpamMine`). */
    val includeOwnObjects: Boolean = false,
) {
    companion object {
        const val DEFAULT_EVENT_THRESHOLD = 10
        const val DEFAULT_WINDOW_SECONDS = 2
        const val DEFAULT_NEWLINE_CAP = 70
    }
}

/** Result of evaluating an incoming communication event against [GriefGuardCoordinator]. */
data class GriefGuardCommunicationDecision(
    val blocked: Boolean,
    val incident: GriefGuardIncident? = null,
)

/** Tunable thresholds for automated GriefGuard anomaly detection and temporary quarantine. */
data class GriefGuardConfig(
    /** Rolling detection window in milliseconds (default 2 seconds). */
    val windowMs: Long = 2_000L,
    /** Per-emitter sprite count that qualifies as a particle flood when sustained. */
    val particleSpriteCountThreshold: Int = 280,
    /** Fraction of global `maxParticles` budget occupied by a single emitter to qualify as a flood. */
    val particleBudgetShareThreshold: Float = 0.65f,
    /** Minimum global `maxParticles` budget required before budget-share checks apply. */
    val particleBudgetShareMinCap: Int = 64,
    /** How long an emitter must exceed particle thresholds before auto-quarantine (ms). */
    val particleSustainedDurationMs: Long = 1_000L,
    /** Instant flood sprite threshold when emitter also consumes >= 80% of budget. */
    val particleInstantFloodSpriteThreshold: Int = 360,
    /** Number of `SoundEvent.Trigger` bursts from one object or owner inside [windowMs] to quarantine. */
    val soundTriggerBurstThreshold: Int = 12,
    /** Extreme Avatar Rendering Cost (ARC) ceiling that triggers crasher quarantine. */
    val crasherArcThreshold: Int = AvatarComplexity.DEFAULT_CRASHER_COMPLEXITY_THRESHOLD,
    /** Rapid net positive attachment count burst inside [windowMs] that triggers quarantine. */
    val attachmentBurstThreshold: Int = 15,
    /** High-contrast texture or emissive cycling rate (Hz) that qualifies as a visual strobe. */
    val visualStrobeHzThreshold: Float = 3.0f,
    /** How long an object must exceed [visualStrobeHzThreshold] inside [windowMs] before quarantine (ms). */
    val visualStrobeSustainedDurationMs: Long = 1_500L,
    /** Maximum number of retained incident snapshots. */
    val maxIncidents: Int = 64,
    /** Maximum tracked telemetry keys per channel to bound memory on crowded regions. */
    val maxTrackedSources: Int = 512,
)

/**
 * Structured incident snapshot captured when [GriefGuardCoordinator] automatically quarantines
 * a griefing source, ready for Undo/Restore, permanent blacklist promotion, or pre-filling
 * `ReportAbuseDialog` without auto-submitting.
 */
data class GriefGuardIncident(
    val id: Long,
    val targetId: UUID,
    val targetType: AssetBlacklistType,
    val offenderId: UUID? = null,
    val offenderName: String? = null,
    val objectId: UUID? = null,
    val objectName: String? = null,
    val soundId: UUID? = null,
    val reason: GriefGuardAnomalyKind,
    val detail: GriefGuardIncidentDetail,
    val timestampMs: Long,
    val regionName: String,
    val regionId: UUID? = null,
    val position: Vec3? = null,
    val restored: Boolean = false,
    val promotedPermanent: Boolean = false,
    val promotedWatchlist: Boolean = false,
)

/** Immutable reactive state snapshot exposed by [GriefGuardCoordinator]. */
data class GriefGuardState(
    val incidents: List<GriefGuardIncident> = emptyList(),
    val latestBannerIncident: GriefGuardIncident? = null,
    val sessionExemptIds: Set<UUID> = emptySet(),
    val quarantinedAvatarIds: Set<UUID> = emptySet(),
) {
    val activeIncidentCount: Int
        get() = incidents.count { !it.restored && !it.promotedPermanent }
}

/**
 * Thread-safe unified anomaly detector and auto-quarantine coordinator tracking rolling-window
 * telemetry per object UUID and owner UUID across particles, 3D audio triggers, and avatar
 * complexity / attachment bursts.
 *
 * Guardrails:
 * - Never quarantines `selfAvatarId` or worn local HUD attachments, enforcing
 *   [AssetBlacklistStore.isValidTarget].
 * - Writes only session-only temporary entries via [AssetBlacklistStore.addTemporary].
 * - Keeps per-frame telemetry hooks O(1) with lock-free fast paths for normal sources.
 * - Restoring a quarantined UUID removes it from [AssetBlacklistStore] and marks it session-exempt
 *   so legitimate venues/emitters are not re-quarantined during the same session.
 */
class GriefGuardCoordinator(
    private val blacklistStore: AssetBlacklistStore,
    private val clock: () -> Long = System::currentTimeMillis,
    val config: GriefGuardConfig = GriefGuardConfig(),
    private val selfAvatarIdProvider: () -> UUID? = { null },
    private val regionNameProvider: () -> String = { "—" },
    private val regionIdProvider: () -> UUID? = { null },
    private val nameResolver: (UUID) -> String? = { null },
    initialAntiSpamConfig: GriefGuardAntiSpamConfig = GriefGuardAntiSpamConfig(),
) {
    @Volatile
    var antiSpamConfig: GriefGuardAntiSpamConfig = initialAntiSpamConfig
        private set

    /** Updates live communication anti-spam thresholds immediately without relogging. */
    fun updateAntiSpamConfig(next: GriefGuardAntiSpamConfig) {
        antiSpamConfig = next
    }
    private class ParticleStreak(
        @Volatile var firstExceedMs: Long,
        @Volatile var lastSeenMs: Long,
    )

    private class SoundRing(capacity: Int) {
        val timestamps = LongArray(capacity.coerceAtLeast(1))
        var head = 0
        var count = 0

        fun recordAndCountWithinWindow(nowMs: Long, windowMs: Long): Int {
            timestamps[head] = nowMs
            head = (head + 1) % timestamps.size
            if (count < timestamps.size) count++
            val cutoff = nowMs - windowMs
            var inWindow = 0
            for (i in 0 until count) {
                if (timestamps[i] >= cutoff) inWindow++
            }
            return inWindow
        }
    }

    private class AttachmentBurstTracker(
        var lastAttachmentCount: Int,
        var windowStartMs: Long,
        var positiveDeltaInWindow: Int,
    )

    private val stateLock = Any()
    private val nextIncidentId = AtomicLong(1L)

    // Fast lock-free lookup sets for hot per-frame paths.
    private val exemptIds = ConcurrentHashMap.newKeySet<UUID>()
    private val quarantinedTargets = ConcurrentHashMap.newKeySet<UUID>()
    private val quarantinedAvatars = ConcurrentHashMap.newKeySet<UUID>()

    // Bounded rolling-window telemetry maps.
    private val particleStreaks = ConcurrentHashMap<UUID, ParticleStreak>()
    private val strobeStreaks = ConcurrentHashMap<UUID, ParticleStreak>()
    private val soundObjectRings = ConcurrentHashMap<UUID, SoundRing>()
    private val soundOwnerRings = ConcurrentHashMap<UUID, SoundRing>()
    private val avatarBurstTrackers = ConcurrentHashMap<UUID, AttachmentBurstTracker>()
    private val spamChannelRings: EnumMap<GriefGuardSpamChannel, ConcurrentHashMap<UUID, SoundRing>> =
        EnumMap<GriefGuardSpamChannel, ConcurrentHashMap<UUID, SoundRing>>(GriefGuardSpamChannel::class.java).apply {
            for (channel in GriefGuardSpamChannel.entries) {
                this[channel] = ConcurrentHashMap()
            }
        }

    private val incidentList = ArrayList<GriefGuardIncident>()
    private var bannerIncident: GriefGuardIncident? = null

    private val _state = MutableStateFlow(GriefGuardState())
    val state: StateFlow<GriefGuardState> = _state.asStateFlow()

    /** Lock-free check whether [id] was restored by the user and exempted for this session. */
    fun isSessionExempt(id: UUID?): Boolean = id != null && id in exemptIds

    /** Lock-free check whether [id] is currently auto-quarantined in this session. */
    fun isQuarantined(id: UUID?): Boolean = id != null && id in quarantinedTargets

    /** Lock-free check whether [avatarId] is currently forced into JellyDoll quarantine. */
    fun isAvatarQuarantined(avatarId: UUID?): Boolean = avatarId != null && avatarId in quarantinedAvatars

    /**
     * Records per-frame particle emitter telemetry from `SharedParticleStepCoordinator.step`.
     *
     * O(1) per emitter. Returns a newly created [GriefGuardIncident] if the emitter crossed
     * the flood threshold and was temporarily quarantined on this frame, or `null` otherwise.
     */
    fun recordParticleEmission(
        objectId: UUID?,
        ownerId: UUID?,
        spriteCount: Int,
        maxParticles: Int,
        objectName: String? = null,
        position: Vec3? = null,
        isSelfAttachment: Boolean = false,
    ): GriefGuardIncident? {
        if (isSelfAttachment || objectId == null || spriteCount <= 0) return null
        val selfId = selfAvatarIdProvider()
        if (!AssetBlacklistStore.isValidTarget(objectId, selfId)) return null
        if (objectId in exemptIds || (ownerId != null && ownerId in exemptIds)) return null
        if (objectId in quarantinedTargets) return null

        val budgetShare = if (maxParticles >= config.particleBudgetShareMinCap) {
            spriteCount.toFloat() / maxParticles.toFloat()
        } else {
            0f
        }
        val exceedsCount = spriteCount >= config.particleSpriteCountThreshold
        val exceedsShare = budgetShare >= config.particleBudgetShareThreshold

        if (!exceedsCount && !exceedsShare) {
            val _ = particleStreaks.remove(objectId)
            return null
        }

        val now = clock()
        if (particleStreaks.size >= config.maxTrackedSources && !particleStreaks.containsKey(objectId)) {
            pruneStaleParticleStreaks(now)
        }
        val streak = particleStreaks.compute(objectId) { _, existing ->
            if (existing == null || now - existing.lastSeenMs > config.windowMs) {
                ParticleStreak(firstExceedMs = now, lastSeenMs = now)
            } else {
                existing.lastSeenMs = now
                existing
            }
        } ?: return null

        val sustainedMs = now - streak.firstExceedMs
        val instantFlood = spriteCount >= config.particleInstantFloodSpriteThreshold && budgetShare >= 0.80f
        if (!instantFlood && sustainedMs < config.particleSustainedDurationMs) {
            return null
        }

        val _ = particleStreaks.remove(objectId)
        val sharePct = (budgetShare * 100f).toInt().coerceIn(0, 100)
        val detail = GriefGuardIncidentDetail.ParticleFlood(
            spriteCount = spriteCount,
            budgetSharePercent = sharePct.takeIf { it > 0 },
        )
        return quarantineSource(
            targetId = objectId,
            targetType = AssetBlacklistType.OBJECT,
            offenderId = ownerId?.takeIf { AssetBlacklistStore.isValidTarget(it, selfId) },
            objectId = objectId,
            objectName = objectName,
            soundId = null,
            reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
            detail = detail,
            nowMs = now,
            position = position,
            selfId = selfId,
            forceAvatarJellyDoll = false,
        )
    }

    /**
     * Records per-frame visual strobe telemetry (discrete animated texture flips or rapid
     * emissive cycling) from `FilamentTextureAnimStepper.stepObject`.
     *
     * O(1) and lock-free for normal objects below [GriefGuardConfig.visualStrobeHzThreshold].
     * Never quarantines `selfAvatarId`, self-attachments, or worn local HUDs. Quarantines only
     * the offending object via [AssetBlacklistStore.addTemporary] once sustained within
     * [GriefGuardConfig.windowMs].
     */
    fun recordVisualStrobe(
        objectId: UUID?,
        ownerId: UUID?,
        flashHz: Float,
        objectName: String? = null,
        position: Vec3? = null,
        isSelfAttachment: Boolean = false,
        isLocalHud: Boolean = false,
    ): GriefGuardIncident? {
        if (isSelfAttachment || isLocalHud || objectId == null) return null
        if (!flashHz.isFinite() || flashHz <= config.visualStrobeHzThreshold) {
            if (strobeStreaks.containsKey(objectId)) {
                val _ = strobeStreaks.remove(objectId)
            }
            return null
        }
        val selfId = selfAvatarIdProvider()
        if (!AssetBlacklistStore.isValidTarget(objectId, selfId)) return null
        if (objectId in exemptIds || (ownerId != null && ownerId in exemptIds)) return null
        if (objectId in quarantinedTargets) return null

        val now = clock()
        if (strobeStreaks.size >= config.maxTrackedSources && !strobeStreaks.containsKey(objectId)) {
            pruneStaleStreaks(strobeStreaks, now)
        }
        val streak = strobeStreaks.compute(objectId) { _, existing ->
            if (existing == null || now - existing.lastSeenMs > config.windowMs) {
                ParticleStreak(firstExceedMs = now, lastSeenMs = now)
            } else {
                existing.lastSeenMs = now
                existing
            }
        } ?: return null

        val sustainedMs = now - streak.firstExceedMs
        if (sustainedMs < config.visualStrobeSustainedDurationMs) {
            return null
        }

        val _ = strobeStreaks.remove(objectId)
        return quarantineSource(
            targetId = objectId,
            targetType = AssetBlacklistType.OBJECT,
            offenderId = ownerId?.takeIf { AssetBlacklistStore.isValidTarget(it, selfId) },
            objectId = objectId,
            objectName = objectName,
            soundId = null,
            reason = GriefGuardAnomalyKind.VISUAL_STROBE,
            detail = GriefGuardIncidentDetail.VisualStrobe(
                flashHz = flashHz,
                sustainedMs = sustainedMs,
            ),
            nowMs = now,
            position = position,
            selfId = selfId,
            forceAvatarJellyDoll = false,
        )
    }

    /**
     * Records a `SoundEvent.Trigger` occurrence from `SoundScene.onEvent`.
     *
     * O(1) bounded ring buffer per object/owner. Never quarantines worn local HUDs or
     * `selfAvatarId`. Returns a [GriefGuardIncident] when the burst threshold is exceeded.
     */
    fun recordSoundTrigger(
        objectId: UUID?,
        ownerId: UUID?,
        soundId: UUID,
        position: Vec3? = null,
        objectName: String? = null,
        isLocalHud: Boolean = false,
    ): GriefGuardIncident? {
        if (isLocalHud) return null
        val selfId = selfAvatarIdProvider()
        // Never quarantine the resident's own avatar or sound triggers emitted by self.
        if (selfId != null && (objectId == selfId || (objectId == null && ownerId == selfId))) {
            return null
        }

        val validObjectId = objectId?.takeIf { AssetBlacklistStore.isValidTarget(it, selfId) }
        val validOwnerId = ownerId?.takeIf { AssetBlacklistStore.isValidTarget(it, selfId) }
        val validSoundId = soundId.takeIf { AssetBlacklistStore.isValidTarget(it, selfId) }

        if (
            (validObjectId != null && validObjectId in exemptIds) ||
            (validOwnerId != null && validOwnerId in exemptIds) ||
            (validSoundId != null && validSoundId in exemptIds)
        ) {
            return null
        }
        if (
            (validObjectId != null && validObjectId in quarantinedTargets) ||
            (validOwnerId != null && validOwnerId in quarantinedTargets) ||
            (validSoundId != null && validSoundId in quarantinedTargets)
        ) {
            return null
        }

        val now = clock()
        var triggeredCount = 0
        var targetId: UUID? = null
        var targetType = AssetBlacklistType.OBJECT

        if (validObjectId != null) {
            if (soundObjectRings.size >= config.maxTrackedSources && !soundObjectRings.containsKey(validObjectId)) {
                soundObjectRings.clear()
            }
            val ring = soundObjectRings.computeIfAbsent(validObjectId) { SoundRing(config.soundTriggerBurstThreshold) }
            val count = synchronized(ring) { ring.recordAndCountWithinWindow(now, config.windowMs) }
            if (count >= config.soundTriggerBurstThreshold) {
                triggeredCount = count
                targetId = validObjectId
                targetType = AssetBlacklistType.OBJECT
            }
        }

        if (targetId == null && validOwnerId != null) {
            if (soundOwnerRings.size >= config.maxTrackedSources && !soundOwnerRings.containsKey(validOwnerId)) {
                soundOwnerRings.clear()
            }
            val ring = soundOwnerRings.computeIfAbsent(validOwnerId) { SoundRing(config.soundTriggerBurstThreshold) }
            val count = synchronized(ring) { ring.recordAndCountWithinWindow(now, config.windowMs) }
            if (count >= config.soundTriggerBurstThreshold) {
                triggeredCount = count
                targetId = validOwnerId
                targetType = AssetBlacklistType.AVATAR
            }
        }

        if (targetId == null && validObjectId == null && validOwnerId == null && validSoundId != null) {
            if (soundObjectRings.size >= config.maxTrackedSources && !soundObjectRings.containsKey(validSoundId)) {
                soundObjectRings.clear()
            }
            val ring = soundObjectRings.computeIfAbsent(validSoundId) { SoundRing(config.soundTriggerBurstThreshold) }
            val count = synchronized(ring) { ring.recordAndCountWithinWindow(now, config.windowMs) }
            if (count >= config.soundTriggerBurstThreshold) {
                triggeredCount = count
                targetId = validSoundId
                targetType = AssetBlacklistType.SOUND
            }
        }

        val resolvedTarget = targetId ?: return null
        val _ = soundObjectRings.remove(resolvedTarget)
        val _ = soundOwnerRings.remove(resolvedTarget)

        val windowSec = (config.windowMs / 1000L).coerceAtLeast(1L)
        return quarantineSource(
            targetId = resolvedTarget,
            targetType = targetType,
            offenderId = validOwnerId,
            objectId = validObjectId,
            objectName = objectName,
            soundId = validSoundId,
            reason = GriefGuardAnomalyKind.SOUND_SPAM,
            detail = GriefGuardIncidentDetail.SoundSpam(
                triggeredCount = triggeredCount,
                windowSeconds = windowSec,
            ),
            nowMs = now,
            position = position,
            selfId = selfId,
            forceAvatarJellyDoll = false,
        )
    }

    /**
     * Records an evaluated [AvatarComplexityReport] from `SharedAvatarPoseCoordinator`.
     *
     * Flags extreme crasher ARC spikes or rapid body-attachment bursts, forcing JellyDoll
     * fallback and writing a temporary quarantine record. Never quarantines `selfAvatarId`.
     */
    fun recordAvatarComplexity(
        avatarId: UUID,
        report: AvatarComplexityReport,
        avatarName: String? = null,
        position: Vec3? = null,
        isSelf: Boolean = false,
    ): GriefGuardIncident? {
        if (isSelf) return null
        val selfId = selfAvatarIdProvider()
        if (!AssetBlacklistStore.isValidTarget(avatarId, selfId)) return null
        if (avatarId in exemptIds || avatarId in quarantinedAvatars) return null

        val now = clock()
        val isCrasher = report.isCrasherSpike ||
            (config.crasherArcThreshold > 0 && report.score >= config.crasherArcThreshold)

        if (isCrasher) {
            val topAttachment = report.attachments.firstOrNull()
            return quarantineSource(
                targetId = avatarId,
                targetType = AssetBlacklistType.AVATAR,
                offenderId = avatarId,
                offenderNameOverride = avatarName,
                objectId = topAttachment?.fullId,
                objectName = topAttachment?.displayName,
                soundId = null,
                reason = GriefGuardAnomalyKind.AVATAR_CRASHER_ARC,
                detail = GriefGuardIncidentDetail.AvatarCrasherArc(
                    arcScore = report.score,
                    attachmentCount = report.attachmentCount,
                ),
                nowMs = now,
                position = position,
                selfId = selfId,
                forceAvatarJellyDoll = true,
            )
        }

        // Track rapid positive attachment bursts within rolling window.
        if (avatarBurstTrackers.size >= config.maxTrackedSources && !avatarBurstTrackers.containsKey(avatarId)) {
            avatarBurstTrackers.clear()
        }
        val tracker = avatarBurstTrackers.computeIfAbsent(avatarId) {
            AttachmentBurstTracker(
                lastAttachmentCount = report.attachmentCount,
                windowStartMs = now,
                positiveDeltaInWindow = 0,
            )
        }
        val burstDelta = synchronized(tracker) {
            if (now - tracker.windowStartMs > config.windowMs) {
                tracker.windowStartMs = now
                tracker.positiveDeltaInWindow = 0
            }
            val delta = report.attachmentCount - tracker.lastAttachmentCount
            tracker.lastAttachmentCount = report.attachmentCount
            if (delta > 0) {
                tracker.positiveDeltaInWindow += delta
            }
            tracker.positiveDeltaInWindow
        }

        if (burstDelta >= config.attachmentBurstThreshold) {
            val _ = avatarBurstTrackers.remove(avatarId)
            val topAttachment = report.attachments.firstOrNull()
            return quarantineSource(
                targetId = avatarId,
                targetType = AssetBlacklistType.AVATAR,
                offenderId = avatarId,
                offenderNameOverride = avatarName,
                objectId = topAttachment?.fullId,
                objectName = topAttachment?.displayName,
                soundId = null,
                reason = GriefGuardAnomalyKind.AVATAR_ATTACHMENT_BURST,
                detail = GriefGuardIncidentDetail.AvatarAttachmentBurst(
                    burstDelta = burstDelta,
                ),
                nowMs = now,
                position = position,
                selfId = selfId,
                forceAvatarJellyDoll = true,
            )
        }

        return null
    }

    /**
     * Evaluates an incoming communication event (local/object chat, IM, script dialog/question,
     * inventory/group/friend offer, or teleport lure/request) against rolling-window flood limits
     * and newline-bomb caps.
     *
     * Hot-path checks are O(1) and lock-free for non-flooding or exempt sources.
     * Never auto-quarantines `selfAvatarId`, worn local HUDs, Linden accounts, simulator system
     * messages, or own objects unless [GriefGuardAntiSpamConfig.includeOwnObjects] is enabled.
     */
    fun recordCommunicationEvent(
        channel: GriefGuardSpamChannel,
        sourceId: UUID?,
        ownerId: UUID? = null,
        sourceName: String? = null,
        ownerName: String? = null,
        isObject: Boolean = false,
        isWornHud: Boolean = false,
        isSystemMessage: Boolean = false,
        isLinden: Boolean = false,
        messageText: String? = null,
        position: Vec3? = null,
    ): GriefGuardCommunicationDecision {
        val antiSpam = antiSpamConfig
        if (!antiSpam.enabled || isSystemMessage || isLinden || isWornHud) {
            return GriefGuardCommunicationDecision(blocked = false)
        }
        val selfId = selfAvatarIdProvider()
        if (sourceId == null || !AssetBlacklistStore.isValidTarget(sourceId, selfId)) {
            return GriefGuardCommunicationDecision(blocked = false)
        }
        if (isObject && selfId != null && ownerId == selfId && !antiSpam.includeOwnObjects) {
            return GriefGuardCommunicationDecision(blocked = false)
        }
        if (sourceId in exemptIds || (ownerId != null && ownerId in exemptIds)) {
            return GriefGuardCommunicationDecision(blocked = false)
        }
        if (sourceId in quarantinedTargets || (ownerId != null && ownerId in quarantinedTargets)) {
            return GriefGuardCommunicationDecision(blocked = true, incident = null)
        }

        val now = clock()
        val targetType = if (isObject) AssetBlacklistType.OBJECT else AssetBlacklistType.AVATAR
        val validOwnerId = ownerId?.takeIf { AssetBlacklistStore.isValidTarget(it, selfId) }
        val resolvedOffenderId = if (isObject) validOwnerId else sourceId
        val resolvedOffenderName = if (isObject) ownerName else sourceName
        val resolvedObjectId = if (isObject) sourceId else null
        val resolvedObjectName = if (isObject) sourceName else null

        if (messageText != null && antiSpam.newlineCap > 0) {
            val newlineCount = countNewlines(messageText)
            if (newlineCount > antiSpam.newlineCap) {
                val incident = quarantineSource(
                    targetId = sourceId,
                    targetType = targetType,
                    offenderId = resolvedOffenderId,
                    offenderNameOverride = resolvedOffenderName,
                    objectId = resolvedObjectId,
                    objectName = resolvedObjectName,
                    soundId = null,
                    reason = GriefGuardAnomalyKind.NEWLINE_FLOOD,
                    detail = GriefGuardIncidentDetail.NewlineFlood(
                        newlineCount = newlineCount,
                        channel = channel,
                    ),
                    nowMs = now,
                    position = position,
                    selfId = selfId,
                    forceAvatarJellyDoll = false,
                )
                return GriefGuardCommunicationDecision(blocked = true, incident = incident)
            }
        }

        val threshold = antiSpam.eventThreshold
        if (threshold <= 0) {
            return GriefGuardCommunicationDecision(blocked = false)
        }
        val windowSeconds = antiSpam.windowSeconds.coerceAtLeast(1)
        val windowMs = windowSeconds * 1_000L
        val channelMap = spamChannelRings[channel] ?: return GriefGuardCommunicationDecision(blocked = false)
        if (channelMap.size >= config.maxTrackedSources && !channelMap.containsKey(sourceId)) {
            channelMap.clear()
        }
        val ring = channelMap.compute(sourceId) { _, existing ->
            if (existing == null || existing.timestamps.size != threshold) {
                SoundRing(threshold)
            } else {
                existing
            }
        } ?: return GriefGuardCommunicationDecision(blocked = false)

        val count = synchronized(ring) { ring.recordAndCountWithinWindow(now, windowMs) }
        if (count >= threshold) {
            val _ = channelMap.remove(sourceId)
            val incident = quarantineSource(
                targetId = sourceId,
                targetType = targetType,
                offenderId = resolvedOffenderId,
                offenderNameOverride = resolvedOffenderName,
                objectId = resolvedObjectId,
                objectName = resolvedObjectName,
                soundId = null,
                reason = channel.floodAnomalyKind,
                detail = GriefGuardIncidentDetail.EventFlood(
                    eventCount = count,
                    windowSeconds = windowSeconds.toLong(),
                    channel = channel,
                ),
                nowMs = now,
                position = position,
                selfId = selfId,
                forceAvatarJellyDoll = false,
            )
            return GriefGuardCommunicationDecision(blocked = true, incident = incident)
        }

        return GriefGuardCommunicationDecision(blocked = false)
    }

    /**
     * Clears all temporary (non-permanent) session quarantines and rolling anti-spam counters,
     * returning the number of unblocked targets.
     */
    fun unblockAllTemporary(
        removeFromBlacklist: (UUID) -> Boolean = { blacklistStore.remove(it) },
    ): Int {
        val permanentIds = HashSet<UUID>()
        val temporaryTargets = HashSet<UUID>()
        synchronized(stateLock) {
            for (inc in incidentList) {
                if (inc.promotedPermanent) {
                    permanentIds.add(inc.targetId)
                } else if (!inc.restored) {
                    temporaryTargets.add(inc.targetId)
                }
            }
        }
        for (id in quarantinedTargets) {
            if (id !in permanentIds) {
                temporaryTargets.add(id)
            }
        }
        var unblockedCount = 0
        for (targetId in temporaryTargets) {
            val _ = removeFromBlacklist(targetId)
            val _ = quarantinedTargets.remove(targetId)
            val _ = quarantinedAvatars.remove(targetId)
            val _ = particleStreaks.remove(targetId)
            val _ = strobeStreaks.remove(targetId)
            val _ = soundObjectRings.remove(targetId)
            val _ = soundOwnerRings.remove(targetId)
            val _ = avatarBurstTrackers.remove(targetId)
            unblockedCount++
        }
        for (channelMap in spamChannelRings.values) {
            channelMap.clear()
        }
        synchronized(stateLock) {
            for (i in incidentList.indices) {
                val inc = incidentList[i]
                if (!inc.promotedPermanent && !inc.restored) {
                    incidentList[i] = inc.copy(restored = true)
                }
            }
            if (bannerIncident != null && bannerIncident?.targetId !in permanentIds) {
                bannerIncident = null
            }
            publishStateLocked()
        }
        return unblockedCount
    }

    private fun countNewlines(text: String): Int {
        var count = 0
        for (i in 0 until text.length) {
            if (text[i] == '\n') count++
        }
        return count
    }

    /**
     * Restores a previously quarantined [targetId], removing it from [AssetBlacklistStore]
     * (via [removeFromBlacklist]) and exempting it for the rest of the session so it is not
     * re-quarantined.
     */
    fun restoreIncident(
        targetId: UUID,
        removeFromBlacklist: (UUID) -> Boolean = { blacklistStore.remove(it) },
    ): Boolean {
        val removed = removeFromBlacklist(targetId)
        val _ = exemptIds.add(targetId)
        val _ = quarantinedTargets.remove(targetId)
        val _ = quarantinedAvatars.remove(targetId)
        val _ = particleStreaks.remove(targetId)
        val _ = strobeStreaks.remove(targetId)
        val _ = soundObjectRings.remove(targetId)
        val _ = soundOwnerRings.remove(targetId)
        val _ = avatarBurstTrackers.remove(targetId)
        for (channelMap in spamChannelRings.values) {
            val _ = channelMap.remove(targetId)
        }

        var updatedAny = false
        synchronized(stateLock) {
            for (i in incidentList.indices) {
                val inc = incidentList[i]
                if (inc.targetId == targetId && !inc.restored) {
                    incidentList[i] = inc.copy(restored = true)
                    updatedAny = true
                }
            }
            if (bannerIncident?.targetId == targetId) {
                bannerIncident = null
            }
            publishStateLocked()
        }
        return removed || updatedAny
    }

    /** Marks a quarantined UUID as exempted if removed manually outside [restoreIncident]. */
    fun markSessionExempt(targetId: UUID) {
        if (targetId !in quarantinedTargets && targetId !in quarantinedAvatars) return
        val _ = exemptIds.add(targetId)
        val _ = quarantinedTargets.remove(targetId)
        val _ = quarantinedAvatars.remove(targetId)
        synchronized(stateLock) {
            for (i in incidentList.indices) {
                val inc = incidentList[i]
                if (inc.targetId == targetId && !inc.restored) {
                    incidentList[i] = inc.copy(restored = true)
                }
            }
            if (bannerIncident?.targetId == targetId) {
                bannerIncident = null
            }
            publishStateLocked()
        }
    }

    /**
     * Reverses a prior [markSessionExempt] or [restoreIncident] exemption when the resident
     * undoes an accidental restore, allowing the target to be quarantined again if abusive
     * behavior resumes during the current session.
     */
    fun revokeSessionExempt(targetId: UUID): Boolean {
        if (!exemptIds.remove(targetId)) return false
        synchronized(stateLock) {
            for (i in incidentList.indices) {
                val inc = incidentList[i]
                if (inc.targetId == targetId && inc.restored) {
                    incidentList[i] = inc.copy(restored = false)
                }
            }
            publishStateLocked()
        }
        return true
    }

    /** Records that the user promoted a staged quarantine incident to the permanent blacklist. */
    fun markPromotedPermanent(targetId: UUID) {
        synchronized(stateLock) {
            var changed = false
            for (i in incidentList.indices) {
                val inc = incidentList[i]
                if (inc.targetId == targetId && !inc.promotedPermanent) {
                    incidentList[i] = inc.copy(promotedPermanent = true, restored = false)
                    changed = true
                }
            }
            if (bannerIncident?.targetId == targetId) {
                bannerIncident = null
                changed = true
            }
            if (changed) {
                publishStateLocked()
            }
        }
    }

    /** Records that the user promoted a staged quarantine incident to the persistent safety watchlist. */
    fun markPromotedWatchlist(
        targetId: UUID,
        offenderId: UUID? = null,
    ) {
        synchronized(stateLock) {
            var changed = false
            for (i in incidentList.indices) {
                val inc = incidentList[i]
                val matchesTarget = inc.targetId == targetId
                val matchesOffender = offenderId != null && resolveWatchlistOffenderId(inc) == offenderId
                if ((matchesTarget || matchesOffender) && !inc.promotedWatchlist) {
                    incidentList[i] = inc.copy(promotedWatchlist = true)
                    changed = true
                }
            }
            if (changed) {
                publishStateLocked()
            }
        }
    }

    /** Dismisses the currently visible HUD quarantine toast/banner without restoring the item. */
    fun dismissLatestBanner() {
        synchronized(stateLock) {
            if (bannerIncident != null) {
                bannerIncident = null
                publishStateLocked()
            }
        }
    }

    /**
     * Clears session-only rolling telemetry, temporary quarantine markers, incidents, and
     * session exemptions on logout or region change (aligned with [AssetBlacklistStore.clearTemporary]).
     */
    fun onSessionOrRegionReset() {
        exemptIds.clear()
        quarantinedTargets.clear()
        quarantinedAvatars.clear()
        particleStreaks.clear()
        strobeStreaks.clear()
        soundObjectRings.clear()
        soundOwnerRings.clear()
        avatarBurstTrackers.clear()
        for (channelMap in spamChannelRings.values) {
            channelMap.clear()
        }
        synchronized(stateLock) {
            incidentList.clear()
            bannerIncident = null
            publishStateLocked()
        }
    }

    private fun quarantineSource(
        targetId: UUID,
        targetType: AssetBlacklistType,
        offenderId: UUID?,
        offenderNameOverride: String? = null,
        objectId: UUID?,
        objectName: String?,
        soundId: UUID?,
        reason: GriefGuardAnomalyKind,
        detail: GriefGuardIncidentDetail,
        nowMs: Long,
        position: Vec3?,
        selfId: UUID?,
        forceAvatarJellyDoll: Boolean,
    ): GriefGuardIncident? {
        if (!AssetBlacklistStore.isValidTarget(targetId, selfId)) return null
        if (targetId in exemptIds) return null
        if (!quarantinedTargets.add(targetId)) return null

        val resolvedRegion = regionNameProvider().takeIf { it.isNotBlank() } ?: "—"
        val resolvedOffenderName = offenderNameOverride?.takeIf { it.isNotBlank() }
            ?: offenderId?.let(nameResolver)?.takeIf { it.isNotBlank() }
        val resolvedObjectName = objectName?.takeIf { it.isNotBlank() }
        val entryName = resolvedObjectName ?: resolvedOffenderName ?: targetId.toString().take(8)

        val added = blacklistStore.addTemporary(
            entry = AssetBlacklistEntry(
                id = targetId,
                name = entryName,
                type = targetType,
                regionName = resolvedRegion,
                timestampMs = nowMs,
            ),
            selfAvatarId = selfId,
        )
        if (!added && !blacklistStore.isBlacklisted(targetId)) {
            val _ = quarantinedTargets.remove(targetId)
            return null
        }

        if (forceAvatarJellyDoll) {
            val _ = quarantinedAvatars.add(targetId)
        }

        val incident = GriefGuardIncident(
            id = nextIncidentId.getAndIncrement(),
            targetId = targetId,
            targetType = targetType,
            offenderId = offenderId,
            offenderName = resolvedOffenderName,
            objectId = objectId,
            objectName = resolvedObjectName,
            soundId = soundId,
            reason = reason,
            detail = detail,
            timestampMs = nowMs,
            regionName = resolvedRegion,
            regionId = regionIdProvider(),
            position = position,
        )
        synchronized(stateLock) {
            incidentList.add(0, incident)
            while (incidentList.size > config.maxIncidents) {
                val _ = incidentList.removeAt(incidentList.lastIndex)
            }
            bannerIncident = incident
            publishStateLocked()
        }
        return incident
    }

    private fun pruneStaleParticleStreaks(nowMs: Long) {
        pruneStaleStreaks(particleStreaks, nowMs)
    }

    private fun pruneStaleStreaks(map: ConcurrentHashMap<UUID, ParticleStreak>, nowMs: Long) {
        val cutoff = nowMs - config.windowMs
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.lastSeenMs < cutoff) {
                iter.remove()
            }
        }
    }

    private fun publishStateLocked() {
        _state.value = GriefGuardState(
            incidents = incidentList.toList(),
            latestBannerIncident = bannerIncident,
            sessionExemptIds = exemptIds.toSet(),
            quarantinedAvatarIds = quarantinedAvatars.toSet(),
        )
    }

    companion object {
        /** Resolves the resident avatar UUID for an incident, or `null` if no valid offender UUID is known. */
        fun resolveWatchlistOffenderId(incident: GriefGuardIncident): UUID? {
            val candidate = incident.offenderId
                ?: incident.targetId.takeIf { incident.targetType == AssetBlacklistType.AVATAR }
            return candidate?.takeIf { SafetyWatchlistStore.isValidTarget(it) }
        }
    }
}
