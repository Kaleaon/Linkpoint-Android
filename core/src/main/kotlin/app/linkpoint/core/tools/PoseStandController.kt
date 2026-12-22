package app.linkpoint.core.tools

import app.linkpoint.core.net.Messages
import java.util.UUID

/**
 * Curated neutral fitting stances modeled on Firestorm Viewer's `posestand.xml`.
 *
 * All stances are dispatched client-side via `AgentAnimation` (or local preview when offline),
 * requiring zero parcel rez permissions and never rezzing in-world prim objects.
 */
enum class PoseStandStance(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val firestormKey: String,
    val animationId: UUID,
) {
    T_POSE(
        id = "t_pose",
        displayName = "T-Pose",
        shortLabel = "T-Pose",
        firestormKey = "PS_T_Pose",
        animationId = UUID.fromString("3481ccd5-cc6c-65ca-c466-dc9df1bf3944"),
    ),
    ARMS_DOWNWARD(
        id = "arms_downward",
        displayName = "Arms Downward",
        shortLabel = "Arms Down",
        firestormKey = "PS_Arms_downward_Legs_apart",
        animationId = UUID.fromString("e14fee5f-3735-a236-2e26-94f92f366d81"),
    ),
    ARMS_FORWARD(
        id = "arms_forward",
        displayName = "Arms Forward",
        shortLabel = "Arms Forward",
        firestormKey = "PS_Arms_forward_Legs_apart",
        animationId = UUID.fromString("cff5559e-c915-0b5e-d587-f789b5cc299a"),
    ),
    ARMS_STRAIGHT(
        id = "arms_straight",
        displayName = "Arms Straight",
        shortLabel = "Arms Straight",
        firestormKey = "PS_Arms_straight_Legs_apart",
        animationId = UUID.fromString("b2f312aa-2c1e-27b8-50fe-a0fa4ff3df4e"),
    ),
    ARMS_UPWARD(
        id = "arms_upward",
        displayName = "Arms Upward",
        shortLabel = "Arms Up",
        firestormKey = "PS_Arms_upward_Legs_apart",
        animationId = UUID.fromString("2cfeed25-04f9-caff-f3d2-776cddea5771"),
    ),
    NEUTRAL_STAND(
        id = "neutral_stand",
        displayName = "Neutral Stand",
        shortLabel = "Stand",
        firestormKey = "PS_Arms_Down_Legs_together",
        animationId = UUID.fromString("0b4ee516-5dfd-ef4b-4ab6-300bb44cb045"),
    ),
    NEUTRAL_SIT(
        id = "neutral_sit",
        displayName = "Neutral Sit",
        shortLabel = "Sit",
        firestormKey = "PS_Arms_down_sitting",
        animationId = UUID.fromString("b23c52ef-0b15-11f2-852d-8fbd33417847"),
    ),
    ;

    companion object {
        private val byId = entries.associateBy { it.id }

        fun fromId(id: String?): PoseStandStance = id?.let { byId[it] } ?: T_POSE
    }
}

/** Immutable snapshot of the built-in client-side Pose Stand state machine. */
data class PoseStandState(
    val active: Boolean = false,
    val selectedStance: PoseStandStance = PoseStandStance.T_POSE,
    val rememberedAoEnabled: Boolean? = null,
    val aoPausedByStand: Boolean = false,
    val autoStandOnShapeStudio: Boolean = false,
    val autoStandActivated: Boolean = false,
    /** Stance shown as offline local preview (no packets sent); null when connected or inactive. */
    val localPreviewStance: PoseStandStance? = null,
)

/**
 * Pure side-effect description returned by [PoseStandController] transitions so callers
 * (`ViewerHost` or unit tests) can dispatch `AgentAnimation`, AO toggling, and local preview
 * updates deterministically.
 */
data class PoseStandTransition(
    val state: PoseStandState,
    val animationUpdates: List<Pair<UUID, Boolean>> = emptyList(),
    val aoEnabledChange: Boolean? = null,
    val localPreviewAnimationId: UUID? = null,
    val clearLocalPreview: Boolean = false,
)

/**
 * Pure-Kotlin state machine for Linkpoint's built-in client-side Pose Stand.
 *
 * Tracks active status, selected neutral stance, remembered pre-stand client AO state, and
 * optional Auto-Stand on Body Shape Studio open/close. Produces minimal `AgentAnimation`
 * `(assetId, start)` diffs when connected and local-only preview transitions when offline.
 */
class PoseStandController(
    initialStance: PoseStandStance = PoseStandStance.T_POSE,
    initialAutoStand: Boolean = false,
) {
    private var currentState = PoseStandState(
        selectedStance = initialStance,
        autoStandOnShapeStudio = initialAutoStand,
    )

    val state: PoseStandState
        get() = currentState

    /**
     * Activate the Pose Stand with [stance] (defaults to currently selected stance).
     *
     * When transitioning from inactive to active:
     * - Snapshots [currentAoEnabled] and requests pausing client-side AO if it was enabled.
     * - When [connected], stops active non-stand animations and starts [stance.animationId].
     * - When offline (`!connected`), emits zero `AgentAnimation` updates and applies
     *   [stance.animationId] as a local preview animation instead.
     */
    fun activate(
        stance: PoseStandStance = currentState.selectedStance,
        currentAoEnabled: Boolean,
        activeAvatarAnimations: List<UUID> = emptyList(),
        connected: Boolean = true,
        triggeredByAutoStand: Boolean = false,
    ): PoseStandTransition {
        if (currentState.active) {
            if (currentState.selectedStance == stance) {
                return PoseStandTransition(state = currentState)
            }
            return selectStance(stance = stance, connected = connected)
        }

        val shouldPauseAo = currentAoEnabled
        val nextState = currentState.copy(
            active = true,
            selectedStance = stance,
            rememberedAoEnabled = currentAoEnabled,
            aoPausedByStand = shouldPauseAo,
            autoStandActivated = triggeredByAutoStand,
            localPreviewStance = if (!connected) stance else null,
        )
        currentState = nextState

        val updates = if (connected) {
            buildList {
                for (animId in activeAvatarAnimations.distinct()) {
                    if (animId != Messages.NULL_UUID && animId != stance.animationId) {
                        add(animId to false)
                    }
                }
                add(stance.animationId to true)
            }
        } else {
            emptyList()
        }

        return PoseStandTransition(
            state = nextState,
            animationUpdates = updates,
            aoEnabledChange = if (shouldPauseAo) false else null,
            localPreviewAnimationId = if (!connected) stance.animationId else null,
            clearLocalPreview = connected,
        )
    }

    /**
     * Deactivate the Pose Stand, stopping the active stance animation (when [connected] and
     * [sendStopPacket]) and restoring the remembered client AO enabled state if Pose Stand
     * paused it.
     */
    fun deactivate(
        connected: Boolean = true,
        sendStopPacket: Boolean = connected,
    ): PoseStandTransition {
        if (!currentState.active) {
            return PoseStandTransition(state = currentState)
        }
        val previousStance = currentState.selectedStance
        val shouldRestoreAo = currentState.aoPausedByStand && currentState.rememberedAoEnabled == true
        val nextState = currentState.copy(
            active = false,
            rememberedAoEnabled = null,
            aoPausedByStand = false,
            autoStandActivated = false,
            localPreviewStance = null,
        )
        currentState = nextState

        val updates = if (connected && sendStopPacket) {
            listOf(previousStance.animationId to false)
        } else {
            emptyList()
        }

        return PoseStandTransition(
            state = nextState,
            animationUpdates = updates,
            aoEnabledChange = if (shouldRestoreAo) true else null,
            clearLocalPreview = true,
        )
    }

    /**
     * Switch the selected stance. When Pose Stand is active, stops the prior stance and starts
     * the new stance cleanly (or swaps the local preview animation when offline).
     */
    fun selectStance(
        stance: PoseStandStance,
        connected: Boolean = true,
    ): PoseStandTransition {
        val previous = currentState.selectedStance
        val previousPreviewStance = currentState.localPreviewStance
        val nextState = currentState.copy(
            selectedStance = stance,
            localPreviewStance = when {
                connected -> null
                currentState.active -> stance
                else -> currentState.localPreviewStance
            },
        )
        currentState = nextState

        if (!nextState.active || previous == stance) {
            return PoseStandTransition(
                state = nextState,
                clearLocalPreview = connected && previousPreviewStance != null,
            )
        }

        val updates = if (connected) {
            listOf(
                previous.animationId to false,
                stance.animationId to true,
            )
        } else {
            emptyList()
        }

        return PoseStandTransition(
            state = nextState,
            animationUpdates = updates,
            localPreviewAnimationId = if (!connected) stance.animationId else null,
            clearLocalPreview = connected && previousPreviewStance != null,
        )
    }

    /** Update the Auto-Stand on Body Shape Studio open preference. */
    fun setAutoStand(enabled: Boolean): PoseStandTransition {
        if (currentState.autoStandOnShapeStudio == enabled) {
            return PoseStandTransition(state = currentState)
        }
        val nextState = currentState.copy(autoStandOnShapeStudio = enabled)
        currentState = nextState
        return PoseStandTransition(state = nextState)
    }

    /**
     * Called when Body Shape Studio opens. If Auto-Stand is enabled and Pose Stand is inactive,
     * activates Pose Stand and marks it as auto-activated so closing Body Shape Studio releases it.
     */
    fun onBodyShapeStudioOpened(
        currentAoEnabled: Boolean,
        activeAvatarAnimations: List<UUID> = emptyList(),
        connected: Boolean = true,
    ): PoseStandTransition {
        if (!currentState.autoStandOnShapeStudio || currentState.active) {
            return PoseStandTransition(state = currentState)
        }
        return activate(
            stance = currentState.selectedStance,
            currentAoEnabled = currentAoEnabled,
            activeAvatarAnimations = activeAvatarAnimations,
            connected = connected,
            triggeredByAutoStand = true,
        )
    }

    /**
     * Called when Body Shape Studio closes. Releases Pose Stand only if it was activated via
     * Auto-Stand on open, leaving manually toggled Pose Stands untouched.
     */
    fun onBodyShapeStudioClosed(connected: Boolean = true): PoseStandTransition {
        if (!currentState.active || !currentState.autoStandActivated) {
            return PoseStandTransition(state = currentState)
        }
        return deactivate(connected = connected, sendStopPacket = connected)
    }

    /**
     * Called on teleport / region change. Stops the active Pose Stand animation and restores
     * the prior client AO enabled state.
     */
    fun onRegionChanged(connected: Boolean = true): PoseStandTransition = deactivate(connected = connected, sendStopPacket = connected)

    /**
     * Called on disconnect. Clears active Pose Stand state and local preview without sending
     * packets to a disconnected simulator, and restores the prior client AO enabled state.
     */
    fun onDisconnected(): PoseStandTransition = deactivate(connected = false, sendStopPacket = false)

    /**
     * Called when the resident manually changes the client AO toggle.
     * While Pose Stand is inactive, this is a no-op (manual AO changes persist normally in `AoProfile`).
     * While Pose Stand is active, clearing the remembered AO snapshot ensures deactivating Pose Stand
     * will not overwrite the resident's explicit manual AO choice.
     */
    fun onManualAoChanged(enabled: Boolean): PoseStandTransition {
        if (!currentState.active) {
            return PoseStandTransition(state = currentState)
        }
        val nextState = currentState.copy(
            rememberedAoEnabled = enabled,
            aoPausedByStand = false,
        )
        currentState = nextState
        return PoseStandTransition(state = nextState)
    }
}
