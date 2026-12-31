package app.linkpoint.viewer.audio

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.mediaaudio.CommuteBriefingBridgeState
import app.linkpoint.viewer.mediaaudio.CommuteBriefingHostController
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class ParcelAudioMediaLibraryServiceLocaleRefreshTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val defaultStubResources = object : MediaAudioResourceProvider {
        override fun stringResId(key: MediaAudioStringKey): Int = 0

        override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
    }

    private val frameworkLocalizedResources = object : MediaAudioResourceProvider {
        override fun stringResId(key: MediaAudioStringKey): Int = when (key) {
            MediaAudioStringKey.AUTO_MEDIA_COMMUTE_BRIEFING -> android.R.string.copy
            else -> 0
        }

        override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
    }

    private class FakeBriefingController(
        initial: CommuteBriefingBridgeState,
    ) : CommuteBriefingHostController {
        val mutableState = MutableStateFlow(initial)

        override val currentState: CommuteBriefingBridgeState
            get() = mutableState.value

        override val stateFlow: Flow<CommuteBriefingBridgeState>
            get() = mutableState

        override fun availableDigestCount(): Int = 1

        override fun isPrivacyShieldActive(): Boolean = false

        override fun startOrResume(): Boolean = true

        override fun pause() = Unit

        override fun stop() = Unit
    }

    @After
    fun tearDown() {
        ParcelAudioMediaLibraryService.activeInstance = null
        MediaAudioHostBridge.install(resourceProvider = defaultStubResources)
    }

    private fun contextForLocale(
        base: Context,
        locale: Locale,
    ): Context {
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun refreshActiveLocaleFromBackgroundThreadNotifiesAllFourParentsOnMainLooper() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-parcel-audio-locale-refresh")
        }
        try {
            val service = controller.get()
            assertSame(service, ParcelAudioMediaLibraryService.activeInstance)

            val notifiedParents = CopyOnWriteArrayList<String>()
            val notifiedOnMain = CopyOnWriteArrayList<Boolean>()
            service.notifyChildrenChangedCompat = { session, parentId, itemCount ->
                val _ = notifiedOnMain.add(Looper.myLooper() == Looper.getMainLooper())
                val _ = notifiedParents.add(parentId)
                session.notifyChildrenChanged(parentId, itemCount, null)
            }

            val invoked = CountDownLatch(1)
            val _ = executor.submit {
                ParcelAudioMediaLibraryService.refreshActiveLocale(appContext)
                invoked.countDown()
            }
            assertTrue(invoked.await(5_000, TimeUnit.MILLISECONDS))
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(
                listOf(
                    ParcelAudioBrowseTree.MEDIA_ID_ROOT,
                    ParcelAudioBrowseTree.MEDIA_ID_CURRENT_PARCEL,
                    ParcelAudioBrowseTree.MEDIA_ID_CUSTOM_STREAM,
                    ParcelAudioBrowseTree.MEDIA_ID_FAVORITES,
                ),
                notifiedParents.toList(),
            )
            assertTrue(notifiedOnMain.isNotEmpty() && notifiedOnMain.all { it })
        } finally {
            val _ = executor.shutdownNow()
            val _ = controller.destroy()
        }
    }

    @Test
    fun refreshActiveLocaleRebuildsActiveAndPausedSpokenBriefingMetadataThroughWrapLocalizedContext() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val enContext = contextForLocale(appContext, Locale.US)
        val jaContext = contextForLocale(appContext, Locale.JAPANESE)
        val esContext = contextForLocale(appContext, Locale.forLanguageTag("es"))
        val expectedEnTitle = enContext.getString(android.R.string.copy)
        val expectedJaTitle = jaContext.getString(android.R.string.copy)
        val expectedEsTitle = esContext.getString(android.R.string.copy)
        assertNotEquals(expectedEnTitle, expectedJaTitle)
        assertNotEquals(expectedJaTitle, expectedEsTitle)

        val briefing = FakeBriefingController(
            CommuteBriefingBridgeState(
                isActive = true,
                isPlaying = true,
                activeSubtitle = "Region digest",
            ),
        )
        val wrappedContexts = CopyOnWriteArrayList<Context>()
        MediaAudioHostBridge.install(
            resourceProvider = frameworkLocalizedResources,
            wrapLocalizedContext = { ctx ->
                val _ = wrappedContexts.add(ctx)
                ctx
            },
            getCommuteBriefingController = { briefing },
        )

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        try {
            val service = controller.get()
            val player = requireNotNull(service.bridgePlayer)
            shadowOf(Looper.getMainLooper()).idle()

            // Active (playing) Spoken Briefing refreshes to Japanese via provided refresh context.
            ParcelAudioMediaLibraryService.refreshActiveLocale(jaContext)
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(wrappedContexts.any { it === jaContext })
            assertEquals(expectedJaTitle, player.mediaMetadata.title?.toString())
            assertEquals(expectedJaTitle, player.mediaMetadata.displayTitle?.toString())
            assertEquals("Region digest", player.mediaMetadata.subtitle?.toString())
            assertTrue(player.playWhenReady)

            // Paused Spoken Briefing refreshes to Spanish without resuming playback.
            briefing.mutableState.value = CommuteBriefingBridgeState(
                isActive = true,
                isPlaying = false,
                activeSubtitle = null,
            )
            ParcelAudioMediaLibraryService.refreshActiveLocale(esContext)
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(wrappedContexts.any { it === esContext })
            assertEquals(expectedEsTitle, player.mediaMetadata.title?.toString())
            assertEquals(expectedEsTitle, player.mediaMetadata.displayTitle?.toString())
            assertEquals(expectedEsTitle, player.mediaMetadata.subtitle?.toString())
            assertFalse(player.playWhenReady)
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun onConfigurationChangedNotifiesAllFourParentsAndRefreshesBriefingMetadata() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val jaConfig = Configuration(appContext.resources.configuration).apply {
            setLocale(Locale.JAPANESE)
        }
        val expectedJaTitle = appContext.createConfigurationContext(jaConfig).getString(android.R.string.copy)

        val briefing = FakeBriefingController(
            CommuteBriefingBridgeState(
                isActive = true,
                isPlaying = false,
                activeSubtitle = "Paused summary",
            ),
        )
        MediaAudioHostBridge.install(
            resourceProvider = frameworkLocalizedResources,
            wrapLocalizedContext = { it },
            getCommuteBriefingController = { briefing },
        )

        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        try {
            val service = controller.get()
            val player = requireNotNull(service.bridgePlayer)
            val notifiedParents = mutableListOf<String>()
            service.notifyChildrenChangedCompat = { session, parentId, itemCount ->
                assertEquals(Looper.getMainLooper(), Looper.myLooper())
                val _ = notifiedParents.add(parentId)
                session.notifyChildrenChanged(parentId, itemCount, null)
            }

            service.onConfigurationChanged(jaConfig)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(ParcelAudioBrowseTree.BROWSABLE_PARENT_IDS, notifiedParents)
            assertEquals(expectedJaTitle, player.mediaMetadata.title?.toString())
            assertEquals("Paused summary", player.mediaMetadata.subtitle?.toString())
            assertFalse(player.playWhenReady)
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun api29To32OnConfigurationChangedAndRefreshActiveLocaleWrapContextBeforeCachingActiveLocale() {
        val originalSdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.S)
        try {
            val appContext = ApplicationProvider.getApplicationContext<Context>()
            val enContext = contextForLocale(appContext, Locale.US)
            val jaContext = contextForLocale(appContext, Locale.JAPANESE)
            val esContext = contextForLocale(appContext, Locale.forLanguageTag("es"))
            val expectedJaTitle = jaContext.getString(android.R.string.copy)
            val expectedEsTitle = esContext.getString(android.R.string.copy)
            assertNotEquals(enContext.getString(android.R.string.copy), expectedJaTitle)
            assertNotEquals(expectedJaTitle, expectedEsTitle)

            var activeWrappedLocale: Locale = Locale.JAPANESE
            val briefing = FakeBriefingController(
                CommuteBriefingBridgeState(
                    isActive = true,
                    isPlaying = false,
                    activeSubtitle = "Paused summary",
                ),
            )
            MediaAudioHostBridge.install(
                resourceProvider = frameworkLocalizedResources,
                wrapLocalizedContext = { ctx -> contextForLocale(ctx, activeWrappedLocale) },
                getCommuteBriefingController = { briefing },
            )

            val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
            try {
                val service = controller.get()
                val player = requireNotNull(service.bridgePlayer)

                // System configuration change carries English system locale, but service must wrap
                // with MediaAudioHostBridge.wrapLocalizedContext and cache Japanese in activeLocaleConfiguration.
                val enDarkModeConfig = Configuration(appContext.resources.configuration).apply {
                    setLocale(Locale.US)
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                }
                service.onConfigurationChanged(enDarkModeConfig)
                shadowOf(Looper.getMainLooper()).idle()

                assertEquals("ja", service.activeLocaleConfiguration?.locales?.get(0)?.language)
                assertEquals(expectedJaTitle, player.mediaMetadata.title?.toString())

                // refreshActiveLocale with an unwrapped English context must also wrap and cache Spanish.
                activeWrappedLocale = Locale.forLanguageTag("es")
                ParcelAudioMediaLibraryService.refreshActiveLocale(enContext)
                shadowOf(Looper.getMainLooper()).idle()

                assertEquals("es", service.activeLocaleConfiguration?.locales?.get(0)?.language)
                assertEquals(expectedEsTitle, player.mediaMetadata.title?.toString())
            } finally {
                val _ = controller.destroy()
            }
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", originalSdk)
        }
    }

    @Test
    fun onDestroyClearsActiveInstanceAndSkipsQueuedOrSubsequentLocaleRefreshes() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-parcel-audio-destroy-race")
        }
        try {
            val service = controller.get()
            assertNotNull(ParcelAudioMediaLibraryService.activeInstance)
            val notificationCount = AtomicInteger(0)
            service.notifyChildrenChangedCompat = { session, parentId, itemCount ->
                val _ = notificationCount.incrementAndGet()
                session.notifyChildrenChanged(parentId, itemCount, null)
            }

            // Enqueue a refresh from a background thread while the main looper is paused,
            // then destroy the service before draining the main looper.
            val posted = CountDownLatch(1)
            val _ = executor.submit {
                ParcelAudioMediaLibraryService.refreshActiveLocale(appContext)
                posted.countDown()
            }
            assertTrue(posted.await(5_000, TimeUnit.MILLISECONDS))

            val _ = controller.destroy()
            assertNull(ParcelAudioMediaLibraryService.activeInstance)

            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, notificationCount.get())

            // Calling refreshActiveLocale after destroy must remain a safe no-op.
            ParcelAudioMediaLibraryService.refreshActiveLocale(appContext)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, notificationCount.get())
        } finally {
            val _ = executor.shutdownNow()
        }
    }
}
