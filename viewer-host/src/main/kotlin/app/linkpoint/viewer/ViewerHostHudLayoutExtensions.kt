package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.compactGroupsSlot
import app.linkpoint.viewer.data.hudMacroStripVisible
import app.linkpoint.viewer.data.navigationLayoutSettings
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.HudTapMacroResolution
import app.linkpoint.viewer.world.HudTapMacroResolver
import kotlinx.coroutines.flow.update

internal fun ViewerHost.setMovementControlStyleImpl(style: MovementControlStyle) {
    prefs.movementControlStyle = style
    movementControlStyle.value = style
}

internal fun ViewerHost.setJoystickHorizontalModeImpl(mode: JoystickHorizontalMode) {
    prefs.joystickHorizontalMode = mode
    joystickHorizontalMode.value = mode
}

internal fun ViewerHost.setThumbstickPlacementImpl(placement: ThumbstickPlacement) {
    prefs.thumbstickPlacement = placement
    thumbstickPlacement.value = placement
}

internal fun ViewerHost.setDoubleTapLandActionImpl(action: DoubleTapLandAction) {
    prefs.doubleTapLandAction = action
    doubleTapLandAction.value = action
}

internal fun ViewerHost.setAlwaysFlyAfterTeleportImpl(enabled: Boolean) {
    prefs.alwaysFlyAfterTeleport = enabled
    alwaysFlyAfterTeleport.value = enabled
    session.setAlwaysFlyAfterTeleport(enabled)
}

internal fun ViewerHost.setWorldMapDoubleTapTeleportImpl(enabled: Boolean) {
    prefs.worldMapDoubleTapTeleport = enabled
    worldMapDoubleTapTeleport.value = enabled
}

internal fun ViewerHost.onMultiHudStateMutatedImpl(immediate: Boolean) {
    multiHudPersistence.onMutation(immediate)
    _hudTapMacros.value = multiHudState.hudTapMacros
}

internal fun ViewerHost.setHudMacroStripVisibleImpl(visible: Boolean) {
    prefs.hudMacroStripVisible = visible
    _hudMacroStripVisible.value = visible
    if (_hudClusterVisibility.value.showMacroStrip != visible) {
        _hudClusterVisibility.update { it.copy(showMacroStrip = visible) }
    }
}

internal fun ViewerHost.addHudTapMacroImpl(macro: HudTapMacro): Boolean {
    val added = multiHudState.addHudTapMacro(macro)
    if (added) {
        _hudTapMacros.value = multiHudState.hudTapMacros
        multiHudPersistence.onMutation(immediate = true)
    }
    return added
}

internal fun ViewerHost.renameHudTapMacroImpl(macroId: String, newLabel: String): Boolean {
    val renamed = multiHudState.renameHudTapMacro(macroId, newLabel)
    if (renamed) {
        _hudTapMacros.value = multiHudState.hudTapMacros
        multiHudPersistence.onMutation(immediate = true)
    }
    return renamed
}

internal fun ViewerHost.reorderHudTapMacroImpl(macroId: String, delta: Int): Boolean {
    val moved = multiHudState.reorderHudTapMacro(macroId, delta)
    if (moved) {
        _hudTapMacros.value = multiHudState.hudTapMacros
        multiHudPersistence.onMutation(immediate = true)
    }
    return moved
}

internal fun ViewerHost.deleteHudTapMacroImpl(macroId: String): Boolean {
    val deleted = multiHudState.deleteHudTapMacro(macroId)
    if (deleted) {
        _hudTapMacros.value = multiHudState.hudTapMacros
        multiHudPersistence.onMutation(immediate = true)
    }
    return deleted
}

internal fun ViewerHost.triggerHudTapMacroByIdImpl(macroId: String): HudTapMacroExecutionResult {
    val cleanId = macroId.trim()
    val macro = _hudTapMacros.value.firstOrNull { it.id == cleanId }
        ?: return HudTapMacroExecutionResult(
            succeeded = false,
            message = "HUD macro '$cleanId' was not found.",
        )
    return triggerHudTapMacro(macro)
}

internal fun ViewerHost.triggerHudTapMacroByNameImpl(macroName: String): HudTapMacroExecutionResult {
    val cleanName = macroName.trim()
    val macro = _hudTapMacros.value.firstOrNull { it.label.equals(cleanName, ignoreCase = true) }
        ?: return HudTapMacroExecutionResult(
            succeeded = false,
            message = "HUD macro '$cleanName' was not found.",
        )
    return triggerHudTapMacro(macro)
}

internal fun ViewerHost.triggerHudTapMacroImpl(macro: HudTapMacro): HudTapMacroExecutionResult {
    if (session.state.value != ConnectionState.CONNECTED) {
        return HudTapMacroExecutionResult(
            succeeded = false,
            message = "Not connected to a region.",
        )
    }
    val ownLocalId = session.selfId?.let { session.scene.findByFullId(it)?.localId }
        ?: return HudTapMacroExecutionResult(
            succeeded = false,
            message = "Avatar is not rezzed in the current region yet.",
        )
    val rlvaOn = rlvaEnabled.value
    val resolution = HudTapMacroResolver.resolve(
        macro = macro,
        scene = session.scene,
        ownLocalId = ownLocalId,
        knownName = session::knownName,
        canShowHud = { !rlvaOn || session.rlva.canShowHud() },
        canTouchHud = { childId, rootId -> !rlvaOn || session.rlva.canTouchHud(childId, rootId) },
    )
    return when (resolution) {
        is HudTapMacroResolution.BlockedByRlva -> HudTapMacroExecutionResult(
            succeeded = false,
            message = if (resolution.hudHidden) {
                "HUD taps are blocked by active RLVa @showhud restriction."
            } else {
                "HUD touch is blocked by active RLVa @touchhud restriction."
            },
            isRlvaBlocked = true,
        )

        is HudTapMacroResolution.HudNotWorn -> HudTapMacroExecutionResult(
            succeeded = false,
            message = "Target HUD '${resolution.hudLabel}' is not currently worn.",
        )

        is HudTapMacroResolution.ChildPrimNotFound -> HudTapMacroExecutionResult(
            succeeded = false,
            message = "Target button for macro '${resolution.macroLabel}' was not found on the worn HUD.",
        )

        is HudTapMacroResolution.Resolved -> {
            val started = runCatching {
                session.beginTouchObject(
                    localId = resolution.targetLocalId,
                    faceIndex = resolution.faceIndex,
                    position = resolution.hitPosition,
                    uv = resolution.uv,
                    st = resolution.st,
                    normal = resolution.normal,
                    binormal = resolution.binormal,
                )
            }.getOrDefault(false)
            if (!started) {
                return HudTapMacroExecutionResult(
                    succeeded = false,
                    message = "Failed to send touch event for macro '${macro.label}'.",
                )
            }
            val _ = runCatching {
                session.endTouchObject(
                    localId = resolution.targetLocalId,
                    faceIndex = resolution.faceIndex,
                    position = resolution.hitPosition,
                    uv = resolution.uv,
                    st = resolution.st,
                    normal = resolution.normal,
                    binormal = resolution.binormal,
                )
            }
            HudTapMacroExecutionResult(
                succeeded = true,
                message = "Triggered HUD macro '${macro.label}'.",
            )
        }
    }
}

internal fun ViewerHost.updateHudOverlayLayoutSettingsImpl(
    transform: (HudOverlayLayoutSettings) -> HudOverlayLayoutSettings,
) {
    val next = transform(hudOverlayLayoutSettings.value).normalized()
    if (next == hudOverlayLayoutSettings.value) return
    prefs.hudOverlayLayoutSettings = next
    hudOverlayLayoutSettings.value = next
    val _ = multiHudState.setGlobalLayout(
        globalScale = next.globalScale,
        paddingH = next.horizontalPadding,
        paddingTop = next.topPadding,
        paddingBottom = next.bottomPadding,
    )
}

internal fun ViewerHost.requestHud2dEditLayoutModeImpl() {
    val nextId = (pendingHud2dEditLayoutRequest.value ?: 0L) + 1L
    pendingHud2dEditLayoutRequest.value = nextId
}

internal fun ViewerHost.consumeHud2dEditLayoutRequestImpl(requestId: Long) {
    if (pendingHud2dEditLayoutRequest.value == requestId) {
        pendingHud2dEditLayoutRequest.value = null
    }
}

internal fun ViewerHost.updateNavigationLayoutSettingsImpl(
    transform: (NavigationLayoutSettings) -> NavigationLayoutSettings,
) {
    val effectiveCurrent = navigationLayoutSettings.value
        .withLegacyCompactGroupsSlot(compactGroupsSlot.value)
    val next = transform(effectiveCurrent).normalized()
    if (next == navigationLayoutSettings.value &&
        compactGroupsSlot.value.isEmpty() &&
        prefs.compactGroupsSlot.isEmpty()
    ) {
        return
    }
    prefs.navigationLayoutSettings = next
    navigationLayoutSettings.value = next
    compactGroupsSlot.value = ""
}

internal fun ViewerHost.setHudTopEssentialsBarVisibleImpl(visible: Boolean) {
    if (_hudClusterVisibility.value.showTopEssentialsBar == visible) return
    prefs.hudShowTopEssentialsBar = visible
    _hudClusterVisibility.update { it.copy(showTopEssentialsBar = visible) }
}

internal fun ViewerHost.setHudMovementPadVisibleImpl(visible: Boolean) {
    if (_hudClusterVisibility.value.showMovementPad == visible) return
    prefs.hudShowMovementPad = visible
    _hudClusterVisibility.update { it.copy(showMovementPad = visible) }
}

internal fun ViewerHost.setHudActionClusterVisibleImpl(visible: Boolean) {
    if (_hudClusterVisibility.value.showActionCluster == visible) return
    prefs.hudShowActionCluster = visible
    _hudClusterVisibility.update { it.copy(showActionCluster = visible) }
}

internal fun ViewerHost.setHudBottomChatBarVisibleImpl(visible: Boolean) {
    if (_hudClusterVisibility.value.showBottomChatBar == visible) return
    prefs.hudShowBottomChatBar = visible
    _hudClusterVisibility.update { it.copy(showBottomChatBar = visible) }
}

internal fun ViewerHost.setHudInlineCamGfxOverlayVisibleImpl(visible: Boolean) {
    if (_hudClusterVisibility.value.showInlineCamGfxOverlay == visible) return
    prefs.hudShowInlineCamGfxOverlay = visible
    _hudClusterVisibility.update { it.copy(showInlineCamGfxOverlay = visible) }
}

internal fun ViewerHost.setPerformanceOverlaysVisibleImpl(enabled: Boolean) {
    val current = _hudClusterVisibility.value
    if (enabled) {
        if (!current.performanceOverlaysMasterVisible) {
            prefs.hudShowPerformanceOverlays = true
            _hudClusterVisibility.update { it.copy(performanceOverlaysMasterVisible = true) }
        }
        val updated = _hudClusterVisibility.value
        if (!updated.performanceMonitorEnabled && !updated.showRenderStats && !updated.showLagMeter) {
            setShowRenderStats(true)
        }
    } else if (current.performanceOverlaysMasterVisible) {
        prefs.hudShowPerformanceOverlays = false
        _hudClusterVisibility.update { it.copy(performanceOverlaysMasterVisible = false) }
    }
}

internal fun ViewerHost.showAllHudClustersImpl() {
    val next = _hudClusterVisibility.value.withAllPrimaryClustersShown()
    if (next == _hudClusterVisibility.value) return
    prefs.hudShowTopEssentialsBar = true
    prefs.hudShowMovementPad = true
    prefs.hudShowActionCluster = true
    prefs.hudShowBottomChatBar = true
    _hudClusterVisibility.value = next
}

internal fun ViewerHost.setDesktopCameraHudVisibleImpl(visible: Boolean) {
    if (_desktopCameraHudVisible.value == visible && _hudClusterVisibility.value.showDesktopCameraHud == visible) return
    prefs.hudShowDesktopCameraHud = visible
    _desktopCameraHudVisible.value = visible
    _hudClusterVisibility.update { it.copy(showDesktopCameraHud = visible) }
}

internal fun ViewerHost.setHudHopItineraryVisibleImpl(visible: Boolean) {
    if (_hudClusterVisibility.value.showHopItinerary == visible) return
    prefs.hudShowHopItinerary = visible
    _hudClusterVisibility.update { it.copy(showHopItinerary = visible) }
}

internal fun ViewerHost.setSoundRadarVisibleImpl(visible: Boolean) {
    val currentMode = audioSettings.value.soundRadarMode
    val nextMode = if (visible) {
        if (currentMode == SoundRadarMode.OFF) {
            SoundRadarMode.ALWAYS_ON
        } else {
            currentMode
        }
    } else {
        SoundRadarMode.OFF
    }
    if (nextMode != currentMode) {
        setAudio { it.copy(soundRadarMode = nextMode) }
    } else if (_hudClusterVisibility.value.soundRadarMode != nextMode) {
        _hudClusterVisibility.update { it.copy(soundRadarMode = nextMode) }
    }
}

internal fun ViewerHost.syncVoiceLiveCaptionsVisibilityImpl(enabled: Boolean) {
    if (_hudClusterVisibility.value.showVoiceCaptions != enabled) {
        _hudClusterVisibility.update { it.copy(showVoiceCaptions = enabled) }
    }
}

internal fun ViewerHost.reloadHudClusterVisibilityFromPrefsImpl() {
    val loaded = prefs.hudClusterVisibilitySettings
    _hudClusterVisibility.value = loaded
    _desktopCameraHudVisible.value = loaded.showDesktopCameraHud
    _hudMacroStripVisible.value = loaded.showMacroStrip
}
