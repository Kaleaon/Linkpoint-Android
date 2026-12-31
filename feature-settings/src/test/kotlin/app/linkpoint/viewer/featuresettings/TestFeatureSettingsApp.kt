package app.linkpoint.viewer.featuresettings

import android.app.Application
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import java.util.Locale
import app.linkpoint.feature.settings.R as SettingsR

class TestFeatureSettingsApp : Application() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
        val stringClasses: List<Class<*>> = listOf(
            SettingsR.string::class.java,
            app.linkpoint.viewer.host.R.string::class.java,
            app.linkpoint.viewer.uicomponents.R.string::class.java,
            app.linkpoint.viewer.theme.R.string::class.java,
            app.linkpoint.viewer.uistate.R.string::class.java,
        )
        val pluralClasses: List<Class<*>> = listOf(
            SettingsR.plurals::class.java,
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
}
