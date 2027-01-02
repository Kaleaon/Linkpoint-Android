package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.MacAquaCheckboxColors
import app.linkpoint.viewer.ui.components.MacAquaRadioColors
import app.linkpoint.viewer.ui.components.MacAquaSwitchColors
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveMacAquaCheckboxColors
import app.linkpoint.viewer.ui.components.resolveMacAquaRadioColors
import app.linkpoint.viewer.ui.components.resolveMacAquaSwitchColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testApp(): TestLinkpointApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

    private fun aquaPinstripePalette() = Palettes.byKey("aqua_pinstripe").also { palette ->
        assertEquals("Expected canonical aqua_pinstripe palette", "aqua_pinstripe", palette.key)
        assertTrue("Expected aqua_pinstripe to be a daylight (light) palette", palette.light)
    }

    @Composable
    private fun makeShellState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testApp().host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun macAquaShellRendersCompactDockAndWideRailWithAquaPinstripe() {
        val palette = aquaPinstripePalette()
        var isWide by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = 768.dp)) {
                        MacAquaShell(
                            state = makeShellState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Aqua shell body")
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                isWide = false
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_mac_aqua_root").assertExists()
            val _ = composeRule.onNodeWithTag("shell_mac_aqua_dock").assertExists()
            composeRule.onNodeWithTag("shell_mac_aqua_rail").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("mac_aqua_traffic_lights", useUnmergedTree = true).assertExists()

            assertActiveDotDisplayed(NavDestination.CHAT, context = "compact dock initial (glass=$effectsEnabled)")
            composeRule.onNodeWithTag(
                "mac_aqua_active_dot_${NavDestination.FRIENDS.testTagKey}",
                useUnmergedTree = true,
            ).assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").performClick()
            composeRule.waitForIdle()
            assertEquals("Compact dock click (glass=$effectsEnabled)", NavDestination.FRIENDS, selected)
            assertActiveDotDisplayed(NavDestination.FRIENDS, context = "compact dock after click (glass=$effectsEnabled)")
            composeRule.onNodeWithTag(
                "mac_aqua_active_dot_${NavDestination.CHAT.testTagKey}",
                useUnmergedTree = true,
            ).assertDoesNotExist()

            composeRule.runOnUiThread {
                isWide = true
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_mac_aqua_rail").assertExists()
            composeRule.onNodeWithTag("shell_mac_aqua_dock").assertDoesNotExist()
            assertActiveDotDisplayed(NavDestination.FRIENDS, context = "compressed wide rail initial (glass=$effectsEnabled)")
            composeRule.onNodeWithTag(
                "mac_aqua_active_dot_${NavDestination.WORLD.testTagKey}",
                useUnmergedTree = true,
            ).assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
            composeRule.waitForIdle()
            assertEquals("Wide rail click (glass=$effectsEnabled)", NavDestination.WORLD, selected)
            assertActiveDotDisplayed(NavDestination.WORLD, context = "compressed wide rail after click (glass=$effectsEnabled)")
            composeRule.onNodeWithTag(
                "mac_aqua_active_dot_${NavDestination.FRIENDS.testTagKey}",
                useUnmergedTree = true,
            ).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun macAquaShellRendersActiveDotInUncompressedTallWideRail() {
        val palette = aquaPinstripePalette()
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                Box(Modifier.size(width = 840.dp, height = 1100.dp)) {
                    MacAquaShell(
                        state = makeShellState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Aqua tall rail body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_mac_aqua_rail").assertExists()
        assertActiveDotDisplayed(NavDestination.CHAT, context = "uncompressed tall wide rail initial")
        composeRule.onNodeWithTag(
            "mac_aqua_active_dot_${NavDestination.WORLD.testTagKey}",
            useUnmergedTree = true,
        ).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Uncompressed tall wide rail click", NavDestination.WORLD, selected)
        assertActiveDotDisplayed(NavDestination.WORLD, context = "uncompressed tall wide rail after click")
        composeRule.onNodeWithTag(
            "mac_aqua_active_dot_${NavDestination.CHAT.testTagKey}",
            useUnmergedTree = true,
        ).assertDoesNotExist()
    }

    private fun assertActiveDotDisplayed(destination: NavDestination, context: String) {
        val dotNode = composeRule.onNodeWithTag(
            "mac_aqua_active_dot_${destination.testTagKey}",
            useUnmergedTree = true,
        )
        val _ = dotNode.assertExists().assertIsDisplayed()
        val dotBounds = dotNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected positive active dot width in $context, got ${dotBounds.width}",
            dotBounds.width > 0.dp,
        )
        assertTrue(
            "Expected positive active dot height in $context, got ${dotBounds.height}",
            dotBounds.height > 0.dp,
        )
    }

    private fun collectModifierEntries(root: SemanticsNode): List<Pair<String, String>> {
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

    private fun collectModifierNames(root: SemanticsNode): List<String> = collectModifierEntries(root).map { it.first }

    private fun extractShadowElevations(node: SemanticsNode): List<Float> = node.layoutInfo
        .getModifierInfo()
        .map { it.modifier }
        .mapNotNull { modifier ->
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

    private fun collectSurfaceAndDirectChildModifierNames(node: SemanticsNode): List<String> {
        val result = mutableListOf<String>()
        fun appendLayoutNodeModifiers(layoutNode: Any) {
            val modifierInfoMethod = layoutNode.javaClass.methods.firstOrNull {
                it.name == "getModifierInfo" && it.parameterCount == 0
            }
            val modifierInfos = modifierInfoMethod?.invoke(layoutNode) as? List<*> ?: return
            for (entry in modifierInfos) {
                if (entry == null) continue
                val modMethod = entry.javaClass.methods.firstOrNull {
                    it.name == "getModifier" && it.parameterCount == 0
                }
                val modifier = modMethod?.invoke(entry) ?: continue
                result += modifier.javaClass.simpleName
            }
        }
        val rootLayoutNode = node.layoutInfo
        appendLayoutNodeModifiers(rootLayoutNode)
        val childrenMethod = rootLayoutNode.javaClass.methods.firstOrNull {
            (it.name == "getChildren" || it.name.startsWith("getChildren\$")) && it.parameterCount == 0
        }
        val children = childrenMethod?.invoke(rootLayoutNode) as? List<*>
        children?.filterNotNull()?.forEach(::appendLayoutNodeModifiers)
        return result
    }

    @Test
    fun loginScreenRendersMacAquaHeaderWithAquaPinstripe() {
        val app = testApp()
        val palette = aquaPinstripePalette()
        app.host.setLayout(LayoutPacks.MAC_AQUA.key)
        app.host.setPalette(palette.key)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    LoginScreen(host = app.host)
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            val cardNode = composeRule.onNodeWithTag("login_form_card")
            val _ = cardNode.assertExists()
            val cardBounds = cardNode.getUnclippedBoundsInRoot()

            val headerNode = composeRule.onNodeWithTag("login_header_mac_aqua")
            val _ = headerNode.assertExists()
            val headerBounds = headerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected positive header width (glass=$effectsEnabled), got ${headerBounds.width}",
                headerBounds.width > 0.dp,
            )
            assertTrue(
                "Expected positive header height (glass=$effectsEnabled), got ${headerBounds.height}",
                headerBounds.height > 0.dp,
            )
            assertTrue(
                "Expected Mac Aqua header left (${headerBounds.left}) to align flush with login_form_card left (${cardBounds.left}) (glass=$effectsEnabled)",
                abs(headerBounds.left.value - cardBounds.left.value) <= 1f,
            )
            assertTrue(
                "Expected Mac Aqua header top (${headerBounds.top}) to align flush with login_form_card top (${cardBounds.top}) (glass=$effectsEnabled)",
                abs(headerBounds.top.value - cardBounds.top.value) <= 1f,
            )
            assertTrue(
                "Expected Mac Aqua header right (${headerBounds.right}) to align flush with login_form_card right (${cardBounds.right}) (glass=$effectsEnabled)",
                abs(headerBounds.right.value - cardBounds.right.value) <= 1f,
            )

            val cardModifiers = collectModifierNames(cardNode.fetchSemanticsNode())
            assertTrue(
                "Expected login_form_card to use macAquaPorcelainSurface (glass=$effectsEnabled), got $cardModifiers",
                "ThemedMacAquaPorcelainSurfaceElement" in cardModifiers,
            )
            assertFalse(
                "Expected login_form_card not to use frosted themedLiquidGlass under MAC_AQUA (glass=$effectsEnabled)",
                "ThemedLiquidGlassElement" in cardModifiers,
            )

            val _ = composeRule.onNodeWithTag("mac_aqua_traffic_lights", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()
            val _ = composeRule.onNodeWithTag("login_name_input").assertExists()
            val _ = composeRule.onNodeWithTag("login_password_input").assertExists()
        }
    }

    @Test
    fun loginCardShellSelectsAquaPorcelainForMacAquaAndFrostedLiquidGlassForOtherSoftPacks() {
        val palette = aquaPinstripePalette()
        var activeLayout by mutableStateOf(LayoutPacks.MAC_AQUA)
        var glassEnabled by mutableStateOf(true)
        var includeHeader by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activeLayout) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    LoginCardShell(
                        layout = activeLayout,
                        look = look,
                        glassEnabled = glassEnabled,
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("login_card_shell_test"),
                        headerContent = if (includeHeader) {
                            {
                                Text(
                                    text = "Aqua Titlebar",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("login_card_shell_header"),
                                )
                            }
                        } else {
                            null
                        },
                    ) {
                        Text(
                            text = "Body Field",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_card_shell_body"),
                        )
                    }
                }
            }
        }

        // MAC_AQUA must always select Aqua porcelain regardless of glassEnabled and handle null/non-null headerContent.
        for (effectsEnabled in listOf(true, false)) {
            for (withHeader in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activeLayout = LayoutPacks.MAC_AQUA
                    glassEnabled = effectsEnabled
                    includeHeader = withHeader
                }
                composeRule.waitForIdle()

                val shellNode = composeRule.onNodeWithTag("login_card_shell_test")
                val _ = shellNode.assertExists()
                val modifiers = collectModifierNames(shellNode.fetchSemanticsNode())
                assertTrue(
                    "Expected MAC_AQUA LoginCardShell to apply macAquaPorcelainSurface (glass=$effectsEnabled, header=$withHeader), got $modifiers",
                    "ThemedMacAquaPorcelainSurfaceElement" in modifiers,
                )
                assertFalse(
                    "Expected MAC_AQUA LoginCardShell not to apply themedLiquidGlass (glass=$effectsEnabled, header=$withHeader)",
                    "ThemedLiquidGlassElement" in modifiers,
                )

                val shellBounds = shellNode.getUnclippedBoundsInRoot()
                if (withHeader) {
                    val headerNode = composeRule.onNodeWithTag("login_card_shell_header")
                    val _ = headerNode.assertExists()
                    val headerBounds = headerNode.getUnclippedBoundsInRoot()
                    assertTrue(
                        "Expected full-bleed header left (${headerBounds.left}) to match shell left (${shellBounds.left})",
                        abs(headerBounds.left.value - shellBounds.left.value) <= 1f,
                    )
                    assertTrue(
                        "Expected full-bleed header top (${headerBounds.top}) to match shell top (${shellBounds.top})",
                        abs(headerBounds.top.value - shellBounds.top.value) <= 1f,
                    )
                    assertTrue(
                        "Expected full-bleed header right (${headerBounds.right}) to match shell right (${shellBounds.right})",
                        abs(headerBounds.right.value - shellBounds.right.value) <= 1f,
                    )
                } else {
                    composeRule.onNodeWithTag("login_card_shell_header").assertDoesNotExist()
                    val bodyBounds = composeRule.onNodeWithTag("login_card_shell_body").getUnclippedBoundsInRoot()
                    assertEquals(
                        "Expected body top inset of 22.dp with no stray header divider when headerContent is null",
                        22f,
                        (bodyBounds.top - shellBounds.top).value,
                        1.5f,
                    )
                }
            }
        }

        // Other CardStyle.SOFT packs must continue using frosted Liquid Glass when glassEnabled is true.
        val frostedSoftPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        for (pack in frostedSoftPacks) {
            composeRule.runOnUiThread {
                activeLayout = pack
                glassEnabled = true
                includeHeader = false
            }
            composeRule.waitForIdle()

            val shellNode = composeRule.onNodeWithTag("login_card_shell_test")
            val _ = shellNode.assertExists()
            val modifiers = collectModifierNames(shellNode.fetchSemanticsNode())
            assertTrue(
                "Expected ${pack.key} LoginCardShell to keep frosted Liquid Glass treatment, got $modifiers",
                "LiquidGlassSurfaceElement" in modifiers || "ThemedLiquidGlassElement" in modifiers,
            )
            assertFalse(
                "Expected ${pack.key} LoginCardShell not to use macAquaPorcelainSurface",
                "ThemedMacAquaPorcelainSurfaceElement" in modifiers,
            )
        }
    }

    @Test
    fun moreScreenRendersProfileCardAndQuickTilesWithoutClippingUnderMacAqua() {
        val app = testApp()
        val palette = aquaPinstripePalette()
        app.host.setLayout(LayoutPacks.MAC_AQUA.key)
        app.host.setPalette(palette.key)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val listNode = composeRule.onNodeWithTag("more_menu_list")
        val _ = listNode.assertExists()
        val listBounds = listNode.getBoundsInRoot()
        assertTrue("Expected non-zero list width, got ${listBounds.width}", listBounds.width > 0.dp)

        val profileNode = composeRule.onNodeWithTag("more_item_my_profile")
        val _ = profileNode.assertExists().assertIsDisplayed()
        val profileBounds = profileNode.getBoundsInRoot()
        assertTrue("Expected positive profile card width, got ${profileBounds.width}", profileBounds.width > 0.dp)
        assertTrue("Expected positive profile card height, got ${profileBounds.height}", profileBounds.height > 0.dp)
        assertTrue(
            "Profile card right edge (${profileBounds.right}) must not overflow list right edge (${listBounds.right})",
            profileBounds.right <= listBounds.right + 1.dp,
        )
        val profileSemanticsNode = profileNode.fetchSemanticsNode()
        val profileShadows = extractShadowElevations(profileSemanticsNode)
        assertTrue(
            "Expected non-zero shadowElevation on more_item_my_profile under MAC_AQUA, got $profileShadows",
            profileShadows.any { it > 0f },
        )
        val profileModifiers = collectSurfaceAndDirectChildModifierNames(profileSemanticsNode)
        assertTrue(
            "Expected ThemedMacAquaPorcelainSurfaceElement on more_item_my_profile under MAC_AQUA, got $profileModifiers",
            "ThemedMacAquaPorcelainSurfaceElement" in profileModifiers,
        )

        val sectionCardNode = composeRule.onNodeWithTag("more_section_card_world_and_assets")
        val _ = sectionCardNode.assertExists().assertIsDisplayed()
        val sectionCardSemanticsNode = sectionCardNode.fetchSemanticsNode()
        val sectionCardShadows = extractShadowElevations(sectionCardSemanticsNode)
        assertTrue(
            "Expected non-zero shadowElevation on more_section_card_world_and_assets under MAC_AQUA, got $sectionCardShadows",
            sectionCardShadows.any { it > 0f },
        )
        val sectionCardModifiers = collectSurfaceAndDirectChildModifierNames(sectionCardSemanticsNode)
        assertTrue(
            "Expected ThemedMacAquaPorcelainSurfaceElement on more_section_card_world_and_assets under MAC_AQUA, got $sectionCardModifiers",
            "ThemedMacAquaPorcelainSurfaceElement" in sectionCardModifiers,
        )

        val tilesNode = composeRule.onNodeWithTag("more_section_grid_world_and_assets")
        val _ = tilesNode.assertExists().assertIsDisplayed()
        val tilesBounds = tilesNode.getBoundsInRoot()
        assertTrue("Expected positive section tile grid width, got ${tilesBounds.width}", tilesBounds.width > 0.dp)
        assertTrue("Expected positive section tile grid height, got ${tilesBounds.height}", tilesBounds.height > 0.dp)
        assertTrue(
            "Section tile grid right edge (${tilesBounds.right}) must not overflow list right edge (${listBounds.right})",
            tilesBounds.right <= listBounds.right + 1.dp,
        )

        val worldTiles = MoreScreen.entries.filter { it.section == MoreSection.WORLD_AND_ASSETS }.take(4)
        assertTrue("Expected at least one World and Assets tile", worldTiles.isNotEmpty())
        for (tile in worldTiles) {
            val tileNode = composeRule.onNodeWithTag("more_item_${tile.name.lowercase()}")
            val _ = tileNode.assertExists()
            val tileBounds = tileNode.getBoundsInRoot()
            assertTrue("Expected positive width for ${tile.name}, got ${tileBounds.width}", tileBounds.width > 0.dp)
            assertTrue("Expected positive height for ${tile.name}, got ${tileBounds.height}", tileBounds.height > 0.dp)
            assertTrue(
                "Tile ${tile.name} right edge (${tileBounds.right}) must not overflow list right edge (${listBounds.right})",
                tileBounds.right <= listBounds.right + 1.dp,
            )
            val tileSemanticsNode = tileNode.fetchSemanticsNode()
            val tileShadows = extractShadowElevations(tileSemanticsNode)
            assertTrue(
                "Expected non-zero shadowElevation on more_item_${tile.name.lowercase()} under MAC_AQUA, got $tileShadows",
                tileShadows.any { it > 0f },
            )
            val tileModifiers = collectSurfaceAndDirectChildModifierNames(tileSemanticsNode)
            assertTrue(
                "Expected ThemedMacAquaPorcelainSurfaceElement on more_item_${tile.name.lowercase()} under MAC_AQUA, got $tileModifiers",
                "ThemedMacAquaPorcelainSurfaceElement" in tileModifiers,
            )
        }
    }

    @Test
    fun themedHudChipRendersEnabledAndDisabledStatesWithGlassEffectsToggled() {
        val palette = aquaPinstripePalette()
        var glassEnabled by mutableStateOf(true)
        var enabledActiveClicks by mutableIntStateOf(0)
        var enabledInactiveClicks by mutableIntStateOf(0)
        var disabledActiveClicks by mutableIntStateOf(0)
        var disabledInactiveClicks by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedHudChip(
                            label = "Active Enabled",
                            active = true,
                            enabled = true,
                            onClick = { enabledActiveClicks++ },
                            modifier = Modifier.testTag("aqua_chip_active_enabled"),
                        )
                        ThemedHudChip(
                            label = "Inactive Enabled",
                            active = false,
                            enabled = true,
                            onClick = { enabledInactiveClicks++ },
                            modifier = Modifier.testTag("aqua_chip_inactive_enabled"),
                        )
                        ThemedHudChip(
                            label = "Active Disabled",
                            active = true,
                            enabled = false,
                            onClick = { disabledActiveClicks++ },
                            modifier = Modifier.testTag("aqua_chip_active_disabled"),
                        )
                        ThemedHudChip(
                            label = "Inactive Disabled",
                            active = false,
                            enabled = false,
                            onClick = { disabledInactiveClicks++ },
                            modifier = Modifier.testTag("aqua_chip_inactive_disabled"),
                        )
                    }
                }
            }
        }

        val allTags = listOf(
            "aqua_chip_active_enabled",
            "aqua_chip_inactive_enabled",
            "aqua_chip_active_disabled",
            "aqua_chip_inactive_disabled",
        )

        for ((index, effectsEnabled) in listOf(true, false).withIndex()) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            for (tag in allTags) {
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertExists().assertIsDisplayed()
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue("$tag width (${bounds.width}) must be >= 48.dp (glass=$effectsEnabled)", bounds.width >= 48.dp)
                assertTrue("$tag height (${bounds.height}) must be >= 48.dp (glass=$effectsEnabled)", bounds.height >= 48.dp)
            }

            val _ = composeRule.onNodeWithTag("aqua_chip_active_enabled").performClick()
            val _ = composeRule.onNodeWithTag("aqua_chip_inactive_enabled").performClick()
            val _ = composeRule.onNodeWithTag("aqua_chip_active_disabled").performClick()
            val _ = composeRule.onNodeWithTag("aqua_chip_inactive_disabled").performClick()
            composeRule.waitForIdle()

            val expectedClicks = index + 1
            assertEquals("Enabled active chip should handle clicks (glass=$effectsEnabled)", expectedClicks, enabledActiveClicks)
            assertEquals("Enabled inactive chip should handle clicks (glass=$effectsEnabled)", expectedClicks, enabledInactiveClicks)
            assertEquals("Disabled active chip must ignore clicks (glass=$effectsEnabled)", 0, disabledActiveClicks)
            assertEquals("Disabled inactive chip must ignore clicks (glass=$effectsEnabled)", 0, disabledInactiveClicks)
        }
    }

    @Test
    fun skinNativeControlsRenderAquaGelIndicatorsAndSliderWithAquaPinstripe() {
        val paletteKeys = listOf("aqua_pinstripe", "paper")
        var activePaletteKey by mutableStateOf(paletteKeys.first())
        var checked by mutableStateOf(true)
        var enabled by mutableStateOf(true)
        var glassEnabled by mutableStateOf(true)
        var sliderValue by mutableFloatStateOf(0.5f)
        var capturedSwitch by mutableStateOf<MacAquaSwitchColors?>(null)
        var capturedCheckbox by mutableStateOf<MacAquaCheckboxColors?>(null)
        var capturedRadio by mutableStateOf<MacAquaRadioColors?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.requireByKey(activePaletteKey), layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val stateTokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
                    val policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
                    capturedSwitch = resolveMacAquaSwitchColors(
                        resolved = look,
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        switchUncheckedOutlineColor = stateTokens.switchUncheckedOutlineColor,
                        checked = checked,
                        glassEnabled = glassEnabled,
                        policy = policy,
                    )
                    capturedCheckbox = resolveMacAquaCheckboxColors(
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        policy = policy,
                    )
                    capturedRadio = resolveMacAquaRadioColors(
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        policy = policy,
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SkinSwitchIndicator(checked = checked, enabled = enabled)
                        SkinCheckboxIndicator(checked = checked, enabled = enabled)
                        SkinRadioIndicator(selected = checked, enabled = enabled)
                        SkinSlider(
                            value = sliderValue,
                            onValueChange = { sliderValue = it },
                            enabled = enabled,
                            modifier = Modifier.testTag("aqua_skin_slider"),
                        )
                    }
                }
            }
        }

        val controlTags = listOf(
            "skin_switch_glass",
            "skin_checkbox_glass",
            "skin_radio_glass",
            "aqua_skin_slider",
        )

        for (paletteKey in paletteKeys) {
            for (effectsEnabled in listOf(true, false)) {
                for (isChecked in listOf(true, false)) {
                    for (isEnabled in listOf(true, false)) {
                        composeRule.runOnUiThread {
                            activePaletteKey = paletteKey
                            glassEnabled = effectsEnabled
                            checked = isChecked
                            enabled = isEnabled
                        }
                        composeRule.waitForIdle()

                        for (tag in controlTags) {
                            val node = composeRule.onNodeWithTag(tag)
                            val _ = node.assertExists()
                            val bounds = node.getBoundsInRoot()
                            assertTrue(
                                "Expected positive width for $tag ($paletteKey, glass=$effectsEnabled, checked=$isChecked, enabled=$isEnabled)",
                                bounds.width > 0.dp,
                            )
                            assertTrue(
                                "Expected positive height for $tag ($paletteKey, glass=$effectsEnabled, checked=$isChecked, enabled=$isEnabled)",
                                bounds.height > 0.dp,
                            )
                        }

                        val sw = requireNotNull(capturedSwitch)
                        val cb = requireNotNull(capturedCheckbox)
                        val radio = requireNotNull(capturedRadio)
                        val trackBg = if (isChecked) sw.checkedTrackGel.base.copy(alpha = 1f) else sw.uncheckedTrackFill.copy(alpha = 1f)
                        assertTrue(
                            "Switch thumb contrast < 3.0 ($paletteKey, glass=$effectsEnabled, checked=$isChecked)",
                            ColorContrast.contrastRatio(sw.thumbTopFill, trackBg) >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "Checkbox check contrast < 3.0 ($paletteKey, glass=$effectsEnabled)",
                            ColorContrast.contrastRatio(cb.checkTint, cb.checkedGel.specularPeakSurface) >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "Radio dot contrast < 3.0 ($paletteKey, glass=$effectsEnabled)",
                            ColorContrast.contrastRatio(radio.dotColor, radio.selectedGel.specularPeakSurface) >= ColorContrast.WCAG_AA_CHROME,
                        )
                        if (!effectsEnabled) {
                            assertEquals(1f, sw.uncheckedTrackFill.alpha, 1e-6f)
                            assertEquals(1f, sw.thumbTopFill.alpha, 1e-6f)
                            assertEquals(1f, sw.thumbBorder.alpha, 1e-6f)
                            assertEquals(1f, cb.uncheckedFill.alpha, 1e-6f)
                            assertEquals(1f, radio.unselectedFill.alpha, 1e-6f)
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHudAndAquaPanelsRenderTrafficLightsAndAccessibleCloseTarget() {
        val palette = aquaPinstripePalette()
        var glassEnabled by mutableStateOf(true)
        var closeClicks by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = { closeClicks++ },
                        )
                        ThemedHudSurface(
                            modifier = Modifier.testTag("aqua_hud_surface_sample"),
                        ) {
                            Text("Aqua HUD sample")
                        }
                        ThemedToolPanel(
                            title = "Aqua Tool",
                            modifier = Modifier.testTag("aqua_tool_panel_sample"),
                        ) {
                            Text("Aqua Panel body")
                        }
                    }
                }
            }
        }

        for ((index, effectsEnabled) in listOf(true, false).withIndex()) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            val hudNode = composeRule.onNodeWithTag("desktop_camera_hud")
            val _ = hudNode.assertExists().assertIsDisplayed()
            val hudBounds = hudNode.getUnclippedBoundsInRoot()

            composeRule.onNode(
                hasTestTag("mac_aqua_traffic_lights") and hasAnyAncestor(hasTestTag("desktop_camera_hud")),
                useUnmergedTree = true,
            ).assertDoesNotExist()

            val closeNode = composeRule.onNodeWithTag("desktop_camera_hud_close")
            val _ = closeNode.assertExists().assertIsDisplayed()
            val closeBounds = closeNode.getUnclippedBoundsInRoot()

            val _ = composeRule.onNode(
                hasTestTag("desktop_camera_hud_close_orb") and hasAnyAncestor(hasTestTag("desktop_camera_hud")),
                useUnmergedTree = true,
            ).assertExists().assertIsDisplayed()

            val titleNode = composeRule.onNodeWithTag("desktop_camera_hud_title")
            val _ = titleNode.assertExists().assertIsDisplayed()
            val titleBounds = titleNode.getUnclippedBoundsInRoot()

            assertTrue(
                "Interactive Aqua close orb must be left-aligned before title (glass=$effectsEnabled)",
                closeBounds.right <= titleBounds.left,
            )
            assertTrue(
                "desktop_camera_hud_close width (${closeBounds.width}) must be >= 48.dp (glass=$effectsEnabled)",
                closeBounds.width >= 48.dp,
            )
            assertTrue(
                "desktop_camera_hud_close height (${closeBounds.height}) must be >= 48.dp (glass=$effectsEnabled)",
                closeBounds.height >= 48.dp,
            )
            assertTrue(
                "desktop_camera_hud_close right edge (${closeBounds.right}) must fit within HUD (${hudBounds.right})",
                closeBounds.right <= hudBounds.right + 1.dp,
            )

            val titleLayoutResults = mutableListOf<TextLayoutResult>()
            val layoutAction = titleNode.fetchSemanticsNode().config
                .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue(
                "Expected GetTextLayoutResult semantics action on desktop_camera_hud_title (glass=$effectsEnabled)",
                layoutAction != null,
            )
            assertTrue(
                "Expected TextLayoutResult to populate on desktop_camera_hud_title (glass=$effectsEnabled)",
                layoutAction!!.invoke(titleLayoutResults),
            )
            assertTrue(
                "Expected at least one TextLayoutResult on desktop_camera_hud_title (glass=$effectsEnabled)",
                titleLayoutResults.isNotEmpty(),
            )
            val titleLayout = titleLayoutResults.first()
            assertFalse(
                "desktop_camera_hud_title must not overflow width at 1.0x font scale under MAC_AQUA (glass=$effectsEnabled)",
                titleLayout.didOverflowWidth,
            )
            assertFalse(
                "desktop_camera_hud_title must not have visual overflow or ellipsis at 1.0x font scale under MAC_AQUA (glass=$effectsEnabled)",
                titleLayout.hasVisualOverflow,
            )

            val _ = closeNode.performClick()
            composeRule.waitForIdle()
            assertEquals("Close callback must fire (glass=$effectsEnabled)", index + 1, closeClicks)

            val _ = composeRule.onNodeWithTag("aqua_hud_surface_sample").assertExists().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("aqua_tool_panel_sample").assertExists().assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun macAquaDesktopWorkspaceRendersPinstripeMenuBarFloatingDockAndTrafficLightFloater() {
        val palette = aquaPinstripePalette()
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.MAC_AQUA,
                        state = makeShellState(
                            isWide = true,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ).copy(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                camHudActive = true,
                                floaters = defaultDesktopFloaters().map { floater ->
                                    if (floater.id == "chat") {
                                        floater.copy(isOpen = true, isFocused = true, isMinimized = false)
                                    } else {
                                        floater.copy(isOpen = false)
                                    }
                                },
                            ),
                            splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            FloaterWindowFrame(
                                panelId = "chat",
                                title = "Nearby Chat",
                                rect = LpRect(24, 24, 420, 280),
                                viewport = LpViewport(1280, 720),
                                stackIndex = 1,
                                isFocused = true,
                                shaded = false,
                                canMinimise = true,
                                canClose = true,
                                onFocus = {},
                                onRectChange = {},
                                onToggleShade = {},
                                onMinimise = {},
                                onClose = { closeClicks++ },
                            ) {
                                Text("Nearby Chat transcript")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBarModifiers = collectModifierNames(
            composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed().fetchSemanticsNode(),
        )
        assertTrue("ThemedMacAquaPinstripeElement" in menuBarModifiers)

        val taskbarModifiers = collectModifierNames(
            composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed().fetchSemanticsNode(),
        )
        assertTrue("ThemedMacAquaPorcelainSurfaceElement" in taskbarModifiers)

        val floaterModifiers = collectModifierNames(
            composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed().fetchSemanticsNode(),
        )
        assertTrue("ThemedMacAquaPorcelainSurfaceElement" in floaterModifiers)
        assertTrue("ThemedMacAquaPinstripeElement" in floaterModifiers)

        val _ = composeRule.onNodeWithTag("floater_aqua_traffic_lights_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun macAquaNearbyChatToastsUseAquaGelWithoutPorcelainDoublePaint() {
        val palette = aquaPinstripePalette()
        var glassEnabled by mutableStateOf(true)
        var toastTaps by mutableIntStateOf(0)
        val activeToasts = listOf(
            NearbyChatToastItem(
                entry = ChatEntry(
                    id = 101L,
                    timestampMs = 1_700_000_000_000L,
                    kind = ChatKind.LOCAL,
                    fromId = null,
                    fromName = "Alice",
                    text = "Oldest Aqua toast pill (alpha 0.72)",
                ),
                expiresAtMs = 1_700_000_010_000L,
            ),
            NearbyChatToastItem(
                entry = ChatEntry(
                    id = 102L,
                    timestampMs = 1_700_000_001_000L,
                    kind = ChatKind.LOCAL,
                    fromId = null,
                    fromName = "Bob",
                    text = "Middle Aqua toast pill (alpha 0.80)",
                ),
                expiresAtMs = 1_700_000_011_000L,
            ),
            NearbyChatToastItem(
                entry = ChatEntry(
                    id = 103L,
                    timestampMs = 1_700_000_002_000L,
                    kind = ChatKind.LOCAL,
                    fromId = null,
                    fromName = "Clara",
                    text = "Newest Aqua toast pill (alpha 0.88)",
                ),
                expiresAtMs = 1_700_000_012_000L,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    Box(Modifier.fillMaxWidth()) {
                        NearbyChatOverlayStrip(
                            toasts = activeToasts,
                            translationStates = emptyMap(),
                            privacyShieldActive = false,
                            shape = look.feedShape,
                            onTapToast = { toastTaps += 1 },
                        )
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            for (toast in activeToasts) {
                val toastNode = composeRule.onNodeWithTag("world_chat_toast_item_${toast.entry.id}")
                val _ = toastNode.assertExists().assertIsDisplayed()
                val modifiers = collectModifierNames(toastNode.fetchSemanticsNode())
                assertTrue(
                    "Expected MAC_AQUA toast ${toast.entry.id} to apply macAquaGel (glass=$effectsEnabled), got $modifiers",
                    "ThemedMacAquaGelElement" in modifiers,
                )
                assertFalse(
                    "Expected MAC_AQUA toast ${toast.entry.id} not to double-paint macAquaPorcelainSurface (glass=$effectsEnabled), got $modifiers",
                    "ThemedMacAquaPorcelainSurfaceElement" in modifiers,
                )
                val bounds = toastNode.getBoundsInRoot()
                assertTrue(
                    "Expected MAC_AQUA toast ${toast.entry.id} height >= 48.dp (glass=$effectsEnabled), got ${bounds.height}",
                    bounds.height >= 48.dp,
                )
            }

            val beforeTaps = toastTaps
            val _ = composeRule.onNodeWithTag("world_chat_toast_item_103").performClick()
            composeRule.waitForIdle()
            assertEquals("Toast tap must invoke callback (glass=$effectsEnabled)", beforeTaps + 1, toastTaps)
        }
    }

    @Test
    fun loginCardShellPorcelainCornerRadiusMatchesLookCardShape() {
        val palette = aquaPinstripePalette()
        var glassEnabled by mutableStateOf(true)
        var includeHeader by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    LoginCardShell(
                        layout = LayoutPacks.MAC_AQUA,
                        look = look,
                        glassEnabled = glassEnabled,
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("login_card_shell_porcelain_radius"),
                        headerContent = if (includeHeader) {
                            {
                                Text(
                                    text = "Aqua Titlebar",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("login_card_shell_porcelain_header"),
                                )
                            }
                        } else {
                            null
                        },
                    ) {
                        Text(
                            text = "Body Field",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_card_shell_porcelain_body"),
                        )
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            for (withHeader in listOf(false, true)) {
                composeRule.runOnUiThread {
                    glassEnabled = effectsEnabled
                    includeHeader = withHeader
                }
                composeRule.waitForIdle()

                val shellNode = composeRule.onNodeWithTag("login_card_shell_porcelain_radius")
                val _ = shellNode.assertExists()
                val modifierEntries = collectModifierEntries(shellNode.fetchSemanticsNode())
                val porcelainEntries = modifierEntries.filter { it.first == "ThemedMacAquaPorcelainSurfaceElement" }
                assertEquals(
                    "Expected single ThemedMacAquaPorcelainSurfaceElement on MAC_AQUA LoginCardShell (glass=$effectsEnabled, header=$withHeader), got $porcelainEntries",
                    1,
                    porcelainEntries.size,
                )
                val porcelainSpec = porcelainEntries.single().second
                assertTrue(
                    "Expected MAC_AQUA LoginCardShell porcelain radius to match look.cardShape (${LayoutPacks.MAC_AQUA.cornerMedium}), got $porcelainSpec",
                    porcelainSpec.contains("cornerRadius=${LayoutPacks.MAC_AQUA.cornerMedium}") &&
                        porcelainSpec.contains("bottomCornerRadius=${LayoutPacks.MAC_AQUA.cornerMedium}") &&
                        !porcelainSpec.contains("cornerRadius=${LayoutPacks.MAC_AQUA.cornerLarge}"),
                )
            }
        }
    }

    @Test
    fun loginScreenPreservesMacAquaTitlebarAndTextContrastInHighContrast() {
        val app = testApp()
        val palette = aquaPinstripePalette()
        app.host.setLayout(LayoutPacks.MAC_AQUA.key)
        app.host.setPalette(palette.key)
        var glassEnabled by mutableStateOf(true)
        var capturedSurfaceTreatment: SurfaceTreatment? = null
        var capturedTextFloor = 0.0
        var capturedHeaderBase = Color.Unspecified
        var capturedHeaderStripe = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = true,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    capturedSurfaceTreatment = look.surfaceTreatment
                    capturedTextFloor = look.textFloor
                    capturedHeaderBase = cs.surfaceContainerHigh
                    capturedHeaderStripe = cs.onSurface
                    LoginScreen(host = app.host)
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            assertEquals(
                "Expected high-contrast MAC_AQUA to downgrade surfaceTreatment to STANDARD (glass=$effectsEnabled)",
                SurfaceTreatment.STANDARD,
                capturedSurfaceTreatment,
            )
            assertTrue(
                "Expected high-contrast textFloor >= WCAG_AAA_TEXT (glass=$effectsEnabled), got $capturedTextFloor",
                capturedTextFloor >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )

            val cardNode = composeRule.onNodeWithTag("login_form_card")
            val _ = cardNode.assertExists()
            val cardBounds = cardNode.getUnclippedBoundsInRoot()

            val headerNode = composeRule.onNodeWithTag("login_header_mac_aqua")
            val _ = headerNode.assertExists().assertIsDisplayed()
            val headerBounds = headerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected positive header width in high contrast (glass=$effectsEnabled), got ${headerBounds.width}",
                headerBounds.width > 0.dp,
            )
            assertTrue(
                "Expected positive header height in high contrast (glass=$effectsEnabled), got ${headerBounds.height}",
                headerBounds.height > 0.dp,
            )
            assertTrue(
                "Expected Mac Aqua header left (${headerBounds.left}) to align flush with login_form_card left (${cardBounds.left}) in high contrast (glass=$effectsEnabled)",
                abs(headerBounds.left.value - cardBounds.left.value) <= 1f,
            )
            assertTrue(
                "Expected Mac Aqua header top (${headerBounds.top}) to align flush with login_form_card top (${cardBounds.top}) in high contrast (glass=$effectsEnabled)",
                abs(headerBounds.top.value - cardBounds.top.value) <= 1f,
            )
            assertTrue(
                "Expected Mac Aqua header right (${headerBounds.right}) to align flush with login_form_card right (${cardBounds.right}) in high contrast (glass=$effectsEnabled)",
                abs(headerBounds.right.value - cardBounds.right.value) <= 1f,
            )

            val trafficLightsNode = composeRule.onNodeWithTag("mac_aqua_traffic_lights", useUnmergedTree = true)
            val _ = trafficLightsNode.assertExists().assertIsDisplayed()
            val trafficLightsBounds = trafficLightsNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected mac_aqua_traffic_lights inside login_header_mac_aqua bounds in high contrast (glass=$effectsEnabled)",
                trafficLightsBounds.left >= cardBounds.left - 1.dp &&
                    trafficLightsBounds.top >= cardBounds.top - 1.dp &&
                    trafficLightsBounds.right <= cardBounds.right + 1.dp &&
                    trafficLightsBounds.bottom <= headerBounds.bottom + 1.dp,
            )

            val cardModifiers = collectModifierNames(cardNode.fetchSemanticsNode())
            assertFalse(
                "Expected login_form_card not to attach macAquaPorcelainSurface in high contrast (glass=$effectsEnabled), got $cardModifiers",
                "ThemedMacAquaPorcelainSurfaceElement" in cardModifiers,
            )
            assertFalse(
                "Expected login_form_card not to attach themedLiquidGlass in high contrast (glass=$effectsEnabled), got $cardModifiers",
                "ThemedLiquidGlassElement" in cardModifiers,
            )

            val titleNode = composeRule.onNode(
                hasAnyAncestor(hasTestTag("login_header_mac_aqua")) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            )
            val _ = titleNode.assertExists().assertIsDisplayed()
            val titleLayoutResults = mutableListOf<TextLayoutResult>()
            val layoutAction = titleNode.fetchSemanticsNode().config
                .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue(
                "Expected GetTextLayoutResult action on Mac Aqua login titlebar text (glass=$effectsEnabled)",
                layoutAction != null,
            )
            assertTrue(
                "Expected TextLayoutResult to populate on Mac Aqua login titlebar text (glass=$effectsEnabled)",
                layoutAction!!.invoke(titleLayoutResults),
            )
            assertTrue(
                "Expected non-empty TextLayoutResult on Mac Aqua login titlebar text (glass=$effectsEnabled)",
                titleLayoutResults.isNotEmpty(),
            )
            val renderedTitleColor = titleLayoutResults.first().layoutInput.style.color
            assertTrue(
                "Expected explicit titlebar text color in high contrast (glass=$effectsEnabled)",
                renderedTitleColor != Color.Unspecified,
            )
            val envelope = ColorContrast.macAquaPinstripeCompositeEnvelope(
                base = capturedHeaderBase,
                stripeColor = capturedHeaderStripe,
            )
            for (bg in envelope) {
                val ratio = ColorContrast.contrastRatio(renderedTitleColor, bg)
                assertTrue(
                    "Expected Mac Aqua login titlebar contrast >= $capturedTextFloor (got $ratio, glass=$effectsEnabled)",
                    ratio >= capturedTextFloor,
                )
            }

            val _ = composeRule.onNodeWithTag("login_scroll_container").assertExists()
            val _ = composeRule.onNodeWithTag("login_name_input").assertExists()
            val _ = composeRule.onNodeWithTag("login_password_input").assertExists()
        }
    }

    @Test
    fun loginCardShellPreservesMacAquaWindowLayoutWithoutPorcelainOrGlassInHighContrast() {
        val palette = aquaPinstripePalette()
        var glassEnabled by mutableStateOf(true)
        var includeHeader by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = true,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val look = LocalLinkpointLook.current
                    LoginCardShell(
                        layout = LayoutPacks.MAC_AQUA,
                        look = look,
                        glassEnabled = glassEnabled,
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("login_card_shell_hc_test"),
                        headerContent = if (includeHeader) {
                            {
                                Text(
                                    text = "Aqua Titlebar",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("login_card_shell_hc_header"),
                                )
                            }
                        } else {
                            null
                        },
                    ) {
                        Text(
                            text = "Body Field",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("login_card_shell_hc_body"),
                        )
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            for (withHeader in listOf(true, false)) {
                composeRule.runOnUiThread {
                    glassEnabled = effectsEnabled
                    includeHeader = withHeader
                }
                composeRule.waitForIdle()

                val shellNode = composeRule.onNodeWithTag("login_card_shell_hc_test")
                val _ = shellNode.assertExists()
                val modifiers = collectModifierNames(shellNode.fetchSemanticsNode())
                assertFalse(
                    "Expected high-contrast MAC_AQUA LoginCardShell not to apply macAquaPorcelainSurface (glass=$effectsEnabled, header=$withHeader), got $modifiers",
                    "ThemedMacAquaPorcelainSurfaceElement" in modifiers,
                )
                assertFalse(
                    "Expected high-contrast MAC_AQUA LoginCardShell not to apply themedLiquidGlass (glass=$effectsEnabled, header=$withHeader), got $modifiers",
                    "ThemedLiquidGlassElement" in modifiers,
                )

                val shellBounds = shellNode.getUnclippedBoundsInRoot()
                if (withHeader) {
                    val headerNode = composeRule.onNodeWithTag("login_card_shell_hc_header")
                    val _ = headerNode.assertExists().assertIsDisplayed()
                    val headerBounds = headerNode.getUnclippedBoundsInRoot()
                    assertTrue(
                        "Expected full-bleed header left (${headerBounds.left}) to match shell left (${shellBounds.left}) in high contrast",
                        abs(headerBounds.left.value - shellBounds.left.value) <= 1f,
                    )
                    assertTrue(
                        "Expected full-bleed header top (${headerBounds.top}) to match shell top (${shellBounds.top}) in high contrast",
                        abs(headerBounds.top.value - shellBounds.top.value) <= 1f,
                    )
                    assertTrue(
                        "Expected full-bleed header right (${headerBounds.right}) to match shell right (${shellBounds.right}) in high contrast",
                        abs(headerBounds.right.value - shellBounds.right.value) <= 1f,
                    )
                } else {
                    composeRule.onNodeWithTag("login_card_shell_hc_header").assertDoesNotExist()
                    val bodyBounds = composeRule.onNodeWithTag("login_card_shell_hc_body").getUnclippedBoundsInRoot()
                    assertEquals(
                        "Expected body top inset of 22.dp with no stray header divider when headerContent is null in high contrast",
                        22f,
                        (bodyBounds.top - shellBounds.top).value,
                        1.5f,
                    )
                }
            }
        }
    }
}
