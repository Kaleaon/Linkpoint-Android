package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus

@Composable
internal fun HoistedDesktopCameraHudTestHarness(
    host: ViewerHost,
    engine: FakeWorldRenderEngine,
    modalOpen: Boolean,
    onDismissModal: () -> Unit,
    onInventoryBodyClick: () -> Unit,
    bridge: DesktopCameraHudOverlayBridge = remember(host) { DesktopCameraHudOverlayBridge() },
) {
    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
        CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(bottom = 48.dp)) {
            Box(Modifier.fillMaxSize()) {
                DesktopFloatersHost(
                    host = host,
                    mountWorldViewport = true,
                    toggleZen = {
                        val _ = host.layoutPackController.setZen(!host.layoutState.value.zen)
                    },
                    worldViewport = { isVisible, isZen, onZen, _ ->
                        WorldScreenHudTestHost(
                            host = host,
                            selection = engine to RenderBackendStatus(),
                            isActive = isVisible,
                            zenMode = isZen,
                            onToggleZen = onZen,
                            isDesktopFloatersActive = isVisible && !isZen,
                            hasDesktopTaskbar = !isZen,
                            desktopCameraHudOverlayBridge = bridge,
                        )
                    },
                    activeModalTitle = if (modalOpen) "More" else null,
                    onDismissModal = if (modalOpen) onDismissModal else null,
                    modalContent = if (modalOpen) {
                        {
                            Box(
                                Modifier
                                    .size(200.dp)
                                    .testTag("test_desktop_modal"),
                            )
                        }
                    } else {
                        null
                    },
                    desktopCameraHudOverlay = { HoistedDesktopCameraHudOverlay(bridge) },
                    panelContentOverride = { id ->
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clickable {
                                    if (id == "inventory") onInventoryBodyClick()
                                }
                                .testTag("inv_body_$id"),
                        )
                    },
                )
                DesktopCameraHudTaskbarToggle(
                    visible = host.desktopCameraHudVisible.value,
                    onToggle = host::toggleDesktopCameraHudVisible,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
        }
    }
}
