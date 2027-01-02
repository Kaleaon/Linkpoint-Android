package app.linkpoint.viewer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics

@Composable
internal fun WorldScreenState.WorldTheaterAndSnapshotOverlays() {
    val hudInsetModifier = Modifier.worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
    if (isActive && !isInPip) {
        if (theaterCockpitActive) {
            DisposableEffect(Unit) {
                onDispose {
                    composeHudFocused = false
                }
            }
            val locomotion by host.session.locomotion.collectAsStateWithLifecycle()
            val cockpitInteractions = remember(
                fwdInteraction,
                backInteraction,
                leftInteraction,
                rightInteraction,
                upInteraction,
                downInteraction,
            ) {
                TouchCockpitDriveInteractions(
                    forward = fwdInteraction,
                    back = backInteraction,
                    left = leftInteraction,
                    right = rightInteraction,
                    up = upInteraction,
                    down = downInteraction,
                )
            }
            val cockpitDriveCallbacks = remember(this) {
                TouchCockpitDriveCallbacks(
                    onTouchJoystickStateChange = { touchJoystickState = it },
                    onPulseForwardStep = ::pulseForwardStep,
                    onPulseTurnStep = ::pulseTurnStep,
                    onPulseStrafeStep = ::pulseStrafeStep,
                    onPulseVerticalStep = ::pulseVerticalStep,
                    onCancelVerticalStep = {
                        upStepJob?.cancel()
                        stepUp = 0
                    },
                    onToggleFly = {
                        if (host.session.state.value == ConnectionState.CONNECTED) {
                            val nextFly = !host.session.isFlying.value
                            host.session.setFlying(nextFly)
                            if (host.session.isFlying.value == nextFly && !nextFly) {
                                upStepJob?.cancel()
                                stepUp = 0
                            }
                        }
                    },
                    onToggleAlwaysRun = {
                        if (host.session.state.value == ConnectionState.CONNECTED && rlvaCanAlwaysRun) {
                            host.session.setAlwaysRun(!alwaysRun)
                        }
                    },
                    onSitOnGround = {
                        if (host.session.state.value == ConnectionState.CONNECTED && host.session.sitOnGround()) {
                            upStepJob?.cancel()
                            stepUp = 0
                        }
                    },
                    onStandUp = {
                        if (host.session.state.value == ConnectionState.CONNECTED && rlvaCanUnsit) {
                            val _ = host.session.standUp()
                        }
                    },
                    onToggleMovementStyle = {
                        touchJoystickState = TouchJoystickState.NEUTRAL
                        val next = if (movementControlStyle == MovementControlStyle.JOYSTICK) {
                            MovementControlStyle.DPAD
                        } else {
                            MovementControlStyle.JOYSTICK
                        }
                        host.setMovementControlStyle(next)
                    },
                    onToggleHorizontalMode = {
                        if (camMode != CameraMode.MOUSELOOK) {
                            val effectiveMode = effectiveJoystickHorizontalMode(camMode, joystickHorizontalMode)
                            val nextMode = if (effectiveMode == JoystickHorizontalMode.STRAFE) {
                                JoystickHorizontalMode.TURN
                            } else {
                                JoystickHorizontalMode.STRAFE
                            }
                            LinkpointHaptics.performToggle(
                                hostWindowView,
                                nextMode == JoystickHorizontalMode.STRAFE,
                                hapticsEnabled,
                            )
                            host.setJoystickHorizontalMode(nextMode)
                        }
                    },
                    onTouchFirePressedChange = ::setTouchFirePressedWithHaptic,
                    onReleaseScriptControls = ::releaseScriptControlsWithHaptic,
                    onToggleMouselook = ::toggleMouselookWithHaptic,
                    onToggleVehicleThrottleLatch = ::toggleVehicleThrottleLatch,
                    onStopVehicleThrottle = ::stopVehicleThrottle,
                    onToggleVehicleThrottleMode = ::toggleVehicleThrottleMode,
                    onNudgeVehicleSteeringTrim = ::nudgeVehicleSteeringTrim,
                    onCenterVehicleSteeringTrim = ::centerVehicleSteeringTrim,
                    onToggleVehicleAutoSlow = ::toggleVehicleAutoSlow,
                    onSetVehiclePreferStandardPad = ::setVehiclePreferStandardPad,
                )
            }
            WorldTouchCockpit(
                host = host,
                presentationState = externalPresentationState,
                cameraRig = renderer.cameraRig,
                selectedTab = theaterCockpitTab,
                onSelectTab = { theaterCockpitTab = it },
                worldKeyboardFocusActive = isActive && viewportHoldsFocus && inputConfig.keyboardEnabled,
                driveState = TouchCockpitDriveState(
                    isConnected = isConnected,
                    isSeated = isSeated,
                    isGroundSitting = isGroundSitting,
                    isFlying = isFlying,
                    isLocomotionFlying = locomotion.isFlying,
                    isFlyingSlow = locomotion.isFlyingSlow,
                    isFalling = locomotion.isFalling,
                    isJumping = locomotion.isJumping,
                    alwaysRun = alwaysRun,
                    camMode = camMode,
                    movementControlStyle = movementControlStyle,
                    joystickHorizontalMode = joystickHorizontalMode,
                    thumbstickPlacement = thumbstickPlacement,
                    parcelAllowsFly = parcelAllowsFly,
                    rlvaCanFly = rlvaCanFly,
                    rlvaCanAlwaysRun = rlvaCanAlwaysRun,
                    rlvaCanSitGround = rlvaCanSitGround,
                    rlvaCanUnsit = rlvaCanUnsit,
                    scriptControls = scriptControls,
                    inputEnabled = !anyOverlayOpen,
                    touchFirePressed = touchFirePressed,
                    isMouselookForced = rlvaMouselookForced || renderer.cameraRig.isMouselookForced(),
                    vehicleCockpitState = vehicleCockpitState,
                    vehicleTelemetry = currentVehicleTelemetrySnapshot(),
                    regionBorderGuard = regionBorderGuard,
                    movementPadScale = hudOverlayLayout.movementPadScale,
                ),
                driveCallbacks = cockpitDriveCallbacks,
                driveInteractions = cockpitInteractions,
                hudScale = hudOverlayLayout.topEssentialsScale,
                phototoolsContent = {
                    WorldPhototoolsDrawer(
                        onOpenVisualLens = {
                            visualLensTarget = VisualLensSessionTarget.ViewportLens
                        },
                        onHideHud = { host.setExternalDisplayShowWornHuds(false) },
                        onClose = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .then(hudInsetModifier)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                            waitForUpOrCancellation(pass = PointerEventPass.Final)
                            if (shouldRestoreViewportFocusAfterTheaterCockpitTouch(
                                    isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                                    theaterCockpitTab = theaterCockpitTab,
                                    anyOverlayOpen = currentAnyOverlayOpen,
                                    textInputFocused = host.worldInput.textInputFocused,
                                )
                            ) {
                                hudTouchRestoreNonce++
                            }
                        }
                    }
                    .worldHudFocusAndEscape(
                        onFocusChanged = { hasFocus ->
                            composeHudFocused = hasFocus
                            if (!hasFocus) {
                                val wf = hostWindowView.findFocus()
                                surfaceHasViewFocus = wf == null || wf === surfaceViewRef
                            }
                        },
                        canClearFocusOnEscape = {
                            shouldClearTheaterCockpitFocusOnEscape(
                                theaterCockpitActive = theaterCockpitActive,
                                theaterCockpitTab = theaterCockpitTab,
                                composeHudFocused = composeHudFocused,
                                anyOverlayOpen = anyOverlayOpen,
                                textInputFocused = textInputFocused,
                                imeVisible = imeVisible,
                            )
                        },
                        onClearFocusOnEscape = {
                            requestViewportFocus(clearComposeFocus = true)
                        },
                    ),
            )
        }
    }
    if (showSnapshotPreview && !isInPip && !isHidingCaptureOverlaysForSnapshot) {
        val showHudInSnapshot by host.showHudInSnapshot.collectAsStateWithLifecycle()
        val showUiInSnapshot by host.showUiInSnapshot.collectAsStateWithLifecycle()
        SnapshotPreviewSheet(
            host = host,
            rawBitmap = snapshotPreviewBitmap,
            selectedFormat = selectedSnapshotFormat,
            selectedResolution = selectedSnapshotResolution,
            showHudInSnapshot = showHudInSnapshot,
            onShowHudInSnapshotChange = host::setShowHudInSnapshot,
            showUiInSnapshot = showUiInSnapshot,
            onShowUiInSnapshotChange = host::setShowUiInSnapshot,
            retaking = retakingSnapshotPreview,
            onSelectFormat = { selectedSnapshotFormat = it },
            onSelectResolution = { selectedSnapshotResolution = it },
            customSnapshotSize = customSnapshotSize,
            onCustomSnapshotSizeChange = { customSnapshotSize = it },
            freezeFrameEnabled = freezeFrameEnabled,
            onFreezeFrameEnabledChange = { enabled ->
                performHaptic(HapticEffect.CHIP_TAP)
                setFreezeFrameEnabled(enabled)
            },
            onRetake = { retakeSnapshotPreview() },
            onDismiss = { clearSnapshotPreview() },
            is360Panorama = snapshotPreviewIs360,
            studioBackdropMode = snapshotPreviewStudioBackdrop,
            motionReplayClip = snapshotPreviewMotionClip,
            onStatusMessage = { captureStatus = it },
            beforeBitmap = snapshotPreviewBeforeBitmap,
            beforeLabel = snapshotPreviewBeforeLabel,
            onCanDismissChange = { snapshotPreviewCanDismiss = it },
        )
    }
    if (showContactSheetStudio && !isInPip && !isHidingCaptureOverlaysForSnapshot) {
        ContactSheetStudioSheet(
            host = host,
            tiles = contactSheetTiles,
            preset = contactSheetPreset,
            studioBackdrop = contactSheetStudioBackdrop,
            snapshotMetadata = contactSheetMetadata,
            selectedFormat = selectedSnapshotFormat,
            retakingTileIndex = retakingTurnaroundTileIndex,
            onRetakeTile = { tileIdx -> retakeTurnaroundTile(tileIdx) },
            onSwapTiles = { indexA, indexB -> swapContactSheetTiles(indexA, indexB) },
            onSelectGridPreset = { nextPreset -> selectContactSheetGridPreset(nextPreset) },
            onDismiss = { clearContactSheetStudio() },
            onStatusMessage = { captureStatus = it },
            onCanDismissChange = { contactSheetCanDismiss = it },
        )
    }
}
