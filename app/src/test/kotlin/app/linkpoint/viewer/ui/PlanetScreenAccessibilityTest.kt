package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import app.linkpoint.core.worlds.MoveInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlanetScreenAccessibilityTest {

    private fun resolvePlanetScreenSource(): File {
        val direct = File("src/main/kotlin/app/linkpoint/viewer/ui/PlanetScreen.kt")
        if (direct.exists()) return direct
        return File("app/src/main/kotlin/app/linkpoint/viewer/ui/PlanetScreen.kt")
    }

    @Test
    fun allEightMovementPadsExposeDescriptiveTextLabelsInsteadOfRawGlyphs() {
        val pads = PlanetScreenAccessibility.MOVEMENT_PADS
        assertEquals(8, pads.size)
        assertEquals(
            listOf(
                "Turn left",
                "Turn right",
                "Look up",
                "Look down",
                "Strafe left",
                "Strafe right",
                "Move forward",
                "Move backward",
            ),
            pads.map { it.contentDescription },
        )
        assertEquals(8, pads.map { it.tag }.toSet().size)
        for (pad in pads) {
            assertTrue("Pad ${pad.tag} description must not be blank", pad.contentDescription.isNotBlank())
            assertTrue(
                "Pad ${pad.tag} description must differ from raw glyph '${pad.glyph}'",
                pad.contentDescription != pad.glyph,
            )
        }
    }

    @Test
    fun viewportContentDescriptionIdentifiesPlanetSurface() {
        assertEquals(
            "3D planet viewport: My World",
            PlanetScreenAccessibility.viewportContentDescription("My World"),
        )
        assertEquals(
            "3D planet viewport",
            PlanetScreenAccessibility.viewportContentDescription("   "),
        )
    }

    @Test
    fun flyToggleSemanticsExposeSwitchRoleToggleableStateAndSpokenStateDescription() {
        val offConfig = SemanticsConfiguration().apply(
            PlanetScreenAccessibility.buildFlyToggleSemantics(flying = false),
        )
        assertEquals(Role.Switch, offConfig[SemanticsProperties.Role])
        assertEquals(listOf("Fly"), offConfig[SemanticsProperties.ContentDescription])
        assertEquals("Flying off", offConfig[SemanticsProperties.StateDescription])
        assertEquals(ToggleableState.Off, offConfig[SemanticsProperties.ToggleableState])

        val onConfig = SemanticsConfiguration().apply(
            PlanetScreenAccessibility.buildFlyToggleSemantics(flying = true),
        )
        assertEquals(Role.Switch, onConfig[SemanticsProperties.Role])
        assertEquals(listOf("Fly"), onConfig[SemanticsProperties.ContentDescription])
        assertEquals("Flying on", onConfig[SemanticsProperties.StateDescription])
        assertEquals(ToggleableState.On, onConfig[SemanticsProperties.ToggleableState])
    }

    @Test
    fun keyboardHandlerMapsWasdArrowsSpaceAndFlyOnKeyDownAndKeyUp() {
        val pressedKeys = mutableSetOf<Key>()
        var input = MoveInput.NONE
        var flyState = false

        fun dispatch(key: Key, type: KeyEventType): Boolean = PlanetScreenAccessibility.handleKeyEvent(
            key = key,
            type = type,
            pressedKeys = pressedKeys,
            currentInput = input,
            onInputUpdated = { input = it },
            onFlyToggled = { flyState = it },
        )

        // W / S forward and backward
        assertTrue(dispatch(Key.W, KeyEventType.KeyDown))
        assertEquals(1.0, input.forward, 1e-6)
        assertTrue(dispatch(Key.W, KeyEventType.KeyUp))
        assertEquals(0.0, input.forward, 1e-6)

        assertTrue(dispatch(Key.S, KeyEventType.KeyDown))
        assertEquals(-1.0, input.forward, 1e-6)
        assertTrue(dispatch(Key.S, KeyEventType.KeyUp))
        assertEquals(0.0, input.forward, 1e-6)

        // A / D strafe left and right
        assertTrue(dispatch(Key.A, KeyEventType.KeyDown))
        assertEquals(-1.0, input.strafe, 1e-6)
        assertTrue(dispatch(Key.A, KeyEventType.KeyUp))
        assertEquals(0.0, input.strafe, 1e-6)

        assertTrue(dispatch(Key.D, KeyEventType.KeyDown))
        assertEquals(1.0, input.strafe, 1e-6)
        assertTrue(dispatch(Key.D, KeyEventType.KeyUp))
        assertEquals(0.0, input.strafe, 1e-6)

        // Arrow keys: up/down move forward/back, left/right turn
        assertTrue(dispatch(Key.DirectionUp, KeyEventType.KeyDown))
        assertEquals(1.0, input.forward, 1e-6)
        assertTrue(dispatch(Key.DirectionUp, KeyEventType.KeyUp))
        assertEquals(0.0, input.forward, 1e-6)

        assertTrue(dispatch(Key.DirectionDown, KeyEventType.KeyDown))
        assertEquals(-1.0, input.forward, 1e-6)
        assertTrue(dispatch(Key.DirectionDown, KeyEventType.KeyUp))
        assertEquals(0.0, input.forward, 1e-6)

        assertTrue(dispatch(Key.DirectionLeft, KeyEventType.KeyDown))
        assertEquals(PlanetScreenAccessibility.TURN_YAW_RATE_RAD_PER_SEC, input.yawRate, 1e-6)
        assertTrue(dispatch(Key.DirectionLeft, KeyEventType.KeyUp))
        assertEquals(0.0, input.yawRate, 1e-6)

        assertTrue(dispatch(Key.DirectionRight, KeyEventType.KeyDown))
        assertEquals(-PlanetScreenAccessibility.TURN_YAW_RATE_RAD_PER_SEC, input.yawRate, 1e-6)
        assertTrue(dispatch(Key.DirectionRight, KeyEventType.KeyUp))
        assertEquals(0.0, input.yawRate, 1e-6)

        // Spacebar jump press & release
        assertTrue(dispatch(Key.Spacebar, KeyEventType.KeyDown))
        assertTrue(input.jump)
        assertTrue(dispatch(Key.Spacebar, KeyEventType.KeyUp))
        assertFalse(input.jump)

        // F toggles fly once per press (ignores key repeats) and clears descend when turning off
        assertTrue(dispatch(Key.F, KeyEventType.KeyDown))
        assertTrue(flyState)
        assertTrue(input.fly)
        assertTrue(dispatch(Key.F, KeyEventType.KeyDown))
        assertTrue("Key repeat must not flip fly off", flyState)
        assertTrue(dispatch(Key.F, KeyEventType.KeyUp))

        input = input.copy(descend = true)
        assertTrue(dispatch(Key.F, KeyEventType.KeyDown))
        assertFalse(flyState)
        assertFalse(input.fly)
        assertFalse("Disabling fly must clear descend", input.descend)
        assertTrue(dispatch(Key.F, KeyEventType.KeyUp))
    }

    @Test
    fun keyboardHandlerPassesThroughFocusTraversalEscapeAndFocusedButtonActivationKeys() {
        val pressedKeys = mutableSetOf<Key>()
        var input = MoveInput.NONE
        var flyToggles = 0

        for (passthroughKey in listOf(Key.Tab, Key.Escape, Key.Enter, Key.NumPadEnter, Key.DirectionCenter)) {
            assertFalse(
                "Expected $passthroughKey KeyDown to pass through",
                PlanetScreenAccessibility.handleKeyEvent(
                    key = passthroughKey,
                    type = KeyEventType.KeyDown,
                    pressedKeys = pressedKeys,
                    currentInput = input,
                    onInputUpdated = { input = it },
                    onFlyToggled = { flyToggles++ },
                ),
            )
        }

        // Focused button handles Spacebar before container shortcut runs
        assertFalse(
            PlanetScreenAccessibility.handleKeyEvent(
                key = Key.Spacebar,
                type = KeyEventType.KeyDown,
                pressedKeys = pressedKeys,
                currentInput = input,
                childControlFocused = true,
                onInputUpdated = { input = it },
                onFlyToggled = { flyToggles++ },
            ),
        )
        assertFalse(input.jump)

        // System modifier chords pass through unchanged
        assertFalse(
            PlanetScreenAccessibility.handleKeyEvent(
                key = Key.W,
                type = KeyEventType.KeyDown,
                pressedKeys = pressedKeys,
                currentInput = input,
                hasSystemModifier = true,
                onInputUpdated = { input = it },
                onFlyToggled = { flyToggles++ },
            ),
        )
        assertEquals(MoveInput.NONE, input)
        assertEquals(0, flyToggles)
    }

    @Test
    fun releaseHeldAxesClearsAllDirectionalAxesWhilePreservingFlyMode() {
        val held = MoveInput(
            strafe = 1.0,
            forward = -1.0,
            yawRate = PlanetScreenAccessibility.TURN_YAW_RATE_RAD_PER_SEC,
            pitchRate = -PlanetScreenAccessibility.LOOK_PITCH_RATE_RAD_PER_SEC,
            jump = true,
            fly = true,
            descend = true,
        )
        val released = PlanetScreenAccessibility.releaseHeldAxes(held)
        assertEquals(
            MoveInput(
                strafe = 0.0,
                forward = 0.0,
                yawRate = 0.0,
                pitchRate = 0.0,
                jump = false,
                fly = true,
                descend = false,
            ),
            released,
        )
    }

    @Test
    fun planetInputControllerMergesKeyboardInputAndClearsHeldAxesOnBlur() {
        val controller = PlanetInputController()
        val pressedKeys = mutableSetOf<Key>()
        var flyState = false

        fun dispatch(key: Key, type: KeyEventType): Boolean = PlanetScreenAccessibility.handleKeyEvent(
            key = key,
            type = type,
            pressedKeys = pressedKeys,
            currentInput = controller.currentKeyboardInput(),
            onInputUpdated = { controller.updateKeyboardInput(it) },
            onFlyToggled = { nextFly ->
                flyState = nextFly
                controller.setFly(nextFly)
            },
        )

        assertTrue(dispatch(Key.F, KeyEventType.KeyDown))
        assertTrue(flyState)
        assertTrue(dispatch(Key.W, KeyEventType.KeyDown))
        assertTrue(dispatch(Key.DirectionLeft, KeyEventType.KeyDown))
        assertTrue(dispatch(Key.Spacebar, KeyEventType.KeyDown))

        val active = controller.consumeForTick()
        assertTrue(active.fly)
        assertEquals(1.0, active.forward, 1e-6)
        assertEquals(PlanetScreenAccessibility.TURN_YAW_RATE_RAD_PER_SEC, active.yawRate, 1e-6)
        assertTrue(active.jump)

        controller.releaseHeldAxes()
        val released = controller.consumeForTick()
        assertTrue("Fly mode must be preserved when releasing held axes on blur", released.fly)
        assertEquals(0.0, released.forward, 1e-6)
        assertEquals(0.0, released.yawRate, 1e-6)
        assertFalse(released.jump)
    }

    @Test
    fun planetScreenSourceUsesAccessibleHoldAndButtonControlsWithoutRawGesturesOrFixedSizes() {
        val source = resolvePlanetScreenSource().readText()
        assertFalse(
            "PlanetScreen.kt must not contain raw detectTapGestures calls",
            "detectTapGestures" in source,
        )
        assertFalse(
            "PlanetScreen.kt must not lock buttons to fixed .size(...) dimensions",
            Regex("""\.size\s*\(""").containsMatchIn(source),
        )
        assertTrue("PlanetScreen.kt must use ThemedHoldActionButton", "ThemedHoldActionButton(" in source)
        assertTrue("PlanetScreen.kt must use ThemedButton", "ThemedButton(" in source)
        assertTrue("PlanetScreen.kt must use defaultMinSize for scalable controls", ".defaultMinSize(" in source)
        assertTrue("PlanetScreen.kt must wire SurfaceView contentDescription", "sv.contentDescription =" in source)
        assertTrue(
            "PlanetScreen.kt must expose Fly toggleable Role.Switch semantics",
            "toggleableState = ToggleableState(fly)" in source,
        )
        assertTrue("PlanetScreen.kt must expose Role.Switch", "Role.Switch" in source)
    }
}
