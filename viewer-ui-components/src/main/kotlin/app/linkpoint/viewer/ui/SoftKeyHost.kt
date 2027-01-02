package app.linkpoint.viewer.ui

import android.view.View
import android.webkit.WebView
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.LocalInsideModalWindow
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import java.util.UUID
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/** Convenience overload for Compose `onPreviewKeyEvent` handlers inside Dialog/Sheet/Popup windows. */
fun SoftKeyHost.dispatchComposeKeyEvent(
    event: ComposeKeyEvent,
    focusedView: View? = null,
    ignoreTextInputLock: Boolean = false,
    isImeVisible: Boolean = false,
): Boolean {
    val native = event.nativeKeyEvent
    val activeFocus = focusedView?.findFocus()
    return dispatchKeyEvent(
        keyCode = native.keyCode,
        action = native.action,
        repeatCount = native.repeatCount,
        isTextEditorFocused = activeFocus?.onCheckIsTextEditor() == true || activeFocus is WebView,
        ignoreTextInputLock = ignoreTextInputLock,
        isImeVisible = isImeVisible,
    )
}

/** CompositionLocal exposing the app-wide [SoftKeyHost] LIFO registry. */
val LocalSoftKeyRegistry = staticCompositionLocalOf<SoftKeyHost?> { null }

@Composable
fun RegisterSoftKeys(
    left: SoftKeyAction? = null,
    center: SoftKeyAction? = null,
    right: SoftKeyAction? = null,
    enabled: Boolean = true,
    priority: SoftKeyPriority = SoftKeyPriority.SCREEN,
) {
    val registry = LocalSoftKeyRegistry.current ?: return
    val entryId = remember { UUID.randomUUID().toString() }
    val currentLeft by rememberUpdatedState(left)
    val currentCenter by rememberUpdatedState(center)
    val currentRight by rememberUpdatedState(right)
    val currentPriority by rememberUpdatedState(priority)
    val currentPerformUiAudio by rememberUpdatedState(rememberUiAudioPerformer())

    fun wrapAction(
        action: SoftKeyAction,
        latestProvider: () -> SoftKeyAction?,
    ): SoftKeyAction = SoftKeyAction(
        label = action.label,
        enabled = action.enabled,
        legendOnly = action.legendOnly,
        sound = action.sound,
        allowDuringTextInput = action.allowDuringTextInput,
        onInvoke = {
            val latest = latestProvider() ?: return@SoftKeyAction
            val cue = latest.sound
            if (cue != null) {
                currentPerformUiAudio(cue)
            }
            latest.onInvoke()
        },
    )

    fun buildEntry(): SoftKeyEntry = SoftKeyEntry(
        id = entryId,
        left = currentLeft?.let { action -> wrapAction(action) { currentLeft } },
        center = currentCenter?.let { action -> wrapAction(action) { currentCenter } },
        right = currentRight?.let { action -> wrapAction(action) { currentRight } },
        priority = currentPriority,
    )

    DisposableEffect(registry, entryId, enabled) {
        if (enabled) {
            registry.pushOrUpdate(buildEntry())
        }
        onDispose {
            registry.pop(entryId)
        }
    }

    if (enabled) {
        SideEffect {
            registry.pushOrUpdate(buildEntry())
        }
    }
}

/**
 * Combines [PredictiveBackHandler] with [RegisterSoftKeys] so hardware right-soft-key presses on
 * keypad devices follow the same LIFO interception lifecycle as system back presses without
 * opting the activity out of Android's predictive back pipeline.
 */
@Composable
fun BackHandlerWithSoftKey(
    enabled: Boolean = true,
    registerSoftKeys: Boolean = true,
    softKeyLeft: SoftKeyAction? = null,
    softKeyCenter: SoftKeyAction? = null,
    softKeyRightLabel: String? = null,
    softKeyRightSound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    priority: SoftKeyPriority = if (LocalInsideModalWindow.current) SoftKeyPriority.MODAL else SoftKeyPriority.SCREEN,
    onBack: () -> Unit,
) {
    val currentOnBack by rememberUpdatedState(onBack)
    // ui-audio-quiet: BackHandlerWithSoftKey delegates back audio policy to caller's onBack callback
    PredictiveBackHandler(enabled = enabled) { progressFlow ->
        try {
            progressFlow.collect {}
            currentOnBack()
        } catch (e: CancellationException) {
            throw e
        }
    }
    val defaultCenterSoftKeyLabel = viewerStringResource("shell_soft_key_select", "Select")
    val defaultBackSoftKeyLabel = viewerStringResource("shell_soft_key_back", "Back")
    RegisterSoftKeys(
        left = softKeyLeft,
        center = softKeyCenter ?: SoftKeyAction(
            label = defaultCenterSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = softKeyRightLabel ?: defaultBackSoftKeyLabel,
            sound = softKeyRightSound,
            allowDuringTextInput = true,
            onInvoke = { currentOnBack() },
        ),
        enabled = enabled && registerSoftKeys,
        priority = priority,
    )
}

data class SoftKeyBarColors(
    val containerColor: Color,
    val foregroundColor: Color,
    val disabledColor: Color,
)

/**
 * Pure color resolver for [SoftKeyBar], calibrating active labels against
 * [ColorScheme.surfaceContainerHigh] at [ColorContrast.textFloor] (4.5:1 standard, 7.0:1 high
 * contrast) and delegating disabled labels to [ThemedControlStateTokens.listRowDisabledTitleColor]
 * (opaque, calibrated against `surfaceContainerHighOpaque` at 3.0:1 standard, 4.5:1 high contrast).
 */
fun resolveSoftKeyBarColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean,
): SoftKeyBarColors {
    val containerColor = colorScheme.surfaceContainerHigh
    val foregroundColor = ColorContrast.bestOnColor(
        container = containerColor,
        preferred = colorScheme.onSurface,
        alternate = colorScheme.onBackground,
        minRatio = ColorContrast.textFloor(highContrast),
    )
    return SoftKeyBarColors(
        containerColor = containerColor,
        foregroundColor = foregroundColor,
        disabledColor = stateTokens.listRowDisabledTitleColor,
    )
}

fun softKeySlotColor(
    action: SoftKeyAction?,
    foregroundColor: Color,
    disabledColor: Color,
    textInputFocused: Boolean = false,
): Color = when {
    action == null -> foregroundColor
    action.legendOnly -> foregroundColor
    !action.enabled -> disabledColor
    textInputFocused && !action.allowDuringTextInput -> disabledColor
    else -> foregroundColor
}

data class SoftKeySlotPlacements(
    val leftWidth: Int,
    val centerWidth: Int,
    val rightWidth: Int,
    val leftX: Int,
    val centerX: Int,
    val rightX: Int,
)

/**
 * Pure slot-width and horizontal placement solver for [SoftKeyBar].
 *
 * Blank slots reserve `0` width (and no inter-slot gap) so populated labels receive the full
 * available width on compact `320dp` displays at `2.0x` font scale, falling back to proportional
 * allocation only when the sum of populated intrinsic widths exceeds [availableWidth].
 */
fun computeSoftKeySlotPlacements(
    availableWidth: Int,
    gap: Int,
    leftIntrinsicWidth: Int,
    centerIntrinsicWidth: Int,
    rightIntrinsicWidth: Int,
    hasLeft: Boolean,
    hasCenter: Boolean,
    hasRight: Boolean,
): SoftKeySlotPlacements {
    val safeAvailable = availableWidth.coerceAtLeast(0)
    val safeGap = gap.coerceAtLeast(0)
    val wL = if (hasLeft) leftIntrinsicWidth.coerceAtLeast(0) else 0
    val wC = if (hasCenter) centerIntrinsicWidth.coerceAtLeast(0) else 0
    val wR = if (hasRight) rightIntrinsicWidth.coerceAtLeast(0) else 0
    val populatedCount = (if (hasLeft) 1 else 0) + (if (hasCenter) 1 else 0) + (if (hasRight) 1 else 0)
    if (populatedCount == 0 || safeAvailable == 0) {
        return SoftKeySlotPlacements(0, 0, 0, 0, 0, safeAvailable)
    }
    val totalGaps = (populatedCount - 1) * safeGap
    val usableWidth = (safeAvailable - totalGaps).coerceAtLeast(0)
    val totalIntrinsic = wL + wC + wR

    val leftWidth: Int
    val centerWidth: Int
    val rightWidth: Int
    if (totalIntrinsic <= usableWidth) {
        leftWidth = wL
        centerWidth = wC
        rightWidth = wR
    } else if (totalIntrinsic == 0) {
        leftWidth = 0
        centerWidth = 0
        rightWidth = 0
    } else {
        var allocL = if (hasLeft) ((usableWidth.toLong() * wL) / totalIntrinsic).toInt() else 0
        var allocC = if (hasCenter) ((usableWidth.toLong() * wC) / totalIntrinsic).toInt() else 0
        var allocR = if (hasRight) ((usableWidth.toLong() * wR) / totalIntrinsic).toInt() else 0
        val remainder = (usableWidth - allocL - allocC - allocR).coerceAtLeast(0)
        if (remainder > 0) {
            when {
                hasCenter && wC >= wL && wC >= wR -> allocC += remainder
                hasLeft && wL >= wR -> allocL += remainder
                hasRight -> allocR += remainder
                hasCenter -> allocC += remainder
                else -> allocL += remainder
            }
        }
        leftWidth = allocL
        centerWidth = allocC
        rightWidth = allocR
    }

    val leftX = 0
    val rightX = (safeAvailable - rightWidth).coerceAtLeast(0)
    val centerX = if (!hasCenter) {
        0
    } else {
        val minCenterX = if (hasLeft) leftWidth + safeGap else 0
        val maxCenterX = (if (hasRight) rightX - safeGap - centerWidth else safeAvailable - centerWidth)
            .coerceAtLeast(minCenterX)
        val idealCenterX = (safeAvailable - centerWidth) / 2
        idealCenterX.coerceIn(minCenterX, maxCenterX)
    }

    return SoftKeySlotPlacements(
        leftWidth = leftWidth,
        centerWidth = centerWidth,
        rightWidth = rightWidth,
        leftX = leftX,
        centerX = centerX,
        rightX = rightX,
    )
}

/**
 * Compact, theme-aware bottom soft-key legend bar for flip phones and keypad handsets.
 *
 * Keeps vertical footprint compact (`>= 32.dp`) for 320x533dp displays while expanding cleanly
 * at 2.0x font scale and guaranteeing WCAG 2.1 AA foreground contrast across all palettes via
 * [ColorContrast.bestOnColor].
 *
 * When [clampToBookLeadingPane] is enabled and [LocalWindowPosture] reports a BOOK foldable with
 * valid split geometry (or [bookLeadingPaneWidthDpOverride] is supplied), clamps the bar width to
 * the leading pane, aligns to logical [Alignment.BottomStart], and omits trailing safe-area insets
 * beside the vertical hinge.
 */
@Composable
fun SoftKeyBar(
    modifier: Modifier = Modifier,
    registry: SoftKeyHost? = LocalSoftKeyRegistry.current,
    applySystemBarPadding: Boolean = true,
    tagPrefix: String = "soft_key",
    clampToBookLeadingPane: Boolean = true,
    bookLeadingPaneWidthDpOverride: Dp? = null,
    omitStartSystemBarInset: Boolean = false,
) {
    val entryState = registry?.activeEntry?.collectAsStateWithLifecycle()
    val activeEntry = entryState?.value
    val textInputFocusedState = registry?.isTextInputFocused?.collectAsStateWithLifecycle()
    val externalTextInputFocusedFlow =
        registry?.externalTextInputFocusedState ?: LocalWorldInputController.current?.textInputFocusedState
    val externalTextInputFocusedState = externalTextInputFocusedFlow?.collectAsStateWithLifecycle()
    val imeVisible = rememberEffectiveImeVisible()
    val textInputFocused =
        textInputFocusedState?.value == true ||
            externalTextInputFocusedState?.value == true ||
            imeVisible
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val colors = remember(cs, stateTokens, highContrast) {
        resolveSoftKeyBarColors(
            colorScheme = cs,
            stateTokens = stateTokens,
            highContrast = highContrast,
        )
    }
    val containerColor = colors.containerColor
    val foregroundColor = colors.foregroundColor
    val disabledColor = colors.disabledColor
    val leftLabel = activeEntry?.left?.label.orEmpty()
    val centerLabel = activeEntry?.center?.label.orEmpty()
    val rightLabel = activeEntry?.right?.label.orEmpty()
    val densityTokens = look.densityTokens
    val slotSpacing = densityTokens.listSpacing
    val windowWidthDp = rememberWindowWidthDp()
    val resolvedBookLeadingPaneWidthDp = when {
        !clampToBookLeadingPane -> null
        bookLeadingPaneWidthDpOverride != null -> bookLeadingPaneWidthDpOverride.coerceAtLeast(0.dp)
        else -> rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
    }
    val systemBarPaddingModifier = when {
        !applySystemBarPadding -> Modifier

        resolvedBookLeadingPaneWidthDp != null && omitStartSystemBarInset ->
            Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom)

        resolvedBookLeadingPaneWidthDp != null -> Modifier.safeBookLeadingBottomBarPadding()

        omitStartSystemBarInset ->
            Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.End)

        else -> Modifier.safeBottomBarPadding()
    }

    // No bar-level stateDescription: the three label Texts below already expose
    // each soft-key label to TalkBack, so a joined description here would make
    // every label announce twice during traversal.
    val barSurface: @Composable (Modifier) -> Unit = { surfaceModifier ->
        ThemedSurface(
            modifier = surfaceModifier.testTag("${tagPrefix}_bar"),
            containerColor = containerColor,
            contentColor = foregroundColor,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = true,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(systemBarPaddingModifier),
            ) {
                ThemedHorizontalDivider()
                Layout(
                    content = {
                        Text(
                            text = leftLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = softKeySlotColor(activeEntry?.left, foregroundColor, disabledColor, textInputFocused),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.testTag("${tagPrefix}_left"),
                        )
                        Text(
                            text = centerLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = softKeySlotColor(activeEntry?.center, foregroundColor, disabledColor, textInputFocused),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("${tagPrefix}_center"),
                        )
                        Text(
                            text = rightLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = softKeySlotColor(activeEntry?.right, foregroundColor, disabledColor, textInputFocused),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier.testTag("${tagPrefix}_right"),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = SOFT_KEY_BAR_HEIGHT_DP.dp)
                        .padding(horizontal = densityTokens.textButtonHorizontalPadding, vertical = densityTokens.microSpacing),
                ) { measurables, constraints ->
                    val hasLeft = leftLabel.isNotBlank()
                    val hasCenter = centerLabel.isNotBlank()
                    val hasRight = rightLabel.isNotBlank()
                    val gapPx = slotSpacing.roundToPx()
                    val maxHeight = constraints.maxHeight
                    val leftIntrinsic = if (hasLeft) measurables[0].maxIntrinsicWidth(maxHeight) else 0
                    val centerIntrinsic = if (hasCenter) measurables[1].maxIntrinsicWidth(maxHeight) else 0
                    val rightIntrinsic = if (hasRight) measurables[2].maxIntrinsicWidth(maxHeight) else 0
                    val availableWidth = if (constraints.hasBoundedWidth) {
                        constraints.maxWidth
                    } else {
                        val populatedCount = (if (hasLeft) 1 else 0) + (if (hasCenter) 1 else 0) + (if (hasRight) 1 else 0)
                        leftIntrinsic + centerIntrinsic + rightIntrinsic + (populatedCount - 1).coerceAtLeast(0) * gapPx
                    }
                    val placements = computeSoftKeySlotPlacements(
                        availableWidth = availableWidth,
                        gap = gapPx,
                        leftIntrinsicWidth = leftIntrinsic,
                        centerIntrinsicWidth = centerIntrinsic,
                        rightIntrinsicWidth = rightIntrinsic,
                        hasLeft = hasLeft,
                        hasCenter = hasCenter,
                        hasRight = hasRight,
                    )
                    val leftPlaceable = measurables[0].measure(
                        Constraints(
                            minWidth = 0,
                            maxWidth = placements.leftWidth,
                            minHeight = 0,
                            maxHeight = maxHeight,
                        ),
                    )
                    val centerPlaceable = measurables[1].measure(
                        Constraints(
                            minWidth = 0,
                            maxWidth = placements.centerWidth,
                            minHeight = 0,
                            maxHeight = maxHeight,
                        ),
                    )
                    val rightPlaceable = measurables[2].measure(
                        Constraints(
                            minWidth = 0,
                            maxWidth = placements.rightWidth,
                            minHeight = 0,
                            maxHeight = maxHeight,
                        ),
                    )
                    val barHeight = maxOf(
                        constraints.minHeight,
                        leftPlaceable.height,
                        centerPlaceable.height,
                        rightPlaceable.height,
                    ).coerceAtMost(maxHeight)
                    layout(availableWidth, barHeight) {
                        leftPlaceable.placeRelative(
                            x = placements.leftX,
                            y = (barHeight - leftPlaceable.height) / 2,
                        )
                        centerPlaceable.placeRelative(
                            x = placements.centerX,
                            y = (barHeight - centerPlaceable.height) / 2,
                        )
                        rightPlaceable.placeRelative(
                            x = placements.rightX,
                            y = (barHeight - rightPlaceable.height) / 2,
                        )
                    }
                }
            }
        }
    }
    if (resolvedBookLeadingPaneWidthDp != null) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.BottomStart,
        ) {
            barSurface(
                Modifier
                    .widthIn(max = resolvedBookLeadingPaneWidthDp)
                    .fillMaxWidth(),
            )
        }
    } else {
        barSurface(modifier.fillMaxWidth())
    }
}

/**
 * In-modal [SoftKeyBar] rendered inside separate [androidx.compose.ui.window.Dialog] and
 * [androidx.compose.material3.ModalBottomSheet] windows when keypad mode is active and the
 * software IME is hidden, ensuring soft-key hints stay visible above the modal scrim.
 */
@Composable
fun ModalSoftKeyBar(
    modifier: Modifier = Modifier,
    registry: SoftKeyHost? = LocalSoftKeyRegistry.current,
    applySystemBarPadding: Boolean = true,
    clampToBookLeadingPane: Boolean = LocalHingeSafeModalPaneMetrics.current == null,
    bookLeadingPaneWidthDpOverride: Dp? = null,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val imeVisible = rememberEffectiveImeVisible()
    if (keypadActive && !imeVisible) {
        SoftKeyBar(
            modifier = modifier,
            registry = registry,
            applySystemBarPadding = applySystemBarPadding,
            tagPrefix = "modal_soft_key",
            clampToBookLeadingPane = clampToBookLeadingPane,
            bookLeadingPaneWidthDpOverride = bookLeadingPaneWidthDpOverride,
        )
    }
}

const val SOFT_KEY_BAR_HEIGHT_DP = 32
