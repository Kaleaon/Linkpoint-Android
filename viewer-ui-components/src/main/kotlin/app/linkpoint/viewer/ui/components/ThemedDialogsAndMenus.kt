package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuBoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalFrostedCompositeEnvelope
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.LocalHostImeVisible
import app.linkpoint.viewer.ui.LocalKeypadMode
import app.linkpoint.viewer.ui.LocalSoftKeyRegistry
import app.linkpoint.viewer.ui.RegisterSoftKeys
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.ui.SoftKeyPriority
import app.linkpoint.viewer.ui.dispatchComposeKeyEvent
import app.linkpoint.viewer.ui.rememberEffectiveImeVisible
/**
 * Accessible layout-pack modal alert dialog built on [ThemedDialog].
 *
 * Applies active layout-pack chrome (`modalChromeTokens`, `themedChromeSurfaceDecoration`,
 * `PanelSpineContainer`), TalkBack `paneTitle`, initial header focus and restoration via
 * [NonModalPanelFocusEffect], Escape dismissal via [shouldDismissOverlayOnKeyEvent],
 * `safeAreaChromePadding()`, `imePadding()`, optional vertical body scrolling via [scrollableBody],
 * `Modifier.semantics { heading() }` on [title], and 48dp minimum action button heights.
 */
@Composable
fun ThemedAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color = Color.Unspecified,
    iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    tonalElevation: Dp = Dp.Unspecified,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    canDismiss: Boolean = true,
    paneTitleText: String = viewerStringResource("shell_dialog_pane_title", "Dialog"),
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    ThemedDialog(
        onDismissRequest = onDismissRequest,
        headerContent = { style, focusRequester, _ ->
            if (style.topStripHeight > 0.dp) {
                val hostMetrics = LocalChromeTopStripHostMetrics.current
                val resolvedLook = LocalLinkpointLook.current
                val resolvedSurfaceBg = hostMetrics?.surfaceBackground
                    ?: containerColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
                    ?: style.containerColor.takeIf { it.alpha > 0f }
                    ?: resolvedLook.panelSurface
                ChromeTopAccentStrip(
                    height = style.topStripHeight,
                    accentColor = accentColor,
                    surfaceBackground = resolvedSurfaceBg,
                    outerBorderThickness = hostMetrics?.outerBorderThickness ?: 0.dp,
                    chromeFloor = resolvedLook.chromeFloor,
                    testTag = "alert_dialog_top_strip",
                )
            }
            if (icon != null || title != null) {
                val headerBgModifier = when {
                    style.useMacAquaPinstripeHeader -> Modifier.macAquaPinstripe()

                    style.headerBackground != Color.Transparent && style.headerGradientEnd != null -> Modifier.background(
                        Brush.horizontalGradient(listOf(style.headerBackground, style.headerGradientEnd)),
                    )

                    style.headerBackground != Color.Transparent -> Modifier.background(style.headerBackground)

                    else -> Modifier
                }
                val resolvedTitleColor = if (titleContentColor != Color.Unspecified) {
                    titleContentColor
                } else {
                    style.titleColor
                }
                val resolvedIconColor = if (iconContentColor != Color.Unspecified) {
                    iconContentColor
                } else {
                    resolvedTitleColor
                }
                val headerSpacing = if (style.headerSpacing > 0.dp) style.headerSpacing else 10.dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(headerBgModifier)
                        .padding(style.headerPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(headerSpacing),
                ) {
                    PanelLeadingDecoration(
                        badge = style.leadingBadge,
                        accentColor = style.leadingBadgeColor,
                    )
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides resolvedIconColor) {
                            icon()
                        }
                    }
                    if (title != null) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .linkpointFocusable()
                                .then(Modifier.semantics { heading() }),
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides resolvedTitleColor,
                                LocalTextStyle provides style.titleStyle,
                            ) {
                                title()
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .focusRequester(focusRequester)
                                .linkpointFocusable(),
                        )
                    }
                }
                PanelDividerRule(style)
            } else {
                Box(
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .linkpointFocusable(),
                )
            }
        },
        modifier = modifier,
        accentColor = accentColor,
        shape = shape,
        containerColor = containerColor,
        contentColor = textContentColor,
        tonalElevation = tonalElevation,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        paneTitleText = paneTitleText,
        properties = properties,
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        dismissButton = dismissButton?.let { dismissContent ->
            {
                Box(
                    modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    dismissContent()
                }
            }
        },
        confirmButton = {
            Box(
                modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
                contentAlignment = Alignment.Center,
            ) {
                confirmButton()
            }
        },
        content = text?.let { bodyContent ->
            {
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyMedium) {
                    bodyContent()
                }
            }
        },
    )
}

/**
 * Accessible layout-pack modal alert dialog with a plain [String] [title] formatted through
 * [PanelChromeStyle.formatTitle] to match sibling [ThemedDialog] and [ThemedBottomSheet] headers.
 *
 * Preserves the raw unformatted [title] as TalkBack `contentDescription` whenever the active
 * layout pack alters casing or adds brackets, defaults [paneTitleText] to [title], attaches
 * `Modifier.semantics { heading() }` and initial header focus, and enforces 48dp minimum action
 * button heights.
 */
@Composable
fun ThemedAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color = Color.Unspecified,
    iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    tonalElevation: Dp = Dp.Unspecified,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    scrollableBody: Boolean = true,
    compactHeightScrollAdaptive: Boolean = true,
    canDismiss: Boolean = true,
    paneTitleText: String = title,
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    ThemedDialog(
        onDismissRequest = onDismissRequest,
        headerContent = { style, focusRequester, _ ->
            if (style.topStripHeight > 0.dp) {
                val hostMetrics = LocalChromeTopStripHostMetrics.current
                val resolvedLook = LocalLinkpointLook.current
                val resolvedSurfaceBg = hostMetrics?.surfaceBackground
                    ?: containerColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
                    ?: style.containerColor.takeIf { it.alpha > 0f }
                    ?: resolvedLook.panelSurface
                ChromeTopAccentStrip(
                    height = style.topStripHeight,
                    accentColor = accentColor,
                    surfaceBackground = resolvedSurfaceBg,
                    outerBorderThickness = hostMetrics?.outerBorderThickness ?: 0.dp,
                    chromeFloor = resolvedLook.chromeFloor,
                    testTag = "alert_dialog_top_strip",
                )
            }
            val formattedTitle = style.formatTitle(title)
            val headerBgModifier = when {
                style.useMacAquaPinstripeHeader -> Modifier.macAquaPinstripe()

                style.headerBackground != Color.Transparent && style.headerGradientEnd != null -> Modifier.background(
                    Brush.horizontalGradient(listOf(style.headerBackground, style.headerGradientEnd)),
                )

                style.headerBackground != Color.Transparent -> Modifier.background(style.headerBackground)

                else -> Modifier
            }
            val resolvedTitleColor = if (titleContentColor != Color.Unspecified) {
                titleContentColor
            } else {
                style.titleColor
            }
            val resolvedIconColor = if (iconContentColor != Color.Unspecified) {
                iconContentColor
            } else {
                resolvedTitleColor
            }
            val headerSpacing = if (style.headerSpacing > 0.dp) style.headerSpacing else 10.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(headerBgModifier)
                    .padding(style.headerPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(headerSpacing),
            ) {
                PanelLeadingDecoration(
                    badge = style.leadingBadge,
                    accentColor = style.leadingBadgeColor,
                )
                if (icon != null) {
                    CompositionLocalProvider(LocalContentColor provides resolvedIconColor) {
                        icon()
                    }
                }
                Text(
                    text = formattedTitle,
                    style = style.titleStyle,
                    color = resolvedTitleColor,
                    maxLines = if (formattedTitle.any { it.isWhitespace() }) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .linkpointFocusable()
                        .semantics {
                            heading()
                            if (formattedTitle != title) {
                                contentDescription = title
                            }
                        },
                )
            }
            PanelDividerRule(style)
        },
        modifier = modifier,
        accentColor = accentColor,
        shape = shape,
        containerColor = containerColor,
        contentColor = textContentColor,
        tonalElevation = tonalElevation,
        scrollableBody = scrollableBody,
        compactHeightScrollAdaptive = compactHeightScrollAdaptive,
        paneTitleText = paneTitleText,
        properties = properties,
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        dismissButton = dismissButton?.let { dismissContent ->
            {
                Box(
                    modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    dismissContent()
                }
            }
        },
        confirmButton = {
            Box(
                modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
                contentAlignment = Alignment.Center,
            ) {
                confirmButton()
            }
        },
        content = text?.let { bodyContent ->
            {
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyMedium) {
                    bodyContent()
                }
            }
        },
    )
}

/**
 * Resolved container tokens applied by [ThemedDropdownMenu] and [ThemedExposedDropdownMenu].
 *
 * Consumes WCAG 2.2 AA contrast-verified [ResolvedLook] panel tokens so popup menus match
 * sharp, beveled, framed, tonal, and translucent layout packs instead of default Material 3 chrome.
 */
data class ThemedDropdownContainerStyle(
    val shape: Shape,
    val containerColor: Color,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val border: BorderStroke?,
    val surfaceTreatment: SurfaceTreatment = SurfaceTreatment.STANDARD,
    val showCrtBrackets: Boolean = false,
)

fun resolveThemedDropdownContainerStyle(look: ResolvedLook): ThemedDropdownContainerStyle {
    val shadowElevation = look.overlayShadowElevation
    val border = if (LookResolver.toolPanelChromeFor(look.navChrome).frameOwnsOuterBorder) {
        null
    } else {
        look.panelBorder
            ?: look.viewportOverlayBorder
            ?: if (look.look.card == CardStyle.CAP) {
                val rawBorderColor = if (look.cardAccentBarColor != Color.Transparent) {
                    look.cardAccentBarColor
                } else {
                    look.outlinedButtonBorder
                }
                val contrastBorderColor = ColorContrast.ensureMinContrast(
                    rawBorderColor,
                    look.viewportOverlaySurface,
                    look.chromeFloor,
                )
                look.borderStroke(color = contrastBorderColor, width = look.lcars.hudSurfaceBorderWidth)
            } else {
                null
            }
    }
    val containerColor = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        look.viewportOverlaySurface.copy(alpha = 1f)
    } else {
        look.viewportOverlaySurface
    }
    return ThemedDropdownContainerStyle(
        shape = look.panelShape,
        containerColor = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = shadowElevation,
        border = border,
        surfaceTreatment = look.surfaceTreatment,
        showCrtBrackets = look.look.card == CardStyle.CRT,
    )
}

fun resolveThemedDropdownSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    containerColor: Color = resolveThemedDropdownContainerStyle(look).containerColor,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp? = null,
    border: BorderStroke? = null,
    useDefaultBorder: Boolean = border == null,
): Pair<ThemedDropdownContainerStyle, ThemedSurfaceBackdropPolicy> {
    val style = resolveThemedDropdownContainerStyle(look)
    val policy = resolveThemedSurfaceBackdropPolicy(
        surfaceTreatment = style.surfaceTreatment,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled,
        resolvedContainerColor = containerColor,
        defaultBorder = style.border,
        callerBorder = border,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation ?: style.shadowElevation,
        isSharpBevel = LookResolver.isSharpBevel(look),
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
        chromeProfile = look.chromeProfile,
    )
    return style to policy
}

fun resolveThemedDropdownCornerRadius(
    shape: Shape,
    layout: LayoutPack,
): Dp {
    val defaultCornerRadius = if (layout.cornerLarge > 0.dp) layout.cornerLarge else 12.dp
    return resolveThemedSurfaceUniformCornerRadius(shape) ?: defaultCornerRadius
}

@Composable
fun Modifier.themedDropdownSurfaceTreatment(
    style: ThemedDropdownContainerStyle,
    containerColor: Color,
    surfacePolicy: ThemedSurfaceBackdropPolicy,
    shape: Shape,
): Modifier {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val uniformCornerRadius = resolveThemedDropdownCornerRadius(shape, layout)
    val effectiveCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.topStart, asymmetricCornerRadii.topEnd)
    } else {
        uniformCornerRadius
    }
    val effectiveBottomCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.bottomStart, asymmetricCornerRadii.bottomEnd)
    } else {
        uniformCornerRadius
    }
    val treatmentModifier = Modifier.themedSurfaceTreatment(
        surfaceTreatment = style.surfaceTreatment,
        resolvedContainer = containerColor,
        isLight = lp.isLight,
        colorScheme = cs,
        cornerRadius = effectiveCornerRadius,
        bevelThickness = bevelThicknessFor(look, layout),
        glassEnabled = glassEnabled,
        useShaderBackdrop = surfacePolicy.useShaderBackdrop,
        frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
        frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
        glossRimBorderColor = surfacePolicy.glossRimBorderColor,
        overlayColor = look.paletteOverlayColor,
        overlayOpacity = look.paletteOverlayOpacity,
        overlayBlendMode = look.paletteOverlayBlendMode,
        isSharpBevel = LookResolver.isSharpBevel(layout),
        bottomCornerRadius = effectiveBottomCornerRadius,
        drawRim = surfacePolicy.surfaceBorder == null,
        cornerRadii = asymmetricCornerRadii,
        doubleBevel = look.retroControlBevel.doubleBevel,
        minChromeContrast = look.chromeFloor,
    )
    val decorated = treatmentModifier.rememberChromeSurfaceFrame(
        pack = layout,
        colorScheme = cs,
        containerColor = containerColor,
        accentColor = cs.primary,
        chamferSize = 8.dp,
        cornerRadius = effectiveCornerRadius,
        bottomCornerRadius = effectiveBottomCornerRadius,
        cornerRadii = asymmetricCornerRadii,
        includePipBoyBrackets = style.showCrtBrackets,
        includeCyberpunkCornerTicks = true,
        highContrast = look.highContrast,
    )
    return this.then(decorated)
}

/**
 * Shared `onPreviewKeyEvent` handler for popup/dropdown windows ([ThemedDropdownMenu],
 * [ThemedPopup], and [ThemedExposedDropdownMenu]) that forwards hardware soft keys to
 * [SoftKeyHost] before exiting active D-pad capture or handling Escape/Back dismissal.
 */
private fun Modifier.popupOverlayPreviewKeyEvent(
    softKeyRegistry: SoftKeyHost?,
    focusedView: android.view.View,
    isImeVisible: Boolean,
    dpadCaptureCoordinator: DpadCaptureCoordinator,
    canDismiss: Boolean,
    onDismiss: () -> Unit,
): Modifier = onPreviewKeyEvent { keyEvent ->
    if (
        softKeyRegistry?.dispatchComposeKeyEvent(
            keyEvent,
            focusedView = focusedView,
            isImeVisible = isImeVisible,
        ) == true
    ) {
        true
    } else if (
        isDpadCaptureExitKey(keyEvent.key, keyEvent.type) &&
        dpadCaptureCoordinator.tryExitActiveCapture()
    ) {
        true
    } else if (shouldDismissOverlayOnKeyEvent(keyEvent.key, keyEvent.type, canDismiss)) {
        onDismiss()
        true
    } else {
        false
    }
}

/**
 * Shared soft-key registration and [LocalDpadCaptureCoordinator] provider for popup windows so
 * hardware soft keys close only the active popup and restore the parent bar on dismissal.
 */
@Composable
private fun PopupOverlaySoftKeyHost(
    enabled: Boolean,
    canDismiss: Boolean,
    dpadCaptureCoordinator: DpadCaptureCoordinator,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val selectSoftKeyLabel = viewerStringResource("shell_soft_key_select", "Select")
    val closeSoftKeyLabel = viewerStringResource("shell_soft_key_close", "Close")
    val keypadMode = LocalKeypadMode.current
    val inputModeManager = LocalInputModeManager.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(enabled, keypadMode.isKeypadActive) {
        if (enabled && keypadMode.isKeypadActive) {
            androidx.compose.runtime.withFrameNanos { }
            inputModeManager.requestInputMode(InputMode.Keyboard)
            focusManager.moveFocus(FocusDirection.Next)
        }
    }
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = if (canDismiss) {
            SoftKeyAction(
                label = closeSoftKeyLabel,
                // ui-audio-primitive: onDismiss emits modal close transition audio
                sound = null,
                allowDuringTextInput = true,
                onInvoke = onDismiss,
            )
        } else {
            null
        },
        enabled = enabled,
        priority = SoftKeyPriority.MODAL,
    )
    CompositionLocalProvider(LocalDpadCaptureCoordinator provides dpadCaptureCoordinator) {
        content()
    }
}

/**
 * Look-driven wrapper around Material 3 [DropdownMenu].
 *
 * Defaults [shape], [containerColor], [border], [tonalElevation], and [shadowElevation] from
 * [LocalLinkpointLook] so popup menus inherit the active layout pack's corner profile,
 * contrast-verified border, surface color, active [SurfaceTreatment], and pack-conditional shadow.
 */
@Composable
fun ThemedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = LocalLinkpointLook.current.panelShape,
    containerColor: Color = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).containerColor,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).shadowElevation,
    border: BorderStroke? = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).border,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val defaultStyle = resolveThemedDropdownContainerStyle(look)
    val (style, surfacePolicy) = resolveThemedDropdownSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border?.takeUnless { it == defaultStyle.border },
        useDefaultBorder = border == defaultStyle.border,
    )
    val surfaceModifier = Modifier.themedDropdownSurfaceTreatment(
        style = style,
        containerColor = containerColor,
        surfacePolicy = surfacePolicy,
        shape = shape,
    )
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = expanded,
        canDismiss = expanded,
        lifecycleKey = expanded,
        autoEmitOpen = false,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val handleDismissRequest: () -> Unit = {
        transitionAudio.emitCloseOnce()
        currentOnDismissRequest()
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val hostImeVisible = rememberEffectiveImeVisible()
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    // ui-audio-primitive: ThemedDropdownMenu wraps Material3 DropdownMenu with menu audio
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismissRequest()
            }
        },
        modifier = modifier.then(surfaceModifier),
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = shape,
        containerColor = surfacePolicy.surfaceColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = surfacePolicy.surfaceBorder,
    ) {
        CompositionLocalProvider(LocalHostImeVisible provides hostImeVisible) {
            val popupView = LocalView.current
            val imeVisible = rememberEffectiveImeVisible()
            PopupOverlaySoftKeyHost(
                enabled = expanded,
                canDismiss = properties.dismissOnBackPress,
                dpadCaptureCoordinator = dpadCaptureCoordinator,
                onDismiss = handleDismissRequest,
            ) {
                val isAeroGlossHost = style.surfaceTreatment == SurfaceTreatment.GLOSS &&
                    containerColor != Color.Transparent
                CompositionLocalProvider(LocalAeroGlossHost provides isAeroGlossHost) {
                    FrostedBackdropScope(
                        active = surfacePolicy.useShaderBackdrop && look.surfaceTreatment == SurfaceTreatment.FROSTED,
                        containerTint = containerColor,
                        rawContentColor = cs.onSurface,
                        glassAlpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    ) {
                        GlossedBackdropScope(
                            active = isAeroGlossHost,
                            containerColor = containerColor,
                            rawContentColor = MaterialTheme.colorScheme.onSurface,
                            containerAlpha = containerColor.alpha,
                        ) {
                            Column(
                                modifier = Modifier
                                    .sharpBevelFrameInset(look = look, layout = layout)
                                    .popupOverlayPreviewKeyEvent(
                                        softKeyRegistry = softKeyRegistry,
                                        focusedView = popupView,
                                        isImeVisible = imeVisible,
                                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                                        canDismiss = properties.dismissOnBackPress,
                                        onDismiss = handleDismissRequest,
                                    ),
                            ) {
                                content()
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Scope exposed to [ThemedPopup] content so explicit close controls (such as a popover Done button)
 * can invoke the same one-shot close-audio and dismissal path as Escape, Back, or outside-tap.
 */
interface ThemedPopupScope {
    fun dismiss()
}

/**
 * Audio-wired wrapper around Compose [Popup] that integrates [rememberModalTransitionAudioController],
 * one-shot dismissal guards, [ProvideModalTransitionAudioScope], and Escape/Back dismissal,
 * mirroring [ThemedDropdownMenu].
 *
 * Set [autoEmitOpen] to `true` for standalone popovers that own their open cue
 * ([UiInteractionSound.DRAWER_OPEN]), or keep `false` when the trigger button already plays its
 * own tap cue.
 */
@Composable
fun ThemedPopup(
    onDismissRequest: () -> Unit,
    alignment: Alignment = Alignment.TopStart,
    offset: IntOffset = IntOffset(0, 0),
    properties: PopupProperties = PopupProperties(focusable = true),
    playTransitionSound: Boolean = true,
    autoEmitOpen: Boolean = false,
    lifecycleKey: Any? = Unit,
    content: @Composable ThemedPopupScope.() -> Unit,
) {
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = properties.dismissOnBackPress || properties.dismissOnClickOutside,
        lifecycleKey = lifecycleKey,
        autoEmitOpen = autoEmitOpen,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    var dismissDispatched by remember(lifecycleKey) { mutableStateOf(false) }
    val handleDismissRequest: () -> Unit = {
        if (!dismissDispatched) {
            dismissDispatched = true
            transitionAudio.emitCloseOnce()
            currentOnDismissRequest()
        }
    }
    val currentHandleDismiss by rememberUpdatedState(handleDismissRequest)
    val popupScope = remember {
        object : ThemedPopupScope {
            override fun dismiss() {
                currentHandleDismiss()
            }
        }
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val hostImeVisible = rememberEffectiveImeVisible()
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    // ui-audio-primitive: ThemedPopup wraps Compose Popup with overlay audio
    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismissRequest()
            }
        },
        properties = properties,
    ) {
        CompositionLocalProvider(LocalHostImeVisible provides hostImeVisible) {
            val popupView = LocalView.current
            val imeVisible = rememberEffectiveImeVisible()
            PopupOverlaySoftKeyHost(
                enabled = true,
                canDismiss = properties.dismissOnBackPress,
                dpadCaptureCoordinator = dpadCaptureCoordinator,
                onDismiss = handleDismissRequest,
            ) {
                Box(
                    modifier = Modifier.popupOverlayPreviewKeyEvent(
                        softKeyRegistry = softKeyRegistry,
                        focusedView = popupView,
                        isImeVisible = imeVisible,
                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                        canDismiss = properties.dismissOnBackPress,
                        onDismiss = handleDismissRequest,
                    ),
                ) {
                    ProvideModalTransitionAudioScope(transitionAudio) {
                        CompositionLocalProvider(
                            LocalFrostedBackdropHost provides false,
                            LocalAeroGlossHost provides false,
                            LocalFrostedCompositeEnvelope provides emptyList(),
                            LocalEmbeddedInPanelSpine provides false,
                            LocalPanelSpineHeaderHeightReporter provides null,
                        ) {
                            popupScope.content()
                        }
                    }
                }
            }
        }
    }
}

/**
 * Audio-aware wrapper around Material 3 [ExposedDropdownMenuBox].
 *
 * Emits [UiInteractionSound.DRAWER_OPEN] when expanding the menu so exposed dropdown triggers
 * emit consistent interface audio alongside [ThemedExposedDropdownMenu] and
 * [ThemedDropdownMenuItem].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedExposedDropdownMenuBox(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    playInteractionSound: Boolean = true,
    content: @Composable ExposedDropdownMenuBoxScope.() -> Unit,
) {
    val performUiAudio = rememberUiAudioPerformer()
    val currentExpanded by rememberUpdatedState(expanded)
    val currentOnExpandedChange by rememberUpdatedState(onExpandedChange)
    // ui-audio-primitive: ThemedExposedDropdownMenuBox wraps Material3 ExposedDropdownMenuBox with menu audio
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { nextExpanded ->
            if (playInteractionSound && nextExpanded && !currentExpanded) {
                performUiAudio(UiInteractionSound.DRAWER_OPEN)
            }
            currentOnExpandedChange(nextExpanded)
        },
        modifier = modifier,
        content = content,
    )
}

/**
 * Look-driven wrapper around Material 3 [ExposedDropdownMenuBoxScope.ExposedDropdownMenu].
 *
 * Applies the same [LocalLinkpointLook] panel shape, surface, border, [SurfaceTreatment], and
 * elevation tokens as [ThemedDropdownMenu] so exposed dropdown popups match their styled trigger fields.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExposedDropdownMenuBoxScope.ThemedExposedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    matchTextFieldWidth: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.panelShape,
    containerColor: Color = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).containerColor,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).shadowElevation,
    border: BorderStroke? = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).border,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val defaultStyle = resolveThemedDropdownContainerStyle(look)
    val (style, surfacePolicy) = resolveThemedDropdownSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border?.takeUnless { it == defaultStyle.border },
        useDefaultBorder = border == defaultStyle.border,
    )
    val surfaceModifier = Modifier.themedDropdownSurfaceTreatment(
        style = style,
        containerColor = containerColor,
        surfacePolicy = surfacePolicy,
        shape = shape,
    )
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = expanded,
        canDismiss = expanded,
        lifecycleKey = expanded,
        autoEmitOpen = false,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val handleDismissRequest: () -> Unit = {
        transitionAudio.emitCloseOnce()
        currentOnDismissRequest()
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val hostImeVisible = rememberEffectiveImeVisible()
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    // ui-audio-primitive: ThemedExposedDropdownMenu wraps Material3 ExposedDropdownMenu with menu audio
    ExposedDropdownMenu(
        expanded = expanded,
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismissRequest()
            }
        },
        modifier = modifier
            .semantics { testTagsAsResourceId = true }
            .then(surfaceModifier),
        scrollState = scrollState,
        matchTextFieldWidth = matchTextFieldWidth,
        shape = shape,
        containerColor = surfacePolicy.surfaceColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = surfacePolicy.surfaceBorder,
    ) {
        CompositionLocalProvider(LocalHostImeVisible provides hostImeVisible) {
            val popupView = LocalView.current
            val imeVisible = rememberEffectiveImeVisible()
            PopupOverlaySoftKeyHost(
                enabled = expanded,
                canDismiss = true,
                dpadCaptureCoordinator = dpadCaptureCoordinator,
                onDismiss = handleDismissRequest,
            ) {
                val isAeroGlossHost = style.surfaceTreatment == SurfaceTreatment.GLOSS &&
                    containerColor != Color.Transparent
                CompositionLocalProvider(LocalAeroGlossHost provides isAeroGlossHost) {
                    FrostedBackdropScope(
                        active = surfacePolicy.useShaderBackdrop && look.surfaceTreatment == SurfaceTreatment.FROSTED,
                        containerTint = containerColor,
                        rawContentColor = cs.onSurface,
                        glassAlpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    ) {
                        GlossedBackdropScope(
                            active = isAeroGlossHost,
                            containerColor = containerColor,
                            rawContentColor = MaterialTheme.colorScheme.onSurface,
                            containerAlpha = containerColor.alpha,
                        ) {
                            Column(
                                modifier = Modifier
                                    .sharpBevelFrameInset(look = look, layout = layout)
                                    .popupOverlayPreviewKeyEvent(
                                        softKeyRegistry = softKeyRegistry,
                                        focusedView = popupView,
                                        isImeVisible = imeVisible,
                                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                                        canDismiss = true,
                                        onDismiss = handleDismissRequest,
                                    ),
                            ) {
                                content()
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Focus-ring-aware wrapper around Material 3 [DropdownMenuItem].
 *
 * Wires a shared [MutableInteractionSource] into both [DropdownMenuItem] and
 * [Modifier.linkpointFocusRingIndicator] using the active look's [app.linkpoint.viewer.theme.ResolvedLook.tileShape]
 * while enforcing a >= 48.dp minimum height (WCAG 2.2 SC 2.4.7, 1.4.11, 2.4.13, 2.5.8).
 * Optional [selected] and [stateDescription] expose selection or state semantics to assistive
 * technologies (WCAG 2.2 SC 4.1.2). When [selected] is `true`, applies a default themed selected
 * container tint and contrast-verified content colors from [ThemedControlStateTokens] while still
 * allowing callers to override [colors] or supply custom icons.
 */
@Composable
fun ThemedDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    selected: Boolean? = null,
    stateDescription: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val stateTokens = rememberThemedControlStateTokens()
    val resolvedColors = colors ?: resolveThemedDropdownMenuItemColors(look, cs, selected, stateTokens)
    val resolvedContentPadding = contentPadding ?: look.densityTokens.menuItemContentPadding
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed = if (isSkeuomorphBevel) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val applySkeuomorphRecessedBevel = isSkeuomorphBevel &&
        !highContrast &&
        (selected == true || (enabled && isPressed))
    val stateSemantics = buildThemedButtonStateSemantics(
        selected = selected,
        stateDescription = stateDescription,
    )
    val sizedModifier = modifier
        .then(
            if (stateSemantics != null) {
                Modifier.semantics(properties = stateSemantics)
            } else {
                Modifier
            },
        )
        .defaultMinSize(minHeight = look.densityTokens.minTouchTarget)
        .minimumInteractiveComponentSize()
        .then(
            if (selected == true) {
                Modifier.background(stateTokens.dropdownSelectedContainerColor, look.tileShape)
            } else {
                Modifier
            },
        )
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = look.tileShape,
            stateTokens = stateTokens,
        )
        .linkpointFocusRingIndicator(resolvedInteractionSource, shape = look.tileShape)
        .then(
            if (applySkeuomorphRecessedBevel) {
                Modifier.skeuomorphRoundedBevelForShape(
                    shape = look.tileShape,
                    fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(10.dp),
                    raised = false,
                    drawRim = false,
                    enabled = enabled,
                )
            } else {
                Modifier
            },
        )

    CompositionLocalProvider(LocalFocusRingShape provides look.tileShape) {
        // ui-audio-primitive: ThemedDropdownMenuItem wraps Material3 DropdownMenuItem with UI audio
        DropdownMenuItem(
            text = text,
            onClick = {
                if (playInteractionSound) {
                    sound?.let(performUiAudio)
                }
                onClick()
            },
            modifier = sizedModifier,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            enabled = enabled,
            colors = resolvedColors,
            contentPadding = resolvedContentPadding,
            interactionSource = resolvedInteractionSource,
        )
    }
}
