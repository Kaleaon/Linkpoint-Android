package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import app.linkpoint.viewer.chat.MessageTranslationState

@Composable
internal fun NearbyChatOverlayStripForTest(
    toasts: List<NearbyChatToastItem>,
    translationStates: Map<Long, MessageTranslationState>,
    privacyShieldActive: Boolean,
    shape: Shape,
    onTapToast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NearbyChatOverlayStrip(
        toasts = toasts,
        translationStates = translationStates,
        privacyShieldActive = privacyShieldActive,
        shape = shape,
        onTapToast = onTapToast,
        modifier = modifier,
    )
}
