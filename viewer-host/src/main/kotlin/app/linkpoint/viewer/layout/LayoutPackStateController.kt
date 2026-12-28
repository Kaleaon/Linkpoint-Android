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
    initialViewport: LpViewport? = null,
) {
    private val lock = Any()
    private var hasUnpersistedChanges = false
    private var hasMeasuredViewport: Boolean = initialViewport != null
    private var liveViewport: LpViewport = initialViewport?.let { LpViewport(it.width, it.height) } ?: DEFAULT_PHONE_VIEWPORT
    private var liveHeaderHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP
    private var canonicalState: LpLayoutState = switcher.loadCanonicalForPack(
        stored = loadOverrides(),
        packKey = initialPackKey,
        viewport = liveViewport,
        currentPaletteKey = initialPaletteKey,
    )

    private val _shadedPanels = MutableStateFlow<Set<String>>(emptySet())

    /** Set of panel IDs currently rolled up (shaded) to their header bar in desktop floaters mode. */
    val shadedPanels: StateFlow<Set<String>> = _shadedPanels.asStateFlow()

    private val _layoutState = MutableStateFlow(
        projectLocked(canonicalState, liveViewport, emptySet(), liveHeaderHeightDp),
    )

    /** Live projected [LpLayoutState] for the currently active layout pack and viewport. */
    val layoutState: StateFlow<LpLayoutState> = _layoutState.asStateFlow()

    private fun projectLocked(
        state: LpLayoutState = canonicalState,
        viewport: LpViewport = liveViewport,
        shaded: Set<String> = _shadedPanels.value,
        headerHeightDp: Int = liveHeaderHeightDp,
    ): LpLayoutState = LpLayoutModel.projectToViewport(
        canonical = state,
        viewport = viewport,
        shadedPanels = shaded,
        headerHeightDp = headerHeightDp,
    )

    /**
     * Switches to [requestedKey] via [LpLayoutPackSwitcher.switchPackCanonical], first merging
     * current pack canonical edits into the store and then persisting the target pack's canonical
     * state while publishing the viewport-clamped projection.
     */
    fun switchPack(
        requestedKey: String,
        paletteKey: String = _layoutState.value.paletteKey,
    ): LpLayoutPackSwitcher.SwitchOutcome = synchronized(lock) {
        val storedWithCurrent = switcher.mergeSave(
            loadOverrides(),
            canonicalState,
        )
        val canonicalOutcome = switcher.switchPackCanonical(
            current = canonicalState,
            requestedKey = requestedKey,
            stored = storedWithCurrent,
            viewport = liveViewport,
            paletteKey = paletteKey,
        )
        val persisted = switcher.mergeSave(
            storedWithCurrent,
            canonicalOutcome.state,
        )
        saveOverrides(persisted)
        canonicalState = canonicalOutcome.state
        hasUnpersistedChanges = false
        val nextShaded = if (canonicalOutcome.switched) {
            _shadedPanels.value.filterNotTo(mutableSetOf()) {
                LpLayoutModel.isSecondaryInventoryPanelId(it)
            }
        } else {
            _shadedPanels.value
        }
        _shadedPanels.value = nextShaded
        val projected = projectLocked(canonicalState, liveViewport, nextShaded, liveHeaderHeightDp)
        _layoutState.value = projected
        canonicalOutcome.copy(state = projected)
    }

    /**
     * Applies [transform] to the canonical [LpLayoutState]. When [persist] is true, persists the
     * canonical result via [LpLayoutPackSwitcher.mergeSave] without clobbering other packs' stored
     * overrides; when [persist] is false, updates state in memory only and marks the state dirty
     * for a later [commitLayoutState] call. Always publishes the viewport-projected state to
     * [layoutState].
     */
    fun updateState(
        persist: Boolean = true,
        transform: (LpLayoutState) -> LpLayoutState,
    ): LpLayoutState = synchronized(lock) {
        val current = canonicalState
        val transformed = transform(current)
        val updated = if (hasMeasuredViewport) {
            transformed
        } else {
            stripUnmeasuredDefaultFloatRects(previous = current, next = transformed)
        }
        if (updated != current) {
            if (persist) {
                // Preserve the existing state if storage fails; only publish saved updates.
                persistLocked(updated)
            } else {
                hasUnpersistedChanges = true
            }
            canonicalState = updated
            val projected = projectLocked(updated)
            _layoutState.value = projected
            projected
        } else if (persist && hasUnpersistedChanges) {
            persistLocked(current)
            _layoutState.value
        } else {
            _layoutState.value
        }
    }

    /**
     * Persists any pending transient layout state changes via [LpLayoutPackSwitcher.mergeSave]
     * without clobbering other packs' stored overrides. No-op when no unpersisted changes exist.
     */
    fun commitLayoutState() = synchronized(lock) {
        if (!hasUnpersistedChanges) return@synchronized
        persistLocked(canonicalState)
    }

    private fun persistLocked(state: LpLayoutState) {
        val persisted = switcher.mergeSave(
            loadOverrides(),
            state,
        )
        saveOverrides(persisted)
        hasUnpersistedChanges = false
    }

    /**
     * Updates the live container [viewport] (in dp) and transiently re-projects [canonicalState]
     * inside the new bounds via [LpLayoutModel.projectToViewport]. Purely transient: never reads
     * from or writes to persisted overrides.
     */
    fun updateViewport(
        viewport: LpViewport,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState = synchronized(lock) {
        val normalized = LpViewport(viewport.width, viewport.height)
        if (hasMeasuredViewport && liveViewport == normalized && liveHeaderHeightDp == headerHeightDp) {
            return@synchronized _layoutState.value
        }
        hasMeasuredViewport = true
        liveViewport = normalized
        liveHeaderHeightDp = headerHeightDp
        if (canonicalState.viewport != normalized) {
            canonicalState = canonicalState.copy(viewport = normalized)
        }
        val projected = projectLocked(canonicalState, normalized, _shadedPanels.value, headerHeightDp)
        _layoutState.value = projected
        projected
    }

    /**
     * Floats [panelId] at [rect] (or its existing/default cascaded floating rectangle when null),
     * enforcing minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP]) and
     * clamping within the live viewport via [LpLayoutModel.enforceFloaterRect]. Also raises the
     * panel to the top of the z-order stack when newly floated or opened.
     *
     * Only [panelId] is modified in canonical state; all untouched panels keep their canonical
     * desktop rectangles and dock slots. Pass `persist = false` during continuous drag/resize
     * gestures and invoke [commitLayoutState] when the gesture finishes or cancels.
     */
    fun floatPanel(
        panelId: String,
        rect: LpRect? = null,
        persist: Boolean = true,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState = synchronized(lock) {
        val state = canonicalState
        val panelDef = LpLayoutModel.def(panelId) ?: return@synchronized _layoutState.value
        if (!panelDef.canFloat || panelDef.id == "world_3d") return@synchronized _layoutState.value
        val current = state.panels[panelId]
        if (current == null && !LpLayoutModel.isSecondaryInventoryPanelId(panelId)) {
            return@synchronized _layoutState.value
        }
        val isShaded = panelId in _shadedPanels.value
        val nextCanonicalRect = if (rect != null) {
            enforceFloaterRect(
                rect = rect,
                viewport = liveViewport,
                shaded = isShaded,
                headerHeightDp = headerHeightDp,
            )
        } else {
            current?.floatRectDp
                ?: current?.prevFloatRectDp
                ?: defaultCascadedFloatRect(
                    state = state,
                    viewport = liveViewport,
                    panelId = panelId,
                )
        }
        val basePanel = current ?: LpPanelState(
            open = false,
            slot = LpDockSlot.HIDDEN,
            widthDp = nextCanonicalRect.widthDp,
            heightDp = nextCanonicalRect.heightDp,
            floatRectDp = null,
            stackIndex = 0,
        )
        val floated = state.copy(
            panels = state.panels + (
                panelId to basePanel.copy(
                    open = true,
                    slot = LpDockSlot.FLOATING,
                    widthDp = nextCanonicalRect.widthDp,
                    heightDp = nextCanonicalRect.heightDp,
                    floatRectDp = nextCanonicalRect,
                    minimised = false,
                    prevSlot = null,
                    prevFloatRectDp = null,
                )
                ),
        )
        val updated = raisePanelStackIndex(floated, panelId)
        if (updated != state) {
            if (persist) {
                // Preserve the existing state if storage fails; only publish saved updates.
                persistLocked(updated)
            } else {
                hasUnpersistedChanges = true
            }
            canonicalState = updated
            val projected = projectLocked(updated, liveViewport, _shadedPanels.value, headerHeightDp)
            _layoutState.value = projected
            projected
        } else if (persist && hasUnpersistedChanges) {
            persistLocked(state)
            _layoutState.value
        } else {
            _layoutState.value
        }
    }

    /**
     * Opens a new desktop inventory floating window (`inventory`, then `inventory#2..#4`),
     * enforcing [LpLayoutModel.MAX_INVENTORY_FLOATERS]. Returns the opened panel id, or
     * `null` if the maximum number of concurrent inventory floaters is already open.
     */
    fun openNewInventoryFloater(): String? = synchronized(lock) {
        val state = canonicalState
        val primaryOpen = state.panels[LpLayoutModel.INVENTORY_PANEL_ID]?.let {
            it.open && it.slot != LpDockSlot.HIDDEN
        } == true
        val targetId = if (!primaryOpen) {
            LpLayoutModel.INVENTORY_PANEL_ID
        } else {
            LpLayoutModel.nextSecondaryInventoryPanelId(state)
        } ?: return@synchronized null
        val targetRect = defaultInventoryFloaterRect(state, liveViewport, targetId)
        val clamped = enforceFloaterRect(targetRect, liveViewport)
        val basePanel = state.panels[targetId] ?: LpPanelState(
            open = false,
            slot = LpDockSlot.HIDDEN,
            widthDp = clamped.widthDp,
            heightDp = clamped.heightDp,
            floatRectDp = null,
            stackIndex = 0,
        )
        val floated = state.copy(
            panels = state.panels + (
                targetId to basePanel.copy(
                    open = true,
                    slot = LpDockSlot.FLOATING,
                    widthDp = clamped.widthDp,
                    heightDp = clamped.heightDp,
                    floatRectDp = clamped,
                    minimised = false,
                    prevSlot = null,
                    prevFloatRectDp = null,
                )
                ),
        )
        val updated = raisePanelStackIndex(floated, targetId)
        persistLocked(updated)
        canonicalState = updated
        _layoutState.value = projectLocked(updated)
        targetId
    }

    /**
     * Closes every open inventory floating window (`inventory` and `inventory#2..#4`)
     * and clears their transient shade states.
     */
    fun closeAllInventoryFloaters(): LpLayoutState {
        val updated = updateState { state ->
            var next = state
            val inventoryIds = state.panels.keys.filter { LpLayoutModel.isInventoryPanelId(it) }
            for (id in inventoryIds) {
                next = LpLayoutModel.closePanel(next, id)
            }
            next
        }
        synchronized(lock) {
            _shadedPanels.value = _shadedPanels.value.filterNotTo(mutableSetOf()) {
                LpLayoutModel.isInventoryPanelId(it)
            }
        }
        return updated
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
        if (updated.panels[panelId]?.open != true) {
            synchronized(lock) {
                _shadedPanels.value = _shadedPanels.value - panelId
            }
        }
        return updated
    }

    /** Docks [panelId] into [slot] via [LpLayoutModel.dockPanel] and clears any transient shade state. */
    fun dockPanel(panelId: String, slot: LpDockSlot): LpLayoutState = synchronized(lock) {
        val updated = updateState { state -> LpLayoutModel.dockPanel(state, panelId, slot) }
        if (panelId in _shadedPanels.value) {
            val nextShaded = _shadedPanels.value - panelId
            _shadedPanels.value = nextShaded
            val projected = projectLocked(canonicalState, liveViewport, nextShaded, liveHeaderHeightDp)
            _layoutState.value = projected
            return@synchronized projected
        }
        updated
    }

    /** Sets whether [panelId] is rolled up (shaded) to its titlebar strip. */
    fun setPanelShaded(panelId: String, shaded: Boolean): Boolean = synchronized(lock) {
        val next = if (shaded) _shadedPanels.value + panelId else _shadedPanels.value - panelId
        _shadedPanels.value = next
        _layoutState.value = projectLocked(canonicalState, liveViewport, next, liveHeaderHeightDp)
        shaded
    }

    /** Toggles the rolled-up (shaded) state for [panelId] and returns the new shaded state. */
    fun togglePanelShaded(panelId: String): Boolean = synchronized(lock) {
        val nextShaded = panelId !in _shadedPanels.value
        val next = if (nextShaded) _shadedPanels.value + panelId else _shadedPanels.value - panelId
        _shadedPanels.value = next
        _layoutState.value = projectLocked(canonicalState, liveViewport, next, liveHeaderHeightDp)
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
     * persisted override store (used after settings backup restore or reset), preserving canonical
     * desktop geometry regardless of the live viewport.
     */
    fun reloadFromStore(packKey: String, paletteKey: String): LpLayoutState = synchronized(lock) {
        val reloadedCanonical = switcher.loadCanonicalForPack(
            stored = loadOverrides(),
            packKey = packKey,
            viewport = liveViewport,
            currentPaletteKey = paletteKey,
        )
        canonicalState = reloadedCanonical
        hasUnpersistedChanges = false
        _shadedPanels.value = emptySet()
        val projected = projectLocked(reloadedCanonical, liveViewport, emptySet(), liveHeaderHeightDp)
        _layoutState.value = projected
        projected
    }

    private fun stripUnmeasuredDefaultFloatRects(
        previous: LpLayoutState,
        next: LpLayoutState,
    ): LpLayoutState {
        val geometry = LpLayoutModel.geometryFor(next.packKey)
        val defaultW = geometry.floatingDefaultWidthDp
        val defaultH = geometry.floatingDefaultHeightDp
        val clampedW = defaultW.coerceAtMost(previous.viewport.width)
        val clampedH = defaultH.coerceAtMost(previous.viewport.height)
        val unmeasuredDefaultRect = LpRect(
            xDp = ((previous.viewport.width - clampedW) / 2).coerceAtLeast(0),
            yDp = ((previous.viewport.height - clampedH) / 2).coerceAtLeast(0),
            widthDp = clampedW,
            heightDp = clampedH,
        )
        var changed = false
        val adjustedPanels = next.panels.mapValues { (panelId, nextPanel) ->
            val prevPanel = previous.panels[panelId]
            if (
                prevPanel != null &&
                !prevPanel.open &&
                prevPanel.floatRectDp == null &&
                prevPanel.prevFloatRectDp == null &&
                nextPanel.open &&
                nextPanel.slot == LpDockSlot.FLOATING &&
                nextPanel.floatRectDp == unmeasuredDefaultRect
            ) {
                changed = true
                nextPanel.copy(
                    widthDp = defaultW,
                    heightDp = defaultH,
                    floatRectDp = null,
                )
            } else {
                nextPanel
            }
        }
        return if (changed) next.copy(panels = adjustedPanels) else next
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

    private fun defaultInventoryFloaterRect(
        state: LpLayoutState,
        viewport: LpViewport,
        panelId: String,
    ): LpRect {
        val geometry = LpLayoutModel.geometryFor(state.packKey)
        val defaultW = geometry.floatingDefaultWidthDp.coerceAtLeast(MIN_FLOATER_WIDTH_DP)
        val defaultH = geometry.floatingDefaultHeightDp.coerceAtLeast(MIN_FLOATER_HEIGHT_DP)
        val instanceNumber = LpLayoutModel.inventoryInstanceNumber(panelId) ?: 1
        if (instanceNumber <= 1) {
            val existing = state.panels[panelId]
            return existing?.floatRectDp
                ?: existing?.prevFloatRectDp
                ?: defaultCascadedFloatRect(state = state, viewport = viewport, panelId = panelId)
        }
        val primaryRect = state.panels[LpLayoutModel.INVENTORY_PANEL_ID]?.floatRectDp
        val offsetIndex = instanceNumber - 1
        val candidate = if (primaryRect != null) {
            // Place Inventory #2 side-by-side when viewport width allows; otherwise stagger.
            val sideBySideX = primaryRect.xDp + primaryRect.widthDp + 16
            if (instanceNumber == 2 && sideBySideX + primaryRect.widthDp <= viewport.width) {
                LpRect(
                    xDp = sideBySideX,
                    yDp = primaryRect.yDp,
                    widthDp = primaryRect.widthDp,
                    heightDp = primaryRect.heightDp,
                )
            } else {
                val step = offsetIndex * LpLayoutModel.FLOAT_CASCADE_DP
                LpRect(
                    xDp = primaryRect.xDp + step,
                    yDp = primaryRect.yDp + step,
                    widthDp = primaryRect.widthDp,
                    heightDp = primaryRect.heightDp,
                )
            }
        } else {
            val step = offsetIndex * LpLayoutModel.FLOAT_CASCADE_DP
            LpRect(
                xDp = 48 + step,
                yDp = 48 + step,
                widthDp = defaultW,
                heightDp = defaultH,
            )
        }
        return enforceFloaterRect(candidate, viewport)
    }

    private fun defaultCascadedFloatRect(
        state: LpLayoutState,
        viewport: LpViewport,
        panelId: String,
    ): LpRect {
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
            viewport,
        )
    }

    companion object {
        /** Default portrait phone viewport in dp before runtime layout measurement. */
        val DEFAULT_PHONE_VIEWPORT = LpViewport(widthDp = 412, heightDp = 915)

        /** Minimum floating window width in dp (Desktop window-manager contract). */
        const val MIN_FLOATER_WIDTH_DP = LpLayoutModel.MIN_FLOATER_WIDTH_DP

        /** Minimum floating window height in dp (Desktop window-manager contract). */
        const val MIN_FLOATER_HEIGHT_DP = LpLayoutModel.MIN_FLOATER_HEIGHT_DP

        /** Default shaded title bar height in dp (matches `DesktopAdaptation.DEFAULT`). */
        const val DEFAULT_SHADED_HEADER_HEIGHT_DP = LpLayoutModel.DEFAULT_SHADED_HEADER_HEIGHT_DP

        /**
         * Enforces minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP],
         * capped by the live [viewport]) and clamps the resulting rectangle inside [viewport]
         * using [LpLayoutModel.clampFloatRect]. When [shaded] is true, vertical clamping uses
         * [headerHeightDp] while preserving the unshaded `heightDp`.
         */
        fun enforceFloaterRect(
            rect: LpRect,
            viewport: LpViewport,
            shaded: Boolean = false,
            headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
        ): LpRect = LpLayoutModel.enforceFloaterRect(
            rect = rect,
            viewport = viewport,
            shaded = shaded,
            headerHeightDp = headerHeightDp,
        )
    }
}
