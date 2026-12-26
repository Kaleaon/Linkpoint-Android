package app.linkpoint.viewer.input

import android.view.KeyEvent

internal fun formatFunctionOrFallbackKeyCodeLabel(code: Int): String = when (code) {
    in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "F${code - KeyEvent.KEYCODE_F1 + 1}"

    else -> {
        val raw = runCatching { KeyEvent.keyCodeToString(code) }.getOrDefault("KEY_$code")
        raw.removePrefix("KEYCODE_").replace('_', ' ')
    }
}
