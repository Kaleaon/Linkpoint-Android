package app.linkpoint.viewer.audio

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.media.AudioManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.TrackJournalStore
import app.linkpoint.viewer.data.customMusicUrl
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.Locale

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class MediaAudioHostBridgeAndParcelAudioLocaleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val defaultStubResources = object : MediaAudioResourceProvider {
        override fun stringResId(key: MediaAudioStringKey): Int = 0

        override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestRingtoneFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonRingtoneFocus(token: Long) = Unit

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private class LocaleTaggedContext(
        base: Context,
        private val tag: String,
    ) : ContextWrapper(base) {
        @Suppress("DEPRECATION")
        private val customResources = object : Resources(
            base.resources.assets,
            base.resources.displayMetrics,
            base.resources.configuration,
        ) {
            override fun getString(id: Int): String = when (id) {
                RES_UNSUPPORTED_URL -> "[$tag] unsupported-url"
                RES_DEFAULT_TITLE -> "[$tag] default-title"
                else -> super.getString(id)
            }

            override fun getString(id: Int, vararg formatArgs: Any?): String = when (id) {
                RES_FILTER_BLOCKED -> "[$tag] blocked:${formatArgs.firstOrNull()}"
                RES_FILTER_PENDING -> "[$tag] pending:${formatArgs.firstOrNull()}"
                else -> super.getString(id, *formatArgs)
            }

            override fun getQuantityString(id: Int, quantity: Int): String = when (id) {
                RES_BRIEFING_PLURAL -> "[$tag] briefings:$quantity"
                else -> super.getQuantityString(id, quantity)
            }

            override fun getQuantityString(id: Int, quantity: Int, vararg formatArgs: Any?): String = when (id) {
                RES_BRIEFING_PLURAL -> "[$tag] briefings:${formatArgs.firstOrNull()}:$quantity"
                else -> super.getQuantityString(id, quantity, *formatArgs)
            }
        }

        override fun getResources(): Resources = customResources
    }

    @After
    fun tearDown() {
        MediaAudioHostBridge.install(resourceProvider = defaultStubResources)
    }

    private fun contextForLocale(base: Context, locale: Locale): Context {
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun getStringAndGetQuantityStringWrapUnwrappedApplicationContextAcrossApi29To32() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val enCopy = contextForLocale(appContext, Locale.US).getString(android.R.string.copy)
        val jaCopy = contextForLocale(appContext, Locale.JAPANESE).getString(android.R.string.copy)
        assertNotEquals(enCopy, jaCopy)

        val originalSdk = Build.VERSION.SDK_INT
        try {
            for (sdkInt in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2) {
                ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdkInt)

                MediaAudioHostBridge.install(
                    resourceProvider = object : MediaAudioResourceProvider {
                        override fun stringResId(key: MediaAudioStringKey): Int = when (key) {
                            MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING -> android.R.string.copy
                            else -> 0
                        }

                        override fun pluralsResId(key: MediaAudioPluralsKey): Int = when (key) {
                            MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY -> RES_BRIEFING_PLURAL
                            else -> 0
                        }
                    },
                    wrapLocalizedContext = { ctx ->
                        LocaleTaggedContext(contextForLocale(ctx, Locale.JAPANESE), "ja-api$sdkInt")
                    },
                )

                assertEquals(
                    "Expected wrapped Japanese string on API $sdkInt",
                    jaCopy,
                    MediaAudioHostBridge.getString(appContext, MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING),
                )
                assertEquals(
                    "Expected wrapped Japanese plural without args on API $sdkInt",
                    "[ja-api$sdkInt] briefings:3",
                    MediaAudioHostBridge.getQuantityString(
                        appContext,
                        MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY,
                        3,
                    ),
                )
                assertEquals(
                    "Expected wrapped Japanese plural with args on API $sdkInt",
                    "[ja-api$sdkInt] briefings:3:3",
                    MediaAudioHostBridge.getQuantityString(
                        appContext,
                        MediaAudioPluralsKey.AUTO_MEDIA_COMMUTE_BRIEFING_READY,
                        3,
                        3,
                    ),
                )
            }
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", originalSdk)
        }
    }

    @Test
    fun wrapLocalizedContextDefaultsToSafeIdentityFallback() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        MediaAudioHostBridge.install(resourceProvider = defaultStubResources)
        assertSame(appContext, MediaAudioHostBridge.wrapLocalizedContext(appContext))
    }

    @Test
    fun parcelAudioPlayerRefreshLocaleRelocalizesBlockedPendingAndActiveStreamMessagesOnApi31() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val originalSdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.S)

        var activeTag = "en"
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = when (key) {
                    MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS -> RES_FILTER_BLOCKED
                    MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS -> RES_FILTER_PENDING
                    MediaAudioStringKey.WORLD_SOUND_STREAM_UNSUPPORTED_URL -> RES_UNSUPPORTED_URL
                    MediaAudioStringKey.MEDIA_DEFAULT_TITLE -> RES_DEFAULT_TITLE
                    else -> 0
                }

                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
            wrapLocalizedContext = { ctx -> LocaleTaggedContext(ctx, activeTag) },
        )

        val prefs = Prefs(appContext)
        prefs.customMusicUrl = ""
        val mainScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val settings = MutableStateFlow(AudioSettings(mediaFilterEnabled = true))
        val dataSaverActive = MutableStateFlow(false)
        val appInForeground = MutableStateFlow(true)
        val sleepTimerActive = MutableStateFlow(false)
        val domainFilter = MediaDomainFilterStore(
            MediaFilterRules(blockedDomains = listOf("blocked.example.com")),
        )
        val mediaPlayerFactory = MediaPlayerFactory(
            deviceTierProvider = { DeviceTier.STANDARD },
            memoryBudgetProvider = {
                MemoryBudgetProfile.forDevice(512L * 1024L * 1024L, 6L * 1024L * 1024L * 1024L)
            },
            registry = ActiveExoPlayerRegistry(),
        )
        val player = ParcelAudioPlayer(
            context = appContext,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = settings,
            audioFocusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge()),
            dataSaverActive = dataSaverActive,
            mediaPlayerFactory = mediaPlayerFactory,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher,
            streamLibraryStore = StreamLibraryStore(File(tempFolder.root, "stream_library.json")),
            trackJournalStore = TrackJournalStore(File(tempFolder.root, "track_journal")),
            sleepTimerActive = sleepTimerActive,
            appInForeground = appInForeground,
            mediaDomainFilter = domainFilter,
        )

        fun flushAll() {
            mainScheduler.advanceUntilIdle()
            ioScheduler.advanceUntilIdle()
            mainScheduler.advanceUntilIdle()
        }

        try {
            @Suppress("UNCHECKED_CAST")
            (ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(session) as MutableStateFlow<ConnectionState>)
                .value = ConnectionState.CONNECTED
            @Suppress("UNCHECKED_CAST")
            (ViewerSession::class.java.getDeclaredField("_parcel").apply { isAccessible = true }.get(session) as MutableStateFlow<ParcelInfo?>)
                .value = ParcelInfo(
                localId = 1,
                name = "Test Parcel",
                description = "",
                areaSqm = 512,
                ownerId = null,
                maxPrims = 100,
                totalPrims = 10,
                musicUrl = "https://blocked.example.com/music.mp3",
                mediaUrl = "",
            )
            @Suppress("UNCHECKED_CAST")
            (ViewerSession::class.java.getDeclaredField("_parcelMedia").apply { isAccessible = true }.get(session) as MutableStateFlow<ParcelMedia?>)
                .value = ParcelMedia(
                url = "https://pending.example.com/media.mp3",
                mediaId = null,
                autoScale = false,
                type = "audio/mpeg",
                description = "",
                width = 0,
                height = 0,
                loop = false,
            )
            flushAll()
            player.toggleMediaPlayback()
            flushAll()

            assertEquals("[en] blocked:blocked.example.com", player.state.value.musicMessage)
            assertEquals("[en] pending:pending.example.com", player.state.value.mediaMessage)
            assertEquals("[en] default-title", player.resolveFallbackTitle())

            // Switch app locale to Japanese and refresh with default unwrapped appContext.
            activeTag = "ja"
            player.refreshLocale()
            flushAll()

            assertEquals("[ja] blocked:blocked.example.com", player.state.value.musicMessage)
            assertEquals("[ja] pending:pending.example.com", player.state.value.mediaMessage)
            assertEquals("[ja] default-title", player.resolveFallbackTitle())

            // Now trigger an active StreamPlayer error message (unsupported URL via custom stream)
            // and verify refreshLocale re-localizes the StreamPlayer message to Spanish.
            player.setCustomMusicUrl("ftp://unsupported.example.com/stream.mp3")
            flushAll()
            assertEquals("[ja] unsupported-url", player.state.value.musicMessage)

            activeTag = "es"
            player.refreshLocale()
            flushAll()

            assertEquals("[es] unsupported-url", player.state.value.musicMessage)
            assertEquals("[es] pending:pending.example.com", player.state.value.mediaMessage)
            assertEquals("[es] default-title", player.resolveFallbackTitle())
        } finally {
            player.release()
            scope.cancel()
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", originalSdk)
        }
    }

    private companion object {
        const val RES_FILTER_BLOCKED = 0x7f0f1001
        const val RES_FILTER_PENDING = 0x7f0f1002
        const val RES_UNSUPPORTED_URL = 0x7f0f1003
        const val RES_DEFAULT_TITLE = 0x7f0f1004
        const val RES_BRIEFING_PLURAL = 0x7f0f2001
    }
}
