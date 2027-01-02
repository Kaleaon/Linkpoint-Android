package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.ActionWheelEvent
import app.linkpoint.viewer.input.ActionWheelState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.world.WorldRenderEngine
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Maximum items displayed in a single gamepad action wheel ring. */
internal const val ACTION_WHEEL_MAX_SLICES: Int = 8

/** Target dispatched when a gamepad Action Wheel slice is confirmed. */
internal sealed interface ActionWheelSliceTarget {
    data class OpenCategory(val category: ActionWheelCategory) : ActionWheelSliceTarget
    data class PlayGesture(val gesture: ActiveGesture) : ActionWheelSliceTarget
    data class WearOutfit(val folderId: UUID, val name: String) : ActionWheelSliceTarget
    data class ApplyCameraBookmark(val bookmark: CameraBookmark) : ActionWheelSliceTarget
    data class SnapCameraPreset(val preset: CameraSnapPreset) : ActionWheelSliceTarget
    data object ResetCamera : ActionWheelSliceTarget
    data class TeleportLandmark(val assetId: UUID, val name: String) : ActionWheelSliceTarget
    data object TeleportHome : ActionWheelSliceTarget
    data class ToggleTool(val tool: ActiveWorldTool) : ActionWheelSliceTarget
    data object ToggleVoiceMic : ActionWheelSliceTarget
    data object OpenVoiceControls : ActionWheelSliceTarget
    data object ToggleSitStand : ActionWheelSliceTarget
    data object ToggleAudioMute : ActionWheelSliceTarget
    data object BackToTopLevel : ActionWheelSliceTarget
}

/** Visual and interactive specification for one slice of the gamepad Action Wheel. */
internal data class ActionWheelSliceSpec(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val rlvaBlocked: Boolean = false,
    val target: ActionWheelSliceTarget,
)

/** Snapshot of RLVa restriction flags relevant to Action Wheel categories and actions. */
internal data class ActionWheelRlvaPolicy(
    val gesturesBlocked: Boolean = false,
    val outfitsBlocked: Boolean = false,
    val landmarksBlocked: Boolean = false,
    val sitBlocked: Boolean = false,
    val unsitBlocked: Boolean = false,
)

internal fun resolveActionWheelRlvaPolicy(
    rlvaEnabled: Boolean,
    session: ViewerSession,
): ActionWheelRlvaPolicy {
    if (!rlvaEnabled) return ActionWheelRlvaPolicy()
    val rlva = session.rlva
    return ActionWheelRlvaPolicy(
        gesturesBlocked = !rlva.canSendGesture(),
        outfitsBlocked = !rlva.canOpenInventory(),
        landmarksBlocked = !rlva.canTeleportLandmark(),
        sitBlocked = !rlva.canSit() && !rlva.canSitGround(),
        unsitBlocked = !rlva.canUnsit(),
    )
}

/** Localized strings bundle for pure slice resolution (also used directly in unit/Robolectric tests). */
internal data class ActionWheelStrings(
    val title: String,
    val backLabel: String,
    val cancelLabel: String,
    val rlvaLockedLabel: String,
    val categoryLabels: Map<ActionWheelCategory, String>,
    val sitLabel: String,
    val standLabel: String,
    val muteAudioLabel: String,
    val unmuteAudioLabel: String,
    val muteMicLabel: String,
    val unmuteMicLabel: String,
    val voicePanelLabel: String,
    val openAllTemplate: String,
    val cameraDefaultLabel: String,
    val cameraRearLabel: String,
    val cameraFrontLabel: String,
    val cameraLeftLabel: String,
    val cameraRightLabel: String,
    val teleportHomeLabel: String,
    val toolPhototoolsLabel: String,
    val toolQuickPrefsLabel: String,
    val toolBuildLabel: String,
    val toolAoLabel: String,
    val toolGesturesLabel: String,
    val toolOutfitsLabel: String,
    val toolPlacesLabel: String,
    val toolToolsLabel: String,
)

@Composable
internal fun rememberActionWheelStrings(): ActionWheelStrings = ActionWheelStrings(
    title = stringResource(R.string.world_action_wheel_title),
    backLabel = stringResource(R.string.world_action_wheel_back),
    cancelLabel = stringResource(R.string.world_action_wheel_cancel),
    rlvaLockedLabel = stringResource(R.string.world_action_wheel_slice_rlva_locked),
    categoryLabels = mapOf(
        ActionWheelCategory.GESTURES to stringResource(R.string.world_action_wheel_category_gestures),
        ActionWheelCategory.OUTFITS to stringResource(R.string.world_action_wheel_category_outfits),
        ActionWheelCategory.CAMERA_PRESETS to stringResource(R.string.world_action_wheel_category_camera_presets),
        ActionWheelCategory.LANDMARKS to stringResource(R.string.world_action_wheel_category_landmarks),
        ActionWheelCategory.QUICK_TOOLS to stringResource(R.string.world_action_wheel_category_quick_tools),
        ActionWheelCategory.VOICE to stringResource(R.string.world_action_wheel_category_voice),
        ActionWheelCategory.SIT_STAND to stringResource(R.string.world_action_wheel_category_sit_stand),
        ActionWheelCategory.AUDIO_MUTE to stringResource(R.string.world_action_wheel_category_audio_mute),
    ),
    sitLabel = stringResource(R.string.world_action_wheel_slice_sit),
    standLabel = stringResource(R.string.world_action_wheel_slice_stand),
    muteAudioLabel = stringResource(R.string.world_action_wheel_slice_mute_audio),
    unmuteAudioLabel = stringResource(R.string.world_action_wheel_slice_unmute_audio),
    muteMicLabel = stringResource(R.string.world_action_wheel_slice_mute_mic),
    unmuteMicLabel = stringResource(R.string.world_action_wheel_slice_unmute_mic),
    voicePanelLabel = stringResource(R.string.world_action_wheel_slice_voice_controls),
    openAllTemplate = stringResource(R.string.world_action_wheel_slice_open_all),
    cameraDefaultLabel = stringResource(R.string.world_action_wheel_camera_default),
    cameraRearLabel = stringResource(R.string.world_action_wheel_camera_rear),
    cameraFrontLabel = stringResource(R.string.world_action_wheel_camera_front),
    cameraLeftLabel = stringResource(R.string.world_action_wheel_camera_left),
    cameraRightLabel = stringResource(R.string.world_action_wheel_camera_right),
    teleportHomeLabel = stringResource(R.string.world_action_wheel_landmark_home),
    toolPhototoolsLabel = stringResource(R.string.world_action_wheel_tool_phototools),
    toolQuickPrefsLabel = stringResource(R.string.world_action_wheel_tool_quick_prefs),
    toolBuildLabel = stringResource(R.string.world_action_wheel_tool_build),
    toolAoLabel = stringResource(R.string.world_action_wheel_tool_ao),
    toolGesturesLabel = stringResource(R.string.world_action_wheel_tool_gestures),
    toolOutfitsLabel = stringResource(R.string.world_action_wheel_tool_outfits),
    toolPlacesLabel = stringResource(R.string.world_action_wheel_tool_places),
    toolToolsLabel = stringResource(R.string.world_action_wheel_tool_tools),
)

internal fun resolveActionWheelTopSlices(
    slots: List<ActionWheelCategory>,
    isSeated: Boolean,
    masterMuted: Boolean,
    micMuted: Boolean,
    rlva: ActionWheelRlvaPolicy,
    strings: ActionWheelStrings,
): List<ActionWheelSliceSpec> = ActionWheelCategory.normalizeSlots(slots).map { category ->
    val categoryLabel = strings.categoryLabels[category] ?: category.name
    when (category) {
        ActionWheelCategory.GESTURES -> ActionWheelSliceSpec(
            id = "top_gestures",
            label = categoryLabel,
            icon = if (rlva.gesturesBlocked) LinkpointIcons.System.Locked else LinkpointIcons.Avatar.GestureHand,
            enabled = !rlva.gesturesBlocked,
            rlvaBlocked = rlva.gesturesBlocked,
            target = ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.GESTURES),
        )

        ActionWheelCategory.OUTFITS -> ActionWheelSliceSpec(
            id = "top_outfits",
            label = categoryLabel,
            icon = if (rlva.outfitsBlocked) LinkpointIcons.System.Locked else LinkpointIcons.Avatar.Outfit,
            enabled = !rlva.outfitsBlocked,
            rlvaBlocked = rlva.outfitsBlocked,
            target = ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.OUTFITS),
        )

        ActionWheelCategory.CAMERA_PRESETS -> ActionWheelSliceSpec(
            id = "top_camera_presets",
            label = categoryLabel,
            icon = LinkpointIcons.Media.Camera,
            enabled = true,
            target = ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.CAMERA_PRESETS),
        )

        ActionWheelCategory.LANDMARKS -> ActionWheelSliceSpec(
            id = "top_landmarks",
            label = categoryLabel,
            icon = if (rlva.landmarksBlocked) LinkpointIcons.System.Locked else LinkpointIcons.World.LandmarkPin,
            enabled = !rlva.landmarksBlocked,
            rlvaBlocked = rlva.landmarksBlocked,
            target = ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.LANDMARKS),
        )

        ActionWheelCategory.QUICK_TOOLS -> ActionWheelSliceSpec(
            id = "top_quick_tools",
            label = categoryLabel,
            icon = LinkpointIcons.Action.BuildTools,
            enabled = true,
            target = ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.QUICK_TOOLS),
        )

        ActionWheelCategory.VOICE -> ActionWheelSliceSpec(
            id = "top_voice",
            label = categoryLabel,
            icon = if (micMuted) LinkpointIcons.Media.VoiceMicOff else LinkpointIcons.Media.VoiceMic,
            enabled = true,
            target = ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.VOICE),
        )

        ActionWheelCategory.SIT_STAND -> {
            val blocked = if (isSeated) rlva.unsitBlocked else rlva.sitBlocked
            ActionWheelSliceSpec(
                id = "top_sit_stand",
                label = if (isSeated) strings.standLabel else strings.sitLabel,
                icon = when {
                    blocked -> LinkpointIcons.System.Locked
                    isSeated -> LinkpointIcons.Avatar.Stand
                    else -> LinkpointIcons.Avatar.Sit
                },
                enabled = !blocked,
                rlvaBlocked = blocked,
                target = ActionWheelSliceTarget.ToggleSitStand,
            )
        }

        ActionWheelCategory.AUDIO_MUTE -> ActionWheelSliceSpec(
            id = "top_audio_mute",
            label = if (masterMuted) strings.unmuteAudioLabel else strings.muteAudioLabel,
            icon = if (masterMuted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
            enabled = true,
            target = ActionWheelSliceTarget.ToggleAudioMute,
        )
    }
}

internal fun resolveActionWheelSubSlices(
    category: ActionWheelCategory,
    gestures: List<ActiveGesture>,
    outfits: List<InventoryFolder>,
    cameraBookmarks: List<CameraBookmark>,
    landmarks: List<InventoryItem>,
    micMuted: Boolean,
    isSeated: Boolean,
    masterMuted: Boolean,
    rlva: ActionWheelRlvaPolicy,
    strings: ActionWheelStrings,
): List<ActionWheelSliceSpec> = when (category) {
    ActionWheelCategory.GESTURES -> buildList {
        gestures.take(ACTION_WHEEL_MAX_SLICES - 1).forEachIndexed { idx, gesture ->
            val name = gesture.name.ifBlank { gesture.trigger.ifBlank { "Gesture ${idx + 1}" } }
            add(
                ActionWheelSliceSpec(
                    id = "sub_gesture_${gesture.itemId}",
                    label = name,
                    icon = if (rlva.gesturesBlocked) LinkpointIcons.System.Locked else LinkpointIcons.Avatar.GestureHand,
                    enabled = !rlva.gesturesBlocked,
                    rlvaBlocked = rlva.gesturesBlocked,
                    target = ActionWheelSliceTarget.PlayGesture(gesture),
                ),
            )
        }
        val catLabel = strings.categoryLabels[ActionWheelCategory.GESTURES] ?: "Gestures"
        add(
            ActionWheelSliceSpec(
                id = "sub_gesture_open_all",
                label = strings.openAllTemplate.replace("%1\$s", catLabel),
                icon = LinkpointIcons.Avatar.GestureHand,
                enabled = !rlva.gesturesBlocked,
                rlvaBlocked = rlva.gesturesBlocked,
                target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.GESTURES),
            ),
        )
    }

    ActionWheelCategory.OUTFITS -> buildList {
        outfits.take(ACTION_WHEEL_MAX_SLICES - 1).forEachIndexed { idx, folder ->
            val name = folder.name.ifBlank { "Outfit ${idx + 1}" }
            add(
                ActionWheelSliceSpec(
                    id = "sub_outfit_${folder.id}",
                    label = name,
                    icon = if (rlva.outfitsBlocked) LinkpointIcons.System.Locked else LinkpointIcons.Avatar.Outfit,
                    enabled = !rlva.outfitsBlocked,
                    rlvaBlocked = rlva.outfitsBlocked,
                    target = ActionWheelSliceTarget.WearOutfit(folder.id, name),
                ),
            )
        }
        val catLabel = strings.categoryLabels[ActionWheelCategory.OUTFITS] ?: "Outfits"
        add(
            ActionWheelSliceSpec(
                id = "sub_outfit_open_all",
                label = strings.openAllTemplate.replace("%1\$s", catLabel),
                icon = LinkpointIcons.Avatar.Outfit,
                enabled = !rlva.outfitsBlocked,
                rlvaBlocked = rlva.outfitsBlocked,
                target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.OUTFITS),
            ),
        )
    }

    ActionWheelCategory.CAMERA_PRESETS -> buildList {
        cameraBookmarks.take(3).forEach { bookmark ->
            add(
                ActionWheelSliceSpec(
                    id = "sub_camera_bookmark_${bookmark.id}",
                    label = bookmark.name.ifBlank { strings.cameraDefaultLabel },
                    icon = LinkpointIcons.Media.Camera,
                    enabled = true,
                    target = ActionWheelSliceTarget.ApplyCameraBookmark(bookmark),
                ),
            )
        }
        add(
            ActionWheelSliceSpec(
                id = "sub_camera_default",
                label = strings.cameraDefaultLabel,
                icon = LinkpointIcons.Media.Camera,
                enabled = true,
                target = ActionWheelSliceTarget.ResetCamera,
            ),
        )
        add(
            ActionWheelSliceSpec(
                id = "sub_camera_rear",
                label = strings.cameraRearLabel,
                icon = LinkpointIcons.Media.Camera,
                enabled = true,
                target = ActionWheelSliceTarget.SnapCameraPreset(CameraSnapPreset.BEHIND),
            ),
        )
        add(
            ActionWheelSliceSpec(
                id = "sub_camera_front",
                label = strings.cameraFrontLabel,
                icon = LinkpointIcons.Media.Camera,
                enabled = true,
                target = ActionWheelSliceTarget.SnapCameraPreset(CameraSnapPreset.FRONT),
            ),
        )
        add(
            ActionWheelSliceSpec(
                id = "sub_camera_left",
                label = strings.cameraLeftLabel,
                icon = LinkpointIcons.Media.Camera,
                enabled = true,
                target = ActionWheelSliceTarget.SnapCameraPreset(CameraSnapPreset.LEFT),
            ),
        )
        add(
            ActionWheelSliceSpec(
                id = "sub_camera_right",
                label = strings.cameraRightLabel,
                icon = LinkpointIcons.Media.Camera,
                enabled = true,
                target = ActionWheelSliceTarget.SnapCameraPreset(CameraSnapPreset.RIGHT),
            ),
        )
    }.take(ACTION_WHEEL_MAX_SLICES)

    ActionWheelCategory.LANDMARKS -> buildList {
        landmarks.filter { it.assetId != null }.take(ACTION_WHEEL_MAX_SLICES - 2).forEachIndexed { idx, item ->
            val assetId = item.assetId ?: return@forEachIndexed
            val name = item.name.ifBlank { "Landmark ${idx + 1}" }
            add(
                ActionWheelSliceSpec(
                    id = "sub_landmark_${item.id}",
                    label = name,
                    icon = if (rlva.landmarksBlocked) LinkpointIcons.System.Locked else LinkpointIcons.World.LandmarkPin,
                    enabled = !rlva.landmarksBlocked,
                    rlvaBlocked = rlva.landmarksBlocked,
                    target = ActionWheelSliceTarget.TeleportLandmark(assetId, name),
                ),
            )
        }
        add(
            ActionWheelSliceSpec(
                id = "sub_landmark_home",
                label = strings.teleportHomeLabel,
                icon = if (rlva.landmarksBlocked) LinkpointIcons.System.Locked else LinkpointIcons.World.ParcelHome,
                enabled = !rlva.landmarksBlocked,
                rlvaBlocked = rlva.landmarksBlocked,
                target = ActionWheelSliceTarget.TeleportHome,
            ),
        )
        val catLabel = strings.categoryLabels[ActionWheelCategory.LANDMARKS] ?: "Landmarks"
        add(
            ActionWheelSliceSpec(
                id = "sub_landmark_open_all",
                label = strings.openAllTemplate.replace("%1\$s", catLabel),
                icon = LinkpointIcons.World.LandmarkPin,
                enabled = !rlva.landmarksBlocked,
                rlvaBlocked = rlva.landmarksBlocked,
                target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.PLACES),
            ),
        )
    }

    ActionWheelCategory.QUICK_TOOLS -> listOf(
        ActionWheelSliceSpec(
            id = "sub_tool_phototools",
            label = strings.toolPhototoolsLabel,
            icon = LinkpointIcons.Media.Camera,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.PHOTOTOOLS),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_quick_prefs",
            label = strings.toolQuickPrefsLabel,
            icon = LinkpointIcons.Nav.Settings,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.QUICK_PREFS),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_build",
            label = strings.toolBuildLabel,
            icon = LinkpointIcons.World.BuildTools,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.BUILD_STUDIO),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_ao",
            label = strings.toolAoLabel,
            icon = LinkpointIcons.Avatar.Stand,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.AO),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_gestures",
            label = strings.toolGesturesLabel,
            icon = if (rlva.gesturesBlocked) LinkpointIcons.System.Locked else LinkpointIcons.Avatar.GestureHand,
            enabled = !rlva.gesturesBlocked,
            rlvaBlocked = rlva.gesturesBlocked,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.GESTURES),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_outfits",
            label = strings.toolOutfitsLabel,
            icon = if (rlva.outfitsBlocked) LinkpointIcons.System.Locked else LinkpointIcons.Avatar.Outfit,
            enabled = !rlva.outfitsBlocked,
            rlvaBlocked = rlva.outfitsBlocked,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.OUTFITS),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_places",
            label = strings.toolPlacesLabel,
            icon = if (rlva.landmarksBlocked) LinkpointIcons.System.Locked else LinkpointIcons.World.LandmarkPin,
            enabled = !rlva.landmarksBlocked,
            rlvaBlocked = rlva.landmarksBlocked,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.PLACES),
        ),
        ActionWheelSliceSpec(
            id = "sub_tool_tools",
            label = strings.toolToolsLabel,
            icon = LinkpointIcons.Action.BuildTools,
            target = ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.TOOLS_MENU),
        ),
    )

    ActionWheelCategory.VOICE -> listOf(
        ActionWheelSliceSpec(
            id = "sub_voice_toggle_mic",
            label = if (micMuted) strings.unmuteMicLabel else strings.muteMicLabel,
            icon = if (micMuted) LinkpointIcons.Media.VoiceMic else LinkpointIcons.Media.VoiceMicOff,
            target = ActionWheelSliceTarget.ToggleVoiceMic,
        ),
        ActionWheelSliceSpec(
            id = "sub_voice_panel",
            label = strings.voicePanelLabel,
            icon = LinkpointIcons.Media.VoiceMic,
            target = ActionWheelSliceTarget.OpenVoiceControls,
        ),
        ActionWheelSliceSpec(
            id = "sub_voice_back",
            label = strings.backLabel,
            icon = LinkpointIcons.Nav.Back,
            target = ActionWheelSliceTarget.BackToTopLevel,
        ),
    )

    ActionWheelCategory.SIT_STAND -> listOf(
        ActionWheelSliceSpec(
            id = "sub_sit_stand_toggle",
            label = if (isSeated) strings.standLabel else strings.sitLabel,
            icon = if (isSeated) LinkpointIcons.Avatar.Stand else LinkpointIcons.Avatar.Sit,
            enabled = if (isSeated) !rlva.unsitBlocked else !rlva.sitBlocked,
            rlvaBlocked = if (isSeated) rlva.unsitBlocked else rlva.sitBlocked,
            target = ActionWheelSliceTarget.ToggleSitStand,
        ),
        ActionWheelSliceSpec(
            id = "sub_sit_stand_back",
            label = strings.backLabel,
            icon = LinkpointIcons.Nav.Back,
            target = ActionWheelSliceTarget.BackToTopLevel,
        ),
    )

    ActionWheelCategory.AUDIO_MUTE -> listOf(
        ActionWheelSliceSpec(
            id = "sub_audio_toggle",
            label = if (masterMuted) strings.unmuteAudioLabel else strings.muteAudioLabel,
            icon = if (masterMuted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
            target = ActionWheelSliceTarget.ToggleAudioMute,
        ),
        ActionWheelSliceSpec(
            id = "sub_audio_back",
            label = strings.backLabel,
            icon = LinkpointIcons.Nav.Back,
            target = ActionWheelSliceTarget.BackToTopLevel,
        ),
    )
}

private fun resolveCurrentActionWheelSlices(
    host: ViewerHost,
    categoryIndex: Int?,
    strings: ActionWheelStrings,
): List<ActionWheelSliceSpec> {
    val session = host.session
    val normalizedSlots = ActionWheelCategory.normalizeSlots(host.worldInput.config.value.actionWheelSlots)
    val rlvaPolicy = resolveActionWheelRlvaPolicy(
        rlvaEnabled = host.rlvaEnabled.value,
        session = session,
    )
    val favoriteLandmarks = session.favoriteLandmarks.value
    val landmarks = if (favoriteLandmarks.isNotEmpty()) favoriteLandmarks else session.allLandmarks.value
    val isSeated = session.isSeated.value
    val masterMuted = host.audioSettings.value.masterMuted
    val voiceMicMuted = session.voice.microphoneMuted.value
    return if (categoryIndex == null) {
        resolveActionWheelTopSlices(
            slots = normalizedSlots,
            isSeated = isSeated,
            masterMuted = masterMuted,
            micMuted = voiceMicMuted,
            rlva = rlvaPolicy,
            strings = strings,
        )
    } else {
        val activeCategory = normalizedSlots.getOrNull(categoryIndex) ?: return emptyList()
        resolveActionWheelSubSlices(
            category = activeCategory,
            gestures = session.activeGestures.value,
            outfits = session.outfitsInventorySnapshot.value.savedOutfitFolders,
            cameraBookmarks = host.cameraBookmarks.value,
            landmarks = landmarks,
            micMuted = voiceMicMuted,
            isSeated = isSeated,
            masterMuted = masterMuted,
            rlva = rlvaPolicy,
            strings = strings,
        )
    }
}

/**
 * Target-free gamepad radial Action Wheel overlay mounted over the 3D world viewport.
 *
 * Unlike [WorldRadialPieMenu], this overlay does not require a [PickHit], does not mount a
 * full-screen blocking scrim, and does not set [WorldInput.overlayOpen], allowing left-stick
 * locomotion to continue uninterrupted while the user aims and confirms slices with the right
 * stick or D-pad.
 */
@Composable
internal fun GamepadActionWheelOverlay(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    onToggleTool: (ActiveWorldTool) -> Unit,
    modifier: Modifier = Modifier,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
    wearOutfitFolder: (suspend (UUID) -> Unit)? = null,
    wearOutfitFolderResult: suspend (UUID) -> OutfitActionResult = { folderId ->
        host.session.wearOutfitFolderResult(
            folderId = folderId,
            replace = true,
        )
    },
) {
    val wheelState by host.worldInput.actionWheelState.collectAsStateWithLifecycle()
    val session = host.session
    val strings = rememberActionWheelStrings()
    val scope = rememberCoroutineScope()
    val actionDispatcher = rememberWorldActionResultDispatcher(scope = scope)
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()

    val latestOnToggleTool by rememberUpdatedState(onToggleTool)
    val latestWearOutfitFolder by rememberUpdatedState(wearOutfitFolder)
    val latestWearOutfitFolderResult by rememberUpdatedState(wearOutfitFolderResult)
    val latestStrings by rememberUpdatedState(strings)
    val latestPerformHaptic by rememberUpdatedState(performHaptic)
    val latestPerformUiAudio by rememberUpdatedState(performUiAudio)

    val dispatchSlice: (ActionWheelSliceSpec) -> Unit = remember(
        host,
        session,
        renderer,
        actionDispatcher,
    ) {
        { slice ->
            if (!slice.enabled) {
                latestPerformHaptic(HapticEffect.VIEWPORT_PICK)
            } else {
                latestPerformHaptic(HapticEffect.VIEWPORT_PICK)
                latestPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                when (val target = slice.target) {
                    is ActionWheelSliceTarget.OpenCategory -> {
                        val normalizedSlots = ActionWheelCategory.normalizeSlots(
                            host.worldInput.config.value.actionWheelSlots,
                        )
                        val categoryIndex = normalizedSlots.indexOf(target.category)
                        if (categoryIndex >= 0) {
                            host.worldInput.openActionWheelSubRing(categoryIndex)
                        }
                    }

                    ActionWheelSliceTarget.BackToTopLevel -> {
                        host.worldInput.exitActionWheelSubRing()
                    }

                    is ActionWheelSliceTarget.PlayGesture -> {
                        host.worldInput.closeActionWheel()
                        actionDispatcher.dispatchPlayGesture(
                            host = host,
                            gesture = target.gesture,
                            requireConnected = true,
                            playAction = { session.playGesture(it) },
                        )
                    }

                    is ActionWheelSliceTarget.WearOutfit -> {
                        host.worldInput.closeActionWheel()
                        val customWearOutfitFolder = latestWearOutfitFolder
                        if (customWearOutfitFolder != null) {
                            actionDispatcher.dispatchSuspendAction {
                                customWearOutfitFolder(target.folderId)
                            }
                        } else {
                            actionDispatcher.dispatchOutfitAction {
                                latestWearOutfitFolderResult(target.folderId)
                            }
                        }
                    }

                    is ActionWheelSliceTarget.ApplyCameraBookmark -> {
                        renderer.cameraRig.applyBookmark(target.bookmark)
                        host.worldInput.closeActionWheel()
                    }

                    is ActionWheelSliceTarget.SnapCameraPreset -> {
                        renderer.cameraRig.snapToPreset(target.preset, session.bodyYawRadians)
                        host.worldInput.closeActionWheel()
                    }

                    ActionWheelSliceTarget.ResetCamera -> {
                        renderer.cameraRig.resetToDefault(session.bodyYawRadians)
                        host.worldInput.closeActionWheel()
                    }

                    is ActionWheelSliceTarget.TeleportLandmark -> {
                        host.worldInput.closeActionWheel()
                        actionDispatcher.dispatchAction(requireConnectedSession = session) {
                            session.teleportToLandmark(target.assetId, target.name)
                        }
                    }

                    ActionWheelSliceTarget.TeleportHome -> {
                        host.worldInput.closeActionWheel()
                        actionDispatcher.dispatchAction(requireConnectedSession = session) {
                            session.teleportHome()
                        }
                    }

                    is ActionWheelSliceTarget.ToggleTool -> {
                        host.worldInput.closeActionWheel()
                        latestOnToggleTool(target.tool)
                    }

                    ActionWheelSliceTarget.ToggleVoiceMic -> {
                        session.voice.setMicrophoneMuted(!session.voice.microphoneMuted.value)
                        host.worldInput.closeActionWheel()
                    }

                    ActionWheelSliceTarget.OpenVoiceControls -> {
                        host.worldInput.closeActionWheel()
                        latestOnToggleTool(ActiveWorldTool.VOICE_MIXER)
                    }

                    ActionWheelSliceTarget.ToggleSitStand -> {
                        val sitTargetId = if (session.isSeated.value || session.isGroundSitting.value) {
                            null
                        } else {
                            val hit = renderer.pickCenter()
                            hit?.takeUnless { it.isAvatar }?.let { it.fullId ?: it.obj.fullId }
                        }
                        host.worldInput.closeActionWheel()
                        actionDispatcher.dispatchSitOrStand(
                            session = session,
                            sitTargetId = sitTargetId,
                        )
                    }

                    ActionWheelSliceTarget.ToggleAudioMute -> {
                        host.toggleMasterMute()
                        host.worldInput.closeActionWheel()
                    }
                }
            }
        }
    }

    val latestDispatch by rememberUpdatedState(dispatchSlice)

    LaunchedEffect(host.worldInput) {
        host.worldInput.actionWheelEvents.collect { event ->
            when (event) {
                is ActionWheelEvent.Confirm -> {
                    val resolvedSlices = resolveCurrentActionWheelSlices(
                        host = host,
                        categoryIndex = event.categoryIndex,
                        strings = latestStrings,
                    )
                    val slice = resolvedSlices.getOrNull(event.sliceIndex)
                    if (slice != null) {
                        latestDispatch(slice)
                    } else {
                        host.worldInput.closeActionWheel()
                    }
                }

                ActionWheelEvent.Dismissed -> {
                    latestPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                }
            }
        }
    }

    if (!wheelState.isOpen) return

    val inputConfig by host.worldInput.config.collectAsStateWithLifecycle()
    val activeGestures by session.activeGestures.collectAsStateWithLifecycle()
    val outfitsSnapshot by session.outfitsInventorySnapshot.collectAsStateWithLifecycle()
    val cameraBookmarks by host.cameraBookmarks.collectAsStateWithLifecycle()
    val favoriteLandmarks by session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by session.allLandmarks.collectAsStateWithLifecycle()
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val voiceMicMuted by session.voice.microphoneMuted.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()

    val rlvaPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        resolveActionWheelRlvaPolicy(rlvaEnabled = rlvaEnabled, session = session)
    }
    val landmarks = remember(favoriteLandmarks, allLandmarks) {
        if (favoriteLandmarks.isNotEmpty()) favoriteLandmarks else allLandmarks
    }
    val normalizedSlots = remember(inputConfig.actionWheelSlots) {
        ActionWheelCategory.normalizeSlots(inputConfig.actionWheelSlots)
    }
    val activeCategory = wheelState.activeCategoryIndex?.let { normalizedSlots.getOrNull(it) }
    val slices = remember(
        activeCategory,
        normalizedSlots,
        activeGestures,
        outfitsSnapshot.savedOutfitFolders,
        cameraBookmarks,
        landmarks,
        voiceMicMuted,
        isSeated,
        audioSettings.masterMuted,
        rlvaPolicy,
        strings,
    ) {
        if (activeCategory == null) {
            resolveActionWheelTopSlices(
                slots = normalizedSlots,
                isSeated = isSeated,
                masterMuted = audioSettings.masterMuted,
                micMuted = voiceMicMuted,
                rlva = rlvaPolicy,
                strings = strings,
            )
        } else {
            resolveActionWheelSubSlices(
                category = activeCategory,
                gestures = activeGestures,
                outfits = outfitsSnapshot.savedOutfitFolders,
                cameraBookmarks = cameraBookmarks,
                landmarks = landmarks,
                micMuted = voiceMicMuted,
                isSeated = isSeated,
                masterMuted = audioSettings.masterMuted,
                rlva = rlvaPolicy,
                strings = strings,
            )
        }
    }

    GamepadActionWheelContent(
        wheelState = wheelState,
        activeCategory = activeCategory,
        activationMode = inputConfig.actionWheelMode,
        slices = slices,
        strings = strings,
        onSelectSlice = dispatchSlice,
        onBackOrClose = {
            if (wheelState.isInSubRing) {
                host.worldInput.exitActionWheelSubRing()
            } else {
                host.worldInput.closeActionWheel()
            }
        },
        modifier = modifier,
        horizontalAnchor = horizontalAnchor,
    )
}

/**
 * Stateless renderer for the target-free 8-slice gamepad Action Wheel.
 * Reuses the geometry and theme tokens of [WorldRadialPieMenuContent].
 */
@Composable
internal fun GamepadActionWheelContent(
    wheelState: ActionWheelState,
    activeCategory: ActionWheelCategory?,
    activationMode: ActionWheelActivationMode,
    slices: List<ActionWheelSliceSpec>,
    strings: ActionWheelStrings,
    onSelectSlice: (ActionWheelSliceSpec) -> Unit,
    onBackOrClose: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current
    val motion = rememberEffectiveLinkpointMotion()

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val scaleAnim by animateFloatAsState(
        targetValue = if (appeared || motion.isMotionCollapsed) 1f else 0.88f,
        animationSpec = motion.settleSpec(),
        label = "action_wheel_scale",
    )
    val alphaAnim by animateFloatAsState(
        targetValue = if (appeared || motion.isMotionCollapsed) 1f else 0f,
        animationSpec = motion.fadeInSpec(),
        label = "action_wheel_alpha",
    )
    val effectiveScale = if (motion.isMotionCollapsed) 1f else scaleAnim
    val effectiveAlpha = if (motion.isMotionCollapsed) 1f else alphaAnim

    val isCyberpunk = look.radialHudChrome.useOctagonGeometry
    val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrostedSurface && glassEnabled
    val isGlossSurface = look.surfaceTreatment == SurfaceTreatment.GLOSS
    val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val sliceStrokeWidthPx = with(density) { resolveRadialPieSliceStrokeWidth(look).toPx() }
    val perimeterChromeState = rememberRadialWheelPerimeterChromeState(
        look = look,
        colorScheme = cs,
        extra = lp,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
        sliceStrokeWidthPx = sliceStrokeWidthPx,
    )
    val aeroGlossColors = perimeterChromeState.aeroGlossColors
    val stateTokens = rememberThemedControlStateTokens()
    val sliceColors = remember(cs, lp, look, glassEnabled, highContrast, stateTokens) {
        resolveRadialPieSliceColors(
            colorScheme = cs,
            extra = lp,
            look = look,
            glassEnabled = glassEnabled,
            stateTokens = stateTokens,
            highContrast = highContrast,
        )
    }
    val aquaActivePalette = remember(isAquaPorcelain, sliceColors.activeFill, sliceColors.activeHighlight, glassEnabled) {
        if (isAquaPorcelain) {
            macAquaGelColorStops(
                base = sliceColors.activeFill,
                highlight = sliceColors.activeHighlight,
                glassEnabled = glassEnabled,
            )
        } else {
            null
        }
    }
    val sliceStroke = perimeterChromeState.sliceStroke
    val wedgePath = remember { Path() }

    val wheelCd = stringResource(R.string.world_action_wheel_cd)
    val hintText = if (activationMode == ActionWheelActivationMode.HOLD) {
        stringResource(R.string.world_action_wheel_hint_hold)
    } else {
        stringResource(R.string.world_action_wheel_hint_toggle)
    }
    val activeSlice = wheelState.highlightedSliceIndex?.let { slices.getOrNull(it) }
    val categoryHeading = activeCategory?.let { strings.categoryLabels[it] } ?: strings.title
    val hubTitle = activeSlice?.label ?: categoryHeading
    val hubSubtitle = when {
        activeSlice != null && activeSlice.rlvaBlocked -> strings.rlvaLockedLabel
        activeCategory != null -> categoryHeading
        else -> null
    }

    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
        horizontalAnchor = horizontalAnchor,
        paneContentAlignment = Alignment.Center,
        paneTestTag = "gamepad_action_wheel_hinge_pane",
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(shellOverlayInsets)
                .semantics { contentDescription = wheelCd }
                .testTag("gamepad_action_wheel_overlay"),
            contentAlignment = Alignment.Center,
        ) {
            val effectiveFontScale = currentEffectiveFontScale()
            val metrics = computeActionWheelRingMetrics(
                viewportWidthDp = maxWidth.value,
                viewportHeightDp = maxHeight.value,
                effectiveFontScale = effectiveFontScale,
                density = density,
            )
            val ringDiameterDp = metrics.ringDiameterDp
            val outerRadiusDp = metrics.outerRadiusDp
            val hubDiameterDp = metrics.hubDiameterDp
            val sliceWidthDp = metrics.sliceWidthDp
            val sliceHeightDp = metrics.sliceHeightDp
            val outerRadiusPx = metrics.outerRadiusPx
            val innerRadiusPx = metrics.innerRadiusPx
            val labelRadiusPx = metrics.labelRadiusPx
            val baseSliceLabelStyle = MaterialTheme.typography.labelSmall
            val trackedSliceLabelStyle = if (look.radialHudChrome.tightSliceLabelTracking) {
                baseSliceLabelStyle.copy(letterSpacing = 0.sp)
            } else {
                baseSliceLabelStyle
            }
            val compactSliceLabelStyle = if (metrics.labelFontScaleMultiplier < 1f) {
                trackedSliceLabelStyle.copy(
                    fontSize = trackedSliceLabelStyle.fontSize * metrics.labelFontScaleMultiplier,
                    lineHeight = trackedSliceLabelStyle.lineHeight * metrics.labelFontScaleMultiplier,
                )
            } else {
                trackedSliceLabelStyle
            }
            val sliceContentPaddingDp = metrics.sliceContentPaddingDp
            val sliceIconSizeDp = metrics.sliceIconSizeDp

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RADIAL_PIE_MORE_PILL_GAP_DP),
                modifier = Modifier
                    .scale(effectiveScale)
                    .alpha(effectiveAlpha),
            ) {
                Box(
                    modifier = Modifier
                        .size(ringDiameterDp)
                        .testTag("gamepad_action_wheel_ring"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (useFrostedGlass) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(outerRadiusDp * 2f)
                                .clip(CircleShape)
                                .themedLiquidGlass(
                                    cornerRadius = outerRadiusDp,
                                    alpha = RADIAL_PIE_FROSTED_BACKDROP_ALPHA,
                                    refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                                )
                                .testTag("gamepad_action_wheel_ring_frosted_backdrop"),
                        )
                    }

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val ringCenter = Offset(cx, cy)
                        val outerRect = Rect(cx - outerRadiusPx, cy - outerRadiusPx, cx + outerRadiusPx, cy + outerRadiusPx)
                        val innerRect = Rect(cx - innerRadiusPx, cy - innerRadiusPx, cx + innerRadiusPx, cy + innerRadiusPx)

                        if (isGlossSurface) {
                            drawFrutigerAeroOrbGloss(
                                center = ringCenter,
                                radius = outerRadiusPx,
                                innerRadius = innerRadiusPx,
                                base = sliceColors.inactiveFill,
                                accent = aeroGlossColors.accent,
                                highlight = aeroGlossColors.highlight,
                                glassEnabled = glassEnabled,
                                borderColor = sliceColors.inactiveStroke,
                                borderWidthPx = sliceStrokeWidthPx,
                                drawBase = true,
                                drawRim = false,
                                drawOuterRim = false,
                            )
                        }

                        for (i in 0 until RADIAL_PIE_SLICE_COUNT) {
                            val slice = slices.getOrNull(i)
                            val startAngle = RADIAL_PIE_START_OFFSET_DEG + i * RADIAL_PIE_SLICE_SWEEP_DEG
                            val isHighlighted = i == wheelState.highlightedSliceIndex && slice != null
                            val isEnabled = slice?.enabled == true
                            val fillColor: Color
                            val borderColor: Color
                            when {
                                slice == null || !isEnabled -> {
                                    fillColor = sliceColors.disabledFill
                                    borderColor = if (isHighlighted) sliceColors.activeStroke else sliceColors.disabledStroke
                                }

                                isHighlighted -> {
                                    fillColor = sliceColors.activeFill
                                    borderColor = sliceColors.activeStroke
                                }

                                else -> {
                                    fillColor = if (useFrostedGlass) {
                                        sliceColors.inactiveFill.copy(alpha = 0.58f)
                                    } else {
                                        sliceColors.inactiveFill
                                    }
                                    borderColor = sliceColors.inactiveStroke
                                }
                            }
                            if (isCyberpunk) {
                                drawCyberpunkFacetedRadialSegment(
                                    center = ringCenter,
                                    innerRadius = innerRadiusPx,
                                    outerRadius = outerRadiusPx,
                                    startAngleDeg = startAngle.toDouble(),
                                    sweepAngleDeg = RADIAL_PIE_SLICE_SWEEP_DEG.toDouble(),
                                    fillColor = fillColor,
                                    borderColor = borderColor,
                                    strokeWidthPx = if (isHighlighted) sliceStrokeWidthPx * 1.5f else sliceStrokeWidthPx,
                                    wedgePath = wedgePath,
                                )
                            } else {
                                wedgePath.reset()
                                wedgePath.arcTo(
                                    rect = outerRect,
                                    startAngleDegrees = startAngle,
                                    sweepAngleDegrees = RADIAL_PIE_SLICE_SWEEP_DEG,
                                    forceMoveTo = true,
                                )
                                wedgePath.arcTo(
                                    rect = innerRect,
                                    startAngleDegrees = startAngle + RADIAL_PIE_SLICE_SWEEP_DEG,
                                    sweepAngleDegrees = -RADIAL_PIE_SLICE_SWEEP_DEG,
                                    forceMoveTo = false,
                                )
                                wedgePath.close()
                                if (isAquaPorcelain && glassEnabled && isHighlighted && isEnabled && aquaActivePalette != null && aquaActivePalette.flatFillColor == null) {
                                    val wedgeBounds = wedgePath.getBounds()
                                    drawPath(
                                        path = wedgePath,
                                        brush = Brush.verticalGradient(
                                            colorStops = aquaActivePalette.bodyStops.toTypedArray(),
                                            startY = wedgeBounds.top,
                                            endY = wedgeBounds.bottom,
                                        ),
                                    )
                                    clipPath(wedgePath) {
                                        val capH = (wedgeBounds.height * 0.44f).coerceAtLeast(4f)
                                        drawRect(
                                            brush = Brush.verticalGradient(
                                                colors = aquaActivePalette.specularStops,
                                                startY = wedgeBounds.top,
                                                endY = wedgeBounds.top + capH,
                                            ),
                                            topLeft = Offset(wedgeBounds.left, wedgeBounds.top),
                                            size = Size(wedgeBounds.width, capH),
                                        )
                                    }
                                } else {
                                    drawPath(path = wedgePath, color = fillColor)
                                }
                                if (useFrostedGlass) {
                                    val startRad = startAngle * PI / 180.0
                                    val startCos = cos(startRad).toFloat()
                                    val startSin = sin(startRad).toFloat()
                                    drawLine(
                                        color = borderColor,
                                        start = Offset(cx + innerRadiusPx * startCos, cy + innerRadiusPx * startSin),
                                        end = Offset(cx + outerRadiusPx * startCos, cy + outerRadiusPx * startSin),
                                        strokeWidth = sliceStrokeWidthPx,
                                    )
                                    drawArc(
                                        color = borderColor,
                                        startAngle = startAngle,
                                        sweepAngle = RADIAL_PIE_SLICE_SWEEP_DEG,
                                        useCenter = false,
                                        topLeft = innerRect.topLeft,
                                        size = innerRect.size,
                                        style = sliceStroke,
                                    )
                                } else {
                                    drawPath(path = wedgePath, color = borderColor, style = sliceStroke)
                                }
                            }
                        }

                        val highlightedIdx = wheelState.highlightedSliceIndex
                        val highlightedSlice = highlightedIdx?.let { slices.getOrNull(it) }
                        val activeSliceMidAngleDeg = if (highlightedIdx != null && highlightedSlice?.enabled == true) {
                            RADIAL_PIE_START_OFFSET_DEG + (highlightedIdx + 0.5f) * RADIAL_PIE_SLICE_SWEEP_DEG
                        } else {
                            null
                        }
                        drawRadialWheelPerimeterChrome(
                            state = perimeterChromeState,
                            center = ringCenter,
                            innerRadiusPx = innerRadiusPx,
                            outerRadiusPx = outerRadiusPx,
                            sliceStrokeWidthPx = sliceStrokeWidthPx,
                            activeSliceColor = sliceColors.activeFill,
                            inactiveSliceColor = sliceColors.inactiveFill,
                            inactiveSliceStroke = sliceColors.inactiveStroke,
                            activeSliceMidAngleDeg = activeSliceMidAngleDeg,
                        )
                    }

                    // Interactive slice labels positioned at the center of each wedge.
                    for (i in 0 until RADIAL_PIE_SLICE_COUNT) {
                        val slice = slices.getOrNull(i) ?: continue
                        val midAngleDeg = RADIAL_PIE_START_OFFSET_DEG + (i + 0.5f) * RADIAL_PIE_SLICE_SWEEP_DEG
                        val midAngleRad = midAngleDeg * PI / 180.0
                        val offsetX = (labelRadiusPx * cos(midAngleRad).toFloat()).roundToInt()
                        val offsetY = (labelRadiusPx * sin(midAngleRad).toFloat()).roundToInt()
                        val isHighlighted = i == wheelState.highlightedSliceIndex
                        val inkColor = when {
                            !slice.enabled -> sliceColors.disabledText
                            isHighlighted -> sliceColors.activeText
                            else -> sliceColors.inactiveText
                        }

                        ThemedClickableSurface(
                            onClick = { onSelectSlice(slice) },
                            enabled = slice.enabled,
                            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                            shape = resolveRadialPieSliceFocusRingShape(look),
                            color = Color.Transparent,
                            contentColor = inkColor,
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = true,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .absoluteOffset { IntOffset(offsetX, offsetY) }
                                .size(width = sliceWidthDp, height = sliceHeightDp)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = if (slice.rlvaBlocked) {
                                        "${slice.label} (${strings.rlvaLockedLabel})"
                                    } else {
                                        slice.label
                                    }
                                    role = Role.Button
                                    if (!slice.enabled) {
                                        disabled()
                                        if (slice.rlvaBlocked) {
                                            stateDescription = strings.rlvaLockedLabel
                                        }
                                    }
                                }
                                .testTag("gamepad_action_wheel_slice_$i"),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(sliceContentPaddingDp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = slice.icon,
                                    contentDescription = null,
                                    tint = inkColor,
                                    modifier = Modifier.size(sliceIconSizeDp),
                                )
                                Text(
                                    text = slice.label,
                                    style = compactSliceLabelStyle,
                                    fontWeight = if (isHighlighted && slice.enabled) FontWeight.Bold else FontWeight.Medium,
                                    color = inkColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }

                    // Center hub showing highlighted slice preview or Back/Cancel target.
                    ThemedClickableSurface(
                        onClick = onBackOrClose,
                        applySurfaceTreatment = !useFrostedGlass,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        shape = look.badgeShape,
                        color = cs.hudOverlaySurface(look, glassEnabled = glassEnabled),
                        contentColor = cs.onSurface,
                        border = resolveRadialPieButtonBorder(
                            look = look,
                            fallbackColor = cs.hudOverlayBorderColor(look),
                        ),
                        modifier = Modifier
                            .size(hubDiameterDp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = if (wheelState.isInSubRing) strings.backLabel else strings.cancelLabel
                                role = Role.Button
                            }
                            .testTag("gamepad_action_wheel_hub"),
                    ) {
                        val hubColors = MaterialTheme.colorScheme
                        val showHubLabels = effectiveFontScale < LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(LocalLinkpointDensity.current.microSpacing),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            if (activeSlice != null) {
                                Icon(
                                    imageVector = activeSlice.icon,
                                    contentDescription = null,
                                    tint = if (activeSlice.enabled) hubColors.primary else hubColors.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else if (!showHubLabels) {
                                Icon(
                                    imageVector = if (wheelState.isInSubRing) {
                                        LinkpointIcons.Nav.Back
                                    } else {
                                        LinkpointIcons.Action.Close
                                    },
                                    contentDescription = null,
                                    tint = hubColors.onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            if (showHubLabels) {
                                Text(
                                    text = hubTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (activeSlice?.rlvaBlocked == true) hubColors.error else hubColors.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                                if (hubSubtitle != null) {
                                    Text(
                                        text = hubSubtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (activeSlice?.rlvaBlocked == true) hubColors.error else hubColors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }

                GamepadActionWheelHintPill(
                    hintText = hintText,
                    hubTitle = hubTitle,
                    hubSubtitle = hubSubtitle,
                    rlvaBlocked = activeSlice?.rlvaBlocked == true,
                    effectiveFontScale = effectiveFontScale,
                    glassEnabled = glassEnabled,
                )
            }
        }
    }
}

@Composable
private fun GamepadActionWheelHintPill(
    hintText: String,
    hubTitle: String,
    hubSubtitle: String?,
    rlvaBlocked: Boolean,
    effectiveFontScale: Float,
    glassEnabled: Boolean,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.buttonShape,
        containerColor = cs.hudOverlaySurface(look, glassEnabled = glassEnabled),
        contentColor = cs.onSurface,
        border = resolveRadialPieButtonBorder(
            look = look,
            fallbackColor = cs.hudOverlayBorderColor(look),
        ),
        modifier = Modifier
            .widthIn(max = 320.dp)
            .defaultMinSize(minHeight = 32.dp)
            .testTag("gamepad_action_wheel_hint"),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.cardPadding,
                vertical = LocalLinkpointDensity.current.microSpacing,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (effectiveFontScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD) {
                val activeLabel = if (hubSubtitle != null) "$hubTitle · $hubSubtitle" else hubTitle
                Text(
                    text = activeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (rlvaBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            Text(
                text = hintText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (effectiveFontScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private data class ActionWheelRingMetrics(
    val ringDiameterDp: Dp,
    val outerRadiusDp: Dp,
    val hubDiameterDp: Dp,
    val sliceWidthDp: Dp,
    val sliceHeightDp: Dp,
    val outerRadiusPx: Float,
    val innerRadiusPx: Float,
    val labelRadiusPx: Float,
    val labelFontScaleMultiplier: Float,
    val sliceContentPaddingDp: Dp,
    val sliceIconSizeDp: Dp,
)

private fun computeActionWheelRingMetrics(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    effectiveFontScale: Float,
    density: Density,
): ActionWheelRingMetrics {
    val clampedFontScale = effectiveFontScale.coerceIn(1.0f, 2.0f)
    val isLargeFontScale = effectiveFontScale > 1.25f
    val geometry = computeRadialPieGeometry(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        fontScale = effectiveFontScale,
    )
    val hintPillAllowanceDp = if (isLargeFontScale) {
        RADIAL_PIE_MORE_PILL_GAP_DP.value + RADIAL_PIE_MORE_PILL_HEIGHT_DP.value * clampedFontScale
    } else {
        72f
    }
    val availableDiameterDp = minOf(
        viewportWidthDp - RADIAL_PIE_EDGE_PAD_DP.value * 2f,
        viewportHeightDp - RADIAL_PIE_EDGE_PAD_DP.value * 2f - hintPillAllowanceDp,
    ).coerceAtLeast(geometry.ringDiameterDp.value)
    val maxRingDiameterDp = maxOf(
        geometry.ringDiameterDp.value,
        304f * geometry.scaleFactor.coerceAtLeast(1.0f),
    )
    val ringDiameterDp = availableDiameterDp.coerceIn(
        geometry.ringDiameterDp.value,
        maxRingDiameterDp,
    ).dp
    val outerRadiusDp = ringDiameterDp * 0.5f
    val innerRadiusDp = (outerRadiusDp * 0.32f).coerceIn(42.dp, 48.dp)
    val hubDiameterDp = (innerRadiusDp * 1.6f).coerceIn(48.dp, 76.dp)
    val baseSliceWidthDp = ((outerRadiusDp - innerRadiusDp) * 0.72f).coerceIn(56.dp, 72.dp)
    val maxNonOverlappingSliceDp = minOf(
        (0.7071f * outerRadiusDp.value - 2f) / 1.3536f,
        (0.7071f * outerRadiusDp.value - hubDiameterDp.value * 0.5f - 2f) / 0.8536f,
    ).coerceAtLeast(48f)
    val sliceWidthDp = if (isLargeFontScale || geometry.scaleFactor > 1.0f) {
        maxOf(baseSliceWidthDp.value, geometry.sliceTargetDp.value)
            .coerceIn(48f, maxNonOverlappingSliceDp)
            .dp
    } else {
        baseSliceWidthDp
    }
    val sliceHeightDp = if (isLargeFontScale || geometry.scaleFactor > 1.0f) {
        maxOf(48f, geometry.sliceTargetDp.value)
            .coerceIn(48f, maxNonOverlappingSliceDp)
            .dp
    } else {
        48.dp
    }

    val outerRadiusPx = with(density) { outerRadiusDp.toPx() }
    val innerRadiusPx = with(density) { innerRadiusDp.toPx() }
    val midRadiusPx = (outerRadiusPx + innerRadiusPx) * 0.5f
    val sliceWidthPx = with(density) { sliceWidthDp.toPx() }
    val sliceHeightPx = with(density) { sliceHeightDp.toPx() }
    val maxSliceExtentPx = maxOf(sliceWidthPx, sliceHeightPx)
    val hubDiameterPx = with(density) { hubDiameterDp.toPx() }
    val clearancePx = with(density) { 2.dp.toPx() }
    val minHubDiagonalRadiusPx =
        ((hubDiameterPx + maxSliceExtentPx) * 0.5f) / 0.7071f + clearancePx
    val minAdjacentSliceRadiusPx =
        (maxSliceExtentPx + clearancePx) / 0.7071f
    val minDiagonalRadiusPx = maxOf(minHubDiagonalRadiusPx, minAdjacentSliceRadiusPx)
    val maxLabelRadiusPx = (outerRadiusPx - maxSliceExtentPx * 0.5f).coerceAtLeast(midRadiusPx)
    val labelRadiusPx = maxOf(midRadiusPx, minDiagonalRadiusPx).coerceAtMost(maxLabelRadiusPx)
    val labelFontScaleMultiplier = when {
        isLargeFontScale -> {
            val maxEffectiveVisualScale = (sliceWidthDp.value / 62f).coerceIn(0.86f, 1.35f)
            (maxEffectiveVisualScale / effectiveFontScale).coerceAtMost(1f)
        }

        ringDiameterDp < 280.dp -> 0.86f

        else -> 1f
    }
    return ActionWheelRingMetrics(
        ringDiameterDp = ringDiameterDp,
        outerRadiusDp = outerRadiusDp,
        hubDiameterDp = hubDiameterDp,
        sliceWidthDp = sliceWidthDp,
        sliceHeightDp = sliceHeightDp,
        outerRadiusPx = outerRadiusPx,
        innerRadiusPx = innerRadiusPx,
        labelRadiusPx = labelRadiusPx,
        labelFontScaleMultiplier = labelFontScaleMultiplier,
        sliceContentPaddingDp = if (isLargeFontScale) 1.dp else 2.dp,
        sliceIconSizeDp = if (isLargeFontScale) 14.dp else 16.dp,
    )
}
