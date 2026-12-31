package app.linkpoint.viewer.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Exposes a small set of Material Extended icons used by extracted feature modules that do not
 * directly depend on `material-icons-extended`.
 */
object ViewerExtendedIcons {
    val KeyboardDoubleArrowLeft: ImageVector
        get() = Icons.Filled.KeyboardDoubleArrowLeft
    val KeyboardDoubleArrowRight: ImageVector
        get() = Icons.Filled.KeyboardDoubleArrowRight
    val SwapHoriz: ImageVector
        get() = Icons.Filled.SwapHoriz
}
