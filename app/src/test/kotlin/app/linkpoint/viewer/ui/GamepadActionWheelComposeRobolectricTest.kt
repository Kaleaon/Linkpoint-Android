package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.ActionWheelState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GamepadActionWheelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testStrings(): ActionWheelStrings = ActionWheelStrings(
        title = "Action Wheel",
        backLabel = "Back",
        cancelLabel = "Cancel",
        rlvaLockedLabel = "Blocked by RLVa",
        categoryLabels = mapOf(
            ActionWheelCategory.GESTURES to "Gestures",
            ActionWheelCategory.OUTFITS to "Outfits",
            ActionWheelCategory.CAMERA_PRESETS to "Camera",
            ActionWheelCategory.LANDMARKS to "Landmarks",
            ActionWheelCategory.QUICK_TOOLS to "Quick Tools",
            ActionWheelCategory.VOICE to "Voice",
            ActionWheelCategory.SIT_STAND to "Sit / Stand",
            ActionWheelCategory.AUDIO_MUTE to "Audio",
        ),
        sitLabel = "Sit",
        standLabel = "Stand",
        muteAudioLabel = "Mute Audio",
        unmuteAudioLabel = "Unmute Audio",
        muteMicLabel = "Mute Mic",
        unmuteMicLabel = "Unmute Mic",
        voicePanelLabel = "Voice Panel",
        openAllTemplate = "Open %1\$s",
        cameraDefaultLabel = "Default Cam",
        cameraRearLabel = "Rear View",
        cameraFrontLabel = "Front View",
        cameraLeftLabel = "Left Side",
        cameraRightLabel = "Right Side",
        teleportHomeLabel = "Teleport Home",
        toolPhototoolsLabel = "Phototools",
        toolQuickPrefsLabel = "Quick Prefs",
        toolBuildLabel = "Build Studio",
        toolAoLabel = "Anim Overrider",
        toolGesturesLabel = "Gestures",
        toolOutfitsLabel = "Outfits",
        toolPlacesLabel = "Places",
        toolToolsLabel = "Tools Menu",
    )

    @Test
    fun topLevelWheelRendersAll8SlicesAndDispatchesSelectedSlice() {
        val strings = testStrings()
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, slices.size)

        var selected: ActionWheelSliceSpec? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 2),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.HOLD,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = { selected = it },
                    onBackOrClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("gamepad_action_wheel_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("gamepad_action_wheel_ring").assertIsDisplayed()
        composeRule.onNodeWithTag("gamepad_action_wheel_hub").assertIsDisplayed()
        for (i in 0 until 8) {
            composeRule.onNodeWithTag("gamepad_action_wheel_slice_$i").assertIsDisplayed().assertIsEnabled()
        }

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_4").performClick()
        assertEquals(ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.QUICK_TOOLS), selected?.target)
    }

    @Test
    fun subRingResolversCapAt8ItemsAndDispatchExpectedTargets() {
        val strings = testStrings()
        val gestures = (1..10).map { i ->
            ActiveGesture(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Wave $i",
                trigger = "/wave$i",
            )
        }
        val gestureSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.GESTURES,
            gestures = gestures,
            outfits = emptyList(),
            cameraBookmarks = emptyList(),
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, gestureSlices.size)
        assertTrue(gestureSlices.first().target is ActionWheelSliceTarget.PlayGesture)
        assertEquals(ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.GESTURES), gestureSlices.last().target)

        val outfits = (1..10).map { i ->
            InventoryFolder(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Outfit $i",
                typeDefault = 47,
                version = 1,
            )
        }
        val outfitSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.OUTFITS,
            gestures = emptyList(),
            outfits = outfits,
            cameraBookmarks = emptyList(),
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, outfitSlices.size)
        assertTrue(outfitSlices.first().target is ActionWheelSliceTarget.WearOutfit)

        val bookmarks = (1..4).map { i ->
            CameraBookmark(id = "bm_$i", name = "Shot $i", yaw = 0f, pitch = 0.2f, distance = 3f)
        }
        val cameraSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.CAMERA_PRESETS,
            gestures = emptyList(),
            outfits = emptyList(),
            cameraBookmarks = bookmarks,
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, cameraSlices.size)
        assertTrue(cameraSlices.first().target is ActionWheelSliceTarget.ApplyCameraBookmark)

        val landmarks = (1..10).map { i ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Plaza $i",
                assetType = 3,
                invType = 3,
                assetId = UUID.randomUUID(),
                description = "",
            )
        }
        val landmarkSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.LANDMARKS,
            gestures = emptyList(),
            outfits = emptyList(),
            cameraBookmarks = emptyList(),
            landmarks = landmarks,
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, landmarkSlices.size)
        assertTrue(landmarkSlices.first().target is ActionWheelSliceTarget.TeleportLandmark)
        assertTrue(landmarkSlices.any { it.target == ActionWheelSliceTarget.TeleportHome })

        val quickToolSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.QUICK_TOOLS,
            gestures = emptyList(),
            outfits = emptyList(),
            cameraBookmarks = emptyList(),
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, quickToolSlices.size)
        assertTrue(quickToolSlices.any { it.target == ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.PHOTOTOOLS) })
        assertTrue(quickToolSlices.any { it.target == ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.QUICK_PREFS) })
    }

    @Test
    fun rlvaRestrictionsDisableRestrictedSlicesAndShowBlockedLabel() {
        val strings = testStrings()
        val rlva = ActionWheelRlvaPolicy(
            gesturesBlocked = true,
            outfitsBlocked = true,
            landmarksBlocked = true,
            sitBlocked = true,
            unsitBlocked = false,
        )
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = rlva,
            strings = strings,
        )
        assertFalse(slices[0].enabled) // Gestures (@sendgesture=n)
        assertFalse(slices[1].enabled) // Outfits (@showinv=n)
        assertTrue(slices[2].enabled) // Camera Presets
        assertFalse(slices[3].enabled) // Landmarks (@tplm=n)
        assertFalse(slices[6].enabled) // Sit/Stand (@sit=n & @sitground=n)
        assertTrue(slices[7].enabled) // Audio Mute

        var dispatchedCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 0),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.TOGGLE,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = { dispatchedCount++ },
                    onBackOrClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_1").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_3").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_6").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_2").assertIsEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_7").assertIsEnabled()
        composeRule.onNodeWithText("Blocked by RLVa").assertIsDisplayed()

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").performClick()
        assertEquals(0, dispatchedCount)
    }

    @Test
    fun frostedLiquidGlassAndPspXmbUseCircularBackdropAndAvoidHubStacking() {
        val strings = testStrings()
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        var layoutPack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var glassEnabled by mutableStateOf(true)
        var backClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
                glassEffectsEnabled = glassEnabled,
            ) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 1),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.HOLD,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = {},
                    onBackOrClose = { backClicks++ },
                )
            }
        }

        val frostedPacks = listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.PSP_XMB)
        frostedPacks.forEachIndexed { idx, pack ->
            composeRule.runOnUiThread {
                layoutPack = pack
                glassEnabled = true
            }
            composeRule.waitForIdle()

            val backdropNode = composeRule.onNodeWithTag("gamepad_action_wheel_ring_frosted_backdrop")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val hubNode = composeRule.onNodeWithTag("gamepad_action_wheel_hub")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val hintNode = composeRule.onNodeWithTag("gamepad_action_wheel_hint")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            assertTrue(
                "${pack.key}: frosted backdrop must render themedLiquidGlass",
                countLiquidGlassModifiers(backdropNode) >= 1,
            )
            assertTrue(
                "${pack.key}: frosted backdrop must clip with CircleShape instead of look.badgeShape",
                hasCircleShapeClip(backdropNode),
            )
            assertEquals(
                "${pack.key}: center hub must not stack a second liquidGlassSurface over the ring backdrop",
                0,
                countLiquidGlassModifiers(hubNode),
            )
            assertTrue(
                "${pack.key}: standalone hint pill must render liquidGlassSurface",
                countLiquidGlassModifiers(hintNode) >= 1,
            )

            composeRule.onNodeWithTag("gamepad_action_wheel_hub").performClick()
            composeRule.waitForIdle()
            assertEquals(idx + 1, backClicks)

            // Disabling glass removes the frosted backdrop while keeping the wheel interactive.
            composeRule.runOnUiThread { glassEnabled = false }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("gamepad_action_wheel_ring_frosted_backdrop").assertDoesNotExist()
            composeRule.onNodeWithTag("gamepad_action_wheel_hub").assertIsDisplayed()
            composeRule.onNodeWithTag("gamepad_action_wheel_hint").assertIsDisplayed()
        }
    }

    @Test
    fun reducedGlassOnStandardPackRendersOpaqueHubAndHintSurfaces() {
        val strings = testStrings()
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        var glassEnabled by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.COMPACT,
                glassEffectsEnabled = glassEnabled,
            ) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 0),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.TOGGLE,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = {},
                    onBackOrClose = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gamepad_action_wheel_ring_frosted_backdrop").assertDoesNotExist()

        val hubNode = composeRule.onNodeWithTag("gamepad_action_wheel_hub")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val hintNode = composeRule.onNodeWithTag("gamepad_action_wheel_hint")
            .assertIsDisplayed()
            .fetchSemanticsNode()

        val hubColors = collectBackgroundColors(hubNode)
        val hintColors = collectBackgroundColors(hintNode)
        assertTrue("Hub must have a resolved background fill", hubColors.isNotEmpty())
        assertTrue("Hint pill must have a resolved background fill", hintColors.isNotEmpty())
        assertTrue(
            "Hub surface must be opaque (alpha == 1f) when LocalGlassEffectsEnabled is false on STANDARD pack, got $hubColors",
            hubColors.all { it.alpha == 1f },
        )
        assertTrue(
            "Hint pill surface must be opaque (alpha == 1f) when LocalGlassEffectsEnabled is false on STANDARD pack, got $hintColors",
            hintColors.all { it.alpha == 1f },
        )

        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gamepad_action_wheel_ring_frosted_backdrop").assertDoesNotExist()
        val translucentHubColors = collectBackgroundColors(
            composeRule.onNodeWithTag("gamepad_action_wheel_hub").fetchSemanticsNode(),
        )
        val translucentHintColors = collectBackgroundColors(
            composeRule.onNodeWithTag("gamepad_action_wheel_hint").fetchSemanticsNode(),
        )
        assertTrue(
            "Hub surface should restore translucent HUD overlay alpha when glass is enabled, got $translucentHubColors",
            translucentHubColors.any { it.alpha < 1f },
        )
        assertTrue(
            "Hint pill surface should restore translucent HUD overlay alpha when glass is enabled, got $translucentHintColors",
            translucentHintColors.any { it.alpha < 1f },
        )
    }

    private fun traverseLayoutInfo(root: SemanticsNode, visitor: (LayoutInfo) -> Unit) {
        val visited = mutableSetOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root.layoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            visitor(current)
            val children = runCatching {
                val method = current.javaClass.getMethod("get_children\$ui_release")
                val mutableVector = method.invoke(current)
                val asList = mutableVector?.javaClass?.getMethod("asMutableList")?.invoke(mutableVector)
                @Suppress("UNCHECKED_CAST")
                asList as? List<LayoutInfo>
            }.getOrNull() ?: runCatching {
                val method = current.javaClass.getMethod("getChildren\$ui_release")
                @Suppress("UNCHECKED_CAST")
                method.invoke(current) as? List<LayoutInfo>
            }.getOrNull().orEmpty()
            queue.addAll(children)
        }
    }

    private fun countLiquidGlassModifiers(root: SemanticsNode): Int {
        var count = 0
        traverseLayoutInfo(root) { layoutInfo ->
            for (info in layoutInfo.getModifierInfo()) {
                info.modifier.foldIn(Unit) { _, element ->
                    if (element.javaClass.simpleName == "DrawWithCacheElement" ||
                        element.javaClass.simpleName == "ThemedLiquidGlassElement"
                    ) {
                        count++
                    }
                }
            }
        }
        return count
    }

    private fun hasCircleShapeClip(root: SemanticsNode): Boolean {
        var found = false
        for (info in root.layoutInfo.getModifierInfo()) {
            info.modifier.foldIn(Unit) { _, element ->
                if (element.javaClass.simpleName == "GraphicsLayerElement") {
                    val shape = runCatching {
                        val field = element.javaClass.getDeclaredField("shape")
                        field.isAccessible = true
                        field.get(element)
                    }.getOrNull()
                    if (shape == CircleShape) {
                        found = true
                    }
                }
            }
        }
        return found
    }

    private fun collectBackgroundColors(root: SemanticsNode): List<Color> {
        val colors = mutableListOf<Color>()
        traverseLayoutInfo(root) { layoutInfo ->
            for (info in layoutInfo.getModifierInfo()) {
                info.modifier.foldIn(Unit) { _, element ->
                    if (element.javaClass.simpleName == "BackgroundElement") {
                        val rawColor = runCatching {
                            val field = element.javaClass.getDeclaredField("color")
                            field.isAccessible = true
                            field.get(element)
                        }.getOrNull()
                        when (rawColor) {
                            is Color -> colors += rawColor
                            is Long -> colors += Color(rawColor.toULong())
                        }
                    }
                }
            }
        }
        return colors
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w640dp-h360dp-land", fontScale = 2.0f)
    fun actionWheelHonorsLocalShellOverlayInsetsAt640x360dp2xFontScale() {
        val strings = testStrings()
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        val insetStart = 28.dp
        val insetTop = 24.dp
        val insetEnd = 28.dp
        val insetBottom = 32.dp
        var selected: ActionWheelSliceSpec? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalShellOverlayInsets provides androidx.compose.foundation.layout.PaddingValues(
                        start = insetStart,
                        top = insetTop,
                        end = insetEnd,
                        bottom = insetBottom,
                    ),
                ) {
                    GamepadActionWheelContent(
                        wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 0),
                        activeCategory = null,
                        activationMode = ActionWheelActivationMode.HOLD,
                        slices = slices,
                        strings = strings,
                        onSelectSlice = { selected = it },
                        onBackOrClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("gamepad_action_wheel_hinge_pane")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val ringBounds = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ring left (${ringBounds.left}) >= root left + insetStart (${rootBounds.left + insetStart})",
            ringBounds.left >= rootBounds.left + insetStart - 1.dp,
        )
        assertTrue(
            "Expected ring top (${ringBounds.top}) >= root top + insetTop (${rootBounds.top + insetTop})",
            ringBounds.top >= rootBounds.top + insetTop - 1.dp,
        )
        assertTrue(
            "Expected ring right (${ringBounds.right}) <= root right - insetEnd (${rootBounds.right - insetEnd})",
            ringBounds.right <= rootBounds.right - insetEnd + 1.dp,
        )
        assertTrue(
            "Expected ring bottom (${ringBounds.bottom}) <= root bottom - insetBottom (${rootBounds.bottom - insetBottom})",
            ringBounds.bottom <= rootBounds.bottom - insetBottom + 1.dp,
        )

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").performClick()
        composeRule.waitForIdle()
        assertEquals(slices.first().target, selected?.target)
    }
}
