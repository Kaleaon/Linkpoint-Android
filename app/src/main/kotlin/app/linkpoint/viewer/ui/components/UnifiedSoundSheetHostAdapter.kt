package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.VoiceControlsSheet

@Composable
fun UnifiedSoundSheetDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    UnifiedSoundSheetDialog(
        host = host,
        onDismiss = onDismiss,
        modifier = modifier,
        voiceContent = {
            VoiceControlsSheet(
                host = host,
                onClose = onDismiss,
            )
        },
    )
}

@Composable
fun UnifiedSoundSheetContent(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    UnifiedSoundSheetContent(
        host = host,
        onClose = onClose,
        modifier = modifier,
        voiceContent = {
            VoiceControlsSheet(
                host = host,
                onClose = onClose,
            )
        },
    )
}
