package app.linkpoint.viewer.hostui

import android.app.Application
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.RenderBackendProbe
import java.util.Locale

/**
 * Robolectric test [Application] for `:viewer-host-ui` unit tests.
 */
class TestViewerHostUiApp : Application() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
        val stringClasses = listOf(
            app.linkpoint.viewer.host.R.string::class.java,
            app.linkpoint.viewer.uicomponents.R.string::class.java,
            app.linkpoint.viewer.theme.R.string::class.java,
            app.linkpoint.viewer.uistate.R.string::class.java,
        )
        val pluralClasses: List<Class<*>> = listOf(
            app.linkpoint.viewer.host.R.plurals::class.java,
            app.linkpoint.viewer.uicomponents.R.plurals::class.java,
            app.linkpoint.viewer.uistate.R.plurals::class.java,
        )
        val stringByName = buildMap<String, Int> {
            for (cls in stringClasses) {
                for (field in cls.fields) {
                    if (field.type == Int::class.javaPrimitiveType) {
                        putIfAbsent(field.name, field.getInt(null))
                    }
                }
            }
        }
        val pluralByName = buildMap<String, Int> {
            for (cls in pluralClasses) {
                for (field in cls.fields) {
                    if (field.type == Int::class.javaPrimitiveType) {
                        putIfAbsent(field.name, field.getInt(null))
                    }
                }
            }
        }
        ViewerResourceBridge.install(
            stringProvider = ViewerHostStringResourceProvider { key ->
                stringByName[key.name.lowercase(Locale.ROOT)] ?: 0
            },
            pluralProvider = ViewerHostPluralResourceProvider { key ->
                pluralByName[key.name.lowercase(Locale.ROOT)] ?: 0
            },
            isKnownPaletteKey = { key -> key == Palettes.MATERIAL_YOU_KEY || Palettes.ALL.any { it.key == key } },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name -> stringByName[name] ?: 0 },
            pluralProvider = { name -> pluralByName[name] ?: 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    override fun onTerminate() {
        runBestEffortTeardown { RenderBackendProbe.resetGpuRendererCacheForTests() }
        runBestEffortTeardown { VoiceCallNotifications.clearTrackedNotificationsForTest() }
        runBestEffortTeardown { MobileMaterialCompiler.resetForTests() }
        runBestEffortTeardown { NativeJ2kDecoder.resetTelemetry() }
        runBestEffortTeardown { TestResetRegistry.drain() }
        super.onTerminate()
    }

    private inline fun runBestEffortTeardown(action: () -> Unit) {
        try {
            action()
        } catch (_: Throwable) {
            // Best-effort cleanup during Robolectric teardown.
        }
    }
}
