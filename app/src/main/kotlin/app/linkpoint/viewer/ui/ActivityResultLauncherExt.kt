package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import androidx.activity.result.ActivityResultLauncher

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
