package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.CombatLogEntry
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.model.HealthDropEvent
import app.linkpoint.core.model.MeanCollisionEntry
import app.linkpoint.core.model.MeanCollisionEvent
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlin.math.abs

internal const val DEFAULT_AVATAR_HEALTH: Float = 100f
internal const val MIN_AVATAR_HEALTH: Float = 0f
internal const val MAX_AVATAR_HEALTH: Float = 100f
internal const val MAX_COMBAT_LOG_ENTRIES: Int = 100

internal fun ViewerSession.onHealthMessageInternal(rawHealth: Float) {
    if (!rawHealth.isFinite()) return
    val clamped = rawHealth.coerceIn(MIN_AVATAR_HEALTH, MAX_AVATAR_HEALTH)
    val previous = _avatarHealth.value
    _avatarHealth.value = clamped
    val delta = clamped - previous
    if (abs(delta) < 0.01f) return
    val now = clock()
    val kind = when {
        clamped <= 0f && previous > 0f -> CombatLogEventKind.DEATH
        delta < 0f -> CombatLogEventKind.DAMAGE
        else -> CombatLogEventKind.HEAL
    }
    val detail = when (kind) {
        CombatLogEventKind.DEATH -> "Incapacitated"
        CombatLogEventKind.DAMAGE -> "Damage"
        CombatLogEventKind.HEAL -> "Health Regen"
        else -> "Health Update"
    }
    appendCombatLogEntryInternal(
        CombatLogEntry(
            id = nextId(),
            timestampMs = now,
            kind = kind,
            deltaHealth = delta,
            resultingHealth = clamped,
            sourceName = null,
            detail = detail,
        ),
    )
    if (delta < 0f) {
        val _ = _healthDrops.tryEmit(
            HealthDropEvent(
                previousHealth = previous,
                newHealth = clamped,
                dropAmount = -delta,
                timestampMs = now,
            ),
        )
    }
}

internal fun ViewerSession.onMeanCollisionAlert(collisions: List<MeanCollisionEntry>) {
    if (collisions.isEmpty()) return
    val missingNames = collisions
        .map { it.perpetratorId }
        .filter { it != Messages.NULL_UUID && !names.containsKey(it) }
        .distinct()
    if (missingNames.isNotEmpty()) {
        requestNames(missingNames)
    }
    val now = clock()
    val recorded = ArrayList<MeanCollisionEvent>(collisions.size)
    for (entry in collisions) {
        val resolvedName = entry.perpetratorId
            .takeIf { it != Messages.NULL_UUID }
            ?.let { names[it] }
            ?.takeIf { it.isNotBlank() }
        recorded += MeanCollisionEvent(
            id = nextId(),
            perpetratorId = entry.perpetratorId,
            perpetratorName = resolvedName,
            timeSeconds = entry.timeSeconds,
            magnitude = entry.magnitude,
            type = entry.type,
            rawType = entry.rawType,
            receivedAtMs = now,
        )
        val key = entry.perpetratorId to entry.rawType
        val lastAlertAt = meanCollisionCooldowns[key]
        if (lastAlertAt == null || now - lastAlertAt >= meanCollisionCooldownMs) {
            meanCollisionCooldowns[key] = now
            val actor = resolvedName ?: "Someone"
            val formattedMag = String.format(java.util.Locale.US, "%.1f", entry.magnitude)
            onAlertMessage(
                message = "$actor ${entry.type.description} (magnitude $formattedMag).",
                modal = false,
                senderName = resolvedName.orEmpty(),
                senderId = entry.perpetratorId.takeIf { it != Messages.NULL_UUID },
            )
        }
    }
    _meanCollisions.update { existing ->
        (existing + recorded).takeLast(MAX_MEAN_COLLISIONS)
    }
    for (event in recorded) {
        recordCombatCollisionInternal(event)
    }
}

internal fun ViewerSession.recordCombatCollisionInternal(event: MeanCollisionEvent) {
    appendCombatLogEntryInternal(
        CombatLogEntry(
            id = nextId(),
            timestampMs = event.receivedAtMs,
            kind = CombatLogEventKind.COLLISION,
            deltaHealth = 0f,
            resultingHealth = _avatarHealth.value,
            sourceName = event.perpetratorName,
            detail = event.type.description,
        ),
    )
}

internal fun ViewerSession.appendCombatLogEntryInternal(entry: CombatLogEntry) {
    _combatLog.update { existing ->
        if (existing.size >= MAX_COMBAT_LOG_ENTRIES) {
            existing.drop(existing.size - MAX_COMBAT_LOG_ENTRIES + 1) + entry
        } else {
            existing + entry
        }
    }
}

internal fun ViewerSession.recomputeParcelAllowsDamageInternal() {
    val parcelAllows = ((_parcel.value?.parcelFlags ?: 0L) and ParcelFlags.ALLOW_DAMAGE) != 0L
    val regionAllows = _region.value?.allowDamage == true || _regionCombatSettings.value.allowDamage
    _parcelAllowsDamage.value = parcelAllows || regionAllows
}

internal fun ViewerSession.resetCombatStateInternal(clearLog: Boolean) {
    _avatarHealth.value = DEFAULT_AVATAR_HEALTH
    _parcelAllowsDamage.value = false
    _regionCombatSettings.value = RegionCombatSettings()
    if (clearLog) {
        _combatLog.value = emptyList()
    }
}

internal suspend fun ViewerSession.requestRegionCombatSettingsInternal() {
    val capUrl = _capabilities.value[Caps.CAP_DISPATCH_REGION_INFO]
    val fallbackAllowDamage = _region.value?.allowDamage == true
    val hasCap = !capUrl.isNullOrBlank()
    if (hasCap) {
        try {
            val resp = http.get(
                capUrl,
                mapOf("Accept" to "application/llsd+xml"),
                15_000,
            )
            if (resp.ok && resp.body.isNotEmpty()) {
                val parsed = Llsd.parseXml(resp.body.toString(Charsets.UTF_8)).asLlsdMap()
                if (parsed != null) {
                    _regionCombatSettings.value = RegionCombatSettings.fromLlsd(
                        raw = parsed,
                        fallbackAllowDamage = fallbackAllowDamage,
                        supportsCombat2 = true,
                    )
                    recomputeParcelAllowsDamageInternal()
                    return
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall through to current region flag snapshot.
        }
    }
    _regionCombatSettings.update { current ->
        current.copy(
            allowDamage = fallbackAllowDamage,
            supportsCombat2 = hasCap,
            loaded = true,
        )
    }
    recomputeParcelAllowsDamageInternal()
}

internal suspend fun ViewerSession.updateRegionCombatSettingsInternal(
    settings: RegionCombatSettings,
): Boolean {
    requireConnected()
    val capUrl = _capabilities.value[Caps.CAP_DISPATCH_REGION_INFO]
    if (!capUrl.isNullOrBlank()) {
        val payload = settings.toDispatchRegionInfoLlsd()
        try {
            val resp = http.post(
                capUrl,
                Llsd.toXml(payload).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
                mapOf("Accept" to "application/llsd+xml"),
                30_000,
            )
            if (resp.ok) {
                val parsed = resp.body
                    .takeIf { it.isNotEmpty() }
                    ?.let { runCatching { Llsd.parseXml(it.toString(Charsets.UTF_8)).asLlsdMap() }.getOrNull() }
                val applied = if (parsed != null) {
                    RegionCombatSettings.fromLlsd(
                        raw = parsed,
                        fallbackAllowDamage = settings.allowDamage,
                        supportsCombat2 = true,
                    )
                } else {
                    settings.copy(supportsCombat2 = true, loaded = true)
                }
                _regionCombatSettings.value = applied
                applyRegionAllowDamageFlag(applied.allowDamage)
                recomputeParcelAllowsDamageInternal()
                system("Updated region combat settings via DispatchRegionInfo capability")
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall back to legacy UDP setregioninfo below.
        }
    }
    val region = _region.value
    setRegionInfoImpl(
        blockTerraform = region?.blockTerraform ?: false,
        blockFly = region?.blockFly ?: false,
        allowDamage = settings.allowDamage,
        allowLandResell = region?.allowLandResell ?: true,
        agentLimit = (region?.maxAgents ?: 40).coerceAtLeast(1),
        objectBonus = region?.objectBonusFactor ?: 1f,
        simAccess = region?.access ?: 13,
        restrictPushObject = region?.restrictPushObject ?: false,
        allowParcelChanges = region?.allowParcelChanges ?: true,
    )
    _regionCombatSettings.value = settings.copy(
        supportsCombat2 = false,
        loaded = true,
    )
    applyRegionAllowDamageFlag(settings.allowDamage)
    recomputeParcelAllowsDamageInternal()
    return true
}

private fun ViewerSession.applyRegionAllowDamageFlag(allowDamage: Boolean) {
    _region.update { existing ->
        if (existing == null) {
            null
        } else {
            val updatedBase = if (allowDamage) {
                existing.regionFlags or RegionFlags.ALLOW_DAMAGE
            } else {
                existing.regionFlags and RegionFlags.ALLOW_DAMAGE.inv()
            }
            val updatedExt = if (existing.regionFlagsExtended != 0L) {
                if (allowDamage) {
                    existing.regionFlagsExtended or RegionFlags.ALLOW_DAMAGE
                } else {
                    existing.regionFlagsExtended and RegionFlags.ALLOW_DAMAGE.inv()
                }
            } else {
                0L
            }
            existing.copy(
                regionFlags = updatedBase,
                regionFlagsExtended = updatedExt,
            )
        }
    }
}
