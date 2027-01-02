package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.InteractionAccess
import app.linkpoint.core.scene.InteractionBlueprint
import app.linkpoint.core.scene.InteractionLslGenerator
import app.linkpoint.core.scene.InteractionTriggerType
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioInteractionComposerRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUpNamedResources() {
        ViewerResourceBridge.install(
            stringProvider = { android.R.string.ok },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { android.R.string.ok },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDownNamedResources() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun addInteractionButtonOpensComposerSwitchesBlueprintsPreviewsCopiesAndDeploys() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val statusMessages = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    val primItems = state.taskInventoryFor(primId)
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        items = primItems,
                        loadState = TaskInventoryLoadState.Loaded(primItems),
                        scriptStatusMap = emptyMap(),
                        onStatus = { msg, err -> val _ = statusMessages.add(msg to err) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contents_add_interaction").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("interaction_composer_sheet").assertIsDisplayed()

        // Switch blueprint to Touch Door and back to Light Switch.
        val _ = composeRule.onNodeWithTag("interaction_blueprint_touch_door").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("interaction_blueprint_light_switch").performClick()
        composeRule.waitForIdle()

        // Select Owner Only access.
        val _ = composeRule.onNodeWithTag("interaction_access_owner_only").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Expand live LSL preview and verify generated code reflects Owner Only + Point Light.
        val _ = composeRule.onNodeWithTag("interaction_lsl_preview_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("interaction_lsl_preview_card")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("interaction_lsl_preview_code")
            .assertExists()
            .assertTextContains("llGetOwner()", substring = true)
            .assertTextContains("PRIM_POINT_LIGHT", substring = true)

        // Copy LSL to clipboard.
        val _ = composeRule.onNodeWithTag("interaction_copy_lsl_button").performClick()
        composeRule.waitForIdle()
        val cm = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        val clipText = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue("Expected clipboard to contain generated LSL", clipText.contains("PRIM_POINT_LIGHT"))

        // Deploy script to prim contents.
        val _ = composeRule.onNodeWithTag("interaction_deploy_script_button").performClick()
        composeRule.waitForIdle()

        val scripts = state.taskInventoryFor(primId).filter { it.isScript }
        assertEquals("Expected one deployed interaction script", 1, scripts.size)
        val deployedSource = backend.taskScriptSourceFor(scripts.single())
        val parsed = InteractionLslGenerator.parseOrNull(deployedSource)
        assertNotNull("Deployed script must parse losslessly", parsed)
        assertEquals(InteractionTriggerType.TOUCH, parsed!!.trigger.type)
        assertEquals(InteractionAccess.OWNER_ONLY, parsed.access)
    }

    @Test
    fun reopeningUnmodifiedComposerScriptRestoresRuleAndUpdatesInPlace() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val selectedInitial = state.scene.get(primId)!!

        val initialSpec = InteractionBlueprint.PROXIMITY_GREETER.toRuleSpec()
        val initialSource = InteractionLslGenerator.generate(initialSpec)
        val deployResult = runBlocking {
            backend.deployTaskScript(
                localId = primId,
                objectId = selectedInitial.fullId,
                name = initialSpec.scriptName,
                source = initialSource,
            )
        }
        assertTrue(deployResult.success)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    val primItems = state.taskInventoryFor(primId)
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        items = primItems,
                        loadState = TaskInventoryLoadState.Loaded(primItems),
                        scriptStatusMap = emptyMap(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Edit in Composer button is shown for unmodified composer-generated scripts.
        val _ = composeRule.onNodeWithTag("contents_edit_in_composer").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("interaction_composer_sheet").assertIsDisplayed()

        // Change access to Group Only and update in place.
        val _ = composeRule.onNodeWithTag("interaction_access_group_only").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("interaction_deploy_script_button").performClick()
        composeRule.waitForIdle()

        val scripts = state.taskInventoryFor(primId).filter { it.isScript }
        assertEquals("Updating existing script must not duplicate script items", 1, scripts.size)
        val updatedSource = backend.taskScriptSourceFor(scripts.single())
        val reparsed = InteractionLslGenerator.parseOrNull(updatedSource)
        assertNotNull(reparsed)
        assertEquals(InteractionTriggerType.PROXIMITY_SENSOR, reparsed!!.trigger.type)
        assertEquals(InteractionAccess.GROUP_ONLY, reparsed.access)
    }

    @Test
    fun manuallyModifiedComposerScriptRoutesOnlyToRawEditor() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val selectedInitial = state.scene.get(primId)!!

        val initialSpec = InteractionBlueprint.HOVER_TEXT.toRuleSpec()
        val initialSource = InteractionLslGenerator.generate(initialSpec)
        val deployResult = runBlocking {
            backend.deployTaskScript(
                localId = primId,
                objectId = selectedInitial.fullId,
                name = initialSpec.scriptName,
                source = initialSource,
            )
        }
        assertTrue(deployResult.success)
        val deployedItem = deployResult.deployedItem!!
        val rawEditorOpened = mutableListOf<TaskInventoryItem>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    val primItems = state.taskInventoryFor(primId)
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        items = primItems,
                        loadState = TaskInventoryLoadState.Loaded(primItems),
                        scriptStatusMap = emptyMap(),
                        onEditScript = { val _ = rawEditorOpened.add(it) },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("contents_edit_in_composer").performScrollTo().assertIsDisplayed()

        // Manually alter the generated script; tamper detection must hide Edit in Composer.
        assertTrue(
            backend.updateTaskScriptSource(
                localId = primId,
                itemId = deployedItem.itemId,
                source = "$initialSource\n// manual customization\n",
            ),
        )
        composeRule.waitForIdle()

        assertNull(
            "Tampered script must not parse as unmodified composer rule",
            InteractionLslGenerator.parseOrNull(backend.taskScriptSourceFor(deployedItem)),
        )
        composeRule.onNodeWithTag("contents_edit_in_composer").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("contents_edit_script").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(deployedItem.itemId), rawEditorOpened.map { it.itemId })
    }

    @Test
    fun lockedOfflineObjectDisablesAddInteractionButton() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val primId = state.primarySelectedId!!
        val ownerMask = state.inspectInfoFor(primId)?.ownerMask ?: 0L
        assertTrue(
            backend.setObjectPermissionMask(
                localId = primId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = ownerMask and ObjectPermissionsLogic.PERM_MOVE.inv(),
                previousMask = ownerMask,
            ),
        )
        assertTrue(backend.isObjectLocked(primId))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(420.dp).verticalScroll(rememberScrollState())) {
                    val _ = state.revision
                    val selected = state.scene.get(primId)!!
                    val primItems = state.taskInventoryFor(primId)
                    BuildStudioContentsTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = state.inspectInfoFor(primId),
                        items = primItems,
                        loadState = TaskInventoryLoadState.Loaded(primItems),
                        scriptStatusMap = emptyMap(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contents_add_interaction").assertIsNotEnabled()
    }
}
