package app.linkpoint.viewer.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

fun evaluateOsNotificationsEnabled(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
    areNotificationsEnabled: Boolean,
): Boolean = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
    postNotificationsGranted && areNotificationsEnabled
} else {
    areNotificationsEnabled
}

fun shouldRequestRuntimeNotificationPermission(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !postNotificationsGranted

fun shouldOpenNotificationSettingsAfterDenial(
    sdkInt: Int,
    granted: Boolean,
    shouldShowRationale: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !shouldShowRationale

fun buildAppNotificationSettingsIntent(packageName: String): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
}

fun isPostNotificationsPermissionGranted(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    context.checkSelfPermission(
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED

@Composable
fun rememberOsNotificationsEnabled(
    context: Context,
    lifecycle: Lifecycle,
    permissionVersions: StateFlow<Int>,
    initialEnabled: Boolean,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    checker: (Context) -> Boolean = ::isOsNotificationsEnabled,
): Boolean {
    val appContext = remember(context) { context.applicationContext ?: context }
    val currentChecker by rememberUpdatedState(checker)
    // Refresh events belong to one long-lived producer, not to recomposition keys.
    // The permission result already increments permissionVersions; its launcher
    // must not also schedule another query. The resume counter and the last
    // checked pair live outside the effect: an effect restart (for example on
    // pause) replays the current pair, and that replay must not schedule a
    // second OS check or reset the retained result to initialEnabled. Only a
    // future resume or a new permission version is a new pair.
    val resumes = remember(lifecycle) { MutableStateFlow(0L) }
    DisposableEffect(lifecycle) {
        val observer = lifecycle.observeFutureResumes { resumes.value += 1 }
        onDispose { lifecycle.removeObserver(observer) }
    }
    var enabled by remember(appContext, lifecycle, permissionVersions, ioDispatcher) {
        mutableStateOf(initialEnabled)
    }
    val lastChecked = remember(appContext, lifecycle, permissionVersions, ioDispatcher) {
        mutableStateOf<Pair<Int, Long>?>(null)
    }
    LaunchedEffect(appContext, lifecycle, permissionVersions, ioDispatcher) {
        combine(permissionVersions, resumes) { permission, resume -> permission to resume }
            .collectLatest { pair ->
                if (lastChecked.value == pair) return@collectLatest
                lastChecked.value = pair
                val check = currentChecker
                enabled = withContext(ioDispatcher) { check(appContext) }
            }
    }
    return enabled
}

/**
 * Ignore lifecycle catch-up (synchronous or deferred) while already resumed; require an
 * [Lifecycle.Event.ON_PAUSE] transition before firing on a subsequent [Lifecycle.Event.ON_RESUME].
 * The panel's initial check already covers the current permission/OS state.
 */
fun Lifecycle.observeFutureResumes(onResume: () -> Unit): LifecycleEventObserver {
    var readyForNextResume = !currentState.isAtLeast(Lifecycle.State.RESUMED)
    var observingLiveEvents = false
    val observer = LifecycleEventObserver { _, event ->
        if (!observingLiveEvents) return@LifecycleEventObserver
        when (event) {
            Lifecycle.Event.ON_PAUSE -> readyForNextResume = true

            Lifecycle.Event.ON_RESUME -> {
                if (readyForNextResume) {
                    readyForNextResume = false
                    onResume()
                }
            }

            else -> Unit
        }
    }
    addObserver(observer)
    observingLiveEvents = true
    return observer
}

fun isOsNotificationsEnabled(context: Context): Boolean {
    val postGranted = isPostNotificationsPermissionGranted(context)
    val nm = context.getSystemService(NotificationManager::class.java)
    val nmEnabled = runCatching { nm?.areNotificationsEnabled() ?: true }.getOrDefault(true)
    return evaluateOsNotificationsEnabled(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postGranted,
        areNotificationsEnabled = nmEnabled,
    )
}
