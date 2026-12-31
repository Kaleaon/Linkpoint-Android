package app.linkpoint.viewer.ui

import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArSpatialInspectorReducer
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.ArSpatialInspectorViewportRenderer
import app.linkpoint.viewer.world.ArSpatialMeshLod
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.VSyncMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArSpatialInspectorSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun arModeShowsSurfaceControlsScalePresetsAndHidesLodForBuilds() {
        var dismissed = false
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = { dismissed = true },
                    availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
        }
        composeRule.waitForIdle()

        // Top bar title, dimensions + LI subtitle, and 48dp close button
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Gazebo Arch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_subtitle").assertIsDisplayed()
        val closeBtn = composeRule.onNodeWithTag("ar_spatial_inspector_close_btn")
        val _ = closeBtn.assertIsDisplayed()
        val _ = closeBtn.assertWidthIsAtLeast(48.dp)
        val _ = closeBtn.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithContentDescription("Close Spatial Inspector").assertIsDisplayed()

        // Scale presets: Tabletop (1:8) selected by default, 1:1 True Scale selectable
        val tabletopBtn = composeRule.onNodeWithTag("ar_spatial_inspector_scale_tabletop")
        val trueScaleBtn = composeRule.onNodeWithTag("ar_spatial_inspector_scale_true")
        val _ = tabletopBtn.assertIsSelected()
        val _ = tabletopBtn.assertHeightIsAtLeast(48.dp)
        val _ = trueScaleBtn.assertHeightIsAtLeast(48.dp)
        val _ = trueScaleBtn.performClick()
        composeRule.waitForIdle()
        val _ = trueScaleBtn.assertIsSelected()

        // AR mode shows Live Light Match, Bounds, and Re-anchor; hides 3D fallback badge and Reset View
        val liveLightBtn = composeRule.onNodeWithTag("ar_spatial_inspector_live_light_btn")
        val boundsBtn = composeRule.onNodeWithTag("ar_spatial_inspector_bounds_btn")
        val reanchorBtn = composeRule.onNodeWithTag("ar_spatial_inspector_reanchor_btn")
        val _ = liveLightBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = boundsBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = reanchorBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_spatial_inspector_reset_view_btn").assertDoesNotExist()

        // LOD row is hidden for OfflineBuild subjects
        composeRule.onNodeWithTag("ar_spatial_inspector_lod_row").assertDoesNotExist()

        // Toggling Bounds hides then restores metric callout pills
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertIsDisplayed()
        val _ = boundsBtn.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertDoesNotExist()
        val _ = boundsBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertIsDisplayed()

        // Close dismisses cleanly
        val _ = closeBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun meshUploadSubjectExposesAllFourLodChipsWith48dpTargets() {
        val subject = ArSpatialInspectorSubject.MeshUpload(
            title = "Sculpted Vase",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = Vec3(0.8f, 0.8f, 1.2f),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to 1200,
                ArSpatialMeshLod.MEDIUM to 600,
                ArSpatialMeshLod.LOW to 250,
                ArSpatialMeshLod.LOWEST to 80,
            ),
            landImpact = 2,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = {},
                    availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_lod_row").assertIsDisplayed()
        val highChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_high")
        val medChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_medium")
        val lowChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_low")
        val lowestChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_lowest")

        val _ = highChip.assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = medChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = lowChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = lowestChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val _ = lowChip.performClick()
        composeRule.waitForIdle()
        val _ = lowChip.assertIsSelected()
    }

    @Test
    fun unsupportedArCoreFallsBackTo3dStudioViewAndHidesArSurfaceControls() {
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = {},
                    availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_reset_view_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_bounds_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // AR-only surface & HDR controls must be hidden in 3D studio fallback
        composeRule.onNodeWithTag("ar_spatial_inspector_live_light_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_spatial_inspector_reanchor_btn").assertDoesNotExist()
    }

    @Test
    fun launchEntryPointsInvokeArInspectorCallbacksWithAccessible48dpTargets() {
        var buildClicks = 0
        var meshClicks = 0
        var objectClicks = 0

        val meshInspection = AssetInspection.Mesh(
            isColladaSource = true,
            conversionResult = null,
            parsedModel = MeshUploadEncoder.ParsedModel(name = "Crate", submeshes = emptyList()),
            glbBytes = null,
            llMeshBytes = byteArrayOf(1, 2, 3, 4),
            lodPackage = MeshUploadEncoder.EncodedMeshPackage(
                llMeshBytes = byteArrayOf(1, 2, 3, 4),
                highTriangles = 120,
                mediumTriangles = 60,
                lowTriangles = 24,
                lowestTriangles = 12,
                physicsHullVertices = 8,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            ),
            diagnostics = MeshAssetDiagnosticReport(
                assetId = "test:crate",
                name = "Crate",
                sourceKind = MeshAssetSourceKind.PRIM_VOLUME,
                lod = "high_lod",
                totalVertices = 8,
                totalTriangles = 12,
                faceReports = emptyList(),
                anomalies = emptyList(),
                summaryMessage = "OK",
            ),
        )
        val objId = UUID.randomUUID()
        val hit = PickHit(
            obj = SimObject(localId = 42L, fullId = objId, scale = Vec3(1f, 2f, 3f)),
            distance = 4.2f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3(0.5f, 0.5f, 0f),
            isAvatar = false,
            fullId = objId,
            st = Vec3(0.5f, 0.5f, 0f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    OfflineBuildViewportControlBar(
                        hasSelection = true,
                        canInspectInAr = true,
                        lightingPreset = DressingRoomLightingPreset.SOFT_STUDIO,
                        is2DMode = false,
                        onResetCamera = {},
                        onFocusSelection = {},
                        onSelectLightingPreset = {},
                        onToggle2DMode = {},
                        onInspectInAr = { buildClicks++ },
                    )
                    ColladaToGltfPipelineCard(
                        fileName = "crate.dae",
                        rawByteSize = 1024,
                        stage = MeshConversionStage.GLTF_READY,
                        options = ColladaToGltfOptions(),
                        meshInspection = meshInspection,
                        onOptionsChanged = {},
                        onRunConversion = {},
                        onExportGlb = {},
                        onPreviewInAr = { meshClicks++ },
                    )
                    ObjectInspectorGeometryCard(
                        hit = hit,
                        kind = "Prim",
                        traits = "Root",
                        primCount = 1,
                        effectiveCostState = null,
                        showWeightsBreakdown = false,
                        onToggleWeightsBreakdown = {},
                        onRefreshCost = null,
                        mediaDetailsContent = null,
                        onViewInAr = { objectClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val buildChip = composeRule.onNodeWithTag("offline_build_viewport_inspect_ar")
        val _ = buildChip.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()

        val meshBtn = composeRule.onNodeWithTag("collada_preview_ar_btn")
        val _ = meshBtn.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()

        val objBtn = composeRule.onNodeWithTag("object_inspector_view_in_ar")
        val _ = objBtn.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()

        assertEquals(1, buildClicks)
        assertEquals(1, meshClicks)
        assertEquals(1, objectClicks)
    }

    @Test
    fun arInspectorContentHasZeroLayoutViolationsOn320x640Portrait() {
        assertArInspectorLayoutInvariants(
            qualifiers = "w320dp-h640dp-port",
            configName = "phone_320x640_portrait",
            viewportWidthDp = 320f,
            viewportHeightDp = 640f,
            fontScale = 1.0f,
        )
    }

    @Test
    fun arInspectorContentHasZeroLayoutViolationsOn640x360Landscape() {
        assertArInspectorLayoutInvariants(
            qualifiers = "w640dp-h360dp-land",
            configName = "phone_640x360_landscape",
            viewportWidthDp = 640f,
            viewportHeightDp = 360f,
            fontScale = 1.0f,
            verifyBoundsToggle = true,
        )
    }

    @Test
    fun arInspectorContentHasZeroLayoutViolationsOn360x640At200PercentFontScale() {
        assertArInspectorLayoutInvariants(
            qualifiers = "w360dp-h640dp-port",
            configName = "phone_360x640_font_2x",
            viewportWidthDp = 360f,
            viewportHeightDp = 640f,
            fontScale = 2.0f,
        )
    }

    private fun assertArInspectorLayoutInvariants(
        qualifiers: String,
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
        verifyBoundsToggle: Boolean = false,
    ) {
        val subject = ArSpatialInspectorSubject.MeshUpload(
            title = "Sculpted Gazebo Arch",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to 1200,
                ArSpatialMeshLod.MEDIUM to 600,
                ArSpatialMeshLod.LOW to 250,
                ArSpatialMeshLod.LOWEST to 80,
            ),
            landImpact = 12,
        )

        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(fontScale)
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = fontScale,
                    ),
                ) {
                    LinkpointTheme(palette = Palettes.byKey("ink")) {
                        var state by remember {
                            mutableStateOf(
                                ArSpatialInspectorReducer.onArModeReady(
                                    ArSpatialInspectorReducer.initial(subject),
                                ),
                            )
                        }
                        Box(modifier = Modifier.size(viewportWidthDp.dp, viewportHeightDp.dp)) {
                            ArSpatialInspectorContent(
                                subject = subject,
                                state = state,
                                renderer = null,
                                onDismiss = {},
                                onSelectScalePreset = { preset ->
                                    state = ArSpatialInspectorReducer.selectScalePreset(state, preset)
                                },
                                onPinchScale = {},
                                onDragRotate = { _, _ -> },
                                onTapAnchor = { _, _ -> },
                                onSelectLod = { lod ->
                                    state = ArSpatialInspectorReducer.selectLod(state, lod)
                                },
                                onToggleLiveLightMatch = {
                                    state = ArSpatialInspectorReducer.toggleLiveLightMatch(state)
                                },
                                onToggleBoundsOverlay = {
                                    state = ArSpatialInspectorReducer.toggleBoundsOverlay(state)
                                },
                                onReanchor = {},
                                onReset3dView = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val violations = LayoutInvariantChecker.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = "ar_spatial_inspector",
                surfaceDisplayName = "AR Spatial Inspector",
                configName = configName,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                fontScale = fontScale,
            )
            assertTrue(
                "Expected zero layout invariant violations for $configName, got ${violations.size}:\n" +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )

            if (verifyBoundsToggle) {
                val boundsBtn = composeRule.onNodeWithTag("ar_spatial_inspector_bounds_btn")
                val _ = composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertIsDisplayed()
                for (axis in listOf("x", "y", "z")) {
                    val _ = composeRule.onNodeWithTag("ar_spatial_inspector_dim_$axis").assertIsDisplayed()
                }
                val _ = boundsBtn.performScrollTo().performClick()
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertDoesNotExist()
                val _ = boundsBtn.performScrollTo().performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertIsDisplayed()
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun windows95LayoutPackRendersInspectorControlsSelectionAnd48dpTargets() {
        var dismissed = false
        val win95Layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }
        val subject = ArSpatialInspectorSubject.MeshUpload(
            title = "Retro Console",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = Vec3(1.2f, 0.9f, 1.5f),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to 1600,
                ArSpatialMeshLod.MEDIUM to 800,
                ArSpatialMeshLod.LOW to 320,
                ArSpatialMeshLod.LOWEST to 96,
            ),
            landImpact = 4,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = win95Layout) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = { dismissed = true },
                    availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_top_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_ar_status_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_metric_callouts").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_bottom_dock").assertIsDisplayed()

        val closeBtn = composeRule.onNodeWithTag("ar_spatial_inspector_close_btn")
        val _ = closeBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithContentDescription("Close Spatial Inspector").assertIsDisplayed()

        val tabletopBtn = composeRule.onNodeWithTag("ar_spatial_inspector_scale_tabletop")
        val trueScaleBtn = composeRule.onNodeWithTag("ar_spatial_inspector_scale_true")
        val _ = tabletopBtn.assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = trueScaleBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = trueScaleBtn.performClick()
        composeRule.waitForIdle()
        val _ = trueScaleBtn.assertIsSelected()

        val highChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_high")
        val medChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_medium")
        val _ = highChip.assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = medChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = medChip.performClick()
        composeRule.waitForIdle()
        val _ = medChip.assertIsSelected()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_live_light_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_bounds_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_reanchor_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val _ = closeBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun viewportDpadCaptureMapsArrowsToOrbitZoomKeysToScaleAndActionKeyToArCenterAnchor() {
        val rotations = mutableListOf<Pair<Float, Float>>()
        val scales = mutableListOf<Float>()
        val anchors = mutableListOf<Pair<Float, Float>>()
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )
        val arState = ArSpatialInspectorReducer.onArModeReady(ArSpatialInspectorReducer.initial(subject))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorContent(
                    subject = subject,
                    state = arState,
                    renderer = null,
                    onDismiss = {},
                    onSelectScalePreset = {},
                    onPinchScale = { scales += it },
                    onDragRotate = { dx, dy -> rotations += dx to dy },
                    onTapAnchor = { x, y -> anchors += x to y },
                    onSelectLod = {},
                    onToggleLiveLightMatch = {},
                    onToggleBoundsOverlay = {},
                    onReanchor = {},
                    onReset3dView = {},
                )
            }
        }
        composeRule.waitForIdle()

        val viewport = composeRule.onNodeWithTag("ar_spatial_inspector_viewport")
        val _ = viewport.requestFocus()
            .assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
            .performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = viewport.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        val _ = viewport.performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionDown)
            pressKey(Key.Plus)
            pressKey(Key.Minus)
            pressKey(Key.Two)
            pressKey(Key.Eight)
            pressKey(Key.VolumeUp)
            pressKey(Key.VolumeDown)
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()

        assertEquals(
            listOf(-24f to 0f, 24f to 0f, 0f to -24f, 0f to 24f),
            rotations,
        )
        assertEquals(listOf(1.1f, 0.9f, 1.1f, 0.9f, 1.1f, 0.9f), scales)
        assertEquals(1, anchors.size)
        assertTrue("Expected positive center X coordinate, got ${anchors.single()}", anchors.single().first > 0f)
        assertTrue("Expected positive center Y coordinate, got ${anchors.single()}", anchors.single().second > 0f)

        val _ = viewport.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = viewport.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun sheetBackAndEscapeExitViewportCaptureBeforeDismissing() {
        var dismissed = false
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = { dismissed = true },
                    availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
        }
        composeRule.waitForIdle()

        val viewport = composeRule.onNodeWithTag("ar_spatial_inspector_viewport")
        val _ = viewport.requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = viewport.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        // First Back exits capture mode without dismissing the sheet.
        val _ = viewport.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = viewport.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertFalse(dismissed)

        // Escape also exits capture mode without dismissing the sheet.
        val _ = viewport.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = viewport.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = viewport.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        val _ = viewport.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertFalse(dismissed)

        // Once capture mode is exited, Back dismisses the sheet.
        val _ = viewport.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun keypadModeDisplaysModalSoftKeyBarWithReanchorInArModeAndResetViewIn3dFallback() {
        val softKeyHost = SoftKeyHost()
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                        initialPermissionGranted = true,
                        enableNativeRenderer = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_left").assertIsDisplayed().assertTextContains("Re-anchor")
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertIsDisplayed().assertTextContains("Close")
    }

    @Test
    fun keypadMode3dFallbackDisplaysResetViewAndTouchModeHidesModalSoftKeyBar() {
        val softKeyHost = SoftKeyHost()
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                        initialPermissionGranted = true,
                        enableNativeRenderer = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modal_soft_key_left").assertIsDisplayed().assertTextContains("Reset View")
        val _ = composeRule.onNodeWithTag("modal_soft_key_right").assertIsDisplayed().assertTextContains("Close")
    }

    @Test
    fun touchModeHidesModalSoftKeyBar() {
        val softKeyHost = SoftKeyHost()
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState.INACTIVE,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                        initialPermissionGranted = true,
                        enableNativeRenderer = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
    }

    private class FakeArSpatialInspectorRenderer : ArSpatialInspectorViewportRenderer {
        val appliedTiers = ArrayList<DeviceTier>()
        val appliedSettings = ArrayList<StudioRenderSettings>()
        val selectedLods = ArrayList<ArSpatialMeshLod>()
        val trimTiers = ArrayList<MemoryTrimTier>()
        var destroyCount: Int = 0
            private set

        override fun attach(surfaceView: SurfaceView) = Unit

        override fun setPaused(paused: Boolean) = Unit

        override fun updateSettings(settings: StudioRenderSettings) {
            val _ = appliedSettings.add(settings)
        }

        override fun setArModeEnabled(enabled: Boolean) = Unit

        override fun setSubjectScale(scale: Float) = Unit

        override fun setSelectedLod(lod: ArSpatialMeshLod) {
            val _ = selectedLods.add(lod)
        }

        override fun setLiveLightMatchEnabled(enabled: Boolean) = Unit

        override fun setShowBoundsOverlay(visible: Boolean) = Unit

        override fun requestTapAnchor(screenX: Float, screenY: Float) = Unit

        override fun adjustAnchorYaw(deltaYawRad: Float) = Unit

        override fun orbit3dCamera(deltaX: Float, deltaY: Float) = Unit

        override fun zoom3dCamera(pinchRatio: Float) = Unit

        override fun reset3dCamera() = Unit

        override fun requestReanchor() = Unit

        override fun trimMemory(tier: MemoryTrimTier) {
            val _ = trimTiers.add(tier)
        }

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) = Unit

        override fun applyDeviceTier(tier: DeviceTier) {
            val _ = appliedTiers.add(tier)
        }

        override fun destroy() {
            destroyCount++
        }
    }

    @Test
    fun constrainedDeviceTierInitializesMeshUploadAtMediumLodAndAllowsManualOverride() {
        val subject = ArSpatialInspectorSubject.MeshUpload(
            title = "Constrained Vase",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = Vec3(0.8f, 0.8f, 1.2f),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to 1200,
                ArSpatialMeshLod.MEDIUM to 600,
                ArSpatialMeshLod.LOW to 250,
                ArSpatialMeshLod.LOWEST to 80,
            ),
            landImpact = 2,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = {},
                    deviceTier = DeviceTier.CONSTRAINED,
                    availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
        }
        composeRule.waitForIdle()

        val medChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_medium")
        val highChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_high")
        val _ = medChip.assertIsSelected()
        val _ = highChip.performClick()
        composeRule.waitForIdle()
        val _ = highChip.assertIsSelected()
    }

    @Test
    fun runtimeDeviceTierChangeCallsApplyDeviceTierInPlaceWithoutEngineTeardown() {
        val subject = ArSpatialInspectorSubject.MeshUpload(
            title = "Live Tier Crate",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = Vec3(1.0f, 1.0f, 1.0f),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to 800,
                ArSpatialMeshLod.MEDIUM to 400,
                ArSpatialMeshLod.LOW to 160,
                ArSpatialMeshLod.LOWEST to 60,
            ),
            landImpact = 2,
        )
        fun budgetForTier(tier: DeviceTier) = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = tier,
        )
        // Production ViewerHost recomputes this data class as the tier changes.
        assertTrue(budgetForTier(DeviceTier.STANDARD) != budgetForTier(DeviceTier.CONSTRAINED))
        val createdRenderers = ArrayList<FakeArSpatialInspectorRenderer>()
        var currentTier by mutableStateOf(DeviceTier.STANDARD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = {},
                    deviceTier = currentTier,
                    memoryBudgetProfile = remember(currentTier) { budgetForTier(currentTier) },
                    availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                    rendererFactory = { _, _ ->
                        FakeArSpatialInspectorRenderer().also { val _ = createdRenderers.add(it) }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, createdRenderers.size)
        val renderer = createdRenderers.single()
        assertEquals(0, renderer.destroyCount)
        assertEquals(listOf(DeviceTier.STANDARD), renderer.appliedTiers)

        // Manual LOD selection must survive runtime tier updates
        val lowChip = composeRule.onNodeWithTag("ar_spatial_inspector_lod_low")
        val _ = lowChip.performClick()
        composeRule.waitForIdle()
        val _ = lowChip.assertIsSelected()

        // Runtime tier transitions update in place with zero teardown or recreation
        currentTier = DeviceTier.CONSTRAINED
        composeRule.waitForIdle()
        currentTier = DeviceTier.HIGH_END
        composeRule.waitForIdle()

        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        assertEquals(
            listOf(DeviceTier.STANDARD, DeviceTier.CONSTRAINED, DeviceTier.HIGH_END),
            renderer.appliedTiers,
        )
        val _ = lowChip.assertIsSelected()
    }

    private class FakeInspectorLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle
            get() = registry
    }

    @Test
    fun cameraPermissionDenialShows48dpRetryRecoversViaSettingsDialogAndRestoresArModeOnResume() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeLifecycleOwner = FakeInspectorLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )

        var hasCamera = false
        var hasRequested = false
        var shouldShowRationale = false
        var runtimeLaunchCount = 0
        var pendingRuntimeResult: ((Boolean) -> Unit)? = null
        var settingsOpened = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val requester = rememberCameraPermissionRequester(
                        reason = CameraPermissionReason.AR_SPATIAL_INSPECTOR,
                        hasRequestedPermission = { hasRequested },
                        markPermissionRequested = { hasRequested = true },
                        checkPermission = { hasCamera },
                        shouldShowRationale = { shouldShowRationale },
                        launchPermissionRequest = { onResult ->
                            runtimeLaunchCount++
                            pendingRuntimeResult = onResult
                        },
                        openSettings = {
                            settingsOpened++
                            true
                        },
                    )
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                        cameraPermissionRequester = requester,
                        enableNativeRenderer = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Initial open launches the runtime permission prompt; first denial (rationale = true) shows 3D fallback + 48dp retry.
        assertEquals(1, runtimeLaunchCount)
        assertTrue(hasRequested)
        composeRule.runOnIdle {
            shouldShowRationale = true
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(WorldToolsR.string.ar_inspector_fallback_badge_camera_denied),
        ).assertIsDisplayed()
        val retryBtn = composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn")
        val _ = retryBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // 2. Permanent denial (OS callback returns denied with rationale = false): tapping retry launches OS prompt first, then opens RuntimePermissionRecoveryDialog.
        shouldShowRationale = false
        val _ = retryBtn.performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()

        assertEquals(2, runtimeLaunchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(UiComponentsR.string.camera_permission_recovery_ar_inspector_title),
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(UiComponentsR.string.camera_permission_recovery_ar_inspector_body),
        ).assertIsDisplayed()

        // 3. Open Settings -> return on ON_RESUME without granting -> remains in camera-denied 3D fallback.
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, settingsOpened)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertIsDisplayed()

        // 4. Tap retry -> OS callback returns denied without rationale -> Open Settings -> grant CAMERA -> ON_RESUME restores AR mode.
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()
        assertEquals(3, runtimeLaunchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, settingsOpened)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_ar_status_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_scale_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertDoesNotExist()
    }

    @Test
    fun onResumeRestoresArModeAfterExternalCameraGrantAndFallsBackWhenRevoked() {
        val fakeLifecycleOwner = FakeInspectorLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        var hasCamera = false
        var hasRequested = false
        var pendingRuntimeResult: ((Boolean) -> Unit)? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val requester = rememberCameraPermissionRequester(
                        reason = CameraPermissionReason.AR_SPATIAL_INSPECTOR,
                        hasRequestedPermission = { hasRequested },
                        markPermissionRequested = { hasRequested = true },
                        checkPermission = { hasCamera },
                        shouldShowRationale = { true },
                        launchPermissionRequest = { onResult -> pendingRuntimeResult = onResult },
                        openSettings = { true },
                    )
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                        cameraPermissionRequester = requester,
                        enableNativeRenderer = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Initial denial places inspector in CAMERA_PERMISSION_DENIED fallback.
        composeRule.runOnIdle { pendingRuntimeResult!!.invoke(false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertIsDisplayed()

        // External grant in Android Settings followed by ON_RESUME restores AR mode.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_ar_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertDoesNotExist()

        // Revoking camera permission in Android Settings followed by ON_RESUME returns to camera-denied fallback.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = false
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_spatial_inspector_ar_status_pill").assertDoesNotExist()
    }

    @Test
    fun unsupportedArCoreHidesRetryCameraButtonAndStaysIn3dFallbackOnResume() {
        val fakeLifecycleOwner = FakeInspectorLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                        initialPermissionGranted = true,
                        enableNativeRenderer = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertDoesNotExist()

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_fallback_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_spatial_inspector_retry_camera_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_spatial_inspector_ar_status_pill").assertDoesNotExist()
    }

    @Test
    fun openingArSpatialInspectorTrimsParkedHostRenderersBeforeEngineCreationAndPreservesHostOnDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val events = ArrayList<String>()
        val stoppedWorldTrims = ArrayList<MemoryTrimTier>()
        val pausedStudioTrims = ArrayList<MemoryTrimTier>()
        val stoppedWorldRenderer = object : app.linkpoint.viewer.world.RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = stoppedWorldTrims.add(tier)
                val _ = events.add("world_trim:$tier")
            }
        }
        val pausedBuildStudioRenderer = object : app.linkpoint.viewer.world.RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = pausedStudioTrims.add(tier)
                val _ = events.add("studio_trim:$tier")
            }
        }

        host.registerActiveRenderEngine(stoppedWorldRenderer)
        host.registerActiveRenderEngine(pausedBuildStudioRenderer)
        events.clear()
        stoppedWorldTrims.clear()
        pausedStudioTrims.clear()

        val standardProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        val createdRenderers = ArrayList<FakeArSpatialInspectorRenderer>()
        var showInspector by mutableStateOf(true)
        val subject = ArSpatialInspectorSubject.WorldObject(
            title = "Marketplace Stall",
            prims = emptyList(),
            boundsSizeMeters = Vec3(3.0f, 2.0f, 2.8f),
            landImpact = 6,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    if (showInspector) {
                        ArSpatialInspectorSheet(
                            subject = subject,
                            onDismiss = { showInspector = false },
                            host = host,
                            deviceTier = DeviceTier.STANDARD,
                            memoryBudgetProfile = standardProfile,
                            availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                            initialPermissionGranted = true,
                            enableNativeRenderer = false,
                            rendererFactory = { _, _ ->
                                val _ = events.add("ar_engine_construct")
                                FakeArSpatialInspectorRenderer().also { val _ = createdRenderers.add(it) }
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val constructIndex = events.indexOf("ar_engine_construct")
            assertTrue("AR renderer factory must run", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "Stopped WorldRenderer must receive NORMAL pre-launch trim before AR engine construction: $events",
                preConstructEvents.contains("world_trim:${MemoryTrimTier.NORMAL}"),
            )
            assertTrue(
                "Paused OfflineBuildStudioRenderer must receive NORMAL pre-launch trim before AR engine construction: $events",
                preConstructEvents.contains("studio_trim:${MemoryTrimTier.NORMAL}"),
            )
            val arRenderer = createdRenderers.single()
            assertTrue(
                "Newly constructed AR renderer must not be trimmed during launch handoff",
                arRenderer.trimTiers.isEmpty(),
            )
            assertEquals(0, arRenderer.destroyCount)

            // Dismissing ArSpatialInspectorSheet destroys/unregisters only the AR renderer and keeps host renderers registered.
            val _ = composeRule.onNodeWithTag("ar_spatial_inspector_close_btn").performClick()
            composeRule.waitForIdle()

            assertFalse(showInspector)
            assertEquals(1, arRenderer.destroyCount)
            assertEquals(pausedBuildStudioRenderer, host.activeRenderEngineRegistry.current())
        } finally {
            host.unregisterActiveRenderEngine(pausedBuildStudioRenderer)
            host.unregisterActiveRenderEngine(stoppedWorldRenderer)
        }
    }

    @Test
    fun openingArSpatialInspectorOnConstrainedDeviceDispatchesAggressivePreLaunchTrim() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val events = ArrayList<String>()
        val parkedHostRenderer = object : app.linkpoint.viewer.world.RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = events.add("host_trim:$tier")
            }
        }
        host.registerActiveRenderEngine(parkedHostRenderer)
        events.clear()

        val constrainedProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val createdRenderers = ArrayList<FakeArSpatialInspectorRenderer>()
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        host = host,
                        deviceTier = DeviceTier.CONSTRAINED,
                        memoryBudgetProfile = constrainedProfile,
                        availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                        initialPermissionGranted = true,
                        enableNativeRenderer = false,
                        rendererFactory = { _, _ ->
                            val _ = events.add("ar_engine_construct")
                            FakeArSpatialInspectorRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val constructIndex = events.indexOf("ar_engine_construct")
            assertTrue("AR renderer factory must run", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "Constrained device must dispatch AGGRESSIVE pre-launch trim before AR engine construction: $events",
                preConstructEvents.contains("host_trim:${MemoryTrimTier.AGGRESSIVE}"),
            )
            assertTrue(
                "Newly constructed AR renderer must not be trimmed during constrained launch handoff",
                createdRenderers.single().trimTiers.isEmpty(),
            )
        } finally {
            host.unregisterActiveRenderEngine(parkedHostRenderer)
        }
    }

    @Test
    fun imeShrinkingInnerHeightKeepsNonCompactLayoutWhenWindowLayoutClassIsNotCompactHeight() {
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )
        val regularLayout = classifyWindowLayout(widthDp = 412f, heightDp = 800f, posture = WindowPostureState.FLAT)
        val compactHeightLayout = classifyWindowLayout(widthDp = 412f, heightDp = 420f, posture = WindowPostureState.FLAT)
        assertFalse(regularLayout.isCompactHeight)
        assertTrue(compactHeightLayout.isCompactHeight)

        var innerHeightDp by mutableStateOf(800.dp)
        var layoutClass by mutableStateOf(regularLayout)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    Box(modifier = Modifier.size(width = 412.dp, height = innerHeightDp)) {
                        ArSpatialInspectorSheet(
                            subject = subject,
                            onDismiss = {},
                            availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                            initialPermissionGranted = true,
                            enableNativeRenderer = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialBounds = composeRule.onNodeWithTag("ar_spatial_inspector_top_pill")
            .fetchSemanticsNode()
            .boundsInRoot

        // Simulate an open IME shrinking inner BoxWithConstraints.maxHeight below 480.dp
        // while the structural WindowLayoutClass remains non-compact.
        innerHeightDp = 360.dp
        composeRule.waitForIdle()

        val imeShrunkBounds = composeRule.onNodeWithTag("ar_spatial_inspector_top_pill")
            .fetchSemanticsNode()
            .boundsInRoot
        assertEquals(
            "Opening an IME must not flip ArSpatialInspectorSheet horizontal chrome padding when WindowLayoutClass.isCompactHeight is false",
            initialBounds.left,
            imeShrunkBounds.left,
            0.5f,
        )
        assertEquals(
            "Opening an IME must not flip ArSpatialInspectorSheet top chrome padding when WindowLayoutClass.isCompactHeight is false",
            initialBounds.top,
            imeShrunkBounds.top,
            0.5f,
        )

        // Switching to a genuinely compact-height window class should activate compact chrome padding.
        layoutClass = compactHeightLayout
        composeRule.waitForIdle()

        val compactBounds = composeRule.onNodeWithTag("ar_spatial_inspector_top_pill")
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Compact WindowLayoutClass should reduce top chrome padding (initial=${initialBounds.top}, compact=${compactBounds.top})",
            compactBounds.top < initialBounds.top,
        )
    }

    @Test
    fun powerAndFramePacingSettingsPropagateLiveToArInspectorRendererWithoutRecreation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalBatterySaver = host.batterySaverEnabled.value
        val originalFrameRateCap = host.frameRateCap.value
        val originalVsyncMode = host.vsyncMode.value
        val createdRenderers = ArrayList<FakeArSpatialInspectorRenderer>()
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Gazebo Arch",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 12,
        )

        try {
            host.batterySaverEnabled.value = true
            host.setFrameRateCap(FrameRateCap.FPS_30)
            host.vsyncMode.value = VSyncMode.STRICT

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = {},
                        host = host,
                        availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                        initialPermissionGranted = true,
                        enableNativeRenderer = false,
                        rendererFactory = { _, _ ->
                            FakeArSpatialInspectorRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            assertEquals(1, createdRenderers.size)
            val renderer = createdRenderers.single()
            assertEquals(
                StudioRenderSettings(
                    batterySaverEnabled = true,
                    frameRateCap = FrameRateCap.FPS_30,
                    vsyncMode = VSyncMode.STRICT,
                ),
                renderer.appliedSettings.last(),
            )

            host.batterySaverEnabled.value = false
            host.setFrameRateCap(FrameRateCap.FPS_45)
            host.vsyncMode.value = VSyncMode.LOW_LATENCY
            composeRule.waitForIdle()

            assertEquals("Settings updates must not recreate AR Inspector renderer", 1, createdRenderers.size)
            assertEquals(
                StudioRenderSettings(
                    batterySaverEnabled = false,
                    frameRateCap = FrameRateCap.FPS_45,
                    vsyncMode = VSyncMode.LOW_LATENCY,
                ),
                renderer.appliedSettings.last(),
            )
        } finally {
            host.batterySaverEnabled.value = originalBatterySaver
            host.setFrameRateCap(originalFrameRateCap)
            host.vsyncMode.value = originalVsyncMode
        }
    }

    @Test
    fun nullHostFallsBackToDefaultStudioRenderSettingsInArInspectorSheet() {
        val createdRenderers = ArrayList<FakeArSpatialInspectorRenderer>()
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Preview Bench",
            prims = emptyList(),
            boundsSizeMeters = Vec3(2.0f, 1.0f, 1.0f),
            landImpact = 4,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = {},
                    host = null,
                    availabilityProber = { ArCoreAvailabilityStatus.UNSUPPORTED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                    rendererFactory = { _, _ ->
                        FakeArSpatialInspectorRenderer().also { val _ = createdRenderers.add(it) }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, createdRenderers.size)
        assertEquals(StudioRenderSettings(), createdRenderers.single().appliedSettings.last())
    }
}
