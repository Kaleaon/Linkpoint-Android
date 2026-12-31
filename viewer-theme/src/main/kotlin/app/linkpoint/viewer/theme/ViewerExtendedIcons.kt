package app.linkpoint.viewer.theme

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.theme.icons.filled.KeyboardDoubleArrowLeft
import app.linkpoint.viewer.theme.icons.filled.KeyboardDoubleArrowRight
import app.linkpoint.viewer.theme.icons.filled.SwapHoriz

/**
 * Exposes a small set of vendored Material Extended icons used by feature modules and `:app`
 * without depending on `material-icons-extended`.
 */
object ViewerExtendedIcons {
    val KeyboardDoubleArrowLeft: ImageVector
        get() = Icons.Filled.KeyboardDoubleArrowLeft
    val KeyboardDoubleArrowRight: ImageVector
        get() = Icons.Filled.KeyboardDoubleArrowRight
    val SwapHoriz: ImageVector
        get() = Icons.Filled.SwapHoriz
}
