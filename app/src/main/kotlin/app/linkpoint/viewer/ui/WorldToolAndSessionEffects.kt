package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.BuildSelectionFilterEvaluator
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

@Composable
internal fun WorldScreenState.SyncViewportGizmoEffects() {
    val buildGridSettings = host.buildGridSettings.collectAsStateWithLifecycle().value
    val primaryFullId = if (activeTool == ActiveWorldTool.BUILD_STUDIO) {
        buildStudioTarget?.first?.obj?.fullId
    } else {
        null
    }
    val isBuildLocked = if (primaryFullId != null) {
        val isBuildLockedFlow = remember(host.session, primaryFullId) {
            host.session.objectProperties
                .map { propsMap ->
                    ObjectPermissionsLogic.isObjectLocked(propsMap[primaryFullId]?.ownerMask ?: 0L)
                }
                .distinctUntilChanged()
        }
        val initialLocked = ObjectPermissionsLogic.isObjectLocked(
            host.session.objectProperties.value[primaryFullId]?.ownerMask ?: 0L,
        )
        isBuildLockedFlow.collectAsStateWithLifecycle(initialValue = initialLocked).value
    } else {
        false
    }
    val terrainParcel = if (activeTool == ActiveWorldTool.TERRAIN_SCULPT) {
        host.session.parcel.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val terrainRegion = if (activeTool == ActiveWorldTool.TERRAIN_SCULPT) {
        host.session.region.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val terrainGroups = if (activeTool == ActiveWorldTool.TERRAIN_SCULPT) {
        host.session.groups.collectAsStateWithLifecycle().value
    } else {
        emptyList()
    }
    val terrainCanTerraform = if (activeTool == ActiveWorldTool.TERRAIN_SCULPT) {
        host.session.canTerraformCurrentParcel(parcel = terrainParcel, region = terrainRegion)
    } else {
        true
    }
    val terrainActionLabel = androidx.compose.ui.res.stringResource(terrainSculptAction.labelRes())
    val poserGroundedFeet by host.avatarPoser.groundedFeet.collectAsStateWithLifecycle()
    LaunchedEffect(
        renderer,
        activeTool,
        gizmoMode,
        buildGridSettings,
        buildReferenceLocalId,
        measurePointA,
        measurePointB,
        measureShowAvatarSilhouette,
        measureAvatarHeightMeters,
        buildStudioTarget,
        buildMultiSelectMode,
        buildMultiSelectedIds,
        buildEditLinkedMode,
        buildSoundRadiusPreview,
        poserSelectedGroup,
        poserSelectedBone,
        poserIkMode,
        poserGroundedFeet,
        avatarPoseState,
        isBuildLocked,
        density.density,
        terrainActionLabel,
        terrainSculptRadiusMeters,
        terrainSculptStrength,
        terrainSculptCameraMode,
        terrainSculptSampleMode,
        terrainCanTerraform,
        terrainGroups.size,
        terrainSculptLockedHeight,
    ) {
        val selectedBuildIds = when {
            buildMultiSelectedIds.isNotEmpty() -> buildMultiSelectedIds
            buildStudioTarget?.first?.obj != null -> listOf(buildStudioTarget!!.first!!.obj.localId)
            else -> emptyList()
        }
        val resolvedReferenceLocalId = buildReferenceLocalId?.takeIf { it in selectedBuildIds }
            ?: selectedBuildIds.lastOrNull()
        val kind = when (activeTool) {
            ActiveWorldTool.BUILD_STUDIO -> ViewportGizmoKind.BUILD_STUDIO
            ActiveWorldTool.POSER -> ViewportGizmoKind.AVATAR_POSER
            ActiveWorldTool.TERRAIN_SCULPT -> ViewportGizmoKind.TERRAIN_SCULPT
            else -> ViewportGizmoKind.NONE
        }
        renderer.configureGizmo(
            ViewportGizmoConfig(
                kind = kind,
                mode = gizmoMode,
                coordFrame = GizmoCoordFrame.fromBuildCoordinateFrame(buildGridSettings.frame),
                snapEnabled = buildGridSettings.snapEnabled,
                gridSnapMeters = buildGridSettings.effectiveLinearStepMeters,
                angleSnapDegrees = buildGridSettings.rotationStepDegrees,
                scaleSnapMeters = buildGridSettings.effectiveLinearStepMeters,
                isObjectLocked = isBuildLocked,
                buildEditLinkedMode = buildEditLinkedMode,
                buildMultiSelectMode = buildMultiSelectMode,
                selectedLocalIds = selectedBuildIds,
                poserGroup = poserSelectedGroup,
                selectedBoneName = poserSelectedBone,
                avatarPoseState = avatarPoseState,
                poserIkMode = poserIkMode,
                groundedFeet = poserGroundedFeet,
                density = density.density,
                measurePointA = measurePointA,
                measurePointB = measurePointB,
                measureShowAvatarSilhouette = measureShowAvatarSilhouette,
                measureAvatarHeightMeters = measureAvatarHeightMeters,
                terrainActionLabel = terrainActionLabel,
                terrainRadiusMeters = terrainSculptRadiusMeters,
                terrainBaseSeconds = terrainStrengthToSeconds(terrainSculptStrength),
                terrainCameraMode = terrainSculptCameraMode,
                terrainSampleMode = terrainSculptSampleMode,
                terrainBlocked = !terrainCanTerraform,
                terrainLockedHeightMeters = if (terrainSculptAction == app.linkpoint.core.model.TerraformAction.FLATTEN) {
                    terrainSculptLockedHeight
                } else {
                    null
                },
                showLightRadius = buildGridSettings.showLightRadius,
                showSoundRadius = buildGridSettings.showSoundRadius,
                soundRadiusPreviewOverride = buildSoundRadiusPreview,
                showHiddenSelection = buildGridSettings.showHiddenSelection,
                referenceObjectLocalId = resolvedReferenceLocalId,
                editAxisAtRoot = buildGridSettings.editAxisAtRoot,
            ),
        )
    }
    LaunchedEffect(
        host,
        activeTool,
        buildStudioTarget,
        buildMultiSelectedIds,
    ) {
        val selectedFullId = if (activeTool == ActiveWorldTool.BUILD_STUDIO) {
            buildStudioTarget?.first?.obj?.fullId
                ?: buildMultiSelectedIds.firstOrNull()?.let { host.session.scene.get(it)?.fullId }
        } else {
            null
        }
        if (selectedFullId != null) {
            val _ = host.session.setPointAtTarget(
                targetId = selectedFullId,
                targetOffset = app.linkpoint.core.scene.Vec3.ZERO,
                pointAtType = app.linkpoint.core.net.PointAtTargetType.SELECT,
            )
        } else {
            val _ = host.session.clearPointAtTarget()
        }
    }
    DisposableEffect(host) {
        onDispose {
            val _ = host.session.clearPointAtTarget()
        }
    }
    LaunchedEffect(renderer, activeTool, buildBoxSelectMode) {
        val active = activeTool == ActiveWorldTool.BUILD_STUDIO && buildBoxSelectMode
        renderer.boxSelectModeEnabled = active
        if (!active) {
            buildMarqueeRect = null
            renderer.cancelActiveTouchGestures()
        }
        if (activeTool != ActiveWorldTool.BUILD_STUDIO) {
            buildBoxSelectMode = false
            buildCopySelectionMode = false
        }
    }
    AccessibleAutoDismissEffect(
        key = terrainSculptUndoFeedback,
        active = terrainSculptUndoFeedback != null,
        baseTimeoutMs = 2_400L,
        onDismiss = { terrainSculptUndoFeedback = null },
    )
}

@Composable
internal fun WorldScreenState.SyncTimelapseRecordingState() {
    LaunchedEffect(renderer) {
        renderer.videoRecordingState.collect { snapshot ->
            val timelapseActive = snapshot.isRecording && snapshot.isTimelapseMode
            if (isTimelapseRecordingActive != timelapseActive) {
                isTimelapseRecordingActive = timelapseActive
            }
        }
    }
    DisposableEffect(renderer) {
        onDispose {
            isTimelapseRecordingActive = false
        }
    }
}

@Composable
internal fun WorldScreenState.WorldToolAndSessionEffects() {
    val buildGridSettings = host.buildGridSettings.collectAsStateWithLifecycle().value
    val quickTouchEnabled = host.quickTouchEnabled.collectAsStateWithLifecycle().value
    LaunchedEffect(renderer, activeTool, buildEditLinkedMode, buildGridSettings, quickTouchEnabled) {
        // Sync Build Studio selection filter and enclosed-only marquee mode with the renderer.
        val buildSelectionActive = activeTool == ActiveWorldTool.BUILD_STUDIO && !quickTouchEnabled
        renderer.buildModeSelectionActive = buildSelectionActive
        renderer.buildSelectBySurrounding = buildSelectionActive && buildGridSettings.selectBySurrounding
        val hasActiveBuildFilters = buildSelectionActive && buildGridSettings.hasActiveSelectionFilters
        renderer.buildPickCandidateFilter = if (hasActiveBuildFilters) {
            { candidate, rayOrigin ->
                val target = BuildSelectionFilterEvaluator.resolveTargetObject(
                    obj = candidate,
                    scene = host.session.scene,
                    editLinkedMode = buildEditLinkedMode,
                )
                val inspectInfo = host.session.objectPropertiesFor(target.localId, target.fullId)
                val targetPos = host.session.scene.worldTransform(target)?.first ?: target.position
                val originPos = host.session.agentPosition.value ?: rayOrigin
                val isGroupMember = inspectInfo?.groupId?.let { gid ->
                    host.session.groups.value.any { it.id == gid }
                } == true
                BuildSelectionFilterEvaluator.isSelectable(
                    obj = target,
                    settings = buildGridSettings,
                    selfAgentId = host.session.selfId,
                    inspectInfo = inspectInfo,
                    originPosition = originPos,
                    objectPosition = targetPos,
                    isGroupMember = isGroupMember,
                )
            }
        } else {
            null
        }
    }
    val parcelHighlightedLocalIds by host.session.parcelHighlightedLocalIds.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, selectedPick, buildStudioTarget, buildMultiSelectedIds, quickBuyTarget, sharedMediaTarget) {
        val ids = LinkedHashSet<Long>()
        selectedPick?.obj?.localId?.let { ids += it }
        buildStudioTarget?.first?.obj?.localId?.let { ids += it }
        ids += buildMultiSelectedIds
        quickBuyTarget?.obj?.localId?.let { ids += it }
        sharedMediaTarget?.hit?.obj?.localId?.let { ids += it }
        renderer.selectedLocalIds = ids
    }
    LaunchedEffect(renderer, parcelHighlightedLocalIds) {
        renderer.parcelHighlightedLocalIds = parcelHighlightedLocalIds
    }
    DisposableEffect(renderer, host) {
        renderer.setGizmoCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = transform@{ updates, isFinal, beforePositions ->
                    if (activeTool != ActiveWorldTool.BUILD_STUDIO || gizmoMode == GizmoMode.MEASURE) return@transform
                    if (host.session.state.value == ConnectionState.CONNECTED && updates.isNotEmpty()) {
                        if (updates.size == 1) {
                            val u = updates.first()
                            host.session.editObjectTransform(
                                localId = u.localId,
                                position = u.position,
                                rotationXyz = u.rotation?.toPackedXyz(),
                                scale = u.scale,
                            )
                        } else {
                            host.session.editObjectTransformsBatch(
                                updates.map { u ->
                                    app.linkpoint.core.net.Messages.ObjectTransformUpdate(
                                        localId = u.localId,
                                        position = u.position,
                                        rotationXyz = u.rotation?.toPackedXyz(),
                                        scale = u.scale,
                                    )
                                },
                            )
                        }
                    }
                    if (isFinal && beforePositions.isNotEmpty()) {
                        val afterPositions = updates.mapNotNull { u ->
                            u.position?.let { u.localId to it }
                        }.toMap()
                        if (afterPositions.isNotEmpty()) {
                            buildBatchPositionHistory.record(
                                BuildBatchPositionTransition(
                                    label = "Gizmo",
                                    beforePositions = beforePositions,
                                    afterPositions = afterPositions,
                                ),
                            )
                        }
                    }
                    buildExternalTransformSyncRevision += 1
                },
                onPoserSelectBone = { boneName ->
                    poserSelectedBone = boneName
                    app.linkpoint.core.scene.PoseBoneGroup.findGroupForBone(boneName)?.let { group ->
                        poserSelectedGroup = group
                    }
                },
                onPoserBoneDrag = { boneName, rotation, isFinal ->
                    host.avatarPoser.setAvatarPoseBone(boneName, rotation.clamped())
                    if (isFinal) {
                        host.avatarPoser.commitAvatarPoseEdit()
                    }
                },
                onPoserIkSolve = { boneRotations, isFinal ->
                    host.avatarPoser.setAvatarPoseBones(boneRotations, applyMirror = false)
                    if (isFinal) {
                        host.avatarPoser.commitAvatarPoseEdit()
                    }
                },
                onMeasurePinDrag = { pin, worldPoint, _ ->
                    when (pin) {
                        app.linkpoint.viewer.world.shared.MeasurePinId.POINT_A -> measurePointA = worldPoint
                        app.linkpoint.viewer.world.shared.MeasurePinId.POINT_B -> measurePointB = worldPoint
                    }
                },
                onTerrainSculptStroke = { worldPoint, seconds, pressure ->
                    terrainSculptLiveElevation = worldPoint.z
                    terrainSculptStylusPressure = pressure
                    if (host.session.state.value == ConnectionState.CONNECTED) {
                        val lockedHeight = if (terrainSculptAction == app.linkpoint.core.model.TerraformAction.FLATTEN) {
                            terrainSculptLockedHeight
                        } else {
                            null
                        }
                        val _ = host.session.terraformLand(
                            action = terrainSculptAction,
                            brushSize = terrainSculptBrushSize,
                            seconds = seconds,
                            radiusMeters = terrainSculptRadiusMeters,
                            target = worldPoint,
                            height = lockedHeight,
                        )
                    }
                },
                onTerrainSampleHeight = { sampledZ ->
                    terrainSculptLockedHeight = sampledZ
                    terrainSculptLiveElevation = sampledZ
                    terrainSculptSampleMode = false
                    terrainSculptAction = app.linkpoint.core.model.TerraformAction.FLATTEN
                },
                onTerrainHoverUpdate = { worldPoint, pressure ->
                    if (worldPoint != null) {
                        terrainSculptLiveElevation = worldPoint.z
                    }
                    terrainSculptStylusPressure = pressure
                },
                onHapticEvent = { event ->
                    val _ =
                        host.worldHaptics.dispatch(
                            with(app.linkpoint.viewer.world.AppWorldHostBridge) {
                                event.toWorldHapticEvent()
                            },
                        )
                },
            ),
        )
        onDispose {
            renderer.setGizmoCallbacks(null)
        }
    }
    LaunchedEffect(activeTool) {
        if (previousActiveTool == ActiveWorldTool.PLACES && activeTool != ActiveWorldTool.PLACES) {
            host.closePlacesDrawer()
        }
        if (activeTool != ActiveWorldTool.PLACES) {
            placesDestinationsExpanded = false
        }
        previousActiveTool = activeTool
        host.reportWorldTool(activeTool.name)
    }
    LaunchedEffect(isSplitCockpitDocked, isDesktopFloatersActive) {
        if ((isSplitCockpitDocked || isDesktopFloatersActive) && activeTool == ActiveWorldTool.VOICE_MIXER) {
            activeTool = ActiveWorldTool.NONE
        }
    }
    LaunchedEffect(renderer, sitCamera) {
        val cfg = sitCamera
        if (cfg != null) {
            renderer.cameraRig.applySitCamera(
                eyeOffset = cfg.cameraEyeOffset,
                atOffset = cfg.cameraAtOffset,
                forceMouselook = cfg.forceMouselook,
                targetId = cfg.targetId,
            )
        } else {
            renderer.cameraRig.clearSitCamera()
        }
    }
    LaunchedEffect(renderer, followCam) {
        renderer.cameraRig.applyFollowCam(followCam)
    }
    LaunchedEffect(renderer, cameraConstraintPlane) {
        renderer.cameraRig.applyCameraConstraint(cameraConstraintPlane)
    }
    LaunchedEffect(renderer, disableCameraConstraints) {
        renderer.cameraRig.setDisableCameraConstraints(disableCameraConstraints)
    }
    val flycamSpeedMetersPerSec = host.flycamSpeedMetersPerSec.collectAsStateWithLifecycle().value
    val flycamFeathering = host.flycamFeathering.collectAsStateWithLifecycle().value
    val flycamAutoLeveling = host.flycamAutoLeveling.collectAsStateWithLifecycle().value
    val flycamEnabled = host.flycamEnabled.collectAsStateWithLifecycle().value
    LaunchedEffect(renderer, flycamSpeedMetersPerSec, flycamFeathering, flycamAutoLeveling) {
        renderer.cameraRig.flycamSpeedMetersPerSec = flycamSpeedMetersPerSec
        renderer.cameraRig.flycamFeathering = flycamFeathering
        renderer.cameraRig.flycamAutoLeveling = flycamAutoLeveling
    }
    LaunchedEffect(renderer, host) {
        renderer.cameraRig.modeFlow.collect { mode ->
            host.syncFlycamActive(mode == app.linkpoint.core.scene.CameraMode.FLYCAM)
        }
    }
    LaunchedEffect(renderer, host, flycamEnabled) {
        val rigIsFlycam = renderer.cameraRig.mode == app.linkpoint.core.scene.CameraMode.FLYCAM
        if (flycamEnabled != rigIsFlycam) {
            renderer.cameraRig.selectMode(
                target = if (flycamEnabled) {
                    app.linkpoint.core.scene.CameraMode.FLYCAM
                } else {
                    app.linkpoint.core.scene.CameraMode.ORBIT
                },
                avatarYaw = host.session.bodyYawRadians,
            )
            host.syncFlycamActive(renderer.cameraRig.mode == app.linkpoint.core.scene.CameraMode.FLYCAM)
        }
    }
    LaunchedEffect(deviceTier, effectiveBatterySaver, thermalProtectionActive) {
        val clampedFormat = SnapshotCapture.clampFormatForDevice(
            format = selectedSnapshotFormat,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive,
        )
        if (clampedFormat != selectedSnapshotFormat) {
            selectedSnapshotFormat = clampedFormat
        }
        val clampedSnapshot = SnapshotCapture.clampResolutionForTier(selectedSnapshotResolution, deviceTier)
        if (clampedSnapshot != selectedSnapshotResolution) {
            selectedSnapshotResolution = clampedSnapshot
        }
        val clampedCustomSize = SnapshotCapture.clampCustomSizeForTier(customSnapshotSize, deviceTier)
        if (clampedCustomSize != customSnapshotSize) {
            customSnapshotSize = clampedCustomSize
        }
        val clampedVideo = VideoResolution.clampForTier(selectedVideoResolution, deviceTier)
        if (clampedVideo != selectedVideoResolution) {
            selectedVideoResolution = clampedVideo
        }
    }
    WorldVideoRecordingSideEffects(
        videoRecordingStateFlow = renderer.videoRecordingState,
        context = ctx,
        isFreezeFrameEnabled = { freezeFrameEnabled },
        onDisableFreezeFrame = { setFreezeFrameEnabled(false) },
        getCaptureStatus = { captureStatus },
        onCaptureStatusChange = { captureStatus = it },
        onHaptic = performHaptic,
    )
    LaunchedEffect(renderer) {
        renderer.videoRecordingState.collect { snapshot ->
            if (!snapshot.isRecording && !snapshot.isBusy) {
                if (skyHyperlapseRestoreState != null) {
                    restoreSkyHyperlapseEnvironment()
                }
                if (timelapseDimScreenDismissed) {
                    timelapseDimScreenDismissed = false
                }
            }
        }
    }
    DisposableEffect(renderer) {
        onDispose {
            if (skyHyperlapseRestoreState != null) {
                restoreSkyHyperlapseEnvironment()
            }
        }
    }
    LaunchedEffect(renderer) {
        renderer.freezeFrameEnabled = freezeFrameEnabled
    }
    LaunchedEffect(activeTeleport) {
        if (activeTeleport != null && freezeFrameEnabled) {
            setFreezeFrameEnabled(false)
        }
    }
    DisposableEffect(snapshotPreviewBitmap) {
        val current = snapshotPreviewBitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    RecycleBitmapOnDispose(snapshotPreviewBeforeBitmap)
    DisposableEffect(Unit) {
        onDispose {
            clearContactSheetStudio()
        }
    }
    LaunchedEffect(connectionState) {
        if (connectionState == ConnectionState.DISCONNECTED) {
            detachedSessionHuds = emptyList()
        }
    }
    LaunchedEffect(displayedHud, isSuppressingHudForSnapshot) {
        if (displayedHud == null && !isSuppressingHudForSnapshot && hudLowerOffsetActive) {
            hudLowerOffsetActive = false
        }
    }
    LaunchedEffect(renderer, hudOverlayLayout, hudLowerOffsetActive) {
        val effectiveTopPadding = if (hudLowerOffsetActive) {
            maxOf(hudOverlayLayout.topPadding, ONE_HANDED_LOWER_HUD_TOP_PADDING)
        } else {
            hudOverlayLayout.topPadding
        }
        renderer.setGlobalHudLayout(
            globalScale = hudOverlayLayout.globalScale,
            paddingH = hudOverlayLayout.horizontalPadding,
            paddingTop = effectiveTopPadding,
            paddingBottom = hudOverlayLayout.bottomPadding,
        )
        hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
    }
    LaunchedEffect(activeTool) {
        if (activeTool != prevActiveTool) {
            if (activeTool != ActiveWorldTool.NONE) {
                performUiAudio(UiInteractionSound.DRAWER_OPEN)
            } else if (prevActiveTool != ActiveWorldTool.NONE) {
                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            }
        }
        if (activeTool != ActiveWorldTool.NONE) {
            val _ = runCatching { activeDrawerFocusRequester.requestFocus() }
        } else if (prevActiveTool != ActiveWorldTool.NONE && !showSnapshotPreview) {
            if (!isDesktopFloatersActive || desktopDockedToolOverlayBridge == null) {
                val restoreTarget = lastToolTriggerFocus ?: toolsMenuTriggerFocusRequester
                val _ = runCatching { restoreTarget.requestFocus() }
            }
        }
        prevActiveTool = activeTool
    }
    LaunchedEffect(camControlsExpanded) {
        if (camControlsExpanded != prevCamControlsExpanded) {
            if (camControlsExpanded) {
                performUiAudio(UiInteractionSound.DRAWER_OPEN)
            } else {
                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            }
        }
        if (camControlsExpanded) {
            val _ = runCatching { activeDrawerFocusRequester.requestFocus() }
        } else if (prevCamControlsExpanded && activeTool == ActiveWorldTool.NONE && !showSnapshotPreview) {
            if (!isDesktopFloatersActive || desktopDockedToolOverlayBridge == null) {
                val restoreTarget = lastToolTriggerFocus ?: toolsMenuTriggerFocusRequester
                val _ = runCatching { restoreTarget.requestFocus() }
            }
        }
        prevCamControlsExpanded = camControlsExpanded
    }
    LaunchedEffect(activeTool, camControlsExpanded) {
        if (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT || camControlsExpanded) {
            dockedDetent = DockedViewportDetent.EXPANDED
            lastNonPeekDetent = DockedViewportDetent.EXPANDED
            dockedDragDeltaPx = 0f
            isDockedDragging = false
        }
    }
    LaunchedEffect(isActive) {
        if (wasActiveForPlaces && !isActive && activeTool == ActiveWorldTool.PLACES) {
            activeTool = ActiveWorldTool.NONE
            host.closePlacesDrawer()
        }
        wasActiveForPlaces = isActive
    }

    LaunchedEffect(isActive, placesDrawerOpen) {
        if (isActive) {
            if (placesDrawerOpen && activeTool != ActiveWorldTool.PLACES) {
                openTool(ActiveWorldTool.PLACES)
            } else if (!placesDrawerOpen && activeTool == ActiveWorldTool.PLACES) {
                activeTool = ActiveWorldTool.NONE
            }
        }
    }

    LaunchedEffect(mcpWorldToolReq) {
        val req = mcpWorldToolReq ?: return@LaunchedEffect
        when (req.second.uppercase()) {
            "GESTURES" -> onOpenMoreDestination("GESTURES")

            "AREA_SEARCH" -> onOpenMoreDestination("AREA_SEARCH")

            "MCP_CENTER", "MCP_AGENT" -> onOpenMoreDestination("MCP_AGENT")

            "DIAGNOSTICS" -> onOpenMoreDestination("DIAGNOSTICS")

            "VOICE_MIXER" -> openOrToggleVoiceControls(toggle = false)

            else -> ActiveWorldTool.entries.firstOrNull { it.name.equals(req.second, ignoreCase = true) }?.let { target ->
                openTool(target)
            }
        }
        host.consumeWorldToolNavigation(req.first)
    }

    LaunchedEffect(pendingBuildStudioEdit) {
        val req = pendingBuildStudioEdit ?: return@LaunchedEffect
        val liveObj = host.session.scene.get(req.localId)
        if (liveObj != null) {
            sharedMediaTarget = null
            inspectAvatarAttachmentsTarget = null
            quickBuyTarget = null
            buildEditLinkedMode = false
            selectBuildStudioObject(liveObj, tab = req.initialTab)
            openTool(ActiveWorldTool.BUILD_STUDIO)
        }
        host.consumeBuildStudioEdit(req.requestId)
    }

    WorldPendingAttachmentFitterEffect()

    LaunchedEffect(pendingDesktopBuildCommand) {
        val req = pendingDesktopBuildCommand ?: return@LaunchedEffect
        when (req.command) {
            DesktopBuildCommand.TOGGLE_BUILD_TOOLS -> {
                toggleTool(ActiveWorldTool.BUILD_STUDIO)
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.MODE_FOCUS -> {
                val currentHit = buildStudioTarget?.first
                val currentTab = buildStudioTarget?.second
                if (currentTab == null || currentTab == BuildStudioTab.CREATE) {
                    buildStudioTarget = currentHit to BuildStudioTab.OBJECT
                }
                openTool(ActiveWorldTool.BUILD_STUDIO)
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.MODE_MOVE -> {
                gizmoMode = GizmoMode.TRANSLATE
                openTool(ActiveWorldTool.BUILD_STUDIO)
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.MODE_ROTATE -> {
                gizmoMode = GizmoMode.ROTATE
                openTool(ActiveWorldTool.BUILD_STUDIO)
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.MODE_STRETCH -> {
                gizmoMode = GizmoMode.SCALE
                openTool(ActiveWorldTool.BUILD_STUDIO)
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.UNDO,
            DesktopBuildCommand.REDO,
            -> {
                if (activeTool != ActiveWorldTool.BUILD_STUDIO) {
                    host.consumeDesktopBuildCommand(req.requestId)
                }
            }
        }
    }

    LaunchedEffect(zenMode) {
        if (zenMode) {
            camControlsExpanded = false
            activeTool = ActiveWorldTool.NONE
            hudMenuOpen = false
            clearHudLoupeSession()
            renderer.cancelActiveTouchGestures()
            selectedPick = null
            sharedMediaTarget = null
            inspectAvatarAttachmentsTarget = null
            quickBuyTarget = null
            hudEditLayoutMode = false
            hud2dEditLayoutMode = false
            active2dDragGuide = null
            hudPanExpanded = false
            diagnosticPickMode = false
            chatMiniFeedExpanded = false
            quickTouchBanner = null
            clearSnapshotPreview()
            clearContactSheetStudio()
            movementPadRevealed = false
            touchFirePressed = false
        }
    }
    val currentRegionId = currentRegion?.regionId
    val currentRegionHandle = currentRegion?.handle
    LaunchedEffect(currentRegionId, currentRegionHandle) {
        val previous = lastRegionIdentity
        val currentIdentity = regionIdentity
        if (currentIdentity != null) {
            val regionChanged = previous != null && (
                previous.second != currentIdentity.second ||
                    (previous.first != null && currentIdentity.first != null && previous.first != currentIdentity.first)
                )
            if (regionChanged) {
                if (freezeFrameEnabled) {
                    setFreezeFrameEnabled(false)
                }
                selectedPick = null
                sharedMediaTarget = null
                inspectAvatarAttachmentsTarget = null
                host.session.clearObjectMediaFocus()
                quickBuyTarget = null
                buildStudioTarget = null
                buildMultiSelectMode = false
                buildMultiSelectedIds = emptyList()
                buildEditLinkedMode = false
                buildBoxSelectMode = false
                buildMarqueeRect = null
                buildCopySelectionMode = false
                quickTouchBanner = null
                if (activeTool == ActiveWorldTool.BUILD_STUDIO) {
                    activeTool = ActiveWorldTool.NONE
                }
            }
            lastRegionIdentity = currentIdentity
        }
    }
    LaunchedEffect(connectionState) {
        if (connectionState == ConnectionState.DISCONNECTED || connectionState == ConnectionState.LOGGING_OUT) {
            applyOverlayState(WorldHudOverlayState(), nextPick = null)
            buildStudioTarget = null
            selectedScriptDebugObjectId = null
            buildMultiSelectMode = false
            buildMultiSelectedIds = emptyList()
            buildEditLinkedMode = false
            buildBoxSelectMode = false
            buildMarqueeRect = null
            buildCopySelectionMode = false
            sharedMediaTarget = null
            inspectAvatarAttachmentsTarget = null
            host.session.clearObjectMediaFocus()
            quickBuyTarget = null
            quickTouchBanner = null
            hudPanExpanded = false
            clearSnapshotPreview()
            clearContactSheetStudio()
            captureStatus = null
            if (freezeFrameEnabled) {
                setFreezeFrameEnabled(false)
            }
            movementPadRevealed = false
            lastRegionIdentity = null
        }
    }
    AccessibleAutoDismissEffect(
        key = captureStatus,
        active = !captureStatus.isNullOrBlank() && !capturingPhoto && !capturing360,
        baseTimeoutMs = 4_000L,
        containsText = true,
        containsControls = true,
        onDismiss = { captureStatus = null },
    )
    LaunchedEffect(renderer, rlvaEnabled, rlvaRestrictions, camMode, showHudsInMouselook) {
        if (!canOpenEepEditor(rlvaEnabled, host.session.rlva.canSetEnvironment())) {
            if (activeTool == ActiveWorldTool.EEP_EDITOR) {
                activeTool = ActiveWorldTool.NONE
            }
        }
        val rlvaAllowsHud = !rlvaEnabled || host.session.rlva.canShowHud()
        val canShowHuds = SharedHudControlCoordinator.canShowHuds(
            rlvaCanShowHud = rlvaAllowsHud,
            cameraMode = camMode,
            showHudsInMouselook = showHudsInMouselook,
        )
        if (!canShowHuds) {
            hudEditLayoutMode = false
            hudPanExpanded = false
        }
        renderer.onHudVisibilityPolicyChanged()
    }
    LaunchedEffect(pendingOpenEepEditor, rlvaEnabled, rlvaRestrictions) {
        if (pendingOpenEepEditor && host.auroraWeather.consumePendingOpenEepEditor()) {
            if (canOpenEepEditor(rlvaEnabled, host.session.rlva.canSetEnvironment())) {
                activeTool = ActiveWorldTool.EEP_EDITOR
            }
        }
    }

    LaunchedEffect(renderer, mouselookSelfVisibility, renderDebugFilter) {
        renderer.updateRenderDebugFilter { current ->
            current.copy(
                mouselookSelfVisibility = mouselookSelfVisibility,
                renderFriendsOnly = renderDebugFilter.renderFriendsOnly,
                showScriptedBeacons = renderDebugFilter.showScriptedBeacons,
                showTouchScriptedBeacons = renderDebugFilter.showTouchScriptedBeacons,
                showPhysicalBeacons = renderDebugFilter.showPhysicalBeacons,
                showSoundBeacons = renderDebugFilter.showSoundBeacons,
                showParticleBeacons = renderDebugFilter.showParticleBeacons,
                showMediaBeacons = renderDebugFilter.showMediaBeacons,
                highlightTransparent = renderDebugFilter.highlightTransparent,
                showWireframe = renderDebugFilter.showWireframe,
                showPhysicsShapes = renderDebugFilter.showPhysicsShapes,
                physicsOverlayRangeMeters = renderDebugFilter.physicsOverlayRangeMeters,
                physicsOverlayOpacity = renderDebugFilter.physicsOverlayOpacity,
                showReflectionProbes = renderDebugFilter.showReflectionProbes,
                renderMetadataMask = renderDebugFilter.renderMetadataMask,
                renderMetadataRangeMeters = renderDebugFilter.renderMetadataRangeMeters,
                beaconWidthMeters = renderDebugFilter.beaconWidthMeters,
                beaconRangeMeters = renderDebugFilter.beaconRangeMeters,
            )
        }
    }
    LaunchedEffect(renderer, diagnosticPickMode) {
        renderer.diagnosticPickMode = diagnosticPickMode
    }
    LaunchedEffect(renderer, dofTapFocusPickMode, activeTool, cinematicLook.dofEnabled) {
        val effectiveTapFocus = dofTapFocusPickMode &&
            activeTool == ActiveWorldTool.PHOTOTOOLS &&
            cinematicLook.dofEnabled
        if (!effectiveTapFocus && dofTapFocusPickMode) {
            dofTapFocusPickMode = false
            dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
        }
        renderer.tapFocusPickMode = effectiveTapFocus
        renderer.onTapFocusPick = if (effectiveTapFocus) {
            { pickResult ->
                performHaptic(HapticEffect.CONFIRM)
                val current = host.cinematicLook.value
                val clampedDist = app.linkpoint.core.scene.CinematicLook.clampTapFocusDistance(pickResult.distanceMeters)
                val target = app.linkpoint.core.scene.DofTapFocusTarget(
                    distanceMeters = clampedDist,
                    localId = pickResult.localId,
                    fullId = pickResult.fullId,
                    worldPoint = pickResult.worldPoint,
                    screenNormX = pickResult.screenNormX,
                    screenNormY = pickResult.screenNormY,
                    trackSubject = current.dofFocusMode == app.linkpoint.core.scene.DofFocusMode.TRACK_SUBJECT &&
                        (pickResult.localId != null || pickResult.fullId != null),
                    label = pickResult.label,
                )
                val nextRack = when (dofTapFocusCaptureSlot) {
                    DofTapFocusCaptureSlot.POINT_A -> current.dofRackFocus.copy(
                        pointADistanceMeters = clampedDist,
                        pointAScreenNormX = pickResult.screenNormX,
                        pointAScreenNormY = pickResult.screenNormY,
                        activePull = null,
                    )

                    DofTapFocusCaptureSlot.POINT_B -> current.dofRackFocus.copy(
                        pointBDistanceMeters = clampedDist,
                        pointBScreenNormX = pickResult.screenNormX,
                        pointBScreenNormY = pickResult.screenNormY,
                        activePull = null,
                    )

                    DofTapFocusCaptureSlot.ACTIVE -> current.dofRackFocus.copy(activePull = null)
                }
                val nextMode = if (target.trackSubject) {
                    app.linkpoint.core.scene.DofFocusMode.TRACK_SUBJECT
                } else {
                    app.linkpoint.core.scene.DofFocusMode.LOCKED
                }
                host.auroraWeather.updateCinematicLook(
                    current.copy(
                        dofEnabled = true,
                        dofFocusMode = nextMode,
                        dofFocusDistanceMeters = clampedDist,
                        dofTapFocusTarget = target,
                        dofRackFocus = nextRack,
                    ),
                )
                if (dofTapFocusCaptureSlot != DofTapFocusCaptureSlot.ACTIVE) {
                    dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
                }
            }
        } else {
            null
        }
    }
    LaunchedEffect(renderer, hudEditLayoutMode) { renderer.hudEditLayoutMode = hudEditLayoutMode }
    LaunchedEffect(developerMode) { if (!developerMode) diagnosticPickMode = false }
}

@Composable
private fun WorldScreenState.WorldPendingAttachmentFitterEffect() {
    LaunchedEffect(pendingAttachmentFitter) {
        val req = pendingAttachmentFitter ?: return@LaunchedEffect
        val liveObj = host.session.scene.get(req.localId)
        if (liveObj != null) {
            sharedMediaTarget = null
            inspectAvatarAttachmentsTarget = null
            quickBuyTarget = null
            attachmentFitterLocalId = liveObj.localId
            dockedDetent = DockedViewportDetent.COMPACT
            openTool(ActiveWorldTool.ATTACHMENT_FITTER)
        }
        host.consumeAttachmentFitter(req.requestId)
    }
}
