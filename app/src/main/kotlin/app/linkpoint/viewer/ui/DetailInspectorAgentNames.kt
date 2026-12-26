package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

@Composable
internal fun rememberResolvedAgentNames(
    host: ViewerHost,
    vararg agentIds: UUID?,
): Map<UUID, String> {
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val validIds = remember(*agentIds) {
        agentIds.mapNotNull { id ->
            id?.takeUnless { it == Messages.NULL_UUID }
        }.distinct()
    }
    LaunchedEffect(validIds, isConnected) {
        if (!isConnected) return@LaunchedEffect
        val currentNames = host.session.knownNames.value
        for (id in validIds) {
            if (currentNames[id].isNullOrBlank()) {
                host.session.requestAgentName(id)
            }
        }
    }
    return knownNames
}

internal fun Map<UUID, String>.resolveAgentName(
    agentId: UUID?,
    fallback: String? = null,
    uuidFallback: Boolean = false,
): String {
    val validId = agentId?.takeUnless { it == Messages.NULL_UUID }
        ?: return fallback?.takeIf { it.isNotBlank() } ?: "—"
    return this[validId]?.takeIf { it.isNotBlank() }
        ?: fallback?.takeIf { it.isNotBlank() }
        ?: if (uuidFallback) validId.toString() else "—"
}
