package app.linkpoint.viewer.ui.components

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.LocalShellOverlayInsets

fun resolveToolPanelCloseIconTint(
    tint: Color,
    closeEnabled: Boolean,
    closeStyle: PanelCloseStyle,
    stateTokens: ThemedControlStateTokens,
    hostBackgroundColor: Color? = null,
): Color {
    if (closeEnabled) return tint
    val rawDisabled = tint.copy(alpha = stateTokens.disabledAlpha)
    if (closeStyle != PanelCloseStyle.ICON_BUTTON) return rawDisabled
    val hostBg = hostBackgroundColor?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha >= 1f
    }?.copy(alpha = 1f) ?: return stateTokens.iconButtonDisabledContentColor
    val composited = ColorContrast.compositeOver(rawDisabled, hostBg)
    return ColorContrast.ensureMinContrast(
        fg = composited,
        bg = hostBg,
        minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
    )
}

@Composable
fun ToolPanelCloseButton(
    onClose: () -> Unit,
    contentDescription: String,
    closeStyle: PanelCloseStyle,
    tint: Color,
    iconSize: Dp?,
    closeTestTag: String? = null,
    playInteractionSound: Boolean = true,
    closeEnabled: Boolean = true,
    hostBackgroundColor: Color? = LocalThemedContainerBackgroundColor.current,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val effectiveTint = resolveToolPanelCloseIconTint(
        tint = tint,
        closeEnabled = closeEnabled,
        closeStyle = closeStyle,
        stateTokens = stateTokens,
        hostBackgroundColor = hostBackgroundColor,
    )
    val handleClose = {
        if (closeEnabled) {
            if (playInteractionSound) {
                performUiAudio(UiInteractionSound.BUTTON_TAP)
            }
            onClose()
        }
    }
    val tagModifier = Modifier.testTag(closeTestTag ?: "tool_panel_close")
    when (closeStyle) {
        PanelCloseStyle.ICON_BUTTON -> ThemedIconButton(
            onClick = handleClose,
            enabled = closeEnabled,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .minimumInteractiveComponentSize()
                .then(tagModifier),
            // ui-audio-quiet: handleClose emits panel close transition audio
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = contentDescription,
                tint = effectiveTint,
                modifier = if (iconSize != null) Modifier.size(iconSize) else Modifier,
            )
        }

        PanelCloseStyle.BEVELED_SQUARE -> {
            val look = LocalLinkpointLook.current
            val retroBevel = look.retroControlBevel
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val squareSize = if (retroBevel.enabled) retroBevel.closeButtonSize else 28.dp
            val bevelThickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp
            val raised = resolveRetroCloseBevelRaised(isPressed = isPressed, tokens = retroBevel)
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .themedInteractiveState(
                        interactionSource = interactionSource,
                        enabled = closeEnabled,
                        shape = RectangleShape,
                        drawBorder = false,
                    )
                    .linkpointFocusRingIndicator(interactionSource, shape = RectangleShape)
                    .audioClickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = false),
                        enabled = closeEnabled,
                        role = Role.Button,
                        // ui-audio-quiet: handleClose emits panel close transition audio
                        sound = null,
                        onClick = handleClose,
                    )
                    .then(tagModifier),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(squareSize)
                        .clip(RectangleShape)
                        .themedEnabledState(closeEnabled)
                        .then(
                            if (retroBevel.enabled) {
                                Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = if (raised) RetroBevelPolarity.RAISED else RetroBevelPolarity.PRESSED,
                                )
                            } else {
                                Modifier.bevel3DFrame(raised = raised, thickness = bevelThickness) // guardrail-allow-raw-bevel3d: non-retro BEVELED_SQUARE fallback
                            },
                        )
                        .background(cs.surfaceContainer)
                        .testTag("tool_panel_close_bevel_square"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = contentDescription,
                        tint = tint,
                        modifier = Modifier.size(iconSize ?: 13.dp),
                    )
                }
            }
        }
    }
}

fun resolveRetroCloseBevelRaised(
    isPressed: Boolean,
    tokens: RetroControlBevelTokens,
): Boolean = if (isPressed) tokens.sunkenPolarity else tokens.raisedPolarity

private fun resolveRawToolPanelBorder(
    nestedInFrostedHost: Boolean,
    nestedInAeroGlossHost: Boolean,
    nestedInsetContainerColor: Color?,
    resolvedLook: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    defaultBorder: BorderStroke?,
): BorderStroke? = when {
    nestedInFrostedHost && nestedInsetContainerColor != null -> resolveNestedFrostedChromeInsetBorder(
        look = resolvedLook,
        colorScheme = colorScheme,
        isLight = isLight,
        insetColor = nestedInsetContainerColor,
    )

    nestedInAeroGlossHost && nestedInsetContainerColor != null -> resolveNestedAeroGlossChromeInsetBorder(
        look = resolvedLook,
        colorScheme = colorScheme,
        isLight = isLight,
        baseSurface = resolvedLook.panelSurface,
        insetColor = nestedInsetContainerColor,
    )

    else -> defaultBorder
}

private fun resolveEffectiveToolPanelBorder(
    suppressOuterBorder: Boolean,
    pack: LayoutPack,
    nestedInFrostedHost: Boolean,
    nestedInAeroGlossHost: Boolean,
    nestedInsetContainerColor: Color?,
    resolvedLook: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    defaultBorder: BorderStroke?,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
    inAeroGlossHost: Boolean,
): BorderStroke? {
    if (suppressOuterBorder) return null
    val rawPanelBorder = resolveRawToolPanelBorder(
        nestedInFrostedHost = nestedInFrostedHost,
        nestedInAeroGlossHost = nestedInAeroGlossHost,
        nestedInsetContainerColor = nestedInsetContainerColor,
        resolvedLook = resolvedLook,
        colorScheme = colorScheme,
        isLight = isLight,
        defaultBorder = defaultBorder,
    )
    return resolveChromeSurfaceBorder(
        pack = pack,
        border = rawPanelBorder,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
}

val LocalEmbeddedInFloater = compositionLocalOf { false }

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all Linkpoint [LayoutPack]s and all Ktheme palettes without a single hardcoded color.
 */
@Composable
fun ThemedToolPanel(
    title: String,
    modifier: Modifier = Modifier,
    titleTestTag: String? = null,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onClose: (() -> Unit)? = null,
    closeTestTag: String? = null,
    closeContentDescription: String? = null,
    closeEnabled: Boolean = true,
    showBody: Boolean = true,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
    headerActions: (@Composable () -> Unit)? = null,
    headerActionCount: Int = if (headerActions != null) 1 else 0,
    enableReaderTypographyToggle: Boolean = false,
    headerFocusRequester: FocusRequester? = LocalPanelHeaderFocusRequester.current,
    scrollableBody: Boolean = false,
    compactHeightScrollAdaptive: Boolean = true,
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    embeddedInSheet: Boolean = false,
    embeddedInFloater: Boolean = false,
    playCloseSound: Boolean = !embeddedInSheet && !embeddedInFloater && !LocalModalTransitionAudioActive.current,
    playToggleSound: Boolean = true,
    fillHeight: Boolean = false,
    weightBody: Boolean = false,
    bodyPaddingOverride: PaddingValues? = null,
    bodySpacingOverride: Dp? = null,
    bodyFocusModifier: Modifier = Modifier,
    applyReadingMeasure: Boolean = true,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
    stargateChevronIndex: Int? = null,
    stargateChevronTestTag: String = "tool_panel_stargate_chevron_accent",
    suppressOuterBorder: Boolean = false,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val nestedInFrostedHost = inFrostedHost && glassEnabled && resolvedLook.surfaceTreatment == SurfaceTreatment.FROSTED
    val nestedInAeroGlossHost = inAeroGlossHost && resolvedLook.surfaceTreatment == SurfaceTreatment.GLOSS
    val nestedInHost = nestedInFrostedHost || nestedInAeroGlossHost
    val nestedInsetContainerColor =
        if (nestedInHost) resolveFrostedInsetContainerColor(colorScheme = cs, isLight = lp.isLight) else null
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val resolvedCloseContentDescription = closeContentDescription ?: viewerStringResource("shell_chrome_close_named_cd", "Close %1\$s", title)
    val effectiveEmbeddedInFloater = embeddedInFloater && !embeddedInSheet
    val effectiveShowBody = showBody && (!collapsible || expanded)
    val inheritedLargeType = LocalLargeTypeEnabled.current
    val inheritedDyslexiaMode = app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled.current
    var readerLargeText by rememberSaveable(enableReaderTypographyToggle) {
        mutableStateOf(inheritedLargeType)
    }
    var readerDyslexiaMode by rememberSaveable(enableReaderTypographyToggle, inheritedDyslexiaMode) {
        mutableStateOf(inheritedDyslexiaMode)
    }
    val effectiveHeaderActionSlotCount =
        (if (enableReaderTypographyToggle) 2 else 0) +
            (if (headerActions != null) headerActionCount.coerceAtLeast(1) else 0)
    val effectiveHeaderActions: (@Composable () -> Unit)? = if (enableReaderTypographyToggle) {
        {
            ReaderTypographyToggle(
                largeText = readerLargeText,
                onToggle = { readerLargeText = it },
                playInteractionSound = playToggleSound,
            )
            ReaderDyslexiaToggle(
                dyslexiaEnabled = readerDyslexiaMode,
                onToggle = { readerDyslexiaMode = it },
                playInteractionSound = playToggleSound,
            )
            headerActions?.invoke()
        }
    } else {
        headerActions
    }
    val reducedMotion = rememberReducedMotionEnabled()
    val modalTransitionCloseAudio = LocalModalTransitionCloseAudio.current
    val resolvedOnClose: (() -> Unit)? = onClose?.let { closeCallback ->
        {
            if (closeEnabled) {
                modalTransitionCloseAudio?.invoke()
                closeCallback()
            }
        }
    }

    // Split-pane hosts (e.g. Swiss NonWorldDetailSidePane) suppress the panel's outer border and
    // rim so the scaffold divider acts as the sole hairline rule.
    val effectiveBorder = resolveEffectiveToolPanelBorder(
        suppressOuterBorder = suppressOuterBorder,
        pack = pack,
        nestedInFrostedHost = nestedInFrostedHost,
        nestedInAeroGlossHost = nestedInAeroGlossHost,
        nestedInsetContainerColor = nestedInsetContainerColor,
        resolvedLook = resolvedLook,
        colorScheme = cs,
        isLight = lp.isLight,
        defaultBorder = style.border,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
    val effectiveContainerColor = resolveChromeSurfaceContainerColor(
        pack = pack,
        fallbackContainerColor = nestedInsetContainerColor ?: resolvedLook.panelSurface,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
    val elevation = if (nestedInHost) {
        ChromeElevation(tonal = 0.dp, shadow = 0.dp)
    } else {
        chromeElevationFor(
            shadowPolicy = style.shadowPolicy,
            elevatedShadow = 8.dp,
            bevelShadow = 2.dp,
            isTransparentSurface = effectiveContainerColor == Color.Transparent,
            flatOverlayChrome = style.flatOverlayChrome,
            suppressTonalElevation = style.suppressTonalElevation,
        )
    }
    val decorationKind = resolveChromeSurfaceDecorationKind(
        pack = pack,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
    val porcelainOwnsFill = decorationKind == ChromeSurfaceDecorationKind.AQUA_PORCELAIN &&
        effectiveContainerColor != Color.Transparent
    val baseSurfaceModifier = if (embeddedInSheet || effectiveEmbeddedInFloater) {
        modifier
    } else {
        modifier.semantics { paneTitle = title }
    }
    // On unconstrained flat postures (fillWindowWhenUnconstrained = false),
    // HingeSafeModalFrame applies [baseSurfaceModifier] to its outermost Box so
    // parent-data modifiers (Row/Column weight, align) remain visible to the
    // panel's parent (e.g. LoginScreen wide-split Row). On hinge-constrained
    // BOOK/TABLETOP postures, HingeSafeModalFrame keeps its outer measurement
    // host at fillMaxSize() and applies [baseSurfaceModifier] inside the
    // resolved safe pane so caller sizing modifiers constrain the panel surface
    // without shrinking the hinge-safe host.
    val surfaceModifier = Modifier
        .fillMaxWidth()
        .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
        .then(
            if (porcelainOwnsFill && elevation.shadow > 0.dp) {
                Modifier.shadow(elevation = elevation.shadow, shape = style.shape, clip = false)
            } else {
                Modifier
            },
        )
        .rememberThemedChromeSurfaceDecoration(
            pack = pack,
            accentColor = accentColor,
            colorScheme = cs,
            glassAlpha = 0.82f,
            containerColorOverride = effectiveContainerColor.takeIf { porcelainOwnsFill },
            drawRim = !suppressOuterBorder && effectiveBorder == null,
            glassEnabled = glassEnabled,
            topSurfaceColor = style.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent },
            frameContainerColor = resolvedLook.panelSurface,
            frameSurfaceBackground = effectiveContainerColor,
            paintPorcelainBaseFill = porcelainOwnsFill,
        )

    val panelColumn: @Composable (Modifier) -> Unit = { colModifier ->
        val containerModifier = colModifier.then(
            if (!embeddedInSheet && !embeddedInFloater && style.outerPadding > 0.dp) Modifier.padding(style.outerPadding) else Modifier,
        )
        val maxMeasure = resolvePanelReadingMeasure(
            lookMeasure = resolvedLook.measure,
            applyReadingMeasure = applyReadingMeasure,
            widthPolicy = widthPolicy,
        )
        val headerSlot: @Composable () -> Unit = {
            if (effectiveEmbeddedInFloater) {
                val hasSubtitle = !subtitle.isNullOrBlank()
                if (hasSubtitle || effectiveHeaderActions != null) {
                    val layoutDirection = LocalLayoutDirection.current
                    val effectivePadding = bodyPaddingOverride ?: style.bodyPadding
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        Row(
                            modifier = Modifier
                                .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                                .fillMaxWidth()
                                .padding(
                                    start = effectivePadding.calculateStartPadding(layoutDirection),
                                    end = effectivePadding.calculateEndPadding(layoutDirection),
                                    top = effectivePadding.calculateTopPadding(),
                                )
                                .testTag("tool_panel_embedded_status_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(
                                if (style.headerSpacing > 0.dp) style.headerSpacing else LocalLinkpointDensity.current.listSpacing,
                            ),
                        ) {
                            if (hasSubtitle) {
                                val rawSubtitle = subtitle.orEmpty()
                                val formattedSubtitle = style.formatSubtitle(rawSubtitle)
                                Text(
                                    text = formattedSubtitle,
                                    style = style.subtitleStyle,
                                    color = style.subtitleColor,
                                    maxLines = if (style.subtitleSingleLine) 1 else Int.MAX_VALUE,
                                    overflow = if (style.subtitleSingleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                                        .then(if (formattedSubtitle != rawSubtitle) Modifier.semantics { contentDescription = rawSubtitle } else Modifier),
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                            effectiveHeaderActions?.invoke()
                        }
                    }
                } else {
                    Box(modifier = Modifier.height(0.dp))
                }
            } else {
                val topStripBorderInset = if (embeddedInSheet || effectiveEmbeddedInFloater) {
                    0.dp
                } else {
                    ((effectiveBorder?.width ?: 0.dp) - style.outerPadding).coerceAtLeast(0.dp)
                }
                val topStripSurfaceBackground = effectiveContainerColor.takeIf { it.alpha > 0f } ?: resolvedLook.panelSurface
                PanelChromeHeader(
                    title = title,
                    style = style,
                    accentColor = accentColor,
                    modifier = Modifier.testTag("tool_panel_chrome_header"),
                    titleModifier = Modifier.then(
                        if (headerFocusRequester != null) {
                            Modifier.linkpointFocusableHeader(headerFocusRequester)
                        } else {
                            Modifier.semantics { heading() }
                        },
                    ),
                    hasFocusableHeaderPadding = headerFocusRequester != null,
                    titleTestTag = titleTestTag,
                    subtitle = subtitle,
                    subtitleTestTag = subtitleTestTag,
                    onClose = resolvedOnClose,
                    closeTestTag = closeTestTag,
                    closeContentDescription = resolvedCloseContentDescription,
                    closeEnabled = closeEnabled,
                    playCloseSound = playCloseSound,
                    playToggleSound = playToggleSound,
                    showDividerAndBelowSubtitle = effectiveShowBody,
                    collapsible = collapsible,
                    expanded = expanded,
                    onToggleExpanded = onToggleExpanded,
                    collapseToggleTestTag = collapseToggleTestTag,
                    leadingHeaderContent = leadingHeaderContent,
                    headerActions = effectiveHeaderActions,
                    headerActionSlotCount = effectiveHeaderActionSlotCount,
                    topStripHeightOverride = if (embeddedInSheet) 0.dp else null,
                    topStripOuterBorderThickness = topStripBorderInset,
                    topStripSurfaceBackground = topStripSurfaceBackground,
                    topStripTestTag = "tool_panel_top_strip",
                    maxMeasure = maxMeasure,
                )
            }
        }
        val bodyInnerContent: @Composable (Boolean) -> Unit = { enableScroll ->
            val bodyScrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                    .fillMaxWidth()
                    .then(if (enableScroll) Modifier.verticalScroll(bodyScrollState) else Modifier)
                    .then(bodyFocusModifier)
                    .padding(bodyPaddingOverride ?: style.bodyPadding),
                verticalArrangement = Arrangement.spacedBy(bodySpacingOverride ?: style.bodySpacing),
            ) {
                CompositionLocalProvider(
                    LocalPanelHeaderFocusRequester provides null,
                    LocalPanelSpineHeaderHeightReporter provides null,
                ) {
                    ReaderTypographyScopedBody(
                        enabled = enableReaderTypographyToggle,
                        largeText = readerLargeText,
                        dyslexiaReadingModeEnabled = readerDyslexiaMode,
                    ) {
                        content()
                    }
                }
            }
        }
        val footerSlot: (@Composable () -> Unit)? = footer?.let { footerContent ->
            {
                val layoutDirection = LocalLayoutDirection.current
                val effectivePadding = bodyPaddingOverride ?: style.bodyPadding
                val effectiveSpacing = bodySpacingOverride ?: style.bodySpacing
                val shellOverlayBottom = if (embeddedInSheet || embeddedInFloater) {
                    0.dp
                } else {
                    LocalShellOverlayInsets.current.calculateBottomPadding()
                }
                val innerOverlayInsets = if (embeddedInSheet || embeddedInFloater) {
                    LocalShellOverlayInsets.current
                } else {
                    PaddingValues(0.dp)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedToolPanelFooterDivider(
                        style = style,
                        navChrome = pack.navChrome,
                        accentColor = accentColor,
                        containerColor = effectiveContainerColor,
                    )
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(
                            modifier = Modifier
                                .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                                .fillMaxWidth()
                                .padding(
                                    start = effectivePadding.calculateStartPadding(layoutDirection),
                                    end = effectivePadding.calculateEndPadding(layoutDirection),
                                    top = effectiveSpacing,
                                    bottom = effectivePadding.calculateBottomPadding() + shellOverlayBottom,
                                ),
                            verticalArrangement = Arrangement.spacedBy(effectiveSpacing),
                        ) {
                            CompositionLocalProvider(
                                LocalPanelHeaderFocusRequester provides null,
                                LocalPanelSpineHeaderHeightReporter provides null,
                                LocalShellOverlayInsets provides innerOverlayInsets,
                            ) {
                                footerContent()
                            }
                        }
                    }
                }
            }
        }
        val hasFooter = effectiveShowBody && footerSlot != null
        var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
        var measuredFooterHeightPx by remember { mutableIntStateOf(0) }
        val measuredHeaderSlot: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { measuredHeaderHeightPx = it.height },
            ) {
                headerSlot()
                if (effectiveShowBody && pack.navChrome == NavChrome.STARGATE_COMMAND && stargateChevronIndex != null) {
                    val layoutDirection = LocalLayoutDirection.current
                    val effectivePadding = bodyPaddingOverride ?: style.bodyPadding
                    val chevronSurfaceBg = if (style.containerColor.alpha >= 1f) {
                        style.containerColor
                    } else {
                        resolvedLook.panelSurface
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(chevronSurfaceBg),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        StargateChevronTelemetryAccent(
                            activeIndex = stargateChevronIndex,
                            accentColor = accentColor,
                            surfaceBackground = chevronSurfaceBg,
                            highContrast = resolvedLook.highContrast,
                            modifier = Modifier
                                .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                                .fillMaxWidth()
                                .padding(
                                    start = effectivePadding.calculateStartPadding(layoutDirection),
                                    end = effectivePadding.calculateEndPadding(layoutDirection),
                                    top = LocalLinkpointDensity.current.microSpacing,
                                )
                                .height(4.dp)
                                .testTag(stargateChevronTestTag),
                        )
                    }
                }
            }
        }
        val measuredFooterSlot: (@Composable () -> Unit)? = footerSlot?.let { slot ->
            {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { measuredFooterHeightPx = it.height },
                ) {
                    slot()
                }
            }
        }
        val unifiedScrollState = rememberScrollState()
        val currentMeasuredHeaderSlot by rememberUpdatedState(measuredHeaderSlot)
        val currentBodyInnerContent by rememberUpdatedState(bodyInnerContent)
        val currentMeasuredFooterSlot by rememberUpdatedState(measuredFooterSlot)
        val movableHeaderSlot = remember { movableContentOf { currentMeasuredHeaderSlot() } }
        val movableBodySlot = remember {
            movableContentOf<Boolean, Boolean> { enableScroll, bodyUnifiedScroll ->
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides bodyUnifiedScroll) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        currentBodyInnerContent(enableScroll)
                    }
                }
            }
        }
        val movableFooterSlot = remember { movableContentOf { currentMeasuredFooterSlot?.invoke() } }
        val renderAdaptiveLayout: @Composable (Modifier, Boolean, Boolean, Int) -> Unit = { layoutModifier, unifiedScroll, enableBoundedScroll, minBodyHeightPx ->
            if (collapsible) {
                Column(
                    modifier = layoutModifier
                        .then(if (unifiedScroll && fillHeight) Modifier.fillMaxHeight() else Modifier)
                        .then(if (unifiedScroll) Modifier.verticalScroll(unifiedScrollState) else Modifier),
                ) {
                    movableHeaderSlot()
                    if (!fillHeight) {
                        val themeMotion = LocalLinkpointMotion.current
                        val effectiveMotion = if (reducedMotion && !themeMotion.isMotionCollapsed) {
                            themeMotion.collapsed()
                        } else {
                            themeMotion
                        }
                        AnimatedVisibility(
                            visible = effectiveShowBody,
                            enter = effectiveMotion.expandEnterTransition(),
                            exit = effectiveMotion.shrinkExitTransition(),
                        ) {
                            movableBodySlot(enableBoundedScroll, unifiedScroll)
                        }
                    } else if (effectiveShowBody) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (!unifiedScroll) Modifier.weight(1f) else Modifier),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            movableBodySlot(enableBoundedScroll, unifiedScroll)
                        }
                    }
                    if (hasFooter && measuredFooterSlot != null) {
                        movableFooterSlot()
                    }
                }
            } else {
                // Single persistent Layout across fillHeight and unified-scroll transitions avoids
                // reparenting LayoutNodes (which detaches FocusTargetNode) and never collapses to
                // 0dp inside unbounded scroll containers.
                Layout(
                    modifier = layoutModifier
                        .then(if (unifiedScroll && fillHeight) Modifier.fillMaxHeight() else Modifier)
                        .then(if (unifiedScroll) Modifier.verticalScroll(unifiedScrollState) else Modifier),
                    content = {
                        movableHeaderSlot()
                        if (effectiveShowBody) movableBodySlot(enableBoundedScroll, unifiedScroll)
                        if (hasFooter && measuredFooterSlot != null) movableFooterSlot()
                    },
                ) { measurables, constraints ->
                    val headerPlaceable = measurables[0].measure(
                        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                    )
                    val footerPlaceable = if (hasFooter) {
                        val footerMaxHeight = if (compactHeightScrollAdaptive) {
                            Constraints.Infinity
                        } else if (constraints.hasBoundedHeight) {
                            (constraints.maxHeight - headerPlaceable.height).coerceAtLeast(0)
                        } else {
                            Constraints.Infinity
                        }
                        measurables.getOrNull(2)?.measure(
                            constraints.copy(minHeight = 0, maxHeight = footerMaxHeight),
                        )
                    } else {
                        null
                    }
                    val bodyMaxHeight = if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight - headerPlaceable.height - (footerPlaceable?.height ?: 0))
                            .coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                    val bodyMinHeight = if (fillHeight && !unifiedScroll && constraints.hasBoundedHeight) bodyMaxHeight else 0
                    // Header+footer must never starve the body to a zero-height measurement:
                    // at narrow split-pane widths with large font scale the pinned chrome can
                    // consume the whole pane before unified scroll unpins it, collapsing every
                    // body node. Floor the body measurement at the compact minimum height.
                    val effectiveBodyMaxHeight = if (
                        compactHeightScrollAdaptive && constraints.hasBoundedHeight
                    ) {
                        maxOf(bodyMaxHeight, minBodyHeightPx)
                    } else {
                        bodyMaxHeight
                    }
                    val bodyPlaceable = if (effectiveShowBody) {
                        measurables.getOrNull(1)?.measure(
                            constraints.copy(
                                minHeight = bodyMinHeight.coerceAtMost(effectiveBodyMaxHeight),
                                maxHeight = effectiveBodyMaxHeight,
                            ),
                        )
                    } else {
                        null
                    }
                    val totalHeight = (headerPlaceable.height + (bodyPlaceable?.height ?: 0) + (footerPlaceable?.height ?: 0))
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
                    val totalWidth = maxOf(
                        headerPlaceable.width,
                        bodyPlaceable?.width ?: 0,
                        footerPlaceable?.width ?: 0,
                    ).coerceIn(constraints.minWidth, constraints.maxWidth)
                    layout(totalWidth, totalHeight) {
                        headerPlaceable.placeRelative(0, 0)
                        bodyPlaceable?.placeRelative(0, headerPlaceable.height)
                        footerPlaceable?.placeRelative(0, headerPlaceable.height + (bodyPlaceable?.height ?: 0))
                    }
                }
            }
        }

        BoxWithConstraints(modifier = containerModifier) {
            val effectiveMinBodyHeight = resolveEffectiveCompactMinBodyHeight(
                compactMinBodyHeight = compactMinBodyHeight,
                compactBodyHeaderReserve = compactBodyHeaderReserve,
                fontScale = currentEffectiveFontScale(),
            )
            val minBodyHeightPx = with(LocalDensity.current) { effectiveMinBodyHeight.roundToPx() }
            val effectiveFooterHeightPx = if (hasFooter) measuredFooterHeightPx else 0
            val rawUnpin = compactHeightScrollAdaptive &&
                effectiveShowBody &&
                constraints.hasBoundedHeight &&
                (measuredHeaderHeightPx > 0 || effectiveFooterHeightPx > 0) &&
                (constraints.maxHeight - measuredHeaderHeightPx - effectiveFooterHeightPx) < minBodyHeightPx
            val shouldUnpinChrome = rememberLatchedCompactScroll(rawUnpin, compactHeightScrollAdaptive && effectiveShowBody, 2)
            val inheritedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            val innerModifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
            // The layout and the CompositionLocal children read must agree: if an ancestor
            // already unified-scrolls, children drop their own scroll/weight, so this panel
            // must scroll as one unit too instead of measuring its body into the leftover
            // height between pinned header and footer.
            val effectiveUnifiedScroll = inheritedUnifiedScroll || shouldUnpinChrome
            val enableBoundedScroll = !effectiveUnifiedScroll && scrollableBody && constraints.hasBoundedHeight
            CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides effectiveUnifiedScroll) {
                renderAdaptiveLayout(
                    innerModifier,
                    effectiveUnifiedScroll,
                    enableBoundedScroll,
                    minBodyHeightPx,
                )
            }
        }
    }

    if (effectiveEmbeddedInFloater) {
        panelColumn(
            if (fillHeight) baseSurfaceModifier.fillMaxSize() else baseSurfaceModifier.fillMaxWidth(),
        )
    } else if (embeddedInSheet) {
        PanelSpineContainer(
            spine = style.spine,
            accentColor = accentColor,
            modifier = baseSurfaceModifier,
            fillHeight = fillHeight,
            content = panelColumn,
        )
    } else {
        val effectiveContentColor = resolveThemedToolPanelContentColor(
            style = style,
            nestedInFrostedHost = nestedInFrostedHost,
            nestedInsetContainerColor = nestedInsetContainerColor,
            resolvedLook = resolvedLook,
            colorScheme = cs,
            isLight = lp.isLight,
        )
        HingeSafeModalFrame(
            modifier = baseSurfaceModifier,
            paneContentAlignment = Alignment.TopCenter,
            fillWindowWhenUnconstrained = false,
            paneTestTag = "hinge_safe_tool_panel_pane",
        ) {
            ThemedSurface(
                modifier = surfaceModifier,
                role = ThemedSurfaceRole.PANEL,
                shape = style.shape,
                containerColor = if (porcelainOwnsFill) Color.Transparent else effectiveContainerColor,
                contentColor = effectiveContentColor,
                border = effectiveBorder,
                useDefaultBorder = false,
                tonalElevation = if (porcelainOwnsFill) 0.dp else elevation.tonal,
                shadowElevation = if (porcelainOwnsFill) 0.dp else elevation.shadow,
                applySurfaceTreatment = false,
                allowSurfaceTreatment = false,
                backdropColor = if (porcelainOwnsFill) effectiveContainerColor else null,
            ) {
                ThemedToolPanelBackdropScope(
                    resolvedLook = resolvedLook,
                    style = style,
                    effectiveContainerColor = effectiveContainerColor,
                    decorationKind = decorationKind,
                    nestedInAeroGlossHost = nestedInAeroGlossHost,
                    glassEnabled = glassEnabled,
                    accentColor = accentColor,
                    fillHeight = fillHeight,
                    panelColumn = panelColumn,
                )
            }
        }
    }
}

@Composable
private fun ThemedToolPanelFooterDivider(
    style: PanelChromeStyle,
    navChrome: NavChrome,
    accentColor: Color,
    containerColor: Color,
) {
    val colorScheme = MaterialTheme.colorScheme
    val resolvedLook = LocalLinkpointLook.current
    when (val footerDivider = resolveToolPanelFooterDivider(style.divider, navChrome)) {
        ToolChromeFooterDivider.None -> Unit

        ToolChromeFooterDivider.ArtDecoRule -> {
            val dividerInputs = resolveArtDecoPanelDividerInputs(style = style, colorScheme = colorScheme)
            ArtDecoRuleHeaderDivider(
                modifier = Modifier.testTag("tool_panel_footer_divider"),
                fallbackAccent = dividerInputs.fallbackAccent,
                showSteppedTicks = true,
                surfaceBackground = dividerInputs.surfaceBackground,
            )
        }

        ToolChromeFooterDivider.StargateRule -> {
            val surfaceBackground = (
                containerColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
                    ?: resolvedLook.panelSurface.takeIf { it != Color.Unspecified && it.alpha > 0f }
                    ?: colorScheme.surfaceContainerLow
                ).copy(alpha = 1f)
            StargateTacticalFooterRule(
                modifier = Modifier.testTag("tool_panel_footer_divider"),
                accentColor = accentColor,
                surfaceBackground = surfaceBackground,
                highContrast = resolvedLook.highContrast,
            )
        }

        is ToolChromeFooterDivider.Horizontal ->
            ThemedHorizontalDivider(modifier = Modifier.testTag("tool_panel_footer_divider"), style = footerDivider.style)
    }
}

private fun resolveThemedToolPanelContentColor(
    style: PanelChromeStyle,
    nestedInFrostedHost: Boolean,
    nestedInsetContainerColor: Color?,
    resolvedLook: ResolvedLook,
    colorScheme: androidx.compose.material3.ColorScheme,
    isLight: Boolean,
): Color? = if (nestedInFrostedHost && nestedInsetContainerColor != null) {
    calibrateNestedFrostedForeground(
        rawForeground = style.bodyContentColor.takeIf { it != Color.Unspecified } ?: colorScheme.onSurface,
        look = resolvedLook,
        colorScheme = colorScheme,
        isLight = isLight,
        insetColor = nestedInsetContainerColor,
        minRatio = resolvedLook.textFloor,
    )
} else {
    style.bodyContentColor.takeIf { it != Color.Unspecified }
}

@Composable
private fun ThemedToolPanelBackdropScope(
    resolvedLook: ResolvedLook,
    style: PanelChromeStyle,
    effectiveContainerColor: Color,
    decorationKind: ChromeSurfaceDecorationKind,
    nestedInAeroGlossHost: Boolean,
    glassEnabled: Boolean,
    accentColor: Color,
    fillHeight: Boolean,
    panelColumn: @Composable (Modifier) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val rawBodyContentColor = style.bodyContentColor.takeIf { it != Color.Unspecified } ?: contentCs.onSurface
    val glossContainerColor = effectiveContainerColor.takeIf {
        it != Color.Unspecified && it != Color.Transparent
    } ?: contentCs.surfaceContainerHigh
    CompositionLocalProvider(
        LocalTonalContainerTier provides resolveTonalSurfaceTier(resolvedLook.panelSurface, contentCs, LocalTonalContainerTier.current),
        LocalAeroGlossHost provides ((nestedInAeroGlossHost || decorationKind == ChromeSurfaceDecorationKind.GLOSS) && glassEnabled),
    ) {
        FrostedBackdropScope(
            active = decorationKind == ChromeSurfaceDecorationKind.FROSTED,
            containerTint = contentCs.surfaceContainerHigh,
            rawContentColor = rawBodyContentColor,
            glassAlpha = 0.82f,
            refractionStrength = 0.95f,
        ) {
            val innerBodyContentColor = style.bodyContentColor.takeIf { it != Color.Unspecified }
                ?: MaterialTheme.colorScheme.onSurface
            GlossedBackdropScope(
                active = decorationKind == ChromeSurfaceDecorationKind.GLOSS,
                containerColor = glossContainerColor,
                rawContentColor = innerBodyContentColor,
                containerAlpha = glossContainerColor.alpha,
            ) {
                PanelSpineContainer(
                    spine = style.spine,
                    accentColor = accentColor,
                    fillHeight = fillHeight,
                    content = panelColumn,
                )
            }
        }
    }
}

@SuppressLint("ModifierParameter")
@Composable
fun PanelChromeHeader(
    title: String,
    style: PanelChromeStyle,
    accentColor: Color,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    hasFocusableHeaderPadding: Boolean = false,
    titleTestTag: String? = null,
    subtitle: String? = null,
    subtitleTestTag: String? = null,
    onClose: (() -> Unit)? = null,
    closeTestTag: String? = null,
    closeContentDescription: String = viewerStringResource("shell_chrome_close_named_cd", "Close %1\$s", title),
    closeEnabled: Boolean = true,
    playCloseSound: Boolean = true,
    playToggleSound: Boolean = true,
    showDividerAndBelowSubtitle: Boolean = true,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    headerActions: (@Composable () -> Unit)? = null,
    headerActionSlotCount: Int = if (headerActions != null) 1 else 0,
    topStripHeightOverride: Dp? = null,
    topStripOuterBorderThickness: Dp? = null,
    topStripSurfaceBackground: Color? = null,
    topStripTestTag: String? = null,
    leadingHeaderContent: (@Composable () -> Unit)? = null,
    maxMeasure: Dp? = null,
) {
    val isCollapsible = collapsible && onToggleExpanded != null
    val toggleLabel = if (isCollapsible) {
        stringResource(if (expanded) ViewerResourceBridge.stringResByName("settings_panel_collapse_cd", "Collapse %1\$s") else ViewerResourceBridge.stringResByName("settings_panel_expand_cd", "Expand %1\$s"), title)
    } else {
        null
    }
    val toggleStateDesc = if (isCollapsible) {
        stringResource(if (expanded) ViewerResourceBridge.stringResByName("settings_panel_state_expanded", "Expanded") else ViewerResourceBridge.stringResByName("settings_panel_state_collapsed", "Collapsed"))
    } else {
        null
    }
    val interactiveHeaderModifier = if (isCollapsible) {
        val headerInteractionSource = remember { MutableInteractionSource() }
        val headerShape = LocalLinkpointLook.current.tileShape
        val toggleSound = when {
            !playToggleSound -> null
            !expanded -> UiInteractionSound.TOGGLE_ON
            else -> UiInteractionSound.TOGGLE_OFF
        }
        Modifier
            .defaultMinSize(minHeight = 48.dp)
            .linkpointFocusRingIndicator(headerInteractionSource, shape = headerShape)
            .themedInteractiveState(interactionSource = headerInteractionSource, shape = headerShape)
            .audioClickable(
                interactionSource = headerInteractionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = toggleLabel,
                sound = toggleSound,
                onClick = onToggleExpanded,
            )
            .semantics { stateDescription = toggleStateDesc.orEmpty() }
            .let { base -> if (collapseToggleTestTag != null) base.testTag(collapseToggleTestTag) else base }
    } else {
        Modifier
    }
    val effectiveTopStripHeight = topStripHeightOverride ?: style.topStripHeight
    if (effectiveTopStripHeight > 0.dp) {
        val hostMetrics = LocalChromeTopStripHostMetrics.current
        val resolvedLook = LocalLinkpointLook.current
        val resolvedBorderInset = topStripOuterBorderThickness
            ?: hostMetrics?.outerBorderThickness
            ?: 0.dp
        val resolvedSurfaceBg = topStripSurfaceBackground
            ?: hostMetrics?.surfaceBackground
            ?: style.containerColor.takeIf { it.alpha > 0f }
            ?: resolvedLook.panelSurface
        ChromeTopAccentStrip(
            height = effectiveTopStripHeight,
            accentColor = accentColor,
            surfaceBackground = resolvedSurfaceBg,
            outerBorderThickness = resolvedBorderInset,
            chromeFloor = resolvedLook.chromeFloor,
            testTag = topStripTestTag,
        )
    }
    val headerBgModifier = when {
        style.useMacAquaPinstripeHeader -> Modifier.macAquaPinstripe()

        style.headerBackground != Color.Transparent && style.headerGradientEnd != null -> Modifier.background(
            Brush.horizontalGradient(listOf(style.headerBackground, style.headerGradientEnd)),
        )

        style.headerBackground != Color.Transparent -> Modifier.background(style.headerBackground)

        else -> Modifier
    }
    val headerRowArrangement = if (style.headerSpacing > 0.dp) {
        Arrangement.spacedBy(style.headerSpacing)
    } else {
        Arrangement.Start
    }
    val showSubtitleInHeader = !subtitle.isNullOrBlank() && (
        style.subtitlePlacement == PanelSubtitlePlacement.IN_HEADER ||
            (isCollapsible && !showDividerAndBelowSubtitle && style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER)
        )
    val clampedMaxMeasure = maxMeasure?.takeIf { it != Dp.Unspecified && it > 0.dp }
    val measureModifier = clampedMaxMeasure?.let { Modifier.widthIn(max = it) } ?: Modifier
    val reportHeaderHeight = LocalPanelSpineHeaderHeightReporter.current
    if (reportHeaderHeight != null) {
        DisposableEffect(reportHeaderHeight) {
            onDispose {
                reportHeaderHeight(0)
            }
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .then(headerBgModifier)
            .then(if (reportHeaderHeight != null) Modifier.onSizeChanged { reportHeaderHeight(it.height) } else Modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        val effectiveFontScale = currentEffectiveFontScale()
        val effectiveHeaderWidth = clampedMaxMeasure?.let { maxWidth.coerceAtMost(it) } ?: maxWidth
        val hingeSafeMetrics = LocalHingeSafeModalPaneMetrics.current
        val useCompactTwoRowHeader = shouldUseCompactTwoRowPanelHeader(
            maxWidth = effectiveHeaderWidth,
            hasHeaderActions = headerActions != null,
            fontScale = effectiveFontScale,
            headerActionSlotCount = headerActionSlotCount,
            hasCloseAction = onClose != null,
            hasLeadingDecoration = leadingHeaderContent != null || style.leadingBadge != PanelLeadingBadge.NONE,
            isCollapsible = isCollapsible,
        ) || (
            headerActions != null &&
                hingeSafeMetrics?.isConstrained == true &&
                effectiveHeaderWidth < 460.dp
            )
        val headerPrimaryContent: @Composable RowScope.(Boolean) -> Unit = { includeInlineActions ->
            if (leadingHeaderContent != null) {
                CompositionLocalProvider(LocalContentColor provides style.titleColor) {
                    leadingHeaderContent()
                }
            } else {
                PanelLeadingDecoration(
                    badge = style.leadingBadge,
                    accentColor = style.leadingBadgeColor,
                )
            }
            val horizontalBleed = if (hasFocusableHeaderPadding) AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING else 0.dp
            val hasLeadingHeaderControl = leadingHeaderContent != null || style.leadingBadge != PanelLeadingBadge.NONE
            val hasTrailingHeaderControl = onClose != null || isCollapsible || (includeInlineActions && headerActions != null)
            val startBleed = if (hasLeadingHeaderControl) horizontalBleed.coerceAtMost(style.headerSpacing) else horizontalBleed
            val endBleed = if (hasTrailingHeaderControl) horizontalBleed.coerceAtMost(style.headerSpacing) else horizontalBleed
            val effectiveTitleModifier = if (startBleed > 0.dp || endBleed > 0.dp) {
                Modifier
                    .bleedHeaderFocusPadding(startBleed = startBleed, endBleed = endBleed)
                    .then(titleModifier)
            } else {
                titleModifier
            }
            Column(modifier = Modifier.weight(1f)) {
                val formattedTitle = style.formatTitle(title)
                val taggedTitleModifier = if (titleTestTag != null) {
                    effectiveTitleModifier.testTag(titleTestTag)
                } else {
                    effectiveTitleModifier
                }
                Text(
                    text = formattedTitle,
                    style = style.titleStyle,
                    color = style.titleColor,
                    maxLines = if (formattedTitle.any { it.isWhitespace() }) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (formattedTitle != title) taggedTitleModifier.semantics { contentDescription = title } else taggedTitleModifier,
                )
                if (showSubtitleInHeader) {
                    val rawSubtitle = subtitle.orEmpty()
                    val formattedSubtitle = style.formatSubtitle(rawSubtitle)
                    Text(
                        text = formattedSubtitle,
                        style = style.subtitleStyle,
                        color = style.headerSubtitleColor,
                        maxLines = if (style.subtitleSingleLine) 1 else Int.MAX_VALUE,
                        overflow = if (style.subtitleSingleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                        modifier = Modifier
                            .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                            .then(
                                if (formattedSubtitle != rawSubtitle) {
                                    Modifier.semantics { contentDescription = rawSubtitle }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
            if (includeInlineActions && headerActions != null) {
                ProvidePanelHeaderActionContrast(style) { headerActions() }
            }
            if (isCollapsible) {
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ChevronRight,
                    contentDescription = null,
                    tint = style.closeIconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (onClose != null) {
                ToolPanelCloseButton(
                    onClose = onClose,
                    contentDescription = closeContentDescription,
                    closeStyle = style.closeStyle,
                    tint = style.closeIconTint,
                    iconSize = style.closeIconSize,
                    closeTestTag = closeTestTag,
                    playInteractionSound = playCloseSound,
                    closeEnabled = closeEnabled,
                    hostBackgroundColor = style.headerBackground.takeIf { !style.useMacAquaPinstripeHeader },
                )
            }
        }
        if (useCompactTwoRowHeader && headerActions != null) {
            Column(
                modifier = measureModifier.fillMaxWidth().testTag("tool_panel_chrome_header_content").padding(style.headerPadding),
                verticalArrangement = if (style.headerSpacing > 0.dp) {
                    Arrangement.spacedBy(style.headerSpacing)
                } else {
                    Arrangement.Top
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(interactiveHeaderModifier),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = headerRowArrangement,
                ) {
                    headerPrimaryContent(false)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (style.headerSpacing > 0.dp) {
                        Arrangement.spacedBy(style.headerSpacing, Alignment.End)
                    } else {
                        Arrangement.End
                    },
                    verticalArrangement = if (style.headerSpacing > 0.dp) {
                        Arrangement.spacedBy(style.headerSpacing)
                    } else {
                        Arrangement.Top
                    },
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ProvidePanelHeaderActionContrast(style) { headerActions() }
                }
            }
        } else {
            Box(
                modifier = measureModifier
                    .fillMaxWidth()
                    .testTag("tool_panel_chrome_header_content"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(interactiveHeaderModifier)
                        .padding(style.headerPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = headerRowArrangement,
                ) {
                    headerPrimaryContent(true)
                }
            }
        }
    }
    if (showDividerAndBelowSubtitle) {
        PanelDividerRule(style)
        if (!subtitle.isNullOrBlank() && style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER) {
            val formattedSubtitle = style.formatSubtitle(subtitle)
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Text(
                    text = formattedSubtitle,
                    style = style.subtitleStyle,
                    color = style.subtitleColor,
                    modifier = measureModifier
                        .fillMaxWidth()
                        .padding(style.subtitleBelowPadding)
                        .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier)
                        .then(if (formattedSubtitle != subtitle) Modifier.semantics { contentDescription = subtitle } else Modifier),
                )
            }
        }
    }
}

/**
 * Compensates for [Modifier.linkpointFocusableHeader]'s horizontal inset padding inside
 * [PanelChromeHeader] so the title glyphs align flush with the header subtitle and keep full
 * horizontal budget on compact 2.0x font-scale viewports while the focus ring bleeds cleanly into
 * adjacent header margin/spacing.
 */
private fun Modifier.bleedHeaderFocusPadding(
    startBleed: Dp,
    endBleed: Dp,
): Modifier = layout { measurable, constraints ->
    val startPx = startBleed.roundToPx().coerceAtLeast(0)
    val endPx = endBleed.roundToPx().coerceAtLeast(0)
    val totalBleedPx = startPx + endPx
    val expandedConstraints = if (constraints.hasBoundedWidth && totalBleedPx > 0) {
        constraints.copy(
            maxWidth = constraints.maxWidth + totalBleedPx,
        )
    } else {
        constraints
    }
    val placeable = measurable.measure(expandedConstraints)
    val reportedWidth = (placeable.width - totalBleedPx)
        .coerceIn(constraints.minWidth, constraints.maxWidth)
    layout(reportedWidth, placeable.height) {
        placeable.placeRelative(x = -startPx, y = 0)
    }
}

val PANEL_HEADER_COMPACT_BREAKPOINT: Dp = 380.dp

val PANEL_HEADER_LARGE_FONT_COMPACT_BREAKPOINT: Dp = 600.dp

const val PANEL_HEADER_COMPACT_FONT_SCALE_BREAKPOINT: Float = 1.5f

val PANEL_HEADER_ACTION_SLOT_WIDTH: Dp = 48.dp

val PANEL_HEADER_ACTION_SLOT_SPACING: Dp = 8.dp

val PANEL_HEADER_MIN_SINGLE_ROW_TITLE_WIDTH: Dp = 152.dp

val PANEL_HEADER_CHROME_HORIZONTAL_RESERVE: Dp = 48.dp

fun shouldUseCompactTwoRowPanelHeader(
    maxWidth: Dp,
    hasHeaderActions: Boolean,
    fontScale: Float = 1f,
    headerActionSlotCount: Int = 1,
    hasCloseAction: Boolean = false,
    hasLeadingDecoration: Boolean = false,
    isCollapsible: Boolean = false,
): Boolean {
    if (!hasHeaderActions) return false
    if (maxWidth < PANEL_HEADER_COMPACT_BREAKPOINT) return true
    if (fontScale >= PANEL_HEADER_COMPACT_FONT_SCALE_BREAKPOINT && maxWidth < PANEL_HEADER_LARGE_FONT_COMPACT_BREAKPOINT) {
        return true
    }
    val effectiveActionSlots = headerActionSlotCount.coerceAtLeast(1) + (if (hasCloseAction) 1 else 0)
    val trailingIconsReserve = if (isCollapsible) 28.dp else 0.dp
    val leadingReserve = if (hasLeadingDecoration) 20.dp else 0.dp
    val budgetedActionsWidth = (PANEL_HEADER_ACTION_SLOT_WIDTH + PANEL_HEADER_ACTION_SLOT_SPACING) * effectiveActionSlots
    val requiredTitleWidth = PANEL_HEADER_MIN_SINGLE_ROW_TITLE_WIDTH * fontScale.coerceAtLeast(1f)
    val availableTitleWidth =
        maxWidth - PANEL_HEADER_CHROME_HORIZONTAL_RESERVE - leadingReserve - trailingIconsReserve - budgetedActionsWidth
    return availableTitleWidth < requiredTitleWidth
}

/**
 * Host surface metrics provided by bordered chrome containers ([ThemedToolPanel], [ThemedDialog])
 * so [ChromeTopAccentStrip] offsets inward past Compose's inset outer border and clamps its
 * accent color against the active surface background.
 */
data class ChromeTopStripHostMetrics(
    val outerBorderThickness: Dp,
    val surfaceBackground: Color,
)

val LocalChromeTopStripHostMetrics = compositionLocalOf<ChromeTopStripHostMetrics?> { null }

/**
 * Shared top accent strip for tool panels and dialogs.
 *
 * Offsets the painted strip inward by [outerBorderThickness] so Compose's inset surface border
 * does not clip the strip (for example, Swiss Grid's 4.dp accent strip inside a 2.dp High Contrast
 * border), and clamps [accentColor] through [resolveHudSurfaceTopStripColor] against
 * [surfaceBackground] using [chromeFloor].
 */
@Composable
fun ChromeTopAccentStrip(
    height: Dp,
    accentColor: Color,
    surfaceBackground: Color,
    modifier: Modifier = Modifier,
    outerBorderThickness: Dp = 0.dp,
    chromeFloor: Double = LocalLinkpointLook.current.chromeFloor,
    testTag: String? = null,
) {
    if (height <= 0.dp) return
    val clampedInset = outerBorderThickness.coerceAtLeast(0.dp)
    val clampedColor = resolveHudSurfaceTopStripColor(
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        chromeFloor = chromeFloor,
    )
    if (clampedInset > 0.dp) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = clampedInset,
                    top = clampedInset,
                    end = clampedInset,
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height)
                    .background(clampedColor)
                    .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
            )
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .background(clampedColor)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        )
    }
}

@Composable
fun ThemedToolPanelCollapseButton(
    collapsed: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    playInteractionSound: Boolean = true,
    expandContentDescription: String = viewerStringResource("world_tool_dock_expand", "Expand tool panel"),
    collapseContentDescription: String = viewerStringResource("world_tool_dock_collapse", "Collapse tool panel"),
) {
    val performUiAudio = rememberUiAudioPerformer()
    val stateLabel = stringResource(
        if (collapsed) {
            ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")
        } else {
            ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")
        },
    )
    ThemedIconButton(
        onClick = {
            if (playInteractionSound) {
                LinkpointUiAudio.performToggle(performUiAudio, collapsed)
            }
            onToggle()
        },
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag),
        playInteractionSound = false,
        stateDescription = stateLabel,
    ) {
        Icon(
            imageVector = if (collapsed) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
            contentDescription = if (collapsed) {
                expandContentDescription
            } else {
                collapseContentDescription
            },
        )
    }
}
