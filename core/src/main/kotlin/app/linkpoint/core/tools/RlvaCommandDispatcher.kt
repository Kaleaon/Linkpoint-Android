package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker
import app.linkpoint.core.model.WearableType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI

/**
 * Parse and apply one incoming RLVa command string (e.g. `@sit=n,tplm=n` or `@version=2222`).
 * Evaluates [trustPolicy] per command token, records each token in the bounded audit log,
 * and returns any side effects the session should dispatch (such as channel replies or force-sit).
 */
internal fun RlvaEngine.processCommandHelper(
    objectId: UUID,
    objectName: String,
    rawMessage: String,
    ownerId: UUID = RlvaEngine.NULL_UUID,
    timestampMs: Long = System.currentTimeMillis(),
    ownerAuthorized: Boolean = true,
): List<RlvaEffect> {
    if (!enabled || !isRlvaCommand(rawMessage)) return emptyList()
    if (objectName.isNotBlank()) objectNames[objectId] = objectName
    if (ownerId != RlvaEngine.NULL_UUID) objectOwners[objectId] = ownerId
    val resolvedName = objectName.ifBlank { objectNames[objectId] ?: objectId.toString().take(8) }
    val resolvedOwner = if (ownerId != RlvaEngine.NULL_UUID) ownerId else (objectOwners[objectId] ?: RlvaEngine.NULL_UUID)
    val policy = trustPolicy

    val effects = ArrayList<RlvaEffect>()
    val tokens = rawMessage.substring(1).split(',')
    for (rawToken in tokens) {
        val token = rawToken.trim()
        if (token.isEmpty()) continue
        val eqIdx = token.indexOf('=')
        val lhs = if (eqIdx >= 0) token.substring(0, eqIdx).trim() else token
        val param = if (eqIdx >= 0) token.substring(eqIdx + 1).trim() else ""

        val colonIdx = lhs.indexOf(':')
        val behaviour = (if (colonIdx >= 0) lhs.substring(0, colonIdx) else lhs).lowercase()
        val option = if (colonIdx >= 0) lhs.substring(colonIdx + 1).trim() else ""
        val category = RlvaEngine.classifyCommand(behaviour)
        val exempt = RlvaEngine.isPolicyExemptCommand(behaviour, param, ownerAuthorized = ownerAuthorized)

        if (!exempt && !policy.isCategoryAllowed(category, ownerAuthorized = ownerAuthorized)) {
            appendAuditEntry(
                RlvaAuditEntry(
                    timestampMs = timestampMs,
                    objectId = objectId,
                    objectName = resolvedName,
                    ownerId = resolvedOwner,
                    rawCommand = "@$token",
                    category = category,
                    outcome = RlvaAuditOutcome.BLOCKED_BY_POLICY,
                ),
            )
            continue
        }

        when (behaviour) {
            "clear" -> {
                val filter = param.ifEmpty { option }
                if (filter.isEmpty()) {
                    synchronized(thisLockStateLock) {
                        val _ = notifyStore.clearObject(objectId)
                        store.clearObject(objectId)
                        clearResolvedThisLocksForObject(objectId)
                        bumpObjectClearEpochLocked(objectId)
                        val _ = sphereParamsByObject.remove(objectId)
                    }
                    if (debugSettingsByObject.remove(objectId)?.isNotEmpty() == true) {
                        effects += RlvaEffect.ClearDebugSettings(sourceObjectId = objectId)
                    }
                    emitNotifyEffects(effects, "/clear")
                } else {
                    synchronized(thisLockStateLock) {
                        notifyStore.clearMatching(objectId, filter)
                        recordFilteredClearLocked(objectId, filter)
                        val removedKeys = store.clearMatchingAndCollect(objectId) { it.contains(filter, ignoreCase = true) }
                        clearResolvedThisLocksMatching(objectId, filter, removedKeys)
                        handleFilteredSphereClear(store, sphereParamsByObject, objectId, removedKeys)
                    }
                    var matchedDebugKey = false
                    val _ = debugSettingsByObject.computeIfPresent(objectId) { _, keys ->
                        if (keys.removeIf { canonicalKey -> matchesDebugSettingFilter(canonicalKey, filter) }) {
                            matchedDebugKey = true
                        }
                        if (keys.isEmpty()) null else keys
                    }
                    if (matchedDebugKey) {
                        effects += RlvaEffect.ClearDebugSettings(sourceObjectId = objectId, filter = filter)
                    }
                    val normFilter = filter.lowercase()
                    if (normFilter != "notify" && !normFilter.startsWith("notify:")) {
                        emitNotifyEffects(effects, "/clear=$normFilter")
                    }
                }
            }

            "notify" -> {
                if (!notifyStore.applyCommand(objectId, option, param)) {
                    appendAuditEntry(
                        RlvaAuditEntry(
                            timestampMs = timestampMs,
                            objectId = objectId,
                            objectName = resolvedName,
                            ownerId = resolvedOwner,
                            rawCommand = "@$token",
                            category = category,
                            outcome = RlvaAuditOutcome.UNSUPPORTED,
                        ),
                    )
                    continue
                }
            }

            "version" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.ReplyOnChannel(ch, RlvaEngine.RLV_VERSION_STRING)
            }

            "versionnew" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.ReplyOnChannel(ch, RlvaEngine.RLVA_VERSION_NEW_STRING)
            }

            "versionnum" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.ReplyOnChannel(ch, RlvaEngine.RLVA_VERSION_NUM)
            }

            "getstatus" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                val (filter, sep) = parseGetStatusOption(option)
                val list = store.statusKeysForObject(objectId, filter)
                effects += RlvaEffect.ReplyOnChannel(ch, formatGetStatusReply(list, sep))
            }

            "getstatusall" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                val (filter, sep) = parseGetStatusOption(option)
                val list = store.allStatusKeys(filter)
                effects += RlvaEffect.ReplyOnChannel(ch, formatGetStatusReply(list, sep))
            }

            "sit" -> {
                if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                    runCatching { UUID.fromString(option) }.getOrNull()?.let { target ->
                        effects += RlvaEffect.ForceSit(target, sourceObjectId = objectId)
                    }
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "sitground" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.ForceSitGround(sourceObjectId = objectId)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "unsit" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.ForceUnsit(sourceObjectId = objectId)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "getsitid" -> {
                val ch = param.toIntOrNull()?.takeIf { it > 0 }
                if (ch == null) {
                    appendAuditEntry(
                        RlvaAuditEntry(
                            timestampMs = timestampMs,
                            objectId = objectId,
                            objectName = resolvedName,
                            ownerId = resolvedOwner,
                            rawCommand = "@$token",
                            category = category,
                            outcome = RlvaAuditOutcome.UNSUPPORTED,
                        ),
                    )
                    continue
                }
                effects += RlvaEffect.QuerySitId(channel = ch)
            }

            "getgroup" -> {
                val ch = param.toIntOrNull()?.takeIf { it > 0 }
                if (ch == null) {
                    appendAuditEntry(
                        RlvaAuditEntry(
                            timestampMs = timestampMs,
                            objectId = objectId,
                            objectName = resolvedName,
                            ownerId = resolvedOwner,
                            rawCommand = "@$token",
                            category = category,
                            outcome = RlvaAuditOutcome.UNSUPPORTED,
                        ),
                    )
                    continue
                }
                effects += RlvaEffect.QueryActiveGroup(channel = ch)
            }

            "setgroup" -> {
                if (param.equals("force", ignoreCase = true)) {
                    val parsed = parseSetGroupOption(option)
                    if (parsed == null) {
                        appendAuditEntry(
                            RlvaAuditEntry(
                                timestampMs = timestampMs,
                                objectId = objectId,
                                objectName = resolvedName,
                                ownerId = resolvedOwner,
                                rawCommand = "@$token",
                                category = category,
                                outcome = RlvaAuditOutcome.UNSUPPORTED,
                            ),
                        )
                        continue
                    }
                    val (groupSpec, roleTitle) = parsed
                    effects += RlvaEffect.ForceSetGroup(
                        groupSpecifier = groupSpec,
                        roleTitle = roleTitle,
                        sourceObjectId = objectId,
                    )
                } else if (param.lowercase().let { it == "n" || it == "y" || it == "add" || it == "rem" }) {
                    applyRestriction(effects, objectId, behaviour, option, param)
                } else {
                    appendAuditEntry(
                        RlvaAuditEntry(
                            timestampMs = timestampMs,
                            objectId = objectId,
                            objectName = resolvedName,
                            ownerId = resolvedOwner,
                            rawCommand = "@$token",
                            category = category,
                            outcome = RlvaAuditOutcome.UNSUPPORTED,
                        ),
                    )
                    continue
                }
            }

            "tpto" -> {
                val tpEffect = parseForceTeleportEffect(objectId, option, param)
                if (tpEffect != null) {
                    effects += tpEffect
                } else {
                    appendAuditEntry(
                        RlvaAuditEntry(
                            timestampMs = timestampMs,
                            objectId = objectId,
                            objectName = resolvedName,
                            ownerId = resolvedOwner,
                            rawCommand = "@$token",
                            category = category,
                            outcome = RlvaAuditOutcome.UNSUPPORTED,
                        ),
                    )
                    continue
                }
            }

            "setrot" -> {
                if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                    option.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { rlvaRad ->
                        val slYaw = RlvaEngine.wrapAngle((PI / 2.0 - rlvaRad).toFloat())
                        effects += RlvaEffect.ForceYaw(slYaw)
                    }
                }
            }

            "getinv" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.QuerySharedFolder(channel = ch, subPath = option, includeWornState = false)
            }

            "getinvworn" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.QuerySharedFolder(channel = ch, subPath = option, includeWornState = true)
            }

            "findfolder" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.FindSharedFolder(channel = ch, criteria = option)
            }

            "findfolders" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.FindSharedFolders(channel = ch, criteria = option)
            }

            "getpath" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.QuerySharedPath(channel = ch, sourceObjectId = objectId, option = option, returnAll = false)
            }

            "getpathnew" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.QuerySharedPath(channel = ch, sourceObjectId = objectId, option = option, returnAll = true)
            }

            "attachthis" -> if (param.equals("force", ignoreCase = true)) {
                effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = false, replaceExisting = true)
            } else {
                emitThisFolderLockEffect(effects, objectId, behaviour, "attach", option, param)
            }

            "attachoverthis" -> if (param.equals("force", ignoreCase = true)) {
                effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = false, replaceExisting = false)
            } else {
                emitThisFolderLockEffect(effects, objectId, behaviour, "attachover", option, param)
            }

            "attachallthis" -> if (param.equals("force", ignoreCase = true)) {
                effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = true, replaceExisting = true)
            } else {
                emitThisFolderLockEffect(effects, objectId, behaviour, "attachall", option, param)
            }

            "attachalloverthis" -> if (param.equals("force", ignoreCase = true)) {
                effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = true, replaceExisting = false)
            } else {
                emitThisFolderLockEffect(effects, objectId, behaviour, "attachallover", option, param)
            }

            "detachthis" -> if (param.equals("force", ignoreCase = true)) {
                effects += RlvaEffect.DetachThisSharedFolder(objectId, option, recursive = false)
            } else {
                emitThisFolderLockEffect(effects, objectId, behaviour, "detach", option, param)
            }

            "detachallthis" -> if (param.equals("force", ignoreCase = true)) {
                effects += RlvaEffect.DetachThisSharedFolder(objectId, option, recursive = true)
            } else {
                emitThisFolderLockEffect(effects, objectId, behaviour, "detachall", option, param)
            }

            "attach" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = false, replaceExisting = true)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "attachover" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = false, replaceExisting = false)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "attachall" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = true, replaceExisting = true)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "attachallover" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = true, replaceExisting = false)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "detach" -> {
                if (param.equals("force", ignoreCase = true)) {
                    when {
                        option.isEmpty() -> effects += RlvaEffect.ForceDetachAttachments()

                        WornAttachmentTracker.isKnownPointName(option) -> {
                            effects += RlvaEffect.ForceDetachAttachments(
                                pointName = WornAttachmentTracker.normalizePointName(option),
                            )
                        }

                        else -> effects += RlvaEffect.DetachSharedFolder(subPath = option, recursive = false)
                    }
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "detachall" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.DetachSharedFolder(subPath = option, recursive = true)
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "remattach" -> {
                if (param.equals("force", ignoreCase = true)) {
                    when {
                        option.isEmpty() -> effects += RlvaEffect.ForceDetachAttachments()

                        WornAttachmentTracker.isKnownPointName(option) -> {
                            effects += RlvaEffect.ForceDetachAttachments(
                                pointName = WornAttachmentTracker.normalizePointName(option),
                            )
                        }
                    }
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "remoutfit" -> {
                if (param.equals("force", ignoreCase = true)) {
                    if (option.isEmpty()) {
                        effects += RlvaEffect.ForceRemoveOutfit()
                    } else {
                        val normLayer = option.trim().lowercase()
                        if (WearableType.entries.any { it.rlvaName == normLayer }) {
                            effects += RlvaEffect.ForceRemoveOutfit(layerName = normLayer)
                        }
                    }
                } else {
                    applyRestriction(effects, objectId, behaviour, option, param)
                }
            }

            "detachme" -> {
                if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.ForceDetachSelf(objectId = objectId)
                }
            }

            "getattach" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                val normPoint = if (option.isEmpty()) "" else WornAttachmentTracker.normalizePointName(option)
                effects += RlvaEffect.QueryAttachments(channel = ch, pointName = normPoint)
            }

            "getoutfit" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                effects += RlvaEffect.QueryOutfit(channel = ch, layerName = option.trim().lowercase())
            }

            "setsphere" -> {
                handleSetSphereCommand(effects, objectId, option, param)
            }

            "setsphere_distmin",
            "setsphere_distmax",
            "setsphere_valuemin",
            "setsphere_valuemax",
            "setsphere_tint",
            "setsphere_mode",
            "setsphere_origin",
            "camdrawmin",
            "camdrawmax",
            "camdrawalphamin",
            "camdrawalphamax",
            "camdrawcolor",
            -> {
                handleSetSphereParam(effects, objectId, behaviour, option, param)
            }

            "adjustheight" -> {
                val meters = if (param.equals("force", ignoreCase = true)) parseRlvaAdjustHeightMeters(option) else null
                if (meters == null) {
                    appendAuditEntry(
                        RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                    )
                    continue
                }
                effects += RlvaEffect.AdjustHoverHeight(hoverHeightMeters = meters, sourceObjectId = objectId)
            }

            else -> {
                if (behaviour.startsWith("setdebug_")) {
                    val canonicalKey = RlvaDebugSettingAllowlist.canonicalKey(behaviour.removePrefix("setdebug_"))
                    if (canonicalKey == null) {
                        appendAuditEntry(
                            RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                        )
                        continue
                    }
                    if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                        val _ = debugSettingsByObject.compute(objectId) { _, existing ->
                            val keys = existing ?: ConcurrentHashMap.newKeySet()
                            val _ = keys.add(canonicalKey)
                            keys
                        }
                        effects += RlvaEffect.SetDebugSetting(sourceObjectId = objectId, settingName = canonicalKey, rawValue = option)
                    }
                } else if (behaviour.startsWith("getdebug_")) {
                    val canonicalKey = RlvaDebugSettingAllowlist.canonicalKey(behaviour.removePrefix("getdebug_"))
                    if (canonicalKey == null) {
                        appendAuditEntry(
                            RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                        )
                        continue
                    }
                    param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                        effects += RlvaEffect.GetDebugSetting(channel = ch, settingName = canonicalKey)
                    }
                } else if (behaviour in SUPPORTED_RESTRICTION_BEHAVIOURS &&
                    param.lowercase().let { it == "n" || it == "y" || it == "add" || it == "rem" }
                ) {
                    applyRestriction(effects, objectId, behaviour, option, param)
                } else {
                    appendAuditEntry(
                        RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                    )
                    continue
                }
            }
        }

        appendAuditEntry(
            RlvaAuditEntry(
                timestampMs = timestampMs,
                objectId = objectId,
                objectName = resolvedName,
                ownerId = resolvedOwner,
                rawCommand = "@$token",
                category = category,
                outcome = RlvaAuditOutcome.APPLIED,
            ),
        )
    }
    return effects
}

private fun RlvaEngine.handleSetSphereCommand(
    effects: MutableList<RlvaEffect>,
    objectId: UUID,
    option: String,
    param: String,
) {
    if (applySetSphereCommand(store, sphereParamsByObject, objectId, option, param)) {
        emitNotifyForMutationParam(effects, "setsphere", option, param)
    }
}

private fun RlvaEngine.handleSetSphereParam(
    effects: MutableList<RlvaEffect>,
    objectId: UUID,
    behaviour: String,
    option: String,
    param: String,
) {
    if (applySetSphereParam(store, sphereParamsByObject, objectId, behaviour, option, param)) {
        emitNotifyForMutationParam(effects, behaviour, option, param)
    }
}

private fun RlvaEngine.emitNotifyForMutationParam(
    effects: MutableList<RlvaEffect>,
    behaviour: String,
    option: String,
    param: String,
) {
    val normParam = param.lowercase()
    if (normParam == "n" || normParam == "add" || normParam == "y" || normParam == "rem") {
        val normOption = normalizeOption(option)
        val msg = if (normOption.isEmpty()) "/$behaviour=$normParam" else "/$behaviour:$normOption=$normParam"
        emitNotifyEffects(effects, msg)
    }
}

private fun RlvaEngine.emitThisFolderLockEffect(
    effects: MutableList<RlvaEffect>,
    objectId: UUID,
    behaviour: String,
    canonicalBehaviour: String,
    option: String,
    param: String,
) {
    val normParam = param.trim().lowercase()
    if (normParam == "n" || normParam == "add" || normParam == "y" || normParam == "rem") {
        val effect = synchronized(thisLockStateLock) {
            val gEpoch = globalClearEpoch
            val oEpoch = objectClearEpochs.getOrPut(objectId) { 0L }
            val seq = ++nextCommandSeq
            val _ = pendingThisLockObjects.add(objectId)
            RlvaEffect.SharedFolderThisLock(
                sourceObjectId = objectId,
                behaviour = behaviour,
                canonicalBehaviour = canonicalBehaviour,
                option = option,
                param = normParam,
                globalEpoch = gEpoch,
                objectEpoch = oEpoch,
                commandSeq = seq,
            )
        }
        effects += effect
    }
}

private fun RlvaEngine.applyRestriction(
    effects: MutableList<RlvaEffect>,
    objectId: UUID,
    behaviour: String,
    option: String,
    param: String,
) {
    val normOption = normalizeOption(option)
    val changed = store.applyAndReportChange(objectId, behaviour, normOption, param)
    if (changed) {
        val normParam = param.lowercase()
        val msg = if (normOption.isEmpty()) "/$behaviour=$normParam" else "/$behaviour:$normOption=$normParam"
        emitNotifyEffects(effects, msg)
    }
}

private fun RlvaEngine.matchesDebugSettingFilter(canonicalKey: String, filter: String): Boolean = "setdebug".contains(filter, ignoreCase = true) ||
    "setdebug_$canonicalKey".contains(filter, ignoreCase = true)
