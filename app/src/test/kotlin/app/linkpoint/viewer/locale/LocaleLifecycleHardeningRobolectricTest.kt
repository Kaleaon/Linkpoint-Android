package app.linkpoint.viewer.locale

import android.Manifest
import android.app.LocaleManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.LauncherShortcutActions
import app.linkpoint.viewer.LauncherShortcutPlanner
import app.linkpoint.viewer.LauncherShortcutPublisher
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.NotificationIdAllocator
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.chatTranslationTargetLanguage
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.voice.AndroidPipeVoiceCaptionRecognizer
import app.linkpoint.viewer.voice.VoiceCaptionPcmRingBuffer
import app.linkpoint.viewer.voice.VoiceCaptionRecognizerCallback
import app.linkpoint.viewer.voice.VoiceCaptionRecognizerClient
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class LocaleLifecycleHardeningRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var prefs: Prefs
    private lateinit var previousDefaultLocale: Locale

    private class FakeMcpBridge : McpSessionBridge {
        override suspend fun executeTool(
            toolName: String,
            arguments: JsonObject,
        ): McpExecutionResult = McpExecutionResult(text = "{\"ok\":true}")

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{\"uri\":\"$uri\"}")

        override fun onKillSwitchTriggered() = Unit
    }

    @Before
    fun setUp() {
        previousDefaultLocale = Locale.getDefault()
        app = ApplicationProvider.getApplicationContext()
        prefs = Prefs(app)
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
    }

    @After
    fun tearDown() {
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
        Locale.setDefault(previousDefaultLocale)
    }

    private fun withSdkInt(
        sdkInt: Int,
        block: () -> Unit,
    ) {
        val original = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdkInt)
        try {
            block()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", original)
        }
    }

    @Test
    fun api33OnCreateMigratesStoredTagBeforeViewerHostInitAndHostRemainsIdempotent() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        prefs.appLocaleMigratedToPlatform = false
        prefs.appLanguageTag = "ja"

        assertNull("ViewerHost must start uninitialized", app.hostOrNull)

        app.onCreate()

        assertNull(
            "LinkpointApp.onCreate() must reconcile locale without initializing ViewerHost",
            app.hostOrNull,
        )
        assertTrue(
            "LinkpointApp.onCreate() must set appLocaleMigratedToPlatform sentinel on API 33+",
            prefs.appLocaleMigratedToPlatform,
        )
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        assertEquals("ja", app.lastObservedLocaleTag)

        // Lazy ViewerHost initialization reads the already reconciled tag idempotently.
        val host = app.host
        assertEquals("ja", host.appLanguageTag.value)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        assertTrue(prefs.appLocaleMigratedToPlatform)
    }

    @Test
    fun api33StartupMigrationDefersRefreshUntilOnConfigurationChangedWithoutInitializingHost() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        prefs.appLocaleMigratedToPlatform = false
        prefs.appLanguageTag = "ja"

        val observedRefreshLocales = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedRefreshLocales.add(ctx.resources.configuration.locales.toLanguageTags())
        }

        assertNull("ViewerHost must start uninitialized", app.hostOrNull)

        app.onCreate()
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Startup migration must not initialize ViewerHost", app.hostOrNull)
        assertTrue(prefs.appLocaleMigratedToPlatform)
        assertEquals("ja", localeManager.applicationLocales.toLanguageTags())
        assertEquals("ja", app.lastObservedLocaleTag)
        assertTrue(
            "Startup migration changing config locale must defer refresh until onConfigurationChanged",
            observedRefreshLocales.isEmpty(),
        )

        val jaConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("ja"))
        }
        app.onConfigurationChanged(jaConfig)
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Deferred startup migration refresh must not initialize ViewerHost", app.hostOrNull)
        assertEquals(1, observedRefreshLocales.size)
        assertTrue(
            "Expected deferred startup refresh context to carry Japanese locale, got ${observedRefreshLocales.single()}",
            observedRefreshLocales.single().startsWith("ja"),
        )

        // A redundant onConfigurationChanged with the same locale must not trigger a duplicate refresh.
        app.onConfigurationChanged(jaConfig)
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }
        assertEquals(1, observedRefreshLocales.size)
    }

    @Test
    fun api33StartupMigrationWithMatchingConfigLocaleEnqueuesImmediateTargetContextRefresh() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()
        prefs.appLocaleMigratedToPlatform = false
        prefs.appLanguageTag = "en"

        val observedRefreshLocales = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedRefreshLocales.add(ctx.resources.configuration.locales.toLanguageTags())
        }

        assertNull("ViewerHost must start uninitialized", app.hostOrNull)

        app.onCreate()
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Immediate startup migration refresh must not initialize ViewerHost", app.hostOrNull)
        assertTrue(prefs.appLocaleMigratedToPlatform)
        assertEquals("en", localeManager.applicationLocales.toLanguageTags())
        assertEquals("en", app.lastObservedLocaleTag)
        assertEquals(1, observedRefreshLocales.size)
        assertTrue(
            "Expected immediate target-context refresh to carry English locale, got ${observedRefreshLocales.single()}",
            observedRefreshLocales.single().startsWith("en"),
        )
        assertFalse(
            "Immediate startup migration refresh must not leave pendingConfigRefresh set",
            AppLocaleController.consumePendingConfigRefresh(),
        )
    }

    @Test
    fun api33AlreadyMigratedColdStartDoesNotTriggerMigrationRefresh() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.forLanguageTags("ja")
        prefs.appLocaleMigratedToPlatform = true
        prefs.appLanguageTag = "ja"

        val observedRefreshLocales = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedRefreshLocales.add(ctx.resources.configuration.locales.toLanguageTags())
        }

        app.onCreate()
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Normal cold start must not initialize ViewerHost", app.hostOrNull)
        assertTrue(
            "Already-migrated cold start must not enqueue a startup migration refresh",
            observedRefreshLocales.isEmpty(),
        )
        assertFalse(
            "Already-migrated cold start must not set pendingConfigRefresh",
            AppLocaleController.consumePendingConfigRefresh(),
        )

        val jaConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("ja"))
        }
        app.onConfigurationChanged(jaConfig)
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }
        assertTrue(
            "Same-locale onConfigurationChanged after already-migrated cold start must not refresh",
            observedRefreshLocales.isEmpty(),
        )
    }

    @Test
    fun api26To32OnCreateSetsDefaultLocaleAndLastObservedTagWithoutInitializingHost() {
        withSdkInt(Build.VERSION_CODES.S) {
            Locale.setDefault(Locale.US)
            prefs.appLanguageTag = "fr"

            assertNull("ViewerHost must start uninitialized", app.hostOrNull)

            app.onCreate()

            assertNull(
                "LinkpointApp.onCreate() must not initialize ViewerHost on API 26-32",
                app.hostOrNull,
            )
            assertEquals("fr", Locale.getDefault().language)
            assertEquals("fr", app.lastObservedLocaleTag)
        }
    }

    @Test
    fun api29To32OnConfigurationChangedRestoresDefaultLocaleAndDeliversTargetLocaleContext() {
        withSdkInt(Build.VERSION_CODES.S) {
            Locale.setDefault(Locale.US)
            prefs.appLanguageTag = "ja"

            assertNull("ViewerHost must start uninitialized", app.hostOrNull)
            app.onCreate()
            assertEquals("ja", Locale.getDefault().language)

            val observedRefreshLanguages = CopyOnWriteArrayList<String>()
            LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
                val _ = observedRefreshLanguages.add(ctx.resources.configuration.locales[0].language)
            }

            // Simulate Android resetting JVM default locale during a routine configuration change
            // (orientation / dark mode / font scale) with an English system configuration.
            Locale.setDefault(Locale.US)
            val rotatedEnConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags("en-US"))
                orientation = Configuration.ORIENTATION_LANDSCAPE
                fontScale = 1.25f
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
            app.onConfigurationChanged(rotatedEnConfig)
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }

            assertEquals(
                "onConfigurationChanged must restore Locale.getDefault() to the stored per-app locale on API 29-32",
                "ja",
                Locale.getDefault().language,
            )
            assertNull("onConfigurationChanged must not initialize ViewerHost on API 29-32", app.hostOrNull)

            // When the active locale tag changes (or pending refresh triggers), refreshContext must
            // carry the stored per-app locale instead of the unwrapped English system config.
            prefs.appLanguageTag = "fr"
            Locale.setDefault(Locale.US)
            app.onConfigurationChanged(rotatedEnConfig)
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }

            assertEquals("fr", Locale.getDefault().language)
            assertEquals(listOf("fr"), observedRefreshLanguages.toList())
            assertNull("Legacy locale refresh must not initialize ViewerHost", app.hostOrNull)

            // When stored tag is cleared (System default), syncFromPlatform restores resolveSystemLocale.
            prefs.appLanguageTag = ""
            Locale.setDefault(Locale.JAPANESE)
            val expectedSystemLocale = AppLocaleController.resolveSystemLocale(app)
            app.onConfigurationChanged(rotatedEnConfig)
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }

            assertEquals(expectedSystemLocale, Locale.getDefault())
            assertEquals(expectedSystemLocale.language, observedRefreshLanguages.last())
        }
    }

    @Test
    fun api29To32ApplyAppLocaleAndRefreshPassesTargetLocaleContextForExplicitAndSystemDefault() {
        withSdkInt(Build.VERSION_CODES.S) {
            Locale.setDefault(Locale.US)
            val observedLocales = mutableListOf<Locale>()

            AppLocaleController.applyAppLocaleAndRefresh(
                context = app,
                languageTag = "ja",
                onRefresh = { ctx ->
                    observedLocales += ctx.resources.configuration.locales[0]
                },
            )

            assertEquals("ja", Locale.getDefault().language)
            assertEquals(1, observedLocales.size)
            assertEquals("ja", observedLocales.last().language)

            val expectedSystemLocale = AppLocaleController.resolveSystemLocale(app)
            AppLocaleController.applyAppLocaleAndRefresh(
                context = app,
                languageTag = "",
                onRefresh = { ctx ->
                    observedLocales += ctx.resources.configuration.locales[0]
                },
            )

            assertEquals(expectedSystemLocale, Locale.getDefault())
            assertEquals(2, observedLocales.size)
            assertEquals(expectedSystemLocale.toLanguageTag(), observedLocales.last().toLanguageTag())
        }
    }

    @Test
    fun api29To32LocaleRefreshCoordinatorDefensivelyWrapsUnwrappedApplicationContext() {
        withSdkInt(Build.VERSION_CODES.S) {
            prefs.appLanguageTag = "ja"
            Locale.setDefault(Locale.US)

            val observedLanguages = CopyOnWriteArrayList<String>()
            LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
                val _ = observedLanguages.add(ctx.resources.configuration.locales[0].language)
            }

            LocaleRefreshCoordinator.refresh(app)

            assertEquals(listOf("ja"), observedLanguages.toList())
            assertEquals("ja", Locale.getDefault().language)
            assertNull("Defensive refresh must not initialize ViewerHost", app.hostOrNull)
        }
    }

    @Test
    fun refreshCoordinatorForwardsTargetContextToMcpNotificationsPresenceConfigAndParcelAudio() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.forLanguageTags("en")

        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!
        host.mcpPolicy.setPermission("send_local_chat", McpToolPermission.ASK)

        val pendingCall = async {
            host.mcpPolicy.authorizeAndExecuteTool(
                clientName = "Test Agent",
                toolName = "send_local_chat",
                arguments = buildJsonObject { put("message", JsonPrimitive("hello")) },
                bridge = FakeMcpBridge(),
            )
        }

        try {
            val pendingList = withTimeout(5_000L) {
                host.mcpPolicy.pendingApprovals.first { it.isNotEmpty() }
            }
            host.mcpApprovalNotifications.reconcile(
                pending = pendingList,
                inForeground = false,
                inPip = false,
                doNotDisturb = false,
                enabled = true,
            )

            val enTitle = app.getString(ViewerHostR.string.settings_mcp_hud_agent_action_request)
            val enNotification = shadowOf(nm).getNotification(NotificationIdAllocator.MCP_APPROVAL_NOTIFICATION_ID)
            assertNotNull(enNotification)
            assertEquals(enTitle, enNotification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

            // Keep one presence message customized and leave the rest at localized defaults.
            prefs.awayMessage = "Custom away note"
            prefs.busyMessage = ""
            prefs.autoResponseMessage = ""
            prefs.autoResponseNonFriendsMessage = ""
            prefs.autoResponseMutedMessage = ""

            // Create a Japanese target context while host.app itself remains in English (IMMEDIATE_WITH_TARGET_CONTEXT).
            val jaTargetContext = AppLocaleController.createTargetLocaleContext(app, "ja")
            val jaExpectedMcpTitle = jaTargetContext.getString(ViewerHostR.string.settings_mcp_hud_agent_action_request)
            assertNotEquals(enTitle, jaExpectedMcpTitle)

            LocaleRefreshCoordinator.refresh(jaTargetContext)

            // 1. MCP approval notification updated using jaTargetContext (not stale host.app).
            val refreshedMcp = shadowOf(nm).getNotification(NotificationIdAllocator.MCP_APPROVAL_NOTIFICATION_ID)
            assertNotNull(refreshedMcp)
            assertEquals(
                jaExpectedMcpTitle,
                refreshedMcp.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            )
            assertEquals(
                jaTargetContext.getString(ViewerHostR.string.settings_mcp_hud_approve),
                refreshedMcp.actions?.getOrNull(0)?.title?.toString(),
            )
            assertTrue(
                "Refreshed MCP notification must keep FLAG_ONLY_ALERT_ONCE",
                (refreshedMcp.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0,
            )

            // 2. Presence config updated defaults from jaTargetContext while keeping custom away message.
            val presenceConfig = host.session.presenceConfig.value
            assertEquals("Custom away note", presenceConfig.awayMessage)
            assertEquals(
                jaTargetContext.getString(WorldToolsR.string.social_presence_default_busy_message),
                presenceConfig.busyMessage,
            )
            assertEquals(
                jaTargetContext.getString(R.string.social_presence_default_auto_response_message),
                presenceConfig.autoResponseMessage,
            )
            assertEquals(
                jaTargetContext.getString(R.string.social_presence_default_auto_response_non_friends_message),
                presenceConfig.autoResponseNonFriendsMessage,
            )
            assertEquals(
                jaTargetContext.getString(R.string.social_presence_default_auto_response_muted_message),
                presenceConfig.autoResponseMutedMessage,
            )

            // 3. Parcel audio fallback title resolves from jaTargetContext instead of stale host.app.
            assertEquals(
                jaTargetContext.getString(R.string.media_default_title),
                host.parcelAudio.resolveFallbackTitle(jaTargetContext),
            )
            assertNotEquals(
                app.getString(R.string.media_default_title),
                host.parcelAudio.resolveFallbackTitle(jaTargetContext),
            )
        } finally {
            host.mcpPolicy.pendingApprovals.value.forEach { pending ->
                val _ = host.mcpPolicy.resolveApproval(pending.id, McpApprovalChoice.DENY)
            }
            val _ = runCatching { pendingCall.await() }
        }
    }

    @Test
    fun voiceLiveCaptionControllerRefreshLocaleUsesTargetContextLanguageTag() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.forLanguageTags("en")

        val capturedLanguageTags = mutableListOf<String?>()
        val fakeRecognizer = object : VoiceCaptionRecognizerClient {
            override fun start(ringBuffer: VoiceCaptionPcmRingBuffer, callback: VoiceCaptionRecognizerCallback) {
                capturedLanguageTags += null
            }

            override fun start(
                ringBuffer: VoiceCaptionPcmRingBuffer,
                callback: VoiceCaptionRecognizerCallback,
                languageTagOverride: String?,
            ) {
                capturedLanguageTags += languageTagOverride
            }

            override fun stop() = Unit
            override fun release() = Unit
        }

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = fakeRecognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { null },
            initialEnabled = true,
        )
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        assertEquals(listOf<String?>(null), capturedLanguageTags)

        val jaTargetContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        assertEquals("ja", AndroidPipeVoiceCaptionRecognizer.resolveLanguageTagForRefresh(jaTargetContext))

        controller.refreshLocale(jaTargetContext)
        assertEquals(listOf(null, "ja"), capturedLanguageTags)
    }

    @Test
    fun manifestDeclaresEnabledLocalePackageReplacedReceiverAndKeepsEventReminderBootReceiverDisabled() {
        val pm = app.packageManager

        val localeReceiverComponent = ComponentName(app, LocalePackageReplacedReceiver::class.java)
        val localeReceiverInfo = pm.getReceiverInfo(localeReceiverComponent, PackageManager.MATCH_DISABLED_COMPONENTS)
        assertTrue("LocalePackageReplacedReceiver must be enabled", localeReceiverInfo.enabled)
        assertFalse("LocalePackageReplacedReceiver must not be exported", localeReceiverInfo.exported)

        val replaceIntent = Intent(Intent.ACTION_MY_PACKAGE_REPLACED).setPackage(app.packageName)
        val resolvedReceivers = pm.queryBroadcastReceivers(replaceIntent, 0)
        assertTrue(
            "MY_PACKAGE_REPLACED must resolve to LocalePackageReplacedReceiver",
            resolvedReceivers.any { it.activityInfo.name == LocalePackageReplacedReceiver::class.java.name },
        )

        val bootReceiverComponent = ComponentName(app, EventReminderBootReceiver::class.java)
        val bootReceiverInfo = pm.getReceiverInfo(bootReceiverComponent, PackageManager.MATCH_DISABLED_COMPONENTS)
        assertFalse("EventReminderBootReceiver must remain disabled by default", bootReceiverInfo.enabled)
    }

    @Test
    fun localePackageReplacedReceiverRefreshesOnMyPackageReplacedWithoutInitializingHost() {
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager.applicationLocales = LocaleList.forLanguageTags("ja")

        val observedTags = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedTags.add(AppLocaleController.activeLocaleTag(ctx))
        }

        val receiver = LocalePackageReplacedReceiver()

        // Unrelated and null intents are ignored.
        receiver.onReceive(app, null)
        receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }
        assertTrue(observedTags.isEmpty())
        assertNull(app.hostOrNull)

        // MY_PACKAGE_REPLACED triggers refresh with active locale without initializing ViewerHost.
        receiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }
        assertEquals(listOf("ja"), observedTags)
        assertNull(
            "LocalePackageReplacedReceiver must not initialize ViewerHost",
            app.hostOrNull,
        )

        // Exceptions thrown during refresh are caught cleanly.
        LocaleRefreshCoordinator.refreshObserverForTest = {
            error("simulated refresh failure")
        }
        receiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }
        assertNull(app.hostOrNull)
    }

    @Test
    fun localePackageReplacedReceiverWrapsContextWithStoredLocaleOnApi26To32() {
        withSdkInt(Build.VERSION_CODES.S) {
            prefs.appLanguageTag = "de"

            val observedConfigLanguages = CopyOnWriteArrayList<String>()
            LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
                val _ = observedConfigLanguages.add(ctx.resources.configuration.locales[0].language)
            }

            LocalePackageReplacedReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }

            assertEquals(listOf("de"), observedConfigLanguages)
            assertNull(
                "LocalePackageReplacedReceiver must not initialize ViewerHost on API 26-32",
                app.hostOrNull,
            )
        }
    }

    @Test
    fun chatTranslationTargetFollowsAppLanguageAcrossSwitchesAndRespectsPinnedOverride() {
        val host = app.host
        assertTrue(host.chatTranslationFollowsAppLanguage.value)

        // Switching per-app language immediately updates chatTranslationTargetLanguage when following.
        host.setAppLanguage("ja")
        assertTrue(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("ja", host.chatTranslationTargetLanguage.value)

        // Pinning a custom target stops subsequent language switches and locale refreshes from overwriting it.
        host.setChatTranslationTargetLanguage("es")
        assertFalse(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("es", host.chatTranslationTargetLanguage.value)

        host.setAppLanguage("fr")
        LocaleRefreshCoordinator.refresh(app)
        assertFalse(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("es", host.chatTranslationTargetLanguage.value)

        // Resetting to follow-app-language clears the override and resolves the active app locale immediately.
        host.setChatTranslationTargetLanguageFollowApp()
        assertTrue(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("fr", host.chatTranslationTargetLanguage.value)

        // Subsequent platform per-app locale changes synced through LocaleRefreshCoordinator update the target.
        val localeManager = app.getSystemService(LocaleManager::class.java)
        localeManager?.applicationLocales = LocaleList.forLanguageTags("de")
        LocaleRefreshCoordinator.refresh(app)
        assertTrue(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("de", host.chatTranslationTargetLanguage.value)
    }

    @Test
    fun settingsBackupRestorePreservesFollowAppLanguageAndPinnedTargetOnViewerHost() {
        val host = app.host
        host.setAppLanguage("ja")
        host.setChatTranslationTargetLanguageFollowApp()
        assertTrue(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("ja", host.chatTranslationTargetLanguage.value)

        val followJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
        val followDoc = (SettingsBackupCodec.decode(followJson) as SettingsBackupParseResult.Success).document

        host.setChatTranslationTargetLanguage("es")
        assertFalse(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("es", host.chatTranslationTargetLanguage.value)

        val pinnedJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
        val pinnedDoc = (SettingsBackupCodec.decode(pinnedJson) as SettingsBackupParseResult.Success).document

        // Importing the follow-app-language backup clears the pinned override and resolves "ja".
        val _ = host.importSettingsBackup(followDoc, setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("ja", host.chatTranslationTargetLanguage.value)

        // Importing the pinned backup restores the explicit "es" override.
        val _ = host.importSettingsBackup(pinnedDoc, setOf(SettingsCategory.SOCIAL_AO))
        assertFalse(host.chatTranslationFollowsAppLanguage.value)
        assertEquals("es", host.chatTranslationTargetLanguage.value)
    }

    @Test
    fun coldRefreshCoordinatorUpdatesDynamicAndPinnedShortcutsWithoutInitializingHost() {
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        val account = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
            lastLoginMs = 1_700_000_000_000L,
        )
        val _ = prefs.upsertSavedAccount(account)
        val landmark = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Welcome Hub",
            assetId = UUID.randomUUID(),
            assetType = 3,
            invType = 3,
            description = "",
        )

        // Seed English dynamic shortcuts, a pinned built-in routine, and an unmanaged conversation shortcut.
        LauncherShortcutPublisher.publish(app, listOf(account), listOf(landmark))
        val builtInRoutine = BuiltInRoutines.PHOTO_STUDIO
        assertTrue(LauncherShortcutPublisher.requestPinRoutineShortcut(app, builtInRoutine))
        val unmanagedId = "conversation_bg_notif"
        val unmanaged = ShortcutInfoCompat.Builder(app, unmanagedId)
            .setShortLabel("Maya")
            .setLongLabel("IM Maya")
            .setIcon(IconCompat.createWithResource(app, R.drawable.ic_shortcut_account))
            .setIntent(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
            .build()
        val _ = ShortcutManagerCompat.addDynamicShortcuts(app, listOf(unmanaged))

        val jaTargetContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        LocaleRefreshCoordinator.refresh(jaTargetContext)

        assertNull("Cold LocaleRefreshCoordinator.refresh must not initialize ViewerHost", app.hostOrNull)

        val dynamicById = ShortcutManagerCompat.getDynamicShortcuts(app).associateBy { it.id }
        assertEquals(
            jaTargetContext.getString(ViewerHostR.string.shortcut_switch_account_long, "Alice Resident", "Second Life"),
            dynamicById[LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT]?.longLabel?.toString(),
        )
        assertEquals(
            jaTargetContext.getString(ViewerHostR.string.shortcut_teleport_landmark_long, "Ahern Welcome Hub"),
            dynamicById[LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK]?.longLabel?.toString(),
        )
        assertEquals("Maya", dynamicById[unmanagedId]?.shortLabel?.toString())
        assertEquals("IM Maya", dynamicById[unmanagedId]?.longLabel?.toString())

        val pinnedById = app.getSystemService(ShortcutManager::class.java)!!.pinnedShortcuts
            .associateBy { it.id }
        val pinnedRoutineId = LauncherShortcutPlanner.pinnedRoutineShortcutId(builtInRoutine.id)
        val jaRoutineName = jaTargetContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        assertEquals(jaRoutineName, pinnedById[pinnedRoutineId]?.shortLabel?.toString())
        assertEquals(
            jaTargetContext.getString(ViewerHostR.string.shortcut_run_routine_long, jaRoutineName),
            pinnedById[pinnedRoutineId]?.longLabel?.toString(),
        )
    }

    @Test
    fun localePackageReplacedReceiverRefreshesDynamicAndPinnedShortcutsWithoutInitializingHost() {
        withSdkInt(Build.VERSION_CODES.S) {
            assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

            val account = SavedAccountProfile(
                gridKey = "agni",
                gridLabel = "Second Life",
                residentName = "Alice Resident",
                lastLoginMs = 1_700_000_000_000L,
            )
            val _ = prefs.upsertSavedAccount(account)
            val landmark = InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Ahern Welcome Hub",
                assetId = UUID.randomUUID(),
                assetType = 3,
                invType = 3,
                description = "",
            )

            // Seed English shortcuts first.
            prefs.appLanguageTag = "en"
            LauncherShortcutPublisher.publish(app, listOf(account), listOf(landmark))
            val builtInRoutine = BuiltInRoutines.PHOTO_STUDIO
            assertTrue(LauncherShortcutPublisher.requestPinRoutineShortcut(app, builtInRoutine))

            // Switch stored locale to Japanese and deliver MY_PACKAGE_REPLACED in a cold process.
            prefs.appLanguageTag = "ja"
            LocalePackageReplacedReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
            runBlocking { LocalePackageReplacedReceiver.awaitPendingWorkForTesting() }

            assertNull("LocalePackageReplacedReceiver must not initialize ViewerHost", app.hostOrNull)

            val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
            val dynamicById = ShortcutManagerCompat.getDynamicShortcuts(app).associateBy { it.id }
            assertEquals(
                jaContext.getString(ViewerHostR.string.shortcut_switch_account_long, "Alice Resident", "Second Life"),
                dynamicById[LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT]?.longLabel?.toString(),
            )
            assertEquals(
                jaContext.getString(ViewerHostR.string.shortcut_teleport_landmark_long, "Ahern Welcome Hub"),
                dynamicById[LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK]?.longLabel?.toString(),
            )

            val pinnedById = app.getSystemService(ShortcutManager::class.java)!!.pinnedShortcuts
                .associateBy { it.id }
            val pinnedRoutineId = LauncherShortcutPlanner.pinnedRoutineShortcutId(builtInRoutine.id)
            val jaRoutineName = jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
            assertEquals(jaRoutineName, pinnedById[pinnedRoutineId]?.shortLabel?.toString())
            assertEquals(
                jaContext.getString(ViewerHostR.string.shortcut_run_routine_long, jaRoutineName),
                pinnedById[pinnedRoutineId]?.longLabel?.toString(),
            )
        }
    }

    @Test
    fun warmRefreshCoordinatorUpdatesPinnedRoutineShortcutsAlongsideDynamicShortcuts() {
        val host = app.host
        assertNotNull(host)

        val builtInRoutine = BuiltInRoutines.PHOTO_STUDIO
        assertTrue(LauncherShortcutPublisher.requestPinRoutineShortcut(app, builtInRoutine))

        val jaTargetContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        LocaleRefreshCoordinator.refresh(jaTargetContext)

        val pinnedById = app.getSystemService(ShortcutManager::class.java)!!.pinnedShortcuts
            .associateBy { it.id }
        val pinnedRoutineId = LauncherShortcutPlanner.pinnedRoutineShortcutId(builtInRoutine.id)
        val jaRoutineName = jaTargetContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        assertEquals(jaRoutineName, pinnedById[pinnedRoutineId]?.shortLabel?.toString())
        assertEquals(
            jaTargetContext.getString(ViewerHostR.string.shortcut_run_routine_long, jaRoutineName),
            pinnedById[pinnedRoutineId]?.longLabel?.toString(),
        )
    }
}
