package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

private const val MAX_UI_TEXT_SAVER_DEPTH = 16
private const val TAG_DYNAMIC = "D"
private const val TAG_STRING_RES = "S"
private const val TAG_PLURAL_RES = "P"
private const val ARG_UI_TEXT = "U"
private const val ARG_STRING = "str"
private const val ARG_INT = "int"
private const val ARG_LONG = "long"
private const val ARG_FLOAT = "float"
private const val ARG_DOUBLE = "double"
private const val ARG_BOOLEAN = "bool"
private const val ARG_BYTE = "byte"
private const val ARG_SHORT = "short"
private const val ARG_CHAR = "char"

/**
 * Resolves [this] [UiText] against [LocalContext.current] during composition, reading
 * [LocalConfiguration.current] so locale and configuration changes re-resolve automatically.
 */
@Composable
@ReadOnlyComposable
fun UiText.asString(): String {
    LocalConfiguration.current
    return asString(LocalContext.current)
}

/**
 * Bundle-safe Compose [Saver] for nullable [UiText] values stored in `rememberSaveable`.
 *
 * Encodes `null`, [UiText.DynamicString], [UiText.StringResource], [UiText.PluralResource], and
 * nested [UiText] format arguments using Bundle-safe primitives and [ArrayList]s. Unsupported
 * argument types fall back safely to [Any.toString], and malformed or incompatible restored
 * payloads return `null` cleanly instead of crashing.
 */
val NullableUiTextSaver: Saver<UiText?, Any> = Saver(
    save = { value ->
        if (value == null) {
            arrayListOf<Any>()
        } else {
            encodeUiTextForSaver(value, depth = 0)
        }
    },
    restore = { saved ->
        decodeUiTextFromSaver(saved, depth = 0)
    },
)

private fun encodeUiTextForSaver(
    value: UiText,
    depth: Int,
): ArrayList<Any> {
    if (depth >= MAX_UI_TEXT_SAVER_DEPTH) {
        return arrayListOf(TAG_DYNAMIC, "")
    }
    return when (value) {
        is UiText.DynamicString -> arrayListOf(TAG_DYNAMIC, value.value)

        is UiText.StringResource -> arrayListOf(
            TAG_STRING_RES,
            value.resId,
            encodeUiTextArgsForSaver(value.args, depth + 1),
        )

        is UiText.PluralResource -> arrayListOf(
            TAG_PLURAL_RES,
            value.resId,
            value.quantity,
            encodeUiTextArgsForSaver(value.args, depth + 1),
        )
    }
}

private fun encodeUiTextArgsForSaver(
    args: List<Any>,
    depth: Int,
): ArrayList<Any> {
    val encoded = ArrayList<Any>(args.size)
    for (arg in args) {
        val entry: ArrayList<Any> = when (arg) {
            is UiText -> arrayListOf(ARG_UI_TEXT, encodeUiTextForSaver(arg, depth))
            is String -> arrayListOf(ARG_STRING, arg)
            is Int -> arrayListOf(ARG_INT, arg)
            is Long -> arrayListOf(ARG_LONG, arg)
            is Float -> arrayListOf(ARG_FLOAT, arg)
            is Double -> arrayListOf(ARG_DOUBLE, arg)
            is Boolean -> arrayListOf(ARG_BOOLEAN, arg)
            is Byte -> arrayListOf(ARG_BYTE, arg)
            is Short -> arrayListOf(ARG_SHORT, arg)
            is Char -> arrayListOf(ARG_CHAR, arg)
            else -> arrayListOf(ARG_STRING, arg.toString())
        }
        val _ = encoded.add(entry)
    }
    return encoded
}

private fun decodeUiTextFromSaver(
    saved: Any?,
    depth: Int,
): UiText? {
    if (depth >= MAX_UI_TEXT_SAVER_DEPTH) return null
    val list = saved as? List<*> ?: return null
    if (list.isEmpty()) return null
    return when (list[0] as? String) {
        TAG_DYNAMIC -> {
            val text = list.getOrNull(1) as? String ?: return null
            UiText.DynamicString(text)
        }

        TAG_STRING_RES -> {
            val resId = list.getOrNull(1) as? Int ?: return null
            val args = decodeUiTextArgsFromSaver(list.getOrNull(2), depth + 1) ?: return null
            UiText.StringResource(resId = resId, args = args)
        }

        TAG_PLURAL_RES -> {
            val resId = list.getOrNull(1) as? Int ?: return null
            val quantity = list.getOrNull(2) as? Int ?: return null
            val args = decodeUiTextArgsFromSaver(list.getOrNull(3), depth + 1) ?: return null
            UiText.PluralResource(resId = resId, quantity = quantity, args = args)
        }

        else -> null
    }
}

private fun decodeUiTextArgsFromSaver(
    saved: Any?,
    depth: Int,
): List<Any>? {
    val rawArgs = saved as? List<*> ?: return null
    val decoded = ArrayList<Any>(rawArgs.size)
    for (item in rawArgs) {
        val entry = item as? List<*> ?: return null
        val typeTag = entry.getOrNull(0) as? String ?: return null
        val payload = entry.getOrNull(1)
        val arg: Any = when (typeTag) {
            ARG_UI_TEXT -> decodeUiTextFromSaver(payload, depth) ?: return null
            ARG_STRING -> payload as? String ?: return null
            ARG_INT -> payload as? Int ?: return null
            ARG_LONG -> payload as? Long ?: return null
            ARG_FLOAT -> payload as? Float ?: return null
            ARG_DOUBLE -> payload as? Double ?: return null
            ARG_BOOLEAN -> payload as? Boolean ?: return null
            ARG_BYTE -> payload as? Byte ?: return null
            ARG_SHORT -> payload as? Short ?: return null
            ARG_CHAR -> payload as? Char ?: return null
            else -> return null
        }
        val _ = decoded.add(arg)
    }
    return decoded
}

/**
 * Safely launches an [ActivityResultLauncher], catching [ActivityNotFoundException] when the
 * device has no system document picker, photo picker, or target activity installed (for example on
 * XR headsets, minimal AOSP builds, or restricted work profiles).
 *
 * Unrelated runtime exceptions (such as [IllegalStateException] from an uninitialized launcher)
 * are intentionally not caught so programming bugs remain visible.
 *
 * @param input The input passed to [ActivityResultLauncher.launch].
 * @param onUnavailable Optional callback invoked when [ActivityNotFoundException] is caught.
 * @return `true` if [ActivityResultLauncher.launch] succeeded without throwing, or `false` if
 * [ActivityNotFoundException] was caught.
 */
fun <I> ActivityResultLauncher<I>.safeLaunch(
    input: I,
    onUnavailable: (ActivityNotFoundException) -> Unit = {},
): Boolean = try {
    launch(input)
    true
} catch (e: ActivityNotFoundException) {
    onUnavailable(e)
    false
}
