package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Host-provided dual-pane and multi-window capabilities for [InventoryScreen].
 */
@Immutable
internal data class InventoryHostContext(
    val canToggleDualPane: Boolean = false,
    val isDualPaneActive: Boolean = false,
    val onToggleDualPane: (() -> Unit)? = null,
    val canOpenNewWindow: Boolean = false,
    val hasMultipleWindows: Boolean = false,
    val onOpenNewWindow: (() -> Unit)? = null,
    val onCloseAllWindows: (() -> Unit)? = null,
    val onCollapseSidePane: (() -> Unit)? = null,
    val collapseIcon: ImageVector? = null,
)

internal val LocalInventoryHostContext = staticCompositionLocalOf { InventoryHostContext() }
