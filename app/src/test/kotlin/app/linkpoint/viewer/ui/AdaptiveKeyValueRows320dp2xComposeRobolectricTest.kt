package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose layout tests at `320dp` compact width and `2.0x` font scale
 * verifying that migrated adaptive key-value and flow metadata rows stack or wrap cleanly
 * without clipping or overlapping trailing values.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h533dp")
class AdaptiveKeyValueRows320dp2xComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val viewportWidth = 320.dp

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertReadableWithinViewport(name: String, bounds: DpRect) {
        assertTrue("Expected $name width > 0.dp, actual=${bounds.width}", bounds.width > 0.dp)
        assertTrue("Expected $name height > 0.dp, actual=${bounds.height}", bounds.height > 0.dp)
        assertTrue(
            "Expected $name left >= 0.dp, actual=${bounds.left} ($bounds)",
            bounds.left >= -1.dp,
        )
        assertTrue(
            "Expected $name right <= $viewportWidth, actual=${bounds.right} ($bounds)",
            bounds.right <= viewportWidth + 1.dp,
        )
    }

    @Test
    fun themedAdaptiveKeyValueRow_stacksAtCompactWidthAnd2xFontScaleAndStaysSideBySideWhenWide() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.width(220.dp)) {
                        ThemedAdaptiveKeyValueRow(
                            stackWidthThreshold = 260.dp,
                            label = { mod ->
                                Text("Recipient", modifier = mod.testTag("compact_label"))
                            },
                            value = { mod ->
                                Text("Artisan Linden Marketplace", modifier = mod.testTag("compact_value"))
                            },
                        )
                    }
                    Box(modifier = Modifier.width(300.dp)) {
                        ThemedAdaptiveKeyValueRow(
                            stackWidthThreshold = 260.dp,
                            label = { mod ->
                                Text("Recipient", modifier = mod.testTag("wide_label"))
                            },
                            value = { mod ->
                                Text("Artisan Linden Marketplace", modifier = mod.testTag("wide_value"))
                            },
                        )
                    }
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                    ) {
                        Box(modifier = Modifier.width(300.dp)) {
                            ThemedAdaptiveKeyValueRow(
                                stackWidthThreshold = 260.dp,
                                label = { mod ->
                                    Text("Recipient", modifier = mod.testTag("scaled_label"))
                                },
                                value = { mod ->
                                    Text("Artisan Linden Marketplace", modifier = mod.testTag("scaled_value"))
                                },
                            )
                        }
                    }
                }
            }
        }

        val compactLabel = composeRule.onNodeWithTag("compact_label").getUnclippedBoundsInRoot()
        val compactValue = composeRule.onNodeWithTag("compact_value").getUnclippedBoundsInRoot()
        assertReadableWithinViewport("compact_label", compactLabel)
        assertReadableWithinViewport("compact_value", compactValue)
        assertTrue(
            "Expected compact-width value (${compactValue.top}) to stack below label (${compactLabel.bottom})",
            compactValue.top >= compactLabel.bottom - 1.dp,
        )
        assertFalse("Compact label and value must not overlap", rectsOverlap(compactLabel, compactValue))

        val wideLabel = composeRule.onNodeWithTag("wide_label").getUnclippedBoundsInRoot()
        val wideValue = composeRule.onNodeWithTag("wide_value").getUnclippedBoundsInRoot()
        assertReadableWithinViewport("wide_label", wideLabel)
        assertReadableWithinViewport("wide_value", wideValue)
        assertTrue(
            "Expected wide-width value (${wideValue.left}) to sit beside label (${wideLabel.right})",
            wideValue.left >= wideLabel.right - 1.dp,
        )
        assertFalse("Wide label and value must not overlap", rectsOverlap(wideLabel, wideValue))

        val scaledLabel = composeRule.onNodeWithTag("scaled_label").getUnclippedBoundsInRoot()
        val scaledValue = composeRule.onNodeWithTag("scaled_value").getUnclippedBoundsInRoot()
        assertReadableWithinViewport("scaled_label", scaledLabel)
        assertReadableWithinViewport("scaled_value", scaledValue)
        assertTrue(
            "Expected 2.0x font-scale value (${scaledValue.top}) to stack below label (${scaledLabel.bottom})",
            scaledValue.top >= scaledLabel.bottom - 1.dp,
        )
        assertFalse("2.0x label and value must not overlap", rectsOverlap(scaledLabel, scaledValue))
    }

    @Test
    fun lindenPaymentModal_ownerRowRemainsVisibleAndUnclippedAt320dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val target = PaymentTarget.InWorldObject(
            id = UUID.randomUUID(),
            name = "Artisan Marketplace Vendor",
            localId = 101L,
            ownerId = UUID.randomUUID(),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LindenPaymentModal(
                        host = app.host,
                        target = target,
                        onDismiss = {},
                    )
                }
            }
        }

        val ownerValueNode = composeRule.onNodeWithTag("payment_owner_name").performScrollTo()
        val _ = ownerValueNode.assertIsDisplayed()
        val ownerValueBounds = ownerValueNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("payment_owner_name", ownerValueBounds)
    }

    @Test
    fun buildStudioShapeTab_foliageRowsRemainVisibleAndStackedAt320dpAnd2xFontScale() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val oakTree = SimObject(
            localId = 501L,
            fullId = UUID.randomUUID(),
            pcode = PCode.TREE,
            treeSpecies = 1,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BuildStudioShapeTab(
                            backend = backend,
                            selectedObject = oakTree,
                            shapeParams = PrimParams(),
                            onShapeParamsChange = {},
                            onStatus = { _, _ -> },
                        )
                    }
                }
            }
        }

        val kindNode = composeRule.onNodeWithTag("build_shape_foliage_kind").performScrollTo()
        val _ = kindNode.assertIsDisplayed().assertTextContains("Linden Tree", substring = true)
        assertReadableWithinViewport("build_shape_foliage_kind", kindNode.getUnclippedBoundsInRoot())

        val speciesNode = composeRule.onNodeWithTag("build_shape_foliage_species").performScrollTo()
        val _ = speciesNode.assertIsDisplayed().assertTextContains("Oak", substring = true)
        assertReadableWithinViewport("build_shape_foliage_species", speciesNode.getUnclippedBoundsInRoot())

        val canopyNode = composeRule.onNodeWithTag("build_shape_foliage_canopy").performScrollTo()
        val _ = canopyNode.assertIsDisplayed().assertTextContains("Deciduous", substring = true)
        assertReadableWithinViewport("build_shape_foliage_canopy", canopyNode.getUnclippedBoundsInRoot())
    }

    @Test
    fun bomChannelInspectorCard_headerRowWrapsCleanlyAt320dpAnd2xFontScale() {
        val channelSpec = AvatarTextureSlots.BOM_CHANNELS.first()
        val diag = BomChannelDiagnostic(
            spec = channelSpec,
            isHiddenClassic = true,
            resolvedTextureId = UUID.randomUUID(),
            contributingLayers = emptyList(),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BomChannelInspectorCard(diag = diag)
                    }
                }
            }
        }

        val channelLabelNode = composeRule.onNodeWithText("Head", substring = true)
        val _ = channelLabelNode.assertIsDisplayed()
        val channelLabelBounds = channelLabelNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("bom_channel_label", channelLabelBounds)

        val statusNode = composeRule.onNodeWithText("Mesh", substring = true)
        val _ = statusNode.assertIsDisplayed()
        val statusBounds = statusNode.getUnclippedBoundsInRoot()
        assertReadableWithinViewport("bom_channel_status", statusBounds)
        assertFalse(
            "BOM channel label and mesh status must not overlap at 320dp/2.0x",
            rectsOverlap(channelLabelBounds, statusBounds),
        )
    }
}
