package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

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
)

internal val LocalInventoryHostContext = staticCompositionLocalOf { InventoryHostContext() }
