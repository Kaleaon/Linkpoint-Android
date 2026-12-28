package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.toClipEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun copyPhotoMemorySlurl(
    slurl: String,
    clipLabel: String,
    copiedMessage: String,
    clipboard: Clipboard,
    scope: CoroutineScope,
    snack: SnackbarHostState,
) {
    scope.launch {
        clipboard.setClipEntry(
            ClipData.newPlainText(clipLabel, slurl).toClipEntry(),
        )
        snack.currentSnackbarData?.dismiss()
        snack.showSnackbar(copiedMessage)
    }
}
