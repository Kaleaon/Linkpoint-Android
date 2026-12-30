package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.LocaleManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.VoiceCallAcceptActivity
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.setRetiredNotificationChannelIds
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.NotificationsSettingsPanel
import app.linkpoint.viewer.ui.observeFutureResumes
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class NotificationAndLocaleUiIpcOffloadRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: TestLinkpointApp
    private lateinit var originalLocaleRefreshDispatcher: CoroutineDispatcher
    private lateinit var originalDefaultLocale: Locale

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        originalLocaleRefreshDispatcher = app.localeRefreshDispatcher
        originalDefaultLocale = Locale.getDefault()
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
    }

    @After
    fun tearDown() {
        app.localeRefreshDispatcher = originalLocaleRefreshDispatcher
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
        Locale.setDefault(originalDefaultLocale)
    }

    private fun newGatedDispatcher(
        threadNamePrefix: String,
        gateProvider: () -> CountDownLatch,
        onDispatchedThread: (Thread) -> Unit = {},
    ): Pair<ExecutorService, CoroutineDispatcher> {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, threadNamePrefix)
        }
        val delegate = executor.asCoroutineDispatcher()
        val gated = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    val _ = gateProvider().await(5, TimeUnit.SECONDS)
                    onDispatchedThread(Thread.currentThread())
                    block.run()
                }
            }
        }
        return executor to gated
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
    fun resumeObserverIgnoresOnlySynchronousCatchUpAndHandlesEveryFutureResume() {
        composeRule.runOnUiThread {
            for (initialState in listOf(Lifecycle.State.STARTED, Lifecycle.State.RESUMED)) {
                val owner = object : LifecycleOwner {
                    val registry = LifecycleRegistry(this)
                    override val lifecycle: Lifecycle get() = registry
                }
                owner.registry.currentState = initialState
                var checks = 0
                val observer = owner.lifecycle.observeFutureResumes { checks++ }
                try {
                    assertEquals(0, checks)
                    if (initialState == Lifecycle.State.RESUMED) {
                        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                    }
                    owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
                    assertEquals(1, checks)
                    owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                    owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
                    assertEquals(2, checks)
                } finally {
                    owner.lifecycle.removeObserver(observer)
                }
            }
        }
    }

    @Test
    fun notificationsSettingsPanelOffloadsOsStatusCheckOnCompositionResumeAndPermissionResult() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val sp = app.getSharedPreferences("notif_panel_io_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app = app, prefs = Prefs(sp, DeviceTierDefaults.STANDARD))

        val mainThread = Looper.getMainLooper().thread
        val checkThreads = CopyOnWriteArrayList<Thread>()
        val checkContexts = CopyOnWriteArrayList<Context>()
        val checkResult = AtomicBoolean(false)
        val checkCount = AtomicInteger(0)
        val checkEntered = AtomicReference(CountDownLatch(1))
        val allowCheck = AtomicReference(CountDownLatch(1))
        val checkFinished = AtomicReference(CountDownLatch(1))

        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "notif-settings-io-test") }
        val ioDispatcher = executor.asCoroutineDispatcher()

        fun awaitOsCheck(expectedCount: Int, phase: String) {
            // Lifecycle/permission key changes must reach Compose recomposition
            // before produceState can dispatch its checker. A blocking latch
            // wait on the Robolectric/UI scheduler can starve that dispatch.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                checkEntered.get().count == 0L
            }
            assertEquals("$phase must start exactly one OS check", expectedCount, checkCount.get())
            assertNotEquals("$phase check must not run on Main thread", mainThread, checkThreads.last())
            assertTrue("$phase check must use injected IO executor", checkThreads.last().name.startsWith("notif-settings-io-test"))
            assertEquals("$phase check must use applicationContext", app, checkContexts.last())
        }

        val scenario = composeRule.activityRule.scenario
        val composedLifecycle = AtomicReference<Lifecycle>()

        try {
            // Compose's UI test registry only exposes roots of visible resumed activities.
            // Keep the initial phase visible, then pause and resume between checks.
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val lifecycle = LocalLifecycleOwner.current.lifecycle
                    SideEffect { composedLifecycle.set(lifecycle) }
                    NotificationsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                        ioDispatcher = ioDispatcher,
                        osNotificationsEnabledChecker = { ctx ->
                            val _ = checkThreads.add(Thread.currentThread())
                            val _ = checkContexts.add(ctx)
                            val _ = checkCount.incrementAndGet()
                            checkEntered.get().countDown()
                            try {
                                assertTrue(allowCheck.get().await(5, TimeUnit.SECONDS))
                                checkResult.get()
                            } finally {
                                checkFinished.get().countDown()
                            }
                        },
                    )
                }
            }
            assertEquals(composeRule.activity.lifecycle, composedLifecycle.get())
            assertEquals(Lifecycle.State.RESUMED, composedLifecycle.get().currentState)

            // Before IO finishes, initialEnabled defaults to POST_NOTIFICATIONS granted (true),
            // so the blocked banner does not falsely flash.
            composeRule.onNodeWithTag("settings_notifications_blocked_banner").assertDoesNotExist()
            awaitOsCheck(expectedCount = 1, phase = "Initial composition")

            // Release initial check returning false -> blocked banner appears.
            composeRule.mainClock.autoAdvance = false
            try {
                allowCheck.get().countDown()
                assertTrue(checkFinished.get().await(5, TimeUnit.SECONDS))
                val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_notifications_blocked_banner").assertIsDisplayed()

            // ON_RESUME triggers another off-main-thread check returning true -> banner hides.
            val _ = scenario.moveToState(Lifecycle.State.STARTED)
            assertEquals(Lifecycle.State.STARTED, scenario.state)
            ShadowLooper.idleMainLooper()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals("Pause must not schedule an OS check", 1, checkCount.get())
            checkResult.set(true)
            checkEntered.set(CountDownLatch(1))
            allowCheck.set(CountDownLatch(1))
            checkFinished.set(CountDownLatch(1))
            val _ = scenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            assertEquals(Lifecycle.State.RESUMED, composedLifecycle.get().currentState)
            awaitOsCheck(expectedCount = 2, phase = "ON_RESUME")

            composeRule.mainClock.autoAdvance = false
            try {
                allowCheck.get().countDown()
                assertTrue(checkFinished.get().await(5, TimeUnit.SECONDS))
                val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_notifications_blocked_banner").assertDoesNotExist()
            assertEquals("Settled ON_RESUME must still have exactly two checks", 2, checkCount.get())

            // Permission version change (e.g. from permission result) triggers a fresh IO check.
            checkResult.set(false)
            checkEntered.set(CountDownLatch(1))
            allowCheck.set(CountDownLatch(1))
            checkFinished.set(CountDownLatch(1))
            composeRule.runOnUiThread {
                host.onNotificationPermissionResult(false)
            }
            awaitOsCheck(expectedCount = 3, phase = "Permission result")

            composeRule.mainClock.autoAdvance = false
            try {
                allowCheck.get().countDown()
                assertTrue(checkFinished.get().await(5, TimeUnit.SECONDS))
                val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_notifications_blocked_banner").assertIsDisplayed()
            assertEquals("Settled permission result must still have exactly three checks", 3, checkCount.get())
        } finally {
            allowCheck.get().countDown()
            ioDispatcher.close()
            val _ = executor.shutdownNow()
            host.close()
        }
    }

    @Test
    fun incomingVoiceCallChannelSettingsButtonOffloadsEnsureChannelsAndUsesLiveRevision() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val sp = app.getSharedPreferences("notif_voice_channel_shortcut_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app = app, prefs = Prefs(sp, DeviceTierDefaults.STANDARD))
        host.incomingVoiceCallChannelRevision.value = 1

        val mainThread = Looper.getMainLooper().thread
        val currentGate = AtomicReference(CountDownLatch(0))
        val dispatchedThreads = CopyOnWriteArrayList<Thread>()
        val (executor, gatedDispatcher) = newGatedDispatcher(
            threadNamePrefix = "notif-voice-shortcut-io",
            gateProvider = { currentGate.get() },
            onDispatchedThread = { thread ->
                val _ = dispatchedThreads.add(thread)
            },
        )

        val testLifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).apply {
                currentState = Lifecycle.State.STARTED
            }
            override val lifecycle: Lifecycle get() = registry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                    LinkpointTheme(palette = Palettes.byKey("ink")) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            NotificationsSettingsPanel(
                                host = host,
                                presetGroup = PaletteFamily.entries.first(),
                                ioDispatcher = gatedDispatcher,
                                osNotificationsEnabledChecker = { true },
                            )
                        }
                    }
                }
            }

            // Wait for initial composition OS status check to finish on gatedDispatcher.
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            dispatchedThreads.clear()
            while (shadowOf(app).nextStartedActivity != null) {
                // Drain any unrelated intents before clicking the shortcut.
            }

            // Hold the IO gate so ensureChannels runs asynchronously on the injected ioDispatcher.
            currentGate.set(CountDownLatch(1))
            val _ = composeRule
                .onNodeWithTag("settings_notify_incoming_voice_calls_channel_button")
                .performScrollTo()
                .performClick()
            ShadowLooper.idleMainLooper()

            assertNull(
                "Channel settings intent must wait for off-main ensureChannels to complete",
                shadowOf(app).nextStartedActivity,
            )

            // Simulate a live revision update while ensureChannels is queued on IO.
            host.incomingVoiceCallChannelRevision.value = 4

            currentGate.get().countDown()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()

            assertTrue(
                "ensureChannels must execute on injected ioDispatcher",
                dispatchedThreads.isNotEmpty(),
            )
            assertNotEquals(mainThread, dispatchedThreads.last())
            assertTrue(dispatchedThreads.last().name.startsWith("notif-voice-shortcut-io"))
            assertNotNull(
                "ensureChannels should register the incoming voice call channel",
                nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(1)),
            )

            val startedIntent = shadowOf(app).nextStartedActivity
            assertNotNull("Expected channel settings intent to be launched", startedIntent)
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, startedIntent.action)
            assertEquals(app.packageName, startedIntent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
            assertEquals(
                VoiceCallNotifications.incomingCallChannelId(4),
                startedIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
            )
        } finally {
            currentGate.get().countDown()
            val _ = executor.shutdownNow()
            host.close()
        }
    }

    @Test
    fun setAppLanguageSettingsRestoreAndFallbackSetAppLocaleEnqueueRefreshOnIoDispatcher() {
        val mainThread = Looper.getMainLooper().thread
        val currentGate = AtomicReference(CountDownLatch(1))
        val observedThreads = CopyOnWriteArrayList<Thread>()
        val observedLocales = CopyOnWriteArrayList<String>()

        val (executor, gatedDispatcher) = newGatedDispatcher(
            threadNamePrefix = "test-ui-locale-refresh-io",
            gateProvider = { currentGate.get() },
        )
        app.localeRefreshDispatcher = gatedDispatcher

        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedThreads.add(Thread.currentThread())
            val wrapped = AppLocaleController.wrapContext(ctx)
            val _ = observedLocales.add(wrapped.resources.configuration.locales.toLanguageTags())
        }

        try {
            // 1. AppLocaleController.setAppLocale fallback branch when hostOrNull == null (API 33+, no config change).
            assertNull("ViewerHost should start uninitialized", app.hostOrNull)
            val enConfig = Configuration(app.resources.configuration).apply {
                setLocales(LocaleList.forLanguageTags("en"))
            }
            app.onConfigurationChanged(enConfig)
            currentGate.get().countDown()
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }
            observedThreads.clear()
            observedLocales.clear()

            currentGate.set(CountDownLatch(1))
            AppLocaleController.setAppLocale(app, "en")
            assertTrue(
                "AppLocaleController.setAppLocale fallback must not run refresh synchronously on Main",
                observedThreads.isEmpty(),
            )
            currentGate.get().countDown()
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }
            assertEquals(1, observedThreads.size)
            assertNotEquals(mainThread, observedThreads.single())
            assertTrue(observedThreads.single().name.startsWith("test-ui-locale-refresh-io"))
            assertNull("Fallback setAppLocale must not initialize ViewerHost", app.hostOrNull)

            // 2. ViewerHost.setAppLanguage on API 33+ with no effective config change (IMMEDIATE_WITH_TARGET_CONTEXT).
            val host = app.host
            observedThreads.clear()
            observedLocales.clear()
            currentGate.set(CountDownLatch(1))

            host.setAppLanguage("en")
            assertTrue(
                "ViewerHost.setAppLanguage must not run refresh synchronously on Main",
                observedThreads.isEmpty(),
            )
            currentGate.get().countDown()
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }
            assertEquals(1, observedThreads.size)
            assertNotEquals(mainThread, observedThreads.single())
            assertTrue(observedThreads.single().name.startsWith("test-ui-locale-refresh-io"))

            // 3. ViewerHost.setAppLanguage on API 26-32 (IMMEDIATE_LEGACY).
            observedThreads.clear()
            observedLocales.clear()
            currentGate.set(CountDownLatch(1))
            withSdkInt(Build.VERSION_CODES.S) {
                host.setAppLanguage("ja")
                assertTrue(
                    "ViewerHost.setAppLanguage on API 26-32 must not run refresh synchronously on Main",
                    observedThreads.isEmpty(),
                )
                currentGate.get().countDown()
                runBlocking { app.awaitPendingLocaleRefreshForTesting() }
            }
            assertEquals(1, observedThreads.size)
            assertNotEquals(mainThread, observedThreads.single())
            assertTrue(observedThreads.single().name.startsWith("test-ui-locale-refresh-io"))
            assertTrue(
                "Expected legacy API 31 locale refresh to observe ja locale, got $observedLocales",
                observedLocales.any { tagList ->
                    tagList.split(',').any { tag -> tag.trim().equals("ja", ignoreCase = true) || tag.trim().startsWith("ja-") }
                },
            )

            // 4. ViewerHostSettingsBackupController.reloadPreferencesFromStore (via importSettingsBackup).
            val backupJson = """
                {
                  "schemaVersion": 1,
                  "exportedAtUtc": "2026-12-22T00:00:00Z",
                  "appVersion": "2.5.0",
                  "categories": {
                    "appearance_ui": {
                      "app_language_tag": { "type": "string", "value": "en" }
                    }
                  }
                }
            """.trimIndent()
            val parsed = SettingsBackupCodec.decode(backupJson) as SettingsBackupParseResult.Success
            val localeManager = app.getSystemService(LocaleManager::class.java)
            localeManager?.applicationLocales = LocaleList.forLanguageTags("en")

            observedThreads.clear()
            observedLocales.clear()
            currentGate.set(CountDownLatch(1))
            val _ = host.importSettingsBackup(parsed.document, setOf(SettingsCategory.APPEARANCE_UI))
            assertTrue(
                "Settings restore reloadPreferencesFromStore must not run refresh synchronously on Main",
                observedThreads.isEmpty(),
            )
            currentGate.get().countDown()
            runBlocking { app.awaitPendingLocaleRefreshForTesting() }
            assertEquals(1, observedThreads.size)
            assertNotEquals(mainThread, observedThreads.single())
            assertTrue(observedThreads.single().name.startsWith("test-ui-locale-refresh-io"))
        } finally {
            currentGate.get().countDown()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun callBackMissedVoiceCallOffloadsDismissAndRetiredChannelDrainOntoNotificationIoDispatcher() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = shadowOf(nm)

        val sp = app.getSharedPreferences("missed_call_io_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)

        val mainThread = Looper.getMainLooper().thread
        val currentGate = AtomicReference(CountDownLatch(0))
        val ioThread = AtomicReference<Thread?>(null)
        val (executor, gatedDispatcher) = newGatedDispatcher(
            threadNamePrefix = "test-missed-call-io",
            gateProvider = { currentGate.get() },
            onDispatchedThread = { ioThread.set(it) },
        )

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            bugReporter = AutoBugReporter(app, prefs),
            notificationIoDispatcher = gatedDispatcher,
        )
        try {
            runBlocking<Unit> {
                host.backgroundNotifications.awaitInitialChannelRegistration()
                host.renderBackendProbeJob?.join()
            }
            ioThread.set(null)
            currentGate.set(CountDownLatch(1))

            val sessionId = UUID.randomUUID()
            val missedCall = IncomingVoiceCall(
                callId = "missed-call-1",
                sessionId = sessionId,
                callerId = UUID.randomUUID(),
                callerName = "Bob Resident",
                sessionName = "Bob Resident",
                isGroupCall = false,
            )
            val posted = VoiceCallNotifications.showMissedCall(app, missedCall)
            assertTrue("Expected missed-call notification to be posted", posted)
            val missedNotifId = VoiceCallNotifications.missedCallNotificationId(sessionId.toString())
            assertNotNull(shadowNm.getNotification(missedNotifId))

            val retiredChannelId = "voice_missed_retired_test_v1"
            nm.createNotificationChannel(
                NotificationChannel(retiredChannelId, "Retired Missed", NotificationManager.IMPORTANCE_LOW),
            )
            Prefs(app).setRetiredNotificationChannelIds(setOf(retiredChannelId))
            assertNotNull(nm.getNotificationChannel(retiredChannelId))

            host.callBackMissedVoiceCall(
                sessionId = sessionId,
                label = "Bob Resident",
                isGroupCall = false,
                targetAgentId = missedCall.callerId,
            )

            // Voice UI navigation happens immediately on Main while dismissal & channel drain wait on IO gate.
            assertEquals("WORLD", host.pendingTabNavigation.value?.second)
            assertNotNull(
                "Missed-call notification must not be cancelled synchronously on Main",
                shadowNm.getNotification(missedNotifId),
            )
            assertNotNull(
                "Retired channel drain must not run synchronously on Main",
                nm.getNotificationChannel(retiredChannelId),
            )

            currentGate.get().countDown()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)

            assertNull(
                "Missed-call notification must be cancelled after IO completes",
                shadowNm.getNotification(missedNotifId),
            )
            assertNull(
                "Retired channel must be drained after IO completes",
                nm.getNotificationChannel(retiredChannelId),
            )
            assertNotNull(ioThread.get())
            assertNotEquals(mainThread, ioThread.get())
            assertTrue(ioThread.get()!!.name.startsWith("test-missed-call-io"))
        } finally {
            currentGate.get().countDown()
            host.close()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun voiceCallAcceptActivityOffloadsDismissIncomingCallOntoNotificationIoDispatcher() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = shadowOf(nm)

        val host = app.host
        runBlocking<Unit> {
            host.backgroundNotifications.awaitInitialChannelRegistration()
            host.renderBackendProbeJob?.join()
        }
        val originalNotificationIoDispatcher = host.notificationIoDispatcher
        val mainThread = Looper.getMainLooper().thread
        val gate = CountDownLatch(1)
        val ioThread = AtomicReference<Thread?>(null)
        val (executor, gatedDispatcher) = newGatedDispatcher(
            threadNamePrefix = "test-incoming-accept-io",
            gateProvider = { gate },
            onDispatchedThread = { ioThread.set(it) },
        )
        host.notificationIoDispatcher = gatedDispatcher

        val call = IncomingVoiceCall(
            callId = "accept-call-offload-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Carol Resident",
            sessionName = "Carol Resident",
            isGroupCall = false,
        )
        val controller = Robolectric.buildActivity(
            VoiceCallAcceptActivity::class.java,
            Intent(app, VoiceCallAcceptActivity::class.java).apply {
                action = VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL
                putExtra(VoiceCallNotifications.EXTRA_CALL_ID, call.callId)
            },
        )

        try {
            host.session.voice.onIncomingCallInvite(call)
            val posted = VoiceCallNotifications.showIncomingCall(app, call)
            assertTrue("Expected incoming-call notification to be posted", posted)
            assertNotNull(shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL))

            val retiredChannelId = "voice_incoming_retired_test_v1"
            nm.createNotificationChannel(
                NotificationChannel(retiredChannelId, "Retired Incoming", NotificationManager.IMPORTANCE_LOW),
            )
            Prefs(app).setRetiredNotificationChannelIds(setOf(retiredChannelId))
            assertNotNull(nm.getNotificationChannel(retiredChannelId))

            val activity = controller.create().get()
            assertFalse("Trampoline should wait for onStart before finishing", activity.isFinishing)
            assertEquals("WORLD", host.pendingTabNavigation.value?.second)

            // Incoming-call dismissal & retired channel drain from onAcceptIntent must not have executed synchronously on Main.
            assertNotNull(
                "Incoming-call notification must not be cancelled synchronously on Main",
                shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL),
            )
            assertNotNull(
                "Retired channel drain must not run synchronously on Main",
                nm.getNotificationChannel(retiredChannelId),
            )

            gate.countDown()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)

            assertNull(
                "Incoming-call notification must be cancelled after IO completes",
                shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL),
            )
            assertNull(
                "Retired channel must be drained after IO completes",
                nm.getNotificationChannel(retiredChannelId),
            )
            assertNotNull(ioThread.get())
            assertNotEquals(mainThread, ioThread.get())
            assertTrue(ioThread.get()!!.name.startsWith("test-incoming-accept-io"))

            val _ = controller.start()
            assertTrue(activity.isFinishing)
            val nextIntent = shadowOf(activity).nextStartedActivity
            assertNotNull(nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
        } finally {
            gate.countDown()
            val _ = controller.stop().destroy()
            val _ = host.session.voice.rejectIncomingCall(call.callId)
            host.notificationIoDispatcher = originalNotificationIoDispatcher
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun staleAsyncIncomingCallDismissalPreservesNewerIncomingCallNotification() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = shadowOf(nm)

        val host = app.host
        runBlocking<Unit> {
            host.backgroundNotifications.awaitInitialChannelRegistration()
            host.renderBackendProbeJob?.join()
        }
        val originalNotificationIoDispatcher = host.notificationIoDispatcher
        val currentGate = AtomicReference(CountDownLatch(1))
        val (executor, gatedDispatcher) = newGatedDispatcher(
            threadNamePrefix = "test-call-id-guard-io",
            gateProvider = { currentGate.get() },
        )
        host.notificationIoDispatcher = gatedDispatcher

        val call1 = IncomingVoiceCall(
            callId = "call-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Alice Resident",
            sessionName = "Alice Resident",
            isGroupCall = false,
        )
        val call2 = IncomingVoiceCall(
            callId = "call-2",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Bob Resident",
            sessionName = "Bob Resident",
            isGroupCall = false,
        )

        try {
            VoiceCallNotifications.clearTrackedNotificationsForTest()
            assertTrue(VoiceCallNotifications.showIncomingCall(app, call1))
            assertEquals("call-1", VoiceCallNotifications.activeIncomingCall?.call?.callId)
            assertNotNull(shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL))

            // Queue stale dismissal for call-1 behind the gated IO dispatcher.
            host.dismissIncomingVoiceCallNotificationAsync(expectedCallId = call1.callId)

            // A newer call arrives and posts its notification before the stale dismissal executes.
            assertTrue(VoiceCallNotifications.showIncomingCall(app, call2))
            assertEquals("call-2", VoiceCallNotifications.activeIncomingCall?.call?.callId)

            // Release the queued call-1 dismissal; call-2 must remain active.
            currentGate.get().countDown()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(
                "Stale call-1 dismissal must not clear call-2 from activeIncomingCall",
                "call-2",
                VoiceCallNotifications.activeIncomingCall?.call?.callId,
            )
            assertNotNull(
                "Stale call-1 dismissal must not cancel call-2 notification",
                shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL),
            )

            // Dismissing the active call-2 succeeds.
            currentGate.set(CountDownLatch(1))
            host.dismissIncomingVoiceCallNotificationAsync(expectedCallId = call2.callId)
            currentGate.get().countDown()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)

            assertNull(VoiceCallNotifications.activeIncomingCall)
            assertNull(shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL))
        } finally {
            currentGate.get().countDown()
            VoiceCallNotifications.clearTrackedNotificationsForTest()
            host.notificationIoDispatcher = originalNotificationIoDispatcher
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun voiceCallAcceptActivityOnStartAndHostActionsOffloadDismissalOntoNotificationIoDispatcher() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = shadowOf(nm)

        val host = app.host
        runBlocking<Unit> {
            host.backgroundNotifications.awaitInitialChannelRegistration()
            host.renderBackendProbeJob?.join()
        }
        val originalNotificationIoDispatcher = host.notificationIoDispatcher
        val mainThread = Looper.getMainLooper().thread
        val currentGate = AtomicReference(CountDownLatch(1))
        val dispatchedThreads = CopyOnWriteArrayList<Thread>()
        val (executor, gatedDispatcher) = newGatedDispatcher(
            threadNamePrefix = "test-accept-onstart-io",
            gateProvider = { currentGate.get() },
            onDispatchedThread = { thread ->
                val _ = dispatchedThreads.add(thread)
            },
        )
        host.notificationIoDispatcher = gatedDispatcher

        val call = IncomingVoiceCall(
            callId = "accept-onstart-call-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Dana Resident",
            sessionName = "Dana Resident",
            isGroupCall = false,
        )
        val controller = Robolectric.buildActivity(
            VoiceCallAcceptActivity::class.java,
            Intent(app, VoiceCallAcceptActivity::class.java).apply {
                action = VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL
                putExtra(VoiceCallNotifications.EXTRA_CALL_ID, call.callId)
            },
        )

        try {
            VoiceCallNotifications.clearTrackedNotificationsForTest()
            host.session.voice.onIncomingCallInvite(call)
            assertTrue(VoiceCallNotifications.showIncomingCall(app, call))
            assertNotNull(shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL))

            val retiredChannelId = "voice_accept_onstart_retired_test_v1"
            nm.createNotificationChannel(
                NotificationChannel(retiredChannelId, "Retired Accept OnStart", NotificationManager.IMPORTANCE_LOW),
            )
            Prefs(app).setRetiredNotificationChannelIds(setOf(retiredChannelId))
            assertNotNull(nm.getNotificationChannel(retiredChannelId))

            // Keep the IO gate closed across BOTH onCreate and onStart (which calls host.acceptIncomingVoiceCall).
            val activity = controller.create().start().get()
            assertTrue(activity.isFinishing)
            assertNotNull(
                "VoiceCallAcceptActivity.onCreate/onStart must not cancel incoming call synchronously on Main",
                shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL),
            )
            assertNotNull(
                "VoiceCallAcceptActivity.onCreate/onStart must not drain retired channels synchronously on Main",
                nm.getNotificationChannel(retiredChannelId),
            )

            currentGate.get().countDown()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)

            assertNull(shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL))
            assertNull(nm.getNotificationChannel(retiredChannelId))
            assertTrue(dispatchedThreads.isNotEmpty())
            assertTrue(dispatchedThreads.all { it != mainThread && it.name.startsWith("test-accept-onstart-io") })

            // Verify silenceIncomingCallRingtone and rejectIncomingVoiceCall also offload onto notificationIoDispatcher.
            for (actionName in listOf("silence", "reject")) {
                dispatchedThreads.clear()
                currentGate.set(CountDownLatch(1))
                val nextCall = IncomingVoiceCall(
                    callId = "host-$actionName-call",
                    sessionId = UUID.randomUUID(),
                    callerId = UUID.randomUUID(),
                    callerName = "Eve Resident",
                    sessionName = "Eve Resident",
                    isGroupCall = false,
                )
                host.session.voice.onIncomingCallInvite(nextCall)
                assertTrue(VoiceCallNotifications.showIncomingCall(app, nextCall))
                assertNotNull(shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL))

                if (actionName == "silence") {
                    host.silenceIncomingCallRingtone()
                } else {
                    host.rejectIncomingVoiceCall(nextCall.callId)
                }

                assertNotNull(
                    "$actionName must not cancel incoming call synchronously on Main",
                    shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL),
                )

                currentGate.get().countDown()
                val _ = executor.submit {}.get(5, TimeUnit.SECONDS)

                assertNull(
                    "$actionName must cancel incoming call after IO completes",
                    shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL),
                )
                assertTrue(dispatchedThreads.isNotEmpty())
                assertTrue(dispatchedThreads.all { it != mainThread && it.name.startsWith("test-accept-onstart-io") })
                val _ = host.session.voice.rejectIncomingCall(nextCall.callId)
            }
        } finally {
            currentGate.get().countDown()
            val _ = controller.stop().destroy()
            val _ = host.session.voice.rejectIncomingCall(call.callId)
            VoiceCallNotifications.clearTrackedNotificationsForTest()
            host.notificationIoDispatcher = originalNotificationIoDispatcher
            val _ = executor.shutdownNow()
        }
    }
}
