package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import java.util.WeakHashMap

private val liveBuildStudioSwatchRegistries = WeakHashMap<ViewerHost, BuildStudioSwatchSessionRegistry>()

fun ViewerHost.liveBuildStudioSwatches(): BuildStudioMaterialSwatchSession {
    val registry = synchronized(liveBuildStudioSwatchRegistries) {
        liveBuildStudioSwatchRegistries.getOrPut(this) { BuildStudioSwatchSessionRegistry() }
    }
    return registry.bind(
        activeDirectReplySessionScope().takeIf {
            session.state.value == ConnectionState.CONNECTED && session.selfId != null
        },
    )
}
