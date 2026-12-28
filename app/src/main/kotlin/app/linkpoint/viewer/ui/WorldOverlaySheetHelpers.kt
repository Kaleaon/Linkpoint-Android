package app.linkpoint.viewer.ui

internal fun openHudLayoutSettingsFromWornHudSheet(
    setHudMenuOpen: (Boolean) -> Unit,
    clearSelectedPick: () -> Unit,
    setCamControlsExpanded: (Boolean) -> Unit,
    setHudEditLayoutMode: (Boolean) -> Unit,
    setActiveTool: (ActiveWorldTool) -> Unit,
    onOpenHudLayoutSettings: () -> Unit,
) {
    setHudMenuOpen(false)
    clearSelectedPick()
    setCamControlsExpanded(false)
    setHudEditLayoutMode(false)
    setActiveTool(ActiveWorldTool.NONE)
    onOpenHudLayoutSettings()
}
