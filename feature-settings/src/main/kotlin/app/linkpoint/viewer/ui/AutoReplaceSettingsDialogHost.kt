package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.PanelSpineContainer
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.centeredModalMaxHeightFor
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveTabletModalBounds
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
fun AutoReplaceSettingsDialogHost(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val windowClass = currentLinkpointWindowClass()
    val windowWidthDp = windowClass.widthDp.dp
    val windowHeightDp = windowClass.heightDp.dp
    val isTabletOrDesktop = resolveTabletModalBounds(
        windowWidthDp = windowWidthDp,
        windowHeightDp = windowHeightDp,
    ).isBoundedTabletModal
    val look = LocalLinkpointLook.current
    val modalShape = look.cardShape
    val tabletMaxWidthDp = look.measure?.let { 680.dp.coerceAtMost(it) } ?: 680.dp
    val desktopMaxWidthDp = look.measure?.let { 760.dp.coerceAtMost(it) } ?: 760.dp
    ThemedModalDialog(
        onDismissRequest = onDismiss,
        paneTitle = viewerStringResource("settings_auto_replace_screen_title", "Auto-Replace Settings"),
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
        hingeSafe = false,
        dimBehind = !isTabletOrDesktop,
        blurBackdrop = true,
    ) { dismiss ->
        val currentHost by rememberUpdatedState(host)
        val currentDismiss by rememberUpdatedState(dismiss)
        val settingsContent = remember {
            movableContentOf<Boolean> { embeddedInModal ->
                AutoReplaceSettingsScreen(
                    host = currentHost,
                    onBack = { currentDismiss() },
                    embeddedInModal = embeddedInModal,
                )
            }
        }
        HingeSafeModalFrame(
            paneContentAlignment = Alignment.Center,
            fillWindowWhenUnconstrained = isTabletOrDesktop,
            scrimColor = if (isTabletOrDesktop) MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f) else Color.Unspecified,
            scrimTestTag = if (isTabletOrDesktop) "auto_replace_settings_scrim" else null,
            onScrimClick = if (isTabletOrDesktop) dismiss else null,
            paneTestTag = "hinge_safe_auto_replace_settings_pane",
        ) { activePane ->
            val effectiveHeightDp = if (activePane.isConstrained && activePane.paneHeightDp > 0.dp) {
                activePane.paneHeightDp
            } else {
                windowHeightDp
            }
            val bounds = resolveTabletModalBounds(
                windowWidthDp = windowWidthDp,
                windowHeightDp = windowHeightDp,
                safePaneWidthDp = if (activePane.isConstrained) activePane.paneWidthDp else Dp.Unspecified,
                safePaneHeightDp = if (activePane.isConstrained) activePane.paneHeightDp else Dp.Unspecified,
                tabletMaxWidthDp = tabletMaxWidthDp,
                desktopMaxWidthDp = desktopMaxWidthDp,
                tabletMaxHeightDp = centeredModalMaxHeightFor(effectiveHeightDp),
                phoneMaxHeightDp = Dp.Unspecified,
            )
            if (bounds.isBoundedTabletModal) {
                val cs = MaterialTheme.colorScheme
                val panelStyle = panelChromeStyle(
                    pack = LocalLinkpointLayout.current,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    extra = LocalLinkpoint.current,
                    resolvedLook = look,
                    glassEnabled = LocalGlassEffectsEnabled.current,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeAreaChromePadding()
                        .imePadding()
                        .padding(LocalLinkpointDensity.current.controlHorizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.PANEL,
                        shape = modalShape,
                        modifier = Modifier
                            .then(if (bounds.maxWidth != Dp.Unspecified) Modifier.widthIn(max = bounds.maxWidth) else Modifier)
                            .then(if (bounds.maxHeight != Dp.Unspecified) Modifier.heightIn(max = bounds.maxHeight) else Modifier)
                            .fillMaxSize()
                            .semantics { isTraversalGroup = true }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                                    }
                                }
                            }
                            .testTag("auto_replace_settings_modal_frame"),
                    ) {
                        PanelSpineContainer(
                            spine = panelStyle.spine,
                            accentColor = MaterialTheme.colorScheme.primary,
                            fillHeight = true,
                        ) { spineContentModifier ->
                            Box(modifier = spineContentModifier) {
                                settingsContent(true)
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                ) {
                    settingsContent(false)
                }
            }
        }
    }
}
