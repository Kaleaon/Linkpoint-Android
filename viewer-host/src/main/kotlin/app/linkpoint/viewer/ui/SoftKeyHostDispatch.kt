package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import android.webkit.WebView
import app.linkpoint.viewer.input.WorldInputController

/**
 * Activity-level soft-key dispatch helper invoked from `MainActivity`'s `Window.Callback`.
 */
fun dispatchSoftKeyIfEligible(
    event: KeyEvent,
    softKeyHost: SoftKeyHost,
    worldInput: WorldInputController,
    currentFocus: View?,
    isImeVisible: Boolean = false,
): Boolean {
    val isTextEditorFocused = currentFocus?.onCheckIsTextEditor() == true || currentFocus is WebView
    // Per-action allowDuringTextInput is enforced by softKeyHost.dispatchKeyEvent so opted-in
    // dismiss/cancel/back right-soft-key actions still dispatch when text input is focused.
    val eligible = shouldInterceptSoftKeyEvent(
        keyCode = event.keyCode,
        textInputFocused = worldInput.textInputFocused,
        rebindCaptureActive = worldInput.captureListener != null,
        isTextEditorFocused = isTextEditorFocused,
        isImeVisible = isImeVisible,
        allowDuringTextInput = true,
    )
    if (!eligible) return false
    return softKeyHost.dispatchKeyEvent(
        keyCode = event.keyCode,
        action = event.action,
        repeatCount = event.repeatCount,
        isTextEditorFocused = isTextEditorFocused,
        isImeVisible = isImeVisible,
    )
}
