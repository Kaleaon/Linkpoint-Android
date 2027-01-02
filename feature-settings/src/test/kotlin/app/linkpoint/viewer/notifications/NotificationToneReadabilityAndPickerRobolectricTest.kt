package app.linkpoint.viewer.notifications

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.media.RingtoneManager
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.NotificationAlertsAndTonesPanel
import app.linkpoint.viewer.update.UpdateNotifications
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class NotificationToneReadabilityAndPickerRobolectricTest {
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

    private fun createTempToneFile(name: String): File {
        val file = File(app.cacheDir, name)
        file.writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        return file
    }

    private fun registerProvider(
        authority: String,
        queryHandler: (Uri) -> Cursor? = { null },
        typeHandler: (Uri) -> String? = { "audio/ogg" },
        openFileHandler: (Uri) -> AssetFileDescriptor?,
    ) {
        val provider = TestToneContentProvider(openFileHandler, queryHandler, typeHandler)
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun titleCursor(title: String): Cursor = MatrixCursor(arrayOf(MediaStore.Audio.Media.TITLE)).apply {
        addRow(arrayOf(title))
    }

    private class TestToneContentProvider(
        private val openFileHandler: (Uri) -> AssetFileDescriptor?,
        private val queryHandler: (Uri) -> Cursor? = { null },
        private val typeHandler: (Uri) -> String? = { "audio/ogg" },
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryHandler(uri)

        override fun getType(uri: Uri): String? = typeHandler(uri)
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = openFileHandler(uri)
    }

    @Test
    fun backgroundAndUpdateResolversValidateStreamReadabilityAndPreserveSilent() {
        val file = createTempToneFile("app_tone_resolver_test.ogg")
        val expectedDefault = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }.getOrNull() ?: Settings.System.DEFAULT_NOTIFICATION_URI
        try {
            val readableUri = Uri.fromFile(file)
            assertEquals(
                readableUri,
                AndroidBackgroundNotificationPoster.resolveSoundUri(app, readableUri.toString()),
            )
            assertEquals(
                readableUri,
                UpdateNotifications.resolveNotificationSoundUri(app, readableUri.toString()),
            )

            val _ = file.delete()
            assertEquals(
                expectedDefault,
                AndroidBackgroundNotificationPoster.resolveSoundUri(app, readableUri.toString()),
            )
            assertEquals(
                expectedDefault,
                UpdateNotifications.resolveNotificationSoundUri(app, readableUri.toString()),
            )

            val deniedAuthority = "app.linkpoint.test.app.denied"
            registerProvider(deniedAuthority) { throw SecurityException("permission denied") }
            val revokedUri = "content://$deniedAuthority/revoked"
            assertEquals(
                expectedDefault,
                AndroidBackgroundNotificationPoster.resolveSoundUri(app, revokedUri),
            )
            assertEquals(
                expectedDefault,
                UpdateNotifications.resolveNotificationSoundUri(app, revokedUri),
            )

            assertEquals(
                expectedDefault,
                AndroidBackgroundNotificationPoster.resolveSoundUri(app, "not-a-uri"),
            )
            assertEquals(
                expectedDefault,
                UpdateNotifications.resolveNotificationSoundUri(app, "not-a-uri"),
            )
            assertNull(AndroidBackgroundNotificationPoster.resolveSoundUri(app, Prefs.NOTIFICATION_TONE_SILENT))
            assertNull(UpdateNotifications.resolveNotificationSoundUri(app, Prefs.NOTIFICATION_TONE_SILENT))
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun notificationAlertsPanelRejectsUnreadablePickedUriOffMainThreadAndShowsDismissibleNotice() {
        val host = createHost("tone_picker_unreadable_test")
        val previousTone = "content://app.linkpoint.test.picker/previous"
        host.prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, previousTone)
        host.notificationToneUris.value = host.notificationToneUris.value + (BackgroundNotificationChannel.PRIVATE_IM to previousTone)

        val authority = "app.linkpoint.test.picker.unreadable"
        val unreadableUri = "content://$authority/missing".toUri()
        val openThreads = CopyOnWriteArrayList<Thread>()
        registerProvider(authority) {
            val _ = openThreads.add(Thread.currentThread())
            throw FileNotFoundException("deleted audio file")
        }

        val mainThread = Looper.getMainLooper().thread
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "tone-validation-io-test").apply { isDaemon = true }
        }
        val ioDispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()
        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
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
                            NotificationAlertsAndTonesPanel(
                                host = host,
                                ioDispatcher = ioDispatcher,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val chooseToneNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                pendingRequestCode.get() != null
            }

            val requestCode = checkNotNull(pendingRequestCode.get())
            val resultIntent = Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, unreadableUri)
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    requestCode,
                    ActivityResult(Activity.RESULT_OK, resultIntent),
                )
            }

            val noticeNode = composeRule.onNodeWithTag("sound_notif_unreadable_tone_notice")
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = noticeNode.performScrollTo()
                    val _ = noticeNode.assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            assertTrue("Expected readability check to run on ioDispatcher", openThreads.isNotEmpty())
            assertTrue(
                "Expected readability check off main thread, got $openThreads",
                openThreads.all { it !== mainThread && it.name == "tone-validation-io-test" },
            )
            assertEquals(
                "Previous tone must be preserved when picked URI is unreadable",
                previousTone,
                host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM],
            )
            assertEquals(
                previousTone,
                host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId),
            )

            val dismissNode = composeRule.onNodeWithTag("sound_notif_unreadable_tone_dismiss")
            val _ = dismissNode.performScrollTo()
            val _ = dismissNode.performClick()
            composeRule.waitForIdle()
            noticeNode.assertDoesNotExist()
        } finally {
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun notificationAlertsPanelSavesReadablePickedUriOffMainThreadAndPreservesSilentSelection() {
        val host = createHost("tone_picker_readable_test")
        val backingFile = createTempToneFile("picker_readable_tone.ogg")
        val authority = "app.linkpoint.test.picker.readable"
        val readableUri = "content://$authority/valid".toUri()
        val openThreads = CopyOnWriteArrayList<Thread>()
        registerProvider(authority) {
            val _ = openThreads.add(Thread.currentThread())
            val pfd = ParcelFileDescriptor.open(backingFile, ParcelFileDescriptor.MODE_READ_ONLY)
            AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
        }

        val mainThread = Looper.getMainLooper().thread
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "tone-validation-io-readable").apply { isDaemon = true }
        }
        val ioDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
            private val delegate = executor.asCoroutineDispatcher()
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context, block)
            }
        }
        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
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
                            NotificationAlertsAndTonesPanel(
                                host = host,
                                ioDispatcher = ioDispatcher,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // 1. Pick readable custom content:// URI.
            val chooseToneNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                pendingRequestCode.get() != null
            }

            val firstRequestCode = checkNotNull(pendingRequestCode.getAndSet(null))
            val resultIntent = Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, readableUri)
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    firstRequestCode,
                    ActivityResult(Activity.RESULT_OK, resultIntent),
                )
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM] == readableUri.toString()
            }
            runBlocking { host.awaitPendingToneRotations() }
            assertTrue(openThreads.isNotEmpty())
            assertTrue("All stream checks must run off main thread: $openThreads", openThreads.all { it !== mainThread })
            assertTrue(
                "Expected picker readability check on ioDispatcher thread: $openThreads",
                openThreads.any { it.name == "tone-validation-io-readable" },
            )
            assertEquals(
                readableUri.toString(),
                host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId),
            )
            composeRule.onNodeWithTag("sound_notif_unreadable_tone_notice").assertDoesNotExist()

            // 2. Pick Silent (null EXTRA_RINGTONE_PICKED_URI).
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                pendingRequestCode.get() != null
            }
            val secondRequestCode = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    secondRequestCode,
                    ActivityResult(Activity.RESULT_OK, Intent()),
                )
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM] == Prefs.NOTIFICATION_TONE_SILENT
            }
            runBlocking { host.awaitPendingToneRotations() }
            assertNotNull(host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId))
            assertEquals(
                Prefs.NOTIFICATION_TONE_SILENT,
                host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId),
            )
        } finally {
            val _ = executor.shutdownNow()
            val _ = backingFile.delete()
        }
    }

    @Test
    fun backgroundAndUpdateResolversPreserveExternalMediaStoreUriOnSecurityException() {
        val externalUri = "content://media/external/audio/media/101".toUri()
        val externalPrimaryUri = "content://media/external_primary/audio/media/102".toUri()
        val deletedMediaStoreUri = "content://media/external/audio/media/404".toUri()
        val missingMetadataUri = "content://media/external/audio/media/405".toUri()
        val validUris = setOf(externalUri, externalPrimaryUri)

        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri in validUris) titleCursor("Custom Alert") else null },
            typeHandler = { uri -> if (uri in validUris) "audio/ogg" else null },
        ) { uri ->
            if (uri == deletedMediaStoreUri) {
                throw FileNotFoundException("deleted media store tone")
            } else {
                throw SecurityException("Scoped Storage denies direct open")
            }
        }

        val expectedDefault = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }.getOrNull() ?: Settings.System.DEFAULT_NOTIFICATION_URI

        assertEquals(
            externalUri,
            AndroidBackgroundNotificationPoster.resolveSoundUri(app, externalUri.toString()),
        )
        assertEquals(
            externalPrimaryUri,
            UpdateNotifications.resolveNotificationSoundUri(app, externalPrimaryUri.toString()),
        )
        assertEquals(
            expectedDefault,
            AndroidBackgroundNotificationPoster.resolveSoundUri(app, deletedMediaStoreUri.toString()),
        )
        assertEquals(
            expectedDefault,
            UpdateNotifications.resolveNotificationSoundUri(app, missingMetadataUri.toString()),
        )
    }

    @Test
    fun notificationAlertsPanelSavesExternalMediaStorePickedUriOnSecurityExceptionWithoutErrorNotice() {
        val host = createHost("tone_picker_mediastore_test")
        val pickedMediaStoreUri = "content://media/external/audio/media/202".toUri()
        val openThreads = CopyOnWriteArrayList<Thread>()
        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri == pickedMediaStoreUri) titleCursor("User Custom Tone") else null },
            typeHandler = { uri -> if (uri == pickedMediaStoreUri) "audio/ogg" else null },
        ) {
            val _ = openThreads.add(Thread.currentThread())
            throw SecurityException("Scoped Storage denies direct open without READ_MEDIA_AUDIO")
        }

        val mainThread = Looper.getMainLooper().thread
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "tone-validation-io-mediastore").apply { isDaemon = true }
        }
        val ioDispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()
        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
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
                            NotificationAlertsAndTonesPanel(
                                host = host,
                                ioDispatcher = ioDispatcher,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val chooseToneNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                pendingRequestCode.get() != null
            }

            val requestCode = checkNotNull(pendingRequestCode.get())
            val resultIntent = Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, pickedMediaStoreUri)
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    requestCode,
                    ActivityResult(Activity.RESULT_OK, resultIntent),
                )
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM] == pickedMediaStoreUri.toString()
            }
            runBlocking { host.awaitPendingToneRotations() }

            assertTrue(openThreads.isNotEmpty())
            assertTrue("All stream checks must run off main thread: $openThreads", openThreads.all { it !== mainThread })
            assertTrue(
                "Expected picker readability check on ioDispatcher thread: $openThreads",
                openThreads.any { it.name == "tone-validation-io-mediastore" },
            )
            assertEquals(
                pickedMediaStoreUri.toString(),
                host.prefs.notificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId),
            )
            composeRule.onNodeWithTag("sound_notif_unreadable_tone_notice").assertDoesNotExist()
        } finally {
            val _ = executor.shutdownNow()
        }
    }
}
