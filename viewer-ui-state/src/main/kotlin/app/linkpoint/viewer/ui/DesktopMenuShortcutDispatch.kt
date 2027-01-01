package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.viewer.ui.components.UiInteractionSound

/**
 * Pure dispatcher for [Root]'s preview key handler covering `Key.Escape` top-overlay dismissal,
 * `Ctrl+Shift+K` side-pane cycling, and global desktop shortcuts, emitting semantic [UiInteractionSound]
 * cues without double-firing on destination-backed actions routed through `handleSelectDestination`.
 */
fun dispatchRootPreviewKeyEvent(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenModal: Boolean,
    isPersistentRadarMapVisible: Boolean,
    floaters: List<DesktopFloaterEntry>,
    isDesktopFloatersMode: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    onCyclePersistentPane: () -> Unit,
    onDispatchDesktopMenuAction: (DesktopMenuAction) -> Unit,
    hasOpenWorldOverlay: Boolean = false,
    isDesktopModeEnabled: Boolean = isDesktopFloatersMode,
    repeatCount: Int = 0,
    hasActiveTopOverlay: Boolean = false,
    onDismissTopOverlay: () -> Boolean = { false },
    isMetaPressed: Boolean = false,
): Boolean {
    val gating = DesktopShortcutGatingState(
        textInputFocused = textInputFocused,
        hasOpenShellModal = hasOpenModal,
        hasOpenWorldOverlay = hasOpenWorldOverlay,
    )
    if (
        key == Key.Escape &&
        type == KeyEventType.KeyDown &&
        !isCtrlPressed &&
        !isShiftPressed &&
        !isAltPressed &&
        !isMetaPressed &&
        !gating.hasBlockingOverlay &&
        hasActiveTopOverlay
    ) {
        if (repeatCount > 0) return true
        val dismissed = onDismissTopOverlay()
        if (dismissed) {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
        }
        return dismissed
    }
    return when (
        val outcome = resolveShellPreviewShortcut(
            key = key,
            type = type,
            isCtrlPressed = isCtrlPressed,
            isShiftPressed = isShiftPressed,
            isAltPressed = isAltPressed,
            gating = gating,
            isPersistentRadarMapVisible = isPersistentRadarMapVisible,
            isDesktopModeEnabled = isDesktopModeEnabled,
            isMetaPressed = isMetaPressed,
        )
    ) {
        ShellPreviewShortcutOutcome.CyclePersistentSidePane -> {
            performUiAudio(UiInteractionSound.TAB_SWITCH)
            onCyclePersistentPane()
            true
        }

        is ShellPreviewShortcutOutcome.DispatchDesktopAction -> {
            if (outcome.action == DesktopMenuAction.FocusMenuBar && repeatCount > 0) return true
            resolveDesktopMenuActionSound(
                action = outcome.action,
                floaters = floaters,
                isDesktopFloatersMode = isDesktopFloatersMode,
            )?.let(performUiAudio)
            onDispatchDesktopMenuAction(outcome.action)
            true
        }

        null -> false
    }
}

private fun isDestinationBackedDesktopFloater(floaterId: String): Boolean = when (floaterId) {
    "chat",
    "radar",
    "map",
    "parcel",
    "objects",
    "friends",
    "groups",
    "inventory",
    "outfits",
    "transactions",
    "mute_list",
    -> true

    else -> false
}

fun shouldSuppressDesktopFloaterOpenSound(
    floaterId: String,
    isDesktopFloatersMode: Boolean,
): Boolean = !isDesktopFloatersMode && isDestinationBackedDesktopFloater(floaterId)

/**
 * Resolves the semantic [UiInteractionSound] for a taskbar window pill in [DesktopTaskbar].
 * Minimizing the focused pill emits [UiInteractionSound.DRAWER_CLOSE]; unfocused destination
 * pills stay silent only outside desktop floaters mode (where `onSelectDestination` emits
 * [UiInteractionSound.TAB_SWITCH]); restoring a minimized pill emits
 * [UiInteractionSound.DRAWER_OPEN]; and focusing an open unfocused pill emits
 * [UiInteractionSound.SELECTION_TICK].
 */
fun resolveDesktopFloaterPillSound(
    floater: DesktopFloaterEntry,
    isDesktopFloatersMode: Boolean,
): UiInteractionSound? = when {
    floater.isFocused -> UiInteractionSound.DRAWER_CLOSE
    shouldSuppressDesktopFloaterOpenSound(floater.id, isDesktopFloatersMode) -> null
    floater.isMinimized -> UiInteractionSound.DRAWER_OPEN
    else -> UiInteractionSound.SELECTION_TICK
}

/**
 * Shared classifier indicating whether [action] suppresses pre-transition click/toggle audio
 * because its downstream destination, world-tool effect, modal sheet, or mode-dependent `More`
 * subscreen already owns interface audio.
 */
fun shouldSuppressDesktopMenuActionSound(
    action: DesktopMenuAction,
    isDesktopFloatersMode: Boolean,
): Boolean = when (action) {
    DesktopMenuAction.OpenOutfits,
    DesktopMenuAction.ToggleWorldMap,
    DesktopMenuAction.OpenParcel,
    DesktopMenuAction.OpenCommandPalette,
    DesktopMenuAction.TakeSnapshot,
    DesktopMenuAction.OpenAo,
    DesktopMenuAction.OpenEnvironment,
    DesktopMenuAction.ToggleBuildTools,
    DesktopMenuAction.BuildModeFocus,
    DesktopMenuAction.BuildModeMove,
    DesktopMenuAction.BuildModeRotate,
    DesktopMenuAction.BuildModeStretch,
    DesktopMenuAction.OpenScriptDebug,
    DesktopMenuAction.OpenAvatarHealth,
    DesktopMenuAction.OpenAppearance,
    DesktopMenuAction.UploadAsset,
    DesktopMenuAction.OpenAbout,
    DesktopMenuAction.OpenGestures,
    DesktopMenuAction.ShowKeyboardShortcuts,
    -> true

    DesktopMenuAction.OpenPreferences,
    DesktopMenuAction.OpenMyProfile,
    DesktopMenuAction.OpenPlaces,
    DesktopMenuAction.OpenVoice,
    DesktopMenuAction.OpenAreaSearch,
    DesktopMenuAction.OpenDiagnostics,
    DesktopMenuAction.OpenCache,
    -> !isDesktopFloatersMode

    else -> false
}

/**
 * Resolves the [Modifier.audioToggleable] sound lambda for a View menu item in
 * [DesktopMenuButtonsRow]. Returns `null` when default `TOGGLE_ON` / `TOGGLE_OFF` cues should
 * play, and suppresses only the open cue when [shouldSuppressDesktopFloaterOpenSound] applies so
 * destination routing emits a single [UiInteractionSound.TAB_SWITCH].
 */
fun resolveDesktopMenuItemToggleSound(
    action: DesktopMenuAction?,
    isDesktopFloatersMode: Boolean,
): ((Boolean) -> UiInteractionSound?)? = when (action) {
    is DesktopMenuAction.ToggleFloater ->
        if (shouldSuppressDesktopFloaterOpenSound(action.floaterId, isDesktopFloatersMode)) {
            { nextValue ->
                if (nextValue) null else UiInteractionSound.TOGGLE_OFF
            }
        } else {
            null
        }

    else -> null
}

/**
 * Resolves the [Modifier.audioToggleable] sound lambda for a taskbar dock button in
 * [DesktopTaskbar] from [resolveDesktopDockAction]. Downstream-owned world-tool and destination
 * actions are suppressed via [shouldSuppressDesktopMenuActionSound]; stateful toggles (`FLY`,
 * `SIT`, `MINI`, `INV`, `RADAR`) use default `TOGGLE_ON` / `TOGGLE_OFF` cues (with mode-aware
 * open suppression for destination-backed floaters); and one-shot actions (`HOME`) emit
 * [UiInteractionSound.BUTTON_TAP].
 */
fun resolveDesktopDockButtonSound(
    buttonId: DesktopDockButtonId,
    isDesktopFloatersMode: Boolean,
): ((Boolean) -> UiInteractionSound?)? = when (val action = resolveDesktopDockAction(buttonId)) {
    is DesktopMenuAction.ToggleFloater ->
        resolveDesktopMenuItemToggleSound(
            action = action,
            isDesktopFloatersMode = isDesktopFloatersMode,
        )

    else -> when {
        shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode) -> { _ -> null }

        buttonId == DesktopDockButtonId.FLY ||
            buttonId == DesktopDockButtonId.SIT ||
            buttonId == DesktopDockButtonId.MINI -> null

        else -> { _ -> UiInteractionSound.BUTTON_TAP }
    }
}

/**
 * Resolves the pointer-click [UiInteractionSound] for a [DesktopDropdownMenuItemRow],
 * suppressing `BUTTON_TAP` when [shouldSuppressDesktopMenuActionSound] indicates that a
 * downstream destination, world-tool effect, modal, or `More` subscreen owns interface audio.
 */
fun resolveDesktopDropdownItemSound(
    action: DesktopMenuAction?,
    isDesktopFloatersMode: Boolean = false,
): UiInteractionSound? = when {
    action == null -> UiInteractionSound.BUTTON_TAP
    shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode) -> null
    else -> UiInteractionSound.BUTTON_TAP
}

/**
 * Resolves the semantic [UiInteractionSound] for a keyboard-invoked [DesktopMenuAction],
 * staying aligned with pointer deduplication rules via [shouldSuppressDesktopMenuActionSound]
 * so downstream destination, world-tool, modal, and `More` subscreen transitions do not
 * double-fire.
 */
fun resolveDesktopMenuActionSound(
    action: DesktopMenuAction,
    floaters: List<DesktopFloaterEntry>,
    isDesktopFloatersMode: Boolean,
): UiInteractionSound? = when (action) {
    is DesktopMenuAction.ToggleFloater -> {
        val target = floaters.firstOrNull { it.id == action.floaterId }
        if (target != null && target.isVisibleInViewMenu) {
            if (target.canDismiss) UiInteractionSound.TOGGLE_OFF else null
        } else if (shouldSuppressDesktopFloaterOpenSound(action.floaterId, isDesktopFloatersMode)) {
            null
        } else {
            UiInteractionSound.TOGGLE_ON
        }
    }

    DesktopMenuAction.FocusMenuBar -> UiInteractionSound.SELECTION_TICK

    else -> if (shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode)) {
        null
    } else {
        UiInteractionSound.BUTTON_TAP
    }
}
