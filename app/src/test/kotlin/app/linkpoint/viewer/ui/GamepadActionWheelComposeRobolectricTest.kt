package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.ActionWheelState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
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

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp)).also { host ->
            host.worldInput.worldActive = true
            host.worldInput.viewportFocused = true
            createdHosts += host
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val (owner, field) = try {
            session to session.javaClass.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            session.javaClass.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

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

    @Test
    fun wearOutfitSuspendingCoroutineCompletesAfterWheelCloses() {
        val host = createHost("action_wheel_wear_outfit_lifecycle")
        val renderer = FakeWorldRenderEngine()
        val outfitFolderId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val outfitFolder = InventoryFolder(
            id = outfitFolderId,
            parentId = UUID.randomUUID(),
            name = "Evening Gala",
            typeDefault = 47,
            version = 1,
        )
        setSessionFlow(
            host.session,
            "_outfitsInventorySnapshot",
            OutfitsInventorySnapshot(savedOutfitFolders = listOf(outfitFolder)),
        )

        val releaseWear = CompletableDeferred<Unit>()
        val startedIds = mutableListOf<UUID>()
        val completedIds = mutableListOf<UUID>()
        var cancelled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GamepadActionWheelOverlay(
                    host = host,
                    renderer = renderer,
                    onToggleTool = {},
                    wearOutfitFolder = { folderId ->
                        startedIds += folderId
                        try {
                            releaseWear.await()
                            completedIds += folderId
                        } catch (ce: CancellationException) {
                            cancelled = true
                            throw ce
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val outfitsCategoryIndex = ActionWheelCategory.DEFAULT_SLOTS.indexOf(ActionWheelCategory.OUTFITS)
        composeRule.runOnUiThread {
            host.worldInput.openActionWheelSubRing(outfitsCategoryIndex)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertFalse("Action wheel should close immediately when WearOutfit is dispatched", host.worldInput.actionWheelState.value.isOpen)
        composeRule.onNodeWithTag("gamepad_action_wheel_overlay").assertDoesNotExist()
        assertEquals(listOf(outfitFolderId), startedIds)
        assertFalse("WearOutfit coroutine must not be cancelled when wheel closes", cancelled)
        assertTrue("WearOutfit coroutine should still be suspended awaiting completion", completedIds.isEmpty())

        composeRule.runOnUiThread {
            val _ = releaseWear.complete(Unit)
        }
        composeRule.waitForIdle()

        assertFalse("WearOutfit coroutine must finish without cancellation", cancelled)
        assertEquals(listOf(outfitFolderId), completedIds)
    }

    @Test
    fun holdReleaseTopLevelConfirmDispatchesAfterIsOpenTurnsFalse() {
        val host = createHost("action_wheel_hold_top_level_confirm")
        val renderer = FakeWorldRenderEngine()
        val playedSounds = mutableListOf<UiInteractionSound>()
        assertFalse(host.audioSettings.value.masterMuted)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> playedSounds += sound },
                ) {
                    GamepadActionWheelOverlay(
                        host = host,
                        renderer = renderer,
                        onToggleTool = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val audioMuteSliceIndex = ActionWheelCategory.DEFAULT_SLOTS.indexOf(ActionWheelCategory.AUDIO_MUTE)
        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = true,
                    isGamepad = true,
                ),
            )
            host.worldInput.setActionWheelHighlightedSlice(audioMuteSliceIndex)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gamepad_action_wheel_overlay").assertIsDisplayed()

        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = false,
                    isGamepad = true,
                ),
            )
        }
        composeRule.waitForIdle()

        assertFalse("HOLD release must close the wheel", host.worldInput.actionWheelState.value.isOpen)
        assertTrue(
            "Top-level HOLD release confirmation must toggle master mute after isOpen turns false",
            host.audioSettings.value.masterMuted,
        )
        assertTrue(
            "Confirming a slice must play BUTTON_TAP audio feedback",
            UiInteractionSound.BUTTON_TAP in playedSounds,
        )
    }

    @Test
    fun holdReleaseSubRingConfirmResolvesByEventCategoryIndexAfterIsOpenTurnsFalse() {
        val host = createHost("action_wheel_hold_sub_ring_confirm")
        val renderer = FakeWorldRenderEngine()
        val toggledTools = mutableListOf<ActiveWorldTool>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GamepadActionWheelOverlay(
                    host = host,
                    renderer = renderer,
                    onToggleTool = { tool -> toggledTools += tool },
                )
            }
        }
        composeRule.waitForIdle()

        val quickToolsCategoryIndex = ActionWheelCategory.DEFAULT_SLOTS.indexOf(ActionWheelCategory.QUICK_TOOLS)
        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = true,
                    isGamepad = true,
                ),
            )
            host.worldInput.openActionWheelSubRing(quickToolsCategoryIndex)
            // Slice 0 in QUICK_TOOLS is PHOTOTOOLS; top-level slice 0 is OpenCategory(GESTURES).
            host.worldInput.setActionWheelHighlightedSlice(0)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gamepad_action_wheel_overlay").assertIsDisplayed()

        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = false,
                    isGamepad = true,
                ),
            )
        }
        composeRule.waitForIdle()

        assertFalse("HOLD release must close the wheel", host.worldInput.actionWheelState.value.isOpen)
        assertEquals(
            "Sub-ring HOLD release must resolve event.categoryIndex (QUICK_TOOLS -> PHOTOTOOLS) instead of top-level index 0",
            listOf(ActiveWorldTool.PHOTOTOOLS),
            toggledTools,
        )
    }

    @Test
    fun holdReleaseWithoutHighlightedSlicePlaysDismissedAudioFeedback() {
        val host = createHost("action_wheel_hold_dismissed_audio")
        val renderer = FakeWorldRenderEngine()
        val playedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> playedSounds += sound },
                ) {
                    GamepadActionWheelOverlay(
                        host = host,
                        renderer = renderer,
                        onToggleTool = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = true,
                    isGamepad = true,
                ),
            )
        }
        composeRule.waitForIdle()
        assertTrue(host.worldInput.actionWheelState.value.isOpen)
        assertEquals(null, host.worldInput.actionWheelState.value.highlightedSliceIndex)

        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = false,
                    isGamepad = true,
                ),
            )
        }
        composeRule.waitForIdle()

        assertFalse(host.worldInput.actionWheelState.value.isOpen)
        assertEquals(
            "Dismissed event after isOpen turns false must still trigger BUTTON_TAP audio feedback",
            listOf(UiInteractionSound.BUTTON_TAP),
            playedSounds,
        )
    }

    @Test
    fun holdReleaseWithOutOfRangeSubRingSliceIndexFallsBackToClosingWheel() {
        val host = createHost("action_wheel_out_of_range_slice")
        val renderer = FakeWorldRenderEngine()
        val toggledTools = mutableListOf<ActiveWorldTool>()
        val playedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> playedSounds += sound },
                ) {
                    GamepadActionWheelOverlay(
                        host = host,
                        renderer = renderer,
                        onToggleTool = { tool -> toggledTools += tool },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // GESTURES with no active gestures only has 1 slice (Open Gestures); index 5 is out of range.
        val gesturesCategoryIndex = ActionWheelCategory.DEFAULT_SLOTS.indexOf(ActionWheelCategory.GESTURES)
        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = true,
                    isGamepad = true,
                ),
            )
            host.worldInput.openActionWheelSubRing(gesturesCategoryIndex)
            host.worldInput.setActionWheelHighlightedSlice(5)
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            assertTrue(
                host.worldInput.dispatchKeyDirect(
                    keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                    down = false,
                    isGamepad = true,
                ),
            )
        }
        composeRule.waitForIdle()

        assertFalse(host.worldInput.actionWheelState.value.isOpen)
        assertTrue("Out-of-range slice index must not dispatch any tool", toggledTools.isEmpty())
        assertTrue("Out-of-range slice index must not play confirmation audio", playedSounds.isEmpty())
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h800dp", fontScale = 1.5f)
    fun wheelSlicesScaleWithoutClippingOrOverlapAt1_5xFontScale() {
        assertWheelSlicesCleanAtFontScale(
            fontScale = 1.5f,
            configName = "gamepad_action_wheel_font_scale_1.5x",
        )
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h800dp", fontScale = 2.0f)
    fun wheelSlicesScaleWithoutClippingOrOverlapAt2_0xFontScale() {
        assertWheelSlicesCleanAtFontScale(
            fontScale = 2.0f,
            configName = "gamepad_action_wheel_font_scale_2.0x",
        )
    }

    private fun assertWheelSlicesCleanAtFontScale(
        fontScale: Float,
        configName: String,
    ) {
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

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 0),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.HOLD,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = {},
                    onBackOrClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val ringBounds = composeRule.onNodeWithTag("gamepad_action_wheel_ring")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val hubBounds = composeRule.onNodeWithTag("gamepad_action_wheel_hub")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val sliceBoundsList = (0 until 8).map { index ->
            val bounds = composeRule.onNodeWithTag("gamepad_action_wheel_slice_$index")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Slice $index width (${bounds.right - bounds.left}) must be >= 48.dp at ${fontScale}x",
                bounds.right - bounds.left >= 47.5.dp,
            )
            assertTrue(
                "Slice $index height (${bounds.bottom - bounds.top}) must be >= 48.dp at ${fontScale}x",
                bounds.bottom - bounds.top >= 47.5.dp,
            )
            assertTrue(
                "Slice $index must stay inside ring bounds at ${fontScale}x (slice=$bounds, ring=$ringBounds)",
                bounds.left >= ringBounds.left - 1.dp &&
                    bounds.top >= ringBounds.top - 1.dp &&
                    bounds.right <= ringBounds.right + 1.dp &&
                    bounds.bottom <= ringBounds.bottom + 1.dp,
            )
            val overlapsHub = bounds.left < hubBounds.right - 1.dp &&
                bounds.right > hubBounds.left + 1.dp &&
                bounds.top < hubBounds.bottom - 1.dp &&
                bounds.bottom > hubBounds.top + 1.dp
            assertFalse(
                "Slice $index must not overlap center hub at ${fontScale}x (slice=$bounds, hub=$hubBounds)",
                overlapsHub,
            )
            bounds
        }

        for (i in sliceBoundsList.indices) {
            for (j in i + 1 until sliceBoundsList.size) {
                val a = sliceBoundsList[i]
                val b = sliceBoundsList[j]
                val overlaps = a.left < b.right - 1.dp &&
                    a.right > b.left + 1.dp &&
                    a.top < b.bottom - 1.dp &&
                    a.bottom > b.top + 1.dp
                assertFalse(
                    "Slices $i and $j must not overlap at ${fontScale}x ($a vs $b)",
                    overlaps,
                )
            }
        }

        for (slice in slices) {
            val matchingNodes = composeRule.onAllNodesWithText(slice.label, useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertTrue(
                "Expected slice label '${slice.label}' to be rendered at ${fontScale}x",
                matchingNodes.isNotEmpty(),
            )
        }

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "gamepad_action_wheel_overlay",
            surfaceDisplayName = "Gamepad Action Wheel Overlay",
            configName = configName,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = fontScale,
        )
        assertTrue(
            "Expected zero layout invariant violations at ${fontScale}x, got:\n" +
                violations.joinToString("\n") { "${it.baselineKey}: ${it.detail}" },
            violations.isEmpty(),
        )
    }
}
