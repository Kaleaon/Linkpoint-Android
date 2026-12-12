package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral and contract tests for contextual Script Control HUD (`Release Keys` chip and
 * hold-capable `Fire` button) in `WorldScreen.kt`.
 */
class ScriptControlHudTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun releaseKeysChipAppearsOnlyWhenControlsAreCaptured() {
        assertFalse(shouldShowReleaseKeysChip(ScriptControlState.NONE))

        val vehicleControls = ScriptControlState(
            capturedMask = AgentControl.AT_POS or AgentControl.YAW_POS,
            passOnMask = 0L,
        )
        assertTrue(shouldShowReleaseKeysChip(vehicleControls))

        val passOnControls = ScriptControlState(
            capturedMask = AgentControl.ML_LBUTTON_DOWN,
            passOnMask = AgentControl.ML_LBUTTON_DOWN,
        )
        assertTrue(shouldShowReleaseKeysChip(passOnControls))
    }

    @Test
    fun fireButtonAppearsOnlyInMouselookOrButtonCaptureStates() {
        // Hidden during normal exploration with no button capture.
        assertFalse(shouldShowFireButton(isMouselook = false, scriptControls = ScriptControlState.NONE))

        // Hidden when only directional controls (e.g. vehicle steering) are captured outside Mouselook.
        val steeringOnly = ScriptControlState(capturedMask = AgentControl.AT_POS or AgentControl.YAW_POS)
        assertFalse(shouldShowFireButton(isMouselook = false, scriptControls = steeringOnly))

        // Shown in Mouselook even before button capture arrives.
        assertTrue(shouldShowFireButton(isMouselook = true, scriptControls = ScriptControlState.NONE))

        // Shown outside Mouselook when LBUTTON or ML_LBUTTON is captured.
        val lbuttonCapture = ScriptControlState(capturedMask = AgentControl.LBUTTON_DOWN)
        val mlButtonCapture = ScriptControlState(capturedMask = AgentControl.ML_LBUTTON_DOWN)
        assertTrue(shouldShowFireButton(isMouselook = false, scriptControls = lbuttonCapture))
        assertTrue(shouldShowFireButton(isMouselook = false, scriptControls = mlButtonCapture))
    }

    @Test
    fun primaryFireResolutionCombinesTouchKeyboardAndContextualGamepadTrigger() {
        val none = ScriptControlState.NONE
        val buttonCapture = ScriptControlState(capturedMask = AgentControl.ML_LBUTTON_DOWN)

        assertFalse(resolvePrimaryFireActive(false, false, false, false, none))
        assertTrue(resolvePrimaryFireActive(true, false, false, false, none))
        assertTrue(resolvePrimaryFireActive(false, true, false, false, none))

        // Gamepad right trigger does not fire during normal exploration (preserves Zoom In).
        assertFalse(resolvePrimaryFireActive(false, false, true, false, none))
        // Gamepad right trigger fires in Mouselook or when a script captures fire buttons.
        assertTrue(resolvePrimaryFireActive(false, false, true, true, none))
        assertTrue(resolvePrimaryFireActive(false, false, true, false, buttonCapture))
    }

    @Test
    fun worldScreenWiresReleaseKeysChipAndContextualFireButtonWithAccessibilityAndStringResources() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        assertTrue(
            "Release Keys chip must be gated by shouldShowReleaseKeysChip(scriptControls)",
            world.contains("if (shouldShowReleaseKeysChip(scriptControls))"),
        )
        assertTrue(
            "Release Keys chip must call host.session.releaseScriptControls() and expose testTag",
            world.contains("host.session.releaseScriptControls()") &&
                world.contains("testTag(\"world_release_keys_chip\")") &&
                world.contains("stringResource(R.string.world_release_keys_chip)") &&
                world.contains("stringResource(R.string.world_release_keys_cd)"),
        )
        assertTrue(
            "Hardware RELEASE_CONTROLS action must route to releaseScriptControls()",
            world.contains("WorldAction.RELEASE_CONTROLS ->") &&
                world.substringAfter("WorldAction.RELEASE_CONTROLS ->")
                    .substringBefore("WorldAction.SIT_OR_STAND ->")
                    .contains("host.session.releaseScriptControls()"),
        )
        assertTrue(
            "Fire button must be gated by shouldShowFireButton and expose testTag and stringResource",
            world.contains("if (shouldShowFireButton(camMode == CameraMode.MOUSELOOK, scriptControls))") &&
                world.contains("testTag(\"world_fire_button\")") &&
                world.contains("stringResource(R.string.world_fire_button)") &&
                world.contains("stringResource(R.string.world_fire_button_cd)"),
        )
        assertTrue(
            "ContextualFireButton must place modifier: Modifier = Modifier as its first optional parameter",
            world.contains("private fun ContextualFireButton(\n    pressed: Boolean,\n    onPressedChanged: (Boolean) -> Unit,\n    modifier: Modifier = Modifier,\n)"),
        )
        assertTrue(
            "Movement loop must pass primaryFire into host.session.setMovement",
            world.contains("primaryFire = primaryFireActive"),
        )
    }
}
