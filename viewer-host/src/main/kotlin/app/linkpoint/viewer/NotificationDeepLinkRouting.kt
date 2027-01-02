package app.linkpoint.viewer

import java.util.UUID

/**
 * Pure-Kotlin deep-link routing helper used by [ViewerHost.handleNotificationDeepLink], extracted
 * so JVM unit tests can verify exact target routing for Private IMs, Group Chat, Group Notices,
 * Local Chat, and World Alerts.
 */
fun applyNotificationDeepLink(
    deepLink: NotificationDeepLink,
    knownName: (UUID) -> String?,
    knownGroupName: (UUID) -> String?,
    openPrivateIm: (targetId: UUID, label: String) -> Unit,
    openGroupChat: (groupId: UUID, label: String, showNotices: Boolean) -> Unit,
    openLocalChat: () -> Unit,
    openChatTab: (tabMode: Int) -> Unit,
    openWorldAlerts: () -> Unit,
    knownConferenceName: (UUID) -> String? = { null },
    openConferenceChat: (sessionId: UUID, label: String) -> Unit = { _, _ -> openChatTab(1) },
    openMcpControlCenter: () -> Unit = {},
    openAltMonitor: () -> Unit = {},
    openTransactions: () -> Unit = {},
    residentFallback: String = "Resident",
    conferenceFallback: String = "Conference",
    groupFallback: String = "Group",
    activeAccountScope: String? = null,
    openAccountSwitcher: (targetAccountScope: String) -> Unit = { openAltMonitor() },
) {
    val targetAccountScope = deepLink.accountScope?.trim()?.takeIf { it.isNotEmpty() }
    val currentAccountScope = activeAccountScope?.trim()?.takeIf { it.isNotEmpty() }
    if (
        targetAccountScope != null &&
        currentAccountScope != null &&
        !targetAccountScope.equals(currentAccountScope, ignoreCase = true)
    ) {
        openAccountSwitcher(targetAccountScope)
        return
    }
    when (deepLink.destination) {
        NotificationDestination.PRIVATE_IM -> {
            val targetId = deepLink.targetId
            if (targetId != null) {
                val label = deepLink.displayName?.takeIf { it.isNotBlank() }
                    ?: knownName(targetId)
                    ?: residentFallback
                openPrivateIm(targetId, label)
            } else {
                openChatTab(1)
            }
        }

        NotificationDestination.CONFERENCE_CHAT -> {
            val confId = deepLink.targetId
            if (confId != null) {
                val label = deepLink.displayName?.takeIf { it.isNotBlank() }
                    ?: knownConferenceName(confId)
                    ?: conferenceFallback
                openConferenceChat(confId, label)
            } else {
                openChatTab(1)
            }
        }

        NotificationDestination.GROUP_CHAT -> {
            val groupId = deepLink.targetId
            if (groupId != null) {
                val label = deepLink.displayName?.takeIf { it.isNotBlank() }
                    ?: knownGroupName(groupId)
                    ?: groupFallback
                openGroupChat(groupId, label, deepLink.showNotices)
            } else {
                openChatTab(2)
            }
        }

        NotificationDestination.LOCAL_CHAT -> {
            openLocalChat()
        }

        NotificationDestination.WORLD_ALERTS -> {
            openWorldAlerts()
        }

        NotificationDestination.MCP_CONTROL_CENTER -> {
            openMcpControlCenter()
        }

        NotificationDestination.ALT_MONITOR -> {
            openAltMonitor()
        }

        NotificationDestination.TRANSACTIONS -> {
            openTransactions()
        }
    }
}
