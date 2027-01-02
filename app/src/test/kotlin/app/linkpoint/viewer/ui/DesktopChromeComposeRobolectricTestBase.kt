package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

abstract class DesktopChromeComposeRobolectricTestBase {

    @get:Rule
    val composeRule = createComposeRule()

    protected fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    protected fun makeDesktopState(
        isWide: Boolean = true,
        isCompactHeight: Boolean = false,
        selectedDestination: NavDestination = NavDestination.WORLD,
        onSelectDestination: (NavDestination) -> Unit = {},
        desktopChrome: DesktopChromeState = DesktopChromeState(enabled = true, clockText = "14:25"),
        splitMode: SplitCockpitMode = if (isWide && desktopChrome.enabled) {
            SplitCockpitMode.DESKTOP_FLOATERS
        } else {
            SplitCockpitMode.NONE
        },
        onOpenBalance: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 2,500",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = {},
        onOpenAppearance = onOpenAppearance,
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = onSelectDestination,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            regionMaturity = "G",
            connectionState = ConnectionState.CONNECTED,
        ),
        desktopChrome = desktopChrome,
        splitMode = splitMode,
    )

    protected fun collectModifierNames(root: SemanticsNode): List<String> = collectModifierNamesAndStrings(root).map { it.first }

    protected fun collectModifierNamesAndStrings(root: SemanticsNode): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            node.layoutInfo.getModifierInfo().forEach { info ->
                result += info.modifier.javaClass.simpleName to info.modifier.toString()
            }
            stack.addAll(node.children)
        }
        return result
    }

    protected fun extractModifierShapes(
        root: SemanticsNode,
        includeChildren: Boolean = false,
    ): List<Shape> {
        val result = mutableListOf<Shape>()
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            node.layoutInfo.getModifierInfo().forEach { info ->
                val modifier = info.modifier
                generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .flatMap { it.declaredFields.asSequence() }
                    .filter { field ->
                        field.name == "shape" && Shape::class.java.isAssignableFrom(field.type)
                    }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(modifier) as? Shape)?.let { result += it }
                    }
            }
            if (includeChildren) {
                stack.addAll(node.children)
            }
        }
        return result
    }

    @OptIn(ExperimentalTestApi::class)
    protected fun verifyMenuBarOpeningFloaterGivesFocusToFloater(layoutPack: app.linkpoint.viewer.theme.LayoutPack) {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.worldInput.worldActive = true
        host.worldInput.overlayOpen = false
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        var observedNonce = 0
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = layoutPack,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            onViewportFocusReturnNonceChanged = { observedNonce = it },
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            composeRule.waitForIdle()

            // 1. Open View menu and click Inventory item
            val viewHeader = composeRule.onNodeWithTag("desktop_menu_header_view")
            val _ = viewHeader.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
            composeRule.waitForIdle()

            assertTrue(
                "${layoutPack.key}: Inventory floater must open",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
            val _ = viewHeader.assertIsNotFocused()
            val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsFocused()
            assertEquals(
                "${layoutPack.key}: Opening a floater must not force viewportFocusReturnNonce",
                0,
                observedNonce,
            )

            // 2. Open View menu via keyboard and press Enter on the first interactive item (radar)
            val _ = viewHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = viewHeader.performKeyInput { pressKey(Key.DirectionDown) }
            composeRule.waitForIdle()
            val viewDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_view").assertIsDisplayed()
            val _ = viewDropdown.performKeyInput { pressKey(Key.Enter) }
            composeRule.waitForIdle()
            assertTrue(
                "${layoutPack.key}: Radar floater must open on Enter",
                host.layoutState.value.panels["radar"]?.open == true,
            )
            val _ = viewHeader.assertIsNotFocused()
            val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()
            assertEquals(
                "${layoutPack.key}: Opening a floater via Enter must not force viewportFocusReturnNonce",
                0,
                observedNonce,
            )
        } finally {
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    protected fun nodeShadowElevations(tag: String): List<Float> {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        return extractModifierShadowElevations(node.layoutInfo.getModifierInfo().map { it.modifier })
    }

    protected fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shadowElevation" &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Float
            }
    }

    protected fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = kotlin.math.round(bounds.left).toInt().coerceIn(0, fullBitmap.width - 1)
        val top = kotlin.math.round(bounds.top).toInt().coerceIn(0, fullBitmap.height - 1)
        val width = kotlin.math.round(bounds.width).toInt().coerceIn(1, fullBitmap.width - left)
        val height = kotlin.math.round(bounds.height).toInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    protected data class ArtDecoFramePixelSamples(
        val topLeftCorner: Int,
        val topRightCorner: Int,
        val bottomLeftCorner: Int,
        val bottomRightCorner: Int,
        val topPerimeter: Int,
        val bottomPerimeter: Int,
        val leftPerimeter: Int,
        val rightPerimeter: Int,
        val interiorFill: Int,
    ) {
        val cornerPixels: List<Int>
            get() = listOf(topLeftCorner, topRightCorner, bottomLeftCorner, bottomRightCorner)

        val perimeterPixels: List<Int>
            get() = listOf(topPerimeter, bottomPerimeter, leftPerimeter, rightPerimeter)
    }

    protected fun captureArtDecoFramePixelSamples(
        rootView: View,
        tag: String,
        density: Density,
        shaded: Boolean,
    ): ArtDecoFramePixelSamples {
        val bitmap = captureNodeBitmap(rootView, tag)
        return try {
            with(density) {
                val w = bitmap.width.toFloat()
                val h = bitmap.height.toFloat()
                val bracketPx = 1.5.dp.toPx().coerceIn(1f, 2.dp.toPx())
                val halfBracket = bracketPx / 2f
                val maxCornerSpan = (minOf(w, h) * 0.22f).coerceAtLeast(2f)
                val outerLen = 10.dp.toPx().coerceAtMost(maxCornerSpan)
                val insetPx = 3.dp.toPx().coerceAtMost(maxCornerSpan * 0.45f)
                val armOffset = (halfBracket + minOf(outerLen * 0.5f, insetPx.coerceAtLeast(1f)))
                    .roundToInt()
                    .coerceIn(1, (bitmap.width / 2 - 1).coerceAtLeast(1))
                val topEdgeY = (halfBracket * 0.5f).toInt().coerceIn(0, bitmap.height - 1)
                val bottomEdgeY = (bitmap.height - 1 - topEdgeY).coerceIn(0, bitmap.height - 1)
                val leftEdgeX = (halfBracket * 0.5f).toInt().coerceIn(0, bitmap.width - 1)
                val rightEdgeX = (bitmap.width - 1 - leftEdgeX).coerceIn(0, bitmap.width - 1)
                val interiorY = if (shaded) bitmap.height / 2 else (bitmap.height * 3) / 4

                ArtDecoFramePixelSamples(
                    topLeftCorner = bitmap.getPixel(armOffset, topEdgeY),
                    topRightCorner = bitmap.getPixel(bitmap.width - 1 - armOffset, topEdgeY),
                    bottomLeftCorner = bitmap.getPixel(armOffset, bottomEdgeY),
                    bottomRightCorner = bitmap.getPixel(bitmap.width - 1 - armOffset, bottomEdgeY),
                    topPerimeter = bitmap.getPixel(bitmap.width / 2, topEdgeY),
                    bottomPerimeter = bitmap.getPixel(bitmap.width / 2, bottomEdgeY),
                    leftPerimeter = bitmap.getPixel(leftEdgeX, bitmap.height / 2),
                    rightPerimeter = bitmap.getPixel(rightEdgeX, bitmap.height / 2),
                    interiorFill = bitmap.getPixel(bitmap.width / 2, interiorY),
                )
            }
        } finally {
            bitmap.recycle()
        }
    }

    protected fun assertArtDecoSteppedFrameVisible(
        samples: ArtDecoFramePixelSamples,
        stateLabel: String,
    ) {
        samples.cornerPixels.forEachIndexed { index, pixel ->
            assertNotEquals(
                "Art Deco corner bracket #$index ($stateLabel) must differ from interior surface fill",
                samples.interiorFill,
                pixel,
            )
        }
        samples.perimeterPixels.forEachIndexed { index, pixel ->
            assertNotEquals(
                "Art Deco outer perimeter edge #$index ($stateLabel) must differ from interior surface fill",
                samples.interiorFill,
                pixel,
            )
        }
    }

    protected fun horizontalScrollValue(testTag: String): Float {
        val node = composeRule.onNodeWithTag(testTag).fetchSemanticsNode()
        val scrollRange = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        assertNotNull("Expected HorizontalScrollAxisRange on $testTag", scrollRange)
        return scrollRange!!.value()
    }

    protected fun assertRetroOsOverflowChevronChrome(
        testTag: String,
        expectedSunken: Boolean = false,
    ) {
        val node = composeRule.onNodeWithTag(testTag).assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "$testTag width (${bounds.width}) must be at least $DESKTOP_MIN_TARGET_SIZE",
            bounds.width >= DESKTOP_MIN_TARGET_SIZE,
        )
        val semanticsNode = node.fetchSemanticsNode()
        assertEquals(
            Role.Button,
            semanticsNode.config.getOrNull(SemanticsProperties.Role),
        )
        val modifiers = semanticsNode.layoutInfo.getModifierInfo().map { it.modifier }
        val backgroundElement = modifiers.firstOrNull { it.javaClass.simpleName == "BackgroundElement" }
        assertNotNull(
            "$testTag must paint an opaque BackgroundElement under LayoutPacks.RETRO_OS, got ${modifiers.map { it.javaClass.simpleName }}",
            backgroundElement,
        )
        val colorField = backgroundElement!!.javaClass.declaredFields.firstOrNull { it.name == "color" }
        assertNotNull(
            "$testTag BackgroundElement must expose color",
            colorField,
        )
        colorField!!.isAccessible = true
        val rawColor = colorField.get(backgroundElement)
        val resolvedColor = when (rawColor) {
            is Color -> rawColor
            is Long -> Color(rawColor.toULong())
            else -> null
        }
        assertNotNull("$testTag BackgroundElement must expose a Color value", resolvedColor)
        assertEquals(
            "$testTag BackgroundElement must be opaque under LayoutPacks.RETRO_OS",
            1f,
            resolvedColor!!.alpha,
            0.001f,
        )
        val bevels = modifiers.filterIsInstance<Bevel3DFrameElement>()
        assertEquals(
            "$testTag must install exactly one Bevel3DFrameElement under LayoutPacks.RETRO_OS",
            1,
            bevels.size,
        )
        assertEquals("$testTag Win95 bevel thickness must be 2dp", 2.dp, bevels.single().strokeWidth)
        assertTrue("$testTag Win95 bevel must use doubleBevel", bevels.single().doubleBevel)
        assertEquals(
            "$testTag Win95 bevel sunken state mismatch",
            expectedSunken,
            bevels.single().sunken,
        )
        val focusIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "LinkpointFocusRingElement" }
        val bevelIndex = modifiers.indexOfFirst { it is Bevel3DFrameElement }
        assertTrue(
            "$testTag must install LinkpointFocusRingElement in modifier chain, got ${modifiers.map { it.javaClass.simpleName }}",
            focusIndex >= 0,
        )
        assertTrue(
            "$testTag LinkpointFocusRingElement ($focusIndex) must precede Bevel3DFrameElement ($bevelIndex) so focus ring paints after bevel",
            focusIndex < bevelIndex,
        )
        val hoverableIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "HoverableElement" }
        assertTrue(
            "$testTag must install HoverableElement via themedInteractiveState, got ${modifiers.map { it.javaClass.simpleName }}",
            hoverableIndex >= 0,
        )
        val clickableIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "ClickableElement" }
        assertTrue(
            "$testTag must install a ClickableElement modifier",
            clickableIndex >= 0,
        )
        assertTrue(
            "$testTag HoverableElement ($hoverableIndex) must sit between Bevel3DFrameElement ($bevelIndex) and ClickableElement ($clickableIndex)",
            hoverableIndex in (bevelIndex + 1) until clickableIndex,
        )
        val clickableModifier = modifiers[clickableIndex]
        val indicationField = clickableModifier.javaClass.declaredFields.firstOrNull {
            it.name == "indicationNodeFactory"
        }
        assertNotNull(
            "$testTag ClickableElement must expose indicationNodeFactory",
            indicationField,
        )
        indicationField!!.isAccessible = true
        assertNull(
            "$testTag must pass indication = null (no Material ripple) under LayoutPacks.RETRO_OS",
            indicationField.get(clickableModifier),
        )
        assertTrue(
            "$testTag must expose SemanticsActions.RequestFocus for keyboard traversal",
            semanticsNode.config.contains(SemanticsActions.RequestFocus),
        )
    }

    protected fun assertRetroOsStripSkipsFadeMaskAndFlatDividers(stripTag: String) {
        val stripNode = composeRule.onNodeWithTag(stripTag).fetchSemanticsNode()
        val stripModifiers = stripNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "RETRO_OS $stripTag must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent), got ${stripModifiers.map { it.javaClass.simpleName }}",
            stripModifiers.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val containerModifiers = stripNode.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "RETRO_OS $stripTag container must not attach flat wireframe edge divider DrawWithContent",
            containerModifiers.none { it.javaClass.name.contains("DrawWithContent") },
        )
    }

    protected fun readTextStyle(
        node: SemanticsNodeInteraction,
        label: String,
    ): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        return results.first().layoutInput.style
    }
}
