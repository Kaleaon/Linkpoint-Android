package app.linkpoint.core.tools

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One active RLVa restriction entry owned by an in-world object. */
data class RlvaRestriction(
    val objectId: UUID,
    val objectName: String,
    val behaviour: String,
    val option: String = "",
)

/** Action produced by the RLVa engine when an incoming `@command` requires a viewer response. */
sealed class RlvaEffect {
    data class ReplyOnChannel(val channel: Int, val message: String) : RlvaEffect()
    data class ForceSit(val targetId: UUID) : RlvaEffect()
    data object ForceUnsit : RlvaEffect()
    data class ForceTeleport(val x: Float, val y: Float, val z: Float) : RlvaEffect()
    data class ForceYaw(val yawRadians: Float) : RlvaEffect()
    data class QuerySharedFolder(val channel: Int, val subPath: String, val includeWornState: Boolean) : RlvaEffect()
}

/**
 * Firestorm-compatible **RLVa (RestrainedLove Viewer API)** command parser and restriction
 * state tracker.
 *
 * **Disabled by default** (`enabled = false`): when disabled, [processCommand] is a strict
 * no-op and every permission check returns `true` (unrestricted).
 */
class RlvaEngine(
    @Volatile var enabled: Boolean = false,
) {
    /** Map of issuing object UUID -> set of active `"behaviour"` or `"behaviour:option"` keys. */
    private val byObject = ConcurrentHashMap<UUID, MutableSet<String>>()
    private val objectNames = ConcurrentHashMap<UUID, String>()

    /** True if [rawMessage] looks like an RLVa owner-say command (`@cmd=param,...`). */
    fun isRlvaCommand(rawMessage: String): Boolean =
        rawMessage.length >= 2 && rawMessage[0] == '@'

    /**
     * Parse and apply one incoming RLVa command string (e.g. `@sit=n,tplm=n` or `@version=2222`).
     * Returns any side effects the session should dispatch (such as channel replies or force-sit).
     */
    fun processCommand(
        objectId: UUID,
        objectName: String,
        rawMessage: String,
    ): List<RlvaEffect> {
        if (!enabled || !isRlvaCommand(rawMessage)) return emptyList()
        if (objectName.isNotBlank()) objectNames[objectId] = objectName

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

            when (behaviour) {
                "clear" -> {
                    if (option.isEmpty()) {
                        byObject.remove(objectId)
                    } else {
                        byObject[objectId]?.removeIf { it.contains(option, ignoreCase = true) }
                        if (byObject[objectId]?.isEmpty() == true) byObject.remove(objectId)
                    }
                }
                "version" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.ReplyOnChannel(ch, RLV_VERSION_STRING)
                }
                "versionnew" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.ReplyOnChannel(ch, RLVA_VERSION_NEW_STRING)
                }
                "versionnum" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.ReplyOnChannel(ch, RLVA_VERSION_NUM)
                }
                "getstatus" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    val filter = option.lowercase()
                    val list = byObject[objectId].orEmpty()
                        .filter { filter.isEmpty() || it.contains(filter) }
                        .sorted()
                    effects += RlvaEffect.ReplyOnChannel(ch, if (list.isEmpty()) "/" else "/" + list.joinToString("/"))
                }
                "getstatusall" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    val filter = option.lowercase()
                    val list = byObject.values.flatten().distinct()
                        .filter { filter.isEmpty() || it.contains(filter) }
                        .sorted()
                    effects += RlvaEffect.ReplyOnChannel(ch, if (list.isEmpty()) "/" else "/" + list.joinToString("/"))
                }
                "sit" -> {
                    if (param == "force" && option.isNotEmpty()) {
                        runCatching { UUID.fromString(option) }.getOrNull()?.let { target ->
                            effects += RlvaEffect.ForceSit(target)
                        }
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }
                "unsit" -> {
                    if (param == "force") {
                        effects += RlvaEffect.ForceUnsit
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }
                "tpto" -> {
                    if (param == "force" && option.isNotEmpty()) {
                        val parts = option.split('/').mapNotNull { it.toFloatOrNull() }
                        if (parts.size >= 3) {
                            effects += RlvaEffect.ForceTeleport(parts[0], parts[1], parts[2])
                        }
                    }
                }
                "setrot" -> {
                    if (param == "force" && option.isNotEmpty()) {
                        option.toFloatOrNull()?.let { rad ->
                            effects += RlvaEffect.ForceYaw(rad)
                        }
                    }
                }
                "getinv" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QuerySharedFolder(channel = ch, subPath = option, includeWornState = false)
                }
                "getinvworn" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QuerySharedFolder(channel = ch, subPath = option, includeWornState = true)
                }
                else -> applyRestriction(objectId, behaviour, option, param)
            }
        }
        return effects
    }

    private fun applyRestriction(objectId: UUID, behaviour: String, option: String, param: String) {
        val key = if (option.isEmpty()) behaviour else "$behaviour:$option"
        when (param.lowercase()) {
            "n", "add" -> {
                val set = byObject.computeIfAbsent(objectId) { ConcurrentHashMap.newKeySet() }
                set += key
            }
            "y", "rem" -> {
                byObject[objectId]?.remove(key)
                if (byObject[objectId]?.isEmpty() == true) byObject.remove(objectId)
            }
        }
    }

    /** Remove all restrictions owned by a detached/deleted object. */
    fun releaseObject(objectId: UUID) {
        byObject.remove(objectId)
        objectNames.remove(objectId)
    }

    /** Clear every restriction (e.g. on logout or when user disables RLVa). */
    fun clearAll() {
        byObject.clear()
        objectNames.clear()
    }

    /** True if [behaviour] is actively restricted by any object while RLVa is enabled. */
    fun isRestricted(behaviour: String, option: String = ""): Boolean {
        if (!enabled) return false
        val b = behaviour.lowercase()
        val exact = if (option.isEmpty()) b else "$b:${option.lowercase()}"
        return byObject.values.any { set -> b in set || exact in set }
    }

    // ---- High-level enforcement gates ----
    fun canSit(): Boolean = !isRestricted("sit")
    fun canUnsit(): Boolean = !isRestricted("unsit")
    fun canTeleportLandmark(): Boolean = !isRestricted("tplm")
    fun canTeleportLocation(): Boolean = !isRestricted("tploc")
    fun canAcceptTeleportLure(senderId: UUID? = null): Boolean =
        !isRestricted("tplure") || (senderId != null && !isRestricted("tplure", senderId.toString()))
    fun canSendChat(channel: Int = 0): Boolean = if (channel == 0) !isRestricted("sendchat") else true
    fun canReceiveChat(): Boolean = !isRestricted("recvchat")
    fun canSendIm(targetId: UUID? = null): Boolean =
        !isRestricted("sendim") || (targetId != null && !isRestricted("sendim", targetId.toString()))
    fun canReceiveIm(senderId: UUID? = null): Boolean =
        !isRestricted("recvim") || (senderId != null && !isRestricted("recvim", senderId.toString()))
    fun canFly(): Boolean = !isRestricted("fly")
    fun canOpenInventory(): Boolean = !isRestricted("showinv")
    fun canOpenWorldMap(): Boolean = !isRestricted("showworldmap")
    fun canShowMinimap(): Boolean = !isRestricted("showminimap")
    fun canShowNames(): Boolean = !isRestricted("shownames") && !isRestricted("shownametags")
    fun canShowLocation(): Boolean = !isRestricted("showloc")
    fun canDetach(attachPointName: String = ""): Boolean =
        !isRestricted("detach") && (attachPointName.isEmpty() || !isRestricted("detach", attachPointName))
    fun canAddOutfit(wearableTypeName: String = ""): Boolean =
        !isRestricted("addoutfit") && (wearableTypeName.isEmpty() || !isRestricted("addoutfit", wearableTypeName))
    fun canRemoveOutfit(wearableTypeName: String = ""): Boolean =
        !isRestricted("remoutfit") && (wearableTypeName.isEmpty() || !isRestricted("remoutfit", wearableTypeName))
    fun canModifyOutfit(): Boolean = canAddOutfit() && canRemoveOutfit()

    /** Maximum allowed camera distance in meters (`@camdistmax:<dist>` / `@camzoommax`), or null if unrestricted. */
    fun maxCameraDistanceMeters(): Float? {
        if (!enabled) return null
        var limit: Float? = null
        for (set in byObject.values) {
            for (k in set) {
                if (k.startsWith("camdistmax:") || k.startsWith("camzoommax:")) {
                    val d = k.substringAfter(':').toFloatOrNull()
                    if (d != null && d >= 0.25f) {
                        limit = minOf(limit ?: d, d)
                    }
                }
            }
        }
        return limit
    }

    /** Maximum touch distance in meters (`@fartouch` / `@fartouch:<dist>`), or null if unrestricted. */
    fun maxTouchDistanceMeters(): Float? {
        if (!enabled) return null
        var limit: Float? = null
        for (set in byObject.values) {
            for (k in set) {
                if (k == "fartouch") {
                    limit = minOf(limit ?: 1.5f, 1.5f)
                } else if (k.startsWith("fartouch:")) {
                    val d = k.substringAfter(':').toFloatOrNull()
                    if (d != null && d >= 0f) {
                        limit = minOf(limit ?: d, d)
                    }
                }
            }
        }
        return limit
    }

    /** Format `#RLV` folder responses for `@getinv` and `@getinvworn`. */
    fun formatSharedFolderReply(subFolderNames: List<String>, includeWornState: Boolean): String {
        val clean = subFolderNames.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(".") }.sorted()
        return if (!includeWornState) {
            clean.joinToString(",")
        } else {
            (listOf("|00") + clean.map { "$it|00" }).joinToString(",")
        }
    }

    /** Snapshot of all active restrictions for the Settings / HUD RLVa audit sheet. */
    fun activeRestrictions(): List<RlvaRestriction> {
        if (!enabled) return emptyList()
        val out = ArrayList<RlvaRestriction>()
        for ((objId, set) in byObject) {
            val name = objectNames[objId] ?: objId.toString().take(8)
            for (k in set.sorted()) {
                val parts = k.split(':', limit = 2)
                out += RlvaRestriction(
                    objectId = objId,
                    objectName = name,
                    behaviour = parts[0],
                    option = parts.getOrElse(1) { "" },
                )
            }
        }
        return out
    }

    val activeCount: Int get() = if (!enabled) 0 else byObject.values.sumOf { it.size }

    companion object {
        const val RLV_VERSION_STRING = "RestrainedLove viewer v2.9.28 (Linkpoint RLVa 2.4.2)"
        const val RLVA_VERSION_NEW_STRING = "RestrainedLove viewer v2.9.28 (Linkpoint RLVa 2.4.2.0)"
        const val RLVA_VERSION_NUM = "2092800"
    }
}
