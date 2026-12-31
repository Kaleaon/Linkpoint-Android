package app.linkpoint.core.tools

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

/**
 * Per-object vision-sphere parameter snapshot with explicit override tracking so
 * default tint/mode fields from one object do not clobber explicit overrides from another.
 */
internal data class RlvaObjectSphereState(
    val state: RlvaVisionSphereState = RlvaVisionSphereState(active = true),
    val hasExplicitTint: Boolean = false,
    val hasExplicitMode: Boolean = false,
    val hasExplicitOrigin: Boolean = false,
    val inlineSetsphereDistMin: Float? = null,
    val inlineSetsphereDistMax: Float? = null,
)

internal fun isVisionSphereActivationKey(key: String): Boolean = key == "setsphere" ||
    key.startsWith("camdrawmin:") ||
    key.startsWith("camdrawmax:") ||
    key.startsWith("camdrawalphamin:") ||
    key.startsWith("camdrawalphamax:") ||
    key.startsWith("camdrawcolor:")

internal fun isVisionSphereKey(key: String): Boolean = isVisionSphereActivationKey(key) ||
    key.substringBefore(':') in SPHERE_PARAM_BEHAVIOURS

internal fun applySetSphereCommand(
    store: RlvaRestrictionStore,
    sphereParamsByObject: ConcurrentHashMap<UUID, RlvaObjectSphereState>,
    objectId: UUID,
    option: String,
    param: String,
): Boolean {
    when (param.lowercase()) {
        "n", "add" -> {
            val storeChanged = store.applyAndReportChange(objectId, "setsphere", "", "n")
            val previous = sphereParamsByObject[objectId]
            val cur = previous ?: RlvaObjectSphereState()
            var updatedState = cur.state.copy(active = true)
            var inlineMin = cur.inlineSetsphereDistMin
            var inlineMax = cur.inlineSetsphereDistMax
            if (option.isNotEmpty()) {
                val rawParts = option.split('/')
                when {
                    rawParts.size >= 2 -> {
                        val dMin = rawParts[0].trim().toFloatOrNull()?.takeIf { it.isFinite() }
                        val dMax = rawParts[1].trim().toFloatOrNull()?.takeIf { it.isFinite() }
                        if (dMin != null && dMax != null) {
                            val minVal = dMin.coerceAtLeast(0f)
                            val maxVal = dMax.coerceAtLeast(minVal)
                            updatedState = updatedState.copy(distMinMeters = minVal, distMaxMeters = maxVal)
                            inlineMin = minVal
                            inlineMax = maxVal
                        } else if (dMin != null) {
                            val minVal = dMin.coerceAtLeast(0f)
                            updatedState = updatedState.copy(distMinMeters = minVal, distMaxMeters = updatedState.distMaxMeters.coerceAtLeast(minVal))
                            inlineMin = minVal
                        } else if (dMax != null) {
                            val maxVal = dMax.coerceAtLeast(updatedState.distMinMeters)
                            updatedState = updatedState.copy(distMaxMeters = maxVal)
                            inlineMax = maxVal
                        }
                    }

                    rawParts.size == 1 -> {
                        val dMax = rawParts[0].trim().toFloatOrNull()?.takeIf { it.isFinite() }
                        if (dMax != null) {
                            val maxVal = dMax.coerceAtLeast(0.1f)
                            updatedState = updatedState.copy(distMaxMeters = maxVal)
                            inlineMax = maxVal
                        }
                    }
                }
            }
            val next = cur.copy(
                state = updatedState,
                inlineSetsphereDistMin = inlineMin,
                inlineSetsphereDistMax = inlineMax,
            )
            sphereParamsByObject[objectId] = next
            return storeChanged || previous != next
        }

        "y", "rem" -> {
            val storeChanged = store.clearRestrictionsMatchingAndReport(objectId) { it == "setsphere" || it.startsWith("setsphere:") }
            val previous = sphereParamsByObject[objectId]
            if (!store.hasRestrictionMatchingForObject(objectId) { isVisionSphereKey(it) }) {
                val removedSphere = sphereParamsByObject.remove(objectId) != null
                return storeChanged || removedSphere
            } else {
                var sphereChanged = false
                sphereParamsByObject[objectId]?.let { cur ->
                    sphereParamsByObject[objectId] = cur.copy(
                        inlineSetsphereDistMin = null,
                        inlineSetsphereDistMax = null,
                    )
                    recomputeSphereParam(store, sphereParamsByObject, objectId, "setsphere_distmin")
                    recomputeSphereParam(store, sphereParamsByObject, objectId, "setsphere_distmax")
                    sphereChanged = sphereParamsByObject[objectId] != previous
                }
                return storeChanged || sphereChanged
            }
        }

        else -> return false
    }
}

internal fun applySetSphereParam(
    store: RlvaRestrictionStore,
    sphereParamsByObject: ConcurrentHashMap<UUID, RlvaObjectSphereState>,
    objectId: UUID,
    behaviour: String,
    option: String,
    param: String,
): Boolean {
    val storeChanged = when (param.lowercase()) {
        "y", "rem" -> {
            val normOption = option.trim().trim('/').lowercase()
            val removedFromStore = if (normOption.isEmpty()) {
                store.clearMatchingAndCollect(objectId) { it == behaviour || it.startsWith("$behaviour:") }.isNotEmpty()
            } else {
                store.clearMatchingAndCollect(objectId) { it == "$behaviour:$normOption" }.isNotEmpty()
            }
            val previous = sphereParamsByObject[objectId]
            if (!store.hasRestrictionMatchingForObject(objectId) { isVisionSphereKey(it) }) {
                val removedSphere = sphereParamsByObject.remove(objectId) != null
                return removedFromStore || removedSphere
            } else {
                recomputeSphereParam(store, sphereParamsByObject, objectId, behaviour)
                return removedFromStore || sphereParamsByObject[objectId] != previous
            }
        }

        "n", "add" -> store.applyAndReportChange(objectId, behaviour, option.trim().trim('/').lowercase(), "n")

        "force" -> false

        else -> return false
    }
    val previous = sphereParamsByObject[objectId]
    val cur = previous ?: RlvaObjectSphereState()
    val updated = when (behaviour) {
        "setsphere_distmin", "camdrawmin" ->
            option.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                cur.copy(state = cur.state.copy(distMinMeters = it.coerceAtLeast(0f)))
            } ?: cur

        "setsphere_distmax", "camdrawmax" ->
            option.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                cur.copy(state = cur.state.copy(distMaxMeters = it.coerceAtLeast(0f)))
            } ?: cur

        "setsphere_valuemin", "camdrawalphamin" ->
            option.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                cur.copy(state = cur.state.copy(valueMin = it.coerceIn(0f, 1f)))
            } ?: cur

        "setsphere_valuemax", "camdrawalphamax" ->
            option.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                cur.copy(state = cur.state.copy(valueMax = it.coerceIn(0f, 1f)))
            } ?: cur

        "setsphere_mode" ->
            option.toIntOrNull()?.let {
                cur.copy(state = cur.state.copy(mode = it.coerceIn(0, 2)), hasExplicitMode = true)
            } ?: cur

        "setsphere_origin" ->
            option.toIntOrNull()?.let {
                cur.copy(
                    state = cur.state.copy(
                        origin = it.coerceIn(
                            RlvaVisionSphereState.ORIGIN_AVATAR,
                            RlvaVisionSphereState.ORIGIN_CAMERA,
                        ),
                    ),
                    hasExplicitOrigin = true,
                )
            } ?: cur

        "setsphere_tint", "camdrawcolor" -> {
            val rgb = parseSphereTintRgb(option)
            if (rgb != null) {
                cur.copy(
                    state = cur.state.copy(
                        tintRed = rgb.first,
                        tintGreen = rgb.second,
                        tintBlue = rgb.third,
                    ),
                    hasExplicitTint = true,
                )
            } else {
                cur
            }
        }

        else -> cur
    }
    sphereParamsByObject[objectId] = updated
    return storeChanged || previous != updated
}

internal fun handleFilteredSphereClear(
    store: RlvaRestrictionStore,
    sphereParamsByObject: ConcurrentHashMap<UUID, RlvaObjectSphereState>,
    objectId: UUID,
    removedKeys: List<String>,
) {
    if (!store.hasRestrictionMatchingForObject(objectId) { isVisionSphereKey(it) }) {
        val _ = sphereParamsByObject.remove(objectId)
        return
    }
    if (removedKeys.isEmpty()) return
    val removedBehaviours = removedKeys.mapTo(LinkedHashSet()) { it.substringBefore(':') }
    if ("setsphere" in removedBehaviours) {
        sphereParamsByObject[objectId]?.let { cur ->
            sphereParamsByObject[objectId] = cur.copy(
                inlineSetsphereDistMin = null,
                inlineSetsphereDistMax = null,
            )
        }
        recomputeSphereParam(store, sphereParamsByObject, objectId, "setsphere_distmin")
        recomputeSphereParam(store, sphereParamsByObject, objectId, "setsphere_distmax")
    }
    for (removedBehaviour in removedBehaviours) {
        if (removedBehaviour in SPHERE_PARAM_BEHAVIOURS) {
            recomputeSphereParam(store, sphereParamsByObject, objectId, removedBehaviour)
        }
    }
}

internal fun recomputeSphereParam(
    store: RlvaRestrictionStore,
    sphereParamsByObject: ConcurrentHashMap<UUID, RlvaObjectSphereState>,
    objectId: UUID,
    behaviour: String,
) {
    val cur = sphereParamsByObject[objectId] ?: return
    val defaults = RlvaVisionSphereState(active = cur.state.active)
    val keys = store.restrictionKeysForObject(objectId)
    sphereParamsByObject[objectId] = when (behaviour) {
        "setsphere_distmin", "camdrawmin" -> {
            val values = buildList {
                cur.inlineSetsphereDistMin?.let { add(it) }
                for (key in keys) {
                    if (key.startsWith("setsphere_distmin:") || key.startsWith("camdrawmin:")) {
                        key.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.let { add(it.coerceAtLeast(0f)) }
                    }
                }
            }
            cur.copy(state = cur.state.copy(distMinMeters = values.minOrNull() ?: defaults.distMinMeters))
        }

        "setsphere_distmax", "camdrawmax" -> {
            val values = buildList {
                cur.inlineSetsphereDistMax?.let { add(it) }
                for (key in keys) {
                    if (key.startsWith("setsphere_distmax:") || key.startsWith("camdrawmax:")) {
                        key.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.let { add(it.coerceAtLeast(0f)) }
                    }
                }
            }
            cur.copy(state = cur.state.copy(distMaxMeters = values.minOrNull() ?: defaults.distMaxMeters))
        }

        "setsphere_valuemin", "camdrawalphamin" -> {
            val values = keys.mapNotNull { key ->
                if (key.startsWith("setsphere_valuemin:") || key.startsWith("camdrawalphamin:")) {
                    key.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                } else {
                    null
                }
            }
            cur.copy(state = cur.state.copy(valueMin = values.maxOrNull() ?: defaults.valueMin))
        }

        "setsphere_valuemax", "camdrawalphamax" -> {
            val values = keys.mapNotNull { key ->
                if (key.startsWith("setsphere_valuemax:") || key.startsWith("camdrawalphamax:")) {
                    key.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
                } else {
                    null
                }
            }
            cur.copy(state = cur.state.copy(valueMax = values.maxOrNull() ?: defaults.valueMax))
        }

        "setsphere_mode" -> {
            val modes = keys.mapNotNull { key ->
                if (key.startsWith("setsphere_mode:")) {
                    key.substringAfter(':').toIntOrNull()?.coerceIn(0, 2)
                } else {
                    null
                }
            }
            if (modes.isNotEmpty()) {
                cur.copy(state = cur.state.copy(mode = modes.last()), hasExplicitMode = true)
            } else {
                cur.copy(state = cur.state.copy(mode = defaults.mode), hasExplicitMode = false)
            }
        }

        "setsphere_origin" -> {
            val origins = keys.mapNotNull { key ->
                if (key.startsWith("setsphere_origin:")) {
                    key.substringAfter(':').toIntOrNull()?.coerceIn(
                        RlvaVisionSphereState.ORIGIN_AVATAR,
                        RlvaVisionSphereState.ORIGIN_CAMERA,
                    )
                } else {
                    null
                }
            }
            if (origins.isNotEmpty()) {
                cur.copy(state = cur.state.copy(origin = origins.last()), hasExplicitOrigin = true)
            } else {
                cur.copy(state = cur.state.copy(origin = defaults.origin), hasExplicitOrigin = false)
            }
        }

        "setsphere_tint", "camdrawcolor" -> {
            val tints = keys.mapNotNull { key ->
                if (key.startsWith("setsphere_tint:") || key.startsWith("camdrawcolor:")) {
                    parseSphereTintRgb(key.substringAfter(':'))
                } else {
                    null
                }
            }
            val remaining = tints.lastOrNull()
            if (remaining != null) {
                cur.copy(
                    state = cur.state.copy(
                        tintRed = remaining.first,
                        tintGreen = remaining.second,
                        tintBlue = remaining.third,
                    ),
                    hasExplicitTint = true,
                )
            } else {
                cur.copy(
                    state = cur.state.copy(
                        tintRed = defaults.tintRed,
                        tintGreen = defaults.tintGreen,
                        tintBlue = defaults.tintBlue,
                    ),
                    hasExplicitTint = false,
                )
            }
        }

        else -> cur
    }
}

internal fun mergeVisionSphereStates(
    store: RlvaRestrictionStore,
    sphereParamsByObject: Map<UUID, RlvaObjectSphereState>,
): RlvaVisionSphereState {
    val activeConfigs = store.objectIdsHoldingRestrictionMatching { isVisionSphereActivationKey(it) }
        .sortedBy { it.toString() }
        .map { objId -> sphereParamsByObject[objId] ?: RlvaObjectSphereState() }
    if (activeConfigs.isEmpty()) return RlvaVisionSphereState.INACTIVE
    val first = activeConfigs.first()
    var distMin = first.state.distMinMeters
    var distMax = first.state.distMaxMeters
    var valueMin = first.state.valueMin
    var valueMax = first.state.valueMax
    var tintR = if (first.hasExplicitTint) first.state.tintRed else 0f
    var tintG = if (first.hasExplicitTint) first.state.tintGreen else 0f
    var tintB = if (first.hasExplicitTint) first.state.tintBlue else 0f
    var mode = if (first.hasExplicitMode) first.state.mode else 0
    var origin = if (first.hasExplicitOrigin) first.state.origin else RlvaVisionSphereState.ORIGIN_AVATAR
    for (cfg in activeConfigs.drop(1)) {
        distMin = minOf(distMin, cfg.state.distMinMeters)
        distMax = minOf(distMax, cfg.state.distMaxMeters)
        valueMin = maxOf(valueMin, cfg.state.valueMin)
        valueMax = maxOf(valueMax, cfg.state.valueMax)
        if (cfg.hasExplicitTint) {
            tintR = cfg.state.tintRed
            tintG = cfg.state.tintGreen
            tintB = cfg.state.tintBlue
        }
        if (cfg.hasExplicitMode) {
            mode = cfg.state.mode
        }
        if (cfg.hasExplicitOrigin) {
            origin = cfg.state.origin
        }
    }
    return RlvaVisionSphereState(
        active = true,
        distMinMeters = distMin,
        distMaxMeters = distMax.coerceAtLeast(distMin),
        valueMin = valueMin,
        valueMax = valueMax,
        tintRed = tintR,
        tintGreen = tintG,
        tintBlue = tintB,
        mode = mode,
        origin = origin,
    )
}

internal fun parseForceTeleportEffect(
    objectId: UUID,
    option: String,
    param: String,
): RlvaEffect? {
    if (!param.equals("force", ignoreCase = true) || option.isEmpty()) return null
    val coordPart = option.substringBefore(';').trim()
    val rawParts = coordPart.split('/')
    return when (rawParts.size) {
        3 -> {
            val globalX = rawParts[0].trim().toDoubleOrNull()
            val globalY = rawParts[1].trim().toDoubleOrNull()
            val globalZ = rawParts[2].trim().toDoubleOrNull()
            if (
                globalX != null && globalY != null && globalZ != null &&
                globalX.isFinite() && globalY.isFinite() && globalZ.isFinite() &&
                globalX >= 0.0 && globalY >= 0.0 && globalZ >= 0.0
            ) {
                val regionX = floor(globalX / 256.0).toLong() * 256L
                val regionY = floor(globalY / 256.0).toLong() * 256L
                val regionHandle = (regionX shl 32) or (regionY and 0xFFFFFFFFL)
                val localX = (globalX % 256.0).toFloat().coerceIn(0f, 256f)
                val localY = (globalY % 256.0).toFloat().coerceIn(0f, 256f)
                val localZ = globalZ.toFloat().coerceIn(0f, 4096f)
                RlvaEffect.ForceTeleport(regionHandle, localX, localY, localZ, sourceObjectId = objectId)
            } else {
                null
            }
        }

        4 -> {
            val regionName = rawParts[0].trim()
            if (regionName.isEmpty() || regionName.toDoubleOrNull() != null) return null
            val localX = rawParts[1].trim().toDoubleOrNull()
            val localY = rawParts[2].trim().toDoubleOrNull()
            val localZ = rawParts[3].trim().toDoubleOrNull()
            if (
                localX != null && localY != null && localZ != null &&
                localX.isFinite() && localY.isFinite() && localZ.isFinite() &&
                localX >= 0.0 && localX <= 256.0 &&
                localY >= 0.0 && localY <= 256.0 &&
                localZ >= 0.0 && localZ <= 4096.0
            ) {
                RlvaEffect.ForceTeleportByName(
                    regionName = regionName,
                    localX = localX.toFloat(),
                    localY = localY.toFloat(),
                    localZ = localZ.toFloat(),
                    sourceObjectId = objectId,
                )
            } else {
                null
            }
        }

        else -> null
    }
}

private fun parseSphereTintRgb(option: String): Triple<Float, Float, Float>? {
    val rgb = option.split('/', ';').mapNotNull { it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() } }
    if (rgb.size < 3) return null
    return Triple(
        rgb[0].coerceIn(0f, 1f),
        rgb[1].coerceIn(0f, 1f),
        rgb[2].coerceIn(0f, 1f),
    )
}

private val SPHERE_PARAM_BEHAVIOURS = setOf(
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
)
