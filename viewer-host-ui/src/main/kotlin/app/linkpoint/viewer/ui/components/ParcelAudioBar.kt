package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.media.ParcelVideoPlaybackState
import app.linkpoint.viewer.media.ParcelVideoPolicy
import app.linkpoint.viewer.media.ParcelVideoStatus
import app.linkpoint.viewer.theme.CYBERPUNK_CHAMFER_CUT_SIZE
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.SHELL_LARGE_FONT_SCALE_THRESHOLD
import app.linkpoint.viewer.ui.rememberCompactNavBarAvailableWidthDp
import app.linkpoint.viewer.ui.resolveHighContrastShellRuleWidth
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import java.net.URI
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val PARCEL_AUDIO_BAR_FROSTED_ALPHA = 0.86f
private const val PARCEL_AUDIO_BAR_FROSTED_REFRACTION = 0.65f

data class ParcelAudioBarFrostedSurfaceSpec(
    val surface: FrostedControlSurfaceSpec,
    val titleColor: Color,
    val secondaryIconColor: Color,
    val liveIconColor: Color,
)

/**
 * Pure, JVM-testable frosted surface and foreground resolver for [ParcelAudioBar].
 * Routes `surfaceContainerLow` and `outlineVariant` through [resolveFrostedControlSurface] and
 * calibrates title and icon foregrounds against the resulting composite envelope at WCAG AA.
 */
fun resolveParcelAudioBarFrostedSurface(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    highlight: Color,
    isLight: Boolean,
): ParcelAudioBarFrostedSurfaceSpec {
    val surface = resolveFrostedControlSurface(
        baseContainer = colorScheme.surfaceContainerLow,
        alpha = PARCEL_AUDIO_BAR_FROSTED_ALPHA,
        refractionStrength = PARCEL_AUDIO_BAR_FROSTED_REFRACTION,
        rawBorderColor = colorScheme.outlineVariant,
        look = look,
        highlight = highlight,
        isLight = isLight,
    )
    return ParcelAudioBarFrostedSurfaceSpec(
        surface = surface,
        titleColor = surface.calibrateForeground(colorScheme.onSurface),
        secondaryIconColor = surface.calibrateForeground(colorScheme.onSurfaceVariant),
        liveIconColor = surface.calibrateForeground(colorScheme.primary),
    )
}

/** Contrast-calibrated foreground colors for [ParcelAudioBar] on [SurfaceTreatment.AQUA_PORCELAIN]. */
data class ParcelAudioBarPorcelainColors(
    val titleColor: Color,
    val secondaryIconColor: Color,
    val liveIconColor: Color,
)

/**
 * Calibrates [ParcelAudioBar] title, volume, and stream icon foregrounds against
 * [ColorContrast.aquaPorcelainCompositeEnvelope] for [SurfaceTreatment.AQUA_PORCELAIN].
 */
fun resolveParcelAudioBarPorcelainColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    baseContainerColor: Color = colorScheme.surfaceContainerLow,
): ParcelAudioBarPorcelainColors {
    val isLightBackdrop = ColorContrast.isLightSurface(baseContainerColor)
    val highlight = ColorContrast.aquaPorcelainHighlightFor(
        colorScheme = colorScheme,
        isLightBackdrop = isLightBackdrop,
        specularHighlight = look.specularHighlight,
    )
    val shadow = colorScheme.scrim
    return ParcelAudioBarPorcelainColors(
        titleColor = ColorContrast.bestOnAquaPorcelainColor(
            base = baseContainerColor,
            highlight = highlight,
            shadow = shadow,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onSurfaceVariant,
            isLightBackdrop = isLightBackdrop,
            minRatio = look.textFloor,
        ),
        secondaryIconColor = ColorContrast.bestOnAquaPorcelainColor(
            base = baseContainerColor,
            highlight = highlight,
            shadow = shadow,
            preferred = colorScheme.onSurfaceVariant,
            alternate = colorScheme.onSurface,
            isLightBackdrop = isLightBackdrop,
            minRatio = look.textFloor,
        ),
        liveIconColor = ColorContrast.bestOnAquaPorcelainColor(
            base = baseContainerColor,
            highlight = highlight,
            shadow = shadow,
            preferred = colorScheme.primary,
            alternate = colorScheme.onSurface,
            isLightBackdrop = isLightBackdrop,
            minRatio = look.textFloor,
        ),
    )
}

/** Status pill state shown in [ParcelAudioBar]. */
enum class ParcelAudioBadge {
    LIVE,
    BUFFERING,
    PAUSED,
    STOPPED,
    ERROR,
}

/** Primary transport action for [ParcelAudioBar]. */
enum class ParcelAudioPrimaryAction {
    PLAY,
    PAUSE,
    RETRY,
    ALLOW_METERED,
}

/**
 * Responsive layout policy for [ParcelAudioBar] derived from actual container width rather than
 * full window width.
 */
data class ParcelAudioBarLayoutPolicy(
    val compact: Boolean,
    val showInlineBadge: Boolean,
)

private data class ParcelAudioBarRowMetrics(
    val barCornerRadius: Dp,
    val minTouchTarget: Dp,
    val minRowHeight: Dp,
    val verticalPadding: Dp,
    val horizontalPadding: Dp,
    val itemSpacing: Dp,
)

private fun resolveParcelAudioBarRowMetrics(
    look: ResolvedLook,
    layout: LayoutPack,
    packGeometry: LpPackGeometry,
    floatingOverlay: Boolean,
): ParcelAudioBarRowMetrics {
    val densityTokens = look.densityTokens
    val barCornerRadius = resolveParcelAudioBarCornerRadius(
        floatingOverlay = floatingOverlay,
        layout = layout,
    )
    val minTouchTarget = densityTokens.minTouchTarget
    val minRowHeight = packGeometry.toolbarHeightDp.dp.coerceAtLeast(minTouchTarget)
    val verticalPadding = (densityTokens.rowVerticalPadding * 0.5f).coerceIn(3.dp, 8.dp)
    val horizontalPadding = resolveParcelAudioBarHorizontalPadding(
        baseHorizontalPadding = (densityTokens.controlHorizontalPadding * 0.5f).coerceIn(6.dp, 12.dp),
        floatingOverlay = floatingOverlay,
        barCornerRadius = barCornerRadius,
        minRowHeight = minRowHeight,
        verticalPadding = verticalPadding,
    )
    val itemSpacing = (densityTokens.listSpacing * 0.75f).coerceIn(4.dp, 10.dp)
    return ParcelAudioBarRowMetrics(
        barCornerRadius = barCornerRadius,
        minTouchTarget = minTouchTarget,
        minRowHeight = minRowHeight,
        verticalPadding = verticalPadding,
        horizontalPadding = horizontalPadding,
        itemSpacing = itemSpacing,
    )
}

@Composable
private fun resolveParcelAudioBadgeLabel(badge: ParcelAudioBadge): String = stringResource(
    when (badge) {
        ParcelAudioBadge.LIVE -> ViewerResourceBridge.stringResByName("parcel_audio_bar_badge_live", "LIVE")
        ParcelAudioBadge.BUFFERING -> ViewerResourceBridge.stringResByName("parcel_audio_bar_badge_buffering", "BUFFERING")
        ParcelAudioBadge.PAUSED -> UiComponentsR.string.parcel_audio_bar_badge_paused
        ParcelAudioBadge.STOPPED -> UiComponentsR.string.parcel_audio_bar_badge_stopped
        ParcelAudioBadge.ERROR -> ViewerResourceBridge.stringResByName("parcel_audio_bar_badge_error", "ERROR")
    },
)

/**
 * Pure, JVM-testable state-derivation helpers for [ParcelAudioBar].
 */
object ParcelAudioBarLogic {
    /** Minimum viewport height at which the persistent bar stays visible while the soft keyboard is open. */
    val IME_VISIBLE_MIN_HEIGHT: Dp = 720.dp

    /** Minimum remaining stream title width required to keep all non-compact controls in the collapsed row. */
    val NON_COMPACT_MIN_TITLE_WIDTH: Dp = 96.dp

    /** Minimum remaining stream title width required to keep [ThemedStatusBadge] inline in compact mode. */
    val COMPACT_INLINE_BADGE_MIN_TITLE_WIDTH: Dp = 72.dp

    private val LEADING_ICON_WIDTH: Dp = 18.dp
    private val SLEEP_TIMER_ACTIVE_ICON_WIDTH: Dp = 15.dp
    private val CONTROL_BORDER_ALLOWANCE: Dp = 2.dp
    private const val BADGE_CHAR_WIDTH_DP = 7.2f
    private const val SLEEP_TIMER_CHAR_WIDTH_DP = 6.8f

    /**
     * Resolves compact mode and inline status badge visibility from the measured bar container
     * width, effective font scale, row padding/spacing, touch target size, badge label, and sleep
     * timer state.
     *
     * - Enables compact mode when [effectiveFontScale] exceeds [SHELL_LARGE_FONT_SCALE_THRESHOLD]
     *   (`1.3f`) or when non-compact siblings leave less than [NON_COMPACT_MIN_TITLE_WIDTH]
     *   (`96.dp`) for the stream title.
     * - Defers the inline [ThemedStatusBadge] to the expanded control row when compact mode leaves
     *   less than [COMPACT_INLINE_BADGE_MIN_TITLE_WIDTH] (`72.dp`) for the stream title.
     * - Honors [compactOverride] when callers supply a non-null value.
     */
    fun resolveLayoutPolicy(
        containerWidthDp: Dp,
        effectiveFontScale: Float,
        horizontalPadding: Dp,
        itemSpacing: Dp,
        minTouchTarget: Dp,
        badgeLabel: String,
        sleepTimerState: SleepTimerState,
        hasBeatHaptics: Boolean = true,
        hasSleepTimer: Boolean = true,
        badgeHorizontalPadding: Dp = 8.dp,
        sleepTimerHorizontalPadding: Dp = 10.dp,
        sleepTimerIconGap: Dp = 4.dp,
        compactOverride: Boolean? = null,
    ): ParcelAudioBarLayoutPolicy {
        val scale = effectiveFontScale.coerceAtLeast(1f)
        val badgeWidth = badgeHorizontalPadding * 2 +
            CONTROL_BORDER_ALLOWANCE +
            (BADGE_CHAR_WIDTH_DP * badgeLabel.length * scale).dp
        val sleepTimerWidth = when {
            !hasSleepTimer -> 0.dp

            !sleepTimerState.isActive -> minTouchTarget

            else -> maxOf(
                minTouchTarget,
                sleepTimerHorizontalPadding * 2 +
                    CONTROL_BORDER_ALLOWANCE +
                    SLEEP_TIMER_ACTIVE_ICON_WIDTH +
                    sleepTimerIconGap +
                    (SLEEP_TIMER_CHAR_WIDTH_DP * sleepTimerState.formattedRemaining.length * scale).dp,
            )
        }
        val finiteWidth = containerWidthDp.isFinite
        val nonCompactButtonCount = 3 + if (hasBeatHaptics) 1 else 0
        val nonCompactItemCount = 3 + nonCompactButtonCount + if (hasSleepTimer) 1 else 0
        val nonCompactNonTitleWidth = horizontalPadding * 2 +
            LEADING_ICON_WIDTH +
            badgeWidth +
            sleepTimerWidth +
            minTouchTarget * nonCompactButtonCount +
            itemSpacing * (nonCompactItemCount - 1)
        val autoCompact = scale > SHELL_LARGE_FONT_SCALE_THRESHOLD ||
            (finiteWidth && containerWidthDp - nonCompactNonTitleWidth < NON_COMPACT_MIN_TITLE_WIDTH)
        val compact = compactOverride ?: autoCompact
        if (!compact) {
            return ParcelAudioBarLayoutPolicy(compact = false, showInlineBadge = true)
        }
        val compactItemCount = 4 + if (hasSleepTimer) 1 else 0
        val compactWithBadgeNonTitleWidth = horizontalPadding * 2 +
            badgeWidth +
            sleepTimerWidth +
            minTouchTarget * 2 +
            itemSpacing * (compactItemCount - 1)
        val showInlineBadge = !finiteWidth ||
            containerWidthDp - compactWithBadgeNonTitleWidth >= COMPACT_INLINE_BADGE_MIN_TITLE_WIDTH
        return ParcelAudioBarLayoutPolicy(
            compact = true,
            showInlineBadge = showInlineBadge,
        )
    }

    private fun resolveConfiguredMusicUrl(audioState: ParcelAudioState): String? = audioState.activeMusicUrl?.trim()?.takeIf { it.isNotEmpty() }
        ?: audioState.customMusicUrl.trim().takeIf { it.isNotEmpty() }
        ?: audioState.musicUrl?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * True when a parcel/custom music stream is configured, active, held, or in an error state
     * worth surfacing. Declutter slice 1 (#2444): with no stream configured the bar is a permanent
     * "No parcel music stream configured" row duplicating the shell sound controls, so it stays
     * hidden until there is something to control or recover.
     */
    fun hasConfiguredStream(audioState: ParcelAudioState): Boolean = resolveConfiguredMusicUrl(audioState) != null ||
        audioState.music == StreamStatus.ERROR ||
        audioState.mediaStatus == StreamStatus.ERROR ||
        audioState.meteredPaused ||
        audioState.isAnyStreamActive

    /**
     * True when parcel music or audio media is actively playing, preparing/buffering, in an error
     * state, or held by the metered data saver gate.
     */
    fun hasActiveOrErrorStream(audioState: ParcelAudioState): Boolean = audioState.isAnyStreamActive ||
        audioState.music == StreamStatus.ERROR ||
        audioState.mediaStatus == StreamStatus.ERROR ||
        audioState.meteredPaused

    /**
     * Shows the persistent parcel audio bar whenever parcel music or audio media is actively
     * playing/buffering, errored, or metered-paused (see [hasActiveOrErrorStream]), and hides it
     * when the soft keyboard is visible on constrained viewport heights so chat composers remain
     * visible.
     */
    fun shouldShowParcelAudioBar(
        imeVisible: Boolean,
        availableHeightDp: Dp,
        audioState: ParcelAudioState,
        parcelVideoState: ParcelVideoPlaybackState = ParcelVideoPlaybackState(),
    ): Boolean = (hasActiveOrErrorStream(audioState) || parcelVideoState.hasVideoTarget) &&
        (!imeVisible || availableHeightDp >= IME_VISIBLE_MIN_HEIGHT)

    /**
     * Derives the displayed stream title from [ParcelAudioState.nowPlayingBanner],
     * `musicMeta.station`, or the host name of the configured stream URL (`activeMusicUrl`,
     * `customMusicUrl`, or `musicUrl`), falling back to [fallbackLabel] when no stream URL is
     * configured.
     */
    fun resolveStreamTitle(
        audioState: ParcelAudioState,
        fallbackLabel: String,
    ): String {
        audioState.nowPlayingBanner?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        audioState.musicMeta.station?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val configuredUrl = resolveConfiguredMusicUrl(audioState)
            ?: return fallbackLabel
        val host = runCatching { URI(configuredUrl).host?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
        return host ?: configuredUrl
    }

    /** Resolves the semantic status badge for the current parcel music state. */
    fun resolveStatusBadge(
        audioState: ParcelAudioState,
        audioSettings: AudioSettings,
    ): ParcelAudioBadge {
        if (audioState.music == StreamStatus.ERROR) return ParcelAudioBadge.ERROR
        if (audioState.meteredPaused) return ParcelAudioBadge.PAUSED
        val hasUrl = resolveConfiguredMusicUrl(audioState) != null
        if (!audioSettings.effectiveMusicOn) {
            return if (hasUrl) ParcelAudioBadge.PAUSED else ParcelAudioBadge.STOPPED
        }
        return when (audioState.music) {
            StreamStatus.PLAYING -> ParcelAudioBadge.LIVE
            StreamStatus.PREPARING -> ParcelAudioBadge.BUFFERING
            StreamStatus.PAUSED -> ParcelAudioBadge.PAUSED
            StreamStatus.IDLE -> ParcelAudioBadge.STOPPED
            StreamStatus.ERROR -> ParcelAudioBadge.ERROR
        }
    }

    /** Maps a [ParcelAudioBadge] to a contrast-verified [StatusBadgeTone]. */
    fun resolveBadgeTone(
        badge: ParcelAudioBadge,
        meteredPaused: Boolean,
    ): StatusBadgeTone = when (badge) {
        ParcelAudioBadge.LIVE -> StatusBadgeTone.POSITIVE
        ParcelAudioBadge.BUFFERING -> StatusBadgeTone.PRIMARY
        ParcelAudioBadge.PAUSED -> if (meteredPaused) StatusBadgeTone.WARNING else StatusBadgeTone.NEUTRAL
        ParcelAudioBadge.STOPPED -> StatusBadgeTone.NEUTRAL
        ParcelAudioBadge.ERROR -> StatusBadgeTone.ERROR
    }

    /** Resolves which transport action the primary button triggers on tap. */
    fun resolvePrimaryAction(
        audioState: ParcelAudioState,
        audioSettings: AudioSettings,
    ): ParcelAudioPrimaryAction = when {
        audioState.meteredPaused -> ParcelAudioPrimaryAction.ALLOW_METERED

        audioState.music == StreamStatus.ERROR -> ParcelAudioPrimaryAction.RETRY

        audioSettings.effectiveMusicOn &&
            (audioState.music == StreamStatus.PLAYING || audioState.music == StreamStatus.PREPARING) ->
            ParcelAudioPrimaryAction.PAUSE

        else -> ParcelAudioPrimaryAction.PLAY
    }

    /** True when the primary transport button has an actionable stream or recovery state. */
    fun isPrimaryActionEnabled(audioState: ParcelAudioState): Boolean = audioState.meteredPaused ||
        audioState.music == StreamStatus.ERROR ||
        resolveConfiguredMusicUrl(audioState) != null

    /** Formats a 0..1 volume float as a 0..100 integer percentage. */
    fun volumePercent(musicVolume: Float): Int = (musicVolume.coerceIn(0f, 1f) * 100f).roundToInt()
}

/**
 * Resolves the corner radius for [ParcelAudioBar]. Returns [LayoutPack.cornerLarge] when the bar
 * floats as a World overlay beneath frosted capsule floater chrome (`NavChrome.LIQUID_GLASS` or
 * `NavChrome.ORBITAL_HUD`), and `0.dp` for docked or non-capsule surfaces so docked screens remain
 * flush and rectangular.
 */
fun resolveParcelAudioBarCornerRadius(
    floatingOverlay: Boolean,
    layout: LayoutPack,
): Dp = if (floatingOverlay && LookResolver.usesFrostedCapsuleFloaterCorners(layout)) {
    layout.cornerLarge
} else {
    0.dp
}

/**
 * Resolves the horizontal padding for [ParcelAudioBar] rows. When floating as a rounded capsule
 * (`floatingOverlay && barCornerRadius > 0.dp`), raises [baseHorizontalPadding] to at least
 * [LookResolver.resolveCapsuleEndcapHorizontalInset] for the bar's collapsed height so leading
 * and trailing controls clear the rounded capsule endcaps without clipping corners or focus rings.
 */
fun resolveParcelAudioBarHorizontalPadding(
    baseHorizontalPadding: Dp,
    floatingOverlay: Boolean,
    barCornerRadius: Dp,
    minRowHeight: Dp,
    verticalPadding: Dp,
): Dp = if (floatingOverlay && barCornerRadius > 0.dp) {
    maxOf(
        baseHorizontalPadding,
        LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = minRowHeight + verticalPadding * 2,
            verticalPadding = verticalPadding,
        ),
    )
} else {
    baseHorizontalPadding
}

/**
 * Resolves the surface clip [Shape] for [ParcelAudioBar]. Preserves [RoundedCornerShape] when
 * [barCornerRadius] is positive (floating frosted capsule pill), uses [CutCornerShape] matching
 * [chamferSize] when Stargate tactical framing is active so the background does not bleed past
 * diagonal corner brackets, uses [cyberpunkChamferShape] matching [cyberpunkCutSize] when
 * Cyberpunk corner ticks are active so the background does not bleed past the 8dp neon corner
 * ticks, and falls back to [RectangleShape] otherwise.
 */
fun resolveParcelAudioBarShape(
    barCornerRadius: Dp,
    layout: LayoutPack,
    chamferSize: Dp,
    cyberpunkCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
): Shape = when {
    barCornerRadius > 0.dp -> RoundedCornerShape(barCornerRadius)

    LookResolver.toolPanelChromeFor(layout).surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME ->
        CutCornerShape(chamferSize)

    LookResolver.toolPanelChromeFor(layout).surfaceCornerFrame == SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS ->
        cyberpunkChamferShape(cyberpunkCutSize)

    else -> RectangleShape
}

/** Resolves the outer perimeter border for [ParcelAudioBar], omitting double borders when framed or frosted. */
fun resolveParcelAudioBarSurfaceBorder(
    look: ResolvedLook,
    layout: LayoutPack,
    floatingOverlay: Boolean,
    frostedActive: Boolean,
): BorderStroke? = when {
    frostedActive ||
        look.toolPanelChrome.frameOwnsOuterBorder ||
        look.retroControlBevel.enabled ||
        LookResolver.isSharpBevel(layout) -> null

    floatingOverlay -> look.viewportOverlayBorder

    else -> look.panelBorder
}

/**
 * Omits the bottom divider when [ParcelAudioBar] floats as a rounded pill, when [ThemedSurface]
 * already draws a four-sided outer [surfaceBorder][resolveParcelAudioBarSurfaceBorder] (e.g.
 * Terminal wireframes or High Contrast borders), or when the active layout's chrome frame already
 * owns the outer perimeter border (e.g. Art Deco stepped frame or Stargate tactical frame).
 */
fun shouldShowParcelAudioBarBottomDivider(
    floatingOverlay: Boolean,
    barCornerRadius: Dp,
    frameOwnsOuterBorder: Boolean = false,
    hasSurfaceBorder: Boolean = false,
): Boolean = !frameOwnsOuterBorder && !hasSurfaceBorder && !(floatingOverlay && barCornerRadius > 0.dp)

/**
 * Persistent, pack-tokenized parcel music bar mounted in the authenticated shell chrome.
 *
 * Wired directly to [ViewerHost.parcelAudio] and [ViewerHost.audioSettings] so playback, mute,
 * volume, metered-network recovery, and stream reconnect actions stay synchronized with
 * `SoundScreen`, `ParcelAdminScreen`, and the system `MediaStyle` notification.
 */
@Composable
fun ParcelAudioBar(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    compactOverride: Boolean? = null,
    floatingOverlay: Boolean = false,
) {
    val audioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val parcelVideoState by host.parcelVideo.state.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val beatHapticsEnabled by host.musicBeatHapticsEnabled.collectAsStateWithLifecycle()
    val sleepTimerState by host.sleepTimer.state.collectAsStateWithLifecycle()
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val packGeometry = LpLayoutModel.geometryFor(layout.key)
    val rowMetrics = resolveParcelAudioBarRowMetrics(
        look = look,
        layout = layout,
        packGeometry = packGeometry,
        floatingOverlay = floatingOverlay,
    )
    val effectiveFontScale = currentEffectiveFontScale()
    val fallbackWidthDp = rememberCompactNavBarAvailableWidthDp()
    val badge = ParcelAudioBarLogic.resolveStatusBadge(audioState, audioSettings)
    val badgeLabel = resolveParcelAudioBadgeLabel(badge)
    var sleepTimerSheetOpen by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier) {
        val availableWidthDp = if (maxWidth.isFinite) maxWidth else fallbackWidthDp
        val layoutPolicy = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = availableWidthDp,
            effectiveFontScale = effectiveFontScale,
            horizontalPadding = rowMetrics.horizontalPadding,
            itemSpacing = rowMetrics.itemSpacing,
            minTouchTarget = rowMetrics.minTouchTarget,
            badgeLabel = badgeLabel,
            sleepTimerState = sleepTimerState,
            hasBeatHaptics = true,
            hasSleepTimer = true,
            badgeHorizontalPadding = look.densityTokens.textButtonHorizontalPadding,
            sleepTimerHorizontalPadding = look.densityTokens.listSpacing,
            sleepTimerIconGap = look.densityTokens.microSpacing,
            compactOverride = compactOverride,
        )

        ParcelAudioBarContent(
            audioState = audioState,
            audioSettings = audioSettings,
            compact = layoutPolicy.compact,
            onPrimaryAction = {
                when (ParcelAudioBarLogic.resolvePrimaryAction(audioState, audioSettings)) {
                    ParcelAudioPrimaryAction.ALLOW_METERED -> host.parcelAudio.allowPlaybackOnMeteredNetwork()

                    ParcelAudioPrimaryAction.RETRY -> host.parcelAudio.reconnectMusic()

                    ParcelAudioPrimaryAction.PAUSE -> host.parcelAudio.togglePlayPause()

                    ParcelAudioPrimaryAction.PLAY -> {
                        if (!audioSettings.musicOn) {
                            host.setAudio { it.copy(musicOn = true) }
                        }
                        host.parcelAudio.togglePlayPause()
                    }
                }
            },
            onToggleMusicMute = {
                host.setAudio { it.copy(musicOn = !it.musicOn) }
            },
            onVolumeChange = { nextVolume ->
                host.setAudio { it.copy(musicVolume = nextVolume.coerceIn(0f, 1f)) }
            },
            packGeometry = packGeometry,
            beatHapticsEnabled = beatHapticsEnabled,
            onToggleBeatHaptics = {
                host.haptics.setMusicBeatHapticsEnabled(!beatHapticsEnabled)
            },
            sleepTimerState = sleepTimerState,
            onOpenSleepTimer = { sleepTimerSheetOpen = true },
            floatingOverlay = floatingOverlay,
            showInlineBadge = layoutPolicy.showInlineBadge,
            parcelVideoState = parcelVideoState,
            onToggleParcelVideoPlayPause = { val _ = host.parcelVideo.togglePlayPause() },
            onToggleParcelVideoMute = { host.parcelVideo.toggleMute() },
            onPopOutParcelVideo = { val _ = host.parcelVideo.requestPopOut() },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (sleepTimerSheetOpen) {
        BedtimeWindDownSheet(
            sleepTimerState = sleepTimerState,
            audioSettings = audioSettings,
            onStartPreset = { minutes ->
                host.startSleepTimer(
                    durationMinutes = minutes,
                    fadeSeconds = audioSettings.effectiveSleepTimerFadeSeconds,
                    postFadeAction = audioSettings.sleepTimerPostFadeAction,
                )
            },
            onFadeSecondsChange = host::updateSleepTimerFadeSeconds,
            onPostFadeActionChange = host::updateSleepTimerPostFadeAction,
            onExtend15m = { val _ = host.extendSleepTimer() },
            onCancelTimer = host::cancelSleepTimer,
            onDismiss = { sleepTimerSheetOpen = false },
        )
    }
}

/**
 * Stateless presentation composable for [ParcelAudioBar], accepting explicit state and callbacks
 * for deterministic Robolectric Compose UI verification across all stream states and layouts.
 */
@Composable
fun ParcelAudioBarContent(
    audioState: ParcelAudioState,
    audioSettings: AudioSettings,
    compact: Boolean,
    onPrimaryAction: () -> Unit,
    onToggleMusicMute: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    initialExpanded: Boolean = false,
    packGeometry: LpPackGeometry = LpLayoutModel.geometryFor(LocalLinkpointLayout.current.key),
    beatHapticsEnabled: Boolean = false,
    onToggleBeatHaptics: (() -> Unit)? = null,
    sleepTimerState: SleepTimerState = SleepTimerState(),
    onOpenSleepTimer: (() -> Unit)? = null,
    floatingOverlay: Boolean = false,
    showInlineBadge: Boolean = true,
    parcelVideoState: ParcelVideoPlaybackState = ParcelVideoPlaybackState(),
    onToggleParcelVideoPlayPause: (() -> Unit)? = null,
    onToggleParcelVideoMute: (() -> Unit)? = null,
    onPopOutParcelVideo: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val ruleWidth = resolveHighContrastShellRuleWidth(layout.borderWidth, look.controlBorderWidth)
    val barElevation = resolveShellChromeElevation(
        shadowPolicy = look.shadowPolicy,
        cardElevation = look.chromeShadowElevation,
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val barTonalElevation = resolveShellChromeElevation(
        shadowPolicy = look.shadowPolicy,
        cardElevation = look.cardTonalElevation,
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val rowMetrics = resolveParcelAudioBarRowMetrics(
        look = look,
        layout = layout,
        packGeometry = packGeometry,
        floatingOverlay = floatingOverlay,
    )
    val barCornerRadius = rowMetrics.barCornerRadius
    val minTouchTarget = rowMetrics.minTouchTarget
    val minRowHeight = rowMetrics.minRowHeight
    val verticalPadding = rowMetrics.verticalPadding
    val horizontalPadding = rowMetrics.horizontalPadding
    val itemSpacing = rowMetrics.itemSpacing

    var expanded by rememberSaveable(compact) { mutableStateOf(initialExpanded) }

    val noStreamFallback = viewerStringResource("parcel_audio_no_stream", "No parcel music stream configured")
    val title = remember(audioState, noStreamFallback) {
        ParcelAudioBarLogic.resolveStreamTitle(audioState, noStreamFallback)
    }
    val badge = ParcelAudioBarLogic.resolveStatusBadge(audioState, audioSettings)
    val badgeTone = ParcelAudioBarLogic.resolveBadgeTone(badge, audioState.meteredPaused)
    val badgeLabel = resolveParcelAudioBadgeLabel(badge)

    val primaryAction = ParcelAudioBarLogic.resolvePrimaryAction(audioState, audioSettings)
    val primaryEnabled = ParcelAudioBarLogic.isPrimaryActionEnabled(audioState)
    val primaryIcon: ImageVector = when (primaryAction) {
        ParcelAudioPrimaryAction.PAUSE -> LinkpointIcons.Media.Pause

        ParcelAudioPrimaryAction.RETRY -> LinkpointIcons.Action.Refresh

        ParcelAudioPrimaryAction.PLAY,
        ParcelAudioPrimaryAction.ALLOW_METERED,
        -> LinkpointIcons.Media.Play
    }
    val primaryContentDescription = stringResource(
        when (primaryAction) {
            ParcelAudioPrimaryAction.PLAY -> UiComponentsR.string.parcel_audio_bar_play_cd
            ParcelAudioPrimaryAction.PAUSE -> UiComponentsR.string.parcel_audio_bar_pause_cd
            ParcelAudioPrimaryAction.RETRY -> UiComponentsR.string.parcel_audio_bar_retry_cd
            ParcelAudioPrimaryAction.ALLOW_METERED -> UiComponentsR.string.parcel_audio_bar_allow_metered_cd
        },
    )

    val musicMuted = !audioSettings.musicOn
    val muteContentDescription = stringResource(UiComponentsR.string.parcel_audio_bar_mute_cd)
    val muteStateDescription = stringResource(
        if (musicMuted) UiComponentsR.string.parcel_audio_bar_muted_state else UiComponentsR.string.parcel_audio_bar_unmuted_state,
    )

    val beatHapticsContentDescription = stringResource(UiComponentsR.string.parcel_audio_bar_beat_haptics_cd)
    val beatHapticsStateDescription = stringResource(
        if (beatHapticsEnabled) {
            UiComponentsR.string.parcel_audio_bar_beat_haptics_on_state
        } else {
            UiComponentsR.string.parcel_audio_bar_beat_haptics_off_state
        },
    )

    val expandContentDescription = stringResource(
        if (expanded) UiComponentsR.string.parcel_audio_bar_collapse_cd else UiComponentsR.string.parcel_audio_bar_expand_cd,
    )
    val expandStateDescription = stringResource(
        if (expanded) UiComponentsR.string.parcel_audio_bar_expanded_state else UiComponentsR.string.parcel_audio_bar_collapsed_state,
    )

    val alertText: String? = when {
        audioState.music == StreamStatus.ERROR ->
            audioState.musicMessage?.takeIf { it.isNotBlank() }
                ?: stringResource(UiComponentsR.string.parcel_audio_bar_error_fallback)

        audioState.meteredPaused ->
            viewerStringResource("sound_metered_audio_paused_notice", "Parcel audio is paused by Cellular Data Saver to protect your mobile data plan.")

        else -> null
    }
    val isErrorAlert = audioState.music == StreamStatus.ERROR

    val volumePercent = ParcelAudioBarLogic.volumePercent(audioSettings.musicVolume)
    val volumeLabel = viewerStringResource("parcel_audio_volume_label", "Parcel music volume")

    val baseContainerColor = cs.surfaceContainerLow
    val highlightColor = if (lp.isLight) cs.surfaceContainerLowest else lp.specularHighlight
    val frostedBarSpec = if (look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
        resolveParcelAudioBarFrostedSurface(
            colorScheme = cs,
            look = look,
            highlight = highlightColor,
            isLight = lp.isLight,
        )
    } else {
        null
    }
    val aeroGlossColors = resolveFrutigerAeroGlossColors(cs, lp)
    val useShaderBackdrop = glassEnabled &&
        (look.surfaceTreatment == SurfaceTreatment.GLOSS || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
    val useAquaPorcelain = !look.retroControlBevel.enabled &&
        !isSharpBevel &&
        !isRoundedBevel &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val porcelainBarColors = if (useAquaPorcelain) {
        resolveParcelAudioBarPorcelainColors(
            colorScheme = cs,
            look = look,
            baseContainerColor = baseContainerColor,
        )
    } else {
        null
    }
    val stargateChamferSize = layout.cornerSmall.coerceAtLeast(4.dp)
    val barShape = resolveParcelAudioBarShape(
        barCornerRadius = barCornerRadius,
        layout = layout,
        chamferSize = stargateChamferSize,
    )
    val surfaceTreatmentModifier = when {
        look.retroControlBevel.enabled -> Modifier.retroBevelChrome(
            look = look,
            polarity = RetroBevelPolarity.RAISED,
        )

        isSharpBevel -> Modifier.bevel3DFrame( // guardrail-allow-raw-bevel3d: non-retro sharp-bevel fallback
            sunken = false,
            doubleBevel = false,
        )

        isRoundedBevel -> Modifier.roundedTactileBevel(
            cornerRadius = 0.dp,
            bottomCornerRadius = 0.dp,
            raised = true,
            drawRim = false,
            omitBottomEdgeWhenFlat = false,
        )

        look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled -> Modifier.frutigerAeroGloss(
            base = baseContainerColor,
            accent = aeroGlossColors.accent,
            highlight = aeroGlossColors.highlight,
            cornerRadius = 0.dp,
            glassEnabled = true,
            drawRim = false,
        )

        look.surfaceTreatment == SurfaceTreatment.GLOSS -> Modifier

        useAquaPorcelain -> Modifier.macAquaPorcelainSurface(
            cornerRadius = barCornerRadius,
            containerColor = baseContainerColor,
            paintBaseFill = true,
        )

        frostedBarSpec != null -> Modifier.liquidGlassSurface(
            tint = frostedBarSpec.surface.effectiveTint,
            accent = cs.primary,
            highlight = highlightColor,
            cornerRadius = barCornerRadius,
            isLight = frostedBarSpec.surface.isLight,
            refractionStrength = PARCEL_AUDIO_BAR_FROSTED_REFRACTION,
            glassEnabled = true,
            borderColor = frostedBarSpec.surface.rimBorderColor,
        )

        else -> Modifier.rememberChromeSurfaceFrame(
            pack = layout,
            colorScheme = cs,
            containerColor = baseContainerColor,
            chamferSize = stargateChamferSize,
            includeCyberpunkCornerTicks = true,
        )
    }

    val isAeroGlossHost = !look.retroControlBevel.enabled &&
        !isSharpBevel &&
        !isRoundedBevel &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val fallbackGlossSheenModifier = if (
        isAeroGlossHost &&
        !glassEnabled
    ) {
        val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(baseContainerColor))
        val upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
        val edgeAlpha = (upperPeak * 1.8f).coerceAtMost(0.42f)
        Modifier.drawWithCache {
            val sheenHeight = size.height * 0.48f
            val sheenBrush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to aeroGlossColors.highlight.copy(alpha = upperPeak),
                    0.85f to aeroGlossColors.highlight.copy(alpha = upperFloor),
                    1.0f to Color.Transparent,
                ),
                startY = 0f,
                endY = sheenHeight,
            )
            val edgePx = ruleWidth.toPx()
            val edgeColor = aeroGlossColors.highlight.copy(alpha = edgeAlpha)
            onDrawBehind {
                drawRect(
                    brush = sheenBrush,
                    topLeft = Offset.Zero,
                    size = Size(size.width, sheenHeight),
                )
                drawRect(
                    color = edgeColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, edgePx),
                )
            }
        }
    } else {
        Modifier
    }

    val surfaceBorder = resolveParcelAudioBarSurfaceBorder(
        look = look,
        layout = layout,
        floatingOverlay = floatingOverlay,
        frostedActive = frostedBarSpec != null,
    )

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (useAquaPorcelain && barElevation > 0.dp) {
                    Modifier.shadow(elevation = barElevation, shape = barShape, clip = false)
                } else {
                    Modifier
                },
            )
            .then(surfaceTreatmentModifier)
            .then(if (barCornerRadius > 0.dp) Modifier.clip(barShape) else Modifier)
            .testTag("parcel_audio_bar"),
        shape = barShape,
        containerColor = if (useShaderBackdrop || useAquaPorcelain) Color.Transparent else baseContainerColor,
        contentColor = porcelainBarColors?.titleColor,
        border = surfaceBorder,
        useDefaultBorder = false,
        tonalElevation = if (useAquaPorcelain) 0.dp else barTonalElevation,
        shadowElevation = if (useAquaPorcelain) 0.dp else barElevation,
        applySurfaceTreatment = false,
        backdropColor = if (useAquaPorcelain) baseContainerColor else null,
    ) {
        val rawContentColor = frostedBarSpec?.titleColor
            ?: porcelainBarColors?.titleColor
            ?: MaterialTheme.colorScheme.onSurface
        CompositionLocalProvider(LocalAeroGlossHost provides isAeroGlossHost) {
            FrostedBackdropScope(
                active = frostedBarSpec != null,
                containerTint = baseContainerColor,
                rawContentColor = rawContentColor,
                glassAlpha = PARCEL_AUDIO_BAR_FROSTED_ALPHA,
                refractionStrength = PARCEL_AUDIO_BAR_FROSTED_REFRACTION,
            ) {
                GlossedBackdropScope(
                    active = isAeroGlossHost,
                    containerColor = baseContainerColor,
                    rawContentColor = rawContentColor,
                    containerAlpha = baseContainerColor.alpha,
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    val showAudioRow = ParcelAudioBarLogic.hasConfiguredStream(audioState) || !parcelVideoState.hasVideoTarget
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(fallbackGlossSheenModifier),
                    ) {
                        if (parcelVideoState.hasVideoTarget) {
                            ParcelVideoTransportRow(
                                videoState = parcelVideoState,
                                frostedBarSpec = frostedBarSpec,
                                porcelainBarColors = porcelainBarColors,
                                minRowHeight = minRowHeight,
                                minTouchTarget = minTouchTarget,
                                horizontalPadding = horizontalPadding,
                                verticalPadding = verticalPadding,
                                itemSpacing = itemSpacing,
                                ruleWidth = ruleWidth,
                                onTogglePlayPause = onToggleParcelVideoPlayPause,
                                onToggleMute = onToggleParcelVideoMute,
                                onPopOut = onPopOutParcelVideo,
                            )
                            if (showAudioRow) {
                                ThemedHorizontalDivider()
                            }
                        }
                        if (showAudioRow) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = minRowHeight)
                                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                            ) {
                                if (!compact) {
                                    Icon(
                                        imageVector = LinkpointIcons.Media.AudioStream,
                                        contentDescription = null,
                                        tint = if (badge == ParcelAudioBadge.LIVE) {
                                            frostedBarSpec?.liveIconColor ?: porcelainBarColors?.liveIconColor ?: contentCs.primary
                                        } else {
                                            frostedBarSpec?.secondaryIconColor ?: porcelainBarColors?.secondaryIconColor ?: contentCs.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = frostedBarSpec?.titleColor ?: porcelainBarColors?.titleColor ?: contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("parcel_audio_bar_title"),
                                )
                                if (showInlineBadge) {
                                    ThemedStatusBadge(
                                        label = badgeLabel,
                                        tone = badgeTone,
                                        modifier = Modifier.testTag("parcel_audio_bar_badge"),
                                    )
                                }
                                if (onOpenSleepTimer != null) {
                                    SleepTimerChip(
                                        sleepTimerState = sleepTimerState,
                                        onClick = onOpenSleepTimer,
                                        minTouchTarget = minTouchTarget,
                                        borderWidth = ruleWidth,
                                        compactInactive = true,
                                        modifier = Modifier.testTag("parcel_audio_bar_sleep_timer_chip"),
                                    )
                                }
                                ParcelAudioBarActionButton(
                                    icon = primaryIcon,
                                    contentDescriptionText = primaryContentDescription,
                                    stateDescriptionText = badgeLabel,
                                    enabled = primaryEnabled,
                                    emphasized = primaryAction == ParcelAudioPrimaryAction.RETRY ||
                                        primaryAction == ParcelAudioPrimaryAction.ALLOW_METERED ||
                                        badge == ParcelAudioBadge.LIVE,
                                    isError = primaryAction == ParcelAudioPrimaryAction.RETRY,
                                    borderWidth = ruleWidth,
                                    minTouchTarget = minTouchTarget,
                                    onClick = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                                        onPrimaryAction()
                                    },
                                    modifier = Modifier.testTag("parcel_audio_bar_primary_button"),
                                )
                                if (!compact) {
                                    if (onToggleBeatHaptics != null) {
                                        ParcelAudioBeatHapticsToggleButton(
                                            enabled = beatHapticsEnabled,
                                            contentDescriptionText = beatHapticsContentDescription,
                                            stateDescriptionText = beatHapticsStateDescription,
                                            borderWidth = ruleWidth,
                                            minTouchTarget = minTouchTarget,
                                            onToggle = {
                                                LinkpointHaptics.performToggle(view, !beatHapticsEnabled, hapticsEnabled)
                                                onToggleBeatHaptics()
                                                LinkpointUiAudio.performToggle(performUiAudio, !beatHapticsEnabled)
                                            },
                                            modifier = Modifier.testTag("parcel_audio_bar_beat_haptics_button"),
                                        )
                                    }
                                    ParcelAudioMuteToggleButton(
                                        muted = musicMuted,
                                        contentDescriptionText = muteContentDescription,
                                        stateDescriptionText = muteStateDescription,
                                        borderWidth = ruleWidth,
                                        minTouchTarget = minTouchTarget,
                                        onToggle = {
                                            LinkpointHaptics.performToggle(view, musicMuted, hapticsEnabled)
                                            onToggleMusicMute()
                                            LinkpointUiAudio.performToggle(performUiAudio, musicMuted)
                                        },
                                        modifier = Modifier.testTag("parcel_audio_bar_mute_button"),
                                    )
                                }
                                ParcelAudioBarActionButton(
                                    icon = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                                    contentDescriptionText = expandContentDescription,
                                    stateDescriptionText = expandStateDescription,
                                    enabled = true,
                                    emphasized = false,
                                    isError = false,
                                    borderWidth = ruleWidth,
                                    minTouchTarget = minTouchTarget,
                                    onClick = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                                        expanded = !expanded
                                    },
                                    modifier = Modifier.testTag("parcel_audio_bar_expand_toggle"),
                                )
                            }
                        }

                        if (showAudioRow && expanded) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = horizontalPadding,
                                        end = horizontalPadding + LocalLinkpointDensity.current.microSpacing,
                                        bottom = verticalPadding,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                            ) {
                                if (!showInlineBadge) {
                                    ThemedStatusBadge(
                                        label = badgeLabel,
                                        tone = badgeTone,
                                        modifier = Modifier.testTag("parcel_audio_bar_badge"),
                                    )
                                }
                                if (compact) {
                                    if (onToggleBeatHaptics != null) {
                                        ParcelAudioBeatHapticsToggleButton(
                                            enabled = beatHapticsEnabled,
                                            contentDescriptionText = beatHapticsContentDescription,
                                            stateDescriptionText = beatHapticsStateDescription,
                                            borderWidth = ruleWidth,
                                            minTouchTarget = minTouchTarget,
                                            onToggle = {
                                                LinkpointHaptics.performToggle(view, !beatHapticsEnabled, hapticsEnabled)
                                                onToggleBeatHaptics()
                                                LinkpointUiAudio.performToggle(performUiAudio, !beatHapticsEnabled)
                                            },
                                            modifier = Modifier.testTag("parcel_audio_bar_beat_haptics_button"),
                                        )
                                    }
                                    ParcelAudioMuteToggleButton(
                                        muted = musicMuted,
                                        contentDescriptionText = muteContentDescription,
                                        stateDescriptionText = muteStateDescription,
                                        borderWidth = ruleWidth,
                                        minTouchTarget = minTouchTarget,
                                        onToggle = {
                                            LinkpointHaptics.performToggle(view, musicMuted, hapticsEnabled)
                                            onToggleMusicMute()
                                            LinkpointUiAudio.performToggle(performUiAudio, musicMuted)
                                        },
                                        modifier = Modifier.testTag("parcel_audio_bar_mute_button"),
                                    )
                                }
                                ThemedSlider(
                                    value = audioSettings.musicVolume.coerceIn(0f, 1f),
                                    onValueChange = onVolumeChange,
                                    valueRange = 0f..1f,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = minTouchTarget)
                                        .semantics {
                                            contentDescription = volumeLabel
                                            stateDescription = "$volumePercent%"
                                        }
                                        .testTag("parcel_audio_bar_volume_slider"),
                                )
                                Text(
                                    text = "$volumePercent%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (audioSettings.effectiveMusicOn) {
                                        frostedBarSpec?.titleColor ?: porcelainBarColors?.titleColor ?: contentCs.onSurface
                                    } else {
                                        frostedBarSpec?.secondaryIconColor ?: porcelainBarColors?.secondaryIconColor ?: contentCs.onSurfaceVariant
                                    },
                                    modifier = Modifier.testTag("parcel_audio_bar_volume_percent"),
                                )
                            }
                        }

                        if (showAudioRow && alertText != null) {
                            val alertContainerColor = if (isErrorAlert) contentCs.errorContainer else contentCs.secondaryContainer
                            val alertContentColor = if (isErrorAlert) contentCs.onErrorContainer else contentCs.onSecondaryContainer
                            ThemedSurface(
                                containerColor = alertContainerColor,
                                shape = look.badgeShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = horizontalPadding, end = horizontalPadding, bottom = verticalPadding)
                                    .linkpointPoliteStatus(mergeDescendants = true)
                                    .testTag("parcel_audio_bar_alert"),
                            ) {
                                Text(
                                    text = alertText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = alertContentColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = horizontalPadding + 2.dp, vertical = verticalPadding + 2.dp),
                                )
                            }
                        }

                        if (
                            shouldShowParcelAudioBarBottomDivider(
                                floatingOverlay = floatingOverlay,
                                barCornerRadius = barCornerRadius,
                                frameOwnsOuterBorder = look.toolPanelChrome.frameOwnsOuterBorder,
                                hasSurfaceBorder = surfaceBorder != null,
                            )
                        ) {
                            ThemedHorizontalDivider(
                                modifier = Modifier.testTag("parcel_audio_bar_divider"),
                            )
                        }
                    }
                }
            }
        }
    }
}

fun resolveParcelAudioControlBorder(
    look: ResolvedLook,
    borderColor: Color,
    borderWidth: Dp,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(color = borderColor, width = borderWidth)
}

@Composable
private fun ParcelAudioBarActionButton(
    icon: ImageVector,
    contentDescriptionText: String,
    stateDescriptionText: String,
    enabled: Boolean,
    emphasized: Boolean,
    isError: Boolean,
    borderWidth: Dp,
    minTouchTarget: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val shape = look.buttonShape
    val containerColor: Color = when {
        !enabled -> cs.surfaceContainer
        isError -> cs.errorContainer
        emphasized -> cs.primaryContainer
        else -> cs.surfaceContainerHigh
    }
    val borderColor: Color = when {
        !enabled -> cs.outlineVariant
        isError -> cs.error
        emphasized -> cs.primary
        else -> cs.outlineVariant
    }
    val iconTint: Color = when {
        !enabled -> cs.onSurfaceVariant
        isError -> cs.onErrorContainer
        emphasized -> cs.onPrimaryContainer
        else -> cs.onSurface
    }

    val resolvedBorder = resolveParcelAudioControlBorder(look = look, borderColor = borderColor, borderWidth = borderWidth)
    val interactionSource = remember { MutableInteractionSource() }

    CompositionLocalProvider(LocalFocusRingShape provides shape) {
        Box(
            modifier = modifier
                .defaultMinSize(
                    minWidth = minTouchTarget,
                    minHeight = minTouchTarget,
                )
                .minimumInteractiveComponentSize()
                .linkpointFocusRingIndicator(interactionSource, shape = shape)
                .themedEnabledState(enabled)
                .clip(shape)
                .background(containerColor, shape)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = shape,
                )
                .then(
                    if (resolvedBorder != null) {
                        Modifier.themedBorder(border = resolvedBorder, shape = shape)
                    } else {
                        Modifier
                    },
                )
                .audioClickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    sound = null,
                    onClick = onClick,
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                    stateDescription = stateDescriptionText
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ParcelAudioMuteToggleButton(
    muted: Boolean,
    contentDescriptionText: String,
    stateDescriptionText: String,
    borderWidth: Dp,
    minTouchTarget: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val colors = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
        muted = muted,
        surface = cs.surface,
        surfaceContainer = cs.surfaceContainerHigh,
        primary = cs.primary,
        primaryContainer = cs.primaryContainer,
        onPrimaryContainer = cs.onPrimaryContainer,
        onSurfaceVariant = cs.onSurfaceVariant,
        error = cs.error,
        outlineVariant = cs.outlineVariant,
        tonalFloating = false,
        brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
        highContrast = LocalHighContrastEnabled.current || look.highContrast,
    )
    ParcelAudioToggleButton(
        checked = muted,
        icon = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
        containerColor = colors.containerColor,
        borderColor = colors.borderColor,
        iconTint = colors.iconTint,
        contentDescriptionText = contentDescriptionText,
        stateDescriptionText = stateDescriptionText,
        borderWidth = borderWidth,
        minTouchTarget = minTouchTarget,
        onToggle = onToggle,
        modifier = modifier,
    )
}

@Composable
private fun ParcelAudioBeatHapticsToggleButton(
    enabled: Boolean,
    contentDescriptionText: String,
    stateDescriptionText: String,
    borderWidth: Dp,
    minTouchTarget: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ParcelAudioToggleButton(
        checked = enabled,
        icon = LinkpointIcons.Media.AudioEqualizer,
        containerColor = if (enabled) cs.primaryContainer else cs.surfaceContainerHigh,
        borderColor = if (enabled) cs.primary else cs.outlineVariant,
        iconTint = if (enabled) cs.onPrimaryContainer else cs.onSurfaceVariant,
        contentDescriptionText = contentDescriptionText,
        stateDescriptionText = stateDescriptionText,
        borderWidth = borderWidth,
        minTouchTarget = minTouchTarget,
        onToggle = onToggle,
        modifier = modifier,
    )
}

@Composable
private fun ParcelAudioToggleButton(
    checked: Boolean,
    icon: ImageVector,
    containerColor: Color,
    borderColor: Color,
    iconTint: Color,
    contentDescriptionText: String,
    stateDescriptionText: String,
    borderWidth: Dp,
    minTouchTarget: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val shape = look.buttonShape
    val resolvedBorder = resolveParcelAudioControlBorder(look = look, borderColor = borderColor, borderWidth = borderWidth)
    val interactionSource = remember { MutableInteractionSource() }

    CompositionLocalProvider(LocalFocusRingShape provides shape) {
        Box(
            modifier = modifier
                .defaultMinSize(
                    minWidth = minTouchTarget,
                    minHeight = minTouchTarget,
                )
                .minimumInteractiveComponentSize()
                .linkpointFocusRingIndicator(interactionSource, shape = shape)
                .clip(shape)
                .background(containerColor, shape)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = true,
                    shape = shape,
                )
                .then(
                    if (resolvedBorder != null) {
                        Modifier.themedBorder(border = resolvedBorder, shape = shape)
                    } else {
                        Modifier
                    },
                )
                .audioToggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Switch,
                    sound = { null },
                    onValueChange = { _ -> onToggle() },
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                    stateDescription = stateDescriptionText
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ParcelVideoTransportRow(
    videoState: ParcelVideoPlaybackState,
    frostedBarSpec: ParcelAudioBarFrostedSurfaceSpec?,
    porcelainBarColors: ParcelAudioBarPorcelainColors?,
    minRowHeight: Dp,
    minTouchTarget: Dp,
    horizontalPadding: Dp,
    verticalPadding: Dp,
    itemSpacing: Dp,
    ruleWidth: Dp,
    onTogglePlayPause: (() -> Unit)?,
    onToggleMute: (() -> Unit)?,
    onPopOut: (() -> Unit)?,
) {
    val contentCs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()

    val fallbackTitle = stringResource(UiComponentsR.string.parcel_video_bar_title_fallback)
    val title = remember(videoState.title, videoState.url, fallbackTitle) {
        ParcelVideoPolicy.resolveDisplayTitle(videoState, fallbackTitle)
    }
    val statusText = when (videoState.status) {
        ParcelVideoStatus.PLAYING -> stringResource(UiComponentsR.string.parcel_video_bar_status_playing)

        ParcelVideoStatus.PAUSED -> stringResource(UiComponentsR.string.parcel_video_bar_status_paused)

        ParcelVideoStatus.BUFFERING -> stringResource(UiComponentsR.string.parcel_video_bar_status_buffering)

        ParcelVideoStatus.BLOCKED -> videoState.errorMessage?.takeIf { it.isNotBlank() }
            ?: stringResource(UiComponentsR.string.parcel_video_bar_status_blocked)

        ParcelVideoStatus.ERROR -> videoState.errorMessage?.takeIf { it.isNotBlank() }
            ?: stringResource(UiComponentsR.string.parcel_audio_bar_error_fallback)

        ParcelVideoStatus.IDLE -> stringResource(UiComponentsR.string.parcel_video_bar_status_stopped)
    }

    val isPlayingOrBuffering = videoState.isPlayingOrBuffering
    val playPauseIcon = if (isPlayingOrBuffering) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play
    val playPauseCd = stringResource(
        if (isPlayingOrBuffering) {
            UiComponentsR.string.parcel_video_bar_pause_cd
        } else {
            UiComponentsR.string.parcel_video_bar_play_cd
        },
    )
    val muteCd = stringResource(UiComponentsR.string.parcel_video_bar_mute_cd)
    val muteStateDesc = stringResource(
        if (videoState.isMuted) {
            UiComponentsR.string.parcel_audio_bar_muted_state
        } else {
            UiComponentsR.string.parcel_audio_bar_unmuted_state
        },
    )
    val popOutCd = stringResource(UiComponentsR.string.parcel_video_bar_pop_out_cd)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minRowHeight)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
            .testTag("parcel_video_bar_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(look.badgeShape)
                .background(contentCs.primaryContainer, look.badgeShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.ParcelStream,
                contentDescription = null,
                tint = frostedBarSpec?.liveIconColor ?: contentCs.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = frostedBarSpec?.titleColor ?: porcelainBarColors?.titleColor ?: contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("parcel_video_bar_title"),
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = frostedBarSpec?.secondaryIconColor ?: porcelainBarColors?.secondaryIconColor ?: contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("parcel_video_bar_status"),
            )
        }
        ParcelAudioBarActionButton(
            icon = playPauseIcon,
            contentDescriptionText = playPauseCd,
            stateDescriptionText = statusText,
            enabled = videoState.hasVideoTarget && onTogglePlayPause != null,
            emphasized = isPlayingOrBuffering,
            isError = videoState.status == ParcelVideoStatus.BLOCKED || videoState.status == ParcelVideoStatus.ERROR,
            borderWidth = ruleWidth,
            minTouchTarget = minTouchTarget,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                performUiAudio(UiInteractionSound.BUTTON_TAP)
                onTogglePlayPause?.invoke()
            },
            modifier = Modifier.testTag("parcel_video_bar_play_pause"),
        )
        if (onToggleMute != null) {
            ParcelAudioMuteToggleButton(
                muted = videoState.isMuted,
                contentDescriptionText = muteCd,
                stateDescriptionText = muteStateDesc,
                borderWidth = ruleWidth,
                minTouchTarget = minTouchTarget,
                onToggle = {
                    LinkpointHaptics.performToggle(view, videoState.isMuted, hapticsEnabled)
                    onToggleMute()
                    LinkpointUiAudio.performToggle(performUiAudio, videoState.isMuted)
                },
                modifier = Modifier.testTag("parcel_video_bar_mute"),
            )
        }
        if (onPopOut != null) {
            ParcelAudioBarActionButton(
                icon = LinkpointIcons.Action.OpenExternal,
                contentDescriptionText = popOutCd,
                stateDescriptionText = popOutCd,
                enabled = videoState.url.isNotBlank(),
                emphasized = false,
                isError = false,
                borderWidth = ruleWidth,
                minTouchTarget = minTouchTarget,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                    onPopOut()
                },
                modifier = Modifier.testTag("parcel_video_bar_pop_out"),
            )
        }
    }
}
