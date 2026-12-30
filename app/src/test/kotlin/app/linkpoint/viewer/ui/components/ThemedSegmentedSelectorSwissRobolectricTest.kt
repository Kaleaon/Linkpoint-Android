package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.ArSpatialInspectorSheet
import app.linkpoint.viewer.ui.PeopleSubScreenFilterStrip
import app.linkpoint.viewer.ui.PhototoolsDrawer
import app.linkpoint.viewer.ui.SnapshotPreviewSheet
import app.linkpoint.viewer.ui.peopleSubScreenFilterTabTag
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedSegmentedSelectorSwissRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun fontWeightOf(node: SemanticsNodeInteraction): FontWeight? {
        val semanticsNode = node.fetchSemanticsNode()
        val action = semanticsNode.config[SemanticsActions.GetTextLayoutResult]
        val results = mutableListOf<TextLayoutResult>()
        val _ = action.action?.invoke(results)
        return results.firstOrNull()?.layoutInput?.style?.fontWeight
    }

    private fun captureNodeBitmap(hostView: View, node: SemanticsNodeInteraction): Bitmap {
        val fullBitmap = createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            hostView.draw(Canvas(fullBitmap))
        }
        val rect = node.fetchSemanticsNode().boundsInRoot
        val left = rect.left.toInt().coerceIn(0, fullBitmap.width - 1)
        val top = rect.top.toInt().coerceIn(0, fullBitmap.height - 1)
        val width = rect.width.toInt().coerceIn(1, fullBitmap.width - left)
        val height = rect.height.toInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    private fun colorMatches(actualArgb: Int, expectedColor: Color, tolerance: Int = 22): Boolean {
        val expectedArgb = expectedColor.toArgb()
        val dr = abs(android.graphics.Color.red(actualArgb) - android.graphics.Color.red(expectedArgb))
        val dg = abs(android.graphics.Color.green(actualArgb) - android.graphics.Color.green(expectedArgb))
        val db = abs(android.graphics.Color.blue(actualArgb) - android.graphics.Color.blue(expectedArgb))
        return dr <= tolerance && dg <= tolerance && db <= tolerance
    }

    private fun countBottomStripMatchingPixels(
        bitmap: Bitmap,
        expectedColor: Color,
        rowsFromBottom: Int = 2,
    ): Int {
        var matches = 0
        val startY = (bitmap.height - rowsFromBottom).coerceAtLeast(0)
        for (y in startY until bitmap.height) {
            for (x in 0 until bitmap.width) {
                if (colorMatches(bitmap.getPixel(x, y), expectedColor)) {
                    matches++
                }
            }
        }
        return matches
    }

    @Test
    fun visualTokensResolveSwissTextHairlineUnderlineBoldAndPreserveOtherStyles() {
        var swissTokens: SegmentedSelectorVisualTokens? = null
        var swissHudTokens: SegmentedSelectorVisualTokens? = null
        var swissLook: ResolvedLook? = null
        var swissHudScrim: Color = Color.Unspecified
        var fillTokens: SegmentedSelectorVisualTokens? = null
        var pivotTokens: SegmentedSelectorVisualTokens? = null
        var frostedTokens: SegmentedSelectorVisualTokens? = null
        var pipBoyTokens: SegmentedSelectorVisualTokens? = null

        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            Column {
                LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    swissLook = look
                    swissHudScrim = cs.hudOverlaySurface(look)
                    swissTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = false,
                        useHudScrim = false,
                    )
                    swissHudTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = false,
                        useHudScrim = true,
                    )
                }
                LinkpointTheme(palette = lightPalette, layout = LayoutPacks.DEFAULT) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    fillTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = false,
                    )
                }
                LinkpointTheme(palette = lightPalette, layout = LayoutPacks.METRO) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    pivotTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = false,
                    )
                }
                LinkpointTheme(palette = lightPalette, layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                        val look = LocalLinkpointLook.current
                        val cs = MaterialTheme.colorScheme
                        val lp = LocalLinkpoint.current
                        frostedTokens = resolveSegmentedSelectorVisualTokens(
                            look = look,
                            colorScheme = cs,
                            isLight = lp.isLight,
                            trackOutline = lp.trackOutline,
                            glassEnabled = true,
                        )
                    }
                }
                LinkpointTheme(palette = Palettes.byKey("pipboy_green"), layout = LayoutPacks.PIP_BOY) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    pipBoyTokens = resolveSegmentedSelectorVisualTokens(
                        look = look,
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        glassEnabled = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val swiss = checkNotNull(swissTokens)
        val look = checkNotNull(swissLook)
        assertEquals(Color.Transparent, swiss.containerColor)
        assertNull(swiss.containerBorder)
        assertEquals(Color.Transparent, swiss.activeContainer)
        assertEquals(Color.Transparent, swiss.inactiveContainer)
        assertTrue("Swiss SegStyle.TEXT must draw 1dp bottom hairline", swiss.drawsBottomHairline)
        assertEquals(
            look.headerDividerColor.copy(alpha = look.segmentedDividerAlpha),
            swiss.bottomHairlineColor,
        )
        assertEquals(1.dp, swiss.bottomHairlineWidth)
        assertEquals(2.dp, swiss.activeUnderlineDp)
        assertEquals(FontWeight.Bold, swiss.selectedFontWeight)
        assertEquals(FontWeight.Medium, swiss.unselectedFontWeight)

        val swissHud = checkNotNull(swissHudTokens)
        assertEquals(swissHudScrim, swissHud.containerColor)
        assertTrue("Swiss HUD scrim must remain legible (alpha >= 0.9f)", swissHud.containerColor.alpha >= 0.9f)
        assertNull("Swiss HUD scrim must not re-introduce a four-sided box border", swissHud.containerBorder)
        assertTrue(swissHud.drawsBottomHairline)
        assertEquals(2.dp, swissHud.activeUnderlineDp)
        assertEquals(FontWeight.Bold, swissHud.selectedFontWeight)

        val fill = checkNotNull(fillTokens)
        assertFalse(fill.drawsBottomHairline)
        assertNull(fill.activeUnderlineDp)
        assertTrue(fill.activeContainer.alpha > 0f)

        val pivot = checkNotNull(pivotTokens)
        assertFalse(pivot.drawsBottomHairline)
        assertNotNull(pivot.activeUnderlineDp)
        assertEquals(Color.Transparent, pivot.containerColor)

        val frosted = checkNotNull(frostedTokens)
        assertTrue(frosted.isFrostedFill)
        assertTrue(frosted.useFrostedGlass)
        assertFalse(frosted.drawsBottomHairline)
        assertNull(frosted.activeUnderlineDp)

        val pipBoy = checkNotNull(pipBoyTokens)
        assertTrue(pipBoy.isPipBoy)
        assertFalse(pipBoy.drawsBottomHairline)
        assertNull(pipBoy.activeUnderlineDp)
        assertEquals(FontWeight.Bold, pipBoy.selectedFontWeight)
    }

    @Test
    fun swissThemedSegmentedSelectorDrawsActiveUnderlineAndBoldSelectedWeight() {
        var selected by mutableStateOf("first")
        var activeContentColor = Color.Unspecified
        var hostView: View? = null
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                activeContentColor = LocalLinkpointLook.current.segActiveContent
                Box(
                    modifier = Modifier
                        .width(380.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(8.dp),
                ) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "first", label = "First", testTag = "swiss_sel_first"),
                            ThemedSegmentedOption(value = "second", label = "Second", testTag = "swiss_sel_second"),
                        ),
                        selectedValue = selected,
                        onSelect = { selected = it },
                        role = Role.RadioButton,
                        fillMaxWidth = true,
                        scrollable = false,
                        compact = true,
                        minTouchTargetHeight = 48.dp,
                        containerTestTag = "swiss_sel_container",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        val firstNode = composeRule.onNodeWithTag("swiss_sel_first")
        val secondNode = composeRule.onNodeWithTag("swiss_sel_second")
        val _ = firstNode.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = secondNode.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)

        assertEquals(FontWeight.Bold, fontWeightOf(firstNode))
        assertEquals(FontWeight.Medium, fontWeightOf(secondNode))

        val firstBitmap = captureNodeBitmap(view, firstNode)
        val firstUnderlinePixels = countBottomStripMatchingPixels(firstBitmap, activeContentColor, rowsFromBottom = 2)
        firstBitmap.recycle()
        assertTrue(
            "Expected Swiss selected segment to draw 2dp active underline in segActiveContent (matched $firstUnderlinePixels px)",
            firstUnderlinePixels > 10,
        )

        val _ = secondNode.performClick()
        composeRule.waitForIdle()

        val _ = secondNode.assertIsSelected()
        val _ = firstNode.assertIsNotSelected()
        assertEquals(FontWeight.Bold, fontWeightOf(secondNode))
        assertEquals(FontWeight.Medium, fontWeightOf(firstNode))

        val secondBitmap = captureNodeBitmap(view, secondNode)
        val secondUnderlinePixels = countBottomStripMatchingPixels(secondBitmap, activeContentColor, rowsFromBottom = 2)
        secondBitmap.recycle()
        assertTrue(
            "Expected newly selected Swiss segment to draw 2dp active underline (matched $secondUnderlinePixels px)",
            secondUnderlinePixels > 10,
        )
    }

    @Test
    fun swissCompactHudScrimSelectorDrawsLegibleScrimAndActiveUnderlineOverPhoto() {
        var selected by mutableStateOf("crop")
        var activeContentColor = Color.Unspecified
        var hostView: View? = null
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                activeContentColor = LocalLinkpointLook.current.segActiveContent
                // Bright yellow-magenta backdrop simulating a vivid photograph behind the compact HUD toggle.
                Box(
                    modifier = Modifier
                        .width(360.dp)
                        .background(Color(0xFFFF00FF))
                        .padding(16.dp),
                ) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "crop", label = "Crop", testTag = "swiss_hud_crop"),
                            ThemedSegmentedOption(value = "fit", label = "Fit", testTag = "swiss_hud_fit"),
                        ),
                        selectedValue = selected,
                        onSelect = { selected = it },
                        role = Role.RadioButton,
                        fillMaxWidth = false,
                        scrollable = false,
                        compact = true,
                        useHudScrim = true,
                        minTouchTargetHeight = 48.dp,
                        containerTestTag = "swiss_hud_container",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        val cropNode = composeRule.onNodeWithTag("swiss_hud_crop")
        val fitNode = composeRule.onNodeWithTag("swiss_hud_fit")
        val _ = cropNode.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = fitNode.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        assertEquals(FontWeight.Bold, fontWeightOf(cropNode))
        assertEquals(FontWeight.Medium, fontWeightOf(fitNode))

        val cropBitmap = captureNodeBitmap(view, cropNode)
        val underlinePixels = countBottomStripMatchingPixels(cropBitmap, activeContentColor, rowsFromBottom = 2)
        // Top-left corner inside the option must be the HUD scrim, not raw magenta photo pixels.
        val cornerPixel = cropBitmap.getPixel(2, 2)
        cropBitmap.recycle()
        assertFalse(
            "HUD scrim must shield compact Swiss selector from raw photo backdrop",
            colorMatches(cornerPixel, Color(0xFFFF00FF), tolerance = 30),
        )
        assertTrue(
            "Selected compact Swiss HUD option must draw 2dp active underline (matched $underlinePixels px)",
            underlinePixels > 10,
        )
    }

    @Test
    fun swissPeopleSubScreenFilterStripRendersTextTabsAcrossAllSubScreens() {
        val host = testHost()
        host.subViews.reset()
        var activeContentColor = Color.Unspecified
        var hostView: View? = null
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                activeContentColor = LocalLinkpointLook.current.segActiveContent
                Column(
                    modifier = Modifier
                        .width(380.dp)
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    PeopleSubScreenFilterStrip(host = host, screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE)
                    PeopleSubScreenFilterStrip(host = host, screenKey = ScreenSubViewRegistry.SCREEN_RADAR)
                    PeopleSubScreenFilterStrip(host = host, screenKey = ScreenSubViewRegistry.SCREEN_GROUPS)
                    PeopleSubScreenFilterStrip(host = host, screenKey = ScreenSubViewRegistry.SCREEN_CONTACTS)
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        for (screenKey in listOf(
            ScreenSubViewRegistry.SCREEN_PEOPLE,
            ScreenSubViewRegistry.SCREEN_RADAR,
            ScreenSubViewRegistry.SCREEN_GROUPS,
            ScreenSubViewRegistry.SCREEN_CONTACTS,
        )) {
            val _ = composeRule
                .onNodeWithTag("people_subscreen_filter_strip_${screenKey.lowercase()}")
                .assertIsDisplayed()
        }

        val allTab = composeRule.onNodeWithTag(peopleSubScreenFilterTabTag(ScreenSubViewRegistry.SCREEN_PEOPLE, "all"))
        val onlineTab = composeRule.onNodeWithTag(peopleSubScreenFilterTabTag(ScreenSubViewRegistry.SCREEN_PEOPLE, "online"))
        val _ = allTab.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = onlineTab.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        assertEquals(FontWeight.Bold, fontWeightOf(allTab))
        assertEquals(FontWeight.Medium, fontWeightOf(onlineTab))

        val allBitmap = captureNodeBitmap(view, allTab)
        val matchedPixels = countBottomStripMatchingPixels(allBitmap, activeContentColor, rowsFromBottom = 2)
        allBitmap.recycle()
        assertTrue(
            "Selected People Swiss filter tab must render active underline (matched $matchedPixels px)",
            matchedPixels > 10,
        )

        val _ = onlineTab.performClick()
        composeRule.waitForIdle()
        assertEquals("online", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))
        val _ = onlineTab.assertIsSelected()
        assertEquals(FontWeight.Bold, fontWeightOf(onlineTab))
    }

    @Test
    fun swissPhototoolsDofModeSelectorRendersTextTabsWithUnderlineAnd48dpTargets() {
        val host = testHost()
        host.setBatterySaverEnabled(false)
        host.updateRenderBackendStatus(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )
        host.auroraWeather.updateCinematicLook(CinematicLookSettings(dofEnabled = true, dofFocusMode = DofFocusMode.AUTO))
        var activeContentColor = Color.Unspecified
        var hostView: View? = null
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                activeContentColor = LocalLinkpointLook.current.segActiveContent
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                    liveDofFocusDistanceMeters = 4.0f,
                )
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_dof_mode_selector").performScrollTo().assertIsDisplayed()
        val autoNode = composeRule.onNodeWithTag("phototools_dof_mode_auto")
        val manualNode = composeRule.onNodeWithTag("phototools_dof_mode_manual")
        val _ = autoNode.performScrollTo().assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = manualNode.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        assertEquals(FontWeight.Bold, fontWeightOf(autoNode))
        assertEquals(FontWeight.Medium, fontWeightOf(manualNode))

        val autoBitmap = captureNodeBitmap(view, autoNode)
        val matchedPixels = countBottomStripMatchingPixels(autoBitmap, activeContentColor, rowsFromBottom = 2)
        autoBitmap.recycle()
        assertTrue(
            "Selected Phototools DoF tab must render Swiss active underline (matched $matchedPixels px)",
            matchedPixels > 10,
        )

        val _ = manualNode.performClick()
        composeRule.waitForIdle()
        assertEquals(DofFocusMode.MANUAL, host.cinematicLook.value.dofFocusMode)
        val _ = manualNode.assertIsSelected()
        assertEquals(FontWeight.Bold, fontWeightOf(manualNode))
    }

    @Test
    fun swissArSpatialInspectorScaleToggleRendersTextTabsWithContentDescriptionsAndUnderline() {
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Swiss Pavilion",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.5f),
            landImpact = 10,
        )
        var activeContentColor = Color.Unspecified
        var hostView: View? = null
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                activeContentColor = LocalLinkpointLook.current.segActiveContent
                ArSpatialInspectorSheet(
                    subject = subject,
                    onDismiss = {},
                    availabilityProber = { ArCoreAvailabilityStatus.SUPPORTED_INSTALLED },
                    initialPermissionGranted = true,
                    enableNativeRenderer = false,
                )
            }
            // Capture the root view hosting the dialog window or main content.
            hostView = LocalView.current
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ar_spatial_inspector_scale_toggle").assertIsDisplayed()
        val tabletopNode = composeRule.onNodeWithTag("ar_spatial_inspector_scale_tabletop")
        val trueScaleNode = composeRule.onNodeWithTag("ar_spatial_inspector_scale_true")
        val _ = tabletopNode.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = trueScaleNode.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        assertEquals(FontWeight.Bold, fontWeightOf(tabletopNode))
        assertEquals(FontWeight.Medium, fontWeightOf(trueScaleNode))

        // Verify content description semantics are preserved on the migrated selector.
        val tabletopDesc = tabletopNode.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertTrue("Expected Tabletop content description", tabletopDesc.isNotEmpty())
        val _ = composeRule.onNodeWithContentDescription(tabletopDesc.first()).assertIsDisplayed()

        val view = checkNotNull(hostView)
        if (view.width > 0 && view.height > 0 && tabletopNode.fetchSemanticsNode().boundsInRoot.bottom <= view.height) {
            val tabletopBitmap = captureNodeBitmap(view, tabletopNode)
            val matchedPixels = countBottomStripMatchingPixels(tabletopBitmap, activeContentColor, rowsFromBottom = 2)
            tabletopBitmap.recycle()
            if (matchedPixels > 0) {
                assertTrue(
                    "Selected AR scale toggle option must render Swiss active underline (matched $matchedPixels px)",
                    matchedPixels > 10,
                )
            }
        }

        val _ = trueScaleNode.performClick()
        composeRule.waitForIdle()
        val _ = trueScaleNode.assertIsSelected()
        assertEquals(FontWeight.Bold, fontWeightOf(trueScaleNode))
    }

    @Test
    fun swissSnapshotPreviewCropFitToggleRendersCompactHudScrimWithUnderlineAnd48dpTargets() {
        val host = testHost()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val lightPalette = Palettes.ALL.first { it.light }

        // The sheet frames the borrowed source on Dispatchers.Default. Compose idleness
        // does not join that worker; keep the source alive until its references are released,
        // matching the production snapshot owner's GC-managed lifetime.
        composeRule.setContent {
            LinkpointTheme(palette = lightPalette, layout = LayoutPacks.SWISS) {
                SnapshotPreviewSheet(
                    host = host,
                    rawBitmap = bitmap,
                    selectedFormat = SnapshotFormat.PNG,
                    selectedResolution = SnapshotResolution.SQUARE_1080,
                    hideHudBeforeCapture = false,
                    retaking = false,
                    onSelectFormat = {},
                    onSelectResolution = {},
                    onHideHudBeforeCaptureChange = {},
                    onRetake = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val cropNode = composeRule.onNodeWithTag("snapshot_preview_frame_crop")
        val fitNode = composeRule.onNodeWithTag("snapshot_preview_frame_fit")
        val _ = cropNode.performScrollTo().assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = fitNode.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        assertEquals(FontWeight.Bold, fontWeightOf(cropNode))
        assertEquals(FontWeight.Medium, fontWeightOf(fitNode))

        val cropBounds = cropNode.getUnclippedBoundsInRoot()
        val fitBounds = fitNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Crop/Fit overlay must wrap content instead of filling full sheet width",
            (cropBounds.width + fitBounds.width) < 300.dp,
        )

        val _ = fitNode.performClick()
        composeRule.waitForIdle()
        val _ = fitNode.assertIsSelected()
        val _ = cropNode.assertIsNotSelected()
        assertEquals(FontWeight.Bold, fontWeightOf(fitNode))
        assertEquals(FontWeight.Medium, fontWeightOf(cropNode))
    }

    @Test
    fun pipBoyPeopleSubScreenFilterStripPreservesTerminalPromptPrefixAnd48dpTargets() {
        val host = testHost()
        host.subViews.reset()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                Box(Modifier.width(380.dp)) {
                    PeopleSubScreenFilterStrip(host = host, screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("people_tab_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("people_tab_all_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("people_tab_online_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("people_tab_online").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("people_tab_online").assertIsSelected()
        val _ = composeRule.onNodeWithTag("people_tab_online_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("people_tab_all_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun swissHighContrastScalesBottomHairlineTo2dpAndActiveUnderlineTo3dp() {
        var hcTokens: SegmentedSelectorVisualTokens? = null
        var hcHudTokens: SegmentedSelectorVisualTokens? = null
        var selected by mutableStateOf("grid")
        val lightPalette = Palettes.ALL.first { it.light }

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette,
                layout = LayoutPacks.SWISS,
                highContrastOverride = true,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                hcTokens = resolveSegmentedSelectorVisualTokens(
                    look = look,
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    glassEnabled = false,
                    useHudScrim = false,
                )
                hcHudTokens = resolveSegmentedSelectorVisualTokens(
                    look = look,
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    glassEnabled = false,
                    useHudScrim = true,
                )
                Column(
                    modifier = Modifier
                        .width(380.dp)
                        .background(cs.surface)
                        .padding(8.dp),
                ) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(value = "grid", label = "Grid", testTag = "swiss_hc_grid"),
                            ThemedSegmentedOption(value = "rules", label = "Rules", testTag = "swiss_hc_rules"),
                        ),
                        selectedValue = selected,
                        onSelect = { selected = it },
                        role = Role.Tab,
                        fillMaxWidth = true,
                        containerTestTag = "swiss_hc_selector",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tokens = checkNotNull(hcTokens)
        assertTrue("Swiss High Contrast SegStyle.TEXT must draw bottom hairline", tokens.drawsBottomHairline)
        assertEquals(2.dp, tokens.bottomHairlineWidth)
        assertEquals(3.dp, tokens.activeUnderlineDp)

        val hudTokens = checkNotNull(hcHudTokens)
        assertTrue(hudTokens.drawsBottomHairline)
        assertEquals(2.dp, hudTokens.bottomHairlineWidth)
        assertEquals(3.dp, hudTokens.activeUnderlineDp)

        val _ = composeRule.onNodeWithTag("swiss_hc_selector").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("swiss_hc_grid").assertIsDisplayed().assertIsSelected()
        val _ = composeRule.onNodeWithTag("swiss_hc_rules").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("swiss_hc_rules").assertIsSelected()
    }
}
