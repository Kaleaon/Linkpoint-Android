package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.brutalistAwareBorderColor
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveFeedbackCardChrome
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.viewer.ui.shellOverlayBottomPadding
/** Canonical visual and semantic variants for [LinkpointStateBlock], matching `StateBlock.jsx`. */
enum class StateBlockKind {
    EMPTY,
    LOADING,
    ERROR,
    OFFLINE,

    /** C.17: retained figures past their live window — distinct from empty/error/loading. */
    STALE,
}

/**
 * Container framing mode for [LinkpointStateBlock].
 *
 * - [CARD] (default): wraps the block in a [ThemedCard] for standalone/full-pane empty states.
 * - [INLINE]: omits the outer [ThemedCard] border and tightens padding for blocks hosted inside
 *   already-framed cards, tool panels, dialogs, or multi-section sheets.
 */
enum class StateBlockSurface {
    CARD,
    INLINE,
}

/** Shared defaults and pure helpers for [LinkpointStateBlock] and skeleton primitives. */
object StatePrimitivesDefaults {
    val MIN_CTA_TOUCH_TARGET: Dp = 48.dp
    val MIN_SKELETON_HEIGHT: Dp = 320.dp
    const val SKELETON_TREE_DEFAULT_ROWS: Int = 7
    val SKELETON_TREE_DEPTH_PATTERN: List<Int> = listOf(0, 0, 1, 1, 2, 0, 1)
    val SKELETON_TREE_LABEL_WIDTH_FRACTIONS: List<Float> = listOf(0.56f, 0.68f, 0.44f, 0.62f, 0.50f, 0.72f, 0.38f)
    const val SHIMMER_MIN_ALPHA: Float = 0.32f
    const val SHIMMER_MAX_ALPHA: Float = 0.78f
    internal const val SHIMMER_MID_ALPHA: Float = (SHIMMER_MIN_ALPHA + SHIMMER_MAX_ALPHA) / 2f
    const val SHIMMER_DURATION_MS: Int = 1_050

    /**
     * Resolves the fill color for a skeleton placeholder box.
     *
     * In Brutalist mode (`ChromeProfile.BRUTALIST`), always returns an opaque surface fill
     * (`alpha == 1.0f`), stepping discretely between [ColorScheme.surfaceContainerHigh] and
     * [ColorScheme.surfaceContainerHighest] when decorative animation is active and rendering
     * static [ColorScheme.surfaceContainerHighest] when motion is collapsed. In non-Brutalist
     * modes, preserves the translucent shimmer alpha directly without per-frame contrast searches.
     */
    internal fun resolveSkeletonPlaceholderFillColor(
        colorScheme: ColorScheme,
        shimmerAlpha: Float,
        brutalist: Boolean,
        alphaScale: Float = 1f,
        animated: Boolean = true,
    ): Color = if (brutalist) {
        val opaqueTone = if (animated && shimmerAlpha < SHIMMER_MID_ALPHA) {
            colorScheme.surfaceContainerHigh
        } else {
            colorScheme.surfaceContainerHighest
        }
        opaqueTone.copy(alpha = 1f)
    } else {
        colorScheme.surfaceContainerHighest.copy(
            alpha = (shimmerAlpha * alphaScale).coerceIn(0f, 1f),
        )
    }

    fun usesCardFrame(surface: StateBlockSurface): Boolean = surface == StateBlockSurface.CARD

    fun outerHorizontalPadding(
        surface: StateBlockSurface,
        compactInline: Boolean,
        listSpacing: Dp,
    ): Dp = when (surface) {
        StateBlockSurface.CARD -> if (compactInline) listSpacing else 16.dp
        StateBlockSurface.INLINE -> if (compactInline) (listSpacing / 2).coerceAtLeast(4.dp) else listSpacing
    }

    fun outerVerticalPadding(
        surface: StateBlockSurface,
        compactInline: Boolean,
        listSpacing: Dp,
    ): Dp = when (surface) {
        StateBlockSurface.CARD -> if (compactInline) (listSpacing / 2).coerceAtLeast(4.dp) else 12.dp
        StateBlockSurface.INLINE -> if (compactInline) (listSpacing / 2).coerceAtLeast(2.dp) else listSpacing.coerceAtMost(8.dp)
    }

    fun defaultIcon(kind: StateBlockKind): ImageVector = when (kind) {
        StateBlockKind.EMPTY -> LinkpointIcons.Comms.Inbox
        StateBlockKind.LOADING -> LinkpointIcons.Status.Loading
        StateBlockKind.ERROR -> LinkpointIcons.Status.ErrorOutline
        StateBlockKind.OFFLINE -> LinkpointIcons.Status.CloudOffline
        StateBlockKind.STALE -> LinkpointIcons.Nav.History
    }

    fun liveRegionMode(kind: StateBlockKind): LiveRegionMode = when (kind) {
        StateBlockKind.ERROR -> LiveRegionMode.Assertive
        StateBlockKind.EMPTY, StateBlockKind.LOADING, StateBlockKind.OFFLINE, StateBlockKind.STALE -> LiveRegionMode.Polite
    }

    fun clampProgress(progress: Float?): Float? = progress?.coerceIn(0f, 1f)

    /**
     * Own scrolling only under a finite, positive height bound. Infinite
     * (unbounded host), NaN, zero, and negative heights leave scrolling to
     * the parent; Compose throws on verticalScroll under infinite bounds.
     */
    fun shouldScroll(scrollable: Boolean, maxHeight: Dp): Boolean = scrollable && maxHeight.value.isFinite() && maxHeight.value > 0f
}

/**
 * Shared empty, loading, error, and offline state container adapting to all six Linkpoint
 * layout packs and WCAG AA contrast tokens (`buildLinkpointColorScheme`).
 */
@Composable
fun LinkpointStateBlock(
    message: String,
    modifier: Modifier = Modifier,
    kind: StateBlockKind = StateBlockKind.EMPTY,
    surface: StateBlockSurface = StateBlockSurface.CARD,
    title: String? = null,
    icon: ImageVector = StatePrimitivesDefaults.defaultIcon(kind),
    progress: Float? = null,
    diagnosticLog: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    scrollable: Boolean = true,
    primaryActionTestTag: String = "linkpoint_state_block_primary_cta",
    messageTestTag: String? = null,
    applyShellOverlayBottomPadding: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current

    val accentColor: Color = when (kind) {
        StateBlockKind.EMPTY -> cs.primary

        StateBlockKind.LOADING -> cs.primary

        StateBlockKind.ERROR -> cs.error

        StateBlockKind.OFFLINE -> lp.warn

        // C.17: stale is muted — never ok/live colour.
        StateBlockKind.STALE -> cs.onSurfaceVariant
    }
    val containerColor: Color? = when (kind) {
        StateBlockKind.ERROR -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
        else -> null
    }
    val isError = kind == StateBlockKind.ERROR
    val usesWireframeChrome = look.usesWireframeChromePolicy
    val feedbackChrome = resolveFeedbackCardChrome(
        look = look,
        colorScheme = cs,
        accentColor = accentColor,
        isActive = isError,
        containerColor = containerColor,
        baseTitleStyle = MaterialTheme.typography.titleSmall,
    )
    val borderStroke: BorderStroke? = if (isError || usesWireframeChrome) {
        feedbackChrome.border
    } else {
        null
    }
    val accentBarColor: Color? = when (kind) {
        StateBlockKind.ERROR -> cs.error
        StateBlockKind.OFFLINE -> lp.warn
        StateBlockKind.STALE -> cs.onSurfaceVariant
        StateBlockKind.EMPTY, StateBlockKind.LOADING -> null
    }
    val clampedProgress = StatePrimitivesDefaults.clampProgress(progress)
    val compactInline = !scrollable && currentEffectiveFontScale() >= 1.5f
    val outerHorizontalPadding = StatePrimitivesDefaults.outerHorizontalPadding(
        surface = surface,
        compactInline = compactInline,
        listSpacing = look.densityTokens.listSpacing,
    )
    val outerVerticalPadding = StatePrimitivesDefaults.outerVerticalPadding(
        surface = surface,
        compactInline = compactInline,
        listSpacing = look.densityTokens.listSpacing,
    )
    val contentSpacing = if (compactInline) {
        (look.densityTokens.listSpacing / 2).coerceAtLeast(4.dp)
    } else {
        look.densityTokens.listSpacing
    }
    val resolvedCardContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
    )
    val compactCardPadding = if (compactInline) {
        PaddingValues(
            horizontal = resolveThemedCardHorizontalPadding(
                look = look,
                defaultHorizontal = look.densityTokens.cardPadding,
                containerColor = resolvedCardContainer,
            ),
            vertical = (look.densityTokens.cardPadding / 2).coerceAtLeast(6.dp),
        )
    } else {
        null
    }

    val stateContent: @Composable () -> Unit = {
        // A state block hosted in an unbounded-height parent (e.g. a
        // LazyColumn item) must not verticalScroll: Compose throws on
        // infinite max-height constraints. Only scroll when bounded.
        // Remembered unconditionally so a bounded/unbounded host flip
        // keeps the same composition slot and scroll position.
        val scrollState = rememberScrollState()
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (StatePrimitivesDefaults.shouldScroll(scrollable, maxHeight)) {
                            Modifier.verticalScroll(scrollState)
                        } else {
                            Modifier
                        },
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
            ) {
                if (kind == StateBlockKind.LOADING && clampedProgress == null) {
                    CrystalLoader(
                        size = if (compactInline) 32.dp else 40.dp,
                        variant = CrystalLoaderVariant.Block,
                        bounded = false,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(if (compactInline) 32.dp else 44.dp)
                            .clip(look.badgeShape)
                            .background(feedbackChrome.iconBoxContainerColor)
                            .then(
                                if (feedbackChrome.iconBoxBorder != null) {
                                    Modifier.themedBorder(
                                        border = feedbackChrome.iconBoxBorder,
                                        shape = look.badgeShape,
                                        containerColor = feedbackChrome.iconBoxContainerColor,
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = feedbackChrome.iconTint,
                            modifier = Modifier.size(if (compactInline) 18.dp else 24.dp),
                        )
                    }
                }

                if (!title.isNullOrBlank()) {
                    val formattedTitle = feedbackChrome.formatTitle(title)
                    Text(
                        text = formattedTitle,
                        style = feedbackChrome.headerTitleStyle,
                        fontWeight = feedbackChrome.headerTitleStyle.fontWeight ?: FontWeight.SemiBold,
                        color = cs.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (formattedTitle != title) {
                                    Modifier.semantics { contentDescription = title }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }

                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (messageTestTag != null) {
                                Modifier.testTag(messageTestTag)
                            } else {
                                Modifier
                            },
                        )
                        .then(
                            if (kind == StateBlockKind.ERROR) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        ),
                )

                if (clampedProgress != null) {
                    ThemedLinearTrack(
                        progress = clampedProgress,
                        fillColor = accentColor,
                        contentDescription = viewerStringResource("state_block_loading_progress_cd", "Loading progress"),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                    )
                }

                if (!diagnosticLog.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(look.tileShape)
                            .background(cs.surfaceContainerLowest)
                            .themedBorder(
                                color = look.wireframeInactiveBorderColor(cs),
                                shape = look.tileShape,
                                containerColor = cs.surfaceContainerLowest,
                            ),
                    ) {
                        Text(
                            text = diagnosticLog,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            ),
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                        )
                    }
                }

                if ((!actionLabel.isNullOrBlank() && onAction != null) ||
                    (!secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null)
                ) {
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = contentSpacing,
                    ) {
                        if (!actionLabel.isNullOrBlank() && onAction != null) {
                            ThemedButton(
                                onClick = onAction,
                                modifier = Modifier
                                    .defaultMinSize(
                                        minWidth = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                                        minHeight = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                                    )
                                    .testTag(primaryActionTestTag),
                                variant = ThemedButtonVariant.PRIMARY,
                            ) {
                                Text(actionLabel)
                            }
                        }
                        if (!secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null) {
                            ThemedButton(
                                onClick = onSecondaryAction,
                                modifier = Modifier
                                    .defaultMinSize(
                                        minWidth = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                                        minHeight = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                                    )
                                    .testTag("linkpoint_state_block_secondary_cta"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(secondaryActionLabel)
                            }
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (applyShellOverlayBottomPadding) {
                    Modifier.shellOverlayBottomPadding()
                } else {
                    Modifier
                },
            )
            .padding(horizontal = outerHorizontalPadding, vertical = outerVerticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        val frameModifier = Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .testTag("linkpoint_state_block_${kind.name.lowercase()}")

        if (StatePrimitivesDefaults.usesCardFrame(surface)) {
            ThemedCard(
                containerColor = containerColor,
                contentColor = if (kind == StateBlockKind.ERROR) cs.onSurface else null,
                border = borderStroke,
                useDefaultBorder = !isError && !usesWireframeChrome,
                accentBarColor = accentBarColor,
                contentPadding = compactCardPadding,
                modifier = frameModifier,
            ) {
                stateContent()
            }
        } else {
            Box(
                modifier = frameModifier,
                contentAlignment = Alignment.Center,
            ) {
                stateContent()
            }
        }
    }
}

private data class SkeletonShimmerState(
    val alpha: Float,
    val animated: Boolean,
)

@Composable
private fun rememberSkeletonShimmerState(): SkeletonShimmerState {
    val motion = rememberEffectiveLinkpointMotion()
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = true,
        reducedMotion = motion.isMotionCollapsed,
        decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,
    )
    if (!shouldAnimate) {
        return SkeletonShimmerState(
            alpha = StatePrimitivesDefaults.SHIMMER_MID_ALPHA,
            animated = false,
        )
    }
    val transition = rememberInfiniteTransition(label = "linkpoint_skeleton_shimmer")
    val alpha by transition.animateFloat(
        initialValue = StatePrimitivesDefaults.SHIMMER_MIN_ALPHA,
        targetValue = StatePrimitivesDefaults.SHIMMER_MAX_ALPHA,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = StatePrimitivesDefaults.SHIMMER_DURATION_MS,
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "linkpoint_skeleton_alpha",
    )
    return SkeletonShimmerState(alpha = alpha, animated = true)
}

@Composable
private fun SkeletonPlaceholderBox(
    shape: Shape,
    shimmer: SkeletonShimmerState,
    modifier: Modifier = Modifier,
    alphaScale: Float = 1f,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val usesWireframeChrome = look.usesWireframeChromePolicy
    val fillColor = StatePrimitivesDefaults.resolveSkeletonPlaceholderFillColor(
        colorScheme = cs,
        shimmerAlpha = shimmer.alpha,
        brutalist = usesWireframeChrome,
        alphaScale = alphaScale,
        animated = shimmer.animated,
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(fillColor)
            .then(
                if (usesWireframeChrome) {
                    Modifier.themedBorder(
                        color = look.brutalistAwareBorderColor(
                            color = look.controlBorder,
                            alpha = 1f,
                            opaqueFallback = look.wireframeInactiveBorderColor(cs),
                        ),
                        width = 1.dp,
                        shape = shape,
                        containerColor = fillColor,
                    )
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
private fun SkeletonBar(
    widthFraction: Float,
    height: Dp,
    shimmer: SkeletonShimmerState,
    modifier: Modifier = Modifier,
    alphaScale: Float = 1f,
) {
    val look = LocalLinkpointLook.current
    SkeletonPlaceholderBox(
        shape = look.progressTrackShape,
        shimmer = shimmer,
        alphaScale = alphaScale,
        modifier = modifier
            .fillMaxWidth(widthFraction.coerceIn(0.05f, 1f))
            .height(height),
    )
}

/**
 * Themed shimmer skeleton for list/search results with polite TalkBack live-region announcements.
 */
@Composable
fun SkeletonCardList(
    modifier: Modifier = Modifier,
    count: Int = 3,
    contentDescription: String? = null,
    minHeight: Dp = StatePrimitivesDefaults.MIN_SKELETON_HEIGHT,
) {
    val look = LocalLinkpointLook.current
    val fallback = viewerStringResource("loading_state_default", "Loading…")
    val resolved = LinkpointLoadingStateDefaults.resolveContentDescription(
        contentDescription = contentDescription,
        label = null,
        fallbackDescription = fallback,
    )
    val shimmer = rememberSkeletonShimmerState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (minHeight > 0.dp) Modifier.defaultMinSize(minHeight = minHeight) else Modifier)
            .testTag("skeleton_card_list")
            .linkpointLoadingStatusSemantics(resolved),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        repeat(count.coerceAtLeast(1)) { index ->
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.cardPadding),
                ) {
                    SkeletonPlaceholderBox(
                        shape = look.badgeShape,
                        shimmer = shimmer,
                        modifier = Modifier.size(36.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        SkeletonBar(
                            widthFraction = if (index % 2 == 0) 0.62f else 0.74f,
                            height = 14.dp,
                            shimmer = shimmer,
                        )
                        SkeletonBar(
                            widthFraction = if (index % 2 == 0) 0.42f else 0.52f,
                            height = 10.dp,
                            shimmer = shimmer,
                            alphaScale = 0.85f,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Themed shimmer skeleton for hierarchical folder trees (e.g., Inventory) with indented chevron,
 * folder icon, and variable label placeholders, reduced-motion support, and polite TalkBack
 * live-region announcements.
 */
@Composable
fun SkeletonTree(
    modifier: Modifier = Modifier,
    rows: Int = StatePrimitivesDefaults.SKELETON_TREE_DEFAULT_ROWS,
    contentDescription: String? = null,
    minHeight: Dp = StatePrimitivesDefaults.MIN_SKELETON_HEIGHT,
) {
    val look = LocalLinkpointLook.current
    val fallback = viewerStringResource("loading_state_default", "Loading…")
    val resolved = LinkpointLoadingStateDefaults.resolveContentDescription(
        contentDescription = contentDescription,
        label = null,
        fallbackDescription = fallback,
    )
    val shimmer = rememberSkeletonShimmerState()
    val depthPattern = StatePrimitivesDefaults.SKELETON_TREE_DEPTH_PATTERN
    val labelWidths = StatePrimitivesDefaults.SKELETON_TREE_LABEL_WIDTH_FRACTIONS
    val rowCount = rows.coerceAtLeast(1)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (minHeight > 0.dp) Modifier.defaultMinSize(minHeight = minHeight) else Modifier)
            .testTag("skeleton_tree")
            .linkpointLoadingStatusSemantics(resolved),
    ) {
        repeat(rowCount) { index ->
            val depth = depthPattern[index % depthPattern.size]
            val startIndent = 16.dp + (depth * 18).dp
            val widthFraction = labelWidths[index % labelWidths.size]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(start = startIndent, end = look.densityTokens.sectionSpacing)
                    .testTag("skeleton_tree_row_$index"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                SkeletonPlaceholderBox(
                    shape = look.badgeShape,
                    shimmer = shimmer,
                    alphaScale = 0.85f,
                    modifier = Modifier.size(16.dp),
                )
                SkeletonPlaceholderBox(
                    shape = look.badgeShape,
                    shimmer = shimmer,
                    modifier = Modifier.size(20.dp),
                )
                SkeletonBar(
                    widthFraction = widthFraction,
                    height = 14.dp,
                    shimmer = shimmer,
                )
            }
            if (index < rowCount - 1) {
                ThemedHorizontalDivider()
            }
        }
    }
}

/**
 * Themed shimmer skeleton for detail panels, previews, and media cards with polite TalkBack
 * live-region announcements.
 */
@Composable
fun SkeletonDetail(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    minHeight: Dp = StatePrimitivesDefaults.MIN_SKELETON_HEIGHT,
) {
    val look = LocalLinkpointLook.current
    val fallback = viewerStringResource("loading_state_default", "Loading…")
    val resolved = LinkpointLoadingStateDefaults.resolveContentDescription(
        contentDescription = contentDescription,
        label = null,
        fallbackDescription = fallback,
    )
    val shimmer = rememberSkeletonShimmerState()

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .then(if (minHeight > 0.dp) Modifier.defaultMinSize(minHeight = minHeight) else Modifier)
            .testTag("skeleton_detail")
            .linkpointLoadingStatusSemantics(resolved),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            SkeletonBar(widthFraction = 0.52f, height = 16.dp, shimmer = shimmer)
            SkeletonBar(widthFraction = 0.92f, height = 11.dp, shimmer = shimmer, alphaScale = 0.9f)
            SkeletonBar(widthFraction = 0.78f, height = 11.dp, shimmer = shimmer, alphaScale = 0.85f)
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                SkeletonPlaceholderBox(
                    shape = look.tileShape,
                    shimmer = shimmer,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                SkeletonPlaceholderBox(
                    shape = look.tileShape,
                    shimmer = shimmer,
                    alphaScale = 0.85f,
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp),
                )
            }
        }
    }
}
