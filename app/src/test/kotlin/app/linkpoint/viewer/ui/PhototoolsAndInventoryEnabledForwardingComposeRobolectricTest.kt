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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying that `app` module wrappers
 * [CustomSnapshotDimensionsRow] and [InventorySmartCollectionsStrip] forward `enabled`
 * (and `bevelRaised = !clamped.lockAspectRatio` on Lock Aspect Ratio) under
 * [LayoutPacks.SKEUOMORPH] in both standard and High-Contrast modes.
 */
@RunWith(RobolectricTestRunner::class)
class PhototoolsAndInventoryEnabledForwardingComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeBevels(tag: String): List<RoundedTactileBevelElement> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(node.fetchSemanticsNode().layoutInfo)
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
        return modifiers.filterIsInstance<RoundedTactileBevelElement>()
    }

    @Test
    fun customSnapshotDimensionsRowAndInventorySmartCollectionsForwardEnabledAndAspectPolarity() {
        var highContrast by mutableStateOf(false)
        var controlsEnabled by mutableStateOf(false)
        var customSize by mutableStateOf(
            CustomSnapshotSize(width = 1920, height = 1080, lockAspectRatio = true),
        )
        val presets = listOf(
            InventorySmartCollection(id = "starter_recent", name = "Recent", isStarter = true),
            InventorySmartCollection(id = "user_fav", name = "Favorites", isStarter = false),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    Box(modifier = Modifier.testTag("wrap_custom_dimensions")) {
                        CustomSnapshotDimensionsRow(
                            customSize = customSize,
                            deviceTier = DeviceTier.STANDARD,
                            enabled = controlsEnabled,
                            onCustomSizeChange = { customSize = it },
                            testTagPrefix = "test_snap",
                        )
                    }

                    Box(modifier = Modifier.testTag("wrap_smart_collections")) {
                        InventorySmartCollectionsStrip(
                            presets = presets,
                            activePresetId = "starter_recent",
                            enabled = controlsEnabled,
                            onTogglePreset = {},
                            onManagePreset = {},
                        )
                    }
                }
            }
        }

        for (hc in listOf(false, true)) {
            composeRule.runOnUiThread {
                highContrast = hc
                controlsEnabled = false
                customSize = CustomSnapshotSize(width = 1920, height = 1080, lockAspectRatio = true)
            }
            composeRule.waitForIdle()

            val modeLabel = "SKEUOMORPH highContrast=$hc"

            val dimBevelsDisabled = collectSubtreeBevels("wrap_custom_dimensions")
            assertTrue(
                "$modeLabel CustomSnapshotDimensionsRow must attach bevels for fields and action tiles (got ${dimBevelsDisabled.size})",
                dimBevelsDisabled.size >= 2,
            )
            assertTrue(
                "$modeLabel disabled CustomSnapshotDimensionsRow bevels must all have enabled=false",
                dimBevelsDisabled.all { !it.enabled },
            )
            // When lockAspectRatio = true, the Lock Aspect Ratio tile has bevelRaised = false (sunken).
            val lockedSunkenCount = dimBevelsDisabled.count { !it.raised }
            assertTrue(
                "$modeLabel CustomSnapshotDimensionsRow with lockAspectRatio=true must include a sunken bevel",
                lockedSunkenCount >= 1,
            )

            val chipBevelsDisabled = collectSubtreeBevels("wrap_smart_collections")
            assertTrue(
                "$modeLabel InventorySmartCollectionsStrip must attach RoundedTactileBevelElements",
                chipBevelsDisabled.isNotEmpty(),
            )
            assertTrue(
                "$modeLabel disabled InventorySmartCollectionsStrip bevels must all have enabled=false",
                chipBevelsDisabled.all { !it.enabled },
            )

            // Unlock aspect ratio while keeping controls enabled = true: Lock Aspect Ratio tile flips to raised.
            composeRule.runOnUiThread {
                controlsEnabled = true
                customSize = CustomSnapshotSize(width = 1920, height = 1080, lockAspectRatio = false)
            }
            composeRule.waitForIdle()

            val dimBevelsUnlocked = collectSubtreeBevels("wrap_custom_dimensions")
            assertTrue(
                "$modeLabel enabled CustomSnapshotDimensionsRow bevels must all have enabled=true",
                dimBevelsUnlocked.all { it.enabled },
            )
            val unlockedSunkenCount = dimBevelsUnlocked.count { !it.raised }
            assertEquals(
                "$modeLabel unlocking aspect ratio must flip the Lock Aspect Ratio tile bevel from sunken to raised",
                lockedSunkenCount - 1,
                unlockedSunkenCount,
            )

            val chipBevelsEnabled = collectSubtreeBevels("wrap_smart_collections")
            assertTrue(
                "$modeLabel enabled InventorySmartCollectionsStrip bevels must all have enabled=true",
                chipBevelsEnabled.all { it.enabled },
            )
        }
    }
}
