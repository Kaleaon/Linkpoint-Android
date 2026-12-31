package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThemedCardRuleAwareHorizontalPaddingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun resolveLook(packKey: String) = LayoutPacks.byKey(packKey).let { pack ->
        val palette = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)
        Triple(
            pack,
            cs,
            LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            ),
        )
    }

    @Test
    fun rulePacksUse2dpOnlyWhenTransparentAndPreserveDefaultHorizontalWhenFilled() {
        for (packKey in listOf(LayoutPacks.SWISS.key, LayoutPacks.RULE_RAIL.key)) {
            val (_, cs, look) = resolveLook(packKey)
            val cardPadding = look.densityTokens.cardPadding

            assertEquals(
                "$packKey transparent card must use 2.dp horizontal padding",
                2.dp,
                resolveThemedCardRuleAwareHorizontalPadding(
                    look = look,
                    defaultHorizontal = cardPadding,
                    containerColor = Color.Transparent,
                ),
            )
            assertEquals(
                "$packKey zero-alpha card must use 2.dp horizontal padding",
                2.dp,
                resolveThemedCardRuleAwareHorizontalPadding(
                    look = look,
                    defaultHorizontal = cardPadding,
                    containerColor = cs.errorContainer.copy(alpha = 0f),
                ),
            )
            assertEquals(
                "$packKey opaque card must preserve density.cardPadding",
                cardPadding,
                resolveThemedCardRuleAwareHorizontalPadding(
                    look = look,
                    defaultHorizontal = cardPadding,
                    containerColor = cs.errorContainer,
                ),
            )
            assertEquals(
                "$packKey tinted card must preserve density.cardPadding",
                cardPadding,
                resolveThemedCardRuleAwareHorizontalPadding(
                    look = look,
                    defaultHorizontal = cardPadding,
                    containerColor = cs.secondaryContainer.copy(alpha = 0.95f),
                ),
            )
        }
    }

    @Test
    fun quietPackUses0dpOnlyWhenTransparentAndDefaultPackAlwaysUsesDefaultHorizontal() {
        val (_, pressCs, pressLook) = resolveLook(LayoutPacks.PRESS.key)
        val pressPadding = pressLook.densityTokens.cardPadding

        assertEquals(
            0.dp,
            resolveThemedCardRuleAwareHorizontalPadding(
                look = pressLook,
                defaultHorizontal = pressPadding,
                containerColor = Color.Transparent,
            ),
        )
        assertEquals(
            0.dp,
            resolveThemedCardRuleAwareHorizontalPadding(
                look = pressLook,
                defaultHorizontal = pressPadding,
                containerColor = pressCs.secondaryContainer.copy(alpha = 0f),
            ),
        )
        assertEquals(
            pressPadding,
            resolveThemedCardRuleAwareHorizontalPadding(
                look = pressLook,
                defaultHorizontal = pressPadding,
                containerColor = pressCs.errorContainer,
            ),
        )

        val (_, defaultCs, defaultLook) = resolveLook(LayoutPacks.DEFAULT.key)
        val defaultPadding = defaultLook.densityTokens.cardPadding
        assertEquals(
            defaultPadding,
            resolveThemedCardRuleAwareHorizontalPadding(
                look = defaultLook,
                defaultHorizontal = defaultPadding,
                containerColor = Color.Transparent,
            ),
        )
        assertEquals(
            defaultPadding,
            resolveThemedCardRuleAwareHorizontalPadding(
                look = defaultLook,
                defaultHorizontal = defaultPadding,
                containerColor = defaultCs.secondaryContainer,
            ),
        )
    }

    @Test
    fun legacyResolveThemedCardHorizontalPaddingRemainsBackwardsCompatible() {
        val (_, _, swissLook) = resolveLook(LayoutPacks.SWISS.key)
        val (_, _, pressLook) = resolveLook(LayoutPacks.PRESS.key)

        assertEquals(
            swissLook.densityTokens.cardPadding,
            resolveThemedCardHorizontalPadding(
                look = swissLook,
                defaultHorizontal = swissLook.densityTokens.cardPadding,
                containerColor = Color.Transparent,
            ),
        )
        assertEquals(
            0.dp,
            resolveThemedCardHorizontalPadding(
                look = pressLook,
                defaultHorizontal = pressLook.densityTokens.cardPadding,
                containerColor = Color.Transparent,
            ),
        )
    }
}
