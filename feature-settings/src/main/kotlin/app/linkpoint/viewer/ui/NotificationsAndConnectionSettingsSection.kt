package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.themedEnabledState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import app.linkpoint.viewer.ui.components.viewerStringResource

const val SETTINGS_KEYWORD_ALERTS_PANEL_KEY = "settings_keyword_alerts_panel"
const val SETTINGS_NOTIFICATIONS_PANEL_KEY = "settings_notifications_panel"
const val SETTINGS_CONNECTION_PANEL_KEY = "settings_connection_panel"

@Composable
fun resolveKeywordAlertStyle(
    style: KeywordHighlightStyle,
    baseSurface: Color = MaterialTheme.colorScheme.surfaceContainer,
): ResolvedKeywordAlertStyle {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    return remember(style, cs, lp, baseSurface, highContrast) {
        KeywordAlertStyleResolver.resolve(
            style = style,
            colorScheme = cs,
            linkpointColors = lp,
            baseSurface = baseSurface,
            highContrast = highContrast,
        )
    }
}

@Composable
fun resolveKeywordHighlightColor(style: KeywordHighlightStyle): Color = resolveKeywordAlertStyle(style).chipAccent

@Composable
fun FriendPresenceAlertsSubsection(
    toastEnabled: Boolean,
    localChatEnabled: Boolean,
    soundEnabled: Boolean,
    onToastChange: (Boolean) -> Unit,
    onLocalChatChange: (Boolean) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = viewerStringResource("friend_presence_alerts_title", "Friend Presence Alerts"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
            modifier = Modifier.testTag("${testTagPrefix}_heading"),
        )
        Text(
            text = viewerStringResource("friend_presence_alerts_desc", "Control how friend login and logout alerts appear. Contact Set rules still override muted or highlighted friends."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_toast_title", "Floating toasts"),
            summary = viewerStringResource("friend_presence_toast_desc", "Show pop-up alerts when friends log in or out"),
            checked = toastEnabled,
            onCheckedChange = onToastChange,
            modifier = Modifier.testTag("${testTagPrefix}_toast_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_local_chat_title", "Local chat notices"),
            summary = viewerStringResource("friend_presence_local_chat_desc", "Post friend online and offline notices to Local Chat"),
            checked = localChatEnabled,
            onCheckedChange = onLocalChatChange,
            modifier = Modifier.testTag("${testTagPrefix}_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_sound_title", "Foreground chime"),
            summary = viewerStringResource("friend_presence_sound_desc", "Play a chime when a friend comes online"),
            checked = soundEnabled,
            onCheckedChange = onSoundChange,
            modifier = Modifier.testTag("${testTagPrefix}_sound_toggle"),
        )
        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            contentColor = cs.onSurfaceVariant,
            shape = MaterialTheme.shapes.medium,
            useDefaultBorder = false,
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(localChatEnabled)
                .testTag("${testTagPrefix}_local_chat_preview"),
        ) {
            Text(
                text = viewerStringResource("friend_presence_local_chat_preview", "System: Aria Linden is now online"),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            )
        }
    }
}

internal val CONNECTION_CACHE_QUICK_PRESETS_MB = listOf(256, 512, 1024, 2048)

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

enum class BatteryComplianceState {
    UNRESTRICTED,
    OPTIMIZED,
    RESTRICTED,
}

enum class BatterySettingsLaunchOutcome {
    OPENED_BATTERY_OPTIMIZATION_LIST,
    OPENED_APP_DETAILS_FALLBACK,
    UNAVAILABLE,
}

enum class ExactAlarmSettingsLaunchOutcome {
    OPENED_EXACT_ALARM_SETTINGS,
    OPENED_APP_DETAILS_FALLBACK,
    UNAVAILABLE,
}

fun isExactAlarmSettingApplicable(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

fun readExactAlarmAllowed(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = EventReminderScheduler.canScheduleExactAlarms(context, sdkInt)

/**
 * Opens package-scoped Android Alarms & reminders settings on API 31+, falling back to
 * Linkpoint's App Info screen ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) when an OEM
 * omits or fails to resolve [Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM].
 */
fun openExactAlarmPermissionSettings(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): ExactAlarmSettingsLaunchOutcome {
    val primary = EventReminderScheduler.buildExactAlarmSettingsIntent(context, sdkInt).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = buildAppDetailsSettingsIntent(context.packageName).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (primary.resolveActivity(context.packageManager) != null && runCatching { context.startActivity(primary) }.isSuccess) {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            primary.action == Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
        ) {
            ExactAlarmSettingsLaunchOutcome.OPENED_EXACT_ALARM_SETTINGS
        } else {
            ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
        }
    }
    if (primary.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
        fallback.resolveActivity(context.packageManager) != null &&
        runCatching { context.startActivity(fallback) }.isSuccess
    ) {
        return ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
    }
    return ExactAlarmSettingsLaunchOutcome.UNAVAILABLE
}

fun classifyBatteryComplianceState(
    isIgnoringBatteryOptimizations: Boolean,
    isBackgroundRestricted: Boolean,
    isStandbyBucketRestricted: Boolean = false,
): BatteryComplianceState = when {
    isIgnoringBatteryOptimizations -> BatteryComplianceState.UNRESTRICTED
    isBackgroundRestricted || isStandbyBucketRestricted -> BatteryComplianceState.RESTRICTED
    else -> BatteryComplianceState.OPTIMIZED
}

fun readBatteryComplianceState(context: Context): BatteryComplianceState {
    val powerManager = context.getSystemService(PowerManager::class.java)
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val usageStatsManager = context.getSystemService(UsageStatsManager::class.java)
    val ignoringBatteryOptimizations = runCatching {
        powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)
    val backgroundRestricted = runCatching {
        activityManager?.isBackgroundRestricted == true
    }.getOrDefault(false)
    val standbyBucketRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            val bucket = usageStatsManager?.appStandbyBucket
            bucket != null && bucket >= UsageStatsManager.STANDBY_BUCKET_RESTRICTED
        }.getOrDefault(false)
    } else {
        false
    }
    return classifyBatteryComplianceState(
        isIgnoringBatteryOptimizations = ignoringBatteryOptimizations,
        isBackgroundRestricted = backgroundRestricted,
        isStandbyBucketRestricted = standbyBucketRestricted,
    )
}

fun buildBatteryOptimizationSettingsIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

fun launchBatterySettingsWithFallback(
    resolvePrimary: () -> Boolean,
    startPrimary: () -> Unit,
    resolveFallback: () -> Boolean,
    startFallback: () -> Unit,
): BatterySettingsLaunchOutcome {
    if (resolvePrimary() && runCatching { startPrimary() }.isSuccess) {
        return BatterySettingsLaunchOutcome.OPENED_BATTERY_OPTIMIZATION_LIST
    }
    if (resolveFallback() && runCatching { startFallback() }.isSuccess) {
        return BatterySettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
    }
    return BatterySettingsLaunchOutcome.UNAVAILABLE
}

/**
 * Opens Android's battery optimization list, falling back to Linkpoint's package-scoped App Info
 * screen ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) when an OEM omits or fails to launch
 * [Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS].
 */
fun openBatteryOptimizationSettings(context: Context): BatterySettingsLaunchOutcome {
    val primary = buildBatteryOptimizationSettingsIntent().apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = buildAppDetailsSettingsIntent(context.packageName).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return launchBatterySettingsWithFallback(
        resolvePrimary = { primary.resolveActivity(context.packageManager) != null },
        startPrimary = { context.startActivity(primary) },
        resolveFallback = { fallback.resolveActivity(context.packageManager) != null },
        startFallback = { context.startActivity(fallback) },
    )
}
