package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import app.linkpoint.core.util.runCatchingCancellable

/**
 * Safely launches an external [Intent] via [Context.startActivity], returning [Result.failure]
 * when no matching handler exists or the launch fails while preserving coroutine cancellation.
 */
fun Context.launchExternalIntentSafely(intent: Intent): Result<Unit> = runCatchingCancellable {
    startActivity(intent)
}

/**
 * Safely invokes [ActivityResultLauncher.launch], returning [Result.failure] when no matching
 * activity can handle [input] or the launch fails while preserving coroutine cancellation.
 */
fun <I> ActivityResultLauncher<I>.launchSafely(input: I): Result<Unit> = runCatchingCancellable {
    launch(input)
}
