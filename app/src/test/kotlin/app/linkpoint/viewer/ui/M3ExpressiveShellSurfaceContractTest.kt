package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.ui.components.ThemedCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class M3ExpressiveShellSurfaceContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastDarkBodySheetPreservesBackgroundAndSeparatesFromDock() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertNormalContrastBodyAndCardTonalHierarchy(paletteKey = "material_design_dark")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastLightBodySheetPreservesBackgroundAndSeparatesFromDock() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-notnight")
        assertNormalContrastBodyAndCardTonalHierarchy(paletteKey = "material_design")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastMaterialYouTopLevelCardReceivesBaseTier() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertNormalContrastBodyAndCardTonalHierarchy(paletteKey = Palettes.MATERIAL_YOU.key)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastBodySheetRendersWithoutOuterBorderOnMoreDestination() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertHighContrastBodySheetBorderless(destination = NavDestination.MORE)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastBodySheetRendersWithoutOuterBorderOnWorldDestination() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertHighContrastBodySheetBorderless(destination = NavDestination.WORLD)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastScrollableBottomDockRendersTopDividerWithoutFourSidedBorder() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            rootView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = true,
                ) {
                    observedScheme = MaterialTheme.colorScheme
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Settings",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.MORE,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertIsDisplayed()
        val dockNode = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed().fetchSemanticsNode()
        assertFalse(
            "High-contrast scrollable M3ExpressiveShell dock must not carry a four-sided border modifier",
            hasBorderModifierInSubtree(dockNode.layoutInfo),
        )

        val cs = checkNotNull(observedScheme)
        val dockBitmap = captureNodeBitmap(checkNotNull(rootView), "shell_m3_expressive_dock")
        assertColorClose(
            message = "High-contrast scrollable dock bottom edge must render dock fill without outer bottom border",
            expected = cs.surfaceContainerHigh,
            actual = dockBitmap.pixelColor(dockBitmap.width / 2, dockBitmap.height - 1),
        )
        assertColorsDiffer(
            message = "High-contrast scrollable dock left edge must not render an outer high-contrast border stroke",
            first = dockBitmap.pixelColor(0, dockBitmap.height / 2),
            second = cs.outline,
        )
        assertColorsDiffer(
            message = "High-contrast scrollable dock right edge must not render an outer high-contrast border stroke",
            first = dockBitmap.pixelColor(dockBitmap.width - 1, dockBitmap.height / 2),
            second = cs.outline,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastScrollableBottomDockOmitsTopDividerAndOuterBorder() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Settings",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.MORE,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockNode = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed().fetchSemanticsNode()
        composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertDoesNotExist()
        assertFalse(
            "Normal-contrast scrollable M3ExpressiveShell dock must not carry a border modifier",
            hasBorderModifierInSubtree(dockNode.layoutInfo),
        )
    }

    private fun assertNormalContrastBodyAndCardTonalHierarchy(paletteKey: String) {
        val palette = Palettes.byKey(paletteKey)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null
        var observedBodyTonalTier: TonalSurfaceTier? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = false,
            ) {
                observedScheme = MaterialTheme.colorScheme
                val snackState = remember { SnackbarHostState() }
                val shellState = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.MORE,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = shellState) {
                    observedBodyTonalTier = LocalTonalContainerTier.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                    ) {
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("m3_top_level_card"),
                        ) {
                            Text("Top-level card")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val cs = checkNotNull(observedScheme)
        assertNotNull("Expected LocalTonalContainerTier to be observed inside M3ExpressiveShell", observedBodyTonalTier)
        assertEquals(
            "M3ExpressiveShell bodyWrapper must propagate TonalSurfaceTier.BASE for $paletteKey",
            TonalSurfaceTier.BASE,
            observedBodyTonalTier,
        )

        val bodySheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        val bodyShadows = extractModifierShadowElevations(bodySheetNode.layoutInfo.getModifierInfo().map { it.modifier })
        assertTrue(
            "M3ExpressiveShell body sheet must keep 0.dp shadowElevation, got $bodyShadows",
            bodyShadows.all { it == 0f },
        )

        val view = checkNotNull(rootView)
        val bodyBitmap = captureNodeBitmap(view, "shell_m3_expressive_body_sheet")
        val bodyCanvasPixel = bodyBitmap.pixelColor(bodyBitmap.width / 2, bodyBitmap.height - 20)
        assertColorClose(
            message = "Normal-contrast M3ExpressiveShell body sheet ($paletteKey) must preserve colorScheme.background",
            expected = cs.background,
            actual = bodyCanvasPixel,
        )
        if (cs.background != cs.surfaceContainerHigh) {
            assertColorsDiffer(
                message = "Normal-contrast M3ExpressiveShell body sheet ($paletteKey) must stay distinct from surfaceContainerHigh dock fill",
                first = bodyCanvasPixel,
                second = cs.surfaceContainerHigh,
            )
        }

        val cardBitmap = captureNodeBitmap(view, "m3_top_level_card")
        val cardFillPixel = cardBitmap.pixelColor(cardBitmap.width / 2, cardBitmap.height - 10)
        assertColorClose(
            message = "Top-level ThemedCard inside M3ExpressiveShell ($paletteKey) must resolve to surfaceContainerHigh",
            expected = cs.surfaceContainerHigh,
            actual = cardFillPixel,
        )
        if (cs.surfaceContainerHigh != cs.surfaceContainer) {
            assertColorsDiffer(
                message = "Top-level ThemedCard inside M3ExpressiveShell ($paletteKey) must not step down to surfaceContainer",
                first = cardFillPixel,
                second = cs.surfaceContainer,
                minDelta = 0.015f,
            )
        }
    }

    private fun assertHighContrastBodySheetBorderless(destination: NavDestination) {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = true,
            ) {
                observedScheme = MaterialTheme.colorScheme
                val snackState = remember { SnackbarHostState() }
                val shellState = ShellChromeState(
                    title = "Shell",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = destination,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = shellState) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val bodySheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        assertFalse(
            "High-contrast M3ExpressiveShell body sheet ($destination) must not carry a border modifier",
            hasBorderModifier(bodySheetNode.layoutInfo.getModifierInfo().map { it.modifier }),
        )

        val cs = checkNotNull(observedScheme)
        val bodyBitmap = captureNodeBitmap(checkNotNull(rootView), "shell_m3_expressive_body_sheet")
        assertColorClose(
            message = "High-contrast M3ExpressiveShell body sheet ($destination) left edge must render background without border stroke",
            expected = cs.background,
            actual = bodyBitmap.pixelColor(0, bodyBitmap.height / 2),
        )
        assertColorClose(
            message = "High-contrast M3ExpressiveShell body sheet ($destination) right edge must render background without border stroke",
            expected = cs.background,
            actual = bodyBitmap.pixelColor(bodyBitmap.width - 1, bodyBitmap.height / 2),
        )
        assertColorClose(
            message = "High-contrast M3ExpressiveShell body sheet ($destination) bottom edge must render background without border stroke",
            expected = cs.background,
            actual = bodyBitmap.pixelColor(bodyBitmap.width / 2, bodyBitmap.height - 1),
        )
    }

    private fun hasBorderModifier(modifiers: List<Modifier>): Boolean = modifiers.any { modifier ->
        modifier.javaClass.simpleName.contains("Border", ignoreCase = true)
    }

    private fun hasBorderModifierInSubtree(rootLayoutInfo: Any): Boolean {
        fun visit(layoutNode: Any): Boolean {
            val getModifierInfo = layoutNode.javaClass.methods.firstOrNull {
                it.name == "getModifierInfo" && it.parameterCount == 0
            }
            val modifierInfos = getModifierInfo?.invoke(layoutNode) as? List<*>
            if (modifierInfos != null) {
                for (info in modifierInfos) {
                    val modifier = info?.javaClass?.methods?.firstOrNull {
                        it.name == "getModifier" && it.parameterCount == 0
                    }?.invoke(info) as? Modifier ?: continue
                    if (modifier.javaClass.simpleName.contains("Border", ignoreCase = true)) {
                        return true
                    }
                }
            }
            val childrenMethod = layoutNode.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren\$")) && it.parameterCount == 0
            }
            val children = childrenMethod?.invoke(layoutNode) as? List<*>
            return children?.filterNotNull()?.any(::visit) == true
        }
        return visit(rootLayoutInfo)
    }

    private fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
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

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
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
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun Bitmap.pixelColor(x: Int, y: Int): Color = Color(getPixel(x, y))

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
        tolerance: Float = 0.03f,
    ) {
        val dr = abs(expected.red - actual.red)
        val dg = abs(expected.green - actual.green)
        val db = abs(expected.blue - actual.blue)
        assertTrue(
            "$message: expected=$expected actual=$actual (dr=$dr, dg=$dg, db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }

    private fun assertColorsDiffer(
        message: String,
        first: Color,
        second: Color,
        minDelta: Float = 0.03f,
    ) {
        val maxDelta = maxOf(
            abs(first.red - second.red),
            abs(first.green - second.green),
            abs(first.blue - second.blue),
        )
        assertTrue(
            "$message: first=$first second=$second (maxDelta=$maxDelta <= $minDelta)",
            maxDelta > minDelta,
        )
    }
}
