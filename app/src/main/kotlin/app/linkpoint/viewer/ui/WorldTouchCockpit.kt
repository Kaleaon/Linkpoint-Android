package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.world.ExternalPresentationState
import kotlin.math.abs

/** Dedicated full-screen tools available on the primary display during Theater Mode. */
enum class TouchCockpitTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    TRACKPAD(R.string.world_touch_cockpit_tab_trackpad, Icons.Filled.TouchApp),
    CHAT(R.string.world_touch_cockpit_tab_chat, Icons.AutoMirrored.Filled.Chat),
    RADAR(R.string.world_touch_cockpit_tab_radar, Icons.Filled.Radar),
    INVENTORY(R.string.world_touch_cockpit_tab_inventory, Icons.Filled.Inventory2),
    PHOTOTOOLS(R.string.world_touch_cockpit_tab_phototools, Icons.Filled.CameraAlt),
}

internal const val TRACKPAD_PINCH_ZOOM_SENSITIVITY_METERS = 4.5f
internal const val TRACKPAD_ZOOM_STEP_METERS = 1.0f
internal const val TRACKPAD_KEY_ORBIT_STEP_PX = 24f

/**
 * Primary-screen Touch Cockpit displayed while Linkpoint projects a full-screen 3D world onto an
 * external `android.app.Presentation` display. Provides a multi-touch camera trackpad, quick toggle
 * for HUD-free vs HUD-visible external projection, and full-screen Chat, Radar, Inventory, and
 * Phototools panes.
 */
@Composable
fun WorldTouchCockpit(
    presentationState: ExternalPresentationState,
    cameraRig: CameraRig,
    lookSensitivity: Float,
    invertLookY: Boolean,
    bodyYawRadians: Float,
    onToggleShowWornHuds: (Boolean) -> Unit,
    onExitTheaterMode: () -> Unit,
    chatContent: @Composable () -> Unit,
    radarContent: @Composable () -> Unit,
    inventoryContent: @Composable () -> Unit,
    phototoolsContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onSelectRadarTab: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    var selectedTab by rememberSaveable { mutableStateOf(TouchCockpitTab.TRACKPAD) }

    LaunchedEffect(selectedTab) {
        if (selectedTab == TouchCockpitTab.RADAR) {
            onSelectRadarTab()
        }
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_touch_cockpit"),
        color = cs.background,
        contentColor = cs.onBackground,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TouchCockpitHeader(
                presentationState = presentationState,
                onToggleShowWornHuds = onToggleShowWornHuds,
                onExitTheaterMode = onExitTheaterMode,
            )
            HorizontalDivider(color = cs.outlineVariant)
            TouchCockpitTabStrip(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
            )
            HorizontalDivider(color = cs.outlineVariant)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("world_touch_cockpit_content"),
            ) {
                when (selectedTab) {
                    TouchCockpitTab.TRACKPAD -> CameraTrackpadPane(
                        cameraRig = cameraRig,
                        lookSensitivity = lookSensitivity,
                        invertLookY = invertLookY,
                        bodyYawRadians = bodyYawRadians,
                        showWornHuds = presentationState.showWornHudsOnExternalDisplay,
                        modifier = Modifier.fillMaxSize(),
                    )

                    TouchCockpitTab.CHAT -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_chat_pane"),
                    ) {
                        chatContent()
                    }

                    TouchCockpitTab.RADAR -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_radar_pane"),
                    ) {
                        radarContent()
                    }

                    TouchCockpitTab.INVENTORY -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_touch_cockpit_inventory_pane"),
                    ) {
                        inventoryContent()
                    }

                    TouchCockpitTab.PHOTOTOOLS -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("world_touch_cockpit_phototools_pane"),
                    ) {
                        phototoolsContent()
                    }
                }
            }
        }
    }
}

@Composable
fun WorldTouchCockpit(
    host: ViewerHost,
    presentationState: ExternalPresentationState,
    cameraRig: CameraRig,
    lookSensitivity: Float,
    invertLookY: Boolean,
    phototoolsContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    WorldTouchCockpit(
        presentationState = presentationState,
        cameraRig = cameraRig,
        lookSensitivity = lookSensitivity,
        invertLookY = invertLookY,
        bodyYawRadians = host.session.bodyYawRadians,
        onToggleShowWornHuds = host::setExternalDisplayShowWornHuds,
        onExitTheaterMode = { host.setTheaterModeEnabled(false) },
        chatContent = { ChatScreen(host) },
        radarContent = { PeopleHubScreen(host) },
        inventoryContent = { InventoryScreen(host) },
        phototoolsContent = phototoolsContent,
        onSelectRadarTab = { host.peopleHubTab.value = PeopleHubTab.NEARBY },
        modifier = modifier,
    )
}

@Composable
private fun TouchCockpitHeader(
    presentationState: ExternalPresentationState,
    onToggleShowWornHuds: (Boolean) -> Unit,
    onExitTheaterMode: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val displayFallback = stringResource(R.string.world_touch_cockpit_external_display_fallback)
    val displayName = presentationState.activeDisplayName?.takeIf { it.isNotBlank() } ?: displayFallback
    val resolution = presentationState.activeResolutionLabel
    val displaySubtitle = if (resolution.isNotEmpty()) "$displayName • $resolution" else displayName
    val hudToggleCd = stringResource(R.string.world_touch_cockpit_show_hud_cd)
    val exitCd = stringResource(R.string.world_touch_cockpit_exit_cd)

    val density = look.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(look.panelSurface)
            .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = Icons.Filled.CastConnected,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.world_touch_cockpit_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = displaySubtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("world_touch_cockpit_display_info"),
                )
            }
            ThemedButton(
                onClick = onExitTheaterMode,
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = exitCd }
                    .testTag("world_touch_cockpit_exit_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(R.string.world_touch_cockpit_exit),
                    maxLines = 1,
                )
            }
        }
        Surface(
            shape = look.chipShape,
            color = cs.surfaceContainerHigh,
            border = BorderStroke(look.controlBorderWidth.coerceAtLeast(1.dp), look.controlBorder),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(look.chipShape)
                .audioToggleable(
                    value = presentationState.showWornHudsOnExternalDisplay,
                    role = Role.Switch,
                    onValueChange = onToggleShowWornHuds,
                )
                .semantics { contentDescription = hudToggleCd }
                .testTag("world_touch_cockpit_hud_toggle"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.world_touch_cockpit_show_hud),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(
                            if (presentationState.showWornHudsOnExternalDisplay) {
                                R.string.world_touch_cockpit_hud_visible_badge
                            } else {
                                R.string.world_touch_cockpit_hud_free_badge
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
                ThemedSwitch(
                    checked = presentationState.showWornHudsOnExternalDisplay,
                    onCheckedChange = null,
                )
            }
        }
    }
}

@Composable
private fun TouchCockpitTabStrip(
    selectedTab: TouchCockpitTab,
    onSelectTab: (TouchCockpitTab) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedFlowActionRow(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        for (tab in TouchCockpitTab.entries) {
            val selected = tab == selectedTab
            val label = stringResource(tab.labelRes)
            Surface(
                shape = look.chipShape,
                color = if (selected) cs.primaryContainer else cs.surfaceContainer,
                contentColor = if (selected) cs.onPrimaryContainer else cs.onSurface,
                border = BorderStroke(
                    width = look.controlBorderWidth.coerceAtLeast(1.dp),
                    color = if (selected) cs.primary else look.controlBorder,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(look.chipShape)
                    .audioClickable(
                        role = Role.Tab,
                        sound = if (selected) null else UiInteractionSound.TAB_SWITCH,
                        onClick = { onSelectTab(tab) },
                    )
                    .testTag("world_touch_cockpit_tab_${tab.name.lowercase()}"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraTrackpadPane(
    cameraRig: CameraRig,
    lookSensitivity: Float,
    invertLookY: Boolean,
    bodyYawRadians: Float,
    showWornHuds: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val trackpadCd = stringResource(R.string.world_touch_cockpit_trackpad_cd)
    val orbitLeftLabel = stringResource(R.string.world_touch_cockpit_orbit_left)
    val orbitRightLabel = stringResource(R.string.world_touch_cockpit_orbit_right)
    val orbitUpLabel = stringResource(R.string.world_touch_cockpit_orbit_up)
    val orbitDownLabel = stringResource(R.string.world_touch_cockpit_orbit_down)
    val zoomInLabel = stringResource(R.string.world_touch_cockpit_zoom_in)
    val zoomOutLabel = stringResource(R.string.world_touch_cockpit_zoom_out)
    val resetCameraLabel = stringResource(R.string.world_touch_cockpit_preset_reset)

    val orbitStepPx = TRACKPAD_KEY_ORBIT_STEP_PX * lookSensitivity
    val verticalSign = if (invertLookY) -1f else 1f
    val orbitLeft = { cameraRig.handleTouchDrag(deltaXPx = -orbitStepPx, deltaYPx = 0f) }
    val orbitRight = { cameraRig.handleTouchDrag(deltaXPx = orbitStepPx, deltaYPx = 0f) }
    val orbitUp = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = -orbitStepPx * verticalSign) }
    val orbitDown = { cameraRig.handleTouchDrag(deltaXPx = 0f, deltaYPx = orbitStepPx * verticalSign) }
    val zoomIn = { cameraRig.zoom(-TRACKPAD_ZOOM_STEP_METERS) }
    val zoomOut = { cameraRig.zoom(TRACKPAD_ZOOM_STEP_METERS) }
    val resetCamera = { cameraRig.resetToDefault(bodyYawRadians) }

    Column(
        modifier = modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = look.panelShape,
            color = cs.surfaceContainerLow,
            border = BorderStroke(look.controlBorderWidth.coerceAtLeast(1.dp), cs.outlineVariant),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(look.panelShape)
                .linkpointFocusable(shape = look.panelShape)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            orbitLeft()
                            true
                        }

                        Key.DirectionRight -> {
                            orbitRight()
                            true
                        }

                        Key.DirectionUp -> {
                            orbitUp()
                            true
                        }

                        Key.DirectionDown -> {
                            orbitDown()
                            true
                        }

                        Key.Plus, Key.Equals -> {
                            zoomIn()
                            true
                        }

                        Key.Minus -> {
                            zoomOut()
                            true
                        }

                        else -> false
                    }
                }
                .pointerInput(cameraRig, lookSensitivity, invertLookY) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (abs(pan.x) > 0.01f || abs(pan.y) > 0.01f) {
                            val signedDy = if (invertLookY) -pan.y else pan.y
                            cameraRig.handleTouchDrag(
                                deltaXPx = pan.x * lookSensitivity,
                                deltaYPx = signedDy * lookSensitivity,
                            )
                        }
                        if (abs(zoom - 1f) > 0.001f) {
                            val deltaMeters = (1f - zoom) * TRACKPAD_PINCH_ZOOM_SENSITIVITY_METERS
                            cameraRig.zoom(deltaMeters)
                        }
                    }
                }
                .semantics {
                    contentDescription = trackpadCd
                    customActions = listOf(
                        CustomAccessibilityAction(orbitLeftLabel) {
                            orbitLeft()
                            true
                        },
                        CustomAccessibilityAction(orbitRightLabel) {
                            orbitRight()
                            true
                        },
                        CustomAccessibilityAction(orbitUpLabel) {
                            orbitUp()
                            true
                        },
                        CustomAccessibilityAction(orbitDownLabel) {
                            orbitDown()
                            true
                        },
                        CustomAccessibilityAction(zoomInLabel) {
                            zoomIn()
                            true
                        },
                        CustomAccessibilityAction(zoomOutLabel) {
                            zoomOut()
                            true
                        },
                        CustomAccessibilityAction(resetCameraLabel) {
                            resetCamera()
                            true
                        },
                    )
                }
                .testTag("world_touch_cockpit_trackpad_surface"),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = stringResource(R.string.world_touch_cockpit_trackpad_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.world_touch_cockpit_trackpad_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            if (showWornHuds) {
                                R.string.world_touch_cockpit_hud_visible_badge
                            } else {
                                R.string.world_touch_cockpit_hud_free_badge
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                    )
                }
            }
        }

        ThemedFlowActionRow {
            ThemedButton(
                onClick = orbitLeft,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_left"),
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(orbitLeftLabel, maxLines = 1)
            }
            ThemedButton(
                onClick = orbitRight,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_right"),
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(orbitRightLabel, maxLines = 1)
            }
            ThemedButton(
                onClick = orbitUp,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_up"),
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(orbitUpLabel, maxLines = 1)
            }
            ThemedButton(
                onClick = orbitDown,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_touch_cockpit_orbit_down"),
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(orbitDownLabel, maxLines = 1)
            }
            ThemedButton(
                onClick = zoomIn,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_zoom_in"),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(zoomInLabel, maxLines = 1)
            }
            ThemedButton(
                onClick = zoomOut,
                variant = ThemedButtonVariant.TONAL,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_zoom_out"),
            ) {
                Icon(Icons.Filled.Remove, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(zoomOutLabel, maxLines = 1)
            }
            ThemedButton(
                onClick = { cameraRig.snapToPreset(CameraSnapPreset.BEHIND, bodyYawRadians) },
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_behind"),
            ) {
                Text(stringResource(R.string.world_touch_cockpit_preset_behind), maxLines = 1)
            }
            ThemedButton(
                onClick = { cameraRig.snapToPreset(CameraSnapPreset.FRONT, bodyYawRadians) },
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_front"),
            ) {
                Text(stringResource(R.string.world_touch_cockpit_preset_front), maxLines = 1)
            }
            ThemedButton(
                onClick = { cameraRig.snapToPreset(CameraSnapPreset.OVERHEAD, bodyYawRadians) },
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_overhead"),
            ) {
                Text(stringResource(R.string.world_touch_cockpit_preset_overhead), maxLines = 1)
            }
            ThemedButton(
                onClick = resetCamera,
                variant = ThemedButtonVariant.OUTLINED,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_touch_cockpit_preset_reset"),
            ) {
                Text(resetCameraLabel, maxLines = 1)
            }
        }
    }
}
