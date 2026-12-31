package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.viewer.data.OfflineOutboxError
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun resolveWorldHudSafeDrawingSides(
    shellOverlayInsets: PaddingValues,
    layoutDirection: LayoutDirection,
): WindowInsetsSides? {
    var sides: WindowInsetsSides? = null
    fun add(side: WindowInsetsSides) {
        sides = sides?.plus(side) ?: side
    }
    if (shellOverlayInsets.calculateStartPadding(layoutDirection) <= 0.dp) {
        add(WindowInsetsSides.Start)
    }
    if (shellOverlayInsets.calculateTopPadding() <= 0.dp) {
        add(WindowInsetsSides.Top)
    }
    if (shellOverlayInsets.calculateEndPadding(layoutDirection) <= 0.dp) {
        add(WindowInsetsSides.End)
    }
    if (shellOverlayInsets.calculateBottomPadding() <= 0.dp) {
        add(WindowInsetsSides.Bottom)
    }
    return sides
}

@Composable
fun Modifier.worldHudOverlayInsetPadding(shellOverlayInsets: PaddingValues): Modifier {
    val safeDrawingSides = resolveWorldHudSafeDrawingSides(
        shellOverlayInsets = shellOverlayInsets,
        layoutDirection = LocalLayoutDirection.current,
    )
    return this
        .then(
            if (safeDrawingSides != null) {
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(safeDrawingSides))
            } else {
                Modifier
            },
        )
        .padding(shellOverlayInsets)
}

/**
 * Compact modal-safe locked state shown inside bottom sheets or dialogs when an active RLVa
 * restriction (such as `@showinv=n`) blocks access, keeping emergency release actions reachable
 * without expanding to full-screen height.
 */
@Composable
fun RlvaLockedModalPlaceholder(
    title: String,
    message: String,
    onEmergencyClear: () -> Unit,
    onDisableRlva: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    closeTestTag: String? = null,
    embeddedInSheet: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    ThemedToolPanel(
        title = title,
        subtitle = stringResource(UiComponentsR.string.social_rlva_restriction_active_subtitle),
        accentColor = cs.tertiary,
        onClose = onClose,
        closeTestTag = closeTestTag,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Locked,
                contentDescription = null,
                tint = cs.tertiary,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.linkpointAssertiveAlert(announcement = message),
            )
        }
        ThemedButton(
            onClick = onEmergencyClear,
            variant = ThemedButtonVariant.PRIMARY,
            colors = ButtonDefaults.buttonColors(
                containerColor = cs.error,
                contentColor = cs.onError,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("rlva_locked_emergency_clear"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Unlocked,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(
                text = stringResource(UiComponentsR.string.social_rlva_emergency_clear_all),
                softWrap = true,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        ThemedButton(
            onClick = onDisableRlva,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("rlva_locked_disable"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.PermissionsShield,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(
                text = stringResource(UiComponentsR.string.social_rlva_disable),
            )
        }
    }
}

@Composable
fun pathfindingUseTypeLabel(useType: PathfindingLinksetUseType): String = when (useType) {
    PathfindingLinksetUseType.WALKABLE -> viewerStringResource("settings_estate_pathfinding_type_walkable", "Walkable")
    PathfindingLinksetUseType.STATIC_OBSTACLE -> viewerStringResource("settings_estate_pathfinding_type_static_obstacle", "Static obstacle")
    PathfindingLinksetUseType.DYNAMIC_OBSTACLE -> viewerStringResource("settings_estate_pathfinding_type_dynamic_obstacle", "Dynamic obstacle")
    PathfindingLinksetUseType.MATERIAL_VOLUME -> viewerStringResource("settings_estate_pathfinding_type_material_volume", "Material volume")
    PathfindingLinksetUseType.EXCLUSION_VOLUME -> viewerStringResource("settings_estate_pathfinding_type_exclusion_volume", "Exclusion volume")
    PathfindingLinksetUseType.DYNAMIC_PHANTOM -> viewerStringResource("settings_estate_pathfinding_type_dynamic_phantom", "Dynamic phantom")
    PathfindingLinksetUseType.UNKNOWN -> "unknown"
}

/** Resolves a human-readable display filename for a SAF [Uri] off the main thread. */
fun resolveDocumentDisplayName(
    context: Context,
    uri: Uri,
): String? {
    val queried = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }
    return queried ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
}

fun formatOfflineOutboxError(
    context: Context,
    code: OfflineOutboxError,
    detail: String? = null,
): String = when (code) {
    OfflineOutboxError.ENCRYPTION_UNAVAILABLE ->
        ViewerResourceBridge.getStringByName(
            context,
            "offline_outbox_encryption_unavailable",
            "Device encryption is unavailable; offline outbox cannot store this item safely.",
        )

    OfflineOutboxError.QUEUE_FULL ->
        ViewerResourceBridge.getQuantityStringByName(
            context,
            "offline_outbox_queue_full",
            "Offline outbox is full (%1\$d item).",
            "Offline outbox is full (%1\$d items).",
            OfflineOutboxStore.MAX_ITEMS_PER_ACCOUNT,
            OfflineOutboxStore.MAX_ITEMS_PER_ACCOUNT,
        )

    OfflineOutboxError.EMPTY_CONTENT ->
        ViewerResourceBridge.getStringByName(
            context,
            "offline_outbox_empty_content",
            "Nothing to queue.",
        )

    OfflineOutboxError.NOTECARD_TOO_LARGE ->
        ViewerResourceBridge.getStringByName(
            context,
            "offline_outbox_notecard_too_large",
            "Notecard exceeds the %1\$d-byte limit.",
            NotecardParser.MAX_NOTECARD_BODY_BYTES,
        )

    OfflineOutboxError.INVALID_TARGET,
    OfflineOutboxError.ITEM_NOT_FOUND,
    -> detail?.takeIf { it.isNotBlank() } ?: ViewerResourceBridge.getStringByName(
        context,
        "offline_outbox_empty_content",
        "Nothing to queue.",
    )
}

/** Id-derived test tag for a group row, or null for the nil UUID. */
fun groupIdTestTag(prefix: String, id: UUID): String? = if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) null else "${prefix}_$id"

/** Applies [groupIdTestTag] as a test tag, or no tag for a nil-UUID group. */
fun Modifier.testTagForGroupId(prefix: String, id: UUID): Modifier = groupIdTestTag(prefix, id)?.let { testTag(it) } ?: this
