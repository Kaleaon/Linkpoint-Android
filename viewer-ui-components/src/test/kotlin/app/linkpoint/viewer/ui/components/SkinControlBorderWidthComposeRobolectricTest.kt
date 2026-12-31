package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkinControlBorderWidthComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installTestResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { android.R.string.ok },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @org.junit.After
    fun resetTestResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun extractSubtreeBorderWidthsDp(rootLayoutInfo: LayoutInfo): List<Dp> {
        val widths = mutableListOf<Dp>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                val modifier = info.modifier
                if (!modifier.javaClass.name.contains("BorderModifier")) continue
                val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                    .firstOrNull()
                val widthDp = widthField?.let { field ->
                    field.isAccessible = true
                    when (val value = field.get(modifier)) {
                        is Dp -> value
                        is Float -> value.dp
                        else -> null
                    }
                }
                if (widthDp != null) {
                    widths.add(widthDp)
                }
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return widths
    }

    @Test
    fun all21LayoutPacksHonorHighContrastFloorAndCustom3DpBorderWidthAcrossStates() {
        assertEquals(21, LayoutPacks.ALL.size)
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(true)
        var checked by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = palette,
                    layout = activePack,
                    highContrastOverride = highContrast,
                ) {
                    capturedLook = LocalLinkpointLook.current
                    Column {
                        Box(modifier = Modifier.testTag("audit_switch")) {
                            SkinSwitchIndicator(checked = checked, enabled = true)
                        }
                        Box(modifier = Modifier.testTag("audit_checkbox")) {
                            SkinCheckboxIndicator(checked = checked, enabled = true)
                        }
                        Box(modifier = Modifier.testTag("audit_radio")) {
                            SkinRadioIndicator(selected = checked, enabled = true)
                        }
                        Box(modifier = Modifier.width(200.dp).testTag("audit_slider")) {
                            SkinSlider(value = if (checked) 0.75f else 0.25f, onValueChange = {})
                        }
                    }
                }
            }
        }

        val controlTags = listOf("audit_switch", "audit_checkbox", "audit_radio", "audit_slider")
        // Win95 and Winamp render 3D bevel frames via drawWithContent instead of Modifier.border.
        val bevelOnlyPacks = setOf(LayoutPacks.WIN95.key, LayoutPacks.WINAMP.key)

        for (pack in LayoutPacks.ALL) {
            for (glass in listOf(true, false)) {
                for (state in listOf(false, true)) {
                    composeRule.runOnUiThread {
                        activePack = pack
                        glassEnabled = glass
                        highContrast = true
                        checked = state
                    }
                    composeRule.waitForIdle()
                    val look = requireNotNull(capturedLook)
                    assertTrue(
                        "pack=${pack.key} HC(glass=$glass, checked=$state) controlBorderWidth=${look.controlBorderWidth} must be >= 2.dp",
                        look.controlBorderWidth >= 2.dp,
                    )
                    val observedWidths = mutableListOf<Dp>()
                    for (tag in controlTags) {
                        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                        node.assertExists()
                        val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                        for (width in widths) {
                            assertTrue(
                                "pack=${pack.key} HC(glass=$glass, checked=$state) $tag border width $width must be >= 2.dp (all=$widths)",
                                width >= 2.dp,
                            )
                        }
                        observedWidths.addAll(widths)
                    }
                    if (pack.key !in bevelOnlyPacks) {
                        assertTrue(
                            "pack=${pack.key} HC(glass=$glass, checked=$state) expected at least one Modifier.border width",
                            observedWidths.isNotEmpty(),
                        )
                    }
                }
            }

            for (state in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activePack = pack.copy(borderWidth = 3.dp)
                    glassEnabled = false
                    highContrast = false
                    checked = state
                }
                composeRule.waitForIdle()
                val look = requireNotNull(capturedLook)
                assertEquals(
                    "pack=${pack.key} custom-3dp(checked=$state) controlBorderWidth",
                    3.dp,
                    look.controlBorderWidth,
                )
                val observedWidths = mutableListOf<Dp>()
                for (tag in controlTags) {
                    val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    node.assertExists()
                    val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                    for (width in widths) {
                        assertTrue(
                            "pack=${pack.key} custom-3dp(checked=$state) $tag border width $width must be >= 3.dp (all=$widths)",
                            width >= 3.dp,
                        )
                    }
                    observedWidths.addAll(widths)
                }
                if (pack.key !in bevelOnlyPacks) {
                    assertTrue(
                        "pack=${pack.key} custom-3dp(checked=$state) expected at least one Modifier.border width",
                        observedWidths.isNotEmpty(),
                    )
                }
            }
        }
    }
}
