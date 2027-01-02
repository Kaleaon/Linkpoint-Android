package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.RetroBevelPolarity
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedPopup
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.resolveWin95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.sharpBevelFrameInset
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val WIN95_CLASSIC_CLOCK_TRAY_MIN_EFFECTIVE_WIDTH_DP: Float = 600f
private val WIN95_START_MENU_SIDEBAR_WIDTH: Dp = 28.dp
private val WIN95_START_MENU_MIN_WIDTH: Dp = 224.dp
private val WIN95_START_MENU_MAX_WIDTH: Dp = 300.dp
private val WIN95_START_MENU_HORIZONTAL_MARGIN: Dp = 16.dp
private val WIN95_START_MENU_TABLETOP_CLEARANCE_MARGIN: Dp = 16.dp

/**
 * Returns `true` when [Win95ClassicShell] has enough horizontal budget on a wide viewport to mount
 * the trailing recessed taskbar clock tray without crowding navigation tabs. Compact phones always
 * return `false`.
 */
internal fun shouldShowWin95ClassicTaskbarClockTray(
    isWide: Boolean,
    viewportWidthDp: Dp?,
    fontScale: Float,
): Boolean {
    if (!isWide) return false
    val widthDp = viewportWidthDp ?: return true
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    return (widthDp.value / safeFontScale) >= WIN95_CLASSIC_CLOCK_TRAY_MIN_EFFECTIVE_WIDTH_DP
}

/**
 * Resolves the active viewport navigation items from [state]'s [NavigationLayoutProjection],
 * selecting [NavigationLayoutProjection.wideItems] on wide viewports and
 * [NavigationLayoutProjection.compactItems] on compact viewports.
 */
internal fun resolveWin95ActiveViewportDestinations(state: ShellChromeState): List<NavDestination> = if (state.isWide) state.navLayout.wideItems else state.navLayout.compactItems

/**
 * Resolves the active non-[NavDestination.MORE] primary destinations for Win95 navigation chrome
 * (Start menu, menu bar, and taskbar) from [state]'s active viewport projection.
 */
internal fun resolveWin95PrimaryDestinations(state: ShellChromeState): List<NavDestination> = resolveWin95ActiveViewportDestinations(state).filterNot { it == NavDestination.MORE }

/**
 * Computes a single non-double-counted unread count for the Win95 recessed taskbar tray cue.
 */
internal fun resolveWin95TrayUnreadCount(state: ShellChromeState): Int {
    val moreCount = state.badgeCount(NavDestination.MORE)
    val directCount = state.badgeCount(NavDestination.CHAT) + state.badgeCount(NavDestination.FRIENDS)
    return maxOf(moreCount, directCount).coerceAtLeast(0)
}

/**
 * Shared Windows 95 Start button and anchored raised double-bevel Start menu popup used across
 * both [Win95ClassicShell] and [DesktopTaskbar].
 *
 * Clicking `win95_start_button` toggles the Start menu popup and depresses the button with
 * [RetroBevelPolarity.SUNKEN] while open (or while [NavDestination.MORE] is active).
 */
@Composable
internal fun Win95StartButtonWithMenu(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val inputModeManager = LocalInputModeManager.current
    var startMenuExpanded by remember { mutableStateOf(false) }
    var pendingStartButtonFocusRestore by remember { mutableStateOf(false) }
    var startButtonHasFocus by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableIntStateOf(0) }
    val startButtonFocusRequester = remember { FocusRequester() }

    LaunchedEffect(startMenuExpanded, pendingStartButtonFocusRestore) {
        if (!startMenuExpanded && pendingStartButtonFocusRestore) {
            pendingStartButtonFocusRestore = false
            repeat(4) {
                if (startButtonHasFocus) return@LaunchedEffect
                val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
                val focused = startButtonFocusRequester.requestFocusSafely()
                if (focused && startButtonHasFocus) return@LaunchedEffect
                withFrameNanos { }
            }
        }
    }

    val startSelected =
        if (state.isWide) {
            state.isWideDestinationActive(NavDestination.MORE)
        } else {
            state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE
        }
    val startActive = startSelected || startMenuExpanded
    val moreBadgeCount = state.badgeCount(NavDestination.MORE)
    val baseExpandedLabel = stringResource(UiComponentsR.string.a11y_state_expanded)
    val baseCollapsedLabel = stringResource(UiComponentsR.string.a11y_state_collapsed)
    val moreUnreadSemantics = if (moreBadgeCount > 0) {
        pluralStringResource(R.plurals.shell_tab_unread_count, moreBadgeCount, moreBadgeCount)
    } else {
        null
    }
    val startExpandedStateLabel = if (moreUnreadSemantics != null) {
        "$baseExpandedLabel, $moreUnreadSemantics"
    } else {
        baseExpandedLabel
    }
    val startCollapsedStateLabel = if (moreUnreadSemantics != null) {
        "$baseCollapsedLabel, $moreUnreadSemantics"
    } else {
        baseCollapsedLabel
    }
    val startInteractionSource = remember { MutableInteractionSource() }
    val startBevelPolarity = rememberRetroBevelPolarity(
        look = state.look,
        interactionSource = startInteractionSource,
        selectedOrChecked = startActive,
    )

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .onSizeChanged { anchorHeightPx = it.height }
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(RectangleShape)
                .background(cs.surface)
                .shellTabFocusRing(startInteractionSource, RectangleShape)
                .retroBevelChrome(look = state.look, polarity = startBevelPolarity)
                .linkpointExpandableSemantics(
                    expanded = startMenuExpanded,
                    role = Role.Button,
                    expandedStateLabel = startExpandedStateLabel,
                    collapsedStateLabel = startCollapsedStateLabel,
                )
                .semantics { selected = startActive }
                .themedInteractiveState(
                    interactionSource = startInteractionSource,
                    enabled = true,
                    shape = RectangleShape,
                    pointerIcon = PointerIcon.Hand,
                    drawBorder = false,
                )
                .focusRequester(startButtonFocusRequester)
                .onFocusChanged { focusState ->
                    startButtonHasFocus = focusState.isFocused
                }
                .onKeyEvent { keyEvent ->
                    if (
                        keyEvent.type == KeyEventType.KeyDown &&
                        (
                            keyEvent.key == Key.Enter ||
                                keyEvent.key == Key.NumPadEnter ||
                                keyEvent.key == Key.Spacebar ||
                                keyEvent.key == Key.DirectionCenter
                            )
                    ) {
                        pendingStartButtonFocusRestore = false
                        startMenuExpanded = !startMenuExpanded
                        true
                    } else {
                        false
                    }
                }
                .focusable(interactionSource = startInteractionSource)
                .audioClickable(
                    interactionSource = startInteractionSource,
                    indication = ripple(),
                    role = Role.Button,
                    // ui-audio-quiet: start menu popup emits menu open and close transition audio
                    sound = null,
                    onClick = {
                        pendingStartButtonFocusRestore = false
                        startMenuExpanded = !startMenuExpanded
                    },
                )
                .padding(horizontal = density.compactSpacing, vertical = density.microSpacing)
                .testTag("win95_start_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.TilesGrid,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(R.string.shell_classic_start),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ShellTabBadge(
                count = state.badgeCount(NavDestination.MORE),
                destination = NavDestination.MORE,
                active = startActive,
            )
        }

        if (startMenuExpanded) {
            Win95StartMenuPopup(
                state = state,
                anchorHeightPx = anchorHeightPx,
                onDismissRequest = { startMenuExpanded = false },
                onDismissWithFocusRestore = {
                    pendingStartButtonFocusRestore = true
                    startMenuExpanded = false
                },
            )
        }
    }
}

@Composable
private fun Win95StartMenuPopup(
    state: ShellChromeState,
    anchorHeightPx: Int,
    onDismissRequest: () -> Unit,
    onDismissWithFocusRestore: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val posture = LocalWindowPosture.current
    val compactAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
    val viewportWidthDp = state.viewportWidthDp ?: with(density) { windowSize.width.toDp() }
    val viewportHeightDp = with(density) { windowSize.height.toDp() }
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
        viewportWidthDp = viewportWidthDp,
        posture = posture,
        layoutDirection = layoutDirection,
    )
    val activeHorizontalBudgetDp = when {
        posture.isBook -> listOfNotNull(bookLeadingPaneWidthDp, compactAvailableWidthDp).minOrNull() ?: viewportWidthDp
        compactAvailableWidthDp != null -> minOf(viewportWidthDp, compactAvailableWidthDp)
        else -> viewportWidthDp
    }
    val rawMaxWidth = (activeHorizontalBudgetDp - WIN95_START_MENU_HORIZONTAL_MARGIN).coerceAtLeast(48.dp)
    val popupMaxWidth = if (posture.isBook) {
        rawMaxWidth.coerceAtMost(WIN95_START_MENU_MAX_WIDTH)
    } else {
        rawMaxWidth.coerceIn(200.dp, WIN95_START_MENU_MAX_WIDTH)
    }
    val popupMinWidth = minOf(WIN95_START_MENU_MIN_WIDTH, popupMaxWidth)
    val defaultPopupMaxHeight = (viewportHeightDp * 0.72f).coerceAtLeast(180.dp)
    val tabletopLowerPaneHeightDp = if (posture.isTabletop) {
        val safePanePx = resolveHingeSafeOverlayPane(
            posture = posture,
            containerWidthPx = with(density) { viewportWidthDp.toPx() },
            containerHeightPx = with(density) { viewportHeightDp.toPx() },
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            layoutDirection = layoutDirection,
            density = density.density,
        )
        if (safePanePx.isConstrained && safePanePx.postureKind == DevicePostureKind.TABLETOP) {
            with(density) { safePanePx.heightPx.toDp() }
        } else {
            null
        }
    } else {
        null
    }
    val popupMaxHeight = if (tabletopLowerPaneHeightDp != null) {
        val anchorHeightDp = with(density) { anchorHeightPx.toDp() }.coerceAtLeast(48.dp)
        val bottomNavInsetDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
        val tabletopBudgetDp =
            (tabletopLowerPaneHeightDp - anchorHeightDp - bottomNavInsetDp - WIN95_START_MENU_TABLETOP_CLEARANCE_MARGIN)
                .coerceAtLeast(48.dp)
        minOf(defaultPopupMaxHeight, tabletopBudgetDp)
    } else {
        defaultPopupMaxHeight
    }
    val titlebarColors = resolveWin95TitlebarGradientColors(
        colorScheme = cs,
        highContrast = state.look.highContrast,
    )
    val primaryDestinations = remember(state.isWide, state.navLayout) {
        resolveWin95PrimaryDestinations(state)
    }

    val guestHandoffActive = state.host.guestHandoffState.collectAsStateWithLifecycle().value.active
    val onUnlockGuestHandoff = rememberGuestHandoffUnlockAction(
        host = state.host,
        snackbarHostState = state.snack,
    )

    ThemedPopup(
        onDismissRequest = onDismissRequest,
        alignment = Alignment.BottomStart,
        offset = IntOffset(0, -anchorHeightPx),
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = false,
            dismissOnClickOutside = true,
        ),
        playTransitionSound = true,
        autoEmitOpen = true,
        lifecycleKey = Unit,
    ) {
        val popupInputModeManager = LocalInputModeManager.current
        val totalItemCount = primaryDestinations.size + if (guestHandoffActive) 2 else 5
        val itemFocusRequesters = remember(totalItemCount) {
            List(totalItemCount) { FocusRequester() }
        }
        var activeItemIndex by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            val _ = popupInputModeManager.requestInputMode(InputMode.Keyboard)
            val _ = itemFocusRequesters.firstOrNull()?.requestFocusSafely()
        }
        Box(
            modifier = Modifier
                .widthIn(min = popupMinWidth, max = popupMaxWidth)
                .heightIn(max = popupMaxHeight)
                .background(cs.surface)
                .retroBevelChrome(
                    look = state.look,
                    polarity = RetroBevelPolarity.RAISED,
                    doubleBevel = true,
                )
                .sharpBevelFrameInset(look = state.look, layout = state.layout)
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val moveFocusTo: (Int) -> Boolean = { targetIndex ->
                        if (itemFocusRequesters.isNotEmpty()) {
                            val clamped = targetIndex.coerceIn(0, itemFocusRequesters.lastIndex)
                            activeItemIndex = clamped
                            val _ = popupInputModeManager.requestInputMode(InputMode.Keyboard)
                            val _ = itemFocusRequesters[clamped].requestFocusSafely()
                            true
                        } else {
                            false
                        }
                    }
                    when (keyEvent.key) {
                        Key.DirectionDown -> {
                            val current = activeItemIndex.coerceIn(0, itemFocusRequesters.lastIndex)
                            moveFocusTo((current + 1) % itemFocusRequesters.size)
                        }

                        Key.DirectionUp -> {
                            val current = activeItemIndex.coerceIn(0, itemFocusRequesters.lastIndex)
                            moveFocusTo((current - 1 + itemFocusRequesters.size) % itemFocusRequesters.size)
                        }

                        Key.Home, Key.MoveHome -> moveFocusTo(0)

                        Key.MoveEnd -> moveFocusTo(itemFocusRequesters.lastIndex)

                        Key.Escape, Key.Back -> {
                            onDismissWithFocusRestore()
                            dismiss()
                            true
                        }

                        else -> false
                    }
                }
                .testTag("win95_start_menu_popup"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
            ) {
                // Classic Windows 95 vertical branding sidebar
                val menuDensity = LocalLinkpointDensity.current
                Box(
                    modifier = Modifier
                        .width(WIN95_START_MENU_SIDEBAR_WIDTH)
                        .fillMaxHeight()
                        .background(Brush.verticalGradient(listOf(titlebarColors.end, titlebarColors.start)))
                        .padding(vertical = menuDensity.listSpacing)
                        .testTag("win95_start_menu_sidebar"),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Text(
                        text = stringResource(R.string.shell_classic_start_sidebar_brand),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = titlebarColors.content,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clearAndSetSemantics {}
                            .verticalRotatedCounterClockwise()
                            .graphicsLayer { rotationZ = -90f },
                    )
                }

                // Single flat grouped column with dividers (no nested cascading submenus)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 2.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                            .testTag("win95_start_menu_destinations_group"),
                    ) {
                        primaryDestinations.forEachIndexed { index, dest ->
                            Win95StartMenuItem(
                                label = localizedTabLabel(dest, useRailLabel = true),
                                icon = dest.icon,
                                selected = state.isDestinationActive(dest),
                                destination = dest,
                                badgeCount = state.badgeCount(dest),
                                // ui-audio-quiet: destination switch audio is dispatched centrally on route change
                                playInteractionSound = false,
                                focusRequester = itemFocusRequesters[index],
                                onFocused = { activeItemIndex = index },
                                onClick = {
                                    onDismissRequest()
                                    state.onSelectDestination(dest)
                                },
                                modifier = Modifier.testTag("win95_start_menu_item_${dest.testTagKey}"),
                            )
                        }

                        ThemedHorizontalDivider(modifier = Modifier.padding(horizontal = menuDensity.compactSpacing, vertical = 2.dp))

                        val moreItemIndex = primaryDestinations.size
                        Win95StartMenuItem(
                            label = stringResource(R.string.shell_classic_menu_more_hub),
                            icon = NavDestination.MORE.icon,
                            selected = state.isDestinationActive(NavDestination.MORE),
                            destination = NavDestination.MORE,
                            badgeCount = state.badgeCount(NavDestination.MORE),
                            // ui-audio-quiet: destination switch audio is dispatched centrally on route change
                            playInteractionSound = false,
                            focusRequester = itemFocusRequesters[moreItemIndex],
                            onFocused = { activeItemIndex = moreItemIndex },
                            onClick = {
                                onDismissRequest()
                                state.onSelectDestination(NavDestination.MORE)
                            },
                            modifier = Modifier.testTag("win95_start_menu_item_more"),
                        )
                    }

                    ThemedHorizontalDivider(modifier = Modifier.padding(horizontal = menuDensity.compactSpacing, vertical = 2.dp))

                    if (guestHandoffActive) {
                        val unlockItemIndex = primaryDestinations.size + 1
                        Win95StartMenuItem(
                            label = stringResource(R.string.guest_handoff_topbar_unlock_action),
                            icon = LinkpointIcons.System.Locked,
                            selected = false,
                            // ui-audio-quiet: biometric unlock prompt handles transition feedback
                            playInteractionSound = false,
                            focusRequester = itemFocusRequesters[unlockItemIndex],
                            onFocused = { activeItemIndex = unlockItemIndex },
                            onClick = {
                                onDismissRequest()
                                onUnlockGuestHandoff()
                            },
                            modifier = Modifier.testTag("win95_start_menu_item_unlock_guest_handoff"),
                        )
                    } else {
                        val appearanceItemIndex = primaryDestinations.size + 1
                        Win95StartMenuItem(
                            label = stringResource(R.string.shell_desktop_theme_studio),
                            icon = LinkpointIcons.System.ThemeStudio,
                            selected = false,
                            focusRequester = itemFocusRequesters[appearanceItemIndex],
                            onFocused = { activeItemIndex = appearanceItemIndex },
                            onClick = {
                                onDismissRequest()
                                state.onOpenAppearance()
                            },
                            modifier = Modifier.testTag("win95_start_menu_item_appearance"),
                        )

                        val balanceItemIndex = primaryDestinations.size + 2
                        Win95StartMenuItem(
                            label = stringResource(R.string.shell_classic_menu_balance),
                            icon = LinkpointIcons.System.Wallet,
                            selected = false,
                            focusRequester = itemFocusRequesters[balanceItemIndex],
                            onFocused = { activeItemIndex = balanceItemIndex },
                            onClick = {
                                onDismissRequest()
                                state.onOpenBalance()
                            },
                            modifier = Modifier.testTag("win95_start_menu_item_balance"),
                        )

                        val profileItemIndex = primaryDestinations.size + 3
                        Win95StartMenuItem(
                            label = stringResource(R.string.shell_root_my_profile),
                            icon = LinkpointIcons.Avatar.Profile,
                            selected = false,
                            focusRequester = itemFocusRequesters[profileItemIndex],
                            onFocused = { activeItemIndex = profileItemIndex },
                            onClick = {
                                onDismissRequest()
                                state.onOpenMyProfile()
                            },
                            modifier = Modifier.testTag("win95_start_menu_item_profile"),
                        )

                        ThemedHorizontalDivider(modifier = Modifier.padding(horizontal = menuDensity.compactSpacing, vertical = 2.dp))

                        val logoutItemIndex = primaryDestinations.size + 4
                        Win95StartMenuItem(
                            label = stringResource(R.string.shell_root_log_out),
                            icon = LinkpointIcons.System.Logout,
                            selected = false,
                            focusRequester = itemFocusRequesters[logoutItemIndex],
                            onFocused = { activeItemIndex = logoutItemIndex },
                            onClick = {
                                onDismissRequest()
                                state.onLogout()
                            },
                            modifier = Modifier.testTag("win95_start_menu_item_logout"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Win95StartMenuItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destination: NavDestination? = null,
    badgeCount: Int = 0,
    playInteractionSound: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val performUiAudio = rememberUiAudioPerformer()
    val interactionSource = remember { MutableInteractionSource() }
    val itemBackground = if (selected) cs.surfaceContainerHigh else cs.surface

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RectangleShape)
            .background(itemBackground)
            .shellTabFocusRing(interactionSource, RectangleShape)
            .then(
                if (destination != null) {
                    Modifier.semantics { this.selected = selected }
                } else {
                    Modifier
                },
            )
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = true,
                shape = RectangleShape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = false,
            )
            .focusRequester(focusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    onFocused()
                }
            }
            .onKeyEvent { keyEvent ->
                if (
                    keyEvent.type == KeyEventType.KeyDown &&
                    (
                        keyEvent.key == Key.Enter ||
                            keyEvent.key == Key.NumPadEnter ||
                            keyEvent.key == Key.Spacebar ||
                            keyEvent.key == Key.DirectionCenter
                        )
                ) {
                    if (playInteractionSound) {
                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                    }
                    onClick()
                    true
                } else {
                    false
                }
            }
            .linkpointBringIntoViewOnFocus()
            .focusable(interactionSource = interactionSource)
            .audioClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Button,
                sound = if (playInteractionSound) UiInteractionSound.BUTTON_TAP else null,
                onClick = onClick,
            )
            .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) cs.primary else cs.onSurface,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (destination != null) {
            ShellTabBadge(
                count = badgeCount,
                destination = destination,
                active = selected,
                activeTabContainerColor = if (selected) itemBackground else Color.Unspecified,
                testTag = "win95_start_menu_badge_${destination.testTagKey}",
            )
        }
    }
}

/**
 * Shared recessed Windows 95 taskbar system tray well displaying `clockText` (falling back to
 * `"—"` when blank) and an optional compact unread indicator when [unreadCount] is positive.
 */
@Composable
internal fun Win95TaskbarClockTray(
    clockText: String,
    unreadCount: Int,
    modifier: Modifier = Modifier,
    look: ResolvedLook = LocalLinkpointLook.current,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val resolvedClock = clockText.ifBlank { "—" }
    val unreadLabel = formatShellBadgeCount(unreadCount)

    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(RectangleShape)
            .background(cs.surface)
            .retroBevelChrome(
                look = look,
                polarity = RetroBevelPolarity.SUNKEN,
                doubleBevel = false,
            )
            .padding(horizontal = density.listSpacing, vertical = density.microSpacing)
            .testTag("win95_taskbar_clock_tray"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        if (unreadLabel != null) {
            val unreadSemantics = pluralStringResource(R.plurals.shell_tab_unread_count, unreadCount, unreadCount)
            Row(
                modifier = Modifier
                    .testTag("win95_taskbar_tray_unread")
                    .clearAndSetSemantics { contentDescription = unreadSemantics },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Notifications,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = unreadLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = resolvedClock,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("win95_taskbar_clock_text"),
        )
    }
}

private fun Modifier.verticalRotatedCounterClockwise(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minHeight,
            maxWidth = constraints.maxHeight,
            minHeight = constraints.minWidth,
            maxHeight = constraints.maxWidth,
        ),
    )
    layout(placeable.height, placeable.width) {
        placeable.place(
            x = -(placeable.width - placeable.height) / 2,
            y = (placeable.width - placeable.height) / 2,
        )
    }
}
