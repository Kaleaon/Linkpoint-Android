package app.linkpoint.viewer.featuresettings

import android.app.Application
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import app.linkpoint.viewer.world.ViewerContractStringBridge
import app.linkpoint.viewer.world.ViewerContractStringResourceProvider
import app.linkpoint.viewer.world.WorldHostBridge
import app.linkpoint.viewer.world.WorldLocaleFormatter
import app.linkpoint.viewer.world.WorldStringResourceProvider
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

class TestFeatureSettingsApp : Application() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
    }
    override fun onCreate() {
        super.onCreate()
        if (!ViewerResourceBridge.isInstalled) {
            ViewerResourceBridge.install(
                stringProvider = { key ->
                    val id = resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", packageName)
                    if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
                },
                pluralProvider = { 0 },
                drawableProvider = { 0 },
                mipmapProvider = { 0 },
            )
        }
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = resources.getIdentifier(name, "string", packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
            pluralProvider = { name -> resources.getIdentifier(name, "plurals", packageName) },
            drawableProvider = { name -> resources.getIdentifier(name, "drawable", packageName) },
            mipmapProvider = { name -> resources.getIdentifier(name, "mipmap", packageName) },
        )
        ViewerContractStringBridge.install(
            stringProvider = ViewerContractStringResourceProvider { key ->
                val id = resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
        )
        WorldHostBridge.install(
            performHaptic = { _, _, _ -> },
            localeFormatter =
            object : WorldLocaleFormatter {
                override fun formatDecimal(
                    value: Float,
                    decimals: Int,
                    locale: Locale,
                ): String = String.format(locale, "%.${decimals}f", value)

                override fun formatMeters(
                    meters: Float,
                    locale: Locale,
                ): String = "${meters.toInt()} m"

                override fun format(
                    pattern: String,
                    vararg args: Any?,
                    locale: Locale,
                ): String = String.format(locale, pattern, *args)
            },
            renderBackendPrefsFactory = { null },
            stringProvider = WorldStringResourceProvider { key ->
                val id = resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", packageName)
                if (id != 0) id else FeatureSettingsR.string.theme_studio_sheet_title
            },
        )
    }
}
