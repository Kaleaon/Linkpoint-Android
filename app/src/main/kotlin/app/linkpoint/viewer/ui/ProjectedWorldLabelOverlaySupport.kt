package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.NameplateAccentKind
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.avatarGroupTitleMode
import app.linkpoint.viewer.avatarNameplateBriefSeconds
import app.linkpoint.viewer.avatarNameplateMode
import app.linkpoint.viewer.colorizeContactSetNameplates
import app.linkpoint.viewer.highlightFriendsNameplates
import app.linkpoint.viewer.showOwnNameplate
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import kotlin.math.roundToInt

/** Measured text layouts and total content dimensions for a single projected avatar nameplate. */
internal data class MeasuredAvatarNameplateLayout(
    val groupTitleLayout: TextLayoutResult?,
    val titleLayout: TextLayoutResult?,
    val subLayout: TextLayoutResult?,
    val arcLayout: TextLayoutResult?,
    val arcBadgeW: Float,
    val arcBadgeH: Float,
    val contentW: Float,
    val contentH: Float,
)

/** Resolved contrast-checked name text and border colors for an avatar nameplate. */
internal data class ResolvedAvatarNameplateAccent(
    val nameTextColor: Color,
    val borderColor: Color,
)

/**
 * Shared measurement pass used by both the `nameplateTopByLocalId` bubble-clearance calculation
 * and the `AVATAR_NAMEPLATE` canvas draw pass so overhead chat bubbles and voice captions always
 * clear multi-line nameplates (with group titles and/or X-Ray ARC badges) cleanly.
 */
internal fun measureAvatarNameplateLayout(
    label: ProjectedWorldLabel,
    allowAvatarNames: Boolean,
    complexityXRayEnabled: Boolean,
    hasArcColors: Boolean,
    textMeasurer: TextMeasurer,
    groupTitleStyle: TextStyle,
    nameplateTitleStyle: TextStyle,
    nameplateSubStyle: TextStyle,
    arcBadgeTextStyle: TextStyle,
    nameplateDistanceTypingFormat: String,
    arcPillFormat: String,
    arcPillJellyDollFormat: String,
    maxTextWidthPx: Int,
    lineGap: Float,
    arcGap: Float,
    arcPadH: Float,
    arcPadV: Float,
): MeasuredAvatarNameplateLayout {
    val showName = allowAvatarNames && label.text.isNotEmpty()
    val groupTitleText = if (allowAvatarNames) {
        label.groupTitle?.trim()?.takeIf { it.isNotEmpty() }
    } else {
        null
    }
    val groupTitleLayout = if (groupTitleText != null) {
        textMeasurer.measure(
            text = AnnotatedString(groupTitleText),
            style = groupTitleStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxTextWidthPx),
        )
    } else {
        null
    }
    val titleLayout = if (showName) {
        textMeasurer.measure(
            text = AnnotatedString(label.text),
            style = nameplateTitleStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxTextWidthPx),
        )
    } else {
        null
    }
    val distText = formatAvatarNameplateSubtitle(
        secondaryText = label.secondaryText,
        isTyping = allowAvatarNames && label.isTyping,
        distanceTypingFormat = nameplateDistanceTypingFormat,
    )
    val subLayout = if (!distText.isNullOrEmpty()) {
        textMeasurer.measure(
            text = AnnotatedString(distText),
            style = nameplateSubStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxTextWidthPx),
        )
    } else {
        null
    }
    val labelArcScore = label.arcScore
    val arcLayout = if (complexityXRayEnabled && labelArcScore != null && hasArcColors) {
        val compact = formatCompactArcScore(labelArcScore)
        val arcText = if (label.isJellyDoll) {
            arcPillJellyDollFormat.format(compact)
        } else {
            arcPillFormat.format(compact)
        }
        textMeasurer.measure(
            text = AnnotatedString(arcText),
            style = arcBadgeTextStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = (maxTextWidthPx - arcPadH * 2f).roundToInt().coerceAtLeast(16)),
        )
    } else {
        null
    }
    val arcBadgeW = arcLayout?.let { it.size.width.toFloat() + arcPadH * 2f } ?: 0f
    val arcBadgeH = arcLayout?.let { it.size.height.toFloat() + arcPadV * 2f } ?: 0f

    val contentW = maxOf(
        groupTitleLayout?.size?.width?.toFloat() ?: 0f,
        titleLayout?.size?.width?.toFloat() ?: 0f,
        subLayout?.size?.width?.toFloat() ?: 0f,
        arcBadgeW,
    )
    var contentH = 0f
    if (groupTitleLayout != null) {
        contentH += groupTitleLayout.size.height.toFloat()
    }
    if (titleLayout != null) {
        if (contentH > 0f) contentH += lineGap
        contentH += titleLayout.size.height.toFloat()
    }
    if (subLayout != null) {
        if (contentH > 0f) contentH += lineGap
        contentH += subLayout.size.height.toFloat()
    }
    if (arcLayout != null) {
        if (contentH > 0f) contentH += arcGap
        contentH += arcBadgeH
    }
    return MeasuredAvatarNameplateLayout(
        groupTitleLayout = groupTitleLayout,
        titleLayout = titleLayout,
        subLayout = subLayout,
        arcLayout = arcLayout,
        arcBadgeW = arcBadgeW,
        arcBadgeH = arcBadgeH,
        contentW = contentW,
        contentH = contentH,
    )
}

/**
 * Resolves contrast-checked name text and pill border colors for an avatar nameplate based on its
 * [NameplateAccentKind] and optional Contact Set ARGB color. Complexity X-Ray ARC severity border
 * colors are applied by the caller at higher priority.
 */
internal fun resolveAvatarNameplateAccentColors(
    accentKind: NameplateAccentKind,
    accentColorArgb: Int?,
    defaultTextColor: Color,
    defaultBorderColor: Color,
    colorScheme: ColorScheme,
    pillFill: Color,
    aeroHighlight: Color?,
    frostedEnvelope: List<Color>,
): ResolvedAvatarNameplateAccent = when (accentKind) {
    NameplateAccentKind.CONTACT_SET -> {
        val raw = accentColorArgb?.let { Color(it).copy(alpha = 1f) } ?: colorScheme.secondary
        val contrastText = resolveNameplateTextColor(
            rawColor = raw,
            pillFill = pillFill,
            aeroHighlight = aeroHighlight,
            frostedEnvelope = frostedEnvelope,
        )
        ResolvedAvatarNameplateAccent(
            nameTextColor = contrastText,
            borderColor = raw.copy(alpha = 0.65f),
        )
    }

    NameplateAccentKind.FRIEND -> {
        val raw = colorScheme.tertiary
        val contrastText = resolveNameplateTextColor(
            rawColor = raw,
            pillFill = pillFill,
            aeroHighlight = aeroHighlight,
            frostedEnvelope = frostedEnvelope,
        )
        ResolvedAvatarNameplateAccent(
            nameTextColor = contrastText,
            borderColor = raw.copy(alpha = 0.65f),
        )
    }

    NameplateAccentKind.SELF -> {
        val raw = colorScheme.primary
        val contrastText = resolveNameplateTextColor(
            rawColor = raw,
            pillFill = pillFill,
            aeroHighlight = aeroHighlight,
            frostedEnvelope = frostedEnvelope,
        )
        ResolvedAvatarNameplateAccent(
            nameTextColor = contrastText,
            borderColor = raw.copy(alpha = 0.50f),
        )
    }

    NameplateAccentKind.NONE -> ResolvedAvatarNameplateAccent(
        nameTextColor = defaultTextColor,
        borderColor = defaultBorderColor,
    )
}

@Composable
internal fun SyncAvatarNameplateRenderConfig(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    privacyShield: PrivacyShieldState,
    allowAvatarNames: Boolean,
) {
    val avatarNameplateMode by host.avatarNameplateMode.collectAsStateWithLifecycle()
    val avatarNameplateBriefSeconds by host.avatarNameplateBriefSeconds.collectAsStateWithLifecycle()
    val avatarGroupTitleMode by host.avatarGroupTitleMode.collectAsStateWithLifecycle()
    val showOwnNameplate by host.showOwnNameplate.collectAsStateWithLifecycle()
    val highlightFriends by host.highlightFriendsNameplates.collectAsStateWithLifecycle()
    val colorizeContactSets by host.colorizeContactSetNameplates.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val effectiveMode = privacyShield.effectiveAvatarNameplateMode(
        savedMode = avatarNameplateMode,
        rlvaAllowsNames = allowAvatarNames,
    )
    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    val config = remember(
        effectiveMode,
        avatarNameplateBriefSeconds,
        avatarGroupTitleMode,
        showOwnNameplate,
        highlightFriends,
        colorizeContactSets,
        contactSetState,
        friendIds,
        mutedIds,
    ) {
        AvatarNameplateRenderConfig(
            mode = effectiveMode,
            briefDurationMs = avatarNameplateBriefSeconds * 1_000L,
            groupTitleMode = avatarGroupTitleMode,
            showOwnNameplate = showOwnNameplate,
            highlightFriends = highlightFriends,
            colorizeContactSets = colorizeContactSets,
            accentResolver = { avatarId, isSelf ->
                AvatarNameplateRenderConfig.resolveResidentAccent(
                    avatarId = avatarId,
                    isSelf = isSelf,
                    contactSetState = contactSetState,
                    friendIds = friendIds,
                    blockedIds = mutedIds,
                    highlightFriends = highlightFriends,
                    colorizeContactSets = colorizeContactSets,
                )
            },
        )
    }
    LaunchedEffect(renderer, config) {
        renderer.avatarNameplateConfig = config
    }
}
