package app.linkpoint.viewer.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.runtime.Immutable

/**
 * Immutable resolved motion tokens derived from the active [LayoutPack.motionProfile],
 * [UiEffectsState], and live reduced-motion state.
 *
 * Pure and JVM-testable with zero Android framework dependencies.
 */
@Immutable
data class ResolvedMotionTokens(
    val requestedProfile: MotionProfile,
    val effectiveProfile: MotionProfile,
    val isExpressiveActive: Boolean,
    val isMotionCollapsed: Boolean,
    val settleDurationMs: Int,
    val pressDurationMs: Int,
    val reflowDurationMs: Int,
    val toggleSlideDurationMs: Int,
    val overlayDurationMs: Int,
    val isSpringSettle: Boolean,
    val settleEasing: Easing,
    val pressEasing: Easing,
    val reflowEasing: Easing,
    val toggleSlideEasing: Easing,
    val overlayEasing: Easing,
    val springDampingRatio: Float,
    val springStiffness: Float,
) {
    /** Returns a collapsed zero-duration copy of these tokens for reduced-motion or power-suspended states. */
    fun collapsed(): ResolvedMotionTokens = if (isMotionCollapsed) {
        this
    } else {
        MotionResolver.collapsedFor(requestedProfile)
    }

    /** Primary settle animation spec (sheets, drawers, banners, predictive-back recovery). */
    fun <T> settleSpec(): FiniteAnimationSpec<T> = when {
        isMotionCollapsed -> snap()

        isSpringSettle -> spring(
            dampingRatio = springDampingRatio,
            stiffness = springStiffness,
        )

        else -> tween(
            durationMillis = settleDurationMs,
            easing = settleEasing,
        )
    }

    /** Fast tactile press / micro-interaction animation spec. */
    fun <T> pressSpec(): FiniteAnimationSpec<T> = if (isMotionCollapsed) {
        snap()
    } else {
        tween(
            durationMillis = pressDurationMs,
            easing = pressEasing,
        )
    }

    /** Layout reflow / expand-collapse animation spec. */
    fun <T> reflowSpec(): FiniteAnimationSpec<T> = when {
        isMotionCollapsed -> snap()

        isSpringSettle -> spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = springStiffness,
        )

        else -> tween(
            durationMillis = reflowDurationMs,
            easing = reflowEasing,
        )
    }

    /** Toggle, chevron rotation, and sliding indicator animation spec. */
    fun <T> toggleSlideSpec(): FiniteAnimationSpec<T> = when {
        isMotionCollapsed -> snap()

        isSpringSettle -> spring(
            dampingRatio = springDampingRatio,
            stiffness = Spring.StiffnessMedium,
        )

        else -> tween(
            durationMillis = toggleSlideDurationMs,
            easing = toggleSlideEasing,
        )
    }

    /** Modal overlay (dialog, bottom sheet, scrim) transition animation spec. */
    fun <T> overlaySpec(): FiniteAnimationSpec<T> = if (isMotionCollapsed) {
        snap()
    } else {
        tween(
            durationMillis = overlayDurationMs,
            easing = overlayEasing,
        )
    }

    /** Fade-in animation spec scaled to the active motion profile. */
    fun fadeInSpec(): FiniteAnimationSpec<Float> = if (isMotionCollapsed) {
        snap()
    } else {
        tween(
            durationMillis = reflowDurationMs,
            easing = reflowEasing,
        )
    }

    /** Fade-out animation spec scaled to the active motion profile. */
    fun fadeOutSpec(): FiniteAnimationSpec<Float> = if (isMotionCollapsed) {
        snap()
    } else {
        tween(
            durationMillis = toggleSlideDurationMs,
            easing = toggleSlideEasing,
        )
    }

    /** Standard vertical expand + fade enter transition for dropdowns and collapsible panels. */
    fun expandEnterTransition(): EnterTransition = if (isMotionCollapsed) {
        EnterTransition.None
    } else {
        fadeIn(animationSpec = fadeInSpec()) + expandVertically(animationSpec = reflowSpec())
    }

    /** Standard vertical shrink + fade exit transition for dropdowns and collapsible panels. */
    fun shrinkExitTransition(): ExitTransition = if (isMotionCollapsed) {
        ExitTransition.None
    } else {
        fadeOut(animationSpec = fadeOutSpec()) + shrinkVertically(animationSpec = toggleSlideSpec())
    }

    /** Top-anchored banner/sheet enter transition using profile settle physics. */
    fun bannerEnterTransition(): EnterTransition = if (isMotionCollapsed) {
        EnterTransition.None
    } else {
        slideInVertically(
            animationSpec = settleSpec(),
            initialOffsetY = { fullHeight -> -fullHeight },
        ) + fadeIn(animationSpec = fadeInSpec())
    }

    /** Top-anchored banner/sheet exit transition. */
    fun bannerExitTransition(): ExitTransition = if (isMotionCollapsed) {
        ExitTransition.None
    } else {
        fadeOut(
            animationSpec = tween(
                durationMillis = settleDurationMs,
                easing = settleEasing,
            ),
        )
    }
}

/**
 * Pure, JVM-testable motion token resolver mapping [MotionProfile] to canonical timing
 * and spring curves generated from `linkpoint-design/docs/motion-contracts.v1.json`
 * ([CanonicalMotionTokens]) while honoring reduced-motion, power/thermal suspension,
 * and hardware tier policies.
 */
object MotionResolver {
    /** Canonical ease-out curve from `docs/motion-contracts.v1.json` (`STANDARD.curves.settle`). */
    val STANDARD_SETTLE_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.STANDARD_SETTLE_CURVE_A,
        CanonicalMotionTokens.STANDARD_SETTLE_CURVE_B,
        CanonicalMotionTokens.STANDARD_SETTLE_CURVE_C,
        CanonicalMotionTokens.STANDARD_SETTLE_CURVE_D,
    )

    val STANDARD_PRESS_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.STANDARD_PRESS_CURVE_A,
        CanonicalMotionTokens.STANDARD_PRESS_CURVE_B,
        CanonicalMotionTokens.STANDARD_PRESS_CURVE_C,
        CanonicalMotionTokens.STANDARD_PRESS_CURVE_D,
    )

    val STANDARD_REFLOW_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.STANDARD_REFLOW_CURVE_A,
        CanonicalMotionTokens.STANDARD_REFLOW_CURVE_B,
        CanonicalMotionTokens.STANDARD_REFLOW_CURVE_C,
        CanonicalMotionTokens.STANDARD_REFLOW_CURVE_D,
    )

    val STANDARD_TOGGLE_SLIDE_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_CURVE_A,
        CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_CURVE_B,
        CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_CURVE_C,
        CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_CURVE_D,
    )

    val STANDARD_OVERLAY_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.STANDARD_OVERLAY_CURVE_A,
        CanonicalMotionTokens.STANDARD_OVERLAY_CURVE_B,
        CanonicalMotionTokens.STANDARD_OVERLAY_CURVE_C,
        CanonicalMotionTokens.STANDARD_OVERLAY_CURVE_D,
    )

    /** Canonical expressive curves from `docs/motion-contracts.v1.json` (`EXPRESSIVE.curves.*`). */
    val EXPRESSIVE_SETTLE_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.EXPRESSIVE_SETTLE_CURVE_A,
        CanonicalMotionTokens.EXPRESSIVE_SETTLE_CURVE_B,
        CanonicalMotionTokens.EXPRESSIVE_SETTLE_CURVE_C,
        CanonicalMotionTokens.EXPRESSIVE_SETTLE_CURVE_D,
    )

    val EXPRESSIVE_PRESS_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.EXPRESSIVE_PRESS_CURVE_A,
        CanonicalMotionTokens.EXPRESSIVE_PRESS_CURVE_B,
        CanonicalMotionTokens.EXPRESSIVE_PRESS_CURVE_C,
        CanonicalMotionTokens.EXPRESSIVE_PRESS_CURVE_D,
    )

    val EXPRESSIVE_REFLOW_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.EXPRESSIVE_REFLOW_CURVE_A,
        CanonicalMotionTokens.EXPRESSIVE_REFLOW_CURVE_B,
        CanonicalMotionTokens.EXPRESSIVE_REFLOW_CURVE_C,
        CanonicalMotionTokens.EXPRESSIVE_REFLOW_CURVE_D,
    )

    val EXPRESSIVE_TOGGLE_SLIDE_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_CURVE_A,
        CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_CURVE_B,
        CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_CURVE_C,
        CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_CURVE_D,
    )

    val EXPRESSIVE_OVERLAY_EASING: Easing = CubicBezierEasing(
        CanonicalMotionTokens.EXPRESSIVE_OVERLAY_CURVE_A,
        CanonicalMotionTokens.EXPRESSIVE_OVERLAY_CURVE_B,
        CanonicalMotionTokens.EXPRESSIVE_OVERLAY_CURVE_C,
        CanonicalMotionTokens.EXPRESSIVE_OVERLAY_CURVE_D,
    )

    // Canonical STANDARD profile durations (sourced from CanonicalMotionTokens)
    const val STANDARD_SETTLE_DURATION_MS: Int = CanonicalMotionTokens.STANDARD_SETTLE_DURATION_MS
    const val STANDARD_PRESS_DURATION_MS: Int = CanonicalMotionTokens.STANDARD_PRESS_DURATION_MS
    const val STANDARD_REFLOW_DURATION_MS: Int = CanonicalMotionTokens.STANDARD_REFLOW_DURATION_MS
    const val STANDARD_TOGGLE_SLIDE_DURATION_MS: Int = CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_DURATION_MS
    const val STANDARD_OVERLAY_DURATION_MS: Int = CanonicalMotionTokens.STANDARD_OVERLAY_DURATION_MS

    // Canonical EXPRESSIVE profile durations and spring constants (sourced from CanonicalMotionTokens)
    const val EXPRESSIVE_SETTLE_DURATION_MS: Int = CanonicalMotionTokens.EXPRESSIVE_SETTLE_DURATION_MS
    const val EXPRESSIVE_PRESS_DURATION_MS: Int = CanonicalMotionTokens.EXPRESSIVE_PRESS_DURATION_MS
    const val EXPRESSIVE_REFLOW_DURATION_MS: Int = CanonicalMotionTokens.EXPRESSIVE_REFLOW_DURATION_MS
    const val EXPRESSIVE_TOGGLE_SLIDE_DURATION_MS: Int = CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_DURATION_MS
    const val EXPRESSIVE_OVERLAY_DURATION_MS: Int = CanonicalMotionTokens.EXPRESSIVE_OVERLAY_DURATION_MS
    const val EXPRESSIVE_SPRING_DAMPING_RATIO: Float = CanonicalMotionTokens.EXPRESSIVE_SPRING_DAMPING_RATIO
    const val EXPRESSIVE_SPRING_STIFFNESS: Float = CanonicalMotionTokens.EXPRESSIVE_SPRING_STIFFNESS

    /** Default fallback [ResolvedMotionTokens] for [LocalLinkpointMotion] outside [LinkpointTheme]. */
    fun default(): ResolvedMotionTokens = resolve(MotionProfile.STANDARD)

    /** Returns zero-duration collapsed motion tokens for the given requested profile. */
    fun collapsedFor(motionProfile: MotionProfile): ResolvedMotionTokens = ResolvedMotionTokens(
        requestedProfile = motionProfile,
        effectiveProfile = MotionProfile.REDUCED,
        isExpressiveActive = false,
        isMotionCollapsed = true,
        settleDurationMs = CanonicalMotionTokens.REDUCED_SETTLE_DURATION_MS,
        pressDurationMs = CanonicalMotionTokens.REDUCED_PRESS_DURATION_MS,
        reflowDurationMs = CanonicalMotionTokens.REDUCED_REFLOW_DURATION_MS,
        toggleSlideDurationMs = CanonicalMotionTokens.REDUCED_TOGGLE_SLIDE_DURATION_MS,
        overlayDurationMs = CanonicalMotionTokens.REDUCED_OVERLAY_DURATION_MS,
        isSpringSettle = CanonicalMotionTokens.REDUCED_SPRING_ENABLED,
        settleEasing = STANDARD_SETTLE_EASING,
        pressEasing = STANDARD_PRESS_EASING,
        reflowEasing = STANDARD_REFLOW_EASING,
        toggleSlideEasing = STANDARD_TOGGLE_SLIDE_EASING,
        overlayEasing = STANDARD_OVERLAY_EASING,
        springDampingRatio = CanonicalMotionTokens.REDUCED_SPRING_DAMPING_RATIO,
        springStiffness = CanonicalMotionTokens.REDUCED_SPRING_STIFFNESS,
    )

    /**
     * Resolves [ResolvedMotionTokens] from a [LayoutPack]'s [MotionProfile], reduced-motion state,
     * power/thermal suspension, and whether expressive physics are permitted by device policy.
     */
    fun resolve(
        motionProfile: MotionProfile,
        reducedMotion: Boolean = false,
        powerOrThermalSuspended: Boolean = false,
        expressiveAllowed: Boolean = true,
    ): ResolvedMotionTokens {
        if (reducedMotion || powerOrThermalSuspended || motionProfile == MotionProfile.REDUCED) {
            return collapsedFor(motionProfile)
        }
        val expressiveActive = motionProfile == MotionProfile.EXPRESSIVE && expressiveAllowed
        return if (expressiveActive) {
            ResolvedMotionTokens(
                requestedProfile = motionProfile,
                effectiveProfile = MotionProfile.EXPRESSIVE,
                isExpressiveActive = true,
                isMotionCollapsed = false,
                settleDurationMs = EXPRESSIVE_SETTLE_DURATION_MS,
                pressDurationMs = EXPRESSIVE_PRESS_DURATION_MS,
                reflowDurationMs = EXPRESSIVE_REFLOW_DURATION_MS,
                toggleSlideDurationMs = EXPRESSIVE_TOGGLE_SLIDE_DURATION_MS,
                overlayDurationMs = EXPRESSIVE_OVERLAY_DURATION_MS,
                isSpringSettle = CanonicalMotionTokens.EXPRESSIVE_SPRING_ENABLED,
                settleEasing = EXPRESSIVE_SETTLE_EASING,
                pressEasing = EXPRESSIVE_PRESS_EASING,
                reflowEasing = EXPRESSIVE_REFLOW_EASING,
                toggleSlideEasing = EXPRESSIVE_TOGGLE_SLIDE_EASING,
                overlayEasing = EXPRESSIVE_OVERLAY_EASING,
                springDampingRatio = EXPRESSIVE_SPRING_DAMPING_RATIO,
                springStiffness = EXPRESSIVE_SPRING_STIFFNESS,
            )
        } else {
            ResolvedMotionTokens(
                requestedProfile = motionProfile,
                effectiveProfile = MotionProfile.STANDARD,
                isExpressiveActive = false,
                isMotionCollapsed = false,
                settleDurationMs = STANDARD_SETTLE_DURATION_MS,
                pressDurationMs = STANDARD_PRESS_DURATION_MS,
                reflowDurationMs = STANDARD_REFLOW_DURATION_MS,
                toggleSlideDurationMs = STANDARD_TOGGLE_SLIDE_DURATION_MS,
                overlayDurationMs = STANDARD_OVERLAY_DURATION_MS,
                isSpringSettle = CanonicalMotionTokens.STANDARD_SPRING_ENABLED,
                settleEasing = STANDARD_SETTLE_EASING,
                pressEasing = STANDARD_PRESS_EASING,
                reflowEasing = STANDARD_REFLOW_EASING,
                toggleSlideEasing = STANDARD_TOGGLE_SLIDE_EASING,
                overlayEasing = STANDARD_OVERLAY_EASING,
                springDampingRatio = CanonicalMotionTokens.STANDARD_SPRING_DAMPING_RATIO,
                springStiffness = CanonicalMotionTokens.STANDARD_SPRING_STIFFNESS,
            )
        }
    }

    /** Convenience overload resolving directly from a [LayoutPack] and optional [UiEffectsState]. */
    fun resolve(
        layout: LayoutPack,
        uiEffectsState: UiEffectsState? = null,
        reducedMotion: Boolean = false,
    ): ResolvedMotionTokens {
        val suspended = uiEffectsState?.powerOrThermalSuspended ?: false
        val expressiveAllowed = if (uiEffectsState != null) {
            uiEffectsState.decorativeAnimationsEnabled && !suspended && !reducedMotion
        } else {
            !reducedMotion
        }
        return resolve(
            motionProfile = layout.motionProfile,
            reducedMotion = reducedMotion,
            powerOrThermalSuspended = suspended,
            expressiveAllowed = expressiveAllowed,
        )
    }
}
