package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointShapes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.retroInputWell

internal fun formatDesktopClockTime(timestampMs: Long = System.currentTimeMillis()): String = LocaleFormatters.formatLocalizedShortTime(timestampMs)

internal val DESKTOP_MENU_BAR_HEIGHT = 32.dp
internal val DESKTOP_CHROME_TASKBAR_HEIGHT = 40.dp
internal val DESKTOP_DROPDOWN_MIN_WIDTH = 216.dp
internal val DESKTOP_DROPDOWN_ITEM_MIN_HEIGHT = 32.dp
internal val DESKTOP_CHAT_INPUT_MIN_WIDTH = 260.dp
internal val DESKTOP_CHAT_INPUT_MAX_WIDTH = 340.dp
internal val DESKTOP_CHAT_INPUT_HEIGHT = 26.dp

/**
 * Dedicated desktop workspace shell pairing the 32dp [DesktopMenuBar] and 40dp [DesktopTaskbar]
 * (72dp total vertical chrome) around the 3D world and desktop floaters.
 */
@Composable
internal fun DesktopWorkspaceShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    ShellScaffoldFrame(
        state = state,
        hideBottomBarOnWide = false,
        hideBottomBarOnIme = false,
        topBar = {
            DesktopMenuBar(state = state)
        },
        bottomBar = {
            DesktopTaskbar(state = state)
        },
        content = content,
    )
}

/**
 * 32dp desktop menu bar featuring the 6 `FMENU` dropdowns (`File`, `Edit`, `View`, `World`,
 * `Build`, `Help`), dynamic 20-floater `View` checkmarks, full WAI-ARIA keyboard traversal,
 * and a trailing telemetry strip (L$ balance, region + maturity, FPS, clock, and theme trigger).
 */
@Composable
internal fun DesktopMenuBar(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(DESKTOP_MENU_BAR_HEIGHT)
            .testTag("desktop_menu_bar"),
        color = cs.surfaceContainer,
        contentColor = cs.onSurface,
        border = BorderStroke(1.dp, cs.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DesktopMenuButtonsRow(
                desktopChrome = state.desktopChrome,
                modifier = Modifier.weight(1f),
            )
            DesktopMenuTelemetryStrip(state = state)
        }
    }
}

/**
 * Reusable interactive 6-menu button strip (`File`, `Edit`, `View`, `World`, `Build`, `Help`)
 * with 216dp minimum dropdown width, 32dp minimum item height, and WAI-ARIA keyboard navigation.
 * Shared by [DesktopMenuBar] and [Win95ClassicShell] in desktop mode.
 */
@Composable
internal fun DesktopMenuButtonsRow(
    desktopChrome: DesktopChromeState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL
    val menus = DesktopMenuId.entries
    var navState by remember { mutableStateOf(DesktopMenuNavigationState()) }
    val headerFocusRequesters = remember(menus.size) { List(menus.size) { FocusRequester() } }

    LaunchedEffect(navState.restoreFocusToMenuIndex) {
        val target = navState.restoreFocusToMenuIndex
        if (target != null && target in headerFocusRequesters.indices) {
            val _ = runCatching { headerFocusRequesters[target].requestFocus() }
            navState = DesktopMenuNavigationReducer.clearFocusRestoration(navState)
        }
    }

    val dispatchAction: (DesktopMenuAction) -> Unit = { action ->
        when (action) {
            is DesktopMenuAction.ToggleFloater -> desktopChrome.onToggleFloater(action.floaterId)
            else -> desktopChrome.onMenuAction(action)
        }
    }

    Row(
        modifier = modifier
            .fillMaxHeight()
            .horizontalScroll(rememberScrollState())
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val result = DesktopMenuNavigationReducer.onKeyDown(
                    state = navState,
                    key = keyEvent.key,
                    floaters = desktopChrome.floaters,
                )
                if (result.consumed) {
                    val prevFocused = navState.focusedMenuIndex
                    navState = result.state
                    if (navState.openMenu == null && navState.focusedMenuIndex != prevFocused) {
                        val _ = runCatching { headerFocusRequesters[navState.focusedMenuIndex].requestFocus() }
                    }
                    result.invokedAction?.let(dispatchAction)
                    true
                } else {
                    false
                }
            }
            .testTag("desktop_menu_buttons_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        menus.forEachIndexed { index, menuId ->
            val isOpen = navState.openMenu == menuId
            val isFocusedHeader = navState.focusedMenuIndex == index
            Box(
                modifier = Modifier.fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                val controlShape = if (isBevel) RectangleShape else LocalLinkpointShapes.current.extraSmall
                val headerInteractionSource = remember(menuId) { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(controlShape)
                        .background(
                            when {
                                isBevel && isOpen -> cs.surfaceContainerHigh
                                isBevel -> cs.surface
                                isOpen -> cs.primaryContainer
                                else -> cs.surfaceContainer.copy(alpha = 0f)
                            },
                        )
                        .then(
                            if (isBevel) {
                                Modifier
                                    .bevel3DFrame(sunken = isOpen, doubleBevel = false)
                                    .shellTabFocusRing(headerInteractionSource, controlShape)
                            } else {
                                Modifier
                            },
                        )
                        .focusRequester(headerFocusRequesters[index])
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused && navState.focusedMenuIndex != index) {
                                navState = navState.copy(focusedMenuIndex = index)
                            }
                        }
                        .clickable(
                            interactionSource = headerInteractionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClick = {
                                navState = if (isOpen) {
                                    DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = true)
                                } else {
                                    DesktopMenuNavigationReducer.openMenu(
                                        menuIndex = index,
                                        floaters = desktopChrome.floaters,
                                    )
                                }
                            },
                        )
                        .padding(horizontal = 8.dp)
                        .testTag("desktop_menu_header_${menuId.testTagKey}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(menuId.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isOpen || isFocusedHeader) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isOpen && !isBevel) cs.onPrimaryContainer else cs.onSurface,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                val items = remember(menuId, desktopChrome.floaters) {
                    buildDesktopMenuItems(menuId, desktopChrome.floaters)
                }
                ThemedDropdownMenu(
                    expanded = isOpen,
                    onDismissRequest = {
                        navState = DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = true)
                    },
                    shape = if (isBevel) RectangleShape else look.panelShape,
                    containerColor = if (isBevel) cs.surface else look.panelSurface,
                    modifier = Modifier
                        .widthIn(min = DESKTOP_DROPDOWN_MIN_WIDTH)
                        .then(if (isBevel) Modifier.bevel3DFrame(sunken = false) else Modifier)
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val result = DesktopMenuNavigationReducer.onKeyDown(
                                state = navState,
                                key = keyEvent.key,
                                floaters = desktopChrome.floaters,
                            )
                            if (result.consumed) {
                                navState = result.state
                                result.invokedAction?.let(dispatchAction)
                                true
                            } else {
                                false
                            }
                        }
                        .testTag("desktop_menu_dropdown_${menuId.testTagKey}"),
                ) {
                    items.forEachIndexed { itemIdx, item ->
                        if (item.isSeparator) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 2.dp),
                                color = cs.outlineVariant,
                            )
                        } else {
                            val isActive = navState.activeItemIndex == itemIdx
                            val itemLabel = item.labelRes?.let { stringResource(it) } ?: item.dynamicLabel
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = DESKTOP_DROPDOWN_ITEM_MIN_HEIGHT)
                                    .background(
                                        if (isActive) cs.secondaryContainer else cs.surface.copy(alpha = 0f),
                                    )
                                    .clickable(enabled = item.isInteractive) {
                                        navState = DesktopMenuNavigationReducer.closeMenu(
                                            navState,
                                            restoreFocus = true,
                                        )
                                        item.action?.let(dispatchAction)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .testTag("desktop_menu_item_${item.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (item.checked != null) {
                                    Box(
                                        modifier = Modifier.size(16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (item.checked) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = stringResource(R.string.shell_desktop_floater_open),
                                                tint = cs.primary,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .testTag("desktop_menu_check_${item.id}"),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = itemLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isActive) cs.onSecondaryContainer else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                val shortcut = item.shortcutLabel
                                if (!shortcut.isNullOrBlank()) {
                                    Text(
                                        text = shortcut,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                        ),
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopMenuTelemetryStrip(
    state: ShellChromeState,
) {
    val cs = MaterialTheme.colorScheme
    val telemetry = state.telemetry
    val isConnected = telemetry?.connectionState == ConnectionState.CONNECTED
    val regionName = telemetry?.regionName?.trim()?.takeIf { it.isNotEmpty() && isConnected } ?: "—"
    val maturity = telemetry?.regionMaturity?.trim()?.takeIf { it.isNotEmpty() && isConnected }
    val regionText = if (maturity != null) "$regionName [$maturity]" else regionName
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val fpsText = if (fpsValue != null) "$fpsValue FPS" else "— FPS"
    val balanceLabel = state.balance.ifBlank { "L$ —" }
    val clockLabel = state.desktopChrome.clockText.ifBlank { "—" }

    val controlShape = LocalLinkpointShapes.current.extraSmall
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .testTag("desktop_menu_status_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = balanceLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .clip(controlShape)
                .clickable(role = Role.Button, onClick = state.onOpenBalance)
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("desktop_status_balance"),
        )
        Text(
            text = regionText,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 180.dp)
                .testTag("desktop_status_region"),
        )
        Text(
            text = fpsText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.testTag("desktop_status_fps"),
        )
        Text(
            text = clockLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.testTag("desktop_status_clock"),
        )
        Box(
            modifier = Modifier
                .clip(controlShape)
                .clickable(role = Role.Button, onClick = state.onOpenAppearance)
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("desktop_status_theme_trigger"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Palette,
                contentDescription = stringResource(R.string.shell_desktop_theme_studio),
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * 40dp bottom desktop taskbar containing:
 * 1. Inline `Nearby Chat...` form (260dp–340dp wide, 26dp input height, `SAY` submit button)
 * 2. Clickable floater window pills (active, unfocused, minimized states)
 * 3. `CAM HUD` toggle
 * 4. 8 default dock buttons (`fly`, `sit`, `snap`, `mini`, `inv`, `home`, `ao`, `sun`)
 *
 * Uses [Modifier.imePadding] so the inline nearby chat field stays visible and usable when an
 * on-screen IME opens.
 */
@Composable
internal fun DesktopTaskbar(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL
    val desktop = state.desktopChrome
    var chatDraft by rememberSaveable { mutableStateOf("") }

    DisposableEffect(state.host) {
        onDispose {
            state.host.worldInput.textInputFocused = false
        }
    }

    val submitNearbyChat: () -> Unit = {
        val trimmed = chatDraft.trim()
        if (trimmed.isNotEmpty()) {
            desktop.onSendNearbyChat(trimmed)
            chatDraft = ""
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .height(if (isBevel) 48.dp else DESKTOP_CHROME_TASKBAR_HEIGHT)
            .then(if (isBevel) Modifier.bevel3DFrame(raised = true, thickness = 2.dp) else Modifier)
            .testTag("desktop_taskbar"),
        color = if (isBevel) cs.surface else cs.surfaceContainer,
        contentColor = cs.onSurface,
        border = if (isBevel) null else BorderStroke(1.dp, cs.outlineVariant),
    ) {
        val controlShape = if (isBevel) RectangleShape else LocalLinkpointShapes.current.extraSmall
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Optional leading slot or Win95 Start button when SurfaceTreatment.BEVEL is active
            if (leadingContent != null) {
                leadingContent()
            } else if (isBevel) {
                val startSelected = if (state.isWide) {
                    state.isDestinationActive(NavDestination.MORE)
                } else {
                    state.selectedDestination.compactSelection() == NavDestination.MORE
                }
                val startInteractionSource = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RectangleShape)
                        .background(cs.surface)
                        .bevel3DFrame(sunken = startSelected)
                        .shellTabFocusRing(startInteractionSource, RectangleShape)
                        .clickable(
                            interactionSource = startInteractionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClick = { state.onSelectDestination(NavDestination.MORE) },
                        )
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .testTag("win95_start_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.GridView,
                        contentDescription = stringResource(R.string.shell_classic_start_menu),
                        tint = cs.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.shell_classic_start),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                    )
                }
            }

            // 1. Inline Nearby Chat form (260dp to 340dp wide, 26dp input height, SAY submit)
            val sayInteractionSource = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .widthIn(min = DESKTOP_CHAT_INPUT_MIN_WIDTH, max = DESKTOP_CHAT_INPUT_MAX_WIDTH)
                    .height(if (isBevel) 28.dp else DESKTOP_CHAT_INPUT_HEIGHT)
                    .then(
                        if (isBevel) {
                            Modifier
                        } else {
                            Modifier
                                .clip(controlShape)
                                .background(cs.surface)
                                .border(1.dp, cs.outlineVariant, controlShape)
                        },
                    )
                    .testTag("desktop_taskbar_chat_form"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isBevel) 2.dp else 0.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(
                            if (isBevel) {
                                Modifier.retroInputWell(look)
                            } else {
                                Modifier.padding(horizontal = 8.dp)
                            },
                        ),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (chatDraft.isEmpty()) {
                        Text(
                            text = stringResource(R.string.shell_desktop_nearby_chat_placeholder),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = chatDraft,
                        onValueChange = { chatDraft = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.labelSmall.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitNearbyChat() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState ->
                                state.host.worldInput.textInputFocused = focusState.isFocused
                            }
                            .onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown &&
                                    (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)
                                ) {
                                    submitNearbyChat()
                                    true
                                } else {
                                    false
                                }
                            }
                            .testTag("desktop_taskbar_chat_input"),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(controlShape)
                        .background(if (isBevel) cs.surface else cs.primary)
                        .then(
                            if (isBevel) {
                                Modifier
                                    .bevel3DFrame(sunken = false, doubleBevel = false)
                                    .shellTabFocusRing(sayInteractionSource, controlShape)
                            } else {
                                Modifier
                            },
                        )
                        .clickable(
                            interactionSource = sayInteractionSource,
                            indication = ripple(),
                            role = Role.Button,
                            onClick = submitNearbyChat,
                        )
                        .padding(horizontal = 10.dp)
                        .testTag("desktop_taskbar_chat_say"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.shell_desktop_say_button),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isBevel) cs.onSurface else cs.onPrimary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // 2. Open & minimized floater window pills
            val openFloaters = remember(desktop.floaters) {
                desktop.floaters.filter { it.isOpen }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState())
                    .testTag("desktop_taskbar_floater_pills"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                openFloaters.forEach { floater ->
                    val pillInteractionSource = remember(floater.id) { MutableInteractionSource() }
                    val pillContainerColor = when {
                        isBevel && floater.isFocused -> cs.surfaceContainerHigh
                        isBevel -> cs.surface
                        floater.isFocused -> cs.primaryContainer
                        floater.isMinimized -> cs.surfaceContainerLow
                        else -> cs.surfaceContainerHigh
                    }
                    val pillContentColor = when {
                        isBevel && floater.isMinimized -> cs.onSurfaceVariant
                        isBevel -> cs.onSurface
                        floater.isFocused -> cs.onPrimaryContainer
                        floater.isMinimized -> cs.onSurfaceVariant
                        else -> cs.onSurface
                    }
                    val pillBorderColor = when {
                        floater.isFocused -> cs.primary
                        floater.isMinimized -> cs.outlineVariant.copy(alpha = 0.6f)
                        else -> cs.outlineVariant
                    }
                    val stateKey = when {
                        floater.isFocused -> "active"
                        floater.isMinimized -> "minimized"
                        else -> "unfocused"
                    }
                    Row(
                        modifier = Modifier
                            .height(26.dp)
                            .clip(controlShape)
                            .background(pillContainerColor)
                            .then(
                                if (isBevel) {
                                    Modifier
                                        .bevel3DFrame(sunken = floater.isFocused, doubleBevel = false)
                                        .shellTabFocusRing(pillInteractionSource, controlShape)
                                } else {
                                    Modifier.border(1.dp, pillBorderColor, controlShape)
                                },
                            )
                            .clickable(
                                interactionSource = pillInteractionSource,
                                indication = ripple(),
                                role = Role.Button,
                            ) {
                                desktop.onFloaterPillClick(floater.id)
                            }
                            .padding(horizontal = 8.dp)
                            .testTag("desktop_floater_pill_${floater.id}_$stateKey"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (floater.isMinimized) "▪ ${floater.title}" else floater.title,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontStyle = if (floater.isMinimized) FontStyle.Italic else FontStyle.Normal,
                            ),
                            fontWeight = if (floater.isFocused) FontWeight.SemiBold else FontWeight.Normal,
                            color = pillContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 3. CAM HUD toggle
            val camHudInteractionSource = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .height(26.dp)
                    .clip(controlShape)
                    .background(
                        when {
                            isBevel && desktop.camHudActive -> cs.surfaceContainerHigh
                            isBevel -> cs.surface
                            desktop.camHudActive -> cs.primaryContainer
                            else -> cs.surfaceContainerHigh
                        },
                    )
                    .then(
                        if (isBevel) {
                            Modifier
                                .bevel3DFrame(sunken = desktop.camHudActive, doubleBevel = false)
                                .shellTabFocusRing(camHudInteractionSource, controlShape)
                        } else {
                            Modifier.border(
                                1.dp,
                                if (desktop.camHudActive) cs.primary else cs.outlineVariant,
                                controlShape,
                            )
                        },
                    )
                    .clickable(
                        interactionSource = camHudInteractionSource,
                        indication = ripple(),
                        role = Role.Button,
                        onClick = desktop.onToggleCamHud,
                    )
                    .padding(horizontal = 8.dp)
                    .testTag("desktop_taskbar_cam_hud_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Videocam,
                    contentDescription = null,
                    tint = when {
                        isBevel && desktop.camHudActive -> cs.primary
                        isBevel -> cs.onSurfaceVariant
                        desktop.camHudActive -> cs.onPrimaryContainer
                        else -> cs.onSurfaceVariant
                    },
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.shell_desktop_cam_hud),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (desktop.camHudActive && !isBevel) cs.onPrimaryContainer else cs.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // 4. 8 default dock buttons from the 12-item CBTN palette
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState())
                    .testTag("desktop_taskbar_dock_buttons"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                desktop.dockButtons.forEach { btn ->
                    val dockInteractionSource = remember(btn.id) { MutableInteractionSource() }
                    val dockContentDescription = stringResource(btn.id.contentDescriptionRes)
                    Box(
                        modifier = Modifier
                            .height(26.dp)
                            .clip(controlShape)
                            .background(
                                when {
                                    isBevel && btn.active -> cs.surfaceContainerHigh
                                    isBevel -> cs.surface
                                    btn.active -> cs.primaryContainer
                                    else -> cs.surfaceContainerHigh
                                },
                            )
                            .then(
                                if (isBevel) {
                                    Modifier
                                        .bevel3DFrame(sunken = btn.active, doubleBevel = false)
                                        .shellTabFocusRing(dockInteractionSource, controlShape)
                                } else {
                                    Modifier.border(
                                        1.dp,
                                        if (btn.active) cs.primary else cs.outlineVariant,
                                        controlShape,
                                    )
                                },
                            )
                            .semantics { contentDescription = dockContentDescription }
                            .clickable(
                                interactionSource = dockInteractionSource,
                                indication = ripple(),
                                enabled = btn.enabled,
                                role = Role.Button,
                            ) {
                                desktop.onDockButtonClick(btn.id)
                            }
                            .padding(horizontal = 7.dp)
                            .testTag("desktop_dock_btn_${btn.id.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(btn.id.labelRes),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                            ),
                            fontWeight = if (btn.active) FontWeight.Bold else FontWeight.Medium,
                            color = when {
                                isBevel && btn.active -> cs.primary
                                isBevel -> cs.onSurface
                                btn.active -> cs.onPrimaryContainer
                                else -> cs.onSurface
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

internal fun navigateForDesktopFloater(
    floaterId: String,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
) {
    when (floaterId) {
        "chat" -> onSelectDestination(NavDestination.CHAT)

        "radar" -> onSelectDestination(NavDestination.RADAR)

        "map" -> onSelectDestination(NavDestination.MAP)

        "parcel" -> onSelectDestination(NavDestination.PARCEL)

        "objects" -> onSelectDestination(NavDestination.OBJECTS)

        "friends" -> onSelectDestination(NavDestination.FRIENDS)

        "inventory" -> onSelectDestination(NavDestination.INVENTORY)

        "outfits" -> onSelectDestination(NavDestination.OUTFITS)

        "transactions" -> onSelectDestination(NavDestination.TRANSACTIONS)

        "mute_list" -> onSelectDestination(NavDestination.MUTE_LIST)

        "profile" -> host.openOwnProfile()

        "teleport" -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PLACES")
        }

        "groups" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "notices" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "search" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "GRID_SEARCH")
        }

        "settings" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "SETTINGS")
        }

        "cache" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "CACHE")
        }

        "diagnostics" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "DIAGNOSTICS")
        }

        "offline_grid", "grid_console" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "LOCAL_GRID")
        }
    }
}

internal fun executeDesktopMenuAction(
    action: DesktopMenuAction,
    host: ViewerHost,
    session: ViewerSession,
    onOpenAppearance: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
    onToggleFloater: (String) -> Unit,
) {
    val isConnected = session.state.value == ConnectionState.CONNECTED
    when (action) {
        DesktopMenuAction.UploadAsset -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        }

        DesktopMenuAction.TakeSnapshot -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PHOTOTOOLS")
        }

        DesktopMenuAction.OpenPreferences,
        DesktopMenuAction.OpenAbout,
        -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "SETTINGS")
        }

        DesktopMenuAction.OpenAppearance -> onOpenAppearance()

        DesktopMenuAction.Logout -> host.logout()

        DesktopMenuAction.Undo,
        DesktopMenuAction.Redo,
        DesktopMenuAction.ToggleBuildTools,
        DesktopMenuAction.BuildModeFocus,
        DesktopMenuAction.BuildModeMove,
        DesktopMenuAction.BuildModeRotate,
        DesktopMenuAction.BuildModeStretch,
        -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "BUILD_STUDIO")
        }

        DesktopMenuAction.OpenMyProfile -> host.openOwnProfile()

        DesktopMenuAction.OpenOutfits -> onSelectDestination(NavDestination.OUTFITS)

        DesktopMenuAction.OpenAo -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "AO")
        }

        DesktopMenuAction.OpenGestures -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "GESTURES")
        }

        is DesktopMenuAction.ToggleFloater -> onToggleFloater(action.floaterId)

        DesktopMenuAction.TeleportHome -> {
            if (isConnected) {
                session.teleportHome()
            }
        }

        DesktopMenuAction.ToggleWorldMap -> onSelectDestination(NavDestination.MAP)

        DesktopMenuAction.ToggleMiniMap -> {
            val _ = host.requestAppNavigation(tab = "WORLD")
        }

        DesktopMenuAction.OpenPlaces -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PLACES")
        }

        DesktopMenuAction.ToggleFly -> {
            if (isConnected) {
                session.setFlying(!session.isFlying.value)
            }
        }

        DesktopMenuAction.ToggleSit -> {
            if (isConnected) {
                if (session.isSeated.value || session.isGroundSitting.value) {
                    val _ = session.standUp()
                } else {
                    val _ = session.sitOnGround()
                }
            }
        }

        DesktopMenuAction.OpenEnvironment -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "EEP_EDITOR")
        }

        DesktopMenuAction.OpenParcel -> onSelectDestination(NavDestination.PARCEL)

        DesktopMenuAction.OpenScriptDebug -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "SCRIPT_DEBUG")
        }

        DesktopMenuAction.OpenAreaSearch -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "AREA_SEARCH")
        }

        DesktopMenuAction.ShowKeyboardShortcuts -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "CONTROLS")
        }

        DesktopMenuAction.OpenDiagnostics -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "DIAGNOSTICS")
        }

        DesktopMenuAction.OpenAvatarHealth -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "AVATAR_HEALTH")
        }

        DesktopMenuAction.OpenCache -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "CACHE")
        }
    }
}
