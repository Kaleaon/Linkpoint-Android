package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
/**
 * Visual placeholder rendered by [LinkpointAsyncStateContainer] while [AsyncLoadState.Loading]
 * is active and no custom `loadingContent` lambda is supplied.
 */
enum class LinkpointLoadingPlaceholder {
    /** Structured card list skeleton ([SkeletonCardList]) — default for [LinkpointLoadingLayout.Block]. */
    CardList,

    /** Structured detail card skeleton ([SkeletonDetail]) for detail panes, profiles, and editors. */
    Detail,

    /** Structured hierarchical tree skeleton ([SkeletonTree]) for folder trees. */
    Tree,

    /** Compact branded spinner ([LinkpointLoadingState]) — default for [LinkpointLoadingLayout.Inline]. */
    Spinner,
}

/**
 * Shared sizing, accessibility, and message resolution defaults for
 * [LinkpointAsyncStateContainer] and [LinkpointInlineStatusBanner].
 */
object LinkpointAsyncStateDefaults {
    val MIN_ACTION_TOUCH_TARGET: Dp = 48.dp
    val DEFAULT_LIVE_REGION: LiveRegionMode = LiveRegionMode.Polite

    fun resolveLoadingPlaceholder(
        layout: LinkpointLoadingLayout,
        placeholder: LinkpointLoadingPlaceholder? = null,
    ): LinkpointLoadingPlaceholder = placeholder ?: when (layout) {
        LinkpointLoadingLayout.Block -> LinkpointLoadingPlaceholder.CardList
        LinkpointLoadingLayout.Inline -> LinkpointLoadingPlaceholder.Spinner
    }

    fun resolveMessage(
        primary: String?,
        override: String?,
        fallback: String,
    ): String {
        val trimmedPrimary = primary?.trim().orEmpty()
        if (trimmedPrimary.isNotEmpty()) return trimmedPrimary
        val trimmedOverride = override?.trim().orEmpty()
        if (trimmedOverride.isNotEmpty()) return trimmedOverride
        return fallback
    }
}

/**
 * Resolves a WCAG-calibrated text color for [AsyncLoadState.Empty] against the effective host
 * backdrop color and [minContrastRatio] (`look.textFloor`).
 */
fun resolveAsyncEmptyTextColor(
    rawColor: Color,
    hostBackdropColor: Color?,
    fallbackSurface: Color,
    minContrastRatio: Double,
): Color {
    val effectiveBackdrop = resolveEffectiveHostBackdropColor(
        containerColor = null,
        parentBackdropColor = hostBackdropColor,
        fallbackSurface = fallbackSurface,
    )
    return ColorContrast.ensureMinContrast(
        fg = rawColor,
        bg = effectiveBackdrop,
        minRatio = minContrastRatio,
    )
}

/**
 * Reusable container for [AsyncLoadState] that defaults block loading states to structured
 * skeletons ([SkeletonCardList], [SkeletonDetail], [SkeletonTree]), retains [LinkpointLoadingState]
 * for inline layouts or explicit [LinkpointLoadingPlaceholder.Spinner], announces empty states
 * politely via [linkpointPoliteStatus] and failure/timeout states assertively via
 * [ThemedInlineStatusBanner], and enforces a 48.dp minimum touch target on recovery actions.
 */
@Composable
fun <T> LinkpointAsyncStateContainer(
    state: AsyncLoadState<T>,
    modifier: Modifier = Modifier,
    loadingLabel: String? = null,
    loadingLayout: LinkpointLoadingLayout = LinkpointLoadingLayout.Block,
    loadingPlaceholder: LinkpointLoadingPlaceholder? = null,
    loadingContent: (@Composable (String?) -> Unit)? = null,
    idleContent: (@Composable () -> Unit)? = null,
    emptyMessage: String? = null,
    emptyAction: (@Composable () -> Unit)? = null,
    timeoutMessage: String? = null,
    errorMessage: String? = null,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
    testTagPrefix: String? = null,
    content: @Composable (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val defaultEmpty = viewerStringResource("async_state_empty_default", "Nothing to display yet.")
    val defaultTimeout = viewerStringResource("async_state_timeout_default", "This request timed out. Please try again.")
    val defaultError = viewerStringResource("async_state_error_default", "Something went wrong. Please try again.")
    val resolvedRetryLabel = retryLabel ?: viewerStringResource("action_retry", "Retry")

    when (state) {
        is AsyncLoadState.Idle -> {
            idleContent?.invoke()
        }

        is AsyncLoadState.Loading -> {
            val resolvedLoadingLabel = state.label ?: loadingLabel
            val loadingModifier = modifier
                .fillMaxWidth()
                .then(
                    if (testTagPrefix != null) {
                        Modifier.testTag("${testTagPrefix}_loading")
                    } else {
                        Modifier
                    },
                )
            if (loadingContent != null) {
                Box(modifier = loadingModifier) {
                    loadingContent(resolvedLoadingLabel)
                }
            } else {
                when (LinkpointAsyncStateDefaults.resolveLoadingPlaceholder(loadingLayout, loadingPlaceholder)) {
                    LinkpointLoadingPlaceholder.CardList -> {
                        Box(modifier = loadingModifier) {
                            SkeletonCardList(
                                contentDescription = resolvedLoadingLabel,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    LinkpointLoadingPlaceholder.Detail -> {
                        Box(modifier = loadingModifier) {
                            SkeletonDetail(
                                contentDescription = resolvedLoadingLabel,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    LinkpointLoadingPlaceholder.Tree -> {
                        Box(modifier = loadingModifier) {
                            SkeletonTree(
                                contentDescription = resolvedLoadingLabel,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    LinkpointLoadingPlaceholder.Spinner -> {
                        LinkpointLoadingState(
                            modifier = loadingModifier,
                            layout = loadingLayout,
                            label = resolvedLoadingLabel,
                        )
                    }
                }
            }
        }

        is AsyncLoadState.Loaded -> {
            content(state.data)
        }

        is AsyncLoadState.Empty -> {
            val look = LocalLinkpointLook.current
            val resolvedMessage = LinkpointAsyncStateDefaults.resolveMessage(
                primary = state.message,
                override = emptyMessage,
                fallback = defaultEmpty,
            )
            val emptyTextColor = resolveAsyncEmptyTextColor(
                rawColor = cs.onSurfaceVariant,
                hostBackdropColor = LocalThemedSurfaceBackdropColor.current,
                fallbackSurface = cs.surface,
                minContrastRatio = look.textFloor,
            )
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .then(
                        if (testTagPrefix != null) {
                            Modifier.testTag("${testTagPrefix}_empty")
                        } else {
                            Modifier
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Text(
                    text = resolvedMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = emptyTextColor,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
                emptyAction?.invoke()
            }
        }

        is AsyncLoadState.TimedOut -> {
            val resolvedMessage = LinkpointAsyncStateDefaults.resolveMessage(
                primary = state.message,
                override = timeoutMessage,
                fallback = defaultTimeout,
            )
            AsyncFailureCard(
                message = resolvedMessage,
                isTimeout = true,
                retryLabel = resolvedRetryLabel,
                onRetry = onRetry,
                cardTag = testTagPrefix?.let { "${it}_timeout" },
                retryTag = testTagPrefix?.let { "${it}_retry" },
                modifier = modifier,
            )
        }

        is AsyncLoadState.Error -> {
            val resolvedMessage = LinkpointAsyncStateDefaults.resolveMessage(
                primary = state.message,
                override = errorMessage,
                fallback = defaultError,
            )
            AsyncFailureCard(
                message = resolvedMessage,
                isTimeout = false,
                retryLabel = resolvedRetryLabel,
                onRetry = onRetry,
                cardTag = testTagPrefix?.let { "${it}_error" },
                retryTag = testTagPrefix?.let { "${it}_retry" },
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun AsyncFailureCard(
    message: String,
    isTimeout: Boolean,
    retryLabel: String,
    onRetry: (() -> Unit)?,
    cardTag: String?,
    retryTag: String?,
    modifier: Modifier = Modifier,
) {
    ThemedInlineStatusBanner(
        message = message,
        tone = StatusBadgeTone.ERROR,
        icon = if (isTimeout) LinkpointIcons.Status.PresenceAway else LinkpointIcons.Status.ErrorOutline,
        liveRegionMode = null,
        messageModifier = Modifier.linkpointAssertiveAlert(),
        modifier = modifier.then(if (cardTag != null) Modifier.testTag(cardTag) else Modifier),
        adaptiveActions = onRetry?.let { retryAction ->
            {
                ThemedButton(
                    onClick = retryAction,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                        )
                        .then(if (retryTag != null) Modifier.testTag(retryTag) else Modifier),
                ) {
                    Text(retryLabel)
                }
            }
        },
    )
}

/**
 * Reusable inline status banner for [AsyncActionFeedback].
 *
 * Delegates rendering to [ThemedInlineStatusBanner] (or [ThemedAccordionBodyContainer] using the
 * same canonical banner resolvers when [embeddedInAccordion] is `true`), announces
 * [AsyncActionFeedback.Error] updates assertively and [AsyncActionFeedback.Success] updates
 * politely, and enforces 48.dp minimum touch targets on optional Retry and Dismiss actions.
 */
@Composable
fun LinkpointInlineStatusBanner(
    feedback: AsyncActionFeedback,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    retryLabel: String? = null,
    dismissLabel: String? = null,
    testTag: String? = null,
    embeddedInAccordion: Boolean = false,
) {
    when (feedback) {
        is AsyncActionFeedback.Idle -> Unit

        is AsyncActionFeedback.Running -> {
            LinkpointLoadingState(
                modifier = modifier
                    .fillMaxWidth()
                    .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
                layout = LinkpointLoadingLayout.Inline,
                label = feedback.label ?: viewerStringResource("loading_state_default", "Loading…"),
                boundedAnimation = true,
            )
        }

        is AsyncActionFeedback.Success,
        is AsyncActionFeedback.Error,
        -> {
            val isError = feedback is AsyncActionFeedback.Error
            val message = when (feedback) {
                is AsyncActionFeedback.Error -> feedback.message
                is AsyncActionFeedback.Success -> feedback.message
            }
            val tone = if (isError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY
            val icon = if (isError) LinkpointIcons.Status.ErrorOutline else LinkpointIcons.Status.CheckCircle
            val resolvedRetry = retryLabel ?: viewerStringResource("action_retry", "Retry")
            val resolvedDismiss = dismissLabel ?: viewerStringResource("social_info_dismiss", "Dismiss")
            val bannerModifier = modifier.then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            val hasActions = (isError && onRetry != null) || onDismiss != null
            val adaptiveActions: (@Composable FlowRowScope.() -> Unit)? = if (hasActions) {
                {
                    if (isError && onRetry != null) {
                        ThemedButton(
                            onClick = onRetry,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier.defaultMinSize(
                                minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                                minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            ),
                        ) {
                            Text(resolvedRetry)
                        }
                    }
                    if (onDismiss != null) {
                        ThemedButton(
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier.defaultMinSize(
                                minWidth = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                                minHeight = LinkpointAsyncStateDefaults.MIN_ACTION_TOUCH_TARGET,
                            ),
                        ) {
                            Text(resolvedDismiss)
                        }
                    }
                }
            } else {
                null
            }

            if (embeddedInAccordion) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val hostBackdropColor = LocalThemedSurfaceBackdropColor.current
                val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                    tone = tone,
                    look = look,
                    colorScheme = cs,
                    linkpointColors = lp,
                )
                val foreground = resolveThemedInlineStatusBannerForegroundColors(
                    tone = tone,
                    look = look,
                    colorScheme = cs,
                    linkpointColors = lp,
                    inFrostedHost = LocalFrostedBackdropHost.current,
                    containerColor = if (usesFlatThemedAccordionBody(look)) Color.Unspecified else surfaceStyle.containerColor,
                    hostBackdropColor = hostBackdropColor,
                    inAeroGlossHost = LocalAeroGlossHost.current,
                )
                ThemedAccordionBodyContainer(
                    containerColor = surfaceStyle.containerColor,
                    contentColor = foreground.contentColor,
                    borderColor = surfaceStyle.borderColor,
                    modifier = bannerModifier.fillMaxWidth(),
                ) { contentPadding ->
                    AdaptiveContentActionRow(
                        modifier = Modifier.fillMaxWidth().padding(contentPadding),
                        content = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = foreground.iconTint,
                                    modifier = Modifier.size(ThemedInlineStatusBannerDefaults.ICON_SIZE),
                                )
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = foreground.contentColor,
                                    modifier = Modifier.then(
                                        if (isError) {
                                            Modifier.linkpointAssertiveAlert()
                                        } else {
                                            Modifier.linkpointPoliteStatus()
                                        },
                                    ),
                                )
                            }
                        },
                        actions = {
                            adaptiveActions?.invoke(this)
                        },
                    )
                }
            } else {
                ThemedInlineStatusBanner(
                    message = message,
                    tone = tone,
                    icon = icon,
                    liveRegionMode = null,
                    messageModifier = if (isError) {
                        Modifier.linkpointAssertiveAlert()
                    } else {
                        Modifier.linkpointPoliteStatus()
                    },
                    modifier = bannerModifier,
                    adaptiveActions = adaptiveActions,
                )
            }
        }
    }
}
