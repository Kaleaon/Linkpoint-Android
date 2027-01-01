package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.world.CustomSnapshotSize
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying that `:app` `ThemedSurface` wrappers
 * forward `enabled` (and `bevelRaised` toggle polarity) to Skeuomorph bevels in both standard
 * and High-Contrast modes:
 * - [CustomSnapshotDimensionsRow] (Lock Aspect Ratio + Swap Orientation tiles and `lockAspectRatio` bevel polarity)
 * - [InventorySmartCollectionsStrip] (smart collection `BADGE` surfaces)
 */
@RunWith(RobolectricTestRunner::class)
class AppThemedSurfaceEnabledForwardingComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> {
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                modifiers.add(info.modifier)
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
        return modifiers
    }

    private fun collectSubtreeBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<RoundedTactileBevelElement>()
    }

    private fun collectNodeAndAncestorBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        val bevels = mutableListOf<RoundedTactileBevelElement>()
        var current: LayoutInfo? = node.fetchSemanticsNode().layoutInfo
        while (current != null && bevels.isEmpty()) {
            bevels += current.getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
            current = current.parentInfo
        }
        return bevels
    }

    @Test
    fun customSnapshotDimensionsAndSmartCollectionsForwardEnabledAndBevelPolarity() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)
        var lockAspectRatio by mutableStateOf(false)

        val presets = listOf(
            InventorySmartCollection(id = "starter_demos", name = "Demos", isStarter = true),
            InventorySmartCollection(id = "custom_1", name = "Favorites", isStarter = false),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.width(380.dp)) {
                    Box(modifier = Modifier.testTag("wrap_snapshot_dimensions")) {
                        CustomSnapshotDimensionsRow(
                            customSize = CustomSnapshotSize(
                                width = 1920,
                                height = 1080,
                                lockAspectRatio = lockAspectRatio,
                            ),
                            deviceTier = DeviceTier.HIGH_END,
                            enabled = controlsEnabled,
                            onCustomSizeChange = {},
                            testTagPrefix = "snap",
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_smart_collections")) {
                        InventorySmartCollectionsStrip(
                            presets = presets,
                            activePresetId = "starter_demos",
                            enabled = controlsEnabled,
                            onTogglePreset = {},
                            onManagePreset = {},
                        )
                    }
                }
            }
        }

        for (hc in listOf(false, true)) {
            val modeLabel = "SKEUOMORPH highContrast=$hc"

            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
                lockAspectRatio = false
            }
            composeRule.waitForIdle()

            // Disabled: all bevels in CustomSnapshotDimensionsRow have enabled = false,
            // and both Lock Aspect Ratio (unlocked) and Swap Orientation tiles are raised.
            val disabledDimBevels = collectSubtreeBevels("wrap_snapshot_dimensions")
            assertTrue("$modeLabel CustomSnapshotDimensionsRow must attach >= 2 tile bevels", disabledDimBevels.size >= 2)
            assertTrue("$modeLabel disabled CustomSnapshotDimensionsRow bevels must all have enabled=false", disabledDimBevels.all { !it.enabled })
            val unlockedLockTileBevel = collectNodeAndAncestorBevels("snap_custom_lock_aspect").single()
            val swapTileBevel = collectNodeAndAncestorBevels("snap_custom_swap_orientation").single()
            assertFalse("$modeLabel disabled lock aspect tile must have enabled=false", unlockedLockTileBevel.enabled)
            assertTrue("$modeLabel unlocked aspect ratio tile must have raised=true bevel", unlockedLockTileBevel.raised)
            assertFalse("$modeLabel disabled swap orientation tile must have enabled=false", swapTileBevel.enabled)
            assertTrue("$modeLabel swap orientation tile must have raised=true bevel", swapTileBevel.raised)

            // Toggle lockAspectRatio = true while still disabled -> Lock Aspect Ratio becomes sunken (raised = false) while staying enabled = false.
            composeRule.runOnUiThread {
                lockAspectRatio = true
            }
            composeRule.waitForIdle()

            val lockedDisabledBevel = collectNodeAndAncestorBevels("snap_custom_lock_aspect").single()
            val swapDisabledBevel = collectNodeAndAncestorBevels("snap_custom_swap_orientation").single()
            assertFalse("$modeLabel locked disabled aspect ratio tile must keep enabled=false", lockedDisabledBevel.enabled)
            assertFalse("$modeLabel locked aspect ratio tile must have raised=false bevel", lockedDisabledBevel.raised)
            assertTrue("$modeLabel swap orientation tile must keep raised=true bevel", swapDisabledBevel.raised)

            // Disabled InventorySmartCollectionsStrip: all badge bevels have enabled = false.
            val disabledCollectionBevels = collectSubtreeBevels("wrap_smart_collections")
            assertTrue("$modeLabel InventorySmartCollectionsStrip must attach >= 2 badge bevels", disabledCollectionBevels.size >= 2)
            assertTrue("$modeLabel disabled InventorySmartCollectionsStrip bevels must all have enabled=false", disabledCollectionBevels.all { !it.enabled })

            // Re-enable and verify both enabled = true and lockAspectRatio polarity.
            composeRule.runOnUiThread {
                controlsEnabled = true
                lockAspectRatio = true
            }
            composeRule.waitForIdle()

            val lockedEnabledBevels = collectSubtreeBevels("wrap_snapshot_dimensions")
            assertTrue("$modeLabel enabled CustomSnapshotDimensionsRow bevels must all have enabled=true", lockedEnabledBevels.all { it.enabled })
            val lockedEnabledTileBevel = collectNodeAndAncestorBevels("snap_custom_lock_aspect").single()
            assertTrue("$modeLabel enabled locked aspect ratio tile must have enabled=true", lockedEnabledTileBevel.enabled)
            assertFalse("$modeLabel enabled locked aspect ratio tile must have raised=false bevel", lockedEnabledTileBevel.raised)

            composeRule.runOnUiThread {
                lockAspectRatio = false
            }
            composeRule.waitForIdle()

            val unlockedEnabledTileBevel = collectNodeAndAncestorBevels("snap_custom_lock_aspect").single()
            assertTrue("$modeLabel enabled unlocked aspect ratio tile must have enabled=true", unlockedEnabledTileBevel.enabled)
            assertTrue("$modeLabel enabled unlocked aspect ratio tile must have raised=true bevel", unlockedEnabledTileBevel.raised)

            val enabledCollectionBevels = collectSubtreeBevels("wrap_smart_collections")
            assertTrue("$modeLabel enabled InventorySmartCollectionsStrip bevels must all have enabled=true", enabledCollectionBevels.all { it.enabled })
        }
    }
}
