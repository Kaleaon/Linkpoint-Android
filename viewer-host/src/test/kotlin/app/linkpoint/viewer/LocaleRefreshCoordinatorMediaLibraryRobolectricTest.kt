package app.linkpoint.viewer

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.ParcelAudioBrowseTree
import app.linkpoint.viewer.audio.ParcelAudioMediaLibraryService
import app.linkpoint.viewer.host.ViewerHostBridge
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class LocaleRefreshCoordinatorMediaLibraryRobolectricTest {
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

    @After
    fun tearDown() {
        LocaleRefreshCoordinator.refreshObserverForTest = null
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
    fun coldStartLocaleRefreshNotifiesAllFourBrowseParentsWithoutInitializingViewerHost() {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", ViewerHostBridge.hostOrNull(app))

        val jaContext = contextForLocale(app, Locale.JAPANESE)
        val controller = Robolectric.buildService(ParcelAudioMediaLibraryService::class.java).create()
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-coordinator-cold-locale-refresh")
        }
        try {
            val service = controller.get()
            val notifiedParents = CopyOnWriteArrayList<String>()
            val notifiedOnMain = CopyOnWriteArrayList<Boolean>()
            service.notifyChildrenChangedCompat = { session, parentId, itemCount ->
                val _ = notifiedOnMain.add(Looper.myLooper() == Looper.getMainLooper())
                val _ = notifiedParents.add(parentId)
                session.notifyChildrenChanged(parentId, itemCount, null)
            }

            val done = CountDownLatch(1)
            val _ = executor.submit {
                LocaleRefreshCoordinator.refresh(jaContext)
                done.countDown()
            }
            assertTrue(done.await(5_000, TimeUnit.MILLISECONDS))
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(
                "Cold-start LocaleRefreshCoordinator.refresh must not initialize ViewerHost",
                ViewerHostBridge.hostOrNull(app),
            )
            assertEquals(ParcelAudioBrowseTree.BROWSABLE_PARENT_IDS, notifiedParents.toList())
            assertTrue(notifiedOnMain.isNotEmpty() && notifiedOnMain.all { it })
        } finally {
            val _ = executor.shutdownNow()
            val _ = controller.destroy()
        }
    }

    @Test
    fun localeRefreshCoordinatorUpdatesPausedSpokenBriefingMetadataWithoutInitializingViewerHost() {
        val app = ApplicationProvider.getApplicationContext<TestViewerHostApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", ViewerHostBridge.hostOrNull(app))

        val jaContext = contextForLocale(app, Locale.JAPANESE)
        val expectedJaTitle = jaContext.getString(android.R.string.copy)
        val briefingState = MutableStateFlow(
            CommuteBriefingBridgeState(
                isActive = true,
                isPlaying = false,
                activeSubtitle = "Unread messages",
            ),
        )
        val briefingController = object : CommuteBriefingHostController {
            override val currentState: CommuteBriefingBridgeState
                get() = briefingState.value

            override val stateFlow: Flow<CommuteBriefingBridgeState>
                get() = briefingState

            override fun availableDigestCount(): Int = 2

            override fun isPrivacyShieldActive(): Boolean = false

            override fun startOrResume(): Boolean = true

            override fun pause() = Unit

            override fun stop() = Unit
        }
        MediaAudioHostBridge.install(
            resourceProvider = frameworkLocalizedResources,
            wrapLocalizedContext = { it },
            getCommuteBriefingController = { briefingController },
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

            LocaleRefreshCoordinator.refresh(jaContext)
            shadowOf(Looper.getMainLooper()).idle()

            assertNull(
                "LocaleRefreshCoordinator.refresh must leave ViewerHost uninitialized on cold start",
                ViewerHostBridge.hostOrNull(app),
            )
            assertEquals(ParcelAudioBrowseTree.BROWSABLE_PARENT_IDS, notifiedParents)
            assertEquals(expectedJaTitle, player.mediaMetadata.title?.toString())
            assertEquals(expectedJaTitle, player.mediaMetadata.displayTitle?.toString())
            assertEquals("Unread messages", player.mediaMetadata.subtitle?.toString())
            assertFalse(player.playWhenReady)
        } finally {
            val _ = controller.destroy()
        }
    }
}
