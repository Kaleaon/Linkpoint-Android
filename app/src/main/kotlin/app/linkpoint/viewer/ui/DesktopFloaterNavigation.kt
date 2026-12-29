package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel

internal fun navigateForDesktopFloater(
    floaterId: String,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
) {
    when (floaterId) {
        "chat" -> onSelectDestination(NavDestination.CHAT)

        "radar" -> onSelectDestination(NavDestination.RADAR)

        "map" -> onSelectDestination(NavDestination.MAP)

        "parcel" -> onSelectDestination(NavDestination.PARCEL)

        "objects" -> onSelectDestination(NavDestination.OBJECTS)

        "friends" -> onSelectDestination(NavDestination.FRIENDS)

        "inventory" -> onSelectDestination(NavDestination.INVENTORY)

        "outfits" -> onSelectDestination(NavDestination.OUTFITS)

        "transactions" -> onSelectDestination(NavDestination.TRANSACTIONS)

        "mute_list" -> onSelectDestination(NavDestination.MUTE_LIST)

        "profile" -> host.openOwnProfile()

        "voice" -> host.openVoiceCallUi()

        "teleport" -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PLACES")
        }

        "groups" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "notices" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "search" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "GRID_SEARCH")
        }

        "settings" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "SETTINGS")
        }

        "cache" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "CACHE")
        }

        "diagnostics" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "DIAGNOSTICS")
        }

        "offline_grid", "grid_console" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "LOCAL_GRID")
        }
    }
}

internal fun openDesktopFloaterInWorkspace(
    floaterId: String,
    host: ViewerHost,
    onPinWorldDestination: () -> Unit,
) {
    onPinWorldDestination()
    val panel = host.layoutState.value.panels[floaterId]
    when {
        panel == null || !panel.open -> host.floatLayoutPanel(floaterId)
        panel.minimised -> host.unminimiseLayoutPanel(floaterId)
        else -> host.focusLayoutPanel(floaterId)
    }
}

internal fun toggleDesktopFloaterInWorkspace(
    floaterId: String,
    host: ViewerHost,
    isDesktopFloatersMode: Boolean,
    onPinWorldDestination: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
) {
    if (isDesktopFloatersMode) {
        onPinWorldDestination()
        val panel = host.layoutState.value.panels[floaterId]
        val panelDef = LpLayoutModel.def(floaterId)
        when {
            panel == null || !panel.open || panel.minimised -> host.floatLayoutPanel(floaterId)
            panelDef?.canClose == true -> host.closeLayoutPanel(floaterId)
            panelDef?.canMinimise == true -> host.minimiseLayoutPanel(floaterId)
        }
        return
    }
    val updated = host.layoutPackController.updateState { current ->
        val panel = current.panels[floaterId]
        val panelDef = LpLayoutModel.def(floaterId)
        when {
            panel == null || !panel.open -> LpLayoutModel.openPanel(current, floaterId)
            panel.minimised -> LpLayoutModel.openPanel(current, floaterId)
            panelDef?.canClose == true -> LpLayoutModel.closePanel(current, floaterId)
            panelDef?.canMinimise == true -> LpLayoutModel.minimisePanel(current, floaterId)
            else -> current
        }
    }
    val nextPanel = updated.panels[floaterId]
    if (nextPanel != null && nextPanel.open && !nextPanel.minimised) {
        host.focusLayoutPanel(floaterId)
        navigateForDesktopFloater(
            floaterId = floaterId,
            host = host,
            onSelectDestination = onSelectDestination,
        )
    }
}

internal fun clickDesktopFloaterPillInWorkspace(
    floaterId: String,
    host: ViewerHost,
    isDesktopFloatersMode: Boolean,
    onPinWorldDestination: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
) {
    val topFocusedId = resolveFocusedDesktopFloaterId(host.layoutState.value)
    if (isDesktopFloatersMode) {
        onPinWorldDestination()
        val panel = host.layoutState.value.panels[floaterId]
        when {
            panel == null || !panel.open -> {
                host.floatLayoutPanel(floaterId)
                if (LpLayoutModel.isInventoryPanelId(floaterId)) {
                    host.inventoryPaneCoordinator.markFocused(floaterId)
                }
            }

            panel.minimised -> {
                host.unminimiseLayoutPanel(floaterId)
                if (LpLayoutModel.isInventoryPanelId(floaterId)) {
                    host.inventoryPaneCoordinator.markFocused(floaterId)
                }
            }

            topFocusedId == floaterId -> host.minimiseLayoutPanel(floaterId)

            else -> {
                host.focusLayoutPanel(floaterId)
                if (LpLayoutModel.isInventoryPanelId(floaterId)) {
                    host.inventoryPaneCoordinator.markFocused(floaterId)
                }
            }
        }
        return
    }
    val updated = host.layoutPackController.updateState { current ->
        val panel = current.panels[floaterId]
        when {
            panel == null || !panel.open -> LpLayoutModel.openPanel(current, floaterId)
            panel.minimised -> LpLayoutModel.openPanel(current, floaterId)
            topFocusedId == floaterId -> LpLayoutModel.minimisePanel(current, floaterId)
            else -> current
        }
    }
    val nextPanel = updated.panels[floaterId]
    if (nextPanel != null && nextPanel.open && !nextPanel.minimised) {
        host.focusLayoutPanel(floaterId)
        if (LpLayoutModel.isInventoryPanelId(floaterId)) {
            host.inventoryPaneCoordinator.markFocused(floaterId)
        }
        navigateForDesktopFloater(
            floaterId = floaterId,
            host = host,
            onSelectDestination = onSelectDestination,
        )
    }
}

internal fun shouldAnimateDesktopSilkWaveBackdrop(
    glassEffectsEnabled: Boolean,
    selectedDestination: NavDestination,
): Boolean = glassEffectsEnabled && selectedDestination != NavDestination.WORLD
