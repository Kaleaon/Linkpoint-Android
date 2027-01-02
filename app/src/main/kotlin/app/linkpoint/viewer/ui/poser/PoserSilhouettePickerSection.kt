package app.linkpoint.viewer.ui.poser

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.BentoFinger
import app.linkpoint.core.scene.BentoHandSide
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.PoserBodySilhouetteMap
import app.linkpoint.core.scene.SilhouetteBoneLink
import app.linkpoint.core.scene.SilhouetteJointNode
import app.linkpoint.core.scene.SilhouettePoint2D
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import app.linkpoint.viewer.ui.currentLinkpointWindowClass
import app.linkpoint.viewer.ui.labelRes

private const val POSER_SILHOUETTE_COMPACT_HEIGHT_FRACTION = 0.34f

private enum class PoserPickerView {
    BODY,
    HAND,
}

/**
 * Interactive 2D anatomical body silhouette, zoomable 30-bone Bento hand diagram,
 * FK/IK control mode toggle, and per-foot grounding locks for the Avatar Poser Studio.
 */
@Composable
fun PoserSilhouettePickerSection(
    poseState: AvatarPoseState,
    selectedBone: String,
    ikMode: Boolean,
    groundedFeet: Set<IkLimb>,
    onIkModeChange: (Boolean) -> Unit,
    onToggleFootGrounded: (IkLimb, Boolean) -> Unit,
    onSelectBoneAndGroup: (boneName: String, group: PoseBoneGroup) -> Unit,
    onApplyBoneRotations: (Map<String, BoneRotationDeg>) -> Unit,
    onPelvisHeightChange: (Float) -> Unit,
    onCommitPoseEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val modifiedBones = remember(poseState.rotations, poseState.positions) {
        PoserBodySilhouetteMap.modifiedBones(poseState)
    }

    val detectedHand = remember(selectedBone) { BentoFinger.findForBone(selectedBone) }
    var pickerView by rememberSaveable { mutableStateOf(PoserPickerView.BODY) }
    var activeHandSide by rememberSaveable { mutableStateOf(BentoHandSide.LEFT) }
    var activeFinger by rememberSaveable { mutableStateOf(BentoFinger.INDEX) }

    if (detectedHand != null && pickerView == PoserPickerView.HAND) {
        activeHandSide = detectedHand.first
        activeFinger = detectedHand.second
    }

    val selectedJointSpec = PoseBoneGroup.findJointSpec(selectedBone)
    val selectedBoneLabel = selectedJointSpec?.let { stringResource(it.labelRes()) } ?: selectedBone
    val pelvisHeightMeters = poseState.positions["mPelvis"]?.z ?: 0f

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        // FK / IK Mode + Per-Foot Grounding controls
        ThemedSectionTitle(stringResource(R.string.world_poser_mode_section_title))
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = false,
                    label = stringResource(R.string.world_poser_mode_fk),
                    testTag = "poser_mode_fk_chip",
                ),
                ThemedSegmentedOption(
                    value = true,
                    label = stringResource(R.string.world_poser_mode_ik),
                    testTag = "poser_mode_ik_chip",
                ),
            ),
            selectedValue = ikMode,
            onSelect = onIkModeChange,
            role = Role.RadioButton,
            compact = true,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            val leftGrounded = IkLimb.LEFT_LEG in groundedFeet
            ThemedChip(
                selected = leftGrounded,
                onClick = { onToggleFootGrounded(IkLimb.LEFT_LEG, !leftGrounded) },
                label = {
                    Text(
                        text = stringResource(R.string.world_poser_ground_left_foot),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_ground_left_foot_chip"),
            )
            val rightGrounded = IkLimb.RIGHT_LEG in groundedFeet
            ThemedChip(
                selected = rightGrounded,
                onClick = { onToggleFootGrounded(IkLimb.RIGHT_LEG, !rightGrounded) },
                label = {
                    Text(
                        text = stringResource(R.string.world_poser_ground_right_foot),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_ground_right_foot_chip"),
            )
        }

        if (ikMode) {
            Text(
                text = stringResource(R.string.world_poser_ik_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("poser_ik_mode_hint"),
            )
        }

        if (selectedBone == "mPelvis" || groundedFeet.isNotEmpty()) {
            ThemedLabeledSlider(
                label = stringResource(R.string.world_poser_pelvis_height),
                value = pelvisHeightMeters.coerceIn(-0.05f, 0.05f),
                onValueChange = onPelvisHeightChange,
                onValueChangeFinished = onCommitPoseEdit,
                valueRange = -0.05f..0.05f,
                valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 3)} m" },
                precisionStep = 0.005f,
                defaultValue = 0f,
                testTagPrefix = "poser_pelvis_height",
                sliderModifier = Modifier.testTag("poser_pelvis_height_slider"),
            )
        }

        // Body & Hand 2D Silhouette Header + View Switchers
        if (modifiedBones.isNotEmpty()) {
            ThemedAdaptiveKeyValueRow(
                rowVerticalAlignment = Alignment.CenterVertically,
                label = { labelModifier ->
                    ThemedSectionTitle(
                        title = stringResource(R.string.world_poser_silhouette_section_title),
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = pluralStringResource(
                            R.plurals.world_poser_modified_badge_legend,
                            modifiedBones.size,
                            modifiedBones.size,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = valueModifier.testTag("poser_silhouette_modified_count"),
                    )
                },
            )
        } else {
            ThemedSectionTitle(stringResource(R.string.world_poser_silhouette_section_title))
        }

        val activeSilhouetteTab = when {
            pickerView == PoserPickerView.BODY -> 0
            activeHandSide == BentoHandSide.LEFT -> 1
            else -> 2
        }
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = 0,
                    label = stringResource(R.string.world_poser_silhouette_back_to_body),
                    testTag = "poser_silhouette_body_tab",
                ),
                ThemedSegmentedOption(
                    value = 1,
                    label = stringResource(R.string.world_poser_silhouette_zoom_left_hand),
                    testTag = "poser_silhouette_left_hand_tab",
                ),
                ThemedSegmentedOption(
                    value = 2,
                    label = stringResource(R.string.world_poser_silhouette_zoom_right_hand),
                    testTag = "poser_silhouette_right_hand_tab",
                ),
            ),
            selectedValue = activeSilhouetteTab,
            onSelect = { tab ->
                when (tab) {
                    0 -> pickerView = PoserPickerView.BODY

                    1 -> {
                        pickerView = PoserPickerView.HAND
                        activeHandSide = BentoHandSide.LEFT
                        val targetBone = activeFinger.bonesFor(BentoHandSide.LEFT).first()
                        onSelectBoneAndGroup(targetBone, PoseBoneGroup.HANDS)
                    }

                    else -> {
                        pickerView = PoserPickerView.HAND
                        activeHandSide = BentoHandSide.RIGHT
                        val targetBone = activeFinger.bonesFor(BentoHandSide.RIGHT).first()
                        onSelectBoneAndGroup(targetBone, PoseBoneGroup.HANDS)
                    }
                }
            },
            compact = true,
        )

        when (pickerView) {
            PoserPickerView.BODY -> {
                PoserBodySilhouetteCanvas(
                    selectedBone = selectedBone,
                    selectedBoneLabel = selectedBoneLabel,
                    modifiedBones = modifiedBones,
                    ikMode = ikMode,
                    groundedFeet = groundedFeet,
                    onSelectNode = { node -> onSelectBoneAndGroup(node.boneName, node.group) },
                )
            }

            PoserPickerView.HAND -> {
                val sideLabel = stringResource(
                    if (activeHandSide == BentoHandSide.LEFT) {
                        R.string.world_poser_silhouette_zoom_left_hand
                    } else {
                        R.string.world_poser_silhouette_zoom_right_hand
                    },
                )
                PoserBentoHandCanvas(
                    side = activeHandSide,
                    sideLabel = sideLabel,
                    selectedBone = selectedBone,
                    selectedBoneLabel = selectedBoneLabel,
                    modifiedBones = modifiedBones,
                    onSelectNode = { node ->
                        node.finger?.let { activeFinger = it }
                        onSelectBoneAndGroup(node.boneName, PoseBoneGroup.HANDS)
                    },
                )

                val fingerLabel = stringResource(activeFinger.labelRes())
                val currentCurl = remember(poseState.rotations, activeHandSide, activeFinger) {
                    PoserBodySilhouetteMap.estimateFingerCurl(activeHandSide, activeFinger, poseState)
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_hand_finger_curl, fingerLabel),
                    value = currentCurl,
                    onValueChange = { curl ->
                        val rotations = PoserBodySilhouetteMap.computeFingerCurlRotations(
                            side = activeHandSide,
                            finger = activeFinger,
                            curlNormalized = curl,
                        )
                        onApplyBoneRotations(rotations)
                    },
                    onValueChangeFinished = onCommitPoseEdit,
                    valueRange = -0.35f..1f,
                    unit = SliderValueUnit.PERCENT,
                    valueFormatter = { "${(it * 100f).toInt()}%" },
                    precisionStep = 0.05f,
                    defaultValue = 0f,
                    testTagPrefix = "poser_finger_curl",
                    sliderModifier = Modifier.testTag("poser_finger_curl_slider"),
                )
            }
        }
    }
}

@Composable
private fun PoserBodySilhouetteCanvas(
    selectedBone: String,
    selectedBoneLabel: String,
    modifiedBones: Set<String>,
    ikMode: Boolean,
    groundedFeet: Set<IkLimb>,
    onSelectNode: (SilhouetteJointNode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val silhouetteBorderColor = look.wireframeInactiveBorderColor(cs)
    val symmetryAxisStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.dp)
    val silhouetteOutlineStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.2.dp)
    val ikEffectorStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.5.dp)
    val groundedRingStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
    val boneLinkColor = remember(cs, highContrast) {
        ColorContrast.resolveNonTextAccent(
            candidate = cs.outline,
            backdrop = cs.surfaceContainerHigh,
            preferredTintWeight = 0.7f,
            highContrast = highContrast,
        )
    }
    val unselectedJointColor = remember(cs, highContrast) {
        ColorContrast.resolveNonTextAccent(
            candidate = cs.onSurfaceVariant,
            backdrop = cs.surface,
            preferredTintWeight = 0.65f,
            highContrast = highContrast,
        )
    }
    val interactionSource = remember { MutableInteractionSource() }
    val nodes = PoserBodySilhouetteMap.BODY_JOINTS
    val links = PoserBodySilhouetteMap.BODY_LINKS
    val bodyModifiedCount = remember(modifiedBones) {
        nodes.count { it.boneName in modifiedBones }
    }
    val canvasCd = pluralStringResource(
        R.plurals.world_poser_silhouette_body_cd,
        bodyModifiedCount,
        selectedBoneLabel,
        bodyModifiedCount,
    )
    val nextActionLabel = stringResource(R.string.world_poser_silhouette_action_next_joint)
    val prevActionLabel = stringResource(R.string.world_poser_silhouette_action_prev_joint)

    val effectiveWindowHeightDp = currentLinkpointWindowClass().heightDp.dp
    val compactMaxHeight = resolveViewportBoundedCanvasMaxHeight(
        windowHeightDp = effectiveWindowHeightDp,
        compactHeightFraction = POSER_SILHOUETTE_COMPACT_HEIGHT_FRACTION,
        minHeight = 148.dp,
    )

    val dpadShape = MaterialTheme.shapes.medium
    Box(
        modifier = if (compactMaxHeight.isSpecified) {
            Modifier
                .fillMaxWidth()
                .viewportBoundedHeightIn(
                    availableMaxHeight = compactMaxHeight,
                    minHeight = 148.dp,
                    maxHeight = compactMaxHeight,
                )
        } else {
            Modifier
                .fillMaxWidth()
                // guardrail-allow-fixed-sheet-height: aspect-locked poser body silhouette canvas preview
                .heightIn(min = 190.dp, max = 270.dp)
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .aspectRatio(PoserBodySilhouetteMap.BODY_ASPECT_RATIO)
                .fillMaxSize()
                .testTag("poser_body_silhouette_canvas")
                .linkpointDpadCapture(
                    shape = dpadShape,
                    interactionSource = interactionSource,
                    baseStateDescription = selectedBoneLabel,
                    onCapturedKeyEvent = { event ->
                        if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                        val next = when (event.key) {
                            Key.DirectionUp -> PoserBodySilhouetteMap.nextBodyJointInDirection(selectedBone, 0, -1)
                            Key.DirectionDown -> PoserBodySilhouetteMap.nextBodyJointInDirection(selectedBone, 0, 1)
                            Key.DirectionLeft -> PoserBodySilhouetteMap.nextBodyJointInDirection(selectedBone, -1, 0)
                            Key.DirectionRight -> PoserBodySilhouetteMap.nextBodyJointInDirection(selectedBone, 1, 0)
                            else -> return@linkpointDpadCapture false
                        }
                        onSelectNode(next)
                        true
                    },
                )
                .semantics {
                    contentDescription = canvasCd
                    stateDescription = selectedBoneLabel
                    customActions = listOf(
                        CustomAccessibilityAction(nextActionLabel) {
                            val idx = nodes.indexOfFirst { it.boneName == selectedBone }.coerceAtLeast(0)
                            onSelectNode(nodes[(idx + 1) % nodes.size])
                            true
                        },
                        CustomAccessibilityAction(prevActionLabel) {
                            val idx = nodes.indexOfFirst { it.boneName == selectedBone }.coerceAtLeast(0)
                            onSelectNode(nodes[(idx - 1 + nodes.size) % nodes.size])
                            true
                        },
                    )
                }
                .pointerInput(nodes) {
                    detectTapGestures { offset ->
                        if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                        val normX = offset.x / size.width.toFloat()
                        val normY = offset.y / size.height.toFloat()
                        val hit = PoserBodySilhouetteMap.hitTestBodyJoint(normX, normY)
                        if (hit != null) {
                            onSelectNode(hit)
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val nodeByName = nodes.associateBy { it.boneName }

            // Center symmetry axis
            drawLine(
                color = silhouetteBorderColor,
                start = Offset(w * 0.5f, h * 0.04f),
                end = Offset(w * 0.5f, h * 0.96f),
                strokeWidth = symmetryAxisStrokeWidth.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )

            // Anatomical head & torso silhouette backdrop
            val silhouetteOutlineStrokePx = silhouetteOutlineStrokeWidth.toPx()
            drawCircle(
                color = cs.surfaceContainerHigh,
                radius = w * 0.11f,
                center = Offset(w * 0.50f, h * 0.10f),
            )
            drawCircle(
                color = silhouetteBorderColor,
                radius = w * 0.11f,
                center = Offset(w * 0.50f, h * 0.10f),
                style = Stroke(width = silhouetteOutlineStrokePx),
            )
            drawPolygonOutline(
                points = PoserBodySilhouetteMap.BODY_OUTLINE_TORSO,
                width = w,
                height = h,
                fillColor = cs.surfaceContainerHigh,
                strokeColor = silhouetteBorderColor,
                strokeWidth = silhouetteOutlineStrokePx,
            )

            // Skeleton bone links
            drawSkeletonLinks(
                links = links,
                nodeByName = nodeByName,
                width = w,
                height = h,
                color = boneLinkColor,
                strokeWidth = 2.5.dp.toPx(),
            )

            // Joint dots + modified badges + IK effector rings
            val baseRadius = 6.5.dp.toPx()
            val selectedRadius = 9.dp.toPx()
            for (node in nodes) {
                val center = Offset(node.u * w, node.v * h)
                val isSelected = node.boneName == selectedBone
                val isModified = node.boneName in modifiedBones
                val isGrounded = node.ikLimb != null && node.ikLimb in groundedFeet
                val isIkEffector = ikMode && node.ikLimb != null
                val r = if (isSelected) selectedRadius else baseRadius

                if (isGrounded) {
                    drawCircle(
                        color = cs.tertiary,
                        radius = r + 4.dp.toPx(),
                        center = center,
                        style = Stroke(width = groundedRingStrokeWidth.toPx()),
                    )
                }

                if (isIkEffector) {
                    val dr = r + 2.dp.toPx()
                    val diamond = Path().apply {
                        moveTo(center.x, center.y - dr)
                        lineTo(center.x + dr, center.y)
                        lineTo(center.x, center.y + dr)
                        lineTo(center.x - dr, center.y)
                        close()
                    }
                    drawPath(
                        path = diamond,
                        color = if (isSelected) cs.primary else cs.secondary,
                    )
                    drawPath(
                        path = diamond,
                        color = cs.surface,
                        style = Stroke(width = ikEffectorStrokeWidth.toPx(), join = StrokeJoin.Round),
                    )
                } else {
                    drawCircle(
                        color = cs.surface,
                        radius = r + 1.8.dp.toPx(),
                        center = center,
                    )
                    drawCircle(
                        color = when {
                            isSelected -> cs.primary
                            isModified -> cs.tertiary
                            else -> unselectedJointColor
                        },
                        radius = r,
                        center = center,
                    )
                }

                if (isModified) {
                    drawCircle(
                        color = cs.surface,
                        radius = 3.6.dp.toPx(),
                        center = Offset(center.x + r * 0.85f, center.y - r * 0.85f),
                    )
                    drawCircle(
                        color = cs.tertiary,
                        radius = 2.5.dp.toPx(),
                        center = Offset(center.x + r * 0.85f, center.y - r * 0.85f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PoserBentoHandCanvas(
    side: BentoHandSide,
    sideLabel: String,
    selectedBone: String,
    selectedBoneLabel: String,
    modifiedBones: Set<String>,
    onSelectNode: (SilhouetteJointNode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val silhouetteBorderColor = look.wireframeInactiveBorderColor(cs)
    val palmOutlineStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.3.dp)
    val handBoneLinkColor = remember(cs, highContrast) {
        ColorContrast.resolveNonTextAccent(
            candidate = cs.outline,
            backdrop = cs.surfaceContainerHigh,
            preferredTintWeight = 0.75f,
            highContrast = highContrast,
        )
    }
    val handUnselectedJointColor = remember(cs, highContrast) {
        ColorContrast.resolveNonTextAccent(
            candidate = cs.onSurfaceVariant,
            backdrop = cs.surface,
            preferredTintWeight = 0.65f,
            highContrast = highContrast,
        )
    }
    val interactionSource = remember { MutableInteractionSource() }
    val nodes = remember(side) { PoserBodySilhouetteMap.handJointsFor(side) }
    val links = remember(side) { PoserBodySilhouetteMap.handLinksFor(side) }
    val palmOutline = remember(side) { PoserBodySilhouetteMap.palmOutlineFor(side) }
    val handModifiedCount = remember(nodes, modifiedBones) {
        nodes.count { it.boneName in modifiedBones }
    }
    val canvasCd = pluralStringResource(
        R.plurals.world_poser_silhouette_hand_cd,
        handModifiedCount,
        sideLabel,
        selectedBoneLabel,
        handModifiedCount,
    )
    val nextActionLabel = stringResource(R.string.world_poser_silhouette_action_next_joint)
    val prevActionLabel = stringResource(R.string.world_poser_silhouette_action_prev_joint)

    val effectiveWindowHeightDp = currentLinkpointWindowClass().heightDp.dp
    val compactMaxHeight = resolveViewportBoundedCanvasMaxHeight(
        windowHeightDp = effectiveWindowHeightDp,
        compactHeightFraction = POSER_SILHOUETTE_COMPACT_HEIGHT_FRACTION,
        minHeight = 148.dp,
    )

    val dpadShape = MaterialTheme.shapes.medium
    Box(
        modifier = if (compactMaxHeight.isSpecified) {
            Modifier
                .fillMaxWidth()
                .viewportBoundedHeightIn(
                    availableMaxHeight = compactMaxHeight,
                    minHeight = 148.dp,
                    maxHeight = compactMaxHeight,
                )
        } else {
            Modifier
                .fillMaxWidth()
                // guardrail-allow-fixed-sheet-height: aspect-locked Bento hand diagram canvas preview
                .heightIn(min = 180.dp, max = 250.dp)
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .aspectRatio(PoserBodySilhouetteMap.HAND_ASPECT_RATIO)
                .fillMaxSize()
                .testTag("poser_bento_hand_canvas")
                .linkpointDpadCapture(
                    shape = dpadShape,
                    interactionSource = interactionSource,
                    baseStateDescription = selectedBoneLabel,
                    onCapturedKeyEvent = { event ->
                        if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                        val next = when (event.key) {
                            Key.DirectionUp -> PoserBodySilhouetteMap.nextHandJointInDirection(side, selectedBone, 0, -1)
                            Key.DirectionDown -> PoserBodySilhouetteMap.nextHandJointInDirection(side, selectedBone, 0, 1)
                            Key.DirectionLeft -> PoserBodySilhouetteMap.nextHandJointInDirection(side, selectedBone, -1, 0)
                            Key.DirectionRight -> PoserBodySilhouetteMap.nextHandJointInDirection(side, selectedBone, 1, 0)
                            else -> return@linkpointDpadCapture false
                        }
                        onSelectNode(next)
                        true
                    },
                )
                .semantics {
                    contentDescription = canvasCd
                    stateDescription = selectedBoneLabel
                    customActions = listOf(
                        CustomAccessibilityAction(nextActionLabel) {
                            val idx = nodes.indexOfFirst { it.boneName == selectedBone }.coerceAtLeast(0)
                            onSelectNode(nodes[(idx + 1) % nodes.size])
                            true
                        },
                        CustomAccessibilityAction(prevActionLabel) {
                            val idx = nodes.indexOfFirst { it.boneName == selectedBone }.coerceAtLeast(0)
                            onSelectNode(nodes[(idx - 1 + nodes.size) % nodes.size])
                            true
                        },
                    )
                }
                .pointerInput(side, nodes) {
                    detectTapGestures { offset ->
                        if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                        val normX = offset.x / size.width.toFloat()
                        val normY = offset.y / size.height.toFloat()
                        val hit = PoserBodySilhouetteMap.hitTestHandJoint(side, normX, normY)
                        if (hit != null) {
                            onSelectNode(hit)
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val nodeByName = nodes.associateBy { it.boneName }

            drawPolygonOutline(
                points = palmOutline,
                width = w,
                height = h,
                fillColor = cs.surfaceContainerHigh,
                strokeColor = silhouetteBorderColor,
                strokeWidth = palmOutlineStrokeWidth.toPx(),
            )
            drawSkeletonLinks(
                links = links,
                nodeByName = nodeByName,
                width = w,
                height = h,
                color = handBoneLinkColor,
                strokeWidth = 2.4.dp.toPx(),
            )

            val baseRadius = 6.dp.toPx()
            val selectedRadius = 8.5.dp.toPx()
            for (node in nodes) {
                val center = Offset(node.u * w, node.v * h)
                val isSelected = node.boneName == selectedBone
                val isModified = node.boneName in modifiedBones
                val r = if (isSelected) selectedRadius else baseRadius

                drawCircle(
                    color = cs.surface,
                    radius = r + 1.8.dp.toPx(),
                    center = center,
                )
                drawCircle(
                    color = when {
                        isSelected -> cs.primary
                        isModified -> cs.tertiary
                        else -> handUnselectedJointColor
                    },
                    radius = r,
                    center = center,
                )
                if (isModified) {
                    drawCircle(
                        color = cs.surface,
                        radius = 3.2.dp.toPx(),
                        center = Offset(center.x + r * 0.85f, center.y - r * 0.85f),
                    )
                    drawCircle(
                        color = cs.tertiary,
                        radius = 2.2.dp.toPx(),
                        center = Offset(center.x + r * 0.85f, center.y - r * 0.85f),
                    )
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPolygonOutline(
    points: List<SilhouettePoint2D>,
    width: Float,
    height: Float,
    fillColor: androidx.compose.ui.graphics.Color,
    strokeColor: androidx.compose.ui.graphics.Color,
    strokeWidth: Float,
) {
    if (points.size < 3) return
    val path = Path().apply {
        moveTo(points[0].u * width, points[0].v * height)
        for (i in 1 until points.size) {
            lineTo(points[i].u * width, points[i].v * height)
        }
        close()
    }
    drawPath(path = path, color = fillColor)
    drawPath(
        path = path,
        color = strokeColor,
        style = Stroke(width = strokeWidth, join = StrokeJoin.Round),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSkeletonLinks(
    links: List<SilhouetteBoneLink>,
    nodeByName: Map<String, SilhouetteJointNode>,
    width: Float,
    height: Float,
    color: androidx.compose.ui.graphics.Color,
    strokeWidth: Float,
) {
    for (link in links) {
        val from = nodeByName[link.fromBone] ?: continue
        val to = nodeByName[link.toBone] ?: continue
        drawLine(
            color = color,
            start = Offset(from.u * width, from.v * height),
            end = Offset(to.u * width, to.v * height),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
}

private fun BentoFinger.labelRes(): Int = when (this) {
    BentoFinger.THUMB -> R.string.world_poser_finger_thumb
    BentoFinger.INDEX -> R.string.world_poser_finger_index
    BentoFinger.MIDDLE -> R.string.world_poser_finger_middle
    BentoFinger.RING -> R.string.world_poser_finger_ring
    BentoFinger.PINKY -> R.string.world_poser_finger_pinky
}
