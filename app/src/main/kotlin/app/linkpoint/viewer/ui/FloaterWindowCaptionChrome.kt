package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.DesktopWindowGeometryPopover
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveRetroBevelPolarity
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveStateOverlay
import app.linkpoint.viewer.ui.components.themedPointerHoverIcon

internal val MacAquaTrafficLightVisibleGlyphKey =
    SemanticsPropertyKey<MacAquaTrafficLightGlyph?>("MacAquaTrafficLightVisibleGlyph")

private data class MacAquaTrafficLightSlot(
    val dotColor: Color,
    val contentDescription: String,
    val stateDescription: String? = null,
    val chromeTestTag: String,
    val testTag: String,
    val sound: UiInteractionSound,
    val glyph: MacAquaTrafficLightGlyph,
    val interactionSource: MutableInteractionSource,
    val onClick: () -> Unit,
)

@Composable
internal fun FloaterAquaTrafficLightsRow(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    isFocused: Boolean,
    shaded: Boolean,
    canClose: Boolean,
    canMinimise: Boolean,
    closeCd: String,
    minimiseCd: String,
    shadeCd: String,
    shadeStateDescription: String,
    onClose: () -> Unit,
    onMinimise: () -> Unit,
    onFocus: () -> Unit,
    onToggleShade: () -> Unit,
    showShade: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layoutDirection = LocalLayoutDirection.current
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)

    val rowInteractionSource = remember(panelId) { MutableInteractionSource() }
    val isClusterHovered by rowInteractionSource.collectIsHoveredAsState()
    val closeInteractionSource = remember(panelId) { MutableInteractionSource() }
    val minimiseInteractionSource = remember(panelId) { MutableInteractionSource() }
    val shadeInteractionSource = remember(panelId) { MutableInteractionSource() }

    val slots = buildList {
        if (canClose) {
            add(
                MacAquaTrafficLightSlot(
                    dotColor = if (isFocused) cs.error else cs.outlineVariant,
                    contentDescription = closeCd,
                    chromeTestTag = "floater_close_chrome_$panelId",
                    testTag = "floater_close_$panelId",
                    sound = UiInteractionSound.DRAWER_CLOSE,
                    glyph = MacAquaTrafficLightGlyph.CLOSE,
                    interactionSource = closeInteractionSource,
                    onClick = onClose,
                ),
            )
        }
        if (canMinimise) {
            add(
                MacAquaTrafficLightSlot(
                    dotColor = if (isFocused) lp.warn else cs.outlineVariant,
                    contentDescription = minimiseCd,
                    chromeTestTag = "floater_minimise_chrome_$panelId",
                    testTag = "floater_minimise_$panelId",
                    sound = UiInteractionSound.DRAWER_CLOSE,
                    glyph = MacAquaTrafficLightGlyph.MINIMISE,
                    interactionSource = minimiseInteractionSource,
                    onClick = onMinimise,
                ),
            )
        }
        if (showShade) {
            add(
                MacAquaTrafficLightSlot(
                    dotColor = if (isFocused) lp.ok else cs.outlineVariant,
                    contentDescription = shadeCd,
                    stateDescription = shadeStateDescription,
                    chromeTestTag = "floater_shade_chrome_$panelId",
                    testTag = "floater_shade_$panelId",
                    sound = UiInteractionSound.SELECTION_TICK,
                    glyph = if (shaded) {
                        MacAquaTrafficLightGlyph.SHADE_EXPAND
                    } else {
                        MacAquaTrafficLightGlyph.SHADE_COLLAPSE
                    },
                    interactionSource = shadeInteractionSource,
                    onClick = {
                        onFocus()
                        onToggleShade()
                    },
                ),
            )
        }
    }
    if (slots.isEmpty()) return

    val currentSlots by rememberUpdatedState(slots)
    val showClusterGlyphs = !isFocused || isClusterHovered
    val look = LocalLinkpointLook.current
    val minTouchTarget = look.densityTokens.minTouchTarget
    val orbPitch = MAC_AQUA_ORB_DIAMETER + MAC_AQUA_ORB_GAP
    val leadingInset = chrome.titleBarPadding.calculateStartPadding(layoutDirection)
    val clusterWidth = resolveMacAquaTrafficLightClusterWidth(slots.size)
    val minChildX = -leadingInset
    val maxChildX = maxOf(
        minChildX,
        2.dp,
        clusterWidth + chrome.titleBarGap - minTouchTarget + 2.dp,
    )
    val slotOffsets = slots.indices.map { index ->
        val orbLeft = orbPitch * index
        val orbCenter = orbLeft + (MAC_AQUA_ORB_DIAMETER / 2)
        val rawChildX = orbCenter - (minTouchTarget / 2)
        val childX = rawChildX.coerceIn(minChildX, maxChildX)
        val orbStartPadding = (orbLeft - childX).coerceAtLeast(0.dp)
        childX to orbStartPadding
    }

    Box(
        modifier = Modifier
            .hoverable(interactionSource = rowInteractionSource)
            .then(
                if (slots.size > 1) {
                    Modifier.pointerInput(panelId, slots.size, layoutDirection) {
                        val orbDiameterPx = MAC_AQUA_ORB_DIAMETER.toPx()
                        val orbGapPx = MAC_AQUA_ORB_GAP.toPx()
                        val isRtl = layoutDirection == LayoutDirection.Rtl
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                            if (!isPrimaryOrTouchPointerPress(down, currentEvent.buttons)) {
                                return@awaitEachGesture
                            }
                            val activeSlots = currentSlots
                            val slotIndex = resolveMacAquaTrafficLightSlotIndex(
                                xPx = down.position.x,
                                slotCount = activeSlots.size,
                                orbDiameterPx = orbDiameterPx,
                                orbGapPx = orbGapPx,
                                layoutWidthPx = size.width.toFloat(),
                                isRtl = isRtl,
                            )
                            val slot = activeSlots.getOrNull(slotIndex) ?: return@awaitEachGesture
                            down.consume()
                            val press = PressInteraction.Press(down.position)
                            val _ = slot.interactionSource.tryEmit(press)
                            var releasedInSlot = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        val inVerticalBounds = change.position.y in 0f..size.height.toFloat()
                                        val inHorizontalBounds = change.position.x in 0f..size.width.toFloat()
                                        val releaseSlotIndex = resolveMacAquaTrafficLightSlotIndex(
                                            xPx = change.position.x,
                                            slotCount = currentSlots.size,
                                            orbDiameterPx = orbDiameterPx,
                                            orbGapPx = orbGapPx,
                                            layoutWidthPx = size.width.toFloat(),
                                            isRtl = isRtl,
                                        )
                                        releasedInSlot = inVerticalBounds &&
                                            inHorizontalBounds &&
                                            releaseSlotIndex == slotIndex
                                        change.consume()
                                        break
                                    }
                                    change.consume()
                                }
                            } finally {
                                val _ = slot.interactionSource.tryEmit(
                                    if (releasedInSlot) {
                                        PressInteraction.Release(press)
                                    } else {
                                        PressInteraction.Cancel(press)
                                    },
                                )
                            }
                            if (releasedInSlot) {
                                currentPerformUiAudio(slot.sound)
                                slot.onClick()
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .testTag("floater_aqua_traffic_lights_$panelId"),
    ) {
        Layout(
            modifier = Modifier.testTag("floater_aqua_traffic_lights_allow_sibling_overlap_$panelId"),
            content = {
                slots.forEachIndexed { index, slot ->
                    val (_, orbStartPadding) = slotOffsets[index]
                    MacAquaTrafficLightButton(
                        chrome = chrome,
                        dotColor = slot.dotColor,
                        contentDescription = slot.contentDescription,
                        stateDescription = slot.stateDescription,
                        chromeTestTag = slot.chromeTestTag,
                        sound = slot.sound,
                        orbAlignment = Alignment.CenterStart,
                        orbPadding = PaddingValues(start = orbStartPadding),
                        glyph = slot.glyph,
                        forceShowGlyph = showClusterGlyphs,
                        interactionSource = slot.interactionSource,
                        onClick = slot.onClick,
                        modifier = Modifier.testTag(slot.testTag),
                    )
                }
            },
        ) { measurables, constraints ->
            val clusterWidthPx = clusterWidth.roundToPx()
            val childConstraints = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)
            val placeables = measurables.map { it.measure(childConstraints) }
            val layoutHeight = placeables.maxOfOrNull { it.height } ?: 0
            layout(width = clusterWidthPx, height = layoutHeight) {
                placeables.forEachIndexed { index, placeable ->
                    val (childX, _) = slotOffsets[index]
                    val x = childX.roundToPx()
                    val y = (layoutHeight - placeable.height) / 2
                    placeable.placeRelative(x = x, y = y)
                }
            }
        }
    }
}

@Composable
internal fun FloaterStandardCaptionButtons(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    onFocus: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
) {
    FloaterCaptionButton(
        chrome = chrome,
        icon = if (shaded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
        contentDescription = shadeCd,
        stateDescription = shadeStateDescription,
        chromeTestTag = "floater_shade_chrome_$panelId",
        sound = UiInteractionSound.SELECTION_TICK,
        onClick = {
            onFocus()
            onToggleShade()
        },
        modifier = Modifier.testTag("floater_shade_$panelId"),
    )
    if (canMinimise) {
        FloaterCaptionButton(
            chrome = chrome,
            icon = LinkpointIcons.Action.Decrease,
            contentDescription = minimiseCd,
            chromeTestTag = "floater_minimise_chrome_$panelId",
            sound = UiInteractionSound.DRAWER_CLOSE,
            onClick = onMinimise,
            modifier = Modifier.testTag("floater_minimise_$panelId"),
        )
    }
    if (canClose) {
        FloaterCaptionButton(
            chrome = chrome,
            icon = LinkpointIcons.Action.Close,
            contentDescription = closeCd,
            chromeTestTag = "floater_close_chrome_$panelId",
            sound = UiInteractionSound.DRAWER_CLOSE,
            onClick = onClose,
            modifier = Modifier.testTag("floater_close_$panelId"),
        )
    }
}

@Composable
private fun MacAquaTrafficLightButton(
    chrome: ResolvedFloaterChrome,
    dotColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    orbAlignment: Alignment = Alignment.Center,
    orbPadding: PaddingValues = PaddingValues(0.dp),
    glyph: MacAquaTrafficLightGlyph? = null,
    forceShowGlyph: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) {
    val look = LocalLinkpointLook.current
    val minTouchTarget = look.densityTokens.minTouchTarget

    MacAquaTrafficLightOrbButton(
        dotColor = dotColor,
        rimBackground = chrome.titleBarBackground,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        minWidth = minTouchTarget,
        minHeight = maxOf(minTouchTarget, chrome.actionButtonSize, chrome.titleBarHeight),
        enforceMinimumInteractiveSize = true,
        stateDescription = stateDescription,
        chromeTestTag = chromeTestTag,
        sound = sound,
        orbAlignment = orbAlignment,
        orbPadding = orbPadding,
        glyph = glyph,
        forceShowGlyph = forceShowGlyph,
        interactionSource = interactionSource,
    )
}

/**
 * Interactive Mac OS X Aqua circular gel orb button with a `12.dp` gel sphere, WCAG AA chrome
 * contrast rim, stateful contrast-calibrated glyph, keyboard focus ring, and minimum touch target
 * hit box. Shared between [FloaterWindowFrame] traffic-light controls and [DesktopCameraHud] close
 * chrome.
 */
internal fun resolveMacAquaTrafficLightRimColor(
    outline: Color,
    rimBackground: Color,
    policy: MacAquaAccessibilityPolicy,
): Color = ColorContrast.ensureMinContrast(
    fg = outline,
    bg = rimBackground,
    minRatio = policy.chromeFloor,
)

private fun DrawScope.drawMacAquaTrafficLightGlyph(
    glyph: MacAquaTrafficLightGlyph,
    color: Color,
) {
    val strokeWidth = 1.35.dp.toPx().coerceAtLeast(1.25f)
    val w = size.width
    val h = size.height
    when (glyph) {
        MacAquaTrafficLightGlyph.CLOSE -> {
            drawLine(
                color = color,
                start = Offset(w * 0.30f, h * 0.30f),
                end = Offset(w * 0.70f, h * 0.70f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(w * 0.70f, h * 0.30f),
                end = Offset(w * 0.30f, h * 0.70f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }

        MacAquaTrafficLightGlyph.MINIMISE -> {
            drawLine(
                color = color,
                start = Offset(w * 0.26f, h * 0.50f),
                end = Offset(w * 0.74f, h * 0.50f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }

        MacAquaTrafficLightGlyph.SHADE_COLLAPSE -> {
            val apex = Offset(w * 0.50f, h * 0.36f)
            drawLine(
                color = color,
                start = Offset(w * 0.28f, h * 0.58f),
                end = apex,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = apex,
                end = Offset(w * 0.72f, h * 0.58f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }

        MacAquaTrafficLightGlyph.SHADE_EXPAND -> {
            val apex = Offset(w * 0.50f, h * 0.64f)
            drawLine(
                color = color,
                start = Offset(w * 0.28f, h * 0.42f),
                end = apex,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = apex,
                end = Offset(w * 0.72f, h * 0.42f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun MacAquaTrafficLightOrbButton(
    dotColor: Color,
    rimBackground: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    minHeight: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    enforceMinimumInteractiveSize: Boolean = false,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    orbAlignment: Alignment = Alignment.Center,
    orbPadding: PaddingValues = PaddingValues(0.dp),
    glyph: MacAquaTrafficLightGlyph? = null,
    forceShowGlyph: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
    val stateTokens = rememberThemedControlStateTokens()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isHovered by resolvedInteractionSource.collectIsHoveredAsState()
    val isPressed by resolvedInteractionSource.collectIsPressedAsState()
    val isKeyboardFocused by resolvedInteractionSource.collectIsFocusedAsState()
    val visibleGlyph = glyph?.takeIf {
        forceShowGlyph ||
            isHovered ||
            isPressed ||
            isKeyboardFocused ||
            aquaPolicy.highContrast
    }
    val rimColor = resolveMacAquaTrafficLightRimColor(
        outline = cs.outline,
        rimBackground = rimBackground,
        policy = aquaPolicy,
    )
    val glyphColor = resolveMacAquaTrafficLightGlyphColor(
        dotColor = dotColor,
        preferred = cs.onSurface,
        policy = aquaPolicy,
    )

    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = minWidth,
                minHeight = minHeight,
            )
            .then(
                if (enforceMinimumInteractiveSize) {
                    Modifier.minimumInteractiveComponentSize()
                } else {
                    Modifier
                },
            )
            .semantics {
                this.contentDescription = contentDescription
                if (stateDescription != null) {
                    this.stateDescription = stateDescription
                }
                this[MacAquaTrafficLightVisibleGlyphKey] = visibleGlyph
            }
            .linkpointFocusable(
                shape = look.buttonShape,
                interactionSource = resolvedInteractionSource,
            )
            .hoverable(interactionSource = resolvedInteractionSource)
            .themedPointerHoverIcon(enabled = true, icon = PointerIcon.Hand)
            .audioClickable(
                interactionSource = resolvedInteractionSource,
                indication = null,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        contentAlignment = orbAlignment,
    ) {
        Box(
            modifier = Modifier
                .padding(orbPadding)
                .size(MAC_AQUA_ORB_DIAMETER)
                .clip(look.statusDotShape)
                .macAquaGel(
                    base = dotColor,
                    highlight = lp.specularHighlight,
                    cornerRadius = 6.dp,
                )
                .themedBorder(width = 0.5.dp, color = rimColor, shape = look.statusDotShape)
                .themedInteractiveStateOverlay(
                    tokens = stateTokens,
                    shape = look.statusDotShape,
                    enabled = true,
                    hovered = isHovered,
                    pressed = isPressed,
                    drawBorder = false,
                )
                .then(
                    if (chromeTestTag != null) {
                        Modifier.testTag(chromeTestTag)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (visibleGlyph != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawMacAquaTrafficLightGlyph(
                        glyph = visibleGlyph,
                        color = glyphColor,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FloaterCaptionButton(
    chrome: ResolvedFloaterChrome,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val stateTokens = rememberThemedControlStateTokens()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val minTouchTarget = look.densityTokens.minTouchTarget
    val useSharpBevel = chrome.actionButtonUseBevel || chrome.actionButtonStyle == FloaterActionButtonStyle.BEVEL
    val useRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !useSharpBevel
    val buttonBackground = chrome.actionButtonBackground
    val buttonForeground = chrome.actionButtonForeground
    val buttonAlpha = if (enabled) chrome.actionButtonAlpha else stateTokens.disabledAlpha
    val visualBorder = when {
        useSharpBevel -> null

        chrome.actionButtonBorderWidth > 0.dp -> look.borderStroke(
            color = buttonForeground,
            width = chrome.actionButtonBorderWidth,
        )

        else -> null
    }
    val iconSize = if (useSharpBevel) {
        16.dp
    } else {
        14.dp
    }

    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = minTouchTarget,
                minHeight = maxOf(minTouchTarget, chrome.actionButtonSize, chrome.titleBarHeight),
            )
            .minimumInteractiveComponentSize()
            .then(
                if (stateDescription != null) {
                    Modifier.semantics { this.stateDescription = stateDescription }
                } else {
                    Modifier
                },
            )
            .linkpointFocusable(
                shape = chrome.actionButtonShape,
                interactionSource = interactionSource,
            )
            .then(
                if (enabled) {
                    Modifier.hoverable(interactionSource = interactionSource, enabled = true)
                } else {
                    Modifier
                },
            )
            .themedPointerHoverIcon(enabled = enabled, icon = PointerIcon.Hand)
            .audioClickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = chrome.actionButtonShape,
            containerColor = buttonBackground,
            contentColor = buttonForeground,
            border = visualBorder,
            borderColor = null,
            useDefaultBorder = false,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = false,
            modifier = Modifier
                .size(chrome.actionButtonSize)
                .alpha(buttonAlpha)
                .themedInteractiveStateOverlay(
                    tokens = stateTokens,
                    shape = chrome.actionButtonShape,
                    enabled = enabled,
                    hovered = isHovered,
                    pressed = isPressed,
                    borderWidth = look.controlBorderWidth,
                    drawBorder = !useSharpBevel && !useRoundedBevel,
                )
                .then(
                    if (chromeTestTag != null) {
                        Modifier.testTag(chromeTestTag)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        when {
                            useSharpBevel -> if (look.retroControlBevel.enabled) {
                                Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = resolveRetroBevelPolarity(pressed = isPressed),
                                )
                            } else {
                                Modifier.bevel3DFrame(raised = !isPressed, thickness = 1.5.dp)
                            }

                            useRoundedBevel -> Modifier.roundedTactileBevel(
                                cornerRadius = look.desktopAdaptation.windowChrome.controlRadius
                                    .takeIf { it > 0.dp }
                                    ?: layout.cornerSmall,
                                raised = !isPressed,
                                drawRim = visualBorder == null,
                                enabled = enabled,
                            )

                            else -> Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = buttonForeground,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}

@Composable
internal fun FloaterCaptionActionsRow(
    panelId: String,
    title: String,
    chrome: ResolvedFloaterChrome,
    useCompactOverflow: Boolean,
    useTrafficLightControls: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    minTouchTarget: Dp,
    moreActionsCd: String,
    overflowStateDescription: String,
    geometryCd: String,
    geometryStateDescription: String,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    overflowMenuOpen: Boolean,
    onOverflowMenuOpenChange: (Boolean) -> Unit,
    onRestoreOverflowTriggerFocusChange: (Boolean) -> Unit,
    geometryPopoverOpen: Boolean,
    onGeometryPopoverOpenChange: (Boolean) -> Unit,
    onRequestRestoreGeometryTriggerFocus: () -> Unit,
    overflowTriggerFocusRequester: FocusRequester,
    geometryTriggerFocusRequester: FocusRequester,
    currentRect: LpRect,
    currentViewport: LpViewport,
    shadedHeaderHeightDp: Int,
    onFocus: () -> Unit,
    onGeometryFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onResetGeometry: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (useCompactOverflow) {
            Box {
                FloaterCaptionButton(
                    chrome = chrome,
                    icon = LinkpointIcons.Action.MoreVertical,
                    contentDescription = moreActionsCd,
                    stateDescription = overflowStateDescription,
                    chromeTestTag = "floater_overflow_chrome_$panelId",
                    sound = UiInteractionSound.SELECTION_TICK,
                    onClick = {
                        onFocus()
                        if (overflowMenuOpen) {
                            onOverflowMenuOpenChange(false)
                            onRestoreOverflowTriggerFocusChange(true)
                        } else {
                            onOverflowMenuOpenChange(true)
                        }
                    },
                    modifier = Modifier
                        .focusRequester(overflowTriggerFocusRequester)
                        .testTag("floater_overflow_$panelId"),
                )
                ThemedDropdownMenu(
                    expanded = overflowMenuOpen,
                    onDismissRequest = {
                        onOverflowMenuOpenChange(false)
                        onRestoreOverflowTriggerFocusChange(true)
                    },
                    modifier = Modifier.testTag("floater_overflow_menu_$panelId"),
                ) {
                    ThemedDropdownMenuItem(
                        text = { Text(text = geometryCd) },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoveObject,
                                contentDescription = null,
                            )
                        },
                        playInteractionSound = false,
                        stateDescription = geometryStateDescription,
                        onClick = {
                            onFocus()
                            onOverflowMenuOpenChange(false)
                            onGeometryPopoverOpenChange(true)
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                            .testTag("floater_overflow_geometry_$panelId"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(text = shadeCd) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (shaded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
                                contentDescription = null,
                            )
                        },
                        stateDescription = shadeStateDescription,
                        sound = UiInteractionSound.SELECTION_TICK,
                        onClick = {
                            onFocus()
                            onOverflowMenuOpenChange(false)
                            onRestoreOverflowTriggerFocusChange(true)
                            onToggleShade()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                            .testTag("floater_overflow_shade_$panelId"),
                    )
                    if (canMinimise) {
                        ThemedDropdownMenuItem(
                            text = { Text(text = minimiseCd) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Decrease,
                                    contentDescription = null,
                                )
                            },
                            sound = UiInteractionSound.DRAWER_CLOSE,
                            onClick = {
                                onOverflowMenuOpenChange(false)
                                onRestoreOverflowTriggerFocusChange(false)
                                onMinimise()
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                .testTag("floater_overflow_minimise_$panelId"),
                        )
                    }
                }
                if (geometryPopoverOpen) {
                    DesktopWindowGeometryPopover(
                        panelId = panelId,
                        windowTitle = title,
                        rect = currentRect,
                        viewport = currentViewport,
                        onFocus = onGeometryFocus,
                        onRectChange = onRectChange,
                        onReset = onResetGeometry,
                        onDismiss = {
                            onGeometryPopoverOpenChange(false)
                            onRequestRestoreGeometryTriggerFocus()
                        },
                        shaded = shaded,
                        headerHeightDp = shadedHeaderHeightDp,
                    )
                }
            }
            if (canClose && !useTrafficLightControls) {
                FloaterCaptionButton(
                    chrome = chrome,
                    icon = LinkpointIcons.Action.Close,
                    contentDescription = closeCd,
                    chromeTestTag = "floater_close_chrome_$panelId",
                    sound = UiInteractionSound.DRAWER_CLOSE,
                    onClick = onClose,
                    modifier = Modifier.testTag("floater_close_$panelId"),
                )
            }
        } else {
            Box {
                FloaterCaptionButton(
                    chrome = chrome,
                    icon = LinkpointIcons.Action.MoveObject,
                    contentDescription = geometryCd,
                    stateDescription = geometryStateDescription,
                    chromeTestTag = "floater_geometry_chrome_$panelId",
                    sound = if (geometryPopoverOpen) UiInteractionSound.DRAWER_CLOSE else null,
                    onClick = {
                        onFocus()
                        if (geometryPopoverOpen) {
                            onGeometryPopoverOpenChange(false)
                            onRequestRestoreGeometryTriggerFocus()
                        } else {
                            onGeometryPopoverOpenChange(true)
                        }
                    },
                    modifier = Modifier
                        .focusRequester(geometryTriggerFocusRequester)
                        .testTag("floater_geometry_$panelId"),
                )
                if (geometryPopoverOpen) {
                    DesktopWindowGeometryPopover(
                        panelId = panelId,
                        windowTitle = title,
                        rect = currentRect,
                        viewport = currentViewport,
                        onFocus = onGeometryFocus,
                        onRectChange = onRectChange,
                        onReset = onResetGeometry,
                        onDismiss = {
                            onGeometryPopoverOpenChange(false)
                            onRequestRestoreGeometryTriggerFocus()
                        },
                        shaded = shaded,
                        headerHeightDp = shadedHeaderHeightDp,
                    )
                }
            }
            if (!useTrafficLightControls) {
                FloaterStandardCaptionButtons(
                    panelId = panelId,
                    chrome = chrome,
                    shaded = shaded,
                    canMinimise = canMinimise,
                    canClose = canClose,
                    shadeCd = shadeCd,
                    shadeStateDescription = shadeStateDescription,
                    minimiseCd = minimiseCd,
                    closeCd = closeCd,
                    onFocus = onFocus,
                    onToggleShade = onToggleShade,
                    onMinimise = onMinimise,
                    onClose = onClose,
                )
            }
        }
    }
}
