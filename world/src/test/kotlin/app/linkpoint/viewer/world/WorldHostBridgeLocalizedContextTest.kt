package app.linkpoint.viewer.world

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class WorldHostBridgeLocalizedContextTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val defaultStringProvider = WorldStringResourceProvider { 0 }

    @After
    fun tearDown() {
        WorldHostBridge.install(
            performHaptic = { _, _, _ -> },
            localeFormatter = DefaultWorldLocaleFormatter,
            renderBackendPrefsFactory = { null },
            stringProvider = defaultStringProvider,
        )
    }

    private fun contextForLocale(base: Context, locale: Locale): Context {
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun getStringWrapsUnwrappedApplicationContextAcrossApi29To32() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val enCopy = contextForLocale(appContext, Locale.US).getString(android.R.string.copy)
        val jaCopy = contextForLocale(appContext, Locale.JAPANESE).getString(android.R.string.copy)
        assertNotEquals(enCopy, jaCopy)

        val originalSdk = Build.VERSION.SDK_INT
        try {
            for (sdkInt in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2) {
                ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdkInt)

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
                    wrapLocalizedContext = { ctx -> contextForLocale(ctx, Locale.JAPANESE) },
                )

                assertEquals(
                    "Expected wrapped Japanese string from WorldHostBridge.getString on API $sdkInt",
                    jaCopy,
                    WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED),
                )
            }
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", originalSdk)
        }
    }

    @Test
    fun wrapLocalizedContextDefaultsToIdentityWhenOmittedInInstall() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        WorldHostBridge.install(
            performHaptic = { _, _, _ -> },
            localeFormatter = DefaultWorldLocaleFormatter,
            renderBackendPrefsFactory = { null },
            stringProvider = defaultStringProvider,
        )
        assertSame(appContext, WorldHostBridge.wrapLocalizedContext(appContext))
    }
}
