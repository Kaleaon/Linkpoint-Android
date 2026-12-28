package app.linkpoint.viewer

import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ignoreFovZoomForLods
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.WeakHashMap

/**
 * Reactive state holder for FOV-based mesh LOD scaling preferences (`IgnoreFOVZoomForLODs`),
 * extracted from [ViewerHost] to avoid growing the main host file.
 */
class ViewerHostLodSettings(
    private val prefs: Prefs,
) {
    /** Mirrors Second Life's `IgnoreFOVZoomForLODs` (default `false`). */
    val ignoreFovZoomForLods = MutableStateFlow(prefs.ignoreFovZoomForLods)

    fun setIgnoreFovZoomForLods(ignore: Boolean) {
        prefs.ignoreFovZoomForLods = ignore
        ignoreFovZoomForLods.value = ignore
    }
}

private val lodSettingsByHost = WeakHashMap<ViewerHost, ViewerHostLodSettings>()

val ViewerHost.lodSettings: ViewerHostLodSettings
    get() = synchronized(lodSettingsByHost) {
        lodSettingsByHost.getOrPut(this) { ViewerHostLodSettings(prefs) }
    }

val ViewerHost.ignoreFovZoomForLods: MutableStateFlow<Boolean>
    get() = lodSettings.ignoreFovZoomForLods

fun ViewerHost.setIgnoreFovZoomForLods(ignore: Boolean) {
    lodSettings.setIgnoreFovZoomForLods(ignore)
}
