package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.LocalSoundAudition
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.ObjectSound
import app.linkpoint.core.scene.SoundEmitterMode
import app.linkpoint.core.scene.SoundEmitterPreset
import app.linkpoint.core.scene.SoundFlags
import app.linkpoint.core.scene.SoundRadiusPreviewOverride
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioSoundTabComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prePopulatesFromExistingSimObjectSoundAndDeploysValidLslScript() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val existingSoundId = UUID.fromString("44444444-5555-4666-8777-888888888888")
        val existing = state.scene.get(primId)!!
        state.scene.putForTest(
            existing.copy(
                sound = ObjectSound(
                    soundId = existingSoundId,
                    gain = 0.65f,
                    flags = SoundFlags.LOOP or SoundFlags.SYNC_MASTER,
                    radius = 12f,
                ),
            ),
        )

        val auditionEvents = mutableListOf<LocalSoundAudition?>()
        val radiusEvents = mutableListOf<SoundRadiusPreviewOverride?>()
        var showTab by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (showTab) {
                    Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                        val selected = state.scene.get(primId)!!
                        BuildStudioSoundTab(
                            backend = backend,
                            selectedObject = selected,
                            inspectInfo = state.inspectInfoFor(primId),
                            onUpdateSoundAudition = { val _ = auditionEvents.add(it) },
                            onUpdateSoundRadiusPreview = { val _ = radiusEvents.add(it) },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Existing SimObject.sound UUID pre-populates the UUID field.
        val _ = composeRule.onNodeWithTag("sound_uuid_input")
            .performScrollTo()
            .assertTextContains(existingSoundId.toString())

        // Radius preview override is published for the selected prim.
        assertTrue(
            "Expected sound radius preview override with 12m radius",
            radiusEvents.any { it != null && it.localId == primId && it.radiusMeters == 12f },
        )

        // Toggle live audition on -> emits LocalSoundAudition.
        val _ = composeRule.onNodeWithTag("sound_live_audition_switch")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val startedAudition = auditionEvents.lastOrNull()
        assertNotNull("Expected live audition to start", startedAudition)
        assertEquals(existingSoundId, startedAudition!!.soundId)
        assertEquals(12f, startedAudition.radius, 1e-4f)

        // Deploying the script stops local audition and writes LSL to offline prim contents.
        val _ = composeRule.onNodeWithTag("sound_deploy_script_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertNull("Deploying sound script must auto-stop local audition", auditionEvents.last())

        val deployedContents = state.taskInventoryFor(primId)
        assertTrue(
            "Expected deployed sound emitter script in offline prim contents",
            deployedContents.any { it.isScript && it.name.contains("Sound", ignoreCase = true) },
        )

        // Disposing the tab clears both audition and radius preview override.
        showTab = false
        composeRule.waitForIdle()
        assertNull(auditionEvents.last())
        assertNull(radiusEvents.last())
    }

    @Test
    fun presetSelectionUpdatesRadiusPreviewAndMode() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val radiusEvents = mutableListOf<SoundRadiusPreviewOverride?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val selected = state.scene.get(primId)!!
                    BuildStudioSoundTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        onUpdateSoundRadiusPreview = { val _ = radiusEvents.add(it) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_preset_${SoundEmitterPreset.FIREPLACE.name.lowercase()}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val latest = radiusEvents.lastOrNull()
        assertNotNull(latest)
        assertEquals(SoundEmitterPreset.FIREPLACE.radius, latest!!.radiusMeters, 1e-4f)

        val _ = composeRule.onNodeWithTag("sound_mode_${SoundEmitterMode.TRIGGER_LIMITED.name.lowercase()}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
    }
}
