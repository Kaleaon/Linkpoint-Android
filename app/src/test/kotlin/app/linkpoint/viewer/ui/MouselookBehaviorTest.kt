package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.AoAnimEntry
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ClientAoController
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class MouselookBehaviorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun holdingAOrDInMouselookRemapsTurnToStrafeWithoutTurningCamera() {
        // Holding A (turnYaw = +1f) in Mouselook dispatches strafe = +1 and turn = 0.
        val leftRemap = remapHardwareMoveAxesForCameraMode(
            mode = CameraMode.MOUSELOOK,
            moveStrafe = 0f,
            turnYaw = 1f,
        )
        assertEquals(1f, leftRemap.strafeAxis, 1e-5f)
        assertEquals(0f, leftRemap.turnAxis, 1e-5f)
        assertEquals(0f, remapHardwareTurnRateForCameraMode(CameraMode.MOUSELOOK, 1f), 1e-5f)

        // Holding D (turnYaw = -1f) in Mouselook dispatches strafe = -1 and turn = 0.
        val rightRemap = remapHardwareMoveAxesForCameraMode(
            mode = CameraMode.MOUSELOOK,
            moveStrafe = 0f,
            turnYaw = -1f,
        )
        assertEquals(-1f, rightRemap.strafeAxis, 1e-5f)
        assertEquals(0f, rightRemap.turnAxis, 1e-5f)
        assertEquals(0f, remapHardwareTurnRateForCameraMode(CameraMode.MOUSELOOK, -1f), 1e-5f)

        // In ORBIT mode, A/D continue to turn rather than strafe.
        val orbitRemap = remapHardwareMoveAxesForCameraMode(
            mode = CameraMode.ORBIT,
            moveStrafe = 0f,
            turnYaw = 1f,
        )
        assertEquals(0f, orbitRemap.strafeAxis, 1e-5f)
        assertEquals(1f, orbitRemap.turnAxis, 1e-5f)
        assertEquals(1f, remapHardwareTurnRateForCameraMode(CameraMode.ORBIT, 1f), 1e-5f)

        // Right-stick / touch drag still rotates camera heading normally in Mouselook.
        val rig = CameraRig()
        rig.toggleMouselook(avatarYaw = 0f)
        rig.handleTouchDrag(deltaXPx = -80f, deltaYPx = 0f)
        val step = CameraRig.resolveMovementStep(
            mode = rig.mode,
            cameraYaw = rig.yaw,
            lockedYawOffset = rig.lockedYawOffset,
            currentAvatarYaw = 0f,
            lastDispatchedAvatarYaw = 0f,
            hasMovementInput = true,
            explicitTurn = 0,
            stateChanged = false,
            moveRefreshDue = true,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertTrue(step.shouldDispatch)
        assertEquals(rig.yaw, step.avatarYaw, 1e-4f)
        assertEquals(0, step.effectiveTurn)
        assertTrue(step.headingChangedFromCamera)
    }

    @Test
    fun tappingTurnActionsRemapsToStrafeOnlyInMouselook() {
        assertEquals(
            WorldAction.STRAFE_LEFT,
            remapHardwareMovementPulseForCameraMode(CameraMode.MOUSELOOK, WorldAction.TURN_LEFT),
        )
        assertEquals(
            WorldAction.STRAFE_RIGHT,
            remapHardwareMovementPulseForCameraMode(CameraMode.MOUSELOOK, WorldAction.TURN_RIGHT),
        )
        assertEquals(
            WorldAction.STRAFE_LEFT,
            remapHardwareMovementPulseForCameraMode(CameraMode.MOUSELOOK, WorldAction.STRAFE_LEFT),
        )
        assertEquals(
            WorldAction.MOVE_FORWARD,
            remapHardwareMovementPulseForCameraMode(CameraMode.MOUSELOOK, WorldAction.MOVE_FORWARD),
        )

        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            assertEquals(
                WorldAction.TURN_LEFT,
                remapHardwareMovementPulseForCameraMode(mode, WorldAction.TURN_LEFT),
            )
            assertEquals(
                WorldAction.TURN_RIGHT,
                remapHardwareMovementPulseForCameraMode(mode, WorldAction.TURN_RIGHT),
            )
            assertEquals(
                WorldAction.STRAFE_LEFT,
                remapHardwareMovementPulseForCameraMode(mode, WorldAction.STRAFE_LEFT),
            )
            assertEquals(
                WorldAction.MOVE_FORWARD,
                remapHardwareMovementPulseForCameraMode(mode, WorldAction.MOVE_FORWARD),
            )
        }

        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        val movementPulsesBlock = worldScreen
            .substringAfter("host.worldInput.movementPulses.collect")
            .substringBefore("host.worldInput.actions.collect")
        assertTrue(
            "WorldScreen movementPulses collector must remap actions through remapHardwareMovementPulseForCameraMode",
            movementPulsesBlock.contains("remapHardwareMovementPulseForCameraMode(renderer.cameraRig.mode, action)"),
        )
    }

    @Test
    fun sharedCoordinatorEyeOffsetMatchesMonoAndStereoMouselookEyeZAcrossPostures() {
        val scene = SceneStore()
        val avatarId = UUID.randomUUID()
        val avatar = SimObject(
            localId = 42L,
            fullId = avatarId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(0.45f, 0.6f, 2.09f), // 1.1x rest height
        )
        scene.putForTest(avatar)
        scene.setAvatarHoverHeight(avatarId, 0.12f)

        val filamentCoordinator = SharedAvatarPoseCoordinator()
        val glesCoordinator = SharedAvatarPoseCoordinator()

        for (seated in listOf(false, true)) {
            val expectedMotion = if (seated) AvatarMotionPose.SIT else AvatarMotionPose.STAND
            val expectedOffset = AvatarRig.eyeOffsetZ(2.09f, hoverZ = 0.12f, motion = expectedMotion)
            val filamentOffset = filamentCoordinator.eyeOffsetZ(avatar, scene, isSeated = seated)
            val glesOffset = glesCoordinator.eyeOffsetZ(avatar, scene, isSeated = seated)
            assertEquals(expectedOffset, filamentOffset, 1e-5f)
            assertEquals(filamentOffset, glesOffset, 1e-5f)

            val rig = CameraRig().apply { toggleMouselook(avatarYaw = 0f) }
            val mono = rig.resolveMono(avatar.position, avatarEyeHeight = filamentOffset)
            val (left, right) = rig.resolveStereoEyes(avatar.position, avatarEyeHeight = glesOffset)
            assertEquals(avatar.position.z + expectedOffset, mono.eye.z, 1e-4f)
            assertEquals(mono.eye.z, left.eye.z, 1e-4f)
            assertEquals(mono.eye.z, right.eye.z, 1e-4f)
        }
    }

    @Test
    fun filamentAndGlesRenderersWireParametricEyeHeightWithoutGlesHack() {
        val worldRenderer = loadPackage("world", "app.linkpoint.viewer.world")
        val glesRenderer = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val worldScreen = loadPackage("app", "app.linkpoint.viewer.ui")
        val quickPrefs = loadPackage("app", "app.linkpoint.viewer.ui")

        assertFalse(
            "GlesWorldRenderer must not add the legacy + 0.6f offset to targetZ",
            glesRenderer.contains("pos.z + 0.6f"),
        )
        assertTrue(
            "WorldRenderer must pass avatarEyeHeight to resolveMono",
            worldRenderer.contains("cameraRig.resolveMono(") &&
                worldRenderer.contains("avatarEyeHeight = eyeHeight,"),
        )
        assertTrue(
            "WorldRenderer must pass avatarEyeHeight to resolveStereoEyes",
            worldRenderer.contains("avatarEyeHeight = lastAvatarEyeHeight"),
        )
        assertTrue(
            "GlesWorldRenderer must pass avatarEyeHeight to resolveMono",
            glesRenderer.contains("cameraRig.resolveMono(") &&
                glesRenderer.contains("avatarEyeHeight = eyeHeight,"),
        )
        assertTrue(
            "GlesWorldRenderer must pass avatarEyeHeight to resolveStereoEyes",
            glesRenderer.contains("avatarEyeHeight = lastAvatarEyeHeight"),
        )
        assertTrue(
            "WorldRenderer must update sit frame before resolveMono",
            worldRenderer.indexOf("cameraRig.updateSitFrame(") in 0 until
                worldRenderer.indexOf("cameraRig.resolveMono("),
        )
        assertTrue(
            "GlesWorldRenderer must update sit frame before resolveMono",
            glesRenderer.indexOf("cameraRig.updateSitFrame(") in 0 until
                glesRenderer.indexOf("cameraRig.resolveMono("),
        )
        assertTrue(
            "WorldScreen TOGGLE_MOUSELOOK must pass host.session.bodyYawRadians",
            worldScreen.contains("renderer.cameraRig.toggleMouselook(host.session.bodyYawRadians)"),
        )
        assertTrue(
            "WorldScreen Cam bottom sheet must expose world_cam_mode_mouselook instead of duplicating presets in QuickPrefsDrawer",
            worldScreen.contains("world_cam_mode_mouselook") &&
                !quickPrefs.contains("applyQuickCameraPreset"),
        )
    }

    @Test
    fun effectiveJoystickHorizontalModeForcesStrafeInMouselookWithoutMutatingPreference() {
        val persistedDefault = JoystickHorizontalMode.fromKey(null)
        assertEquals(JoystickHorizontalMode.TURN, persistedDefault)

        assertEquals(
            JoystickHorizontalMode.STRAFE,
            effectiveJoystickHorizontalMode(CameraMode.MOUSELOOK, persistedDefault),
        )
        assertEquals(
            JoystickHorizontalMode.STRAFE,
            effectiveJoystickHorizontalMode(CameraMode.MOUSELOOK, JoystickHorizontalMode.STRAFE),
        )

        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            assertEquals(
                JoystickHorizontalMode.TURN,
                effectiveJoystickHorizontalMode(mode, persistedDefault),
            )
            assertEquals(
                JoystickHorizontalMode.STRAFE,
                effectiveJoystickHorizontalMode(mode, JoystickHorizontalMode.STRAFE),
            )
        }
    }

    @Test
    fun touchJoystickAnalogDragInMouselookStrafesWithRunDetentAndZeroYaw() {
        val maxRadiusPx = 100f
        val effectiveMode = effectiveJoystickHorizontalMode(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN)
        assertEquals(JoystickHorizontalMode.STRAFE, effectiveMode)

        // Drag left past run threshold -> strafe +1, turn 0, runDetent true.
        val (leftStick, _) = VirtualJoystickMath.resolve(
            dxPx = -95f,
            dyPx = 0f,
            maxRadiusPx = maxRadiusPx,
            horizontalMode = effectiveMode,
        )
        assertEquals(1, leftStick.strafeDir)
        assertEquals(0f, leftStick.turnRate, 1e-5f)
        assertTrue(leftStick.runDetent)

        val leftResolved = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = leftStick,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(1, leftResolved.strafe)
        assertEquals(0f, leftResolved.activeTurnRate, 1e-5f)
        assertEquals(0, leftResolved.turn)
        assertEquals(0, leftResolved.stepTurn)

        // Drag right past run threshold -> strafe -1, turn 0, runDetent true.
        val (rightStick, _) = VirtualJoystickMath.resolve(
            dxPx = 95f,
            dyPx = 0f,
            maxRadiusPx = maxRadiusPx,
            horizontalMode = effectiveMode,
        )
        assertEquals(-1, rightStick.strafeDir)
        assertEquals(0f, rightStick.turnRate, 1e-5f)
        assertTrue(rightStick.runDetent)

        val rightResolved = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = rightStick,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(-1, rightResolved.strafe)
        assertEquals(0f, rightResolved.activeTurnRate, 1e-5f)
        assertEquals(0, rightResolved.turn)
        assertEquals(0, rightResolved.stepTurn)
    }

    @Test
    fun touchJoystickDiscreteStepsRemapToStrafeOnlyInMouselookForTurnPreference() {
        assertEquals(
            WorldAction.STRAFE_LEFT,
            resolveTouchJoystickDiscreteStep(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN, JoystickDirection.LEFT),
        )
        assertEquals(
            WorldAction.STRAFE_RIGHT,
            resolveTouchJoystickDiscreteStep(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN, JoystickDirection.RIGHT),
        )
        assertEquals(
            WorldAction.MOVE_FORWARD,
            resolveTouchJoystickDiscreteStep(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN, JoystickDirection.FORWARD),
        )
        assertEquals(
            WorldAction.MOVE_BACKWARD,
            resolveTouchJoystickDiscreteStep(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN, JoystickDirection.BACKWARD),
        )

        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            assertEquals(
                WorldAction.TURN_LEFT,
                resolveTouchJoystickDiscreteStep(mode, JoystickHorizontalMode.TURN, JoystickDirection.LEFT),
            )
            assertEquals(
                WorldAction.TURN_RIGHT,
                resolveTouchJoystickDiscreteStep(mode, JoystickHorizontalMode.TURN, JoystickDirection.RIGHT),
            )
            assertEquals(
                WorldAction.STRAFE_LEFT,
                resolveTouchJoystickDiscreteStep(mode, JoystickHorizontalMode.STRAFE, JoystickDirection.LEFT),
            )
            assertEquals(
                WorldAction.STRAFE_RIGHT,
                resolveTouchJoystickDiscreteStep(mode, JoystickHorizontalMode.STRAFE, JoystickDirection.RIGHT),
            )
        }
    }

    @Test
    fun dpadHoldsAndTapsStrafeInMouselookAndTurnOutsideMouselook() {
        // Held D-Pad Left / Right in Mouselook -> strafe +1 / -1, turn 0, activeTurnRate 0.
        val holdLeftMl = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 1,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(1, holdLeftMl.strafe)
        assertEquals(0, holdLeftMl.turn)
        assertEquals(0f, holdLeftMl.activeTurnRate, 1e-5f)

        val holdRightMl = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = -1,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(-1, holdRightMl.strafe)
        assertEquals(0, holdRightMl.turn)
        assertEquals(0f, holdRightMl.activeTurnRate, 1e-5f)

        // D-Pad taps in Mouselook dispatch strafe pulses.
        assertEquals(WorldAction.STRAFE_LEFT, resolveDpadHorizontalTapAction(CameraMode.MOUSELOOK, isLeft = true))
        assertEquals(WorldAction.STRAFE_RIGHT, resolveDpadHorizontalTapAction(CameraMode.MOUSELOOK, isLeft = false))

        // In-flight stepTurn pulse when entering Mouselook remaps to strafe with zero yaw.
        val stepTurnInMl = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 1,
        )
        assertEquals(1, stepTurnInMl.strafe)
        assertEquals(0, stepTurnInMl.turn)
        assertEquals(0, stepTurnInMl.stepTurn)
        assertEquals(0f, stepTurnInMl.activeTurnRate, 1e-5f)

        // Outside Mouselook, D-Pad holds and taps turn the avatar as before.
        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            val holdLeft = resolveTouchHorizontalMovementForCameraMode(
                mode = mode,
                stick = TouchJoystickState.NEUTRAL,
                uiTurn = 1,
                stepStrafe = 0,
                stepTurn = 0,
            )
            assertEquals(0, holdLeft.strafe)
            assertEquals(1, holdLeft.turn)
            assertEquals(1f, holdLeft.activeTurnRate, 1e-5f)
            assertEquals(WorldAction.TURN_LEFT, resolveDpadHorizontalTapAction(mode, isLeft = true))
            assertEquals(WorldAction.TURN_RIGHT, resolveDpadHorizontalTapAction(mode, isLeft = false))
        }
    }

    @Test
    fun mouselookKeepsStandardStrafingWhenPreserveTurnInMouselookIsFalse() {
        val holdLeft = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 1,
            stepStrafe = 0,
            stepTurn = 0,
            dpadStrafeActive = false,
            preserveTurnInMouselook = false,
        )
        assertEquals(1, holdLeft.strafe)
        assertEquals(0, holdLeft.turn)
        assertEquals(0, holdLeft.stepTurn)
        assertEquals(0f, holdLeft.activeTurnRate, 1e-5f)

        val holdRight = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = -1,
            stepStrafe = 0,
            stepTurn = 0,
            dpadStrafeActive = false,
            preserveTurnInMouselook = false,
        )
        assertEquals(-1, holdRight.strafe)
        assertEquals(0, holdRight.turn)
        assertEquals(0, holdRight.stepTurn)
        assertEquals(0f, holdRight.activeTurnRate, 1e-5f)

        val tapTurn = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = -1,
            dpadStrafeActive = false,
            preserveTurnInMouselook = false,
        )
        assertEquals(-1, tapTurn.strafe)
        assertEquals(0, tapTurn.turn)
        assertEquals(0, tapTurn.stepTurn)
        assertEquals(0f, tapTurn.activeTurnRate, 1e-5f)
    }

    @Test
    fun theaterModeDpadHoldsStrafeOutsideMouselookWhileStandardHudStaysTurnOnly() {
        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
            // Standard HUD (theaterCockpitActive = false) stays Turn-only outside Mouselook even if STRAFE is preferred.
            val standardDpadStrafeActive = resolveDpadStrafeActive(
                theaterCockpitActive = false,
                mode = mode,
                preferredHorizontalMode = JoystickHorizontalMode.STRAFE,
            )
            assertFalse(standardDpadStrafeActive)
            val standardHoldLeft = resolveTouchHorizontalMovementForCameraMode(
                mode = mode,
                stick = TouchJoystickState.NEUTRAL,
                uiTurn = 1,
                stepStrafe = 0,
                stepTurn = 0,
                dpadStrafeActive = standardDpadStrafeActive,
            )
            assertEquals(0, standardHoldLeft.strafe)
            assertEquals(1, standardHoldLeft.turn)
            assertEquals(1f, standardHoldLeft.activeTurnRate, 1e-5f)

            // Theater Mode D-pad in STRAFE mode strafes with zero yaw rotation outside Mouselook.
            val theaterStrafeActive = resolveDpadStrafeActive(
                theaterCockpitActive = true,
                mode = mode,
                preferredHorizontalMode = JoystickHorizontalMode.STRAFE,
            )
            assertTrue(theaterStrafeActive)
            val holdLeftStrafe = resolveTouchHorizontalMovementForCameraMode(
                mode = mode,
                stick = TouchJoystickState.NEUTRAL,
                uiTurn = 1,
                stepStrafe = 0,
                stepTurn = 0,
                dpadStrafeActive = theaterStrafeActive,
            )
            assertEquals(1, holdLeftStrafe.strafe)
            assertEquals(0, holdLeftStrafe.turn)
            assertEquals(0f, holdLeftStrafe.activeTurnRate, 1e-5f)

            val holdRightStrafe = resolveTouchHorizontalMovementForCameraMode(
                mode = mode,
                stick = TouchJoystickState.NEUTRAL,
                uiTurn = -1,
                stepStrafe = 0,
                stepTurn = 0,
                dpadStrafeActive = theaterStrafeActive,
            )
            assertEquals(-1, holdRightStrafe.strafe)
            assertEquals(0, holdRightStrafe.turn)
            assertEquals(0f, holdRightStrafe.activeTurnRate, 1e-5f)

            // Mid-hold toggle back to TURN remaps immediately to turning with zero strafe.
            val theaterTurnActive = resolveDpadStrafeActive(
                theaterCockpitActive = true,
                mode = mode,
                preferredHorizontalMode = JoystickHorizontalMode.TURN,
            )
            assertFalse(theaterTurnActive)
            val midHoldTurn = resolveTouchHorizontalMovementForCameraMode(
                mode = mode,
                stick = TouchJoystickState.NEUTRAL,
                uiTurn = 1,
                stepStrafe = 0,
                stepTurn = 0,
                dpadStrafeActive = theaterTurnActive,
            )
            assertEquals(0, midHoldTurn.strafe)
            assertEquals(1, midHoldTurn.turn)
            assertEquals(1f, midHoldTurn.activeTurnRate, 1e-5f)

            // Virtual joystick strafe still takes precedence over D-pad strafe when both are active.
            val activeStrafeStick = TouchJoystickState(
                active = true,
                strafeDir = -1,
            )
            val stickPrecedence = resolveTouchHorizontalMovementForCameraMode(
                mode = mode,
                stick = activeStrafeStick,
                uiTurn = 1,
                stepStrafe = 0,
                stepTurn = 0,
                dpadStrafeActive = theaterStrafeActive,
            )
            assertEquals(-1, stickPrecedence.strafe)
            assertEquals(0, stickPrecedence.turn)
            assertEquals(0f, stickPrecedence.activeTurnRate, 1e-5f)
        }
    }

    @Test
    fun midPressCameraModeTransitionsImmediatelyRemapWithoutStuckStates() {
        // 1) Touch joystick held left in ORBIT (TURN mode) -> emits turnRate = +1f.
        val (orbitStick, _) = VirtualJoystickMath.resolve(
            dxPx = -95f,
            dyPx = 0f,
            maxRadiusPx = 100f,
            horizontalMode = effectiveJoystickHorizontalMode(CameraMode.ORBIT, JoystickHorizontalMode.TURN),
        )
        assertEquals(0, orbitStick.strafeDir)
        assertTrue(orbitStick.turnRate > 0.9f)
        assertFalse(orbitStick.runDetent)

        val tickOrbit = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.ORBIT,
            stick = orbitStick,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(0, tickOrbit.strafe)
        assertEquals(1, tickOrbit.turn)
        assertEquals(orbitStick.turnRate, tickOrbit.activeTurnRate, 1e-5f)

        // Immediately on entering MOUSELOOK (even before joystick re-emits), movement tick remaps turnRate -> strafe.
        val tickEnterMouselookBeforeReemit = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = orbitStick,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(1, tickEnterMouselookBeforeReemit.strafe)
        assertEquals(0, tickEnterMouselookBeforeReemit.turn)
        assertEquals(0f, tickEnterMouselookBeforeReemit.activeTurnRate, 1e-5f)

        // After joystick re-resolves for MOUSELOOK effective mode, strafeDir and runDetent are active.
        val (mlStick, _) = VirtualJoystickMath.resolve(
            dxPx = -95f,
            dyPx = 0f,
            maxRadiusPx = 100f,
            horizontalMode = effectiveJoystickHorizontalMode(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN),
        )
        assertEquals(1, mlStick.strafeDir)
        assertEquals(0f, mlStick.turnRate, 1e-5f)
        assertTrue(mlStick.runDetent)

        // Exiting MOUSELOOK back to ORBIT while still holding D-Pad Left immediately restores turn and clears strafe.
        val dpadEnterMl = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.MOUSELOOK,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 1,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(1, dpadEnterMl.strafe)
        assertEquals(0, dpadEnterMl.turn)

        val dpadExitMl = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.ORBIT,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 1,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(0, dpadExitMl.strafe)
        assertEquals(1, dpadExitMl.turn)
        assertEquals(1f, dpadExitMl.activeTurnRate, 1e-5f)

        // Releasing clears all outputs with zero stuck state.
        val released = resolveTouchHorizontalMovementForCameraMode(
            mode = CameraMode.ORBIT,
            stick = TouchJoystickState.NEUTRAL,
            uiTurn = 0,
            stepStrafe = 0,
            stepTurn = 0,
        )
        assertEquals(0, released.strafe)
        assertEquals(0, released.turn)
        assertEquals(0f, released.activeTurnRate, 1e-5f)
    }

    @Test
    fun joystickTalkBackSemanticsReportStrafeInMouselookAndTurnOutside() {
        val labels = VirtualJoystickActionLabels(
            moveForward = "Move forward",
            moveBackward = "Move backward",
            turnLeft = "Turn left",
            turnRight = "Turn right",
            strafeLeft = "Strafe left",
            strafeRight = "Strafe right",
            switchToDpad = "Switch to D-Pad",
        )

        val mouselookConfig = SemanticsConfiguration()
        VirtualJoystickAccessibility.buildJoystickSemantics(
            contentDescription = "Joystick strafe",
            stateDescription = "Neutral",
            horizontalMode = effectiveJoystickHorizontalMode(CameraMode.MOUSELOOK, JoystickHorizontalMode.TURN),
            labels = labels,
            onStepDirection = {},
        ).invoke(mouselookConfig)
        val mouselookActions = mouselookConfig[SemanticsActions.CustomActions].map { it.label }
        assertTrue("Strafe left" in mouselookActions)
        assertTrue("Strafe right" in mouselookActions)
        assertFalse("Turn left" in mouselookActions)
        assertFalse("Turn right" in mouselookActions)

        val orbitConfig = SemanticsConfiguration()
        VirtualJoystickAccessibility.buildJoystickSemantics(
            contentDescription = "Joystick turn",
            stateDescription = "Neutral",
            horizontalMode = effectiveJoystickHorizontalMode(CameraMode.ORBIT, JoystickHorizontalMode.TURN),
            labels = labels,
            onStepDirection = {},
        ).invoke(orbitConfig)
        val orbitActions = orbitConfig[SemanticsActions.CustomActions].map { it.label }
        assertTrue("Turn left" in orbitActions)
        assertTrue("Turn right" in orbitActions)
        assertFalse("Strafe left" in orbitActions)
        assertFalse("Strafe right" in orbitActions)
    }

    @Test
    fun reactiveCameraModeFlowSyncsAoMouselookStandDisableAndSessionAcrossOverlayAndForcedSit() = runBlocking {
        val rig = CameraRig()
        val standItemId = UUID.fromString("20000000-0000-4000-8000-000000000000")
        val standAnimId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val aoProfile = AoProfile(
            enabled = true,
            activeSetId = "ml",
            sets = listOf(
                AoSet(
                    id = "ml",
                    name = "Default",
                    mouselookStandDisable = true,
                    slots = mapOf(
                        AoSlot.STAND to listOf(AoAnimEntry(itemId = standItemId, assetId = standAnimId, name = "Idle Stand")),
                    ),
                ),
            ),
        )
        val aoController = ClientAoController()
        val stubHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = HttpResponse(404, ByteArray(0))
        }
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(http = stubHttp, scope = sessionScope)
            var aoMouselookActive = false

            val collectorJob = collectorScope.launch {
                collectCameraMouselookMode(rig.modeFlow) { isMouselook ->
                    aoMouselookActive = isMouselook
                    session.setMouselook(isMouselook)
                }
            }

            // Initial ORBIT state: Stand AO plays and session mouselook is false.
            assertFalse(aoMouselookActive)
            assertFalse(session.isMouselookActive)
            val (_, initialRuntime) = aoController.evaluate(
                profile = aoProfile,
                locomotion = AoLocomotionState(isMouselook = aoMouselookActive),
                nowMs = 1_000L,
            )
            assertEquals(standAnimId, initialRuntime.playingAssetId)

            // Overlay sheet selects MOUSELOOK while world input is inactive: AO stand suppresses and session updates immediately.
            rig.selectMode(CameraMode.MOUSELOOK, avatarYaw = 0f)
            assertTrue(aoMouselookActive)
            assertTrue(session.isMouselookActive)
            val (mlUpdates, mlRuntime) = aoController.evaluate(
                profile = aoProfile,
                locomotion = AoLocomotionState(isMouselook = aoMouselookActive),
                nowMs = 2_000L,
            )
            assertTrue("Entering mouselook must stop Stand AO animation", mlUpdates.any { it.first == standAnimId && !it.second })
            assertEquals(null, mlRuntime.playingAssetId)

            // Overlay sheet selects ORBIT: AO stand resumes and session mouselook clears immediately.
            rig.selectMode(CameraMode.ORBIT, avatarYaw = 0f)
            assertFalse(aoMouselookActive)
            assertFalse(session.isMouselookActive)
            val (_, orbitRuntime) = aoController.evaluate(
                profile = aoProfile,
                locomotion = AoLocomotionState(isMouselook = aoMouselookActive),
                nowMs = 3_000L,
            )
            assertEquals(standAnimId, orbitRuntime.playingAssetId)

            // Forced-mouselook sit transitions CameraRig without manual input: both AO and session update immediately.
            rig.applySitCamera(
                eyeOffset = Vec3(0f, 0f, 0.5f),
                atOffset = Vec3(1f, 0f, 0.5f),
                forceMouselook = true,
                targetId = UUID.randomUUID(),
            )
            assertTrue(aoMouselookActive)
            assertTrue(session.isMouselookActive)

            rig.clearSitCamera()
            assertFalse(aoMouselookActive)
            assertFalse(session.isMouselookActive)

            collectorJob.cancel()
        } finally {
            collectorScope.cancel()
            sessionScope.cancel()
        }
    }

    @Test
    fun seatedBankedMouselookRotatesEyeOffsetAndUpAcrossMonoAndStereo() {
        val scene = SceneStore()
        val avatarId = UUID.randomUUID()
        val bankRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (PI / 4.0).toFloat())
        val avatar = SimObject(
            localId = 43L,
            fullId = avatarId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = bankRot,
            scale = Vec3(0.45f, 0.6f, 2.09f),
        )
        scene.putForTest(avatar)

        val coordinator = SharedAvatarPoseCoordinator()
        val seatedEyeHeight = coordinator.eyeOffsetZ(avatar, scene, isSeated = true)

        val rig = CameraRig()
        rig.updateSitFrame(avatar.position, Quat.IDENTITY)
        rig.updateSeatedAvatarRotation(Quat.IDENTITY)
        rig.toggleMouselook(avatarYaw = 0f)
        rig.pitch = 0f

        rig.updateSitFrame(avatar.position, bankRot)
        rig.updateSeatedAvatarRotation(bankRot)

        val mono = rig.resolveMono(avatar.position, avatarEyeHeight = seatedEyeHeight)
        val (left, right) = rig.resolveStereoEyes(avatar.position, avatarEyeHeight = seatedEyeHeight)

        val expectedEye = avatar.position + bankRot.rotate(Vec3(0f, 0f, seatedEyeHeight))
        val expectedUp = bankRot.rotate(Vec3(0f, 0f, 1f))

        assertEquals(expectedEye.x, mono.eye.x, 1e-4f)
        assertEquals(expectedEye.y, mono.eye.y, 1e-4f)
        assertEquals(expectedEye.z, mono.eye.z, 1e-4f)
        assertEquals(expectedUp.x, mono.up.x, 1e-4f)
        assertEquals(expectedUp.y, mono.up.y, 1e-4f)
        assertEquals(expectedUp.z, mono.up.z, 1e-4f)
        assertEquals(expectedUp.x, left.up.x, 1e-4f)
        assertEquals(expectedUp.y, left.up.y, 1e-4f)
        assertEquals(expectedUp.z, left.up.z, 1e-4f)
        assertEquals(expectedUp.x, right.up.x, 1e-4f)
        assertEquals(expectedUp.y, right.up.y, 1e-4f)
        assertEquals(expectedUp.z, right.up.z, 1e-4f)
    }

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSources(
        *(
            if (moduleDir == "world" && packageName == "app.linkpoint.viewer.world.gles") {
                arrayOf("world" to "app.linkpoint.viewer.world.gles", "world" to "app.linkpoint.viewer.world")
            } else {
                arrayOf(moduleDir to packageName)
            }
            ),
    )
}
