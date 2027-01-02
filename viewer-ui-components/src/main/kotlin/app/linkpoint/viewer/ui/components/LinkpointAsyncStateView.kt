package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveFeedbackCardChrome
import app.linkpoint.viewer.theme.themedBorderTint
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
 * Reusable container for [AsyncLoadState] that defaults block loading states to structured
 * skeletons ([SkeletonCardList], [SkeletonDetail], [SkeletonTree]), retains [LinkpointLoadingState]
 * for inline layouts or explicit [LinkpointLoadingPlaceholder.Spinner], announces status updates
 * politely to TalkBack via [linkpointPoliteStatus], and enforces a 48.dp minimum touch target on
 * recovery actions.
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
            val resolvedMessage = LinkpointAsyncStateDefaults.resolveMessage(
                primary = state.message,
                override = emptyMessage,
                fallback = defaultEmpty,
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
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = resolvedMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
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
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val borderStroke = if (look.cardBorder != null) {
        LocalLinkpointLook.current.borderStroke(color = cs.error)
    } else {
        null
    }
    ThemedCard(
        containerColor = cs.errorContainer,
        contentColor = cs.onErrorContainer,
        border = borderStroke,
        useDefaultBorder = look.look.card == CardStyle.RULE || look.look.card == CardStyle.QUIET,
        accentBarColor = cs.error,
        modifier = modifier
            .fillMaxWidth()
            .then(if (cardTag != null) Modifier.testTag(cardTag) else Modifier),
    ) {
        val resolvedContentColor = LocalContentColor.current
        val stackRetryBelow = onRetry != null && currentEffectiveFontScale() >= 1.5f
        val retryButton: @Composable () -> Unit = {
            if (onRetry != null) {
                ThemedButton(
                    onClick = onRetry,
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
        }
        if (stackRetryBelow) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = if (isTimeout) LinkpointIcons.Status.PresenceAway else LinkpointIcons.Status.ErrorOutline,
                        contentDescription = null,
                        tint = resolvedContentColor,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = resolvedContentColor,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointPoliteStatus(),
                    )
                }
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    retryButton()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = if (isTimeout) LinkpointIcons.Status.PresenceAway else LinkpointIcons.Status.ErrorOutline,
                    contentDescription = null,
                    tint = resolvedContentColor,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = resolvedContentColor,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointPoliteStatus(),
                )
                retryButton()
            }
        }
    }
}

/**
 * Reusable inline status banner for [AsyncActionFeedback].
 *
 * Announces [AsyncActionFeedback.Error] updates assertively to TalkBack via
 * [linkpointAssertiveAlert] and [AsyncActionFeedback.Success] updates politely via
 * [linkpointPoliteStatus], and enforces 48.dp minimum touch targets on optional Retry and
 * Dismiss actions.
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
    val cs = MaterialTheme.colorScheme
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
            val look = LocalLinkpointLook.current
            val containerColor = if (isError) cs.errorContainer else cs.primaryContainer
            val contentColor = if (isError) cs.onErrorContainer else cs.onPrimaryContainer
            val accentColor = if (isError) cs.error else cs.primary
            val feedbackChrome = resolveFeedbackCardChrome(
                look = look,
                colorScheme = cs,
                accentColor = accentColor,
                isActive = true,
                containerColor = containerColor,
                nonBrutalistBorderColor = accentColor.copy(alpha = 0.45f),
            )
            val borderStroke = feedbackChrome.border
            val resolvedRetry = retryLabel ?: viewerStringResource("action_retry", "Retry")
            val resolvedDismiss = dismissLabel ?: viewerStringResource("social_info_dismiss", "Dismiss")

            val bannerModifier = modifier
                .fillMaxWidth()
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            val bannerRow: @Composable (PaddingValues, androidx.compose.ui.graphics.Color) -> Unit = { contentPadding, resolvedContentColor ->
                AdaptiveContentActionRow(
                    modifier = Modifier.fillMaxWidth().padding(contentPadding),
                    content = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = if (isError) LinkpointIcons.Status.ErrorOutline else LinkpointIcons.Status.CheckCircle,
                                contentDescription = null,
                                tint = resolvedContentColor,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = resolvedContentColor,
                                modifier = Modifier
                                    .then(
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
                    },
                )
            }
            if (embeddedInAccordion) {
                val effectiveContentColor = if (usesFlatThemedAccordionBody(look)) {
                    if (isError) cs.error else cs.primary
                } else {
                    contentColor
                }
                ThemedAccordionBodyContainer(
                    containerColor = containerColor,
                    borderColor = cs.themedBorderTint(accentColor, alpha = 0.45f),
                    modifier = bannerModifier,
                ) { contentPadding ->
                    bannerRow(contentPadding, effectiveContentColor)
                }
            } else {
                ThemedCard(
                    containerColor = containerColor,
                    contentColor = contentColor,
                    border = borderStroke,
                    useDefaultBorder = look.look.card == CardStyle.RULE || look.look.card == CardStyle.QUIET,
                    accentBarColor = accentColor,
                    modifier = bannerModifier,
                ) {
                    bannerRow(PaddingValues(0.dp), LocalContentColor.current)
                }
            }
        }
    }
}
