package app.linkpoint.viewer

import android.app.Application
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.viewer.data.ExplorationPassportStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Exploration Passport and contiguous World Map route state exposed by [ViewerHost].
 */
interface ViewerHostExplorationDomain {
    val explorationPassportStore: ExplorationPassportStore
    val activeContiguousRoute: StateFlow<ContiguousRoute?>
    fun setActiveContiguousRoute(route: ContiguousRoute?)
    fun clearActiveContiguousRoute()
}

internal class ViewerHostExplorationDomainImpl(
    app: Application,
) : ViewerHostExplorationDomain {
    override val explorationPassportStore: ExplorationPassportStore = ExplorationPassportStore(
        rootDir = File(app.filesDir, ExplorationPassportStore.DIRECTORY_NAME),
    )

    private val _activeContiguousRoute = MutableStateFlow<ContiguousRoute?>(null)

    override val activeContiguousRoute: StateFlow<ContiguousRoute?> = _activeContiguousRoute.asStateFlow()

    override fun setActiveContiguousRoute(route: ContiguousRoute?) {
        _activeContiguousRoute.value = route
    }

    override fun clearActiveContiguousRoute() {
        _activeContiguousRoute.value = null
    }
}
