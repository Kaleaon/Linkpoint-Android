package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests for [BuildStudioShapeTab]:
 * hollow-shape nibble preservation, contextual circular-path sliders,
 * sculpted prim authoring & undo/redo, and read-only mesh/permission guards.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioShapeTabComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(session: ViewerSession) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.randomUUID())

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    @Test
    fun hollowShapeIsPreservedAcrossAllParametricPresets() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        var currentParams by mutableStateOf(prim.params)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = prim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        // Select Circle hollow shape (0x10).
        val _ = composeRule.onNodeWithTag("build_hollow_shape_circle")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(0x10, currentParams.profileCurve and 0xF0)

        // Switching across every parametric preset retains the 0x10 hollow shape nibble.
        for (preset in PrimPreset.entries) {
            val _ = composeRule.onNodeWithTag("build_prim_preset_${preset.name.lowercase()}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val expectedProfile = 0x10 or preset.profileCurve
            assertEquals("Preset ${preset.name} must preserve hollow nibble", expectedProfile, currentParams.profileCurve)
            assertEquals(expectedProfile, state.scene.get(prim.localId)!!.params.profileCurve)
        }
    }

    @Test
    fun circularPathSlidersShowForTorusTubeRingAndHideForBoxCylinderPrismSphere() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        var currentParams by mutableStateOf(prim.params)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = prim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val circularSliderTags = listOf(
            "build_shape_slider_hole_size_x",
            "build_shape_slider_hole_size_y",
            "build_shape_slider_revolutions",
            "build_shape_slider_radius_offset",
            "build_shape_slider_skew",
        )

        // Non-circular presets hide the five circular-path sliders.
        for (preset in listOf(PrimPreset.BOX, PrimPreset.CYLINDER, PrimPreset.PRISM, PrimPreset.SPHERE)) {
            val _ = composeRule.onNodeWithTag("build_prim_preset_${preset.name.lowercase()}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            for (tag in circularSliderTags) {
                composeRule.onNodeWithTag(tag).assertDoesNotExist()
            }
        }

        // Torus, Tube, and Ring display all five circular-path sliders.
        var expandedCircularPath = false
        for (preset in listOf(PrimPreset.TORUS, PrimPreset.TUBE, PrimPreset.RING)) {
            val _ = composeRule.onNodeWithTag("build_prim_preset_${preset.name.lowercase()}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            if (!expandedCircularPath) {
                val _ = composeRule
                    .onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.SHAPE_CIRCULAR_PATH))
                    .performScrollTo()
                    .performClick()
                composeRule.waitForIdle()
                expandedCircularPath = true
            }
            for (tag in circularSliderTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun sculptedModePicksTextureSetsStitchingFlagsAppliesAndSupportsUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        var currentParams by mutableStateOf(prim.params)
        var currentSculpt by mutableStateOf<SculptInfo?>(null)
        val pickedAssetId = UUID.randomUUID()
        var recordedSculpt: SculptInfo? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = prim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        sculptInfo = currentSculpt,
                        onSculptInfoChange = { currentSculpt = it },
                        onOpenAssetPicker = { assetType, _, onPicked ->
                            assertEquals(InventoryActionLogic.ASSET_TEXTURE, assetType)
                            onPicked(pickedAssetId, "Test Sculpt Map")
                        },
                        onRecordShapeEdit = { _, sculpt -> recordedSculpt = sculpt },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        // Switch to Sculpted mode: parametric sliders disappear, sculpt controls appear.
        val _ = composeRule.onNodeWithTag("build_prim_preset_sculpted")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("build_shape_slider_hollow").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_sculpt_controls").assertIsDisplayed()

        // Pick sculpt map texture via AssetPicker callback.
        val _ = composeRule.onNodeWithTag("build_sculpt_pick_texture")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_sculpt_map_name").assertIsDisplayed()

        // Select Torus stitching (2), enable Mirror (0x80) and Invert (0x40), then Apply.
        val _ = composeRule.onNodeWithTag("build_sculpt_stitching_torus")
            .performScrollTo()
            .performClick()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("build_sculpt_mirror").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_sculpt_invert").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_apply_sculpt")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val expectedSculpt = SculptInfo(
            assetId = pickedAssetId,
            type = 2 or BuildStudioShapeLogic.LL_SCULPT_FLAG_MIRROR or BuildStudioShapeLogic.LL_SCULPT_FLAG_INVERT,
        )
        assertEquals(expectedSculpt, currentSculpt)
        assertEquals(expectedSculpt, recordedSculpt)
        assertEquals(expectedSculpt, state.scene.get(prim.localId)!!.sculpt)
    }

    @Test
    fun meshObjectShowsReadOnlyNoticeAndDisablesAllShapeAndSculptWrites() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val meshAssetId = UUID.randomUUID()
        val meshPrim = SimObject(
            localId = 801L,
            fullId = UUID.randomUUID(),
            sculpt = SculptInfo(assetId = meshAssetId, type = 5),
        )
        state.scene.putObject(meshPrim)

        var currentParams by mutableStateOf(meshPrim.params)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = meshPrim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        sculptInfo = meshPrim.sculpt,
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_shape_mesh_readonly_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_copy_shape").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_paste_shape").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_prim_preset_box").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_prim_preset_sculpted").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_hollow_shape_circle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_apply_shape").performScrollTo().assertIsNotEnabled()
        assertEquals(meshPrim.sculpt, state.scene.get(801L)!!.sculpt)
    }

    @Test
    fun noModifyPermissionShowsReadOnlyNoticeAndDisablesControls() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.TORUS))
        val prim = state.primarySelectedPrim()!!

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = prim,
                        shapeParams = prim.params,
                        onShapeParamsChange = {},
                        canModifyObject = false,
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_shape_readonly_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_copy_shape").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_paste_shape").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_prim_preset_torus").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_prim_preset_sculpted").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_apply_shape").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun buildStudioSheetUndoRedoReplaysSculptChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)
        val obj = SimObject(
            localId = 905L,
            fullId = UUID(0L, 905L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            textures = TextureEntry(
                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            ),
        )
        app.host.session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = obj,
                    initialTab = BuildStudioTab.SHAPE,
                    onClose = {},
                )
            }
        }

        // Convert to Torus with Circle hollow shape, then undo and redo.
        val _ = composeRule.onNodeWithTag("build_hollow_shape_circle").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_prim_preset_torus").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0x10, app.host.session.scene.get(905L)?.params?.profileCurve)
        val _ = composeRule.onNodeWithTag("build_studio_undo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(PrimParams().profileCurve, app.host.session.scene.get(905L)?.params?.profileCurve)
        val _ = composeRule.onNodeWithTag("build_studio_redo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(0x10, app.host.session.scene.get(905L)?.params?.profileCurve)

        // Now switch to Sculpted, enter sculpt map UUID, choose Torus + Mirror, Apply, then Undo and Redo.
        val sculptAssetId = UUID.randomUUID()
        val _ = composeRule.onNodeWithTag("build_prim_preset_sculpted").performScrollTo().performClick()
        composeRule.waitForIdle()
        val uuidField = composeRule.onNodeWithTag("build_sculpt_map_uuid")
        val _ = uuidField.performScrollTo()
        uuidField.performTextInput(sculptAssetId.toString())
        val _ = composeRule.onNodeWithTag("build_sculpt_stitching_torus").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_sculpt_mirror").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_apply_sculpt").performScrollTo().performClick()
        composeRule.waitForIdle()

        val expectedSculpt = SculptInfo(sculptAssetId, 2 or BuildStudioShapeLogic.LL_SCULPT_FLAG_MIRROR)
        assertEquals(expectedSculpt, app.host.session.scene.get(905L)?.sculpt)

        val _ = composeRule.onNodeWithTag("build_studio_undo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertNull(app.host.session.scene.get(905L)?.sculpt)

        val _ = composeRule.onNodeWithTag("build_studio_redo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(expectedSculpt, app.host.session.scene.get(905L)?.sculpt)
    }

    @Test
    fun shapeLogicHelpersEncodeAndDecodeCorrectly() {
        assertFalse(BuildStudioShapeLogic.isCircularPathPrim(PrimParams(pathCurve = 0x10, profileCurve = 1)))
        assertFalse(BuildStudioShapeLogic.isCircularPathPrim(PrimParams(pathCurve = 0x20, profileCurve = 5)))
        assertTrue(BuildStudioShapeLogic.isCircularPathPrim(PrimParams(pathCurve = 0x20, profileCurve = 0)))
        assertTrue(BuildStudioShapeLogic.isCircularPathPrim(PrimParams(pathCurve = 0x20, profileCurve = 0x21)))

        val encoded = BuildStudioShapeLogic.encodeSculptType(stitchingCode = 2, mirror = true, invert = true)
        assertEquals(0xC2, encoded)
        val info = SculptInfo(UUID.randomUUID(), encoded)
        assertEquals(2, BuildStudioShapeLogic.decodeStitchingCode(info))
        assertTrue(BuildStudioShapeLogic.decodeMirrorFlag(info))
        assertTrue(BuildStudioShapeLogic.decodeInvertFlag(info))
        assertNull(BuildStudioTextureLogic.parseRequiredUuid("not-a-uuid"))
    }

    @Test
    fun copyAndPasteParametricShapeTransfersParamsAndRecordsUndo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val sourcePrim = state.primarySelectedPrim()!!
        val sourceParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0x10,
            profileHollow = 0.45f,
            pathBegin = 0.1f,
            pathEnd = 0.85f,
            twist = 0.25f,
        )
        assertTrue(backend.updateObjectShape(sourcePrim.localId, sourceParams))

        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val targetPrim = state.primarySelectedPrim()!!

        var activePrim by mutableStateOf(state.scene.get(sourcePrim.localId)!!)
        var currentParams by mutableStateOf(activePrim.params)
        var clipboard by mutableStateOf(BuildShapeClipboard())
        var recordedParams: PrimParams? = null
        var recordedSculpt: SculptInfo? = SculptInfo(UUID.randomUUID(), 1)
        var lastStatus: Pair<String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = activePrim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        shapeClipboard = clipboard,
                        onShapeClipboardChange = { clipboard = it },
                        onRecordShapeEdit = { params, sculpt ->
                            recordedParams = params
                            recordedSculpt = sculpt
                        },
                        onStatus = { msg, isError -> lastStatus = msg to isError },
                    )
                }
            }
        }

        // Empty clipboard disables Paste Shape; Copy Shape is enabled and meets 48dp touch target.
        val _ = composeRule.onNodeWithTag("build_paste_shape")
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_copy_shape")
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(BuildShapeClipboard(params = sourceParams, sculpt = null), clipboard)
        assertEquals(false, lastStatus?.second)

        // Switch selection to target prim and paste.
        activePrim = state.scene.get(targetPrim.localId)!!
        currentParams = activePrim.params
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_paste_shape")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(sourceParams, currentParams)
        assertEquals(sourceParams, state.scene.get(targetPrim.localId)!!.params)
        assertNull(state.scene.get(targetPrim.localId)!!.sculpt)
        assertEquals(sourceParams, recordedParams)
        assertNull(recordedSculpt)
        assertEquals(false, lastStatus?.second)
    }

    @Test
    fun pastingParametricShapeOntoSculptedPrimClearsSculptInfo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val initialSculpt = SculptInfo(
            assetId = UUID.randomUUID(),
            type = 2 or BuildStudioShapeLogic.LL_SCULPT_FLAG_MIRROR,
        )
        assertTrue(backend.updateObjectSculpt(prim.localId, initialSculpt))
        val sculptedPrim = state.scene.get(prim.localId)!!

        val copiedParametric = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0x10,
            profileHollow = 0.35f,
        )
        var currentParams by mutableStateOf(sculptedPrim.params)
        var currentSculpt by mutableStateOf<SculptInfo?>(sculptedPrim.sculpt)
        var recordedParams: PrimParams? = null
        var recordedSculpt: SculptInfo? = initialSculpt

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = sculptedPrim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        sculptInfo = currentSculpt,
                        onSculptInfoChange = { currentSculpt = it },
                        shapeClipboard = BuildShapeClipboard(params = copiedParametric, sculpt = null),
                        onShapeClipboardChange = {},
                        onRecordShapeEdit = { params, sculpt ->
                            recordedParams = params
                            recordedSculpt = sculpt
                        },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_sculpt_controls").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_paste_shape").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(copiedParametric, currentParams)
        assertNull(currentSculpt)
        assertEquals(copiedParametric, state.scene.get(prim.localId)!!.params)
        assertNull(state.scene.get(prim.localId)!!.sculpt)
        assertEquals(copiedParametric, recordedParams)
        assertNull(recordedSculpt)
        composeRule.onNodeWithTag("build_sculpt_controls").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_shape_slider_hollow").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun pastingSculptedShapeOntoParametricPrimAppliesSculptInfoAndSwitchesMode() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val copiedSculpt = SculptInfo(
            assetId = UUID.randomUUID(),
            type = 3 or BuildStudioShapeLogic.LL_SCULPT_FLAG_INVERT,
        )
        val copiedClipboard = BuildShapeClipboard(params = prim.params, sculpt = copiedSculpt)

        var currentParams by mutableStateOf(prim.params)
        var currentSculpt by mutableStateOf<SculptInfo?>(null)
        var recordedSculpt: SculptInfo? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = prim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        sculptInfo = currentSculpt,
                        onSculptInfoChange = { currentSculpt = it },
                        shapeClipboard = copiedClipboard,
                        onShapeClipboardChange = {},
                        onRecordShapeEdit = { _, sculpt -> recordedSculpt = sculpt },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_paste_shape").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(copiedSculpt, currentSculpt)
        assertEquals(copiedSculpt, recordedSculpt)
        assertEquals(copiedSculpt, state.scene.get(prim.localId)!!.sculpt)
        val _ = composeRule.onNodeWithTag("build_sculpt_controls").assertIsDisplayed()
    }

    @Test
    fun meshAndDisconnectedReadOnlyObjectsDisablePasteShapeEvenWithClipboard() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val meshPrim = SimObject(
            localId = 802L,
            fullId = UUID.randomUUID(),
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 5),
        )
        state.scene.putObject(meshPrim)

        val populatedClipboard = BuildShapeClipboard(params = PrimParams(profileHollow = 0.5f), sculpt = null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = meshPrim,
                        shapeParams = meshPrim.params,
                        onShapeParamsChange = {},
                        sculptInfo = meshPrim.sculpt,
                        shapeClipboard = populatedClipboard,
                        onShapeClipboardChange = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_copy_shape").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_paste_shape").assertIsNotEnabled()
    }

    @Test
    fun shapeClipboardLogicHandlesMeshAndInvalidSculptUuidFallback() {
        val sampleParams = PrimParams(pathCurve = 0x20, profileCurve = 0x10, profileHollow = 0.4f)
        val validSculptId = UUID.randomUUID()
        val validSculpt = SculptInfo(validSculptId, 2 or BuildStudioShapeLogic.LL_SCULPT_FLAG_MIRROR)
        val meshSculpt = SculptInfo(UUID.randomUUID(), 5)

        // Mesh is rejected on copy.
        assertEquals(
            BuildStudioShapeLogic.CopyShapeResult.MeshUnsupported,
            BuildStudioShapeLogic.copyShape(
                shapeParams = sampleParams,
                isSculptMode = false,
                sculptInfo = meshSculpt,
                sculptUuidInput = "",
                sculptStitching = 1,
                sculptMirror = false,
                sculptInvert = false,
                isMeshObject = true,
            ),
        )

        // Sculpted copy with invalid or nil UUID input falls back to existing valid sculptInfo.
        val fallbackResult = BuildStudioShapeLogic.copyShape(
            shapeParams = sampleParams,
            isSculptMode = true,
            sculptInfo = validSculpt,
            sculptUuidInput = "00000000-0000-0000-0000-000000000000",
            sculptStitching = 1,
            sculptMirror = false,
            sculptInvert = false,
            isMeshObject = false,
        )
        assertEquals(
            BuildStudioShapeLogic.CopyShapeResult.Copied(BuildShapeClipboard(sampleParams, validSculpt)),
            fallbackResult,
        )

        // Sculpted copy with invalid input and no valid sculptInfo returns InvalidSculptMap.
        assertEquals(
            BuildStudioShapeLogic.CopyShapeResult.InvalidSculptMap,
            BuildStudioShapeLogic.copyShape(
                shapeParams = sampleParams,
                isSculptMode = true,
                sculptInfo = null,
                sculptUuidInput = "not-a-uuid",
                sculptStitching = 1,
                sculptMirror = false,
                sculptInvert = false,
                isMeshObject = false,
            ),
        )

        // Paste plans: empty -> null; parametric onto parametric -> shouldUpdateSculpt=false;
        // parametric onto sculpted -> shouldUpdateSculpt=true, targetSculpt=null.
        assertNull(BuildStudioShapeLogic.planPasteShape(BuildShapeClipboard(), currentSculpt = null))
        val paramOnParam = BuildStudioShapeLogic.planPasteShape(
            BuildShapeClipboard(sampleParams, null),
            currentSculpt = null,
        )!!
        assertEquals(sampleParams, paramOnParam.params)
        assertNull(paramOnParam.targetSculpt)
        assertFalse(paramOnParam.shouldUpdateSculpt)

        val paramOnSculpt = BuildStudioShapeLogic.planPasteShape(
            BuildShapeClipboard(sampleParams, null),
            currentSculpt = validSculpt,
        )!!
        assertEquals(sampleParams, paramOnSculpt.params)
        assertNull(paramOnSculpt.targetSculpt)
        assertTrue(paramOnSculpt.shouldUpdateSculpt)

        val sculptOnParam = BuildStudioShapeLogic.planPasteShape(
            BuildShapeClipboard(sampleParams, validSculpt),
            currentSculpt = null,
        )!!
        assertEquals(validSculpt, sculptOnParam.targetSculpt)
        assertTrue(sculptOnParam.shouldUpdateSculpt)
    }

    @Test
    fun buildStudioSheetShapeClipboardPersistsAcrossObjectsAndSupportsUndoRedo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)
        app.host.buildShapeClipboard.value = BuildShapeClipboard()
        try {
            val sourceParams = PrimParams(pathCurve = 0x20, profileCurve = 0x10, profileHollow = 0.5f)
            val sourceObj = SimObject(
                localId = 906L,
                fullId = UUID(0L, 906L),
                position = Vec3(128f, 128f, 25f),
                scale = Vec3(1f, 1f, 1f),
                rotation = Quat.IDENTITY,
                params = sourceParams,
                textures = TextureEntry(
                    FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    emptyMap(),
                ),
            )
            val targetObj = SimObject(
                localId = 907L,
                fullId = UUID(0L, 907L),
                position = Vec3(130f, 128f, 25f),
                scale = Vec3(1f, 1f, 1f),
                rotation = Quat.IDENTITY,
                params = PrimParams(),
                textures = TextureEntry(
                    FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    emptyMap(),
                ),
            )
            app.host.session.scene.putForTest(sourceObj)
            app.host.session.scene.putForTest(targetObj)

            var selectedObj by mutableStateOf(sourceObj)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = selectedObj,
                        initialTab = BuildStudioTab.SHAPE,
                        onClose = {},
                    )
                }
            }

            val _ = composeRule.onNodeWithTag("build_copy_shape").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(BuildShapeClipboard(params = sourceParams, sculpt = null), app.host.buildShapeClipboard.value)

            selectedObj = targetObj
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("build_paste_shape").performScrollTo().assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(sourceParams, app.host.session.scene.get(907L)?.params)

            val _ = composeRule.onNodeWithTag("build_studio_undo_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(PrimParams(), app.host.session.scene.get(907L)?.params)

            val _ = composeRule.onNodeWithTag("build_studio_redo_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(sourceParams, app.host.session.scene.get(907L)?.params)
        } finally {
            app.host.buildShapeClipboard.value = BuildShapeClipboard()
        }
    }
}
