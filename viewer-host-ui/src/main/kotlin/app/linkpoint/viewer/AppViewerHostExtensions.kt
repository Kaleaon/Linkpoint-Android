package app.linkpoint.viewer

import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.ui.toUserFacingError
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.WeakHashMap

private val layoutPackFlows = WeakHashMap<ViewerHost, StateFlow<LayoutPack>>()
private val offlineBuildStudios = WeakHashMap<ViewerHost, OfflineBuildStudioController>()

/** `:app`-owned [LayoutPack] projection of [ViewerHost.layout]. */
val ViewerHost.activeLayoutPack: StateFlow<LayoutPack>
    get() = synchronized(layoutPackFlows) {
        layoutPackFlows.getOrPut(this) {
            layout
                .map(LayoutPacks::byKey)
                .stateIn(scope, SharingStarted.Eagerly, LayoutPacks.byKey(layout.value))
        }
    }

/** `:app`-owned [OfflineBuildStudioController] bound lazily to [ViewerHost]. */
val ViewerHost.offlineBuildStudio: OfflineBuildStudioController
    get() = synchronized(offlineBuildStudios) {
        offlineBuildStudios.getOrPut(this) {
            OfflineBuildStudioController(
                filesDir = app.filesDir,
                studioLocalAssetStore = studioLocalAssetStore,
                tierDefaultsProvider = { prefs.deviceTierDefaults },
                scope = scope,
                formatError = { err ->
                    err.toUserFacingError(app, logTag = "OfflineBuildStudio")
                },
            )
        }
    }

fun ViewerHost.flushOfflineBuildStudioIfInitialized() {
    val controller = synchronized(offlineBuildStudios) { offlineBuildStudios[this] }
    controller?.flushPendingAutosave()
}
