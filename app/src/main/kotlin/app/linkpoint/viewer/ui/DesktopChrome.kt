package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointShapes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.bevel3DFrame

internal fun formatDesktopClockTime(timestampMs: Long = System.currentTimeMillis()): String = LocaleFormatters.formatLocalizedShortTime(timestampMs)

internal val DESKTOP_MENU_BAR_HEIGHT = 32.dp
internal val DESKTOP_CHROME_TASKBAR_HEIGHT = 40.dp
internal val DESKTOP_DROPDOWN_MIN_WIDTH = 216.dp
internal val DESKTOP_DROPDOWN_ITEM_MIN_HEIGHT = 32.dp
internal val DESKTOP_CHAT_INPUT_MIN_WIDTH = 260.dp
internal val DESKTOP_CHAT_INPUT_MAX_WIDTH = 340.dp
internal val DESKTOP_CHAT_INPUT_HEIGHT = 26.dp
internal val DESKTOP_FLOATER_PILLS_MIN_WIDTH = 120.dp
private val DESKTOP_TASKBAR_CAM_HUD_RESERVE = 120.dp
private val DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD = 40.dp
private val DESKTOP_TASKBAR_WIDE_BREAKPOINT = 1024.dp

internal data class DesktopTaskbarWidthCaps(
    val chatMinWidth: Dp,
    val chatMaxWidth: Dp,
    val dockMaxWidth: Dp,
)

/**
 * Computes responsive width caps for the unweighted Nearby Chat form and dock buttons strip in
 * [DesktopTaskbar] so the weighted floater-pills strip always retains visible width.
 */
internal fun resolveDesktopTaskbarWidthCaps(taskbarWidth: Dp): DesktopTaskbarWidthCaps {
    val chatMinWidth = if (taskbarWidth >= DESKTOP_TASKBAR_WIDE_BREAKPOINT) {
        DESKTOP_CHAT_INPUT_MIN_WIDTH
    } else {
        (taskbarWidth * 0.24f).coerceIn(140.dp, DESKTOP_CHAT_INPUT_MIN_WIDTH)
    }
    val chatMaxWidth = if (taskbarWidth >= DESKTOP_TASKBAR_WIDE_BREAKPOINT) {
        DESKTOP_CHAT_INPUT_MAX_WIDTH
    } else {
        (taskbarWidth * 0.28f).coerceIn(160.dp, DESKTOP_CHAT_INPUT_MAX_WIDTH)
    }
    val dockMaxWidth = (
        taskbarWidth -
            chatMaxWidth -
            DESKTOP_FLOATER_PILLS_MIN_WIDTH -
            DESKTOP_TASKBAR_CAM_HUD_RESERVE -
            DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD
        ).coerceAtLeast(160.dp)
    return DesktopTaskbarWidthCaps(
        chatMinWidth = chatMinWidth,
        chatMaxWidth = chatMaxWidth,
        dockMaxWidth = dockMaxWidth,
    )
}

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
    val isBevel = state.look.surfaceTreatment == SurfaceTreatment.BEVEL
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DESKTOP_MENU_BAR_HEIGHT)
            .height(IntrinsicSize.Min)
            .then(
                if (isBevel) {
                    Modifier.bevel3DFrame(sunken = false, doubleBevel = false)
                } else {
                    Modifier
                },
            )
            .testTag("desktop_menu_bar"),
        color = cs.surfaceContainer,
        contentColor = cs.onSurface,
        border = if (isBevel) null else BorderStroke(1.dp, cs.outlineVariant),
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
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                val isBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL
                val isSharpBevel = isBevel && look.cornerProfile == CornerProfile.SHARP
                val controlShape = if (isSharpBevel) RectangleShape else LocalLinkpointShapes.current.extraSmall
                val bevelRadius = if (isSharpBevel) 0.dp else layout.cornerSmall
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(controlShape)
                        .background(
                            when {
                                isOpen -> cs.primaryContainer
                                else -> cs.surfaceContainer.copy(alpha = 0f)
                            },
                        )
                        .then(
                            if (isBevel && isOpen) {
                                Modifier.bevel3DFrame(
                                    sunken = true,
                                    doubleBevel = false,
                                    cornerRadius = bevelRadius,
                                )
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
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .testTag("desktop_menu_header_${menuId.testTagKey}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = menuId.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isOpen || isFocusedHeader) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isOpen) cs.onPrimaryContainer else cs.onSurface,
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
                    modifier = Modifier
                        .widthIn(min = DESKTOP_DROPDOWN_MIN_WIDTH)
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
                                    text = item.label,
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
internal fun DesktopMenuTelemetryStrip(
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
) {
    val cs = MaterialTheme.colorScheme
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

    val isBevel = state.look.surfaceTreatment == SurfaceTreatment.BEVEL
    val isSharpBevel = isBevel && state.look.cornerProfile == CornerProfile.SHARP
    val bevelCornerRadius = if (isSharpBevel) 0.dp else state.layout.cornerSmall

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .imePadding(),
    ) {
        val widthCaps = resolveDesktopTaskbarWidthCaps(maxWidth)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DESKTOP_CHROME_TASKBAR_HEIGHT)
                .height(IntrinsicSize.Min)
                .then(
                    if (isBevel) {
                        Modifier.bevel3DFrame(sunken = false, doubleBevel = false)
                    } else {
                        Modifier
                    },
                )
                .testTag("desktop_taskbar"),
            color = cs.surfaceContainer,
            contentColor = cs.onSurface,
            border = if (isBevel) null else BorderStroke(1.dp, cs.outlineVariant),
        ) {
            val controlShape = if (isSharpBevel) RectangleShape else LocalLinkpointShapes.current.extraSmall
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1. Inline Nearby Chat form (responsive width cap, 26dp minimum height, SAY submit)
                Row(
                    modifier = Modifier
                        .widthIn(min = widthCaps.chatMinWidth, max = widthCaps.chatMaxWidth)
                        .heightIn(min = DESKTOP_CHAT_INPUT_HEIGHT)
                        .height(IntrinsicSize.Min)
                        .clip(controlShape)
                        .background(cs.surface)
                        .then(
                            if (isBevel) {
                                Modifier.bevel3DFrame(
                                    sunken = true,
                                    doubleBevel = false,
                                    cornerRadius = bevelCornerRadius,
                                )
                            } else {
                                Modifier.border(1.dp, cs.outlineVariant, controlShape)
                            },
                        )
                        .testTag("desktop_taskbar_chat_form"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 8.dp, vertical = 2.dp),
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
                            .background(cs.primary)
                            .then(
                                if (isBevel) {
                                    Modifier.bevel3DFrame(
                                        sunken = false,
                                        doubleBevel = false,
                                        cornerRadius = bevelCornerRadius,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(role = Role.Button, onClick = submitNearbyChat)
                            .padding(horizontal = 10.dp)
                            .testTag("desktop_taskbar_chat_say"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.shell_desktop_say_button),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = cs.onPrimary,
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
                        val pillContainerColor = when {
                            floater.isFocused -> cs.primaryContainer
                            floater.isMinimized -> cs.surfaceContainerLow
                            else -> cs.surfaceContainerHigh
                        }
                        val pillContentColor = when {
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
                                .heightIn(min = DESKTOP_CHAT_INPUT_HEIGHT)
                                .clip(controlShape)
                                .background(pillContainerColor)
                                .then(
                                    if (isBevel) {
                                        Modifier.bevel3DFrame(
                                            sunken = floater.isFocused,
                                            doubleBevel = false,
                                            cornerRadius = bevelCornerRadius,
                                        )
                                    } else {
                                        Modifier.border(1.dp, pillBorderColor, controlShape)
                                    },
                                )
                                .clickable(role = Role.Button) {
                                    desktop.onFloaterPillClick(floater.id)
                                }
                                .padding(horizontal = 8.dp, vertical = 2.dp)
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
                Row(
                    modifier = Modifier
                        .heightIn(min = DESKTOP_CHAT_INPUT_HEIGHT)
                        .clip(controlShape)
                        .background(if (desktop.camHudActive) cs.primaryContainer else cs.surfaceContainerHigh)
                        .then(
                            if (isBevel) {
                                Modifier.bevel3DFrame(
                                    sunken = desktop.camHudActive,
                                    doubleBevel = false,
                                    cornerRadius = bevelCornerRadius,
                                )
                            } else {
                                Modifier.border(
                                    1.dp,
                                    if (desktop.camHudActive) cs.primary else cs.outlineVariant,
                                    controlShape,
                                )
                            },
                        )
                        .clickable(role = Role.Button, onClick = desktop.onToggleCamHud)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .testTag("desktop_taskbar_cam_hud_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = null,
                        tint = if (desktop.camHudActive) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.shell_desktop_cam_hud),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (desktop.camHudActive) cs.onPrimaryContainer else cs.onSurface,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                // 4. 8 default dock buttons from the 12-item CBTN palette
                Row(
                    modifier = Modifier
                        .widthIn(max = widthCaps.dockMaxWidth)
                        .fillMaxHeight()
                        .horizontalScroll(rememberScrollState())
                        .testTag("desktop_taskbar_dock_buttons"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    desktop.dockButtons.forEach { btn ->
                        Box(
                            modifier = Modifier
                                .heightIn(min = DESKTOP_CHAT_INPUT_HEIGHT)
                                .clip(controlShape)
                                .background(if (btn.active) cs.primaryContainer else cs.surfaceContainerHigh)
                                .then(
                                    if (isBevel) {
                                        Modifier.bevel3DFrame(
                                            sunken = btn.active,
                                            doubleBevel = false,
                                            cornerRadius = bevelCornerRadius,
                                        )
                                    } else {
                                        Modifier.border(
                                            1.dp,
                                            if (btn.active) cs.primary else cs.outlineVariant,
                                            controlShape,
                                        )
                                    },
                                )
                                .clickable(enabled = btn.enabled, role = Role.Button) {
                                    desktop.onDockButtonClick(btn.id)
                                }
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                .testTag("desktop_dock_btn_${btn.id.id}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = btn.id.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                ),
                                fontWeight = if (btn.active) FontWeight.Bold else FontWeight.Medium,
                                color = if (btn.active) cs.onPrimaryContainer else cs.onSurface,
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
