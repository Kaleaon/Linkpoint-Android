package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Verifies end-to-end rendered horizontal content insets for neutral vs. semantic-filled cards
 * under Swiss Grid (`CardStyle.RULE`) and Default layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NeutralCardRuleAwarePaddingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun swissNeutralCardsResolve2dpHorizontalInsetWhileSemanticFilledPreservesCardPadding() {
        var expectedCardPadding: Dp = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SWISS) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val density = LocalLinkpointDensity.current
                expectedCardPadding = density.cardPadding

                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                    ThemedCard(
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_neutral_themed_card"),
                    ) {
                        Text(
                            text = "Neutral ThemedCard",
                            modifier = Modifier.testTag("swiss_neutral_themed_card_child"),
                        )
                    }

                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_neutral_row_surface"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = look,
                                        defaultHorizontal = density.cardPadding,
                                    ),
                                    vertical = density.cardPadding,
                                ),
                        ) {
                            Text(
                                text = "Neutral Row ThemedSurface",
                                modifier = Modifier.testTag("swiss_neutral_row_surface_child"),
                            )
                        }
                    }

                    val semanticContainerColor = cs.errorContainer
                    val resolvedSemanticColor = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = semanticContainerColor,
                        parentTonalTier = LocalTonalContainerTier.current,
                    )
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = semanticContainerColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("swiss_semantic_row_surface"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = look,
                                        defaultHorizontal = density.cardPadding,
                                        containerColor = resolvedSemanticColor,
                                    ),
                                    vertical = density.cardPadding,
                                ),
                        ) {
                            Text(
                                text = "Semantic Error ThemedSurface",
                                modifier = Modifier.testTag("swiss_semantic_row_surface_child"),
                            )
                        }
                    }
                }
            }
        }

        assertInsetApprox("swiss_neutral_themed_card", "swiss_neutral_themed_card_child", 2.dp)
        assertInsetApprox("swiss_neutral_row_surface", "swiss_neutral_row_surface_child", 2.dp)
        assertInsetApprox("swiss_semantic_row_surface", "swiss_semantic_row_surface_child", expectedCardPadding)
    }

    @Test
    fun defaultPackNeutralCardsPreserveFullCardPaddingHorizontalInset() {
        var expectedCardPadding: Dp = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val density = LocalLinkpointDensity.current
                expectedCardPadding = density.cardPadding

                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                    ThemedCard(
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("default_neutral_themed_card"),
                    ) {
                        Text(
                            text = "Default ThemedCard",
                            modifier = Modifier.testTag("default_neutral_themed_card_child"),
                        )
                    }

                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("default_neutral_row_surface"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = look,
                                        defaultHorizontal = density.cardPadding,
                                    ),
                                    vertical = density.cardPadding,
                                ),
                        ) {
                            Text(
                                text = "Default Row ThemedSurface",
                                modifier = Modifier.testTag("default_neutral_row_surface_child"),
                            )
                        }
                    }
                }
            }
        }

        assertInsetApprox("default_neutral_themed_card", "default_neutral_themed_card_child", expectedCardPadding)
        assertInsetApprox("default_neutral_row_surface", "default_neutral_row_surface_child", expectedCardPadding)
    }

    private fun assertInsetApprox(
        containerTag: String,
        childTag: String,
        expectedLeftInset: Dp,
        tolerance: Dp = 1.dp,
    ) {
        val containerBounds = composeRule.onNodeWithTag(containerTag).getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag(childTag).getUnclippedBoundsInRoot()
        val actualInset = childBounds.left - containerBounds.left
        assertTrue(
            "Expected left inset of $childTag inside $containerTag to be ~$expectedLeftInset (±$tolerance), but was $actualInset",
            abs((actualInset - expectedLeftInset).value) <= tolerance.value,
        )
    }
}
