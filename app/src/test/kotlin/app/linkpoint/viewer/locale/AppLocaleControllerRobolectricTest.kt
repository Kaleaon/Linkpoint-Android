package app.linkpoint.viewer.locale

import android.Manifest
import android.app.LocaleManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.AppViewerDataHostBridge
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ViewerDataHostBridge
import app.linkpoint.viewer.data.ViewerDataStringKey
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.mediaaudio.AppMediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.update.AndroidUpdateNotificationPoster
import app.linkpoint.viewer.update.ReleaseInfo
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.world.AppWorldHostBridge
import app.linkpoint.viewer.world.WorldHostBridge
import app.linkpoint.viewer.world.WorldStringKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class AppLocaleControllerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var prefs: Prefs
    private lateinit var localeManager: LocaleManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        prefs = Prefs(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            localeManager = app.getSystemService(LocaleManager::class.java)
        }
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
        UpdateNotifications.activeRelease = null
    }

    @After
    fun tearDown() {
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
        UpdateNotifications.activeRelease = null
    }

    @Test
    fun pureReconciliationCoversFirstRunMigrationAndPostMigrationAuthority() {
        val migrateStored = AppLocaleController.reconcileStartupTagInternal(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            alreadyMigrated = false,
            platformTag = "",
            storedTag = "ja-JP",
        )
        assertEquals("ja", migrateStored.effectiveTag)
        assertTrue(migrateStored.shouldWritePlatformLocale)
        assertTrue(migrateStored.markMigrated)

        val revertToSystemAfterMigration = AppLocaleController.reconcileStartupTagInternal(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            alreadyMigrated = true,
            platformTag = "",
            storedTag = "ja",
        )
        assertEquals("", revertToSystemAfterMigration.effectiveTag)
        assertFalse(revertToSystemAfterMigration.shouldWritePlatformLocale)
        assertFalse(revertToSystemAfterMigration.markMigrated)

        val platformOverridesStaleAfterMigration = AppLocaleController.reconcileStartupTagInternal(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            alreadyMigrated = true,
            platformTag = "fr-FR",
            storedTag = "ja",
        )
        assertEquals("fr", platformOverridesStaleAfterMigration.effectiveTag)
        assertFalse(platformOverridesStaleAfterMigration.shouldWritePlatformLocale)
    }

    @Test
    fun api33FirstRunMigratesStoredTagAndSetsSentinelThenPostMigrationEmptyClearsPrefs() {
        // Simulate first run on API 33+ with legacy stored tag and sentinel = false
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        prefs.appLocaleMigratedToPlatform = false
        prefs.appLanguageTag = "ja"

        val firstStartupTag = AppLocaleController.readInitialTag(app, prefs)
        assertEquals("ja", firstStartupTag)
        assertTrue(prefs.appLocaleMigratedToPlatform)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        assertEquals("ja", prefs.appLanguageTag)

        // Now user reverts to System default in Android OS App Languages (empty LocaleManager)
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        // Even if stale preference still says "ja", post-migration LocaleManager is authoritative
        prefs.appLanguageTag = "ja"

        val secondStartupTag = AppLocaleController.readInitialTag(app, prefs)
        assertEquals("", secondStartupTag)
        assertEquals("", prefs.appLanguageTag)
        assertTrue(
            "Empty LocaleManager after migration must not be overwritten with stale Prefs",
            localeManager.applicationLocales.isEmpty,
        )
    }

    @Test
    fun api33NonEmptyLocaleManagerOnStartupAndConfigChangedSyncsPrefsAndHost() {
        prefs.appLocaleMigratedToPlatform = true
        prefs.appLanguageTag = ""
        localeManager.applicationLocales = LocaleList.forLanguageTags("de")

        val startupTag = AppLocaleController.readInitialTag(app, prefs)
        assertEquals("de", startupTag)
        assertEquals("de", prefs.appLanguageTag)

        // Simulate user changing OS App Language to French while app is running
        localeManager.applicationLocales = LocaleList.forLanguageTags("fr")
        val frConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("fr"))
        }
        app.onConfigurationChanged(frConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertEquals("fr", prefs.appLanguageTag)
        assertEquals("fr", app.host.appLanguageTag.value)
    }

    @Test
    fun api33LanguageSwitchDefersRefreshUntilOnConfigurationChangedAndRefreshesWithNewLocale() {
        // Start in English
        localeManager.applicationLocales = LocaleList.forLanguageTags("en")
        val enConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("en"))
        }
        app.onConfigurationChanged(enConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        // Post an active update-ready notification in English before switching language
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val release = ReleaseInfo(
            tag = "v2.0.0.400",
            name = "Linkpoint 2.0.0.400",
            run = 400,
            apk = null,
        )
        AndroidUpdateNotificationPoster(app).postReadyToInstall(release)

        val observedRefreshLocales = mutableListOf<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            observedRefreshLocales += ctx.resources.configuration.locales.toLanguageTags()
        }

        // Switch from English to Japanese: config will change, so refresh must be deferred
        app.host.setAppLanguage("ja")
        assertEquals("ja", app.host.appLanguageTag.value)
        assertEquals("ja", prefs.appLanguageTag)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        assertTrue(
            "Refresh must be deferred on API 33+ until onConfigurationChanged delivers the new locale",
            observedRefreshLocales.isEmpty(),
        )

        // Now Android delivers onConfigurationChanged with the new Japanese locale
        val jaConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("ja"))
        }
        app.onConfigurationChanged(jaConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertEquals(1, observedRefreshLocales.size)
        assertTrue(
            "Expected refresh context to carry Japanese locale, got ${observedRefreshLocales.single()}",
            observedRefreshLocales.single().startsWith("ja"),
        )

        // Verify notification channels were re-registered with Japanese strings rather than English
        val nm = app.getSystemService(NotificationManager::class.java)
        val jaContext = app.createConfigurationContext(jaConfig)
        val serviceChannel = nm.getNotificationChannel("connection")
        assertNotNull(serviceChannel)
        val expectedJaChannelName = jaContext.getString(R.string.service_channel)
        assertEquals(expectedJaChannelName, serviceChannel.name.toString())

        val expectedUpdatesChannelId = UpdateNotifications.channelId(prefs.appUpdatesChannelRevision)
        val updatesChannel = nm.getNotificationChannel(expectedUpdatesChannelId)
        assertNotNull(updatesChannel)
        assertEquals(
            jaContext.getString(R.string.notif_channel_app_updates_name),
            updatesChannel.name.toString(),
        )
        assertEquals(
            jaContext.getString(R.string.notif_channel_app_updates_desc),
            updatesChannel.description,
        )

        // Verify active ReadyToInstall notification was re-posted in Japanese with FLAG_ONLY_ALERT_ONCE
        val refreshedUpdateNotification = shadowOf(nm).getNotification(UpdateNotifications.NOTIFICATION_ID)
        assertNotNull(refreshedUpdateNotification)
        assertEquals(expectedUpdatesChannelId, refreshedUpdateNotification.channelId)
        assertEquals(
            jaContext.getString(R.string.shell_update_ready_title),
            refreshedUpdateNotification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            jaContext.getString(R.string.shell_update_notification_body, release.tag),
            refreshedUpdateNotification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        assertTrue(
            "Expected refreshed update notification to set FLAG_ONLY_ALERT_ONCE",
            (refreshedUpdateNotification.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0,
        )
    }

    @Test
    fun updateNotificationRefreshSkipsDismissedNotificationAndClearsTrackedRelease() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val release = ReleaseInfo(
            tag = "v2.0.0.401",
            name = "Linkpoint 2.0.0.401",
            run = 401,
            apk = null,
        )
        AndroidUpdateNotificationPoster(app).postReadyToInstall(release)
        assertEquals(release, UpdateNotifications.activeRelease)

        // Simulate user dismissing the notification from the shade
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancel(UpdateNotifications.NOTIFICATION_ID)

        val jaConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("ja"))
        }
        val jaContext = app.createConfigurationContext(jaConfig)
        UpdateNotifications.refreshActiveNotification(jaContext)

        assertNull(
            "Dismissed update notification must not be re-posted on locale refresh",
            shadowOf(nm).getNotification(UpdateNotifications.NOTIFICATION_ID),
        )
        assertNull(
            "Tracked activeRelease should be cleared once notification is dismissed",
            UpdateNotifications.activeRelease,
        )
    }

    @Test
    fun api33LanguageSwitchWithoutConfigChangeRefreshesImmediatelyWithTargetLocaleContext() {
        // Start with English configuration
        val enConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("en"))
        }
        app.onConfigurationChanged(enConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        val observedRefreshLocales = mutableListOf<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            observedRefreshLocales += ctx.resources.configuration.locales.toLanguageTags()
        }

        // Switching to "en" when config is already "en" won't fire onConfigurationChanged
        app.host.setAppLanguage("en")
        assertEquals(1, observedRefreshLocales.size)
        assertTrue(observedRefreshLocales.single().startsWith("en"))
    }

    @Test
    fun settingsImportResetAndRollbackUpdateHostLocaleManagerAndRefreshSurfaces() {
        val observedRefreshes = mutableListOf<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            observedRefreshes += ctx.resources.configuration.locales.toLanguageTags()
        }

        // Start in English
        localeManager.applicationLocales = LocaleList.forLanguageTags("en")
        val enConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("en"))
        }
        app.onConfigurationChanged(enConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }
        observedRefreshes.clear()

        // 1. Import backup containing Japanese language
        val backupJson = """
            {
              "schemaVersion": 1,
              "exportedAtUtc": "2026-12-14T00:00:00Z",
              "appVersion": "2.5.0",
              "categories": {
                "appearance_ui": {
                  "app_language_tag": { "type": "string", "value": "ja" }
                }
              }
            }
        """.trimIndent()
        val parsed = SettingsBackupCodec.decode(backupJson) as SettingsBackupParseResult.Success
        val importResult = app.host.importSettingsBackup(parsed.document, setOf(SettingsCategory.APPEARANCE_UI))

        assertEquals("ja", app.host.appLanguageTag.value)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        val jaConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("ja"))
        }
        app.onConfigurationChanged(jaConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }
        assertEquals(1, observedRefreshes.size)
        assertTrue(observedRefreshes.last().startsWith("ja"))

        // 2. Reset Appearance category -> reverts to System default ("")
        val resetRollback = app.host.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertEquals("", app.host.appLanguageTag.value)
        assertTrue(localeManager.applicationLocales.isEmpty)
        app.onConfigurationChanged(enConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }
        assertTrue(observedRefreshes.size >= 2)

        // 3. Undo reset -> restores Japanese ("ja")
        app.host.restoreSettingsRollback(resetRollback)
        assertEquals("ja", app.host.appLanguageTag.value)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        app.onConfigurationChanged(jaConfig)
        kotlinx.coroutines.runBlocking { app.awaitPendingLocaleRefreshForTesting() }
        assertTrue(observedRefreshes.size >= 3)
        assertTrue(observedRefreshes.last().startsWith("ja"))

        // 4. Undo import -> reverts to prior state ("en")
        app.host.restoreSettingsRollback(importResult.rollbackSnapshot)
        assertEquals("en", app.host.appLanguageTag.value)
        assertEquals("en", localeManager.applicationLocales.toLanguageTags())
    }

    @Test
    fun localizedContextProviderSetAppLocaleWritesCanonicalKeyAndSyncsHost() {
        val sp = app.getSharedPreferences("linkpoint", Context.MODE_PRIVATE)
        sp.edit().putString(Prefs.KEY_APP_LOCALE_TAGS, "de").commit()

        LocalizedContextProvider.setAppLocale(app, "es-MX")

        assertEquals("es", prefs.appLanguageTag)
        assertEquals("es", app.host.appLanguageTag.value)
        assertFalse(
            "Legacy app_locale_tags key must not be retained after write",
            sp.contains(Prefs.KEY_APP_LOCALE_TAGS),
        )
    }

    @Test
    fun localizedContextWrappingProducesTargetLocaleAndActivitiesUseUnifiedController() {
        val wrapped = AppLocaleController.createLocalizedContext(app, "fr")
        assertEquals("fr", wrapped.resources.configuration.locales[0].language)

        // Verify MainActivity (FragmentActivity) and BubbleChatActivity (ComponentActivity) both launch cleanly
        // and route attachBaseContext through AppLocaleController.wrapContext.
        val mainController = Robolectric.buildActivity(MainActivity::class.java).create()
        assertNotNull(mainController.get())

        val bubbleController = Robolectric.buildActivity(BubbleChatActivity::class.java).create()
        assertNotNull(bubbleController.get())

        val candidates = listOf(
            java.io.File("src/main/kotlin/app/linkpoint/viewer/BubbleChatActivity.kt"),
            java.io.File("app/src/main/kotlin/app/linkpoint/viewer/BubbleChatActivity.kt"),
        )
        val bubbleSrc = candidates.first { it.isFile }.readText()
        assertTrue(bubbleSrc.contains("class BubbleChatActivity : ComponentActivity()"))
        assertTrue(bubbleSrc.contains("override fun attachBaseContext"))
        assertTrue(bubbleSrc.contains("AppLocaleController.wrapContext"))
    }

    @Test
    fun resolveEffectiveLocalePrefersPerAppLanguageAndFallsBackToSystemLocale() {
        val systemFr = java.util.Locale.forLanguageTag("fr-FR")
        assertEquals(
            "es",
            AppLocaleController.resolveEffectiveLocaleInternal(
                activeTag = "es-MX",
                resolveSystemLocale = { systemFr },
            ).language,
        )
        assertEquals(
            systemFr,
            AppLocaleController.resolveEffectiveLocaleInternal(
                activeTag = "",
                resolveSystemLocale = { systemFr },
            ),
        )

        localeManager.applicationLocales = LocaleList.forLanguageTags("es")
        assertEquals("es", AppLocaleController.resolveEffectiveLanguageTag(app))
        assertEquals("es", AppLocaleController.resolveEffectiveLocale(app).language)

        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        assertEquals(
            AppLocaleController.resolveSystemLocale(app).toLanguageTag(),
            AppLocaleController.resolveEffectiveLanguageTag(app),
        )
    }

    @Test
    fun localizedContextProviderWrapsViewerHostAndWearStringsOnApi31() {
        prefs.appLanguageTag = "ja"
        AppLocaleController.sdkIntOverrideForTest = Build.VERSION_CODES.S
        try {
            val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
            val wrapped = LocalizedContextProvider.wrap(app)
            assertEquals("ja", wrapped.resources.configuration.locales[0].language)

            val keysToVerify = listOf(
                ViewerHostStringKey.FRIEND_PRESENCE_ONLINE to R.string.friend_presence_online,
                ViewerHostStringKey.FRIEND_PRESENCE_OFFLINE to R.string.friend_presence_offline,
                ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT to UiComponentsR.string.notif_fallback_resident,
                ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE to FeatureSocialR.string.notif_fallback_conference,
                ViewerHostStringKey.NOTIF_FALLBACK_GROUP to FeatureSocialR.string.notif_fallback_group,
                ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE to FeatureInventoryR.string.world_rlva_inventory_locked_message,
                ViewerHostStringKey.CORE_NOTICE_RLVA_SHARE_RESTRICTED to FeatureInventoryR.string.core_notice_rlva_share_restricted,
                ViewerHostStringKey.UNPACK_FALLBACK_ITEM to R.string.unpack_fallback_item,
                ViewerHostStringKey.UNPACK_FALLBACK_OBJECT to R.string.unpack_fallback_object,
                ViewerHostStringKey.NOTECARD_ASSET_TYPE_ITEM to R.string.notecard_asset_type_item,
                ViewerHostStringKey.SHELL_WEAR_SNAPSHOT_VIEWPORT_INACTIVE to R.string.shell_wear_snapshot_viewport_inactive,
                ViewerHostStringKey.SHELL_WEAR_SNAPSHOT_SAVE_FAILED to R.string.shell_wear_snapshot_save_failed,
                ViewerHostStringKey.APP_FUNCTIONS_ERROR_EXTERNAL_ROUTINE_TIMEOUT to R.string.app_functions_error_external_routine_timeout,
                ViewerHostStringKey.APP_FUNCTIONS_ERROR_EXTERNAL_ROUTINE_UNEXPECTED to R.string.app_functions_error_external_routine_unexpected,
            )
            for ((key, resId) in keysToVerify) {
                val expectedJa = jaContext.getString(resId)
                val enDefault = app.getString(resId)
                assertFalse("Expected Japanese translation to differ from English for $key", expectedJa == enDefault)
                assertEquals(
                    "Expected wrapped context to resolve Japanese for $key on API 31",
                    expectedJa,
                    ViewerHostBridge.getString(wrapped, key),
                )
            }

            assertEquals(
                jaContext.resources.getQuantityString(R.plurals.offline_outbox_sync_notice_succeeded, 2, 2),
                wrapped.resources.getQuantityString(
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_SUCCEEDED),
                    2,
                    2,
                ),
            )
        } finally {
            AppLocaleController.sdkIntOverrideForTest = null
            prefs.appLanguageTag = ""
        }
    }

    @Test
    fun hostBridgesWrapUnwrappedApplicationContextAcrossApi29To32AndAreIdempotent() {
        AppWorldHostBridge.installIfNeeded()
        AppViewerDataHostBridge.installIfNeeded()
        AppMediaAudioHostBridge.install()

        prefs.appLanguageTag = "ja"
        try {
            val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
            for (sdkInt in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2) {
                AppLocaleController.sdkIntOverrideForTest = sdkInt

                val wrappedOnce = LocalizedContextProvider.wrap(app)
                val wrappedTwice = LocalizedContextProvider.wrap(wrappedOnce)
                assertSame("Expected double wrap to be idempotent on API $sdkInt", wrappedOnce, wrappedTwice)

                // MediaAudioHostBridge: getString + getQuantityString with unwrapped Application context
                val mediaAudioKeys = listOf(
                    MediaAudioStringKey.MEDIA_DEFAULT_TITLE to R.string.media_default_title,
                    MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING to R.string.world_sound_stream_resolving,
                    MediaAudioStringKey.WORLD_SOUND_STREAM_UNSUPPORTED_URL to R.string.world_sound_stream_unsupported_url,
                    MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_NON_PUBLIC to R.string.world_sound_stream_blocked_non_public,
                    MediaAudioStringKey.WORLD_SOUND_STREAM_BLOCKED_POLICY to R.string.world_sound_stream_blocked_policy,
                    MediaAudioStringKey.WORLD_SOUND_STREAM_NO_PLAYABLE_URL to R.string.world_sound_stream_no_playable_url,
                )
                for ((key, resId) in mediaAudioKeys) {
                    val expectedJa = jaContext.getString(resId)
                    assertFalse("Expected Japanese translation to differ from English for $key", expectedJa == app.getString(resId))
                    assertEquals(
                        "Expected MediaAudioHostBridge.getString to wrap on API $sdkInt for $key",
                        expectedJa,
                        MediaAudioHostBridge.getString(app, key),
                    )
                }
                assertEquals(
                    "Expected MediaAudioHostBridge.getString with args to wrap on API $sdkInt",
                    jaContext.getString(R.string.world_sound_media_filter_blocked_status, "radio.example.com"),
                    MediaAudioHostBridge.getString(app, MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS, "radio.example.com"),
                )
                assertEquals(
                    "Expected MediaAudioHostBridge.getQuantityString to wrap on API $sdkInt",
                    jaContext.resources.getQuantityString(R.plurals.auto_media_commute_briefing_ready, 2, 2),
                    MediaAudioHostBridge.getQuantityString(app, MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY, 2, 2),
                )

                // WorldHostBridge: all video recorder error paths with unwrapped Application context
                val worldVideoNoArgKeys = listOf(
                    WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_DRAIN_FAILED to R.string.world_video_error_encoder_drain_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED to R.string.world_video_error_encoder_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_INIT_FAILED to R.string.world_video_error_encoder_init_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_WORKER_UNAVAILABLE to R.string.world_video_error_encoder_worker_unavailable,
                    WorldStringKey.WORLD_VIDEO_ERROR_FINALIZE_FAILED to R.string.world_video_error_finalize_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_ENCODER_INIT_FAILED to R.string.world_video_error_replay_encoder_init_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_SAVE_WORKER_UNAVAILABLE to R.string.world_video_error_replay_save_worker_unavailable,
                    WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED to R.string.world_video_error_save_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED_MOVIES to R.string.world_video_error_save_failed_movies,
                    WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED to R.string.world_video_error_save_replay_failed,
                    WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED_MOVIES to R.string.world_video_error_save_replay_failed_movies,
                )
                for ((key, resId) in worldVideoNoArgKeys) {
                    val expectedJa = jaContext.getString(resId)
                    assertFalse("Expected Japanese translation to differ from English for $key", expectedJa == app.getString(resId))
                    assertEquals(
                        "Expected WorldHostBridge.getString to wrap on API $sdkInt for $key",
                        expectedJa,
                        WorldHostBridge.getString(app, key),
                    )
                }
                assertEquals(
                    jaContext.getString(R.string.world_video_error_storage_record, 128L),
                    WorldHostBridge.getString(app, WorldStringKey.WORLD_VIDEO_ERROR_STORAGE_RECORD, 128L),
                )
                assertEquals(
                    jaContext.getString(R.string.world_video_error_storage_save_replay, 64L),
                    WorldHostBridge.getString(app, WorldStringKey.WORLD_VIDEO_ERROR_STORAGE_SAVE_REPLAY, 64L),
                )

                // ViewerDataHostBridge: all SAF storage error paths with unwrapped Application context
                val safErrorKeys = listOf(
                    ViewerDataStringKey.PICKER_FILE_ERROR_COULD_NOT_BE_READ to R.string.picker_file_error_could_not_be_read,
                    ViewerDataStringKey.PICKER_FILE_ERROR_INVALID_URI to R.string.picker_file_error_invalid_uri,
                    ViewerDataStringKey.PICKER_FILE_ERROR_NOT_FOUND_OFFLINE to R.string.picker_file_error_not_found_offline,
                    ViewerDataStringKey.PICKER_FILE_ERROR_PERMISSION_DENIED to R.string.picker_file_error_permission_denied,
                    ViewerDataStringKey.PICKER_FILE_ERROR_READ_FAILED to R.string.picker_file_error_read_failed,
                    ViewerDataStringKey.PICKER_FILE_ERROR_UNABLE_TO_OPEN to R.string.picker_file_error_unable_to_open,
                    ViewerDataStringKey.SHELL_SAF_OPEN_DESTINATION_FAILED to R.string.shell_saf_open_destination_failed,
                )
                for ((key, resId) in safErrorKeys) {
                    val expectedJa = jaContext.getString(resId)
                    assertFalse("Expected Japanese translation to differ from English for $key", expectedJa == app.getString(resId))
                    assertEquals(
                        "Expected ViewerDataHostBridge.getString to wrap on API $sdkInt for $key",
                        expectedJa,
                        ViewerDataHostBridge.getString(app, key),
                    )
                }
            }
        } finally {
            AppLocaleController.sdkIntOverrideForTest = null
            prefs.appLanguageTag = ""
        }
    }
}
