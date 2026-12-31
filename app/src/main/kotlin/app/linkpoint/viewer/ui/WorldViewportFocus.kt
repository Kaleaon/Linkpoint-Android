package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

internal fun resolveViewportHoldsFocus(
    theaterCockpitActive: Boolean,
    theaterCockpitTab: TouchCockpitTab,
    composeHudFocused: Boolean,
    surfaceHasViewFocus: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
    desktopFloaterFocused: Boolean = false,
    windowHasFocus: Boolean = true,
): Boolean = if (!windowHasFocus) {
    false
} else if (theaterCockpitActive) {
    theaterCockpitTab == TouchCockpitTab.TRACKPAD &&
        !composeHudFocused &&
        !desktopFloaterFocused &&
        !anyOverlayOpen &&
        !textInputFocused &&
        !imeVisible
} else {
    !composeHudFocused && !desktopFloaterFocused && surfaceHasViewFocus
}

internal fun resolveWorldInputOverlaySuppressed(
    anyOverlayOpen: Boolean,
    theaterCockpitActive: Boolean,
    theaterCockpitTab: TouchCockpitTab,
): Boolean = anyOverlayOpen || (theaterCockpitActive && theaterCockpitTab != TouchCockpitTab.TRACKPAD)

internal fun shouldClearStandardHudFocusOnEscape(
    isActive: Boolean,
    isInPip: Boolean,
    theaterCockpitActive: Boolean,
    composeHudFocused: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
): Boolean = isActive &&
    !isInPip &&
    !theaterCockpitActive &&
    composeHudFocused &&
    !anyOverlayOpen &&
    !textInputFocused &&
    !imeVisible

internal fun shouldClearTheaterCockpitFocusOnEscape(
    theaterCockpitActive: Boolean,
    theaterCockpitTab: TouchCockpitTab,
    composeHudFocused: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
): Boolean = theaterCockpitActive &&
    theaterCockpitTab == TouchCockpitTab.TRACKPAD &&
    composeHudFocused &&
    !anyOverlayOpen &&
    !textInputFocused &&
    !imeVisible

internal fun shouldRestoreViewportFocusAfterTheaterCockpitTouch(
    isTouchMode: Boolean,
    theaterCockpitTab: TouchCockpitTab,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
): Boolean = theaterCockpitTab == TouchCockpitTab.TRACKPAD &&
    shouldRestoreViewportFocusAfterHudTouch(
        isTouchMode = isTouchMode,
        anyOverlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused,
    )

internal fun isHudReturnToViewportKey(event: androidx.compose.ui.input.key.KeyEvent): Boolean = event.type == KeyEventType.KeyDown &&
    !event.isShiftPressed &&
    !event.isCtrlPressed &&
    !event.isAltPressed &&
    (
        event.key == Key.Escape ||
            event.key == Key.Menu ||
            event.key == Key.SoftLeft ||
            event.key == Key.SoftRight ||
            event.key == Key.ButtonB ||
            event.key == Key.ButtonStart
        )

internal fun shouldEnableWorldSoftKeys(
    isActive: Boolean,
    isInPip: Boolean,
    zenMode: Boolean = false,
    theaterCockpitActive: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
): Boolean = isActive &&
    !isInPip &&
    !zenMode &&
    !theaterCockpitActive &&
    !anyOverlayOpen &&
    !textInputFocused &&
    !imeVisible

internal fun shouldEnablePlanetSoftKeys(
    isInPip: Boolean,
    showLeaveConfirm: Boolean,
    textInputFocused: Boolean,
): Boolean = !isInPip && !showLeaveConfirm && !textInputFocused

internal fun shouldReleaseViewportFocusToHud(
    isActive: Boolean,
    isInPip: Boolean,
    theaterCockpitActive: Boolean,
    composeHudFocused: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
): Boolean = isActive &&
    !isInPip &&
    !theaterCockpitActive &&
    !composeHudFocused &&
    !anyOverlayOpen &&
    !textInputFocused &&
    !imeVisible

internal fun shouldReleaseViewportFocusOnBack(
    isActive: Boolean,
    isInPip: Boolean,
    isTouchMode: Boolean,
    theaterCockpitActive: Boolean,
    viewportHoldsFocus: Boolean,
    composeHudFocused: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
): Boolean = !isTouchMode &&
    viewportHoldsFocus &&
    shouldReleaseViewportFocusToHud(
        isActive = isActive,
        isInPip = isInPip,
        theaterCockpitActive = theaterCockpitActive,
        composeHudFocused = composeHudFocused,
        anyOverlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused,
        imeVisible = imeVisible,
    )

internal fun shouldShowViewportFocusModeHintPill(
    isTouchMode: Boolean,
    zenMode: Boolean,
    anyOverlayOpen: Boolean,
    activeTopBanner: TopCenterBannerKind?,
): Boolean = !isTouchMode && !zenMode && !anyOverlayOpen && activeTopBanner == null

@Composable
internal fun BoxScope.WorldViewportFocusModeHintSlot(
    isTouchMode: Boolean,
    zenMode: Boolean,
    anyOverlayOpen: Boolean,
    activeTopBanner: TopCenterBannerKind?,
    hudFocused: Boolean,
    hudTopClearance: Dp,
    modifier: Modifier = Modifier,
) {
    if (shouldShowViewportFocusModeHintPill(
            isTouchMode = isTouchMode,
            zenMode = zenMode,
            anyOverlayOpen = anyOverlayOpen,
            activeTopBanner = activeTopBanner,
        )
    ) {
        HingeSafeOverlayFrame(
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            paneContentAlignment = Alignment.TopCenter,
            paneTestTag = "world_viewport_focus_mode_hint_hinge_pane",
            modifier = Modifier.fillMaxSize(),
        ) {
            ViewportFocusModeHintPill(
                hudFocused = hudFocused,
                modifier = modifier
                    .align(Alignment.TopCenter)
                    .padding(top = hudTopClearance + LocalLinkpointDensity.current.compactSpacing)
                    .testTag("world_viewport_focus_mode_hint"),
            )
        }
    }
}

@Composable
internal fun ViewportFocusModeHintPill(
    hudFocused: Boolean,
    modifier: Modifier = Modifier,
) {
    val hintText = stringResource(
        if (hudFocused) R.string.world_focus_mode_hint_hud else R.string.world_focus_mode_hint_move,
    )
    ThemedHudSurface(
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.microSpacing,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = hintText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }
    }
}

internal fun Modifier.worldHudFocusAndEscape(
    onFocusChanged: (Boolean) -> Unit,
    canClearFocusOnEscape: () -> Boolean,
    onClearFocusOnEscape: () -> Unit,
): Modifier = this
    // ui-audio-quiet: Escape key returns focus to 3D viewport without control activation
    .onKeyEvent { event ->
        if (isHudReturnToViewportKey(event) && canClearFocusOnEscape()) {
            onClearFocusOnEscape()
            true
        } else {
            false
        }
    }
    .onFocusChanged { focusState ->
        onFocusChanged(focusState.hasFocus)
    }

internal fun shouldRestoreViewportFocusAfterHudTouch(
    isTouchMode: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
): Boolean = isTouchMode && !anyOverlayOpen && !textInputFocused

internal fun shouldRestoreViewportFocusAfterOverlayClose(
    isActive: Boolean,
    isTouchMode: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
): Boolean = isActive && isTouchMode && !anyOverlayOpen && !textInputFocused

internal fun shouldRestoreViewportFocusAfterChatDismissal(
    isActive: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    isTouchMode: Boolean,
    composeHudFocused: Boolean,
): Boolean = isActive && !anyOverlayOpen && !textInputFocused && (isTouchMode || !composeHudFocused)

internal fun shouldRestoreViewportFocusAfterImeHide(
    wasImeVisible: Boolean,
    imeVisible: Boolean,
    isActive: Boolean,
    isTouchMode: Boolean,
    worldInputOverlaySuppressed: Boolean,
    desktopFloaterFocused: Boolean,
    isSplitCockpitDocked: Boolean,
    dockedPanelOpen: Boolean,
): Boolean = wasImeVisible &&
    !imeVisible &&
    isActive &&
    isTouchMode &&
    !worldInputOverlaySuppressed &&
    !desktopFloaterFocused &&
    !isSplitCockpitDocked &&
    !dockedPanelOpen
