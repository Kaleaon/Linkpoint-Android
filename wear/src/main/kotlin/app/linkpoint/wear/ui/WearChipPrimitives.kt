package app.linkpoint.wear.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.SurfaceTransformation

internal val WearLeadingIconDrawableResKey = SemanticsPropertyKey<Int>("WearLeadingIconDrawableRes")
internal var SemanticsPropertyReceiver.wearLeadingIconDrawableRes by WearLeadingIconDrawableResKey

/**
 * Monochrome 18dp leading icon for Wear OS primary chips and binary action buttons.
 *
 * Inherits [androidx.wear.compose.material3.LocalContentColor] from its parent button to preserve
 * OLED-safe contrast across all canonical palettes while keeping `contentDescription = null` so
 * TalkBack reads the button's label cleanly.
 */
@Composable
internal fun WearChipLeadingIcon(
    @DrawableRes drawableRes: Int,
    tagKey: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.padding(end = WearSpacingTokens.LeadingIconEndPadding)) {
        Icon(
            painter = painterResource(drawableRes),
            contentDescription = null,
            modifier = Modifier
                .size(WearSpacingTokens.LeadingIconSize)
                .semantics { wearLeadingIconDrawableRes = drawableRes }
                .testTag("${WearCompanionTestTags.CHIP_ICON_PREFIX}$tagKey"),
        )
    }
}

/**
 * Shared primary interactive chip for Wear OS companion screens that enforces a non-null 18dp
 * monochrome leading icon ([WearChipLeadingIcon]) while preserving [WearAudioButton] click audio
 * cues, `LocalContentColor` tint inheritance, 48dp+ touch targets, and `TransformingLazyColumn`
 * [SurfaceTransformation] scaling.
 */
@Composable
internal fun WearPrimaryActionChip(
    onClick: () -> Unit,
    @DrawableRes iconRes: Int,
    iconTagKey: String,
    label: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    secondaryLabel: (@Composable RowScope.() -> Unit)? = null,
    transformation: SurfaceTransformation? = null,
    audioCue: WearUiAudioCue? = WearUiAudioCue.CLICK,
) {
    WearAudioButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        contentPadding = contentPadding,
        icon = {
            WearChipLeadingIcon(
                drawableRes = iconRes,
                tagKey = iconTagKey,
            )
        },
        secondaryLabel = secondaryLabel,
        transformation = transformation,
        audioCue = audioCue,
        label = label,
    )
}

/**
 * Shared compact primary interactive chip for Wear OS companion screens that enforces a non-null
 * 18dp monochrome leading icon ([WearChipLeadingIcon]) while preserving [WearAudioCompactButton]
 * click audio cues, `LocalContentColor` tint inheritance, 48dp+ touch targets, and
 * `TransformingLazyColumn` [SurfaceTransformation] scaling.
 */
@Composable
internal fun WearPrimaryCompactChip(
    onClick: () -> Unit,
    @DrawableRes iconRes: Int,
    iconTagKey: String,
    label: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    transformation: SurfaceTransformation? = null,
    audioCue: WearUiAudioCue? = WearUiAudioCue.CLICK,
) {
    WearAudioCompactButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        icon = {
            WearChipLeadingIcon(
                drawableRes = iconRes,
                tagKey = iconTagKey,
            )
        },
        transformation = transformation,
        audioCue = audioCue,
        label = label,
    )
}
