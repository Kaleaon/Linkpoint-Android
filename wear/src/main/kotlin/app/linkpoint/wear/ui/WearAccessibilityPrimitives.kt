package app.linkpoint.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.LocalTextStyle
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import app.linkpoint.wear.R
import kotlinx.coroutines.delay

/**
 * Returns the active Wear font scale from [LocalDensity] so Wear screens can reflow compact
 * horizontal action rows into stacked columns at large accessibility font scales.
 */
@Composable
internal fun currentWearEffectiveFontScale(): Float = LocalDensity.current.fontScale

/**
 * Computes an accessible auto-dismiss timeout honoring Android's accessibility timeout preferences
 * (WCAG 2.2 SC 2.2.1, Techniques G180 & G198) by querying Compose
 * [AccessibilityManager.calculateRecommendedTimeoutMillis].
 *
 * Clamps the returned duration to at least `baseTimeoutMs.coerceAtLeast(0L)` and preserves
 * [Long.MAX_VALUE] when the OS indicates that transient UI should not auto-dismiss.
 */
fun resolveWearAccessibleTimeoutMs(
    baseTimeoutMs: Long,
    accessibilityManager: AccessibilityManager? = null,
    containsIcons: Boolean = false,
    containsText: Boolean = true,
    containsControls: Boolean = false,
): Long {
    val safeBase = baseTimeoutMs.coerceAtLeast(0L)
    val recommended =
        accessibilityManager?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = safeBase,
            containsIcons = containsIcons,
            containsText = containsText,
            containsControls = containsControls,
        ) ?: safeBase
    return recommended.coerceAtLeast(safeBase)
}

/**
 * Runs an OS-accessibility-aware auto-dismiss timer while [active] is `true` for the given [key].
 *
 * Queries [LocalAccessibilityManager.current] via [resolveWearAccessibleTimeoutMs]:
 * - Preserves [baseTimeoutMs] when no accessibility timeout extension is active.
 * - Scales the duration when the user configures an Android accessibility timeout extension.
 * - Skips auto-dismiss when the OS returns [Long.MAX_VALUE] (WCAG 2.2 Technique G198) so transient
 *   notices remain visible until the next user action or screen exit.
 */
@Composable
fun WearAccessibleAutoDismissEffect(
    key: Any?,
    active: Boolean = key != null,
    baseTimeoutMs: Long,
    containsIcons: Boolean = false,
    containsText: Boolean = true,
    containsControls: Boolean = false,
    onDismiss: () -> Unit,
) {
    val accessibilityManager = LocalAccessibilityManager.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val effectiveTimeoutMs =
        resolveWearAccessibleTimeoutMs(
            baseTimeoutMs = baseTimeoutMs,
            accessibilityManager = accessibilityManager,
            containsIcons = containsIcons,
            containsText = containsText,
            containsControls = containsControls,
        )
    LaunchedEffect(key, active, effectiveTimeoutMs) {
        if (!active) return@LaunchedEffect
        if (effectiveTimeoutMs == Long.MAX_VALUE) return@LaunchedEffect
        delay(effectiveTimeoutMs)
        currentOnDismiss()
    }
}

/**
 * Shared non-interactive informational card for Wear OS companion screens.
 *
 * Replaces disabled `TitleCard(onClick = {}, enabled = false)` containers so TalkBack announces
 * grouped informational text (`mergeDescendants = true`) without a disabled button role, while
 * preserving `TransformingLazyColumn` [SurfaceTransformation] scaling and OLED contrast tokens.
 */
@Composable
fun WearInfoCard(
    title: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    time: (@Composable () -> Unit)? = null,
    containerColor: Color = LocalWearStatusColors.current.cardSurface,
    titleColor: Color = LocalWearStatusColors.current.textPrimary,
    contentColor: Color = LocalWearStatusColors.current.textSecondary,
    timeColor: Color = LocalWearStatusColors.current.textSecondary,
    transformation: SurfaceTransformation? = null,
    liveRegionMode: LiveRegionMode? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val shape = CardDefaults.shape

    val containerModifier = modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {
            if (liveRegionMode != null) {
                liveRegion = liveRegionMode
            }
        }
        .let { base ->
            if (transformation != null) {
                base.graphicsLayer { with(transformation) { applyContainerTransformation() } }
            } else {
                base
            }
        }
        .clip(shape)
        .background(containerColor, shape)
        .padding(CardDefaults.ContentPadding)

    Column(
        modifier = containerModifier,
        verticalArrangement = Arrangement.Top,
    ) {
        if (time != null) {
            CompositionLocalProvider(
                LocalContentColor provides timeColor,
                LocalTextStyle provides MaterialTheme.typography.labelSmall,
            ) {
                time()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(
                LocalContentColor provides titleColor,
                LocalTextStyle provides MaterialTheme.typography.titleMedium,
            ) {
                title()
            }
        }
        if (content != null) {
            CompositionLocalProvider(
                LocalContentColor provides contentColor,
                LocalTextStyle provides MaterialTheme.typography.bodyMedium,
            ) {
                content()
            }
        }
    }
}

/**
 * Shared non-interactive list row for Wear OS companion screens (such as nearby radar entries).
 *
 * Replaces disabled `WearAudioButton(onClick = {}, enabled = false)` rows so TalkBack announces
 * grouped informational text (`mergeDescendants = true`) without a disabled button role, while
 * preserving `TransformingLazyColumn` [SurfaceTransformation] scaling and OLED contrast tokens.
 */
@Composable
fun WearReadOnlyRow(
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    secondaryLabel: (@Composable () -> Unit)? = null,
    containerColor: Color = LocalWearStatusColors.current.chipSurface,
    contentColor: Color = LocalWearStatusColors.current.textPrimary,
    secondaryContentColor: Color = LocalWearStatusColors.current.textSecondary,
    transformation: SurfaceTransformation? = null,
    liveRegionMode: LiveRegionMode? = null,
) {
    val shape = ButtonDefaults.shape

    val containerModifier = modifier
        .fillMaxWidth()
        .semantics(mergeDescendants = true) {
            if (liveRegionMode != null) {
                liveRegion = liveRegionMode
            }
        }
        .let { base ->
            if (transformation != null) {
                base.graphicsLayer { with(transformation) { applyContainerTransformation() } }
            } else {
                base
            }
        }
        .clip(shape)
        .background(containerColor, shape)
        .padding(ButtonDefaults.ContentPadding)

    Column(
        modifier = containerModifier,
        verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.ActionRowSpacing),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides MaterialTheme.typography.labelMedium,
        ) {
            label()
        }
        if (secondaryLabel != null) {
            CompositionLocalProvider(
                LocalContentColor provides secondaryContentColor,
                LocalTextStyle provides MaterialTheme.typography.labelSmall,
            ) {
                secondaryLabel()
            }
        }
    }
}

/**
 * Shared high-contrast offline warning banner rendered on companion screens when disconnected.
 *
 * Uses canonical `warn` ([WearResolvedPalette.away]) / `onwarn` ([WearResolvedPalette.onAway])
 * tokens with `LiveRegionMode.Polite` so TalkBack announces disconnection without exposing a
 * disabled button role.
 */
@Composable
internal fun WearOfflineBanner(
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val palette = LocalWearStatusColors.current
    WearReadOnlyRow(
        containerColor = palette.away,
        contentColor = palette.onAway,
        secondaryContentColor = palette.onAway,
        transformation = transformation,
        liveRegionMode = LiveRegionMode.Polite,
        label = {
            Text(
                text = stringResource(R.string.wear_status_disconnected_hint),
                color = palette.onAway,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        modifier = modifier,
    )
}

/**
 * Shared snapshot freshness cue rendered on Overview for `FRESH`, `AGING`, and `STALE` snapshots.
 *
 * Stale snapshots render as a high-contrast `err`/`onerr` (`danger`/`onDanger`) pill; fresh and
 * aging snapshots render concise status text in `ok` (`positive`) and `warn` (`away`) hues.
 */
@Composable
internal fun WearSnapshotFreshnessBadge(
    freshness: WearSnapshotFreshness,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val cueLabel = formatWearSnapshotFreshnessCue(freshness) ?: return
    val palette = LocalWearStatusColors.current
    if (freshness.showStaleBadge) {
        WearReadOnlyRow(
            containerColor = palette.danger,
            contentColor = palette.onDanger,
            secondaryContentColor = palette.onDanger,
            transformation = transformation,
            liveRegionMode = LiveRegionMode.Polite,
            label = {
                Text(
                    text = cueLabel,
                    color = palette.onDanger,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            modifier = modifier,
        )
    } else {
        val textColor = when (freshness.tier) {
            WearSnapshotFreshnessTier.FRESH -> palette.positive
            WearSnapshotFreshnessTier.AGING -> palette.away
            WearSnapshotFreshnessTier.STALE -> palette.error
            WearSnapshotFreshnessTier.EMPTY -> palette.textSecondary
        }
        Text(
            text = cueLabel,
            color = textColor,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.fillMaxWidth(),
        )
    }
}
