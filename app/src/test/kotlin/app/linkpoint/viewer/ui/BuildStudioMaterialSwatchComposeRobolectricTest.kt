package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.LocalInsideModalWindow
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-port")
class BuildStudioMaterialSwatchComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    private fun assertPhoneStressInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val swatchA = testSwatch("Brushed Brass", pinned = false, pbr = true)
        val swatchB = testSwatch("Oak Plank", pinned = true, pbr = false)
        val swatches = listOf(swatchA, swatchB)
        val channels = MaterialSwatchApplyChannels()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BuildStudioFaceDropperBar(onCancel = {})
                            BuildStudioMaterialSwatchTray(
                                swatches = swatches,
                                selectedSwatchId = swatchA.id,
                                channels = channels,
                                canPickFace = true,
                                applyEnabled = true,
                                onPickFace = {},
                                onSaveCurrentFace = {},
                                onApplySwatch = {},
                                onTogglePin = {},
                                onRemoveSwatch = {},
                                onClearUnpinned = {},
                                onChannelsChange = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "build_studio_material_swatch",
            surfaceDisplayName = "Build Studio Material Swatch",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )
        assertTrue(
            "Expected zero layout invariant violations for $configName, got:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun testSwatch(
        label: String,
        pinned: Boolean = false,
        pbr: Boolean = false,
    ): MaterialSwatch = MaterialSwatch(
        label = label,
        pinned = pinned,
        faceAppearance = CopiedFaceParameters(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(0.75f, 0.55f, 0.35f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            glow = 0f,
            fullbright = false,
            bumpiness = 0,
            shininess = 0,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
        ),
        pbrOverride = if (pbr) {
            GltfMaterial(
                baseColor = floatArrayOf(0.8f, 0.6f, 0.2f, 1f),
                metallicFactor = 0.85f,
                roughnessFactor = 0.2f,
            )
        } else {
            null
        },
    )

    @Test
    fun swatchTrayRendersControlsAt48dpTouchTargetsAndDispatchesCallbacks() {
        val swatchA = testSwatch("Brushed Brass", pinned = false, pbr = true)
        val swatchB = testSwatch("Oak Plank", pinned = true, pbr = false)
        var swatches by mutableStateOf(listOf(swatchA, swatchB))
        var channels by mutableStateOf(MaterialSwatchApplyChannels())
        var pickFaceClicks = 0
        var saveClicks = 0
        var appliedSwatch: MaterialSwatch? = null
        var pinnedId: UUID? = null
        var removedId: UUID? = null
        var clearClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                BuildStudioMaterialSwatchTray(
                    swatches = swatches,
                    selectedSwatchId = swatches.firstOrNull()?.id,
                    channels = channels,
                    canPickFace = true,
                    applyEnabled = true,
                    onPickFace = { pickFaceClicks++ },
                    onSaveCurrentFace = { saveClicks++ },
                    onApplySwatch = { appliedSwatch = it },
                    onTogglePin = { pinnedId = it },
                    onRemoveSwatch = { removedId = it },
                    onClearUnpinned = { clearClicks++ },
                    onChannelsChange = { channels = it },
                )
            }
        }

        // Verify >= 48dp touch target heights on interactive controls
        composeRule.onNodeWithTag("build_swatch_pick_face").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_save_current").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_tile_0").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_pin").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_delete").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_clear").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_chip_pbr").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("build_swatch_chip_diffuse").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Dispatch interactions
        composeRule.onNodeWithTag("build_swatch_pick_face").performClick()
        composeRule.onNodeWithTag("build_swatch_save_current").performClick()
        composeRule.onNodeWithTag("build_swatch_tile_0").performClick()
        composeRule.onNodeWithTag("build_swatch_pin").performClick()
        composeRule.onNodeWithTag("build_swatch_delete").performClick()
        composeRule.onNodeWithTag("build_swatch_clear").performClick()
        composeRule.onNodeWithTag("build_swatch_chip_pbr").performClick()

        composeRule.runOnIdle {
            assertEquals(1, pickFaceClicks)
            assertEquals(1, saveClicks)
            assertEquals(swatchA.id, appliedSwatch?.id)
            assertEquals(swatchA.id, pinnedId)
            assertEquals(swatchA.id, removedId)
            assertEquals(1, clearClicks)
            assertFalse(channels.pbrMaterial)
            assertTrue(channels.diffuse)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun compactLargeTextSwatchActionsReflowAndChannelFocusScrollsIntoView() {
        val swatch = testSwatch("Brass", pinned = false, pbr = true)
        var channels by mutableStateOf(MaterialSwatchApplyChannels())
        var pickClicks = 0
        var saveClicks = 0
        var clearClicks = 0
        var inputModeManager: InputModeManager? = null

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    Box(Modifier.width(320.dp)) {
                        BuildStudioMaterialSwatchTray(
                            swatches = listOf(swatch),
                            selectedSwatchId = swatch.id,
                            channels = channels,
                            canPickFace = true,
                            applyEnabled = true,
                            onPickFace = { pickClicks++ },
                            onSaveCurrentFace = { saveClicks++ },
                            onApplySwatch = {},
                            onTogglePin = {},
                            onRemoveSwatch = {},
                            onClearUnpinned = { clearClicks++ },
                            onChannelsChange = { channels = it },
                        )
                    }
                }
            }
        }

        val trayBounds = composeRule.onNodeWithTag("build_material_swatch_tray").getUnclippedBoundsInRoot()
        val actions = listOf(
            "build_swatch_pick_face",
            "build_swatch_save_current",
            "build_swatch_pin",
            "build_swatch_delete",
            "build_swatch_clear",
        )
        for (tag in actions) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag left bound is within tray", bounds.left >= trayBounds.left - 1.dp)
            assertTrue("$tag right bound is within tray", bounds.right <= trayBounds.right + 1.dp)
        }

        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        composeRule.waitForIdle()
        val lastChannel = composeRule.onNodeWithTag("build_swatch_chip_uv_scale")
        val _ = lastChannel.requestFocus()
        composeRule.waitForIdle()
        val _ = lastChannel.assertIsFocused().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val strip = composeRule.onNodeWithTag("build_swatch_channel_strip").getUnclippedBoundsInRoot()
        val channelBounds = lastChannel.getUnclippedBoundsInRoot()
        assertTrue("Focused channel must scroll into strip", channelBounds.right <= strip.right + 1.dp)
        val previousUvSelection = channels.uvScale
        val _ = lastChannel.performClick()
        val _ = composeRule.onNodeWithTag("build_swatch_pick_face").performClick()
        val _ = composeRule.onNodeWithTag("build_swatch_save_current").performClick()
        val _ = composeRule.onNodeWithTag("build_swatch_clear").performClick()
        composeRule.runOnIdle {
            assertEquals(!previousUvSelection, channels.uvScale)
            assertEquals(1, pickClicks)
            assertEquals(1, saveClicks)
            assertEquals(1, clearClicks)
        }
    }

    @Test
    fun faceDropperBarDisplaysPromptAndCancelsOnCloseTap() {
        var cancelled = false
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                BuildStudioFaceDropperBar(onCancel = { cancelled = true })
            }
        }

        composeRule.onNodeWithTag("build_face_dropper_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("build_face_dropper_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()

        composeRule.runOnIdle {
            assertTrue(cancelled)
        }
    }

    private fun assertMaterialSwatchPhoneInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScales: List<Float>,
    ) {
        val swatchA = testSwatch("Brushed Brass", pinned = false, pbr = true)
        val swatchB = testSwatch("Oak Plank", pinned = true, pbr = false)
        var activeFontScale by mutableFloatStateOf(fontScales.first())
        RuntimeEnvironment.setFontScale(activeFontScale)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        BuildStudioFaceDropperBar(onCancel = {})
                        BuildStudioMaterialSwatchTray(
                            swatches = listOf(swatchA, swatchB),
                            selectedSwatchId = swatchA.id,
                            channels = MaterialSwatchApplyChannels(),
                            canPickFace = true,
                            applyEnabled = true,
                            onPickFace = {},
                            onSaveCurrentFace = {},
                            onApplySwatch = {},
                            onTogglePin = {},
                            onRemoveSwatch = {},
                            onClearUnpinned = {},
                            onChannelsChange = {},
                        )
                    }
                }
            }
        }

        for (scale in fontScales) {
            composeRule.runOnUiThread {
                activeFontScale = scale
            }
            composeRule.waitForIdle()

            val violations = LayoutInvariantChecker.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = "build_studio_material_swatch",
                surfaceDisplayName = "Build Studio Material Swatch",
                configName = "${configName}_font_${scale}x",
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                fontScale = scale,
            )
            assertTrue(
                "Unexpected layout invariant violations on Build Studio Material Swatch " +
                    "(${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, ${scale}x): " +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun phone320dpMaterialSwatchTrayAndFaceDropperPassLayoutInvariants() {
        assertMaterialSwatchPhoneInvariants(
            configName = "build_swatch_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScales = listOf(1.0f),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dpScaledFontMaterialSwatchTrayAndFaceDropperPassLayoutInvariants() {
        assertMaterialSwatchPhoneInvariants(
            configName = "build_swatch_phone_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScales = listOf(1.0f, 1.5f, 2.0f),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun materialSwatchTrayPassesPhone320dpInvariants() {
        assertPhoneStressInvariants(
            configName = "build_material_swatch_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun materialSwatchTrayPassesPhone360dpFontScale1_5xInvariants() {
        assertPhoneStressInvariants(
            configName = "build_material_swatch_phone_360dp_1.5x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun materialSwatchTrayPassesPhone360dpFontScale2_0xInvariants() {
        assertPhoneStressInvariants(
            configName = "build_material_swatch_phone_360dp_2.0x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 2.0f,
        )
    }

    @Test
    fun swatchTrayStacksHeaderAndActiveActionsOnCompactWidthAndLargeFont() {
        val swatches = listOf(
            testSwatch("Brushed Brass", pinned = false, pbr = true),
            testSwatch("Oak Plank", pinned = true, pbr = false),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        BuildStudioMaterialSwatchTray(
                            swatches = swatches,
                            selectedSwatchId = swatches.first().id,
                            channels = MaterialSwatchApplyChannels(),
                            canPickFace = true,
                            applyEnabled = true,
                            onPickFace = {},
                            onSaveCurrentFace = {},
                            onApplySwatch = {},
                            onTogglePin = {},
                            onRemoveSwatch = {},
                            onClearUnpinned = {},
                            onChannelsChange = {},
                        )
                    }
                }
            }
        }

        val titleBounds = composeRule.onNodeWithText("Material Swatches", substring = true).getUnclippedBoundsInRoot()
        val pickBounds = composeRule.onNodeWithTag("build_swatch_pick_face")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val saveBounds = composeRule.onNodeWithTag("build_swatch_save_current")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Pick Face button (${pickBounds.top}) to stack below title (${titleBounds.bottom})",
            pickBounds.top >= titleBounds.bottom,
        )
        assertTrue(
            "Expected Save button (${saveBounds.top}) to stack below title (${titleBounds.bottom})",
            saveBounds.top >= titleBounds.bottom,
        )

        val countBounds = composeRule.onNodeWithTag("build_swatch_count").getUnclippedBoundsInRoot()
        val pinBounds = composeRule.onNodeWithTag("build_swatch_pin")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val clearBounds = composeRule.onNodeWithTag("build_swatch_clear")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Pin button (${pinBounds.top}) to stack below swatch count (${countBounds.bottom})",
            pinBounds.top >= countBounds.bottom,
        )
        assertTrue(
            "Expected Clear button (${clearBounds.top}) to stack below swatch count (${countBounds.bottom})",
            clearBounds.top >= countBounds.bottom,
        )
    }

    @Test
    fun faceDropperBarKeepsCancelButtonWithin320dpViewportAt2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        BuildStudioFaceDropperBar(onCancel = {})
                    }
                }
            }
        }

        val cancelBounds = composeRule.onNodeWithTag("build_face_dropper_cancel")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected cancel button right (${cancelBounds.right}) to remain inside 320.dp viewport",
            cancelBounds.right <= 320.dp,
        )
    }

    @Test
    fun textureTabClearUnpinnedRequiresConfirmationAndDeleteSupportsUndoSnackbar() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)
        val swatchSession = BuildStudioMaterialSwatchSession()
        val pinnedSwatch = testSwatch("Pinned Oak", pinned = true)
        val unpinnedA = testSwatch("Brushed Brass", pinned = false)
        val unpinnedB = testSwatch("Matte Slate", pinned = false)
        val _ = swatchSession.add(pinnedSwatch)
        val _ = swatchSession.add(unpinnedA)
        val _ = swatchSession.add(unpinnedB)
        // Order: [unpinnedB, unpinnedA, pinnedSwatch]
        val snackbarHostState = SnackbarHostState()
        val extendedFields = BuildStudioExtendedFields(
            initialFlags = BuildObjectFlagsSnapshot.fromUpdateFlags(prim.updateFlags),
            initialSaleType = 0,
            initialSalePrice = 0,
            initialTexture = BuildTextureSnapshot.from(prim.textures!!),
            initialFeatures = BuildFeaturesSnapshot.from(prim),
            initialSnapshot = null,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            BuildStudioTextureTab(
                                backend = backend,
                                selectedObject = prim,
                                effectiveSelectedIds = listOf(prim.localId),
                                isTextureTabActive = true,
                                initialFaceIndex = 0,
                                extendedFields = extendedFields,
                                historyRevision = 0,
                                copiedFace = null,
                                onCopiedFaceChange = {},
                                capabilities = emptyMap(),
                                assetDisplayNames = emptyMap(),
                                canModifyObject = true,
                                readOnlyMsg = "Read only",
                                onOpenAssetPicker = { _, _, _ -> },
                                onRecordTextureEdit = { _, _ -> },
                                onStatus = { _, _ -> },
                                onClose = {},
                                swatchSession = swatchSession,
                            )
                        }
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Delete single swatch removes it and shows Undo snackbar that restores original index.
        val _ = composeRule.onNodeWithTag("build_swatch_tile_0").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_swatch_delete").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(unpinnedA.id, pinnedSwatch.id), swatchSession.swatches.value.map { it.id })
        val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(unpinnedB.id, unpinnedA.id, pinnedSwatch.id),
            swatchSession.swatches.value.map { it.id },
        )

        // 2. Clear unpinned opens confirmation dialog; cancel leaves all swatches intact.
        val _ = composeRule.onNodeWithTag("build_swatch_clear").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_swatch_clear_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_swatch_clear_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_swatch_clear_confirm").assertDoesNotExist()
        assertEquals(3, swatchSession.swatches.value.size)

        // 3. Confirming clears unpinned swatches while keeping pinned swatch safe.
        val _ = composeRule.onNodeWithTag("build_swatch_clear").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_swatch_clear_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(pinnedSwatch.id), swatchSession.swatches.value.map { it.id })
    }

    @Test
    fun textureTabDeleteShowsInlineUndoBannerInsideModalWindow() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)
        val swatchSession = BuildStudioMaterialSwatchSession()
        val swatch = testSwatch("Copper Plate", pinned = false)
        val _ = swatchSession.add(swatch)
        val snackbarHostState = SnackbarHostState()
        val extendedFields = BuildStudioExtendedFields(
            initialFlags = BuildObjectFlagsSnapshot.fromUpdateFlags(prim.updateFlags),
            initialSaleType = 0,
            initialSalePrice = 0,
            initialTexture = BuildTextureSnapshot.from(prim.textures!!),
            initialFeatures = BuildFeaturesSnapshot.from(prim),
            initialSnapshot = null,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalInsideModalWindow provides true,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        BuildStudioTextureTab(
                            backend = backend,
                            selectedObject = prim,
                            effectiveSelectedIds = listOf(prim.localId),
                            isTextureTabActive = true,
                            initialFaceIndex = 0,
                            extendedFields = extendedFields,
                            historyRevision = 0,
                            copiedFace = null,
                            onCopiedFaceChange = {},
                            capabilities = emptyMap(),
                            assetDisplayNames = emptyMap(),
                            canModifyObject = true,
                            readOnlyMsg = "Read only",
                            onOpenAssetPicker = { _, _, _ -> },
                            onRecordTextureEdit = { _, _ -> },
                            onStatus = { _, _ -> },
                            onClose = {},
                            swatchSession = swatchSession,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_swatch_delete").performClick()
        composeRule.waitForIdle()
        assertTrue(swatchSession.swatches.value.isEmpty())
        val _ = composeRule.onNodeWithTag("build_swatch_undo_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_swatch_undo_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(swatch.id), swatchSession.swatches.value.map { it.id })
        composeRule.onNodeWithTag("build_swatch_undo_banner").assertDoesNotExist()
    }
}
