package app.linkpoint.viewer

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ViewerDataHostBridge
import app.linkpoint.viewer.data.ViewerDataStringKey
import app.linkpoint.viewer.data.ViewerDataStringResourceProvider
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.world.DefaultWorldLocaleFormatter
import app.linkpoint.viewer.world.WorldHostBridge
import app.linkpoint.viewer.world.WorldStringKey
import app.linkpoint.viewer.world.WorldStringResourceProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class HostBridgesLocalizedContextRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val defaultMediaResources = object : MediaAudioResourceProvider {
        override fun stringResId(key: MediaAudioStringKey): Int = 0

        override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
    }

    @After
    fun tearDown() {
        AppLocaleController.sdkIntOverrideForTest = null
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        Prefs(appContext).appLanguageTag = ""
        MediaAudioHostBridge.install(resourceProvider = defaultMediaResources)
        WorldHostBridge.install(
            performHaptic = { _, _, _ -> },
            localeFormatter = DefaultWorldLocaleFormatter,
            renderBackendPrefsFactory = { null },
            stringProvider = WorldStringResourceProvider { 0 },
        )
        ViewerDataHostBridge.install(
            stringProvider = ViewerDataStringResourceProvider { 0 },
        )
    }

    @Test
    fun allThreeHostBridgesWrapUnwrappedApplicationContextViaLocalizedContextProviderAcrossApi29To32() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(appContext)
        prefs.appLanguageTag = "ja"

        val enCopy = appContext.createConfigurationContext(
            Configuration(appContext.resources.configuration).apply { setLocale(Locale.US) },
        ).getString(android.R.string.copy)
        val jaCopy = appContext.createConfigurationContext(
            Configuration(appContext.resources.configuration).apply { setLocale(Locale.JAPANESE) },
        ).getString(android.R.string.copy)
        assertNotEquals(enCopy, jaCopy)

        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = when (key) {
                    MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING -> android.R.string.copy
                    else -> 0
                }

                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
            wrapLocalizedContext = LocalizedContextProvider::wrap,
        )
        WorldHostBridge.install(
            performHaptic = { _, _, _ -> },
            localeFormatter = DefaultWorldLocaleFormatter,
            renderBackendPrefsFactory = { null },
            stringProvider = WorldStringResourceProvider { key ->
                when (key) {
                    WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED -> android.R.string.copy
                    else -> 0
                }
            },
            wrapLocalizedContext = LocalizedContextProvider::wrap,
        )
        ViewerDataHostBridge.install(
            stringProvider = ViewerDataStringResourceProvider { key ->
                when (key) {
                    ViewerDataStringKey.PICKER_FILE_ERROR_UNABLE_TO_OPEN -> android.R.string.copy
                    else -> 0
                }
            },
            wrapLocalizedContext = LocalizedContextProvider::wrap,
        )

        for (sdkInt in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2) {
            AppLocaleController.sdkIntOverrideForTest = sdkInt

            val wrappedOnce = LocalizedContextProvider.wrap(appContext)
            val wrappedTwice = LocalizedContextProvider.wrap(wrappedOnce)
            assertSame("Expected double wrap to be idempotent on API $sdkInt", wrappedOnce, wrappedTwice)

            assertEquals(
                "MediaAudioHostBridge.getString must wrap on API $sdkInt",
                jaCopy,
                MediaAudioHostBridge.getString(appContext, MediaAudioStringKey.WORLD_SOUND_STREAM_RESOLVING),
            )
            assertEquals(
                "WorldHostBridge.getString must wrap on API $sdkInt",
                jaCopy,
                WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED),
            )
            assertEquals(
                "ViewerDataHostBridge.getString must wrap on API $sdkInt",
                jaCopy,
                ViewerDataHostBridge.getString(appContext, ViewerDataStringKey.PICKER_FILE_ERROR_UNABLE_TO_OPEN),
            )
        }

        // On API 33+, LocalizedContextProvider.wrap must leave the context unchanged for LocaleManager.
        AppLocaleController.sdkIntOverrideForTest = Build.VERSION_CODES.TIRAMISU
        assertSame(appContext, LocalizedContextProvider.wrap(appContext))
    }
}
