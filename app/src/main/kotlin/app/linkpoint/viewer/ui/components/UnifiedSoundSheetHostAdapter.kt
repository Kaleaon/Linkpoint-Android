package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.VoiceControlsSheet

@Composable
fun UnifiedSoundSheetDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: UnifiedSoundSection = UnifiedSoundSection.MASTER,
) {
    UnifiedSoundSheetDialog(
        host = host,
        onDismiss = onDismiss,
        modifier = modifier,
        initialSection = initialSection,
        voiceContent = {
            VoiceControlsSheet(
                host = host,
                onClose = onDismiss,
                embeddedInSheet = true,
                includePanelChrome = false,
            )
        },
    )
}

@Composable
fun UnifiedSoundSheetContent(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: UnifiedSoundSection = UnifiedSoundSection.MASTER,
) {
    val scrollState = rememberScrollState()
    UnifiedSoundSheetContent(
        host = host,
        onClose = onClose,
        modifier = modifier.verticalScroll(scrollState),
        initialSection = initialSection,
        scrollState = scrollState,
        scrollable = false,
        voiceContent = {
            VoiceControlsSheet(
                host = host,
                onClose = onClose,
                embeddedInSheet = true,
                includePanelChrome = false,
            )
        },
    )
}
