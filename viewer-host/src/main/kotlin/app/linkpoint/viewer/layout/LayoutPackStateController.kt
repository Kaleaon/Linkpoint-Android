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
    private var viewportMeasured = initialViewport != null
    private val canonicalFloatRects = LinkedHashMap<String, LpRect>()

    private val _layoutState = MutableStateFlow(
        switcher.loadForPack(
            stored = loadOverrides(),
            packKey = initialPackKey,
            viewport = initialViewport ?: DEFAULT_PHONE_VIEWPORT,
            currentPaletteKey = initialPaletteKey,
        ).also { initialState ->
            resetCanonicalFloatRectsLocked(initialState)
        },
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
        val storedWithCurrent = switcher.mergeSave(
            loadOverrides(),
            canonicalStateForPersistenceLocked(current),
        )
        val outcome = switcher.switchPack(
            current = current,
            requestedKey = requestedKey,
            stored = storedWithCurrent,
            viewport = current.viewport,
            paletteKey = paletteKey,
        )
        val candidateCanonical = if (outcome.switched) {
            collectCanonicalFloatRects(outcome.state)
        } else {
            canonicalFloatRects
        }
        val persisted = switcher.mergeSave(
            storedWithCurrent,
            canonicalStateForPersistenceLocked(outcome.state, candidateCanonical),
        )
        saveOverrides(persisted)
        if (outcome.switched) {
            canonicalFloatRects.clear()
            canonicalFloatRects.putAll(candidateCanonical)
        }
        hasUnpersistedChanges = false
        if (outcome.switched) {
            _shadedPanels.value = _shadedPanels.value.filterNotTo(mutableSetOf()) {
                LpLayoutModel.isSecondaryInventoryPanelId(it)
            }
        }
        _layoutState.value = outcome.state
        outcome
    }

    /**
     * Applies [transform] to the active [LpLayoutState]. When [persist] is true, persists the
     * result via [LpLayoutPackSwitcher.mergeSave] without clobbering other packs' stored overrides;
     * when [persist] is false, updates [layoutState] in memory only and marks the state dirty for a
     * later [commitLayoutState] call.
     */
    fun updateState(
        persist: Boolean = true,
        transform: (LpLayoutState) -> LpLayoutState,
    ): LpLayoutState = synchronized(lock) {
        val current = _layoutState.value
        val updated = transform(current)
        if (updated != current) {
            val candidateCanonical = LinkedHashMap(canonicalFloatRects)
            val synced = syncCanonicalFloatRects(
                canonical = candidateCanonical,
                previous = current,
                updated = updated,
            )
            if (persist) {
                // Preserve the existing state if storage fails; only publish saved updates.
                persistLocked(synced, candidateCanonical)
            } else {
                hasUnpersistedChanges = true
            }
            canonicalFloatRects.clear()
            canonicalFloatRects.putAll(candidateCanonical)
            _layoutState.value = synced
            synced
        } else if (persist && hasUnpersistedChanges) {
            persistLocked(current)
            updated
        } else {
            updated
        }
    }

    /**
     * Persists any pending transient layout state changes via [LpLayoutPackSwitcher.mergeSave]
     * without clobbering other packs' stored overrides. No-op when no unpersisted changes exist.
     */
    fun commitLayoutState() = synchronized(lock) {
        if (!hasUnpersistedChanges) return@synchronized
        persistLocked(_layoutState.value)
    }

    private fun persistLocked(
        state: LpLayoutState,
        canonicalRects: Map<String, LpRect> = canonicalFloatRects,
    ) {
        val persisted = switcher.mergeSave(
            loadOverrides(),
            canonicalStateForPersistenceLocked(state, canonicalRects),
        )
        saveOverrides(persisted)
        hasUnpersistedChanges = false
    }

    private fun collectCanonicalFloatRects(state: LpLayoutState): LinkedHashMap<String, LpRect> {
        val rects = LinkedHashMap<String, LpRect>()
        for ((panelId, panelState) in state.panels) {
            val rect = panelState.floatRectDp
            if (panelState.open && panelState.slot == LpDockSlot.FLOATING && rect != null) {
                rects[panelId] = rect
            }
        }
        return rects
    }

    private fun resetCanonicalFloatRectsLocked(state: LpLayoutState) {
        canonicalFloatRects.clear()
        canonicalFloatRects.putAll(collectCanonicalFloatRects(state))
    }

    private fun syncCanonicalFloatRects(
        canonical: MutableMap<String, LpRect>,
        previous: LpLayoutState,
        updated: LpLayoutState,
    ): LpLayoutState {
        var adjustedPanels: MutableMap<String, LpPanelState>? = null
        val activeIds = updated.panels.keys
        canonical.keys.retainAll(activeIds)
        for ((panelId, panelState) in updated.panels) {
            val prevPanel = previous.panels[panelId]
            val rect = panelState.floatRectDp
            if (panelState.open && panelState.slot == LpDockSlot.FLOATING && rect != null) {
                if (rect != prevPanel?.floatRectDp || panelId !in canonical) {
                    canonical[panelId] = rect
                }
            } else {
                val canonicalBeforeClose = canonical.remove(panelId)
                if (
                    !panelState.open &&
                    prevPanel?.open == true &&
                    prevPanel.slot == LpDockSlot.FLOATING &&
                    canonicalBeforeClose != null &&
                    panelState.prevFloatRectDp == prevPanel.floatRectDp &&
                    canonicalBeforeClose != panelState.prevFloatRectDp
                ) {
                    val map = adjustedPanels ?: updated.panels.toMutableMap().also { adjustedPanels = it }
                    map[panelId] = panelState.copy(prevFloatRectDp = canonicalBeforeClose)
                }
            }
        }
        return adjustedPanels?.let { updated.copy(panels = it) } ?: updated
    }

    private fun canonicalStateForPersistenceLocked(
        state: LpLayoutState,
        canonicalRects: Map<String, LpRect> = canonicalFloatRects,
    ): LpLayoutState {
        var changed = false
        val canonicalPanels = state.panels.mapValues { (panelId, panelState) ->
            val canonicalRect = canonicalRects[panelId]
            if (
                panelState.open &&
                panelState.slot == LpDockSlot.FLOATING &&
                canonicalRect != null &&
                (
                    panelState.floatRectDp != canonicalRect ||
                        panelState.widthDp != canonicalRect.widthDp ||
                        panelState.heightDp != canonicalRect.heightDp
                    )
            ) {
                changed = true
                panelState.copy(
                    widthDp = canonicalRect.widthDp,
                    heightDp = canonicalRect.heightDp,
                    floatRectDp = canonicalRect,
                )
            } else {
                panelState
            }
        }
        return if (changed) state.copy(panels = canonicalPanels) else state
    }

    /**
     * Updates the live container [viewport] (in dp) and transiently re-clamps open floating
     * rectangles from their canonical persisted geometry inside the new bounds via
     * [LpLayoutModel.clampFloatRect].
     *
     * When the controller was constructed without an explicit `initialViewport`, the first
     * [updateViewport] call re-hydrates raw persisted overrides against the measured viewport so
     * desktop layouts and `RIGHT`-docked panels are restored without overwriting storage.
     * Subsequent viewport updates are purely transient and never persist to storage.
     */
    fun updateViewport(
        viewport: LpViewport,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState = synchronized(lock) {
        val normalized = LpViewport(viewport.width, viewport.height)
        val current = _layoutState.value
        if (!viewportMeasured) {
            viewportMeasured = true
            if (!hasUnpersistedChanges) {
                val rehydrated = switcher.loadForPack(
                    stored = loadOverrides(),
                    packKey = current.packKey,
                    viewport = normalized,
                    currentPaletteKey = current.paletteKey,
                )
                resetCanonicalFloatRectsLocked(rehydrated)
                _layoutState.value = rehydrated
                return@synchronized rehydrated
            }
        }
        if (current.viewport == normalized) return@synchronized current
        val shadedIds = _shadedPanels.value
        val reclampedPanels = current.panels.mapValues { (panelId, panelState) ->
            val rect = panelState.floatRectDp
            if (panelState.open && panelState.slot == LpDockSlot.FLOATING && rect != null) {
                val sourceRect = canonicalFloatRects[panelId] ?: rect
                val clamped = enforceFloaterRect(
                    rect = sourceRect,
                    viewport = normalized,
                    shaded = panelId in shadedIds,
                    headerHeightDp = headerHeightDp,
                )
                if (clamped != rect) {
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
        _layoutState.value = updated
        updated
    }

    /**
     * Floats [panelId] at [rect] (or its existing/default cascaded floating rectangle when null),
     * enforcing minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP]) and
     * clamping within the live viewport via [LpLayoutModel.clampFloatRect]. Also raises the panel
     * to the top of the z-order stack when newly floated or opened.
     *
     * Pass `persist = false` during continuous drag/resize gestures and invoke [commitLayoutState]
     * when the gesture finishes or cancels.
     */
    fun floatPanel(
        panelId: String,
        rect: LpRect? = null,
        persist: Boolean = true,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState = synchronized(lock) {
        val state = _layoutState.value
        val panelDef = LpLayoutModel.def(panelId) ?: return@synchronized state
        if (!panelDef.canFloat || panelDef.id == "world_3d") return@synchronized state
        val current = state.panels[panelId]
        if (current == null && !LpLayoutModel.isSecondaryInventoryPanelId(panelId)) {
            return@synchronized state
        }
        val existingCanonical = canonicalFloatRects[panelId]
        val targetRect = rect ?: existingCanonical ?: current?.floatRectDp ?: current?.prevFloatRectDp ?: defaultCascadedFloatRect(
            state = state,
            panelId = panelId,
        )
        val isShaded = panelId in _shadedPanels.value
        val clamped = enforceFloaterRect(
            rect = targetRect,
            viewport = state.viewport,
            shaded = isShaded,
            headerHeightDp = headerHeightDp,
        )
        val effectiveHeightDp = if (isShaded) headerHeightDp.coerceAtLeast(1) else clamped.heightDp
        val floated = LpLayoutModel.floatPanel(
            state = state,
            id = panelId,
            rect = clamped,
            effectiveHeightDp = effectiveHeightDp,
        )
        val unminimised = if (floated.panels[panelId]?.minimised == true) {
            LpLayoutModel.unminimisePanel(floated, panelId)
        } else {
            floated
        }
        val updated = raisePanelStackIndex(unminimised, panelId)
        val canonicalChanged = rect != null && existingCanonical != clamped
        val shouldUpdateCanonical = rect != null || existingCanonical == null
        if (updated != state || canonicalChanged) {
            if (persist) {
                // Preserve the existing state if storage fails; only publish saved updates.
                val candidateCanonical = if (shouldUpdateCanonical) {
                    LinkedHashMap(canonicalFloatRects).apply { put(panelId, clamped) }
                } else {
                    canonicalFloatRects
                }
                persistLocked(updated, candidateCanonical)
            } else {
                hasUnpersistedChanges = true
            }
            if (shouldUpdateCanonical) {
                canonicalFloatRects[panelId] = clamped
            }
            _layoutState.value = updated
        } else if (persist && hasUnpersistedChanges) {
            persistLocked(state)
            if (shouldUpdateCanonical) {
                canonicalFloatRects[panelId] = clamped
            }
        } else if (shouldUpdateCanonical) {
            canonicalFloatRects[panelId] = clamped
        }
        updated
    }

    /**
     * Opens a new desktop inventory floating window (`inventory`, then `inventory#2..#4`),
     * enforcing [LpLayoutModel.MAX_INVENTORY_FLOATERS]. Returns the opened panel id, or
     * `null` if the maximum number of concurrent inventory floaters is already open.
     */
    fun openNewInventoryFloater(): String? {
        var openedId: String? = null
        updateState { state ->
            val primaryOpen = state.panels[LpLayoutModel.INVENTORY_PANEL_ID]?.let {
                it.open && it.slot != LpDockSlot.HIDDEN
            } == true
            val targetId = if (!primaryOpen) {
                LpLayoutModel.INVENTORY_PANEL_ID
            } else {
                LpLayoutModel.nextSecondaryInventoryPanelId(state)
            } ?: return@updateState state
            openedId = targetId
            val targetRect = defaultInventoryFloaterRect(state, targetId)
            val clamped = enforceFloaterRect(targetRect, state.viewport)
            val floated = LpLayoutModel.floatPanel(state, targetId, clamped)
            val unminimised = if (floated.panels[targetId]?.minimised == true) {
                LpLayoutModel.unminimisePanel(floated, targetId)
            } else {
                floated
            }
            raisePanelStackIndex(unminimised, targetId)
        }
        return openedId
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
        if (!shaded) {
            reclampPanelForUnshadeLocked(panelId)
        }
        _shadedPanels.value = next
        shaded
    }

    /** Toggles the rolled-up (shaded) state for [panelId] and returns the new shaded state. */
    fun togglePanelShaded(panelId: String): Boolean = synchronized(lock) {
        val nextShaded = panelId !in _shadedPanels.value
        val next = if (nextShaded) _shadedPanels.value + panelId else _shadedPanels.value - panelId
        if (!nextShaded) {
            reclampPanelForUnshadeLocked(panelId)
        }
        _shadedPanels.value = next
        nextShaded
    }

    private fun reclampPanelForUnshadeLocked(panelId: String) {
        val current = _layoutState.value
        val panelState = current.panels[panelId] ?: return
        val rect = panelState.floatRectDp ?: return
        if (!panelState.open || panelState.slot != LpDockSlot.FLOATING) return
        val sourceRect = canonicalFloatRects[panelId] ?: rect
        val clamped = enforceFloaterRect(sourceRect, current.viewport, shaded = false)
        if (clamped == rect) return
        val updated = current.copy(
            panels = current.panels + (
                panelId to panelState.copy(
                    widthDp = clamped.widthDp,
                    heightDp = clamped.heightDp,
                    floatRectDp = clamped,
                )
                ),
        )
        // Shading is transient. Refit the expanded window only in the live viewport;
        // do not replace desktop canonical geometry or flush unrelated pending edits.
        _layoutState.value = updated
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
        hasUnpersistedChanges = false
        _shadedPanels.value = emptySet()
        resetCanonicalFloatRectsLocked(reloaded)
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

    private fun defaultInventoryFloaterRect(state: LpLayoutState, panelId: String): LpRect {
        val geometry = LpLayoutModel.geometryFor(state.packKey)
        val defaultW = geometry.floatingDefaultWidthDp.coerceAtLeast(MIN_FLOATER_WIDTH_DP)
        val defaultH = geometry.floatingDefaultHeightDp.coerceAtLeast(MIN_FLOATER_HEIGHT_DP)
        val instanceNumber = LpLayoutModel.inventoryInstanceNumber(panelId) ?: 1
        if (instanceNumber <= 1) {
            val existing = state.panels[panelId]
            return existing?.floatRectDp
                ?: existing?.prevFloatRectDp
                ?: defaultCascadedFloatRect(state = state, panelId = panelId)
        }
        val primaryRect = state.panels[LpLayoutModel.INVENTORY_PANEL_ID]?.floatRectDp
        val offsetIndex = instanceNumber - 1
        val candidate = if (primaryRect != null) {
            // Place Inventory #2 side-by-side when viewport width allows; otherwise stagger.
            val sideBySideX = primaryRect.xDp + primaryRect.widthDp + 16
            if (instanceNumber == 2 && sideBySideX + primaryRect.widthDp <= state.viewport.width) {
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
        return enforceFloaterRect(candidate, state.viewport)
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

        /** Default shaded title bar height in dp (matches `DesktopAdaptation.DEFAULT`). */
        const val DEFAULT_SHADED_HEADER_HEIGHT_DP = 26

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
        ): LpRect {
            val minW = MIN_FLOATER_WIDTH_DP.coerceAtMost(viewport.width)
            val minH = MIN_FLOATER_HEIGHT_DP.coerceAtMost(viewport.height)
            val sized = rect.copy(
                widthDp = rect.widthDp.coerceAtLeast(minW),
                heightDp = rect.heightDp.coerceAtLeast(minH),
            )
            val effectiveHeightDp = if (shaded) headerHeightDp.coerceAtLeast(1) else sized.heightDp
            return LpLayoutModel.clampFloatRect(sized, viewport, effectiveHeightDp = effectiveHeightDp)
        }
    }
}
