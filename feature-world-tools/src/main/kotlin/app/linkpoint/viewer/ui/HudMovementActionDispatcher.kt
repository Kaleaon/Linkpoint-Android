package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost

/**
 * Unified movement and posture gating state shared by Bottom, Left, and Right HUD toolbar docks.
 */
data class HudMovementActionState(
    val isConnected: Boolean = false,
    val isSeated: Boolean = false,
    val isGroundSitting: Boolean = false,
    val isFlying: Boolean = false,
    val isLocomotionFlying: Boolean = false,
    val isFalling: Boolean = false,
    val isJumping: Boolean = false,
    val parcelAllowsFly: Boolean = true,
    val rlvaCanFly: Boolean = true,
    val rlvaCanSitGround: Boolean = true,
    val rlvaCanUnsit: Boolean = true,
    val postureExpanded: Boolean = false,
) {
    val sitEnabled: Boolean
        get() = isSitChipEnabled(
            isConnected = isConnected,
            isSeated = isSeated,
            rlvaCanSitGround = rlvaCanSitGround,
            rlvaCanUnsit = rlvaCanUnsit,
            isFlying = isFlying || isLocomotionFlying,
            isFalling = isFalling,
            isJumping = isJumping,
        )

    val sitRlvaLocked: Boolean
        get() = isSitChipRlvaLocked(
            isSeated = isSeated,
            rlvaCanSitGround = rlvaCanSitGround,
            rlvaCanUnsit = rlvaCanUnsit,
        )

    val flyVisible: Boolean
        get() = !isSeated

    val flyEnabled: Boolean
        get() = !isSeated && isFlyChipEnabled(
            isConnected = isConnected,
            isFlying = isFlying,
            rlvaCanFly = rlvaCanFly,
        )

    val flyRlvaLocked: Boolean
        get() = isFlyChipRlvaLocked(
            isFlying = isFlying,
            rlvaCanFly = rlvaCanFly,
        )

    val postureEnabled: Boolean
        get() = !isSeated && !isFlying
}

/**
 * Unified movement action dispatcher for `CORE_POSTURE`, `CORE_SIT`, and `CORE_FLY` across all
 * HUD docks (bottom action cluster and left/right toolbar dock rails).
 */
class HudMovementActionDispatcher(
    private val stateProvider: () -> HudMovementActionState,
    private val onSetPostureExpanded: (Boolean) -> Unit,
    private val onSitOnGround: () -> Boolean,
    private val onStandUp: () -> Boolean,
    private val onSetFlying: (Boolean) -> Unit,
    private val currentIsFlying: () -> Boolean,
    private val onPostureHaptic: () -> Unit = {},
    private val onFlyToggleHaptic: (Boolean) -> Unit = {},
    private val onCancelVerticalStep: () -> Unit = {},
) {
    fun togglePosture(): Boolean {
        val state = stateProvider()
        if (!state.postureEnabled) return false
        onPostureHaptic()
        onSetPostureExpanded(!state.postureExpanded)
        return true
    }

    fun toggleSit(): Boolean {
        val state = stateProvider()
        if (!state.sitEnabled || state.sitRlvaLocked) return false
        return if (state.isSeated) {
            onStandUp()
        } else {
            onSitOnGround()
        }
    }

    fun toggleFly(): Boolean {
        val state = stateProvider()
        if (state.isSeated || !state.flyEnabled || state.flyRlvaLocked) return false
        val nextFly = !currentIsFlying()
        onSetFlying(nextFly)
        if (currentIsFlying() == nextFly) {
            onFlyToggleHaptic(nextFly)
            if (!nextFly) {
                onCancelVerticalStep()
            }
            return true
        }
        return false
    }
}

/**
 * Creates a [HudMovementActionDispatcher] backed by [ViewerHost.session].
 */
fun createHudMovementActionDispatcher(
    host: ViewerHost,
    stateProvider: () -> HudMovementActionState,
    onSetPostureExpanded: (Boolean) -> Unit,
    onCancelVerticalStep: () -> Unit,
    onPostureHaptic: () -> Unit = {},
    onFlyToggleHaptic: (Boolean) -> Unit = {},
): HudMovementActionDispatcher = HudMovementActionDispatcher(
    stateProvider = stateProvider,
    onSetPostureExpanded = onSetPostureExpanded,
    onSitOnGround = {
        if (host.session.state.value == ConnectionState.CONNECTED) {
            host.session.sitOnGround()
        } else {
            false
        }
    },
    onStandUp = {
        if (host.session.state.value == ConnectionState.CONNECTED) {
            host.session.standUp()
        } else {
            false
        }
    },
    onSetFlying = { nextFly ->
        if (host.session.state.value == ConnectionState.CONNECTED) {
            host.session.setFlying(nextFly)
        }
    },
    currentIsFlying = { host.session.isFlying.value },
    onPostureHaptic = onPostureHaptic,
    onFlyToggleHaptic = onFlyToggleHaptic,
    onCancelVerticalStep = onCancelVerticalStep,
)
