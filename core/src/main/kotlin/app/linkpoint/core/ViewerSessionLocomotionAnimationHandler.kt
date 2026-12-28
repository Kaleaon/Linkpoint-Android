package app.linkpoint.core

import app.linkpoint.core.audio.OggInfo
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BvhToAnimCompiler
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

/** Stop a single animation and send `RevokePermissions` only for its paired [sourceObjectId]. */
internal fun ViewerSession.stopAndRevokeAnimationSourceImpl(
    animationId: UUID,
    sourceObjectId: UUID?,
    permissionsMask: Int = ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS,
): AvatarHealthActionResult = run {
    avatarHealthCoordinator.stopAndRevokeAnimationSource(
        animationId = animationId,
        sourceObjectId = sourceObjectId,
        permissionsMask = permissionsMask,
    )
}

/** Bounded recent animation history (up to 100 entries, newest-first) for the self avatar. */
internal fun ViewerSession.recentSelfAnimationsImpl(): List<SceneStore.RecentAnimationEntry> {
    val id = agentIdBacking ?: return emptyList()
    return if (id != Messages.NULL_UUID) scene.recentAvatarAnimations(id) else emptyList()
}

/**
 * Request object properties and avatar names for animation source UUIDs that do not yet have
 * cached human-readable names. Safe to call while offline (no-op).
 */
internal fun ViewerSession.requestAnimationSourceMetadataImpl(sourceIds: Collection<UUID>) {
    if (_state.value != ConnectionState.CONNECTED || sourceIds.isEmpty()) return
    val c = circuit ?: return
    val avatarNameIds = ArrayList<UUID>()
    for (sourceId in sourceIds) {
        if (sourceId == Messages.NULL_UUID) continue
        val sceneObj = scene.findByFullId(sourceId)
        if (sceneObj != null) {
            if (sceneObj.isAvatar) {
                if (_avatarNames.value[sourceId] == null) {
                    avatarNameIds += sourceId
                }
            } else {
                if (objectPropertiesBacking[sourceId]?.name.isNullOrBlank()) {
                    requestObjectProperties(sceneObj.localId, sourceId)
                }
                sceneObj.ownerId?.takeIf { it != Messages.NULL_UUID && _avatarNames.value[it] == null }?.let {
                    avatarNameIds += it
                }
            }
        } else {
            val cachedProps = objectPropertiesBacking[sourceId]
            if (cachedProps == null) {
                c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, sourceId))
                if (_avatarNames.value[sourceId] == null) {
                    avatarNameIds += sourceId
                }
            } else {
                cachedProps.ownerId?.takeIf { it != Messages.NULL_UUID && _avatarNames.value[it] == null }?.let {
                    avatarNameIds += it
                }
            }
        }
    }
    if (avatarNameIds.isNotEmpty()) {
        requestAvatarNames(avatarNameIds)
    }
}

/** Toggle persistent Always Run preference on the simulator (SetAlwaysRun Low 88). */
internal fun ViewerSession.setAlwaysRunImpl(enabled: Boolean) {
    if (enabled && !rlva.canAlwaysRun()) {
        _notices.tryEmit(ViewerNotice.Error("Always Run is restricted by RLVa", typedReason = SessionNoticeReason.RlvaAlwaysRunRestricted))
        return
    }
    _alwaysRun.value = enabled
    reconcileRunControlFlagsAndLocomotion()
}

/**
 * Recompute `AgentControl.FAST_*` flags and `_locomotion.isRunning` from current movement flags,
 * `_alwaysRun`, `transientRunActive`, RLVa run permissions, and active `scriptControls` blocks
 * under `autoPilotLock`, then sync `SetAlwaysRun` and emit an immediate `AgentUpdate` when
 * connected if `controlFlags` changed (or [forceAgentUpdate] is requested).
 */
internal fun ViewerSession.reconcileRunControlFlagsAndLocomotion(forceAgentUpdate: Boolean = false) {
    val rlvaCanAlwaysRun = rlva.canAlwaysRun()
    val rlvaCanTempRun = rlva.canTempRun()
    val scriptCtrl = _scriptControls.value
    val flagsChanged = synchronized(autoPilotLock) {
        if (!rlvaCanTempRun && transientRunActive) transientRunActive = false
        val effectiveRun = (_alwaysRun.value && rlvaCanAlwaysRun) || (transientRunActive && rlvaCanTempRun)
        val fastMask = AgentControl.FAST_AT or AgentControl.FAST_LEFT or AgentControl.FAST_UP
        val baseFlags = controlFlags and fastMask.inv()
        fun isUnblocked(bit: Long) = (baseFlags and bit) != 0L && !scriptCtrl.isBlocked(bit)
        val movingForward = isUnblocked(AgentControl.AT_POS) || isUnblocked(AgentControl.AT_NEG)
        val movingStrafe = isUnblocked(AgentControl.LEFT_POS) || isUnblocked(AgentControl.LEFT_NEG)
        val movingUp = (baseFlags and AgentControl.FLY) != 0L &&
            (isUnblocked(AgentControl.UP_POS) || isUnblocked(AgentControl.UP_NEG))
        var nextFlags = baseFlags
        if (effectiveRun) {
            if (movingForward) nextFlags = nextFlags or AgentControl.FAST_AT
            if (movingStrafe) nextFlags = nextFlags or AgentControl.FAST_LEFT
            if (movingUp) nextFlags = nextFlags or AgentControl.FAST_UP
        }
        val changed = nextFlags != controlFlags
        controlFlags = nextFlags
        val runActive = effectiveRun && (movingForward || movingStrafe)
        if (_locomotion.value.isRunning != runActive) {
            _locomotion.update { cur -> if (cur.isRunning == runActive) cur else cur.copy(isRunning = runActive) }
        }
        changed
    }
    syncSimulatorAlwaysRun()
    if ((flagsChanged || forceAgentUpdate) && _state.value == ConnectionState.CONNECTED) {
        sendAgentUpdate()
    }
}

/**
 * Emit `SetAlwaysRun` only when the effective run flag (`userAlwaysRun || transientRunActive`)
 * transitions while connected, preventing packet spam on 96 ms movement refresh ticks.
 */
internal fun ViewerSession.syncSimulatorAlwaysRun() {
    val effectiveRun = (_alwaysRun.value && rlva.canAlwaysRun()) || (transientRunActive && rlva.canTempRun())
    if (_state.value != ConnectionState.CONNECTED) return
    if (lastSentAlwaysRun == effectiveRun) return
    lastSentAlwaysRun = effectiveRun
    circuit?.send(Messages.setAlwaysRun(agentId, sessionId, effectiveRun))
}
