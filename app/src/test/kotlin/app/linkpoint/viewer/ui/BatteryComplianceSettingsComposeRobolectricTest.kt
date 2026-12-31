package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import app.linkpoint.feature.settings.R as SettingsR

@RunWith(RobolectricTestRunner::class)
class BatteryComplianceSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun openBatteryOptimizationSettingsFallsBackToPackageAppDetailsAndReportsUnavailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedUri = Uri.fromParts("package", app.packageName, null)

        // Neither intent resolves -> safe UNAVAILABLE outcome with no activity started.
        assertEquals(
            BatterySettingsLaunchOutcome.UNAVAILABLE,
            openBatteryOptimizationSettings(app),
        )
        assertNull(shadowOf(app).nextStartedActivity)

        // Register only package-scoped ACTION_APPLICATION_DETAILS_SETTINGS -> OEM fallback launches it.
        val shadowPm = shadowOf(app.packageManager)
        val appDetailsComponent = ComponentName("com.android.settings", "com.android.settings.AppDetails")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = appDetailsComponent.packageName
                name = appDetailsComponent.className
            },
        )
        shadowPm.addIntentFilterForActivity(
            appDetailsComponent,
            IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("package")
            },
        )

        assertEquals(
            BatterySettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK,
            openBatteryOptimizationSettings(app),
        )
        val fallbackLaunched = shadowOf(app).nextStartedActivity
        assertNotNull(fallbackLaunched)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, fallbackLaunched.action)
        assertEquals(expectedUri, fallbackLaunched.data)

        // Register primary ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS -> primary wins.
        val batteryListComponent = ComponentName("com.android.settings", "com.android.settings.BatteryOptList")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = batteryListComponent.packageName
                name = batteryListComponent.className
            },
        )
        shadowPm.addIntentFilterForActivity(
            batteryListComponent,
            IntentFilter(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )

        assertEquals(
            BatterySettingsLaunchOutcome.OPENED_BATTERY_OPTIMIZATION_LIST,
            openBatteryOptimizationSettings(app),
        )
        val primaryLaunched = shadowOf(app).nextStartedActivity
        assertNotNull(primaryLaunched)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, primaryLaunched.action)
    }

    @Test
    fun readBatteryComplianceStateReadsPowerManagerAndActivityManager() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val powerManager = app.getSystemService(PowerManager::class.java)
        val activityManager = app.getSystemService(ActivityManager::class.java)
        val usageStatsManager = app.getSystemService(UsageStatsManager::class.java)
        assertNotNull(powerManager)
        assertNotNull(activityManager)
        assertNotNull(usageStatsManager)

        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, false)
        shadowOf(activityManager).setBackgroundRestricted(false)
        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_ACTIVE)
        assertEquals(BatteryComplianceState.OPTIMIZED, readBatteryComplianceState(app))

        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_RARE)
        assertEquals(BatteryComplianceState.OPTIMIZED, readBatteryComplianceState(app))

        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_RESTRICTED)
        assertEquals(BatteryComplianceState.RESTRICTED, readBatteryComplianceState(app))

        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_RESTRICTED + 5)
        assertEquals(BatteryComplianceState.RESTRICTED, readBatteryComplianceState(app))

        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, true)
        assertEquals(BatteryComplianceState.UNRESTRICTED, readBatteryComplianceState(app))

        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, false)
        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_ACTIVE)
        shadowOf(activityManager).setBackgroundRestricted(true)
        assertEquals(BatteryComplianceState.RESTRICTED, readBatteryComplianceState(app))

        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, true)
        assertEquals(BatteryComplianceState.UNRESTRICTED, readBatteryComplianceState(app))
    }

    @Test
    fun connectionSettingsPanelReflectsRestrictedStandbyBucketAndRefreshesOnResume() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        val activityManager = app.getSystemService(ActivityManager::class.java)!!
        val usageStatsManager = app.getSystemService(UsageStatsManager::class.java)!!

        // Unexempted, not background-restricted, but in STANDBY_BUCKET_RESTRICTED -> Restricted UI.
        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, false)
        shadowOf(activityManager).setBackgroundRestricted(false)
        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_RESTRICTED)

        val testLifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
            override val lifecycle: Lifecycle get() = registry
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ConnectionSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.entries.first(),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_battery_optimization_row")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_battery_optimization_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextContains(app.getString(SettingsR.string.settings_background_battery_opt_badge_restricted))
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_background_battery_opt_restricted),
            substring = false,
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_connection_subtitle_battery_restricted),
            substring = true,
        ).assertExists()

        // Lift standby bucket restriction and refresh on ON_RESUME -> Optimized UI.
        shadowOf(usageStatsManager).setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_ACTIVE)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_battery_optimization_badge", useUnmergedTree = true)
            .onChild()
            .assertTextContains(app.getString(SettingsR.string.settings_background_battery_opt_badge_optimized))
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_background_battery_opt_optimized),
            substring = false,
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_connection_subtitle_battery_optimized),
            substring = true,
        ).assertExists()
    }

    @Test
    fun connectionSettingsPanelRendersThreeStatesRefreshesOnResumeAndShowsUnavailableNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        val activityManager = app.getSystemService(ActivityManager::class.java)!!

        // Start in Restricted state.
        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, false)
        shadowOf(activityManager).setBackgroundRestricted(true)

        val testLifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
            override val lifecycle: Lifecycle get() = registry
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ConnectionSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.entries.first(),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_battery_optimization_row")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_battery_optimization_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .onChild()
            .assertTextContains(app.getString(SettingsR.string.settings_background_battery_opt_badge_restricted))
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_background_battery_opt_restricted),
            substring = false,
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_connection_subtitle_battery_restricted),
            substring = true,
        ).assertExists()

        // Tap battery row when no settings intent resolves -> shows fallback unavailable notice.
        val _ = composeRule.onNodeWithTag("settings_battery_optimization_row")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_battery_optimization_unavailable_notice")
            .performScrollTo()
            .assertIsDisplayed()

        // Simulate user lifting restriction in OS settings and returning (ON_PAUSE -> ON_RESUME -> Optimized).
        shadowOf(activityManager).setBackgroundRestricted(false)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_battery_optimization_badge", useUnmergedTree = true)
            .onChild()
            .assertTextContains(app.getString(SettingsR.string.settings_background_battery_opt_badge_optimized))
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_background_battery_opt_optimized),
            substring = false,
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_connection_subtitle_battery_optimized),
            substring = true,
        ).assertExists()
        composeRule.onNodeWithTag("settings_battery_optimization_unavailable_notice").assertDoesNotExist()

        // Transition to Unrestricted and verify ON_RESUME refresh.
        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, true)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_battery_optimization_badge", useUnmergedTree = true)
            .onChild()
            .assertTextContains(app.getString(SettingsR.string.settings_background_battery_opt_badge_unrestricted))
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_background_battery_opt_unrestricted),
            substring = false,
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithText(
            app.getString(SettingsR.string.settings_connection_subtitle_battery_unrestricted),
            substring = true,
        ).assertExists()
    }

    @Test
    fun openExactAlarmPermissionSettingsLaunchesExactAlarmScreenWithAppDetailsFallbackAndUnavailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedUri = Uri.fromParts("package", app.packageName, null)

        // API < 31 does not show exact-alarm row and treats exact alarms as allowed.
        assertFalse(isExactAlarmSettingApplicable(Build.VERSION_CODES.R))
        assertTrue(readExactAlarmAllowed(app, Build.VERSION_CODES.R))
        assertTrue(isExactAlarmSettingApplicable(Build.VERSION_CODES.S))

        // Neither intent resolves -> safe UNAVAILABLE outcome with no activity started.
        assertEquals(
            ExactAlarmSettingsLaunchOutcome.UNAVAILABLE,
            openExactAlarmPermissionSettings(app, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
        assertNull(shadowOf(app).nextStartedActivity)

        // Register only package-scoped ACTION_APPLICATION_DETAILS_SETTINGS -> fallback wins.
        val shadowPm = shadowOf(app.packageManager)
        val appDetailsComponent = ComponentName("com.android.settings", "com.android.settings.AppDetails")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = appDetailsComponent.packageName
                name = appDetailsComponent.className
            },
        )
        shadowPm.addIntentFilterForActivity(
            appDetailsComponent,
            IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("package")
            },
        )

        assertEquals(
            ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK,
            openExactAlarmPermissionSettings(app, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
        val fallbackLaunched = shadowOf(app).nextStartedActivity
        assertNotNull(fallbackLaunched)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, fallbackLaunched.action)
        assertEquals(expectedUri, fallbackLaunched.data)

        // Register primary ACTION_REQUEST_SCHEDULE_EXACT_ALARM -> primary wins with package URI.
        val exactAlarmComponent = ComponentName("com.android.settings", "com.android.settings.AlarmsAndReminders")
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = exactAlarmComponent.packageName
                name = exactAlarmComponent.className
            },
        )
        shadowPm.addIntentFilterForActivity(
            exactAlarmComponent,
            IntentFilter(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("package")
            },
        )

        assertEquals(
            ExactAlarmSettingsLaunchOutcome.OPENED_EXACT_ALARM_SETTINGS,
            openExactAlarmPermissionSettings(app, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
        )
        val primaryLaunched = shadowOf(app).nextStartedActivity
        assertNotNull(primaryLaunched)
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, primaryLaunched.action)
        assertEquals(expectedUri, primaryLaunched.data)
    }

    @Test
    fun connectionSettingsPanelShowsExactAlarmStatusRefreshesAndSyncsOnResume() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        // Start with exact alarms denied.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        try {
            host.syncBackgroundKeepalive()
            assertFalse(host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms)

            val testLifecycleOwner = object : LifecycleOwner {
                val registry = LifecycleRegistry(this).apply {
                    currentState = Lifecycle.State.RESUMED
                }
                override val lifecycle: Lifecycle get() = registry
            }

            composeRule.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            ConnectionSettingsPanel(
                                host = host,
                                presetGroup = PaletteFamily.entries.first(),
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("settings_exact_alarm_row")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_exact_alarm_badge", useUnmergedTree = true)
                .assertIsDisplayed()
                .onChild()
                .assertTextContains(app.getString(SettingsR.string.settings_background_exact_alarm_badge_restricted))
            val _ = composeRule.onNodeWithText(
                app.getString(SettingsR.string.settings_background_exact_alarm_restricted),
                substring = false,
                useUnmergedTree = true,
            ).assertExists()
            val _ = composeRule.onNodeWithText(
                app.getString(SettingsR.string.settings_connection_subtitle_exact_alarm_restricted),
                substring = true,
            ).assertExists()

            // Tap Alarms & reminders row when no settings intent resolves -> shows unavailable notice.
            val _ = composeRule.onNodeWithTag("settings_exact_alarm_row")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_exact_alarm_unavailable_notice")
                .performScrollTo()
                .assertIsDisplayed()

            // Grant exact alarms in OS settings and return (ON_PAUSE -> ON_RESUME).
            // Badge & subtitle update to Allowed, notice clears, and host syncs BackgroundKeepaliveScheduler.
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            composeRule.runOnUiThread {
                testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            }
            composeRule.waitForIdle()

            assertTrue(
                "ON_RESUME in Connection settings must sync BackgroundKeepaliveScheduler",
                host.backgroundKeepaliveExactAlarmState.value.canScheduleExactAlarms,
            )
            val _ = composeRule.onNodeWithTag("settings_exact_alarm_badge", useUnmergedTree = true)
                .onChild()
                .assertTextContains(app.getString(SettingsR.string.settings_background_exact_alarm_badge_allowed))
            val _ = composeRule.onNodeWithText(
                app.getString(SettingsR.string.settings_background_exact_alarm_allowed),
                substring = false,
                useUnmergedTree = true,
            ).assertExists()
            val _ = composeRule.onNodeWithText(
                app.getString(SettingsR.string.settings_connection_subtitle_exact_alarm_allowed),
                substring = true,
            ).assertExists()
            composeRule.onNodeWithTag("settings_exact_alarm_unavailable_notice").assertDoesNotExist()
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @Test
    fun connectionSettingsPanelHidesExactAlarmRowBelowApi31() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ConnectionSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                        sdkInt = Build.VERSION_CODES.R,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_battery_optimization_row")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_exact_alarm_row").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_exact_alarm_badge").assertDoesNotExist()
    }

    @Test
    fun connectionSettingsPanelExposesBandwidthPresetsCacheQuickSelectAndCacheManagerShortcut() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        // Preserve custom cache budgets larger than 2,048 MB unless the user taps a quick preset.
        host.setCacheTotalLimitMb(10_240)
        host.setMaxBandwidthKbps(1_500)
        var cacheManagerOpened = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ConnectionSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                        onOpenCacheManager = { cacheManagerOpened = true },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(
            "Rendering ConnectionSettingsPanel must not clamp custom cache budgets > 2,048 MB",
            10_240,
            host.cacheTotalLimitMb.value,
        )

        val _ = composeRule.onNodeWithTag("settings_max_bandwidth_3000")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(3_000, host.maxBandwidthKbps.value)
        assertEquals(3_000, host.prefs.maxBandwidthKbps)
        assertEquals(3_000, host.session.maxBandwidthKbps.value)

        val _ = composeRule.onNodeWithTag("settings_max_bandwidth_500")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(500, host.maxBandwidthKbps.value)

        val _ = composeRule.onNodeWithTag("settings_connection_cache_preset_512")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(512, host.cacheTotalLimitMb.value)

        val _ = composeRule.onNodeWithTag("settings_connection_cache_preset_2048")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(2048, host.cacheTotalLimitMb.value)

        assertFalse(cacheManagerOpened)
        val _ = composeRule.onNodeWithTag("settings_open_cache_manager_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(cacheManagerOpened)
    }
}
