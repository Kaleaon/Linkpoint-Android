package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker

/**
 * Explicit allowlist of restriction-only RLVa behaviours enforced by [RlvaEngine].
 *
 * Commands handled by dedicated branches in [RlvaEngine.processCommand] (such as `@clear`,
 * `@version*`, `@getstatus*`, `@sit`, `@attach*`, `@detach*`, `@setsphere*`, `@camdraw*`,
 * `@findfolder*`, `@getpath*`, `@*this`) are dispatched directly; any other behaviour must
 * appear here to be written to [RlvaRestrictionStore], otherwise it is recorded as
 * [RlvaAuditOutcome.UNSUPPORTED].
 */
internal val SUPPORTED_RESTRICTION_BEHAVIOURS: Set<String> = setOf(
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
    "shownametags",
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
    "edit",
    "edit_sec",
    "editobj",
    "fartouch",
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

/** Format `@getstatus` / `@getstatusall` reply keys using [separator]. */
internal fun formatGetStatusReply(keys: List<String>, separator: String): String = if (keys.isEmpty()) {
    separator
} else {
    separator + keys.joinToString(separator)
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
    "shownametags",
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
    "setsphere",
    "setsphere_distmin",
    "setsphere_distmax",
    "setsphere_valuemin",
    "setsphere_valuemax",
    "setsphere_tint",
    "setsphere_mode",
    -> RlvaCommandCategory.CAMERA_AND_VISION

    "permissive",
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
    "edit_sec",
    -> RlvaCommandCategory.WORLD_AND_ENVIRONMENT

    else -> RlvaCommandCategory.WORLD_AND_ENVIRONMENT
}
