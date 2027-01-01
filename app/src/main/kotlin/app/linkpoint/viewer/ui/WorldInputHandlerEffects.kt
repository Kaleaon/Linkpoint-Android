package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.requestFocusSafely
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun WorldScreenState.WorldInputHandlerEffects() {
    LaunchedEffect(zoomInPressed) { if (zoomInPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }
    LaunchedEffect(zoomOutPressed) { if (zoomOutPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }
    LaunchedEffect(pitchUpPressed) { if (pitchUpPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }
    LaunchedEffect(pitchDownPressed) { if (pitchDownPressed) performHaptic(HapticEffect.MOVEMENT_PRESS) }

    LaunchedEffect(isSeated, isFlying, scriptControls.hasVerticalCapture) {
        if (!shouldShowVerticalButtons(isSeated, scriptControls) || (!isFlying && !scriptControls.hasVerticalCapture)) {
            upStepJob?.cancel()
            stepUp = 0
        }
    }
    LaunchedEffect(isSeated, scriptControls.hasCapturedControls) {
        if (shouldResetVehicleCockpitState(isSeated = isSeated, scriptControls = scriptControls)) {
            resetVehicleCockpitInputs(clearStandardPadPreference = true)
        }
    }
    LaunchedEffect(regionCrossingFailureCount) {
        if (regionCrossingFailureCount > 0L) {
            resetVehicleCockpitInputs(clearStandardPadPreference = false)
        }
    }
    LaunchedEffect(regionBorderGuard, vehicleCockpitState.autoSlowEnabled, vehicleCockpitState.latchedThrottle) {
        val previous = vehicleCockpitState
        val updated = applyVehicleAutoSlow(previous, regionBorderGuard)
        if (updated != previous) {
            vehicleCockpitState = updated
            if (!previous.autoSlowTriggered && updated.autoSlowTriggered) {
                performHaptic(HapticEffect.CHIP_TAP)
            }
        }
    }
    // Ensure rapid hardware nav-key taps (ACTION_DOWN + ACTION_UP between ticks) always produce a crisp step/turn.
    LaunchedEffect(host.worldInput, isWorldInputActive, renderer) {
        if (!isWorldInputActive) return@LaunchedEffect
        host.worldInput.movementPulses.collect { action ->
            if (renderer.cameraRig.mode == CameraMode.FLYCAM) return@collect
            when (remapHardwareMovementPulseForCameraMode(renderer.cameraRig.mode, action)) {
                WorldAction.MOVE_FORWARD -> pulseForwardStep(1, durationMs = KEY_TAP_PULSE_MS)
                WorldAction.MOVE_BACKWARD -> pulseForwardStep(-1, durationMs = KEY_TAP_PULSE_MS)
                WorldAction.STRAFE_LEFT -> pulseStrafeStep(1, durationMs = KEY_TAP_PULSE_MS)
                WorldAction.STRAFE_RIGHT -> pulseStrafeStep(-1, durationMs = KEY_TAP_PULSE_MS)
                WorldAction.TURN_LEFT -> pulseTurnStep(1, durationMs = KEY_TAP_PULSE_MS, orbitStepRad = KEY_TAP_TURN_RAD)
                WorldAction.TURN_RIGHT -> pulseTurnStep(-1, durationMs = KEY_TAP_PULSE_MS, orbitStepRad = KEY_TAP_TURN_RAD)
                WorldAction.JUMP_FLY_UP -> pulseVerticalStep(1, durationMs = KEY_TAP_PULSE_MS)
                WorldAction.CROUCH_FLY_DOWN -> pulseVerticalStep(-1, durationMs = KEY_TAP_PULSE_MS)
                else -> Unit
            }
        }
    }

    // Mouse scroll-wheel camera zoom gated on active world input.
    LaunchedEffect(host.worldInput, isWorldInputActive, renderer) {
        if (!isWorldInputActive) return@LaunchedEffect
        host.worldInput.mouseScrollZoom.collect { deltaMeters ->
            renderer.cameraRig.zoom(deltaMeters)
        }
    }

    // Hardware keypad escape requests (Menu, Soft Left, Soft Right) release 3D viewport focus to the HUD.
    LaunchedEffect(host.worldInput, isWorldInputActive) {
        if (!isWorldInputActive) return@LaunchedEffect
        host.worldInput.viewportFocusEscapeRequests.collect {
            if (shouldReleaseViewportFocusToHud(
                    isActive = latestIsActive,
                    isInPip = latestIsInPip,
                    theaterCockpitActive = theaterCockpitActive,
                    composeHudFocused = composeHudFocused,
                    anyOverlayOpen = currentAnyOverlayOpen,
                    textInputFocused = host.worldInput.textInputFocused,
                    imeVisible = imeVisible,
                )
            ) {
                releaseViewportFocusToHud()
            }
        }
    }

    // Discrete one-shot hardware keyboard & gamepad actions (Standard SL defaults, editable in Settings).
    LaunchedEffect(host.worldInput, isWorldInputActive, renderer) {
        if (!isWorldInputActive) return@LaunchedEffect
        host.worldInput.actions.collect { action ->
            when (action) {
                WorldAction.TOGGLE_FLY -> {
                    if (host.session.state.value == ConnectionState.CONNECTED) {
                        val nextFly = !host.session.isFlying.value
                        host.session.setFlying(nextFly)
                        val applied = host.session.isFlying.value == nextFly
                        if (applied && !nextFly) {
                            upStepJob?.cancel()
                            stepUp = 0
                        }
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = applied,
                            nextToggleState = nextFly,
                        )?.let(performUiAudio)
                    }
                }

                WorldAction.TOGGLE_RUN -> {
                    if (host.session.state.value == ConnectionState.CONNECTED) {
                        val nextRun = !host.session.alwaysRun.value
                        if (!nextRun || !host.rlvaEnabled.value || host.session.rlva.canAlwaysRun()) {
                            host.session.setAlwaysRun(nextRun)
                            val applied = host.session.alwaysRun.value == nextRun
                            resolveDiscreteWorldActionSound(
                                action = action,
                                executed = applied,
                                nextToggleState = nextRun,
                            )?.let(performUiAudio)
                        }
                    }
                }

                WorldAction.TOGGLE_MOUSELOOK -> {
                    val prevMouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK
                    renderer.cameraRig.toggleMouselook(host.session.bodyYawRadians)
                    val nextMouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = nextMouselook != prevMouselook,
                        nextToggleState = nextMouselook,
                    )?.let(performUiAudio)
                }

                WorldAction.TOGGLE_FLYCAM -> {
                    val prevFlycam = renderer.cameraRig.mode == CameraMode.FLYCAM
                    val nextFlycam = renderer.cameraRig.toggleFlycam(host.session.bodyYawRadians)
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = nextFlycam != prevFlycam,
                        nextToggleState = nextFlycam,
                    )?.let(performUiAudio)
                }

                WorldAction.RESET_CAMERA -> {
                    renderer.cameraRig.resetToDefault(host.session.bodyYawRadians)
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = true,
                    )?.let(performUiAudio)
                }

                WorldAction.INTERACT_RETICLE -> {
                    val executed = if (diagnosticPickMode) {
                        renderer.pickDiagnosticCenter()
                    } else if (activeTool == ActiveWorldTool.TERRAIN_SCULPT && !terrainSculptCameraMode) {
                        renderer.triggerTerrainReticleAction()
                    } else if (renderer.activateFocusedHudPrim()) {
                        true
                    } else {
                        val hit = renderer.pickCenter()
                        if (hit != null) {
                            val targetId = hit.fullId ?: hit.obj.fullId
                            if (!hit.isAvatar) {
                                host.session.requestObjectProperties(hit.obj.localId, targetId)
                            } else if (targetId != null) {
                                host.session.requestAgentName(targetId)
                            }
                            openPick(hit)
                            true
                        } else {
                            false
                        }
                    }
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = executed,
                    )?.let(performUiAudio)
                }

                WorldAction.RELEASE_CONTROLS -> {
                    val executed = host.session.state.value == ConnectionState.CONNECTED ||
                        host.session.scriptControls.value.hasCapturedControls
                    host.session.releaseScriptControls()
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = executed,
                    )?.let(performUiAudio)
                }

                WorldAction.SIT_OR_STAND -> {
                    if (host.session.state.value == ConnectionState.CONNECTED) {
                        val executed: Boolean
                        val nextSeated: Boolean
                        if (host.session.isSeated.value) {
                            executed = host.session.standUp()
                            nextSeated = false
                        } else {
                            val hit = renderer.pickCenter()
                            val targetId = resolveSitTargetId(hit, host.session.scene)
                            executed = if (hit != null && targetId != null) {
                                val sitOffset = WorldPicker.localSitOffset(hit, host.session.scene)
                                host.session.sitOn(targetId, sitOffset)
                            } else if (host.session.sitOnGround()) {
                                upStepJob?.cancel()
                                stepUp = 0
                                true
                            } else {
                                false
                            }
                            nextSeated = true
                        }
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = executed,
                            nextToggleState = nextSeated,
                        )?.let(performUiAudio)
                    }
                }

                WorldAction.SIT_ON_GROUND -> {
                    if (host.session.state.value == ConnectionState.CONNECTED && !host.session.isGroundSitting.value && host.session.sitOnGround()) {
                        upStepJob?.cancel()
                        stepUp = 0
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = true,
                        )?.let(performUiAudio)
                    }
                }

                WorldAction.TOGGLE_VOICE_MUTE -> {
                    val voice = host.session.voice
                    if (voice.listenOnly.value) {
                        val hasMic = ctx.checkSelfPermission(
                            android.Manifest.permission.RECORD_AUDIO,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            val fallbackMsg = ctx.getString(R.string.social_voice_status_failed)
                            val busyLabel = ctx.getString(R.string.voice_action_busy_switching)
                            val launched = host.voiceActionCoordinator.tryLaunch(
                                scope = this,
                                group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                                runningLabel = busyLabel,
                                formatFailure = { formatVoiceFailure(ctx, it, fallbackMsg) },
                            ) {
                                voice.rejoinActiveWithMicrophoneResult()
                            } != null
                            resolveDiscreteWorldActionSound(
                                action = action,
                                executed = launched,
                                nextToggleState = true,
                                opensDrawer = false,
                            )?.let(performUiAudio)
                        } else {
                            openOrToggleVoiceControls(toggle = false)
                            resolveDiscreteWorldActionSound(
                                action = action,
                                executed = true,
                                opensDrawer = true,
                            )?.let(performUiAudio)
                        }
                    } else {
                        val nextMuted = !voice.microphoneMuted.value
                        voice.setMicrophoneMuted(nextMuted)
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = true,
                            nextToggleState = !nextMuted,
                            opensDrawer = false,
                        )?.let(performUiAudio)
                    }
                }

                WorldAction.TOGGLE_MASTER_MUTE -> {
                    host.toggleMasterMute()
                    val unmuted = !host.audioSettings.value.masterMuted
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = true,
                        nextToggleState = unmuted,
                    )?.let(performUiAudio)
                }

                WorldAction.FOCUS_CHAT -> {
                    if (diagnosticPickMode) {
                        val executed = renderer.pickDiagnosticCenter()
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = executed,
                        )?.let(performUiAudio)
                    } else if (!zenMode && selectedPick == null) {
                        val focusedInline = focusInlineWorldChatOrFallback(
                            requestFocus = { worldChatFocusRequester.requestFocusSafely() },
                            openChatDestination = ::releaseViewportFocusAndFocusChat,
                        )
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = true,
                            opensDrawer = !focusedInline,
                        )?.let(performUiAudio)
                    } else {
                        releaseViewportFocusAndFocusChat()
                        resolveDiscreteWorldActionSound(
                            action = action,
                            executed = true,
                            opensDrawer = true,
                        )?.let(performUiAudio)
                    }
                }

                WorldAction.TOGGLE_ZEN_HUD -> {
                    val nextZen = !zenMode
                    onToggleZen()
                    resolveDiscreteWorldActionSound(
                        action = action,
                        executed = true,
                        nextToggleState = nextZen,
                    )?.let(performUiAudio)
                }

                WorldAction.OPEN_QUICK_MENU -> {
                    val openDocked = currentOnOpenDockedPane
                    if (currentSplitCockpitDocked && openDocked != null) {
                        haltWorldInputs()
                        surfaceHasViewFocus = false
                        host.worldInput.viewportFocused = false
                        openDocked(SplitCockpitPane.SEARCH)
                    } else {
                        toggleTool(ActiveWorldTool.TOOLS_MENU)
                    }
                }

                else -> Unit
            }
        }
    }

    // Sync CameraRig mouselook transitions reactively to Client AO and ViewerSession even while overlays suppress world input.
    LaunchedEffect(renderer, host) {
        collectCameraMouselookMode(renderer.cameraRig.modeFlow) { isMouselook ->
            host.setMouselookActive(isMouselook)
            host.session.setMouselook(isMouselook)
        }
    }

    // Non-input 10 Hz stats/HUD state sync and simulator forced-yaw collection stay active while resumed even when overlays suppress world input.
    LaunchedEffect(isWorldResumed, renderer) {
        if (!isWorldResumed) return@LaunchedEffect
        launch {
            host.session.forcedYawEvents.collect { forcedYaw ->
                val wrappedYaw = CameraRig.wrapAngle(forcedYaw)
                renderer.cameraRig.applyForcedAvatarYaw(wrappedYaw)
                decoupledYawState.reset(wrappedYaw)
                lastDispatchedAvatarYaw = wrappedYaw
                cameraTurnPulseActive = false
            }
        }
        while (true) {
            val hasActiveStatsConsumer =
                host.performanceMonitorEnabled.value ||
                    host.showRenderStats.value ||
                    host.showLagMeter.value ||
                    host.mcpStatus.value is McpRuntimeStatus.Running ||
                    host.latestWorldStats.subscriptionCount.value > 0
            if (hasActiveStatsConsumer) {
                host.updateLatestWorldStats(renderer.stats)
            }
            wornHuds = renderer.wornHuds
            displayedHud = renderer.displayedHudId
            visibleHudIds = renderer.visibleHudIds
            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
            if (displayedHud == null && hudEditLayoutMode) {
                hudEditLayoutMode = false
            }
            delay(96L)
        }
    }

    // Smooth ~60 Hz (or 30 Hz when power/adaptive capped) look/turn/zoom + immediate-edge & 10 Hz simulator AgentUpdate movement dispatch.
    LaunchedEffect(isWorldInputActive, renderer) {
        if (!isWorldInputActive) {
            haltWorldInputs(
                cancelActiveTouchGestures = !hudLoupeActive || !isWorldResumed || !windowInfo.isWindowFocused || isInPip,
            )
            return@LaunchedEffect
        }
        var moveRefreshAccumMs = 0L
        var vehicleSteeringTrimElapsedMs = 0L
        var lastFwd = 0
        var lastStrafe = 0
        var lastUp = 0
        var lastTurn = 0
        var lastFly = host.session.isFlying.value
        var lastFast = false
        var lastMouselook = host.session.isMouselookActive
        var lastPrimaryFire = false
        lastDispatchedAvatarYaw = host.session.bodyYawRadians
        cameraTurnPulseActive = false
        decoupledYawState.reset(lastDispatchedAvatarYaw)
        val automaticFlyTracker = AutomaticFlyHoldTracker()
        var lastTickNs: Long? = null
        while (true) {
            val stepMs = if (host.batterySaverEnabled.value || renderer.stats.targetFps <= 35) 33L else 16L
            val tickStartNs = System.nanoTime()
            val tickStep = measureWorldInputLoopStep(
                previousTickNs = lastTickNs,
                currentTickNs = tickStartNs,
                nominalStepMs = stepMs,
            )
            lastTickNs = tickStartNs
            val dt = tickStep.dtSeconds
            val curAxes = host.worldInput.axes.value
            val cfg = host.worldInput.config.value

            val uiTurn = when {
                leftPressed && !rightPressed -> 1
                rightPressed && !leftPressed -> -1
                else -> 0
            }
            val uiZoom = when {
                zoomInPressed && !zoomOutPressed -> 1f
                zoomOutPressed && !zoomInPressed -> -1f
                else -> 0f
            }
            val uiPitch = when {
                pitchUpPressed && !pitchDownPressed -> 1f
                pitchDownPressed && !pitchUpPressed -> -1f
                else -> 0f
            }

            val stick = touchJoystickState
            val activeCamMode = renderer.cameraRig.mode
            val currentScriptControls = host.session.scriptControls.value
            val activeZoomRate = resolveActiveZoomRate(
                axes = curAxes,
                uiZoom = uiZoom,
                isMouselook = activeCamMode == CameraMode.MOUSELOOK,
                scriptControls = currentScriptControls,
            )

            if (activeCamMode == CameraMode.FLYCAM) {
                val touchFwdFlycam = when {
                    stick.active && stick.forwardDir != 0 -> stick.forwardDir.toFloat()
                    fwdPressed && !backPressed -> 1f
                    backPressed && !fwdPressed -> -1f
                    else -> stepFwd.toFloat()
                }
                val touchLateralLeft = when {
                    stick.active && stick.strafeDir != 0 -> stick.strafeDir.toFloat()
                    stick.active && abs(stick.turnRate) > ANALOG_TURN_THRESHOLD -> stick.turnRate
                    uiTurn != 0 -> uiTurn.toFloat()
                    stepStrafe != 0 -> stepStrafe.toFloat()
                    else -> stepTurn.toFloat()
                }
                val touchUpFlycam = when {
                    upPressed && !downPressed -> 1f
                    downPressed && !upPressed -> -1f
                    else -> stepUp.toFloat()
                }
                val hwLateralLeft = (curAxes.moveStrafe + curAxes.turnYaw).coerceIn(-1f, 1f)
                val flycamForward = if (abs(curAxes.moveForward) > 0.01f) curAxes.moveForward else touchFwdFlycam
                val flycamStrafeRight = if (abs(hwLateralLeft) > 0.01f) -hwLateralLeft else -touchLateralLeft
                val flycamVerticalUp = if (abs(curAxes.moveUp) > 0.01f) curAxes.moveUp else touchUpFlycam
                val flycamPitchUp = (curAxes.lookPitch + uiPitch).coerceIn(-1f, 1f)
                renderer.cameraRig.stepFlycam(
                    dtSeconds = dt,
                    forwardInput = flycamForward,
                    strafeRightInput = flycamStrafeRight,
                    verticalInput = flycamVerticalUp,
                    yawInput = -curAxes.lookYaw,
                    pitchInput = flycamPitchUp,
                    rollInput = 0f,
                    zoomInput = activeZoomRate,
                )
                automaticFlyTracker.reset()
                vehicleSteeringTrimElapsedMs = 0L
                if (lastFwd != 0 || lastStrafe != 0 || lastUp != 0 || lastTurn != 0 || lastPrimaryFire || cameraTurnPulseActive) {
                    moveRefreshAccumMs = 0L
                    lastFwd = 0
                    lastStrafe = 0
                    lastUp = 0
                    lastTurn = 0
                    lastPrimaryFire = false
                    cameraTurnPulseActive = false
                    host.session.setMovement(
                        forward = 0,
                        strafe = 0,
                        up = 0,
                        yaw = lastDispatchedAvatarYaw,
                        fly = host.session.isFlying.value,
                        fast = false,
                        turn = 0,
                        mouselook = false,
                        primaryFire = false,
                        cameraHeadingOnly = false,
                    )
                }
                delay(
                    computeWorldInputLoopDelayMs(
                        targetStepMs = stepMs,
                        tickStartNs = tickStartNs,
                        tickEndNs = System.nanoTime(),
                    ),
                )
                continue
            }

            // Continuous camera orbit / mouselook / zoom from keyboard chords, analog sticks, or held UI buttons.
            if (abs(curAxes.lookYaw) > 0.01f || abs(curAxes.lookPitch) > 0.01f) {
                renderer.cameraRig.orbit(
                    deltaYaw = -curAxes.lookYaw * 2.2f * dt,
                    deltaPitch = curAxes.lookPitch * 1.8f * dt,
                )
            }
            if (abs(uiPitch) > 0.01f) {
                renderer.nudgeCameraPitch(uiPitch * 1.4f * dt)
            }
            val vehicleControlActive = host.session.isSeated.value && currentScriptControls.hasCapturedControls
            val vehicleCockpitActive = vehicleControlActive && !vehicleCockpitState.preferStandardPad
            if (vehicleCockpitActive && vehicleCockpitState.steeringTrim != 0) {
                vehicleSteeringTrimElapsedMs += tickStep.elapsedMs
            } else {
                vehicleSteeringTrimElapsedMs = 0L
            }
            val activeHwTurnAxis = remapHardwareTurnRateForCameraMode(activeCamMode, curAxes.turnYaw)
            val hwTurnPrecheck = analogTurnDirection(activeHwTurnAxis)
            val dpadStrafeActive = !vehicleCockpitActive && resolveDpadStrafeActive(
                theaterCockpitActive = theaterCockpitActive,
                mode = activeCamMode,
                preferredHorizontalMode = joystickHorizontalMode,
            )
            val touchHorizontal = resolveTouchHorizontalMovementForCameraMode(
                mode = activeCamMode,
                stick = stick,
                uiTurn = uiTurn,
                stepStrafe = stepStrafe,
                stepTurn = stepTurn,
                dpadStrafeActive = dpadStrafeActive,
            )
            val effectiveVehicleTurn = resolveEffectiveVehicleTurnInput(
                controlState = vehicleCockpitState,
                vehicleControlActive = vehicleControlActive,
                manualTurn = if (hwTurnPrecheck != 0) hwTurnPrecheck else touchHorizontal.turn,
                elapsedMs = vehicleSteeringTrimElapsedMs,
            )
            val touchTurn = if (hwTurnPrecheck != 0) touchHorizontal.turn else effectiveVehicleTurn
            val activeTurnRate = when {
                abs(activeHwTurnAxis) > ANALOG_TURN_THRESHOLD -> activeHwTurnAxis
                abs(touchHorizontal.activeTurnRate) > ANALOG_TURN_THRESHOLD -> touchHorizontal.activeTurnRate
                touchTurn != 0 && touchHorizontal.stepTurn == 0 -> touchTurn.toFloat()
                else -> 0f
            }
            val localTurnRate = resolveLocalTurnRate(activeTurnRate, currentScriptControls)
            if (abs(localTurnRate) > ANALOG_TURN_THRESHOLD && activeCamMode.couplesAvatarHeading) {
                renderer.cameraRig.applyLocomotionTurn(deltaYaw = localTurnRate * cfg.turnSpeedRadPerSec * dt)
            }
            val decoupledAvatarYaw = decoupledYawState.step(
                sessionBodyYaw = host.session.bodyYawRadians,
                coupled = activeCamMode.couplesAvatarHeading,
                activeTurnRate = localTurnRate,
                turnSpeedRadPerSec = cfg.turnSpeedRadPerSec,
                dt = dt,
                decoupledTurnActive = abs(localTurnRate) > ANALOG_TURN_THRESHOLD ||
                    (touchHorizontal.stepTurn != 0 && !isLocalTurnBlocked(touchHorizontal.stepTurn, currentScriptControls)),
            )
            if (abs(activeZoomRate) > 0.01f) {
                renderer.cameraRig.zoom(-activeZoomRate * 12f * dt)
            }

            val manualTouchFwd = when {
                stick.active && stick.forwardDir != 0 -> stick.forwardDir
                fwdPressed && !backPressed -> 1
                backPressed && !fwdPressed -> -1
                else -> stepFwd
            }
            val touchFwd = resolveEffectiveVehicleForwardInput(
                controlState = vehicleCockpitState,
                vehicleControlActive = vehicleControlActive,
                manualForward = manualTouchFwd,
            )
            val touchStrafe = touchHorizontal.strafe
            val currentFly = host.session.isFlying.value
            val sustainedTouchUp = resolveAutomaticFlyVerticalInput(
                hwUp = 0,
                upPressed = upPressed,
                downPressed = downPressed,
            )
            val touchUp = if (sustainedTouchUp != 0) sustainedTouchUp else stepUp

            val currentMode = activeCamMode
            val isMouselook = currentMode == CameraMode.MOUSELOOK
            val remappedHw = remapHardwareMoveAxesForCameraMode(
                mode = currentMode,
                moveStrafe = curAxes.moveStrafe,
                turnYaw = curAxes.turnYaw,
            )

            val hwFwd = if (curAxes.moveForward > 0.01f) {
                1
            } else if (curAxes.moveForward < -0.01f) {
                -1
            } else {
                0
            }
            val hwStrafe = if (remappedHw.strafeAxis > 0.01f) {
                1
            } else if (remappedHw.strafeAxis < -0.01f) {
                -1
            } else {
                0
            }
            val hwUp = if (curAxes.moveUp > 0.01f) {
                1
            } else if (curAxes.moveUp < -0.01f) {
                -1
            } else {
                0
            }
            val hwTurn = analogTurnDirection(remappedHw.turnAxis)

            stepAutomaticFly(
                tracker = automaticFlyTracker,
                enabled = cfg.automaticFly,
                isFlying = currentFly,
                hasVerticalScriptCapture = currentScriptControls.hasVerticalCapture,
                hwUp = hwUp,
                elapsedMs = tickStep.elapsedMs,
            )
            val effectiveFly = host.session.isFlying.value

            val fwd = if (hwFwd != 0) hwFwd else touchFwd
            val strafe = if (hwStrafe != 0) hwStrafe else touchStrafe
            val vertical = if (hwUp != 0) hwUp else touchUp
            val explicitTurn = if (hwTurn != 0) hwTurn else touchTurn
            val rlvaCanTempRunNow = !host.rlvaEnabled.value || host.session.rlva.canTempRun()
            val rlvaCanAlwaysRunNow = !host.rlvaEnabled.value || host.session.rlva.canAlwaysRun()
            val transientFast = ((stick.active && stick.runDetent) || curAxes.transientSprint) && rlvaCanTempRunNow
            val fastMove = transientFast || (host.session.alwaysRun.value && rlvaCanAlwaysRunNow)
            val primaryFireActive = resolvePrimaryFireActive(
                touchFirePressed = touchFirePressed,
                hardwarePrimaryFire = curAxes.primaryFire,
                rightTriggerPressed = curAxes.rightTriggerPressed,
                isMouselook = isMouselook,
                scriptControls = currentScriptControls,
            )
            val hasInput = fwd != 0 || strafe != 0 || vertical != 0 || explicitTurn != 0 || primaryFireActive
            val stateChanged = fwd != lastFwd ||
                strafe != lastStrafe ||
                vertical != lastUp ||
                explicitTurn != lastTurn ||
                effectiveFly != lastFly ||
                fastMove != lastFast ||
                isMouselook != lastMouselook ||
                isMouselook != host.session.isMouselookActive ||
                primaryFireActive != lastPrimaryFire

            moveRefreshAccumMs += tickStep.elapsedMs
            val autoPilotIdle = host.session.autoPilot.value is AutoPilotState.Idle
            val step = CameraRig.resolveMovementStep(
                mode = currentMode,
                cameraYaw = renderer.cameraRig.yaw,
                lockedYawOffset = renderer.cameraRig.lockedYawOffset,
                currentAvatarYaw = decoupledAvatarYaw,
                lastDispatchedAvatarYaw = lastDispatchedAvatarYaw,
                hasMovementInput = hasInput,
                explicitTurn = explicitTurn,
                stateChanged = stateChanged,
                moveRefreshDue = moveRefreshAccumMs >= 96L,
                autoPilotIdle = autoPilotIdle,
                cameraTurnPulseActive = cameraTurnPulseActive,
            )

            if (step.shouldDispatch) {
                moveRefreshAccumMs = 0L
                lastFwd = fwd
                lastStrafe = strafe
                lastUp = vertical
                lastTurn = explicitTurn
                lastFly = effectiveFly
                lastFast = fastMove
                lastMouselook = isMouselook
                lastPrimaryFire = primaryFireActive
                lastDispatchedAvatarYaw = step.avatarYaw
                cameraTurnPulseActive = explicitTurn == 0 && step.headingChangedFromCamera
                val cameraHeadingOnly = !hasInput && !stateChanged
                host.session.setMovement(
                    forward = fwd,
                    strafe = strafe,
                    up = vertical,
                    yaw = step.avatarYaw,
                    fly = effectiveFly,
                    fast = transientFast,
                    turn = step.effectiveTurn,
                    mouselook = isMouselook,
                    primaryFire = primaryFireActive,
                    cameraHeadingOnly = cameraHeadingOnly,
                )
                decoupledYawState.onDispatched(step.avatarYaw)
            } else if (!autoPilotIdle) {
                lastFly = effectiveFly
                lastFast = fastMove
                lastMouselook = isMouselook
                cameraTurnPulseActive = false
            }
            delay(
                computeWorldInputLoopDelayMs(
                    targetStepMs = stepMs,
                    tickStartNs = tickStartNs,
                    tickEndNs = System.nanoTime(),
                ),
            )
        }
    }
}

private fun WorldScreenState.stepAutomaticFly(
    tracker: AutomaticFlyHoldTracker,
    enabled: Boolean,
    isFlying: Boolean,
    hasVerticalScriptCapture: Boolean,
    hwUp: Int,
    elapsedMs: Long,
) {
    val verticalInput = resolveAutomaticFlyVerticalInput(
        hwUp = hwUp,
        upPressed = upPressed,
        downPressed = downPressed,
    )
    val transition = tracker.step(
        enabled = enabled,
        connected = host.session.state.value == ConnectionState.CONNECTED,
        isSeated = host.session.isSeated.value,
        isFlying = isFlying,
        hasVerticalScriptCapture = hasVerticalScriptCapture,
        verticalInput = verticalInput,
        elapsedMs = elapsedMs,
        groundContact = resolveAutomaticFlyGroundContact(
            isFlying = isFlying,
            verticalInput = verticalInput,
            selfId = host.session.selfId,
            scene = host.session.scene,
        ),
    ) ?: return
    val nextFly = transition == AutomaticFlyTransition.START_FLYING
    host.session.setFlying(nextFly)
    val applied = host.session.isFlying.value == nextFly
    if (applied && !nextFly) {
        upStepJob?.cancel()
        stepUp = 0
    }
    resolveDiscreteWorldActionSound(
        action = WorldAction.TOGGLE_FLY,
        executed = applied,
        nextToggleState = nextFly,
    )?.let(performUiAudio)
}

internal const val MAX_WORLD_INPUT_STEP_MS: Long = 100L
internal const val AUTOMATIC_FLY_HOLD_THRESHOLD_MS: Long = 500L
private const val WORLD_INPUT_NANOS_PER_MS: Long = 1_000_000L
private const val WORLD_INPUT_NANOS_PER_SEC: Float = 1_000_000_000f

internal enum class AutomaticFlyTransition {
    START_FLYING,
    STOP_FLYING,
}

/**
 * Resolves sustained vertical input for Automatic Fly and sustained touch vertical state:
 * - Hardware vertical input ([hwUp]) takes precedence when non-zero.
 * - Otherwise, sustained touchscreen Jump ([upPressed]) and Crouch ([downPressed]) holds map to
 *   `1` and `-1`, while simultaneous opposite presses cancel to `0`.
 * - Short tap pulses (`stepUp`) are intentionally excluded so tapping Jump/Crouch never advances
 *   the automatic-fly hold timer.
 */
internal fun resolveAutomaticFlyVerticalInput(
    hwUp: Int,
    upPressed: Boolean,
    downPressed: Boolean,
): Int = when {
    hwUp != 0 -> hwUp
    upPressed && !downPressed -> 1
    downPressed && !upPressed -> -1
    else -> 0
}

/**
 * Resolves the local avatar's simulator ground contact for Automatic Fly landing.
 *
 * Returns [PhysicsLocomotionResolver.GroundContact.UNKNOWN] without querying [scene] when the
 * avatar is not flying, not descending (`verticalInput >= 0`), or when [selfId] is unavailable.
 */
internal fun resolveAutomaticFlyGroundContact(
    isFlying: Boolean,
    verticalInput: Int,
    selfId: UUID?,
    scene: SceneStore,
): PhysicsLocomotionResolver.GroundContact {
    if (!isFlying || verticalInput >= 0 || selfId == null) {
        return PhysicsLocomotionResolver.GroundContact.UNKNOWN
    }
    val self = scene.findByFullId(selfId) ?: return PhysicsLocomotionResolver.GroundContact.UNKNOWN
    val worldPos = scene.worldTransform(self)?.first
    return PhysicsLocomotionResolver.evaluateGroundContact(self.collisionPlane, worldPos)
}

/**
 * Pure hold-duration state tracker for Second Life "Automatic Fly" behavior:
 * - Holding Jump (`verticalInput > 0`) for [thresholdMs] while not flying emits
 *   [AutomaticFlyTransition.START_FLYING].
 * - Holding Crouch (`verticalInput < 0`) for [thresholdMs] while flying with confirmed simulator
 *   ground contact ([PhysicsLocomotionResolver.GroundContact.GROUNDED]) emits
 *   [AutomaticFlyTransition.STOP_FLYING].
 *
 * Each transition latches until `verticalInput` returns to `0`, preventing repeated triggers while
 * the key, controller button, or on-screen touch control remains held.
 */
internal class AutomaticFlyHoldTracker(
    private val thresholdMs: Long = AUTOMATIC_FLY_HOLD_THRESHOLD_MS,
) {
    private var heldDirection: Int = 0
    private var heldDurationMs: Long = 0L
    private var latchedUntilRelease: Boolean = false

    fun reset() {
        heldDirection = 0
        heldDurationMs = 0L
        latchedUntilRelease = false
    }

    fun step(
        enabled: Boolean,
        connected: Boolean,
        isSeated: Boolean,
        isFlying: Boolean,
        hasVerticalScriptCapture: Boolean,
        verticalInput: Int,
        elapsedMs: Long,
        groundContact: PhysicsLocomotionResolver.GroundContact,
    ): AutomaticFlyTransition? {
        val dir = verticalInput.coerceIn(-1, 1)
        if (dir == 0) {
            reset()
            return null
        }
        if (!enabled || !connected || isSeated || hasVerticalScriptCapture) {
            heldDirection = 0
            heldDurationMs = 0L
            return null
        }
        if (latchedUntilRelease) {
            return null
        }
        val desiredTransition = when {
            dir > 0 && !isFlying -> AutomaticFlyTransition.START_FLYING

            dir < 0 && isFlying && groundContact == PhysicsLocomotionResolver.GroundContact.GROUNDED ->
                AutomaticFlyTransition.STOP_FLYING

            else -> null
        }
        if (desiredTransition == null) {
            heldDirection = 0
            heldDurationMs = 0L
            return null
        }
        val safeElapsedMs = elapsedMs.coerceAtLeast(0L)
        if (heldDirection != dir) {
            heldDirection = dir
            heldDurationMs = safeElapsedMs
        } else {
            heldDurationMs += safeElapsedMs
        }
        if (heldDurationMs >= thresholdMs) {
            latchedUntilRelease = true
            heldDurationMs = 0L
            return desiredTransition
        }
        return null
    }
}

internal data class WorldInputLoopStep(
    val elapsedMs: Long,
    val dtSeconds: Float,
)

/**
 * Converts two monotonic nanosecond timestamps into clamped millisecond and second step deltas
 * for the continuous world input loop. Seeds the initial tick (`previousTickNs == null`) with
 * [nominalStepMs] so frame 1 neither integrates zero nor stale resume time, clamps negative
 * deltas to 0, and caps long stalls at [MAX_WORLD_INPUT_STEP_MS] (0.1 s).
 */
internal fun measureWorldInputLoopStep(
    previousTickNs: Long?,
    currentTickNs: Long,
    nominalStepMs: Long,
): WorldInputLoopStep {
    if (previousTickNs == null) {
        val seededMs = nominalStepMs.coerceIn(0L, MAX_WORLD_INPUT_STEP_MS)
        return WorldInputLoopStep(
            elapsedMs = seededMs,
            dtSeconds = seededMs / 1000f,
        )
    }
    val rawElapsedNs = (currentTickNs - previousTickNs).coerceAtLeast(0L)
    val clampedElapsedNs = rawElapsedNs.coerceAtMost(MAX_WORLD_INPUT_STEP_MS * WORLD_INPUT_NANOS_PER_MS)
    return WorldInputLoopStep(
        elapsedMs = clampedElapsedNs / WORLD_INPUT_NANOS_PER_MS,
        dtSeconds = clampedElapsedNs / WORLD_INPUT_NANOS_PER_SEC,
    )
}

/**
 * Computes the work-compensated coroutine suspension delay for a world input loop iteration,
 * preserving at least a 1 ms yield even when iteration work meets or exceeds [targetStepMs].
 */
internal fun computeWorldInputLoopDelayMs(
    targetStepMs: Long,
    tickStartNs: Long,
    tickEndNs: Long,
): Long {
    val workMs = (tickEndNs - tickStartNs).coerceAtLeast(0L) / WORLD_INPUT_NANOS_PER_MS
    return (targetStepMs - workMs).coerceAtLeast(1L)
}

/** A rejected focus request is an ordinary false result, not an exception. */
internal fun focusInlineWorldChatOrFallback(
    requestFocus: () -> Boolean,
    openChatDestination: () -> Unit,
): Boolean {
    val focusedInline = runCatching(requestFocus).getOrDefault(false)
    if (!focusedInline) openChatDestination()
    return focusedInline
}

internal fun WorldScreenState.releaseViewportFocusAndFocusChat() {
    dispatchWorldFocusChatFallback(
        haltWorldInputs = { haltWorldInputs() },
        clearViewportFocus = {
            surfaceHasViewFocus = false
            host.worldInput.viewportFocused = false
        },
        onFocusChat = onFocusChat,
    )
}

/**
 * Releases active 3D viewport inputs and view focus before delegating a World chat trigger
 * to [onFocusChat], matching [WorldAction.OPEN_QUICK_MENU]'s docked-pane focus handoff.
 */
internal fun dispatchWorldFocusChatFallback(
    haltWorldInputs: () -> Unit,
    clearViewportFocus: () -> Unit,
    onFocusChat: () -> Unit,
) {
    haltWorldInputs()
    clearViewportFocus()
    onFocusChat()
}

/**
 * Resolves the semantic [UiInteractionSound] for a discrete hardware [WorldAction] outcome,
 * following the deduplication pattern in [resolveDesktopMenuActionSound] so blocked actions
 * and drawer-opening shortcuts (whose `activeTool` transition owns [UiInteractionSound.DRAWER_OPEN]
 * and [UiInteractionSound.DRAWER_CLOSE]) remain silent here.
 */
internal fun resolveDiscreteWorldActionSound(
    action: WorldAction,
    executed: Boolean,
    nextToggleState: Boolean? = null,
    opensDrawer: Boolean = false,
): UiInteractionSound? {
    if (!executed || opensDrawer) return null
    return when (action) {
        WorldAction.TOGGLE_FLY,
        WorldAction.TOGGLE_FLYCAM,
        WorldAction.TOGGLE_RUN,
        WorldAction.TOGGLE_MOUSELOOK,
        WorldAction.SIT_OR_STAND,
        WorldAction.TOGGLE_VOICE_MUTE,
        WorldAction.TOGGLE_ZEN_HUD,
        -> when (nextToggleState) {
            true -> UiInteractionSound.TOGGLE_ON
            false -> UiInteractionSound.TOGGLE_OFF
            null -> null
        }

        WorldAction.TOGGLE_MASTER_MUTE -> if (nextToggleState == true) UiInteractionSound.TOGGLE_ON else null

        WorldAction.RESET_CAMERA,
        WorldAction.RELEASE_CONTROLS,
        WorldAction.SIT_ON_GROUND,
        WorldAction.INTERACT_RETICLE,
        WorldAction.FOCUS_CHAT,
        -> UiInteractionSound.BUTTON_TAP

        WorldAction.OPEN_QUICK_MENU -> null

        else -> null
    }
}

/**
 * Observes [modeFlow] and forwards whether the active camera mode is [CameraMode.MOUSELOOK]
 * so Client AO stand suppression and [app.linkpoint.core.ViewerSession] stay synchronized
 * across overlay-driven switches, forced-mouselook sits, and input pauses.
 */
internal suspend fun collectCameraMouselookMode(
    modeFlow: StateFlow<CameraMode>,
    onMouselookChanged: (Boolean) -> Unit,
) {
    modeFlow.collect { mode ->
        onMouselookChanged(mode == CameraMode.MOUSELOOK)
    }
}
