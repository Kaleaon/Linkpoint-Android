package app.linkpoint.viewer.ui

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.media.RingtoneManager
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class NotificationAlertsDndUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
    }

    private fun createHost(prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun vipFriendImShowsLiveDndStatusRefreshesOnResumeAndOpensActiveChannelSettings() {
        val host = createHost("vip_dnd_status_ui_test")
        host.prefs.setNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId, 3)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM, 3)

        val vipChannelV3 = NotificationChannel(
            BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(3),
            "VIP Friend IMs",
            NotificationManager.IMPORTANCE_HIGH,
        )
        nm.createNotificationChannel(vipChannelV3)

        val testLifecycleOwner = TestLifecycleOwner()
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }
        }

        val statusNode = composeRule.onNodeWithTag("sound_notif_vip_dnd_status")
        val settingsButton = composeRule.onNodeWithTag("sound_notif_vip_dnd_settings_button")

        val _ = statusNode.performScrollTo()
        val _ = statusNode.assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = statusNode.assertTextContains("Off", substring = true)
                true
            }.getOrDefault(false)
        }

        val _ = settingsButton.performScrollTo()
        val _ = settingsButton.assertIsDisplayed()
        val _ = settingsButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected Android channel settings intent", settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("vip_friend_im_v3", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Simulate user enabling Override Do Not Disturb in Android settings and returning on ON_RESUME.
        vipChannelV3.setBypassDnd(true)
        nm.createNotificationChannel(vipChannelV3)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = statusNode.assertTextContains("Enabled", substring = true)
                true
            }.getOrDefault(false)
        }
        settingsButton.assertDoesNotExist()
    }

    @Test
    fun chooseToneOnDndChannelShowsRotationGuardDialogWithSettingsShortcutAndContinue() {
        val host = createHost("dnd_rotation_guard_ui_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val channelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1)
        val privateImV1 = nm.getNotificationChannel(channelId)
        assertNotNull("Expected private_im_v1 channel to be registered", privateImV1)
        privateImV1!!.setBypassDnd(true)
        nm.createNotificationChannel(privateImV1)
        assertTrue(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.PRIVATE_IM))

        val chooseToneNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
        val _ = chooseToneNode.performScrollTo()
        val _ = chooseToneNode.performClick()

        val dialogNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_dialog")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = dialogNode.assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Ringtone picker must NOT launch immediately when canBypassDnd() == true.
        assertNull(Shadows.shadowOf(app).peekNextStartedActivity())
        val _ = dialogNode.assertIsDisplayed()

        // Tapping Open Channel Settings opens Android channel settings directly.
        val openSettingsNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_open_settings")
        val _ = openSettingsNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("private_im_v1", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        dialogNode.assertDoesNotExist()

        // Re-ensure simulated OS user DND override is still active before re-opening guard dialog.
        nm.getNotificationChannel(channelId)!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        assertTrue(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.PRIVATE_IM))

        // Re-open guard dialog and tap Continue -> launches ACTION_RINGTONE_PICKER.
        val _ = chooseToneNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = dialogNode.assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = dialogNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_continue").performClick()
        composeRule.waitForIdle()
        val pickerIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected ringtone picker intent after confirming guard", pickerIntent)
        assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, pickerIntent.action)
    }

    @Test
    fun reconcilerDndReenableNoticeShowsShortcutsAndDismissesPersistedState() {
        val host = createHost("dnd_reenable_notice_ui_test")
        host.prefs.setDndOverrideLostChannelIds(
            setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            ),
        )
        host.refreshDndOverrideLostChannels()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }

        val noticeNode = composeRule.onNodeWithTag("sound_notif_dnd_reenable_notice")
        val _ = noticeNode.assertIsDisplayed()

        val vipShortcut = composeRule.onNodeWithTag("sound_notif_dnd_reenable_vip_friend_im")
        val _ = vipShortcut.assertIsDisplayed()
        val _ = vipShortcut.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("vip_friend_im_v1", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        val dismissNode = composeRule.onNodeWithTag("sound_notif_dnd_reenable_dismiss")
        val _ = dismissNode.performClick()
        composeRule.waitForIdle()
        noticeNode.assertDoesNotExist()
        assertTrue(host.prefs.dndOverrideLostChannelIds().isEmpty())
    }

    private fun newGatedIoDispatcher(
        threadName: String,
        onEnter: () -> Unit,
        gateProvider: () -> CountDownLatch,
        recordedThreads: CopyOnWriteArrayList<Thread>,
    ): Pair<ExecutorService, CoroutineDispatcher> {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, threadName)
        }
        val delegate = executor.asCoroutineDispatcher()
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    val _ = recordedThreads.add(Thread.currentThread())
                    onEnter()
                    val _ = gateProvider().await(5, TimeUnit.SECONDS)
                    block.run()
                }
            }
        }
        return executor to dispatcher
    }

    @Test
    fun initialCompositionDefersVipDndQueryOffMainThreadUntilIoCompletes() {
        val host = createHost("vip_dnd_initial_composition_async_test")
        host.prefs.setNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId, 2)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM, 2)

        val vipChannelV2 = NotificationChannel(
            BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(2),
            "VIP Friend IMs",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setBypassDnd(true)
        }
        nm.createNotificationChannel(vipChannelV2)

        val mainThread = Looper.getMainLooper().thread
        val dispatchThreads = CopyOnWriteArrayList<Thread>()
        val ioEntered = CountDownLatch(1)
        val allowIo = CountDownLatch(1)
        val (executor, ioDispatcher) = newGatedIoDispatcher(
            threadName = "vip-dnd-compose-io-test",
            onEnter = { ioEntered.countDown() },
            gateProvider = { allowIo },
            recordedThreads = dispatchThreads,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(
                            host = host,
                            ioDispatcher = ioDispatcher,
                        )
                    }
                }
            }

            // Before the IO check finishes, the panel renders immediately with initialValue = null ("—"),
            // proving queryChannelCanBypassDnd was NOT evaluated synchronously on the main thread.
            val statusNode = composeRule.onNodeWithTag("sound_notif_vip_dnd_status")
            val _ = statusNode.performScrollTo()
            val _ = statusNode.assertIsDisplayed()
            val _ = statusNode.assertTextEquals(app.getString(R.string.sound_notif_vip_dnd_status_unknown))
            assertFalse(
                "Pending VIP DND status must not display Off",
                runCatching {
                    val _ = statusNode.assertTextContains("Off", substring = true)
                    true
                }.getOrDefault(false),
            )

            assertTrue("Expected VIP DND check to dispatch onto IO thread", ioEntered.await(5, TimeUnit.SECONDS))
            assertTrue(dispatchThreads.isNotEmpty())
            assertTrue(dispatchThreads.all { it !== mainThread && it.name == "vip-dnd-compose-io-test" })

            allowIo.countDown()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = statusNode.assertTextContains("Enabled", substring = true)
                    true
                }.getOrDefault(false)
            }
        } finally {
            allowIo.countDown()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun chooseToneChecksDndOffMainThreadAndIgnoresOverlappingTapsWhileInFlight() {
        val host = createHost("dnd_choose_tone_overlapping_taps_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        val privateImChannelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1)
        nm.getNotificationChannel(privateImChannelId)!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }

        val mainThread = Looper.getMainLooper().thread
        val dispatchThreads = CopyOnWriteArrayList<Thread>()
        val dndCheckCount = AtomicInteger(0)
        val gate = AtomicReference(CountDownLatch(0))
        val tapEntered = AtomicReference(CountDownLatch(1))
        val gateActive = AtomicReference(false)

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "tone-picker-dnd-io-test")
        }
        val delegate = executor.asCoroutineDispatcher()
        val ioDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context) {
                    val _ = dispatchThreads.add(Thread.currentThread())
                    if (gateActive.get()) {
                        val _ = dndCheckCount.incrementAndGet()
                        tapEntered.get().countDown()
                        val _ = gate.get().await(5, TimeUnit.SECONDS)
                    }
                    block.run()
                }
            }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(
                            host = host,
                            ioDispatcher = ioDispatcher,
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            dispatchThreads.clear()

            gate.set(CountDownLatch(1))
            tapEntered.set(CountDownLatch(1))
            gateActive.set(true)

            val privateChooseNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
            val groupChooseNode = composeRule.onNodeWithTag("sound_notif_group_chat_choose_tone")
            val _ = privateChooseNode.performScrollTo()
            val _ = privateChooseNode.performClick()

            assertTrue("Expected DND check to run on IO dispatcher", tapEntered.get().await(5, TimeUnit.SECONDS))
            assertEquals(1, dndCheckCount.get())
            assertTrue(dispatchThreads.all { it !== mainThread && it.name == "tone-picker-dnd-io-test" })

            // Overlapping taps while the background DND check is in flight must be ignored.
            val _ = privateChooseNode.performClick()
            val _ = groupChooseNode.performScrollTo()
            val _ = groupChooseNode.performClick()
            assertNull(Shadows.shadowOf(app).peekNextStartedActivity())
            composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_dialog").assertDoesNotExist()

            // Release the in-flight check: only the original Private IM DND guard dialog opens.
            gate.get().countDown()
            val dialogNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_dialog")
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = dialogNode.assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertEquals("Overlapping taps must not queue extra DND checks", 1, dndCheckCount.get())
            assertNull("Overlapping tap on Group Chat must not launch ringtone picker", Shadows.shadowOf(app).peekNextStartedActivity())

            val _ = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_cancel").performClick()
            composeRule.waitForIdle()
            dialogNode.assertDoesNotExist()
        } finally {
            gate.get().countDown()
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun keywordAlertsChooseToneGuardsDndOffMainThreadOpensChannelSettingsAndSavesPickedTone() {
        val host = createHost("keyword_alerts_dnd_guard_ui_test")
        host.setKeywordAlertsEnabled(true)
        host.prefs.setNotificationChannelRevision(BackgroundNotificationChannel.KEYWORD_ALERTS.channelId, 4)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.KEYWORD_ALERTS, 4)

        val keywordChannelV4 = NotificationChannel(
            BackgroundNotificationChannel.KEYWORD_ALERTS.versionedChannelId(4),
            "Keyword Alerts",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setBypassDnd(true)
        }
        nm.createNotificationChannel(keywordChannelV4)

        val mainThread = Looper.getMainLooper().thread
        val dispatchThreads = CopyOnWriteArrayList<Thread>()
        val ioEntered = AtomicReference(CountDownLatch(1))
        val allowIo = AtomicReference(CountDownLatch(1))
        val (executor, ioDispatcher) = newGatedIoDispatcher(
            threadName = "keyword-dnd-io-test",
            onEnter = { ioEntered.get().countDown() },
            gateProvider = { allowIo.get() },
            recordedThreads = dispatchThreads,
        )

        val launchedPickerIntents = CopyOnWriteArrayList<Intent>()
        val pendingRequestCode = AtomicReference<Int?>(null)
        val pickedUri = "content://media/internal/audio/media/42".toUri()
        val backingToneFile = File(app.cacheDir, "keyword_picker_valid_tone.ogg").apply {
            writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        }
        val mediaProvider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? = null

            override fun getType(uri: Uri): String = "audio/ogg"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
                val pfd = ParcelFileDescriptor.open(backingToneFile, ParcelFileDescriptor.MODE_READ_ONLY)
                return AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
            }
        }
        mediaProvider.attachInfo(app, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", mediaProvider)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (input is Intent) {
                    val _ = launchedPickerIntents.add(input)
                    pendingRequestCode.set(requestCode)
                }
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = testRegistry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.byKey("ink")) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            KeywordAlertsSettingsPanel(
                                host = host,
                                presetGroup = PaletteFamily.CONSOLE_AMBER,
                                ioDispatcher = ioDispatcher,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val chooseToneNode = composeRule.onNodeWithTag("settings_keyword_alerts_choose_tone")
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()

            assertTrue("Expected keyword DND check to run on IO dispatcher", ioEntered.get().await(5, TimeUnit.SECONDS))
            assertTrue(dispatchThreads.isNotEmpty())
            assertTrue(dispatchThreads.all { it !== mainThread && it.name == "keyword-dnd-io-test" })
            assertTrue("Picker must not launch while DND check is in flight", launchedPickerIntents.isEmpty())

            allowIo.get().countDown()
            val dialogNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_dialog")
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = dialogNode.assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertTrue("Picker must not launch when keyword channel bypasses DND", launchedPickerIntents.isEmpty())

            // Tapping Open Channel Settings targets the active keyword_alerts_v4 channel revision.
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_open_settings").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                Shadows.shadowOf(app).peekNextStartedActivity() != null
            }
            val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
            assertNotNull("Expected Android channel settings intent", settingsIntent)
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
            assertEquals("keyword_alerts_v4", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
            dialogNode.assertDoesNotExist()

            // Re-ensure simulated OS DND override is active on keyword_alerts_v4 and confirm Continue.
            nm.getNotificationChannel(BackgroundNotificationChannel.KEYWORD_ALERTS.versionedChannelId(4))!!.apply {
                setBypassDnd(true)
                nm.createNotificationChannel(this)
            }
            ioEntered.set(CountDownLatch(1))
            allowIo.set(CountDownLatch(0))

            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = dialogNode.assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_continue").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                launchedPickerIntents.isNotEmpty()
            }

            val pickerIntent = launchedPickerIntents.last()
            assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, pickerIntent.action)
            assertEquals(
                RingtoneManager.TYPE_NOTIFICATION,
                pickerIntent.getIntExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, -1),
            )

            // Delivering a picked tone result saves it via host.setNotificationTone().
            val requestCode = checkNotNull(pendingRequestCode.get())
            val resultIntent = Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, pickedUri)
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    requestCode,
                    ActivityResult(Activity.RESULT_OK, resultIntent),
                )
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.notificationToneUris.value[BackgroundNotificationChannel.KEYWORD_ALERTS] == pickedUri.toString()
            }
            runBlocking { host.awaitPendingToneRotations() }
            composeRule.waitForIdle()
            assertEquals(
                pickedUri.toString(),
                host.notificationToneUris.value[BackgroundNotificationChannel.KEYWORD_ALERTS],
            )
        } finally {
            allowIo.get().countDown()
            val _ = executor.shutdownNow()
            val _ = backingToneFile.delete()
        }
    }

    @Test
    fun vipVoiceChannelsShowLiveDndStatusOpenVipSettingsAndRefreshOnResume() {
        val host = createHost("vip_voice_dnd_status_ui_test")
        host.prefs.incomingVoiceCallChannelRevision = 4
        host.syncIncomingVoiceCallChannelRevision(4)
        host.prefs.missedVoiceCallChannelRevision = 3
        host.syncMissedVoiceCallChannelRevision(3)

        val vipIncomingV4 = NotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(4, isVipCaller = true),
            "VIP Incoming Voice Calls",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { setBypassDnd(false) }
        val vipMissedV3 = NotificationChannel(
            VoiceCallNotifications.missedCallChannelId(3, isVipCaller = true),
            "VIP Missed Voice Calls",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { setBypassDnd(false) }
        nm.createNotificationChannel(vipIncomingV4)
        nm.createNotificationChannel(vipMissedV3)

        val testLifecycleOwner = TestLifecycleOwner()
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }
        }

        val vipIncomingStatus = composeRule.onNodeWithTag("sound_notif_voice_vip_incoming_call_dnd_status")
        val vipIncomingButton = composeRule.onNodeWithTag("sound_notif_voice_vip_incoming_call_dnd_settings_button")
        val _ = vipIncomingStatus.performScrollTo()
        val _ = vipIncomingStatus.assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = vipIncomingStatus.assertTextContains("Off", substring = true)
                true
            }.getOrDefault(false)
        }
        val _ = vipIncomingButton.performScrollTo()
        val _ = vipIncomingButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val incomingSettingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(incomingSettingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, incomingSettingsIntent.action)
        assertEquals("voice_vip_incoming_call_v4", incomingSettingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        val vipMissedStatus = composeRule.onNodeWithTag("sound_notif_voice_vip_missed_call_dnd_status")
        val vipMissedButton = composeRule.onNodeWithTag("sound_notif_voice_vip_missed_call_dnd_settings_button")
        val _ = vipMissedStatus.performScrollTo()
        val _ = vipMissedStatus.assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = vipMissedStatus.assertTextContains("Off", substring = true)
                true
            }.getOrDefault(false)
        }
        val _ = vipMissedButton.performScrollTo()
        val _ = vipMissedButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val missedSettingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(missedSettingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, missedSettingsIntent.action)
        assertEquals("voice_vip_missed_call_v3", missedSettingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Simulate user enabling Override Do Not Disturb on both VIP voice channels and returning on ON_RESUME.
        vipIncomingV4.setBypassDnd(true)
        nm.createNotificationChannel(vipIncomingV4)
        vipMissedV3.setBypassDnd(true)
        nm.createNotificationChannel(vipMissedV3)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = vipIncomingStatus.assertTextContains("Enabled", substring = true)
                val _ = vipMissedStatus.assertTextContains("Enabled", substring = true)
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun chooseToneOnVoiceChannelTriggersDndGuardWhenOnlyVipChannelBypassesDnd() {
        val host = createHost("vip_voice_dnd_rotation_guard_ui_test")
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setBypassDnd(false) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true),
                "VIP Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setBypassDnd(true) },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val chooseToneNode = composeRule.onNodeWithTag("sound_notif_voice_incoming_call_choose_tone")
        val _ = chooseToneNode.performScrollTo()
        val _ = chooseToneNode.performClick()

        val dialogNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_dialog")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = dialogNode.assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        assertNull(Shadows.shadowOf(app).peekNextStartedActivity())

        // Tapping Open Channel Settings routes directly to the VIP incoming voice channel.
        val _ = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_open_settings").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("voice_vip_incoming_call_v2", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    @Test
    fun dndReenableNoticeRoutesVipVoiceButtonsToMatchingVipChannelSettingsAndAutoClearsOnResume() {
        val host = createHost("vip_voice_dnd_reenable_notice_ui_test")
        host.prefs.incomingVoiceCallChannelRevision = 3
        host.syncIncomingVoiceCallChannelRevision(3)
        host.prefs.missedVoiceCallChannelRevision = 2
        host.syncMissedVoiceCallChannelRevision(2)

        val vipIncomingV3 = NotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(3, isVipCaller = true),
            "VIP Incoming Voice Calls",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { setBypassDnd(false) }
        val vipMissedV2 = NotificationChannel(
            VoiceCallNotifications.missedCallChannelId(2, isVipCaller = true),
            "VIP Missed Voice Calls",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { setBypassDnd(false) }
        nm.createNotificationChannel(vipIncomingV3)
        nm.createNotificationChannel(vipMissedV2)

        host.prefs.setDndOverrideLostChannelIds(
            setOf(
                Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID,
            ),
        )
        host.refreshDndOverrideLostChannels()

        val testLifecycleOwner = TestLifecycleOwner()
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }
        }

        val vipIncomingShortcut = composeRule.onNodeWithTag("sound_notif_dnd_reenable_voice_vip_incoming_call")
        val vipMissedShortcut = composeRule.onNodeWithTag("sound_notif_dnd_reenable_voice_vip_missed_call")
        val _ = vipIncomingShortcut.assertIsDisplayed()
        val _ = vipIncomingShortcut.assertTextContains("VIP Incoming Voice Calls", substring = true)
        val _ = vipMissedShortcut.assertIsDisplayed()
        val _ = vipMissedShortcut.assertTextContains("VIP Missed Voice Calls", substring = true)

        val _ = vipIncomingShortcut.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val incomingIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(incomingIntent)
        assertEquals("voice_vip_incoming_call_v3", incomingIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        val _ = vipMissedShortcut.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val missedIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(missedIntent)
        assertEquals("voice_vip_missed_call_v2", missedIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Re-enabling DND override on both VIP voice channels auto-clears the notice on ON_RESUME.
        vipIncomingV3.setBypassDnd(true)
        nm.createNotificationChannel(vipIncomingV3)
        vipMissedV2.setBypassDnd(true)
        nm.createNotificationChannel(vipMissedV2)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.dndOverrideLostChannelIds.value.isEmpty()
        }
        composeRule.onNodeWithTag("sound_notif_dnd_reenable_notice").assertDoesNotExist()
    }

    @Test
    fun playUiSoundRespectsAndroidDndForNonVipBusyBypassSoundsAndAllowsOnlyVipBypass() {
        val host = createHost("play_ui_sound_dnd_decoupling_test")
        host.onActivityStarted()
        val recorded = mutableListOf<Pair<UiSoundEffect, Boolean>>()

        // Enable SL in-world Busy mode: non-VIP actions with respectDoNotDisturb = false still play,
        // but must forward bypassDnd = false to LocalUiSounds.play so Android DND silences them.
        host.session.setDoNotDisturb(true)

        val nonVipEffects = listOf(
            UiSoundEffect.TELEPORT,
            UiSoundEffect.INVENTORY_UNPACKED,
            UiSoundEffect.MONEY_INCREASE,
            UiSoundEffect.SNAPSHOT_SHUTTER,
        )
        for (effect in nonVipEffects) {
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = effect,
                respectDoNotDisturb = false,
                play = { playedEffect, _, _, bypassDnd ->
                    recorded += playedEffect to bypassDnd
                    true
                },
            )
        }

        // Genuine VIP alert sets bypassSystemDnd = true and forwards bypassDnd = true.
        host.dispatchUiSound(
            effect = UiSoundEffect.IM_RECEIVED,
            respectDoNotDisturb = false,
            bypassSystemDnd = true,
            channel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            play = { playedEffect, _, _, bypassDnd ->
                recorded += playedEffect to bypassDnd
                true
            },
        )

        assertEquals(
            listOf(
                UiSoundEffect.TELEPORT to false,
                UiSoundEffect.INVENTORY_UNPACKED to false,
                UiSoundEffect.MONEY_INCREASE to false,
                UiSoundEffect.SNAPSHOT_SHUTTER to false,
                UiSoundEffect.IM_RECEIVED to true,
            ),
            recorded,
        )
    }

    @Test
    fun directPlayUiSoundSuppressesUnrelatedChimesWhenOnlyBubbleIsOpenWhileOptInPlays() {
        val host = createHost("play_ui_sound_bubble_only_gate_test")
        val bubbleToken = Any()
        host.onBubbleWindowStarted(bubbleToken)
        assertEquals(false, host.appInForeground.value)
        assertEquals(true, host.uiAudioSurfaceActive.value)

        val recorded = mutableListOf<UiSoundEffect>()
        val gatedEffects = listOf(
            UiSoundEffect.FRIEND_ONLINE,
            UiSoundEffect.ALERT,
            UiSoundEffect.TELEPORT,
            UiSoundEffect.INVENTORY_UNPACKED,
        )
        for (effect in gatedEffects) {
            host.uiSoundPolicy.resetCooldowns()
            host.dispatchUiSound(
                effect = effect,
                respectDoNotDisturb = false,
                play = { playedEffect, _, _, _ ->
                    recorded += playedEffect
                    true
                },
            )
        }
        assertEquals(
            "Direct host chimes must stay silent when only a floating bubble is open",
            emptyList<UiSoundEffect>(),
            recorded,
        )

        // ForegroundAlertRouter opts in via allowWhenBubbleOnly = true after verifying open bubble.
        host.uiSoundPolicy.resetCooldowns()
        host.dispatchUiSound(
            effect = UiSoundEffect.IM_RECEIVED,
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            allowWhenBubbleOnly = true,
            play = { playedEffect, _, _, _ ->
                recorded += playedEffect
                true
            },
        )
        assertEquals(listOf(UiSoundEffect.IM_RECEIVED), recorded)

        // Once MainActivity enters foreground, direct chimes play normally again.
        host.onActivityStarted()
        assertEquals(true, host.appInForeground.value)
        host.uiSoundPolicy.resetCooldowns()
        host.dispatchUiSound(
            effect = UiSoundEffect.FRIEND_ONLINE,
            play = { playedEffect, _, _, _ ->
                recorded += playedEffect
                true
            },
        )
        assertEquals(listOf(UiSoundEffect.IM_RECEIVED, UiSoundEffect.FRIEND_ONLINE), recorded)
    }

    @Test
    fun dispatchUiSoundSuppressesSilentChannelWithoutCustomUuidAndPlaysWithValidCustomUuid() {
        val host = createHost("dispatch_ui_sound_silent_precedence_test")
        host.onActivityStarted()
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
        host.setAudio {
            it.copy(
                uiSoundsOn = true,
                imAndGroupSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
            )
        }

        val recorded = mutableListOf<UiSoundEffect>()
        host.uiSoundPolicy.resetCooldowns()
        host.dispatchUiSound(
            effect = UiSoundEffect.IM_RECEIVED,
            play = { playedEffect, _, _, _ ->
                recorded += playedEffect
                true
            },
        )
        assertEquals(
            "Silent channel with no custom UUID must suppress foreground dispatch",
            emptyList<UiSoundEffect>(),
            recorded,
        )

        val customUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        host.setAudio { it.withCustomSoundUuid(UiSoundEffect.IM_RECEIVED, customUuid) }
        host.uiSoundPolicy.resetCooldowns()
        host.dispatchUiSound(
            effect = UiSoundEffect.IM_RECEIVED,
            play = { playedEffect, _, _, _ ->
                recorded += playedEffect
                true
            },
        )
        assertEquals(
            "Valid custom SL sound UUID must override Silent channel tone for foreground dispatch",
            listOf(UiSoundEffect.IM_RECEIVED),
            recorded,
        )
    }

    @Test
    fun channelAndVipActionButtonsExposeUniqueScopedContentDescriptionsAndSinglePreviewSpeech() {
        val host = createHost("notif_a11y_action_buttons_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val sampledChannels = listOf(
            BackgroundNotificationChannel.PRIVATE_IM.channelId to app.getString(R.string.sound_notif_channel_private_im_title),
            BackgroundNotificationChannel.GROUP_CHAT.channelId to app.getString(R.string.sound_notif_channel_group_chat_title),
            BackgroundNotificationChannel.VIP_FRIEND_IM.channelId to app.getString(R.string.notif_channel_vip_friend_im_name),
            Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID to app.getString(R.string.sound_notif_channel_voice_incoming_call_title),
            Prefs.APP_UPDATES_TONE_CHANNEL_ID to app.getString(R.string.sound_notif_channel_app_updates_title),
        )
        val chooseToneLabel = app.getString(R.string.sound_notif_choose_tone)
        val previewLabel = app.getString(R.string.sound_notif_preview)
        val osSettingsLabel = app.getString(R.string.sound_notif_os_settings)
        val seenChooseTone = mutableSetOf<String>()
        val seenPreview = mutableSetOf<String>()
        val seenOsSettings = mutableSetOf<String>()

        for ((channelId, channelTitle) in sampledChannels) {
            val chooseToneNode = composeRule.onNodeWithTag("sound_notif_${channelId}_choose_tone")
            val previewNode = composeRule.onNodeWithTag("sound_notif_${channelId}_preview")
            val osSettingsNode = composeRule.onNodeWithTag("sound_notif_${channelId}_os_settings")

            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.assertContentDescriptionEquals("$chooseToneLabel, $channelTitle")
            val _ = previewNode.performScrollTo()
            val _ = previewNode.assertContentDescriptionEquals("$previewLabel, $channelTitle")
            val _ = osSettingsNode.performScrollTo()
            val _ = osSettingsNode.assertContentDescriptionEquals("$osSettingsLabel, $channelTitle")

            val chooseSemantics = chooseToneNode.fetchSemanticsNode().config
            val previewSemantics = previewNode.fetchSemanticsNode().config
            val osSemantics = osSettingsNode.fetchSemanticsNode().config

            val _ = seenChooseTone.add(chooseSemantics.getOrNull(SemanticsProperties.ContentDescription)?.single().orEmpty())
            val _ = seenPreview.add(previewSemantics.getOrNull(SemanticsProperties.ContentDescription)?.single().orEmpty())
            val _ = seenOsSettings.add(osSemantics.getOrNull(SemanticsProperties.ContentDescription)?.single().orEmpty())

            // Preview must clear inner Text semantics so TalkBack does not speak "Preview" twice.
            val previewText = previewSemantics.getOrNull(SemanticsProperties.Text).orEmpty()
            assertTrue(
                "Expected no duplicate Text semantics on Preview for $channelTitle, got $previewText",
                previewText.isEmpty(),
            )
        }

        assertEquals(sampledChannels.size, seenChooseTone.size)
        assertEquals(sampledChannels.size, seenPreview.size)
        assertEquals(sampledChannels.size, seenOsSettings.size)

        val allowDndLabel = app.getString(R.string.sound_notif_vip_dnd_open_settings)
        val vipDndButtons = listOf(
            "sound_notif_vip_dnd_settings_button" to
                "$allowDndLabel, ${app.getString(R.string.notif_channel_vip_friend_im_name)}",
            "sound_notif_${Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID}_dnd_settings_button" to
                "$allowDndLabel, ${app.getString(R.string.voice_vip_incoming_channel)}",
            "sound_notif_${Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID}_dnd_settings_button" to
                "$allowDndLabel, ${app.getString(R.string.voice_vip_missed_channel)}",
        )
        val seenVipButtons = mutableSetOf<String>()
        for ((tag, expectedCd) in vipDndButtons) {
            val buttonNode = composeRule.onNodeWithTag(tag)
            val _ = buttonNode.performScrollTo()
            val _ = buttonNode.assertContentDescriptionEquals(expectedCd)
            val _ = seenVipButtons.add(
                buttonNode.fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    ?.single()
                    .orEmpty(),
            )
        }
        assertEquals(vipDndButtons.size, seenVipButtons.size)
    }

    @Test
    fun dndStatusSurfacesExposeHeadingAndLiveRegionSemanticsInSoundSettings() {
        val host = createHost("notif_a11y_dnd_live_regions_test")
        host.backgroundNotifications.ensureChannelsRegistered()
        host.prefs.setDndOverrideLostChannelIds(
            setOf(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId),
        )
        host.refreshDndOverrideLostChannels()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("sound_notif_vip_dnd_status")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 1. DND re-enable notice: Assertive live region + heading title.
        val reenableNotice = composeRule.onNodeWithTag("sound_notif_dnd_reenable_notice")
        assertEquals(
            LiveRegionMode.Assertive,
            reenableNotice.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val reenableTitle = composeRule.onNodeWithText(app.getString(R.string.sound_notif_dnd_reenable_title))
        assertNotNull(
            "Expected Heading semantics on sound_notif_dnd_reenable_title",
            reenableTitle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Heading),
        )

        // 2. VipDndOverrideStatusSection: Polite live regions on status text + heading on channel labels.
        for (statusTag in listOf(
            "sound_notif_vip_dnd_status",
            "sound_notif_${Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID}_dnd_status",
            "sound_notif_${Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID}_dnd_status",
        )) {
            val statusNode = composeRule.onNodeWithTag(statusTag)
            val _ = statusNode.performScrollTo()
            assertEquals(
                LiveRegionMode.Polite,
                statusNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
            )
        }
        for (channelLabel in listOf(
            app.getString(R.string.voice_vip_incoming_channel),
            app.getString(R.string.voice_vip_missed_channel),
        )) {
            val labelNode = composeRule.onNodeWithText(channelLabel)
            val _ = labelNode.performScrollTo()
            assertNotNull(
                "Expected Heading semantics on $channelLabel",
                labelNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Heading),
            )
        }

        // 3. Duplicate VipDndOverrideStatusBanner is not rendered in Sound settings (tested separately for FriendDetailSheet).
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_required").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_active").assertDoesNotExist()
    }

    @Test
    fun vipDndOverrideStatusBannerExposesPoliteLiveRegionAndHeadingForBothStates() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column {
                    VipDndOverrideStatusBanner(
                        canBypassDnd = false,
                        onOpenChannelSettings = {},
                        testTagPrefix = "friend_vip_dnd",
                    )
                    VipDndOverrideStatusBanner(
                        canBypassDnd = true,
                        onOpenChannelSettings = {},
                        testTagPrefix = "friend_vip_dnd",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val requiredBanner = composeRule.onNodeWithTag("friend_vip_dnd_required")
        assertEquals(
            LiveRegionMode.Polite,
            requiredBanner.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val requiredTitle = composeRule.onNodeWithText(app.getString(R.string.notif_vip_dnd_override_required_title))
        assertNotNull(
            "Expected Heading semantics on required banner title",
            requiredTitle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Heading),
        )

        val activeBanner = composeRule.onNodeWithTag("friend_vip_dnd_active")
        assertEquals(
            LiveRegionMode.Polite,
            activeBanner.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )
    }

    @Test
    fun queryChannelCanBypassDndReturnsNullWhenChannelMissingManagerUnavailableOrThrows() {
        val channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(7)

        // Missing channel returns null rather than false.
        assertNull(queryChannelCanBypassDnd(app, channelId))

        // Register channel with bypassDnd = false and true to verify resolved non-null states.
        val channel = NotificationChannel(
            channelId,
            "VIP Friend IMs",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { setBypassDnd(false) }
        nm.createNotificationChannel(channel)
        assertEquals(false, queryChannelCanBypassDnd(app, channelId))

        channel.setBypassDnd(true)
        nm.createNotificationChannel(channel)
        assertEquals(true, queryChannelCanBypassDnd(app, channelId))

        // Unavailable NotificationManager returns null.
        val noManagerContext = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? = if (name == Context.NOTIFICATION_SERVICE) null else super.getSystemService(name)
        }
        assertNull(queryChannelCanBypassDnd(noManagerContext, channelId))

        // Exception while querying NotificationManager returns null.
        val throwingContext = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any? = if (name == Context.NOTIFICATION_SERVICE) {
                throw SecurityException("NotificationManager unavailable")
            } else {
                super.getSystemService(name)
            }
        }
        assertNull(queryChannelCanBypassDnd(throwingContext, channelId))
    }

    @Test
    fun missingVipChannelDisplaysEmDashAndKeepsChannelSettingsButtonVisible() {
        val host = createHost("vip_dnd_missing_channel_ui_test")
        // ViewerHost schedules initial OS channel registration independently of tone rotation.
        // Settle that producer before deleting the active fixture channel.
        runBlocking {
            host.backgroundNotifications.awaitInitialChannelRegistration()
            host.awaitPendingToneRotations()
            host.backgroundNotifications.awaitPendingIpc()
        }
        host.prefs.setNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId, 9)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM, 9)
        val missingChannelId = BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(9)
        nm.createNotificationChannel(
            NotificationChannel(missingChannelId, "VIP Friend IMs", NotificationManager.IMPORTANCE_HIGH),
        )
        assertNotNull(nm.getNotificationChannel(missingChannelId))
        nm.deleteNotificationChannel(missingChannelId)
        assertNull(queryChannelCanBypassDnd(app, missingChannelId))

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "vip-dnd-missing-channel-io-test")
        }
        val ioDispatcher = executor.asCoroutineDispatcher()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(
                            host = host,
                            ioDispatcher = ioDispatcher,
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = executor.submit {}.get(5, TimeUnit.SECONDS)
            composeRule.waitForIdle()

            val statusNode = composeRule.onNodeWithTag("sound_notif_vip_dnd_status")
            val settingsButton = composeRule.onNodeWithTag("sound_notif_vip_dnd_settings_button")

            val _ = statusNode.performScrollTo()
            val _ = statusNode.assertIsDisplayed()
            assertNull("Fixture channel must remain absent during the UI query", nm.getNotificationChannel(missingChannelId))
            val _ = statusNode.assertTextEquals(app.getString(R.string.sound_notif_vip_dnd_status_unknown))
            assertFalse(
                "Missing VIP channel must not display Off",
                runCatching {
                    val _ = statusNode.assertTextContains("Off", substring = true)
                    true
                }.getOrDefault(false),
            )
            assertFalse(
                "Missing VIP channel must not display Enabled",
                runCatching {
                    val _ = statusNode.assertTextContains("Enabled", substring = true)
                    true
                }.getOrDefault(false),
            )

            val _ = settingsButton.performScrollTo()
            val _ = settingsButton.assertIsDisplayed()
        } finally {
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun dndRecoveryBannerDisplaysLocalizedLabelForScheduledGroupNotices() {
        val host = createHost("dnd_banner_scheduled_group_notices_label_test")
        val channelKey = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.channelId
        host.prefs.setDndOverrideLostChannelIds(setOf(channelKey))
        host.recordDndOverrideLostChannelIds(setOf(channelKey))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val buttonNode = composeRule.onNodeWithTag("sound_notif_dnd_reenable_$channelKey")
        val _ = buttonNode.performScrollTo()
        val _ = buttonNode.assertIsDisplayed()
        val _ = buttonNode.assertTextContains("Scheduled Group Notices", substring = true)
        assertFalse(
            "DND recovery button must not fall back to raw channel key",
            runCatching {
                val _ = buttonNode.assertTextContains(channelKey, substring = true)
                true
            }.getOrDefault(false),
        )
    }
}
