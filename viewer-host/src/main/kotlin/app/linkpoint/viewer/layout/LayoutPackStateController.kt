package app.linkpoint.viewer.layout

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-Kotlin state coordinator connecting [LpLayoutPackSwitcher] with a persisted
 * namespaced property store (e.g. `Prefs.layoutPackOverrides`).
 *
 * Keeps per-pack panel visibility, dock slots, and Zen state synchronized across pack
 * switches and app restarts using [LpLayoutPackSwitcher.loadForPack],
 * [LpLayoutPackSwitcher.switchPack], and [LpLayoutPackSwitcher.mergeSave].
 */
class LayoutPackStateController(
    initialPackKey: String,
    initialPaletteKey: String,
    private val loadOverrides: () -> Map<String, String>,
    private val saveOverrides: (Map<String, String>) -> Unit,
    private val switcher: LpLayoutPackSwitcher = LpLayoutPackSwitcher,
    initialViewport: LpViewport = DEFAULT_PHONE_VIEWPORT,
) {
    private val lock = Any()

    private val _layoutState = MutableStateFlow(
        switcher.loadForPack(
            stored = loadOverrides(),
            packKey = initialPackKey,
            viewport = initialViewport,
            currentPaletteKey = initialPaletteKey,
        ),
    )

    /** Live [LpLayoutState] for the currently active layout pack. */
    val layoutState: StateFlow<LpLayoutState> = _layoutState.asStateFlow()

    private val _shadedPanels = MutableStateFlow<Set<String>>(emptySet())

    /** Set of panel IDs currently rolled up (shaded) to their header bar in desktop floaters mode. */
    val shadedPanels: StateFlow<Set<String>> = _shadedPanels.asStateFlow()

    /**
     * Switches to [requestedKey] via [LpLayoutPackSwitcher.switchPack], first merging
     * current pack edits into the store and then persisting the target pack's merged state.
     */
    fun switchPack(
        requestedKey: String,
        paletteKey: String = _layoutState.value.paletteKey,
    ): LpLayoutPackSwitcher.SwitchOutcome = synchronized(lock) {
        val current = _layoutState.value
        val storedWithCurrent = switcher.mergeSave(loadOverrides(), current)
        val outcome = switcher.switchPack(
            current = current,
            requestedKey = requestedKey,
            stored = storedWithCurrent,
            viewport = current.viewport,
            paletteKey = paletteKey,
        )
        val persisted = switcher.mergeSave(storedWithCurrent, outcome.state)
        saveOverrides(persisted)
        _layoutState.value = outcome.state
        outcome
    }

    /**
     * Applies [transform] to the active [LpLayoutState] and persists the result via
     * [LpLayoutPackSwitcher.mergeSave] without clobbering other packs' stored overrides.
     */
    fun updateState(transform: (LpLayoutState) -> LpLayoutState): LpLayoutState = synchronized(lock) {
        val current = _layoutState.value
        val updated = transform(current)
        if (updated != current) {
            val persisted = switcher.mergeSave(loadOverrides(), updated)
            saveOverrides(persisted)
            _layoutState.value = updated
        }
        updated
    }

    /**
     * Updates the live container [viewport] (in dp) and re-clamps all open floating rectangles
     * inside the new bounds via [LpLayoutModel.clampFloatRect]. Persists only when floating
     * rectangles actually change.
     */
    fun updateViewport(viewport: LpViewport): LpLayoutState = synchronized(lock) {
        val normalized = LpViewport(viewport.width, viewport.height)
        val current = _layoutState.value
        if (current.viewport == normalized) return@synchronized current
        var rectsChanged = false
        val reclampedPanels = current.panels.mapValues { (_, panelState) ->
            val rect = panelState.floatRectDp
            if (panelState.open && panelState.slot == LpDockSlot.FLOATING && rect != null) {
                val clamped = enforceFloaterRect(rect, normalized)
                if (clamped != rect) {
                    rectsChanged = true
                    panelState.copy(
                        widthDp = clamped.widthDp,
                        heightDp = clamped.heightDp,
                        floatRectDp = clamped,
                    )
                } else {
                    panelState
                }
            } else {
                panelState
            }
        }
        val updated = current.copy(viewport = normalized, panels = reclampedPanels)
        if (rectsChanged) {
            val persisted = switcher.mergeSave(loadOverrides(), updated)
            saveOverrides(persisted)
        }
        _layoutState.value = updated
        updated
    }

    /**
     * Floats [panelId] at [rect] (or its existing/default cascaded floating rectangle when null),
     * enforcing minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP]) and
     * clamping within the live viewport via [LpLayoutModel.clampFloatRect]. Also raises the panel
     * to the top of the z-order stack when newly floated or opened.
     */
    fun floatPanel(panelId: String, rect: LpRect? = null): LpLayoutState = updateState { state ->
        val panelDef = LpLayoutModel.def(panelId) ?: return@updateState state
        if (!panelDef.canFloat || panelDef.id == "world_3d") return@updateState state
        val current = state.panels[panelId] ?: return@updateState state
        val targetRect = rect ?: current.floatRectDp ?: current.prevFloatRectDp ?: defaultCascadedFloatRect(
            state = state,
            panelId = panelId,
        )
        val clamped = enforceFloaterRect(targetRect, state.viewport)
        val floated = LpLayoutModel.floatPanel(state, panelId, clamped)
        val unminimised = if (floated.panels[panelId]?.minimised == true) {
            LpLayoutModel.unminimisePanel(floated, panelId)
        } else {
            floated
        }
        raisePanelStackIndex(unminimised, panelId)
    }

    /**
     * Raises [panelId] strictly above all other open panels in z-order (`stackIndex`).
     */
    fun focusPanel(panelId: String): LpLayoutState = updateState { state ->
        val current = state.panels[panelId] ?: return@updateState state
        if (!current.open || panelId == "world_3d") return@updateState state
        raisePanelStackIndex(state, panelId)
    }

    /** Minimises [panelId] while keeping its floating rectangle saved for restoration. */
    fun minimisePanel(panelId: String): LpLayoutState = updateState { state ->
        LpLayoutModel.minimisePanel(state, panelId)
    }

    /** Restores a minimised [panelId] to its saved floating rectangle and raises it to the front. */
    fun unminimisePanel(panelId: String): LpLayoutState = updateState { state ->
        val restored = LpLayoutModel.unminimisePanel(state, panelId)
        raisePanelStackIndex(restored, panelId)
    }

    /** Closes [panelId] via [LpLayoutModel.closePanel] and clears any transient shade state. */
    fun closePanel(panelId: String): LpLayoutState {
        val updated = updateState { state -> LpLayoutModel.closePanel(state, panelId) }
        if (updated.panels[panelId]?.open == false) {
            synchronized(lock) {
                _shadedPanels.value = _shadedPanels.value - panelId
            }
        }
        return updated
    }

    /** Docks [panelId] into [slot] via [LpLayoutModel.dockPanel] and clears any transient shade state. */
    fun dockPanel(panelId: String, slot: LpDockSlot): LpLayoutState {
        val updated = updateState { state -> LpLayoutModel.dockPanel(state, panelId, slot) }
        synchronized(lock) {
            _shadedPanels.value = _shadedPanels.value - panelId
        }
        return updated
    }

    /** Sets whether [panelId] is rolled up (shaded) to its titlebar strip. */
    fun setPanelShaded(panelId: String, shaded: Boolean): Boolean = synchronized(lock) {
        val next = if (shaded) _shadedPanels.value + panelId else _shadedPanels.value - panelId
        _shadedPanels.value = next
        shaded
    }

    /** Toggles the rolled-up (shaded) state for [panelId] and returns the new shaded state. */
    fun togglePanelShaded(panelId: String): Boolean = synchronized(lock) {
        val nextShaded = panelId !in _shadedPanels.value
        _shadedPanels.value = if (nextShaded) _shadedPanels.value + panelId else _shadedPanels.value - panelId
        nextShaded
    }

    fun isPanelShaded(panelId: String): Boolean = panelId in _shadedPanels.value

    fun setPanelVisible(panelId: String, visible: Boolean): LpLayoutState = updateState { state ->
        if (visible) {
            LpLayoutModel.openPanel(state, panelId)
        } else {
            LpLayoutModel.closePanel(state, panelId)
        }
    }

    fun setZen(enabled: Boolean): LpLayoutState = updateState { state -> LpLayoutModel.setZen(state, enabled) }

    fun updatePalette(paletteKey: String): LpLayoutState = updateState { state ->
        val resolved = LpLayoutModel.resolvedPaletteKey(paletteKey, state.paletteKey)
        state.copy(paletteKey = resolved)
    }

    /**
     * Discards in-memory layout state and reloads [packKey] and [paletteKey] directly from the
     * persisted override store (used after settings backup restore or reset).
     */
    fun reloadFromStore(packKey: String, paletteKey: String): LpLayoutState = synchronized(lock) {
        val current = _layoutState.value
        val reloaded = switcher.loadForPack(
            stored = loadOverrides(),
            packKey = packKey,
            viewport = current.viewport,
            currentPaletteKey = paletteKey,
        )
        _shadedPanels.value = emptySet()
        _layoutState.value = reloaded
        reloaded
    }

    private fun raisePanelStackIndex(state: LpLayoutState, panelId: String): LpLayoutState {
        val target = state.panels[panelId] ?: return state
        val maxOther = state.panels
            .asSequence()
            .filter { (id, panel) -> id != panelId && id != "world_3d" && panel.open }
            .maxOfOrNull { it.value.stackIndex } ?: -1
        if (target.stackIndex > maxOther) return state
        return state.copy(
            panels = state.panels + (panelId to target.copy(stackIndex = maxOther + 1)),
        )
    }

    private fun defaultCascadedFloatRect(state: LpLayoutState, panelId: String): LpRect {
        val geometry = LpLayoutModel.geometryFor(state.packKey)
        val defaultW = geometry.floatingDefaultWidthDp.coerceAtLeast(MIN_FLOATER_WIDTH_DP)
        val defaultH = geometry.floatingDefaultHeightDp.coerceAtLeast(MIN_FLOATER_HEIGHT_DP)
        val openFloaterCount = state.panels.values.count { it.open && it.slot == LpDockSlot.FLOATING }
        val registryIndex = LpLayoutModel.REGISTRY.indexOfFirst { it.id == panelId }.coerceAtLeast(0)
        val step = ((openFloaterCount + registryIndex) % 8) * LpLayoutModel.FLOAT_CASCADE_DP
        val baseX = 32 + step
        val baseY = 32 + step
        return enforceFloaterRect(
            LpRect(xDp = baseX, yDp = baseY, widthDp = defaultW, heightDp = defaultH),
            state.viewport,
        )
    }

    companion object {
        /** Default portrait phone viewport in dp before runtime layout measurement. */
        val DEFAULT_PHONE_VIEWPORT = LpViewport(widthDp = 412, heightDp = 915)

        /** Minimum floating window width in dp (Desktop window-manager contract). */
        const val MIN_FLOATER_WIDTH_DP = 216

        /** Minimum floating window height in dp (Desktop window-manager contract). */
        const val MIN_FLOATER_HEIGHT_DP = 96

        /**
         * Enforces minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP],
         * capped by the live [viewport]) and clamps the resulting rectangle inside [viewport]
         * using [LpLayoutModel.clampFloatRect].
         */
        fun enforceFloaterRect(rect: LpRect, viewport: LpViewport): LpRect {
            val minW = MIN_FLOATER_WIDTH_DP.coerceAtMost(viewport.width)
            val minH = MIN_FLOATER_HEIGHT_DP.coerceAtMost(viewport.height)
            val sized = rect.copy(
                widthDp = rect.widthDp.coerceAtLeast(minW),
                heightDp = rect.heightDp.coerceAtLeast(minH),
            )
            return LpLayoutModel.clampFloatRect(sized, viewport)
        }
    }
}
