package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.inventoryLayoutModeOverride
import app.linkpoint.viewer.layout.LpLayoutPackDescriptors
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import java.util.UUID

internal val UuidListSaver = listSaver<List<UUID>, String>(
    save = { list -> list.map(UUID::toString) },
    restore = { saved -> saved.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() } },
)

enum class InventoryLayoutMode(val prefValue: String) {
    LIST("list"),
    GRID("grid"),
    ;

    companion object {
        fun fromPrefValue(
            value: String?,
            defaultMode: InventoryLayoutMode = LIST,
        ): InventoryLayoutMode = entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: defaultMode
    }
}

@Composable
internal fun rememberPackDefaultInventoryLayoutMode(): InventoryLayoutMode {
    val activePackKey = LocalLinkpointLayout.current.key
    return remember(activePackKey) {
        if (LpLayoutPackDescriptors.isTileNavPack(activePackKey)) {
            InventoryLayoutMode.GRID
        } else {
            InventoryLayoutMode.LIST
        }
    }
}

@Composable
internal fun SyncUnsetInventoryLayoutMode(
    host: ViewerHost,
    defaultLayoutMode: InventoryLayoutMode,
    applyDefault: (InventoryLayoutMode) -> Unit,
) {
    LaunchedEffect(host, defaultLayoutMode) {
        if (host.prefs.inventoryLayoutModeOverride == null) {
            applyDefault(defaultLayoutMode)
        }
    }
}

internal fun resolveInventorySubViewTab(activeSubView: String): InventoryTab = when (activeSubView) {
    "recent" -> InventoryTab.RECENT
    "worn" -> InventoryTab.WORN
    "inbox" -> InventoryTab.INBOX
    "library" -> InventoryTab.LIBRARY
    else -> InventoryTab.ALL
}
