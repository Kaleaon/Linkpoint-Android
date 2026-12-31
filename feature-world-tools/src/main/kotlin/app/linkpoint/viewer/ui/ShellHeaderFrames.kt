package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedBorder

val SHELL_COMPACT_RAIL_HEADER_STACK_GAP: Dp = 4.dp

/**
 * Maximum width in [Dp] enforced by [ShellTopBarFrame] when clamped to the leading pane in `BOOK`
 * foldable posture, or `null` when unclamped. Header action bars read this so action buttons fold
 * into overflow according to the clamped bar width rather than the full dual-pane window width.
 */
val LocalShellTopBarMaxWidthDp = compositionLocalOf<Dp?> { null }

/**
 * Shared overflow action button (`>= 48.dp` touch target) exposing all five global header actions
 * (Balance, Notifications, Theme & Layout, My Profile, Log Out) plus the logout confirmation dialog
 * whenever a shell omits its top header bar (either merged into a start rail or collapsed into a
 * compact bottom bar).
 */
@Composable
fun ShellCompactHeaderOverflowMenu(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    triggerTestTag: String = "shell_rail_header_actions_button",
    menuTestTag: String = "shell_rail_header_actions_menu",
    iconTint: Color = LocalContentColor.current,
    triggerMinSize: Dp = 48.dp,
) {
    val unreadCount by state.host.session.unreadNotificationCount.collectAsStateWithLifecycle()
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    val notificationsLabel = if (unreadCount > 0) {
        stringResource(ViewerResourceBridge.stringResByName("shell_topbar_notifications_count", "Notifications (%1\$d)"), unreadCount)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_notifications", "Notifications"))
    }
    val headerActions = listOf(
        OverflowMenuAction(
            label = state.balance,
            icon = LinkpointIcons.System.Wallet,
            onClick = state.onOpenBalance,
            testTag = "topbar_balance_pill",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = notificationsLabel,
            icon = LinkpointIcons.Comms.Notifications,
            onClick = state.host::openNotificationDrawer,
            testTag = "topbar_notifications_menu_item",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = stringResource(ViewerResourceBridge.stringResByName("shell_root_theme_and_layout", "Theme and layout")),
            icon = LinkpointIcons.System.ThemeStudio,
            onClick = state.onOpenAppearance,
            testTag = "topbar_appearance_button",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = stringResource(ViewerResourceBridge.stringResByName("shell_root_my_profile", "My Profile")),
            icon = LinkpointIcons.Avatar.AccountCircle,
            onClick = state.onOpenMyProfile,
            testTag = "topbar_my_profile_button",
            playInteractionSound = false,
        ),
        OverflowMenuAction(
            label = stringResource(ViewerResourceBridge.stringResByName("shell_root_log_out", "Log Out")),
            icon = LinkpointIcons.System.Logout,
            onClick = { showLogoutConfirm = true },
            destructive = true,
            testTag = "topbar_logout_button",
            playInteractionSound = false,
        ),
    )

    ThemedOverflowActionMenu(
        actions = headerActions,
        modifier = modifier,
        contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_preview_more_actions", "More actions")),
        iconTint = iconTint,
        triggerTestTag = triggerTestTag,
        menuTestTag = menuTestTag,
        triggerMinSize = triggerMinSize,
    )

    if (showLogoutConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("shell_root_confirm_logout_title", "Log Out?")),
            message = stringResource(ViewerResourceBridge.stringResByName("shell_root_confirm_logout_message", "Disconnect from the current Second Life / OpenSim session and return to the login screen?")),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_log_out", "Log Out")),
            onConfirm = {
                showLogoutConfirm = false
                state.onLogout()
            },
            onDismiss = { showLogoutConfirm = false },
            confirmTestTag = "topbar_logout_confirm",
        )
    }
}

/**
 * Shared rail-header action section for viewports where the top header bar is omitted and global
 * header actions (Balance, Notifications, Theme & Layout, My Profile, Log Out) fold into the start
 * rail.
 *
 * When [topContent] is provided, it renders centered above the overflow trigger inside a single
 * semantic heading [Column] so narrow slim rails (such as LCARS `76.dp`) give badges the full
 * rail width while keeping the `48.dp` overflow touch target intact.
 */
@Composable
fun ShellCompactRailHeaderSection(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    headerTestTag: String = "shell_compact_rail_header",
    triggerTestTag: String = "shell_rail_header_actions_button",
    menuTestTag: String = "shell_rail_header_actions_menu",
    iconTint: Color = LocalContentColor.current,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    topContent: (@Composable ColumnScope.() -> Unit)? = null,
    topContentSpacing: Dp = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    ),
) {
    if (topContent != null) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .linkpointHeading()
                .testTag(headerTestTag),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(topContentSpacing),
        ) {
            topContent()
            if (leadingContent != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leadingContent()
                    ShellCompactHeaderOverflowMenu(
                        state = state,
                        triggerTestTag = triggerTestTag,
                        menuTestTag = menuTestTag,
                        iconTint = iconTint,
                    )
                }
            } else {
                ShellCompactHeaderOverflowMenu(
                    state = state,
                    triggerTestTag = triggerTestTag,
                    menuTestTag = menuTestTag,
                    iconTint = iconTint,
                )
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .linkpointHeading()
                .testTag(headerTestTag),
            horizontalArrangement = if (leadingContent != null) Arrangement.SpaceEvenly else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leadingContent?.invoke(this)
            ShellCompactHeaderOverflowMenu(
                state = state,
                triggerTestTag = triggerTestTag,
                menuTestTag = menuTestTag,
                iconTint = iconTint,
            )
        }
    }
}

/**
 * Preserves [ErrorRecoveryBanner] at the top of the shell body whenever the top bar is omitted
 * (whether header actions were merged into the start rail or collapsed into the compact bottom
 * bar).
 */
@Composable
fun ShellCompactMergedHeaderContent(
    host: ViewerHost,
    merged: Boolean,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        if (merged) {
            ShellTopBarFrame(
                host = host,
                applyStatusBarsPadding = false,
            ) {}
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

private const val SHELL_STACKED_WORDMARK_LINE_TOP = "LINK"
private const val SHELL_STACKED_WORDMARK_LINE_BOTTOM = "POINT"

/**
 * Shared stacked two-line rail monogram ("LINK" / "POINT") used by architectural rail shells.
 * Renders in [ShellChromeState.layout]'s `displayFontFamily` at `0.2.em` letter spacing, merges
 * descendants under [ViewerResourceBridge.stringResByName("shell_logo_content_description", "Linkpoint logo")], and enforces
 * [ShellChromeState.look]'s text contrast floor against [surfaceColor].
 */
@Composable
fun ShellStackedRailWordmark(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    foregroundColor: Color = MaterialTheme.colorScheme.onSurface,
    surfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val wordmarkColor = ColorContrast.ensureMinContrast(
        fg = foregroundColor,
        bg = surfaceColor,
        minRatio = state.look.textFloor,
    )
    val wordmarkContentDescription = stringResource(ViewerResourceBridge.stringResByName("shell_logo_content_description", "Linkpoint logo"))
    val wordmarkStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = state.layout.displayFontFamily,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.2.em,
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = wordmarkContentDescription
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = SHELL_STACKED_WORDMARK_LINE_TOP,
            style = wordmarkStyle,
            color = wordmarkColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = SHELL_STACKED_WORDMARK_LINE_BOTTOM,
            style = wordmarkStyle,
            color = wordmarkColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Renders a shell header alongside its bottom hairline divider. In compact height ([overlayRule]
 * true), the divider overlays the bottom edge of the header box so the total top bar height stays
 * at or below `48.dp` without shrinking `48.dp` interactive touch targets.
 */
@Composable
fun ShellHeaderWithBottomRule(
    overlayRule: Boolean,
    rule: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (overlayRule) {
        Box(Modifier.fillMaxWidth()) {
            content()
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                rule()
            }
        }
    } else {
        content()
        rule()
    }
}

const val SHELL_TOP_BAR_FRAME_TEST_TAG: String = "shell_top_bar_frame"

/**
 * Shared top-bar frame that anchors [ErrorRecoveryBanner] inside the `Scaffold` `topBar` slot
 * with top and horizontal safe-area insets (status bar, desktop caption bar, and display cutouts)
 * across all 17 shells.
 */
@Composable
fun ShellTopBarFrame(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    containerModifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    applyStatusBarsPadding: Boolean = true,
    applySurfaceTreatment: Boolean = false,
    bannerOutsideSurface: Boolean = false,
    bannerOutsideSurfaceGap: Dp = LocalLinkpointDensity.current.microSpacing,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    glassAlpha: Float = 0.82f,
    cornerRadius: Dp? = null,
    clampToBookLeadingPane: Boolean = true,
    availableWidthDpOverride: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowWidthDp = rememberWindowWidthDp()
    val useStartRail = LocalShellCompactHeightPolicy.current.useStartRail
    val bookLeadingPaneWidthDp = if (clampToBookLeadingPane) {
        rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
    } else {
        null
    }
    var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
    val fallbackRailWidthDp = if (bookLeadingPaneWidthDp != null && useStartRail) {
        rememberAdaptiveRailWidth(
            resolvePackRailBaseWidth(LpLayoutModel.geometryFor(LocalLinkpointLayout.current.key)),
        )
    } else {
        0.dp
    }
    val bookTopBarMaxWidthDp = if (bookLeadingPaneWidthDp != null) {
        resolveBookLeadingPaneCanopyMaxWidth(
            bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
            useStartRail = useStartRail,
            startRailWidthDp = leadingOffsetDp ?: fallbackRailWidthDp,
            horizontalPadding = if (!useStartRail) leadingOffsetDp ?: 0.dp else 0.dp,
        )
    } else {
        null
    }
    val resolvedTopBarMaxWidthDp = availableWidthDpOverride?.coerceAtLeast(0.dp) ?: bookTopBarMaxWidthDp
    val bookClampModifier = if (bookTopBarMaxWidthDp != null) {
        Modifier.widthIn(max = bookTopBarMaxWidthDp)
    } else {
        Modifier
    }
    val statusBarPaddingModifier = when {
        !applyStatusBarsPadding -> Modifier
        bookTopBarMaxWidthDp != null -> Modifier.safeBookLeadingTopBarPadding(useStartRail = useStartRail)
        else -> Modifier.safeTopBarPadding()
    }
    val topBarContent: @Composable () -> Unit = {
        if (!applySurfaceTreatment) {
            Column(
                modifier = bookClampModifier
                    .then(modifier)
                    .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                    .fillMaxWidth()
                    .then(statusBarPaddingModifier),
            ) {
                ErrorRecoveryBanner(host)
                if (contentModifier === Modifier) {
                    content()
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(contentModifier),
                        content = content,
                    )
                }
            }
        } else {
            val cs = MaterialTheme.colorScheme
            val fallbackColor = if (containerColor != Color.Unspecified) containerColor else cs.surfaceContainer
            val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else cs.onSurface
            if (bannerOutsideSurface) {
                val bannerActive = rememberErrorRecoveryBannerActive(host)
                Column(
                    modifier = bookClampModifier
                        .then(modifier)
                        .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                        .fillMaxWidth()
                        .then(statusBarPaddingModifier),
                    verticalArrangement = if (bannerActive && bannerOutsideSurfaceGap > 0.dp) {
                        Arrangement.spacedBy(bannerOutsideSurfaceGap)
                    } else {
                        Arrangement.Top
                    },
                ) {
                    ErrorRecoveryBanner(host)
                    DecoratedChromeSurface(
                        color = fallbackColor,
                        contentColor = resolvedContentColor,
                        shape = shape,
                        border = border,
                        tonalElevation = tonalElevation,
                        shadowElevation = shadowElevation,
                        applySurfaceTreatment = true,
                        glassAlpha = glassAlpha,
                        cornerRadius = cornerRadius ?: if (shape == RectangleShape) 0.dp else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(containerModifier),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(contentModifier),
                            content = content,
                        )
                    }
                }
            } else {
                DecoratedChromeSurface(
                    color = fallbackColor,
                    contentColor = resolvedContentColor,
                    shape = shape,
                    border = border,
                    tonalElevation = tonalElevation,
                    shadowElevation = shadowElevation,
                    applySurfaceTreatment = true,
                    glassAlpha = glassAlpha,
                    cornerRadius = cornerRadius ?: if (shape == RectangleShape) 0.dp else null,
                    modifier = bookClampModifier
                        .fillMaxWidth()
                        .then(containerModifier)
                        .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG),
                ) {
                    Column(
                        modifier = modifier
                            .fillMaxWidth()
                            .then(statusBarPaddingModifier),
                    ) {
                        ErrorRecoveryBanner(host)
                        if (contentModifier === Modifier) {
                            content()
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(contentModifier),
                                content = content,
                            )
                        }
                    }
                }
            }
        }
    }
    if (bookTopBarMaxWidthDp != null) {
        CompositionLocalProvider(LocalShellTopBarMaxWidthDp provides resolvedTopBarMaxWidthDp) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                contentAlignment = Alignment.TopStart,
            ) {
                topBarContent()
            }
        }
    } else if (resolvedTopBarMaxWidthDp != null) {
        CompositionLocalProvider(LocalShellTopBarMaxWidthDp provides resolvedTopBarMaxWidthDp) {
            topBarContent()
        }
    } else {
        topBarContent()
    }
}

/**
 * Shared region title text composable that attaches `Modifier.semantics { heading() }`
 * for consistent TalkBack heading navigation across all 17 shells.
 */
@Composable
fun ShellTitleHeading(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign? = null,
    contentDescription: String? = null,
    semanticText: String? = null,
) {
    val headingModifier = if (semanticText != null) {
        modifier.clearAndSetSemantics {
            heading()
            this.text = AnnotatedString(semanticText)
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
        }
    } else {
        modifier.semantics {
            heading()
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
        }
    }
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign,
        modifier = headingModifier,
    )
}

/**
 * Selectable tab container with background, optional border, content color, and shape-matched
 * focus ring. Uses [Box] instead of non-clickable Material3 [Surface] so pointer events are never
 * intercepted before [shellTabSelectable].
 */
@Composable
fun ShellTabSurface(
    selected: Boolean,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = LocalLinkpointLook.current.navIndicatorShape,
    contentColor: Color = LocalContentColor.current,
    border: BorderStroke? = null,
    contentAlignment: Alignment = Alignment.Center,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(color, shape)
            .then(if (border != null) Modifier.themedBorder(border = border, shape = shape) else Modifier)
            .shellTabSelectable(
                selected = selected,
                shape = shape,
                onClick = onClick,
                interactionSource = interactionSource,
            ),
        contentAlignment = contentAlignment,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}
