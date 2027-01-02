package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.isHiddenRlvFolderName
import kotlin.math.PI

/**
 * Explicit allowlist of restriction-only RLVa behaviours enforced by [RlvaEngine].
 *
 * Commands handled by dedicated branches in [RlvaEngine.processCommand] (such as `@clear`,
 * `@notify`, `@version*`, `@getstatus*`, `@sit`, `@attach*`, `@detach*`, `@setsphere*`, `@camdraw*`,
 * `@findfolder*`, `@getpath*`, `@*this`) are dispatched directly; any other behaviour must
 * appear here to be written to [RlvaRestrictionStore], otherwise it is recorded as
 * [RlvaAuditOutcome.UNSUPPORTED].
 */
val SUPPORTED_RESTRICTION_BEHAVIOURS: Set<String> = setOf(
    // Movement & sit
    "sittp",
    "standtp",
    "fly",
    "alwaysrun",
    "temprun",
    // Teleport & map
    "tplm",
    "tploc",
    "tplure",
    "tplure_sec",
    "accepttp",
    "accepttp_sec",
    "tprequest",
    "tprequest_sec",
    "accepttprequest",
    "accepttprequest_sec",
    "showworldmap",
    "showminimap",
    "showloc",
    // Outfit & inventory
    "showinv",
    "viewtexture",
    "addattach",
    "addoutfit",
    "defaultwear",
    "sharedwear",
    "sharedunwear",
    "unsharedwear",
    "unsharedunwear",
    "share",
    "share_sec",
    "viewnote",
    "viewscript",
    // Chat & IM
    "sendchat",
    "recvchat",
    "recvchat_sec",
    "recvchatfrom",
    "emote",
    "recvemote",
    "recvemote_sec",
    "recvemotefrom",
    "sendim",
    "sendim_sec",
    "sendimto",
    "recvim",
    "recvim_sec",
    "recvimfrom",
    "startim",
    "startim_sec",
    "startimto",
    "chatshout",
    "chatnormal",
    "chatwhisper",
    "redirchat",
    "rediremote",
    "sendchannel",
    "sendchannel_sec",
    "sendchannel_except",
    "sendgesture",
    "shownames",
    "shownames_sec",
    "shownametags",
    "shownametags_sec",
    // Camera & vision
    "camunlock",
    "camdistmin",
    "camdistmax",
    "camzoommin",
    "camzoommax",
    "camavdist",
    "camtextures",
    "setcam",
    "setcam_distmin",
    "setcam_distmax",
    "setcam_fovmin",
    "setcam_fovmax",
    "setcam_unlock",
    "setcam_avdist",
    "setcam_textures",
    // World & environment
    "permissive",
    "setgroup",
    "shownearby",
    "setenv",
    "rez",
    "showhud",
    "showhovertext",
    "showhovertextall",
    "showhovertexthud",
    "showhovertextworld",
    "touchhud",
    "touchhud_sec",
    "touchthis",
    "touchworld",
    "touchworld_sec",
    "touchattach",
    "touchattach_sec",
    "touchattachself",
    "touchattachself_sec",
    "touchattachother",
    "touchattachother_sec",
    "touchall",
    "touchall_sec",
    "touchme",
    "edit",
    "edit_sec",
    "editobj",
    "editworld",
    "editworld_sec",
    "editattach",
    "editattach_sec",
    "fartouch",
    "pay",
    "buy",
    "interact",
)

/**
 * Parse `@getstatus[:<filter>[;<sep>]]` / `@getstatusall[:<filter>[;<sep>]]` option into
 * `(lowercaseFilter, separator)`, defaulting separator to `"/"` when omitted or empty.
 */
internal fun parseGetStatusOption(option: String): Pair<String, String> {
    val sepIdx = option.indexOf(';')
    if (sepIdx < 0) {
        return option.trim().lowercase() to "/"
    }
    val filter = option.substring(0, sepIdx).trim().lowercase()
    val sep = option.substring(sepIdx + 1).ifEmpty { "/" }
    return filter to sep
}

/**
 * Parse `@notify:<channel>[;<filter>]` option into `(channel, lowercaseFilter)`.
 * Returns `null` when `<channel>` is missing, non-numeric, or not strictly positive (`<= 0`).
 */
internal fun parseRlvaNotifyOption(option: String): Pair<Int, String>? {
    val sepIdx = option.indexOf(';')
    val channelToken = (if (sepIdx < 0) option else option.substring(0, sepIdx)).trim()
    val channel = channelToken.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val filter = if (sepIdx < 0) "" else option.substring(sepIdx + 1).trim().lowercase()
    return channel to filter
}

/** Format `@getstatus` / `@getstatusall` reply keys using [separator]. */
internal fun formatGetStatusReply(keys: List<String>, separator: String): String = if (keys.isEmpty()) {
    separator
} else {
    separator + keys.joinToString(separator)
}

/**
 * Parse `@setgroup:<group>[;<role>]=force` option into `(groupSpecifier, optionalRoleTitle)`.
 * Returns `null` when the group specifier is blank.
 */
internal fun parseSetGroupOption(option: String): Pair<String, String?>? {
    val sepIdx = option.indexOf(';')
    val groupSpec = (if (sepIdx < 0) option else option.substring(0, sepIdx)).trim()
    if (groupSpec.isEmpty()) return null
    val roleTitle = if (sepIdx < 0) null else option.substring(sepIdx + 1).trim().ifEmpty { null }
    return groupSpec to roleTitle
}

/**
 * Parse an RLVa `(attachpt)` folder-name suffix (e.g. `Cuffs (left hand)` or `(neck)`)
 * from the leaf folder segment of [folderPath] via [WornAttachmentTracker.pointIdForName].
 */
internal fun parseAttachPointSuffixFromFolderPath(folderPath: String): Int? {
    val leaf = folderPath.trim().trimEnd('/').substringAfterLast('/').trim()
    if (!leaf.endsWith(')')) return null
    val openIdx = leaf.lastIndexOf('(')
    if (openIdx < 0) return null
    val candidate = leaf.substring(openIdx + 1, leaf.length - 1).trim()
    if (candidate.isEmpty()) return null
    return WornAttachmentTracker.pointIdForName(candidate)
}

/** Classify an RLVa behaviour token into its [RlvaCommandCategory]. */
internal fun classifyRlvaCommandBehaviour(behaviour: String): RlvaCommandCategory = when (behaviour.trim().lowercase()) {
    "sit",
    "sitground",
    "unsit",
    "getsitid",
    "sittp",
    "standtp",
    "fly",
    "alwaysrun",
    "temprun",
    "setrot",
    -> RlvaCommandCategory.MOVEMENT_AND_SIT

    "tpto",
    "tplm",
    "tploc",
    "tplure",
    "tplure_sec",
    "accepttp",
    "accepttp_sec",
    "tprequest",
    "tprequest_sec",
    "accepttprequest",
    "accepttprequest_sec",
    "showworldmap",
    "showminimap",
    "showloc",
    -> RlvaCommandCategory.TELEPORT_AND_MAP

    "showinv",
    "viewtexture",
    "attach",
    "attachover",
    "attachall",
    "attachallover",
    "detach",
    "detachall",
    "remattach",
    "addattach",
    "remoutfit",
    "addoutfit",
    "detachme",
    "defaultwear",
    "sharedwear",
    "sharedunwear",
    "unsharedwear",
    "unsharedunwear",
    "getinv",
    "getinvworn",
    "findfolder",
    "findfolders",
    "getpath",
    "getpathnew",
    "attachthis",
    "attachoverthis",
    "attachallthis",
    "attachalloverthis",
    "detachthis",
    "detachallthis",
    "getattach",
    "getoutfit",
    "share",
    "share_sec",
    "viewnote",
    "viewscript",
    -> RlvaCommandCategory.OUTFIT_AND_INVENTORY

    "sendchat",
    "recvchat",
    "recvchat_sec",
    "recvchatfrom",
    "emote",
    "recvemote",
    "recvemote_sec",
    "recvemotefrom",
    "sendim",
    "sendim_sec",
    "sendimto",
    "recvim",
    "recvim_sec",
    "recvimfrom",
    "startim",
    "startim_sec",
    "startimto",
    "chatshout",
    "chatnormal",
    "chatwhisper",
    "redirchat",
    "rediremote",
    "sendchannel",
    "sendchannel_sec",
    "sendchannel_except",
    "sendgesture",
    "shownames",
    "shownames_sec",
    "shownametags",
    "shownametags_sec",
    -> RlvaCommandCategory.CHAT_AND_IM

    "camunlock",
    "camdistmin",
    "camdistmax",
    "camzoommin",
    "camzoommax",
    "camdrawmin",
    "camdrawmax",
    "camdrawalphamin",
    "camdrawalphamax",
    "camdrawcolor",
    "camavdist",
    "camtextures",
    "setcam",
    "setcam_distmin",
    "setcam_distmax",
    "setcam_fovmin",
    "setcam_fovmax",
    "setcam_unlock",
    "setcam_avdist",
    "setcam_textures",
    "setsphere",
    "setsphere_distmin",
    "setsphere_distmax",
    "setsphere_valuemin",
    "setsphere_valuemax",
    "setsphere_tint",
    "setsphere_mode",
    "setsphere_origin",
    -> RlvaCommandCategory.CAMERA_AND_VISION

    "notify",
    "permissive",
    "getgroup",
    "setgroup",
    "shownearby",
    "showhovertext",
    "showhovertextall",
    "showhovertexthud",
    "showhovertextworld",
    "adjustheight",
    "touchhud_sec",
    "touchworld_sec",
    "touchattach_sec",
    "touchattachself_sec",
    "touchattachother_sec",
    "touchall_sec",
    "touchme",
    "edit_sec",
    "editworld",
    "editworld_sec",
    "editattach",
    "editattach_sec",
    "pay",
    "buy",
    "interact",
    -> RlvaCommandCategory.WORLD_AND_ENVIRONMENT

    else -> RlvaCommandCategory.WORLD_AND_ENVIRONMENT
}

internal fun isRlvaPolicyExemptCommand(
    behaviour: String,
    param: String,
    ownerAuthorized: Boolean = true,
): Boolean {
    val b = behaviour.trim().lowercase()
    if (b == "clear") {
        return true
    }
    if (b == "version" || b == "versionnew" || b == "versionnum" || b == "getstatus" || b == "getstatusall") {
        return ownerAuthorized
    }
    val p = param.trim().lowercase()
    return p == "y" || p == "rem"
}

internal fun formatRlvaGetAttachReply(
    wornPointIds: Set<Int>,
    pointName: String,
    maxAttachmentPointId: Int,
): String {
    if (pointName.isNotEmpty()) {
        val pt = WornAttachmentTracker.pointIdForName(pointName) ?: return "0"
        return if (pt in wornPointIds) "1" else "0"
    }
    val sb = StringBuilder(maxAttachmentPointId + 1)
    for (pt in 0..maxAttachmentPointId) {
        sb.append(if (pt > 0 && pt in wornPointIds) '1' else '0')
    }
    return sb.toString()
}

/**
 * Canonical RLVa `@getoutfit` wearable order (RLV 2.9.28 / RLVa 2.4.2):
 * 9 alphabetical clothing layers, 4 mandatory body parts, and 4 BoM / physics layers.
 */
internal val RLVA_DEFAULT_OUTFIT_ORDER: List<WearableType> = listOf(
    WearableType.GLOVES,
    WearableType.JACKET,
    WearableType.PANTS,
    WearableType.SHIRT,
    WearableType.SHOES,
    WearableType.SKIRT,
    WearableType.SOCKS,
    WearableType.UNDERPANTS,
    WearableType.UNDERSHIRT,
    WearableType.SKIN,
    WearableType.EYES,
    WearableType.HAIR,
    WearableType.SHAPE,
    WearableType.ALPHA,
    WearableType.TATTOO,
    WearableType.PHYSICS,
    WearableType.UNIVERSAL,
)

internal fun formatRlvaGetOutfitReply(
    wornTypes: Set<WearableType>,
    layerName: String,
    outfitOrder: List<WearableType>,
): String {
    if (layerName.isNotEmpty()) {
        val target = WearableType.entries.firstOrNull { it.rlvaName == layerName.trim().lowercase() } ?: return "0"
        return if (target in wornTypes) "1" else "0"
    }
    val sb = StringBuilder(outfitOrder.size)
    for (type in outfitOrder) {
        sb.append(if (type in wornTypes) '1' else '0')
    }
    return sb.toString()
}

internal fun wrapRlvaAngle(angle: Float): Float {
    val twoPi = (2.0 * PI).toFloat()
    var wrapped = angle % twoPi
    if (wrapped > PI) {
        wrapped -= twoPi
    } else if (wrapped < -PI) {
        wrapped += twoPi
    }
    return wrapped
}

internal fun formatRlvaSharedFolderReply(
    subFolderNames: List<String>,
    includeWornState: Boolean,
    selfWornMask: String,
    childWornMasks: Map<String, String>,
): String {
    val clean = subFolderNames.map { it.trim() }.filter { !isHiddenRlvFolderName(it) }.sorted()
    return if (!includeWornState) {
        clean.joinToString(",")
    } else {
        (listOf("|$selfWornMask") + clean.map { "$it|${childWornMasks[it] ?: "00"}" }).joinToString(",")
    }
}

internal fun rlvaWornStateDigit(
    inv: app.linkpoint.core.model.InventoryState,
    items: List<app.linkpoint.core.model.InventoryItem>,
    wornItemIds: Set<java.util.UUID>,
): Int {
    if (items.isEmpty()) return 0
    var wornCount = 0
    for (item in items) {
        val targetId = inv.linkTargetId(item)
        if (item.id in wornItemIds || targetId in wornItemIds) {
            wornCount++
        }
    }
    return when {
        wornCount == 0 -> 1
        wornCount == items.size -> 3
        else -> 2
    }
}
