package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

@Composable
fun UiText.asString(): String = when (this) {
    is UiText.DynamicString -> value

    is UiText.StringResource -> if (args.isEmpty()) {
        stringResource(resId)
    } else {
        val resolved = args.map { arg -> if (arg is UiText) arg.asString() else arg }
        stringResource(resId, *resolved.toTypedArray())
    }

    is UiText.PluralResource -> if (args.isEmpty()) {
        pluralStringResource(resId, quantity)
    } else {
        val resolved = args.map { arg -> if (arg is UiText) arg.asString() else arg }
        pluralStringResource(resId, quantity, *resolved.toTypedArray())
    }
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
