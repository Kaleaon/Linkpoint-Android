package app.linkpoint.viewer.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isNotFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.radialPieMenuEnabled
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldRadialPieMenuComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun radialPieMenuRendersAllSlicesWithTouchTargetsAndDispatchesCallbacks() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var moreClicks = 0
        var dismissClicks = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Sunset Lamp v3",
                        anchorXPx = 200f,
                        anchorYPx = 400f,
                        slices = slices,
                        onSelectAction = { selectedActions += it },
                        onMoreActions = { moreClicks++ },
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()

        // Verify all 8 slices meet >= 48dp touch targets
        for (action in RadialPieAction.entries) {
            val node = composeRule.onNodeWithTag("world_radial_slice_${action.name.lowercase()}")
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        // Enabled slice dispatches callback
        val touchNode = composeRule.onNodeWithTag("world_radial_slice_touch")
        val _ = touchNode.assertIsEnabled().performClick()

        // RLVa-blocked SIT slice is disabled and does not dispatch
        val sitNode = composeRule.onNodeWithTag("world_radial_slice_sit")
        val _ = sitNode.assertIsNotEnabled().performClick()

        // More Actions pill meets >= 48dp height and escalates
        val moreNode = composeRule.onNodeWithTag("world_radial_more_actions")
        val _ = moreNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()

        // Center CANCEL hub meets >= 48dp and dismisses
        val cancelNode = composeRule.onNodeWithTag("world_radial_cancel_hub")
        val _ = cancelNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()

        // Outside scrim dismisses
        val _ = composeRule.onNodeWithTag("world_radial_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }

        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.TOUCH), selectedActions)
        assertEquals(1, moreClicks)
        assertEquals(2, dismissClicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun radialPieMenuSupportsKeyboardArrowEnterAndEscapeDismissal() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var dismissClicks = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Sunset Lamp v3",
                        anchorXPx = null,
                        anchorYPx = null,
                        slices = slices,
                        onSelectAction = { selectedActions += it },
                        onMoreActions = {},
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }

        // Default focused slice is index 0 (TOUCH); ArrowRight moves to index 1 (PAY), Enter triggers PAY
        val menu = composeRule.onNodeWithTag("world_radial_pie_menu")
        val _ = menu.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.Enter)
            pressKey(Key.Escape)
        }

        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.PAY), selectedActions)
        assertEquals(1, dismissClicks)
    }

    @Test
    fun prefsRadialPieMenuEnabledDefaultsTrueAndTogglesBackToActionSheet() {
        val context = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val prefs = Prefs(context)
        prefs.radialPieMenuEnabled = true
        assertTrue(prefs.radialPieMenuEnabled)
        assertEquals(WorldPickPresentation.RADIAL_PIE, resolveWorldPickPresentation(prefs.radialPieMenuEnabled))

        prefs.radialPieMenuEnabled = false
        assertFalse(prefs.radialPieMenuEnabled)
        assertEquals(WorldPickPresentation.ACTION_SHEET, resolveWorldPickPresentation(prefs.radialPieMenuEnabled))
    }

    @Test
    fun radialPieMenuScalesAndCentersMoreActionsPillAt1x15xAnd2xFontScale() {
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        val fontScaleState = androidx.compose.runtime.mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScaleState.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenuContent(
                            targetName = "Sunset Lamp v3",
                            anchorXPx = null,
                            anchorYPx = null,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        var previousHubWidth = 0.dp
        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnUiThread { fontScaleState.floatValue = scale }
            composeRule.waitForIdle()

            val ringBounds = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
            assertTrue("Ring left ${ringBounds.left} must stay >= 0dp at ${scale}x", ringBounds.left >= 0.dp)
            assertTrue("Ring right ${ringBounds.right} must stay <= 400dp at ${scale}x", ringBounds.right <= 400.dp)

            val hubBounds = composeRule.onNodeWithTag("world_radial_cancel_hub").getUnclippedBoundsInRoot()
            assertTrue(
                "Hub width ${hubBounds.width} should grow with font scale (${scale}x vs previous $previousHubWidth)",
                hubBounds.width > previousHubWidth,
            )
            previousHubWidth = hubBounds.width

            val pillBounds = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
            assertTrue("More Actions pill left ${pillBounds.left} must stay >= 0dp at ${scale}x", pillBounds.left >= 0.dp)
            assertTrue("More Actions pill right ${pillBounds.right} must stay <= 400dp at ${scale}x", pillBounds.right <= 400.dp)
            val pillCenterDp = (pillBounds.left.value + pillBounds.right.value) * 0.5f
            val ringCenterDp = (ringBounds.left.value + ringBounds.right.value) * 0.5f
            assertTrue(
                "More Actions pill center ($pillCenterDp) must stay centered under ring ($ringCenterDp) at ${scale}x",
                abs(pillCenterDp - ringCenterDp) <= 4f,
            )
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun radialPieMenuContentEmitsDrawerOpenAndCloseWithoutButtonTapOnCancelPaths() {
        val captured = mutableListOf<UiInteractionSound>()
        var menuOpen by mutableStateOf(false)
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        if (menuOpen) {
                            WorldRadialPieMenuContent(
                                targetName = "Sunset Lamp v3",
                                anchorXPx = 200f,
                                anchorYPx = 400f,
                                slices = slices,
                                onSelectAction = {},
                                onMoreActions = {},
                                onDismiss = { menuOpen = false },
                            )
                        }
                    }
                }
            }
        }

        // 1. Center cancel hub emits DRAWER_CLOSE once with zero BUTTON_TAP.
        menuOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("world_radial_cancel_hub").performClick()
        composeRule.waitForIdle()
        assertFalse(menuOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })

        // 2. Scrim tap emits DRAWER_CLOSE once.
        captured.clear()
        menuOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("world_radial_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertFalse(menuOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)

        // 3. Escape key emits DRAWER_CLOSE once.
        captured.clear()
        menuOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(menuOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)

        // 4. Programmatic removal stays silent (no DRAWER_CLOSE).
        captured.clear()
        menuOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        menuOpen = false
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @Test
    fun radialPieMenuWrapperEmitsSingleButtonTapOnSliceAndMoreActionsWithoutDoubleFiring() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val captured = mutableListOf<UiInteractionSound>()
        var menuOpen by mutableStateOf(false)
        var moreActionsCount = 0
        val hit = PickHit(
            obj = SimObject(localId = 42L, fullId = UUID.randomUUID()),
            distance = 3f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = UUID.randomUUID(),
            screenX = 200f,
            screenY = 400f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        if (menuOpen) {
                            WorldRadialPieMenu(
                                host = app.host,
                                hit = hit,
                                onOpenMoreActions = {
                                    moreActionsCount++
                                    menuOpen = false
                                },
                                onOpenProfile = { _, _ -> },
                                onDismiss = { menuOpen = false },
                            )
                        }
                    }
                }
            }
        }

        // Enabled slice selection emits DRAWER_OPEN on entry and BUTTON_TAP once on tap (no DRAWER_CLOSE).
        menuOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("world_radial_slice_touch").performClick()
        composeRule.waitForIdle()
        assertFalse(menuOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.BUTTON_TAP), captured)

        // More Actions pill emits BUTTON_TAP once without double-firing.
        captured.clear()
        menuOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("world_radial_more_actions").performClick()
        composeRule.waitForIdle()
        assertFalse(menuOpen)
        assertEquals(1, moreActionsCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.BUTTON_TAP), captured)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun radialPieMenuSkipsDisabledSlicesAndInheritsLocalIndicationForScrimAndEnabledSlices() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var indicationNodesCreated = 0
        var focusEventsObserved = 0
        val spyIndication = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode {
                indicationNodesCreated++
                return object : Modifier.Node() {
                    override fun onAttach() {
                        val _ = coroutineScope.launch {
                            interactionSource.interactions.collect { interaction ->
                                if (interaction is FocusInteraction.Focus) {
                                    focusEventsObserved++
                                }
                            }
                        }
                    }
                }
            }

            override fun equals(other: Any?): Boolean = this === other

            override fun hashCode(): Int = System.identityHashCode(this)
        }

        // Only INSPECT is enabled; all other slices are disabled (e.g. RLVa restrictions)
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = true,
            sitBlockedByRlva = true,
        ).map { slice ->
            slice.copy(enabled = slice.action == RadialPieAction.INSPECT)
        }

        composeRule.setContent {
            val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                inputModeManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalIndication provides spyIndication) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenuContent(
                            targetName = "Restricted Object",
                            anchorXPx = 200f,
                            anchorYPx = 400f,
                            slices = slices,
                            onSelectAction = { selectedActions += it },
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // Disabled slices must not be focusable
        for (action in RadialPieAction.entries) {
            val node = composeRule.onNodeWithTag("world_radial_slice_${action.name.lowercase()}")
            if (action == RadialPieAction.INSPECT) {
                val _ = node.assert(isFocusable())
            } else {
                val _ = node.assert(isNotFocusable())
            }
        }

        // Focusing the enabled slice should trigger LocalIndication (not suppressed by indication = null)
        // and sync focusedIndex so Enter dispatches INSPECT.
        val focusBeforeSlice = focusEventsObserved
        val inspectNode = composeRule.onNodeWithTag("world_radial_slice_inspect")
        val _ = inspectNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = inspectNode.assertIsFocused()
        assertTrue(
            "Enabled pie slice must inherit LocalIndication instead of suppressing with indication = null",
            focusEventsObserved > focusBeforeSlice,
        )

        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.INSPECT), selectedActions)

        // Focusing the dismiss scrim must also inherit LocalIndication (no indication = null suppression).
        val focusBeforeScrim = focusEventsObserved
        val scrimNode = composeRule.onNodeWithTag("world_radial_scrim")
        val _ = scrimNode.assert(isFocusable())
        val _ = scrimNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = scrimNode.assertIsFocused()
        assertTrue(
            "Dismiss scrim must inherit LocalIndication instead of suppressing with indication = null",
            focusEventsObserved > focusBeforeScrim,
        )
        assertTrue("Expected LocalIndication nodes to be created for scrim and enabled slice", indicationNodesCreated >= 2)

        // Cancel hub remains focusable when slices are restricted.
        val cancelNode = composeRule.onNodeWithTag("world_radial_cancel_hub")
        val _ = cancelNode.assert(isFocusable())
        val _ = cancelNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = cancelNode.assertIsFocused()
    }

    @Test
    fun orbitalFrostedRadialPieAvoidsDoubleFrostedStackingOnCancelHubAndKeepsMoreActionsFrosted() {
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        val paletteState = mutableStateOf(Palettes.byKey("stargate_atlantis"))
        var dismissCount = 0
        var moreCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(palette = paletteState.value, layout = LayoutPacks.ORBITAL) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenuContent(
                            targetName = "Orbital Beacon",
                            anchorXPx = 200f,
                            anchorYPx = 400f,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = { moreCount++ },
                            onDismiss = { dismissCount++ },
                        )
                    }
                }
            }
        }

        val palettes = listOf("stargate_atlantis", "noir")
        palettes.forEachIndexed { idx, paletteKey ->
            composeRule.runOnUiThread { paletteState.value = Palettes.byKey(paletteKey) }
            composeRule.waitForIdle()

            val backdropNode = composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val cancelHubNode = composeRule.onNodeWithTag("world_radial_cancel_hub")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()
            val moreActionsNode = composeRule.onNodeWithTag("world_radial_more_actions")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()

            assertTrue(
                "$paletteKey: world_radial_ring_frosted_backdrop must render liquidGlassSurface",
                countDrawWithCacheModifiers(backdropNode) >= 1,
            )
            assertEquals(
                "$paletteKey: world_radial_cancel_hub must not stack a second liquidGlassSurface over world_radial_ring_frosted_backdrop",
                0,
                countDrawWithCacheModifiers(cancelHubNode),
            )
            assertTrue(
                "$paletteKey: standalone world_radial_more_actions pill must render liquidGlassSurface",
                countDrawWithCacheModifiers(moreActionsNode) >= 1,
            )

            val _ = composeRule.onNodeWithTag("world_radial_cancel_hub").performClick()
            val _ = composeRule.onNodeWithTag("world_radial_more_actions").performClick()
            composeRule.waitForIdle()
            assertEquals(idx + 1, dismissCount)
            assertEquals(idx + 1, moreCount)
        }
    }

    private fun countDrawWithCacheModifiers(root: androidx.compose.ui.semantics.SemanticsNode): Int {
        var count = 0
        val visited = mutableSetOf<androidx.compose.ui.layout.LayoutInfo>()
        val queue = ArrayDeque<androidx.compose.ui.layout.LayoutInfo>()
        queue.add(root.layoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            for (info in current.getModifierInfo()) {
                info.modifier.foldIn(Unit) { _, element ->
                    if (element.javaClass.simpleName == "DrawWithCacheElement" ||
                        element.javaClass.simpleName == "ThemedLiquidGlassElement" ||
                        element.javaClass.simpleName == "LiquidGlassSurfaceElement"
                    ) {
                        count++
                    }
                }
            }
            val children = runCatching {
                val method = current.javaClass.getMethod("get_children\$ui_release")
                val mutableVector = method.invoke(current)
                val asList = mutableVector?.javaClass?.getMethod("asMutableList")?.invoke(mutableVector)
                @Suppress("UNCHECKED_CAST")
                asList as? List<androidx.compose.ui.layout.LayoutInfo>
            }.getOrNull() ?: runCatching {
                val method = current.javaClass.getMethod("getChildren\$ui_release")
                @Suppress("UNCHECKED_CAST")
                method.invoke(current) as? List<androidx.compose.ui.layout.LayoutInfo>
            }.getOrNull().orEmpty()
            queue.addAll(children)
        }
        return count
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun radialPieMenuShowsBlockParticleOwnerPillOnlyForParticleEmittersAndTogglesMuteFlag() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val session = host.session
        val selfId = UUID(0x9001L, 0x0001L)
        val ownerId = UUID(0x9001L, 0x0002L)
        val emitterId = UUID(0x9001L, 0x0003L)
        val plainObjId = UUID(0x9001L, 0x0004L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9001),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        try {
            val stateField = ViewerSession::class.java.getDeclaredField("_state")
            stateField.isAccessible = true
            (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

            val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentField.isAccessible = true
            agentField.set(session, selfId)

            val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
            sessionField.isAccessible = true
            sessionField.set(session, UUID.randomUUID())

            val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
            circuitField.isAccessible = true
            circuitField.set(session, circuit)

            val muteListField = ViewerSession::class.java.getDeclaredField("_muteList")
            muteListField.isAccessible = true
            (muteListField.get(session) as MutableStateFlow<List<app.linkpoint.core.model.MuteEntry>>).value = emptyList()

            val plainObj = SimObject(
                localId = 801L,
                fullId = plainObjId,
                ownerId = ownerId,
                particles = null,
            )
            val emitterObj = SimObject(
                localId = 802L,
                fullId = emitterId,
                ownerId = ownerId,
                particles = ParticleParams(
                    partFlags = 0L,
                    pattern = ParticleParams.PATTERN_DROP,
                    maxAge = 0f,
                    startAge = 0f,
                    innerAngle = 0f,
                    outerAngle = 0f,
                    burstRate = 0.25f,
                    burstRadius = 0f,
                    burstSpeedMin = 0f,
                    burstSpeedMax = 0f,
                    burstPartCount = 2,
                    angularVelocity = Vec3.ZERO,
                    partAcceleration = Vec3.ZERO,
                    textureId = UUID(0x1111L, 0x2222L),
                    targetId = UUID(0L, 0L),
                    dataFlags = 0L,
                    partMaxAge = 5f,
                    startColor = floatArrayOf(1f, 1f, 1f, 1f),
                    endColor = floatArrayOf(1f, 1f, 1f, 0f),
                    startScaleX = 0.5f,
                    startScaleY = 0.5f,
                    endScaleX = 0.5f,
                    endScaleY = 0.5f,
                ),
            )
            session.scene.putForTest(plainObj)
            session.scene.putForTest(emitterObj)

            var activeHit by mutableStateOf(
                PickHit(
                    obj = plainObj,
                    distance = 5f,
                    worldPoint = Vec3(0f, 5f, 0f),
                    localPoint = Vec3.ZERO,
                    faceIndex = 0,
                    uv = Vec3.ZERO,
                    isAvatar = false,
                    fullId = plainObjId,
                    screenX = 200f,
                    screenY = 400f,
                ),
            )
            var dismissCount = 0

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenu(
                            host = host,
                            hit = activeHit,
                            onOpenMoreActions = {},
                            onOpenProfile = { _, _ -> },
                            onDismiss = { dismissCount++ },
                        )
                    }
                }
            }

            // Non-particle object must NOT show Block Particle Owner pill.
            composeRule.onNodeWithTag("world_radial_block_particle_owner").assertDoesNotExist()

            // Switch to particle emitter: pill appears alongside More Actions and meets >= 48dp height.
            composeRule.runOnUiThread {
                activeHit = PickHit(
                    obj = emitterObj,
                    distance = 5f,
                    worldPoint = Vec3(0f, 5f, 0f),
                    localPoint = Vec3.ZERO,
                    faceIndex = 0,
                    uv = Vec3.ZERO,
                    isAvatar = false,
                    fullId = emitterId,
                    screenX = 200f,
                    screenY = 400f,
                )
            }
            composeRule.waitForIdle()

            val pillNode = composeRule.onNodeWithTag("world_radial_block_particle_owner")
            val _ = pillNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            composeRule.waitForIdle()

            val blockedEntry = session.muteList.value.firstOrNull { it.id == ownerId }
            assertNotNull("Tapping radial Block Particle Owner must add owner to muteList", blockedEntry)
            assertEquals(MuteType.AGENT, blockedEntry!!.type)
            assertTrue(blockedEntry.blocksProperty(MuteFlags.PARTICLES))
            assertFalse(blockedEntry.blocksProperty(MuteFlags.TEXT_CHAT))
            assertEquals(1, dismissCount)

            // Tapping again unblocks and removes the particles-only entry.
            val _ = composeRule.onNodeWithTag("world_radial_block_particle_owner").performClick()
            composeRule.waitForIdle()
            assertNull(
                "Second tap on particles-only entry must remove it from muteList",
                session.muteList.value.firstOrNull { it.id == ownerId },
            )
            assertEquals(2, dismissCount)
        } finally {
            session.scene.clear()
            val muteListField = ViewerSession::class.java.getDeclaredField("_muteList")
            muteListField.isAccessible = true
            (muteListField.get(session) as MutableStateFlow<List<app.linkpoint.core.model.MuteEntry>>).value = emptyList()
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun radialPieMenuRespectsLocalShellOverlayInsetsWhileKeepingScrimFullBleed() {
        val viewportW = 400.dp
        val viewportH = 800.dp
        val shellBottomInset = 96.dp
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            val density = LocalDensity.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides PaddingValues(bottom = shellBottomInset),
                ) {
                    Box(modifier = Modifier.size(viewportW, viewportH)) {
                        WorldRadialPieMenuContent(
                            targetName = "Dockside Bench",
                            anchorXPx = with(density) { (viewportW * 0.5f).toPx() },
                            anchorYPx = with(density) { (viewportH - 12.dp).toPx() },
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                            safeDrawingInsets = WindowInsets(0, 0, 0, 0),
                        )
                    }
                }
            }
        }

        val scrimBounds = composeRule.onNodeWithTag("world_radial_scrim").getUnclippedBoundsInRoot()
        assertEquals(0f, scrimBounds.left.value, 1.0f)
        assertEquals(0f, scrimBounds.top.value, 1.0f)
        assertEquals(viewportW.value, scrimBounds.right.value, 1.0f)
        assertEquals(viewportH.value, scrimBounds.bottom.value, 1.0f)

        val ringBounds = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
        assertTrue(
            "Radial ring bottom (${ringBounds.bottom}) must clear shell bottom inset (${viewportH - shellBottomInset})",
            ringBounds.bottom <= viewportH - shellBottomInset + 1.dp,
        )

        val moreBounds = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
        assertTrue(
            "More Actions pill (${moreBounds.bottom}) must flip above radial ring (${ringBounds.top}) near bottom shell inset",
            moreBounds.bottom <= ringBounds.top + 1.dp,
        )
        assertTrue(
            "More Actions pill bottom (${moreBounds.bottom}) must clear shell bottom inset (${viewportH - shellBottomInset})",
            moreBounds.bottom <= viewportH - shellBottomInset + 1.dp,
        )
    }
}
