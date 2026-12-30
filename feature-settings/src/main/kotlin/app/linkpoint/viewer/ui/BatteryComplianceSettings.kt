package app.linkpoint.viewer.ui

import android.app.Activity
import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import app.linkpoint.viewer.calendar.EventReminderScheduler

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
