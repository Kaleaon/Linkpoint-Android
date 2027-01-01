package app.linkpoint.viewer.featuresettings

import android.app.Application
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

class TestFeatureSettingsApp : Application() {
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
    }
}
