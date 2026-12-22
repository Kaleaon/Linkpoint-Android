package app.linkpoint.core.net

import app.linkpoint.core.model.EstateAccessListFlags
import app.linkpoint.core.model.EstateOwnerReply
import java.util.UUID

internal fun encodeSimWideDeletesMessage(
    agentId: UUID,
    sessionId: UUID,
    targetId: UUID,
    flags: Int,
): Outgoing = Outgoing(
    Msg.SimWideDeletes,
    WireWriter()
        .uuid(agentId)
        .uuid(sessionId)
        .uuid(targetId)
        .u32(flags.toLong() and 0xFFFFFFFFL)
        .toByteArray(),
    true,
)

internal fun decodeEstateOwnerReplyPayload(
    method: String,
    params: List<String>,
): EstateOwnerReply {
    fun parseUuidOrNull(raw: String?): UUID? {
        if (raw.isNullOrBlank()) return null
        return try {
            UUID.fromString(raw.trim()).takeIf { it != Messages.NULL_UUID }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun extractUuids(values: List<String>): List<UUID> = values.mapNotNull(::parseUuidOrNull).distinct()

    return when (method.lowercase()) {
        "estateupdateinfo" -> {
            val estateName = params.getOrNull(0).orEmpty()
            val estateOwnerId = parseUuidOrNull(params.getOrNull(1))
            val estateId = params.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L
            val estateFlags = params.getOrNull(3)?.trim()?.toLongOrNull() ?: 0L
            val rawSun = params.getOrNull(4)?.trim()?.toFloatOrNull() ?: 0f
            val sunHour = if (rawSun > 24f) rawSun / 1024f else rawSun
            val parentEstateId = params.getOrNull(5)?.trim()?.toLongOrNull() ?: 0L
            val covenantId = parseUuidOrNull(params.getOrNull(6))
            val covenantTimestamp = params.getOrNull(7)?.trim()?.toLongOrNull() ?: 0L
            val abuseEmail = params.getOrNull(9).orEmpty()
            EstateOwnerReply.EstateUpdateInfo(
                estateName = estateName,
                estateOwnerId = estateOwnerId,
                estateId = estateId,
                estateFlags = estateFlags,
                sunHour = sunHour,
                parentEstateId = parentEstateId,
                covenantId = covenantId,
                covenantTimestamp = covenantTimestamp,
                abuseEmail = abuseEmail,
            )
        }

        "setaccess" -> {
            val estateId = params.getOrNull(0)?.trim()?.toLongOrNull() ?: 0L
            val flags = params.getOrNull(1)?.trim()?.toIntOrNull()
            val numAllowed = params.getOrNull(2)?.trim()?.toIntOrNull()
            val numGroups = params.getOrNull(3)?.trim()?.toIntOrNull()
            val numBanned = params.getOrNull(4)?.trim()?.toIntOrNull()
            val numManagers = params.getOrNull(5)?.trim()?.toIntOrNull()
            if (params.size >= 6 && flags != null && numAllowed != null && numGroups != null && numBanned != null && numManagers != null) {
                val uuids = extractUuids(params.drop(6))
                val hasAllowed = (flags and EstateAccessListFlags.ALLOWED_AGENTS) != 0
                val hasGroups = (flags and EstateAccessListFlags.ALLOWED_GROUPS) != 0
                val hasBanned = (flags and EstateAccessListFlags.BANNED_AGENTS) != 0
                val hasManagers = (flags and EstateAccessListFlags.MANAGERS) != 0
                val setBits = listOf(hasAllowed, hasGroups, hasBanned, hasManagers).count { it }
                if (setBits == 1) {
                    EstateOwnerReply.SetAccess(
                        estateId = estateId,
                        flags = flags,
                        allowedAgents = if (hasAllowed) uuids else null,
                        allowedGroups = if (hasGroups) uuids else null,
                        bannedAgents = if (hasBanned) uuids else null,
                        managers = if (hasManagers) uuids else null,
                    )
                } else if (setBits > 1) {
                    var cursor = 0
                    fun takeSlice(enabled: Boolean, count: Int): List<UUID>? {
                        if (!enabled) return null
                        val end = (cursor + count.coerceAtLeast(0)).coerceAtMost(uuids.size)
                        val slice = uuids.subList(cursor, end).toList()
                        cursor = end
                        return slice
                    }
                    EstateOwnerReply.SetAccess(
                        estateId = estateId,
                        flags = flags,
                        allowedAgents = takeSlice(hasAllowed, numAllowed),
                        allowedGroups = takeSlice(hasGroups, numGroups),
                        bannedAgents = takeSlice(hasBanned, numBanned),
                        managers = takeSlice(hasManagers, numManagers),
                    )
                } else {
                    EstateOwnerReply.SetAccess(
                        estateId = estateId,
                        flags = flags,
                        allowedAgents = uuids,
                    )
                }
            } else {
                EstateOwnerReply.SetAccess(
                    estateId = estateId,
                    flags = flags ?: EstateAccessListFlags.ALLOWED_AGENTS,
                    allowedAgents = extractUuids(params),
                )
            }
        }

        "setmanagers" -> EstateOwnerReply.SetManagers(
            estateId = params.getOrNull(0)?.trim()?.toLongOrNull(),
            managers = extractUuids(params),
        )

        "setallowedgroups" -> EstateOwnerReply.SetAllowedGroups(
            estateId = params.getOrNull(0)?.trim()?.toLongOrNull(),
            allowedGroups = extractUuids(params),
        )

        "setbanned" -> EstateOwnerReply.SetBanned(
            estateId = params.getOrNull(0)?.trim()?.toLongOrNull(),
            bannedAgents = extractUuids(params),
        )

        else -> EstateOwnerReply.Unknown(method = method, params = params)
    }
}
