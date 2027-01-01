package app.linkpoint.viewer.ui

import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandmarkFolderNode
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.SlurlDestination
import java.util.UUID

data class QuickTeleportTarget(
    val region: String,
    val x: Float,
    val y: Float,
    val z: Float,
)

enum class HistoryDateBucket {
    TODAY,
    YESTERDAY,
    EARLIER,
}

data class HistoryDateSection(
    val bucket: HistoryDateBucket,
    val entries: List<TeleportHistoryEntry>,
)

sealed interface LandmarkTreeDisplayRow {
    val stableKey: String

    data class FolderRow(
        val node: LandmarkFolderNode,
        val expanded: Boolean,
    ) : LandmarkTreeDisplayRow {
        override val stableKey: String = "folder_${node.folderId ?: "other"}"
    }

    data class LandmarkItemRow(
        val item: InventoryItem,
        val indentLevel: Int,
        val folderPath: String?,
    ) : LandmarkTreeDisplayRow {
        override val stableKey: String = "item_${item.id}"
    }
}

data class ResolvedLandmarkDestination(
    val destination: SlurlDestination,
    val slurl: String,
    val regionId: UUID? = null,
    val regionHandle: Long? = null,
)

/** Returns the first candidate URL that is a valid public `https://` URL without userinfo, or empty string. */
fun selectHttpsSplashUrl(vararg candidates: String?): String = candidates.firstNotNullOfOrNull { raw ->
    raw?.let { LoginClient.sanitizeOptionalHttpsUrl(it) }?.takeIf { it.isNotEmpty() }
}.orEmpty()
