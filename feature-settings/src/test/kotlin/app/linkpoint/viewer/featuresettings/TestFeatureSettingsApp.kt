package app.linkpoint.viewer.featuresettings

import android.app.Application
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults

class TestFeatureSettingsApp : Application() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
        ViewerResourceBridge.install(
            isKnownPaletteKey = { key -> key == Palettes.MATERIAL_YOU_KEY || Palettes.ALL.any { it.key == key } },
        )
    }
}
