package app.linkpoint.core.tools

import java.util.UUID

/**
 * Resident online presence state mirrored to the simulator (`AgentControl.AWAY` + standard SL
 * Away/Busy built-in animations) and used to trigger rate-limited IM auto-responses.
 */
enum class PresenceStatus(val label: String, val shortLabel: String) {
    ONLINE("Online", "Online"),
    AWAY("Away", "Away"),
    BUSY("Busy (Do Not Disturb)", "Busy"),
    ;

    companion object {
        /** Standard Second Life built-in Away animation UUID (`ANIM_AGENT_AWAY`). */
        val AWAY_ANIM_ID: UUID = UUID.fromString("fd037134-85d4-f241-72c6-4f42164fedee")

        /** Standard Second Life built-in Busy animation UUID (`ANIM_AGENT_BUSY`). */
        val BUSY_ANIM_ID: UUID = UUID.fromString("efcf670c-2d18-8128-973a-034ebc806b67")

        fun fromKey(raw: String?): PresenceStatus = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ONLINE
    }
}
