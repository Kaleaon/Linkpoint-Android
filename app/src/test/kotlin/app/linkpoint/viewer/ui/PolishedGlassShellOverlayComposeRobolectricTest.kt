package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellOverlayComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
    )

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun compactDockFloatsOverFullBleedContentAndPublishesOverlayInsetsForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth),
                        ) {
                            measuredInsets = LocalShellOverlayInsets.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("polished_full_bleed_content"),
                            )
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            val contentBounds = composeRule
                .onNodeWithTag("polished_full_bleed_content")
                .getUnclippedBoundsInRoot()
            val dockBounds = composeRule
                .onNodeWithTag("shell_polished_dock")
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Full-bleed content bottom must reach viewport bottom beneath floating dock (glass=$effectsEnabled)",
                viewportHeight.value,
                contentBounds.bottom.value,
                1.0f,
            )
            assertTrue(
                "Full-bleed content bottom (${contentBounds.bottom}) must extend behind floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                contentBounds.bottom > dockBounds.top,
            )
            assertEquals(
                "Docked top bar must keep top LocalShellOverlayInsets at 0.dp (glass=$effectsEnabled)",
                0.dp,
                measuredInsets.calculateTopPadding(),
            )
            val expectedBottomInset = dockBounds.height + 12.dp
            assertEquals(
                "Bottom LocalShellOverlayInsets must match floating dock height + 12.dp margin (glass=$effectsEnabled)",
                expectedBottomInset.value,
                measuredInsets.calculateBottomPadding().value,
                1.5f,
            )
        }
    }

    @Test
    fun scrollableContentConsumingOverlayInsetsClearsFloatingDock() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var listState: LazyListState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        val insets = LocalShellOverlayInsets.current
                        listState = rememberLazyListState()
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = insets.calculateBottomPadding()),
                        ) {
                            items(25) { idx ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("polished_list_item_$idx"),
                                ) {
                                    Text("Item $idx")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            listState.requestScrollToItem(24)
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val lastItemBounds = composeRule.onNodeWithTag("polished_list_item_24").getUnclippedBoundsInRoot()
        assertTrue(
            "Last list item bottom (${lastItemBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            lastItemBounds.bottom.value <= dockBounds.top.value + 1.0f,
        )
    }

    @Test
    fun overlayInsetsResetToZeroWhenDockHiddenByWideModeCompactHeightOrIme() {
        lateinit var hostView: View
        var isWide by mutableStateOf(false)
        var isCompactHeight by mutableStateOf(false)
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val boxWidth = when {
                isWide -> 800.dp
                isCompactHeight -> 640.dp
                else -> 411.dp
            }
            val boxHeight = if (isCompactHeight) 360.dp else 600.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = boxWidth,
                        ),
                    ) {
                        measuredInsets = LocalShellOverlayInsets.current
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(
            "Compact mode with dock visible must publish positive bottom overlay inset",
            measuredInsets.calculateBottomPadding() > 0.dp,
        )

        // Wide mode hides floating dock and resets bottom inset to 0.dp.
        composeRule.runOnUiThread {
            isWide = true
            isCompactHeight = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())

        // Compact height (640x360dp) hides floating dock and resets bottom inset to 0.dp.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())

        // IME open in compact mode hides floating dock and resets bottom inset to 0.dp.
        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = false
            dispatchInsets(
                view = hostView,
                navBottom = (48f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())
    }

    @Test
    fun snackbarSitsAboveFloatingDockAndSoftKeyBarRemainsVisibleInKeypadMode() {
        lateinit var hostView: View
        var keypadActive by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(snack) {
                val _ = snack.showSnackbar(
                    message = "Polished dock snackbar",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalKeypadMode provides KeypadModeState(developerOverrideEnabled = keypadActive),
                ) {
                    Box(Modifier.size(width = 411.dp, height = 700.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = 411.dp, snack = snack),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Snackbar bottom (${snackbarBounds.bottom}) must sit above floating dock top (${dockBounds.top})",
            snackbarBounds.bottom <= dockBounds.top,
        )
        val gapAboveDock = dockBounds.top - snackbarBounds.bottom
        assertTrue(
            "Snackbar gap above floating dock ($gapAboveDock) must not double-pad navBar",
            gapAboveDock <= 16.dp,
        )

        // Enabling keypad mode preserves SoftKeyBar visibility when IME is hidden.
        composeRule.runOnUiThread {
            keypadActive = true
        }
        composeRule.waitForIdle()

        val softKeyBounds = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "SoftKeyBar must remain visible with positive height in keypad mode",
            softKeyBounds.height > 0.dp,
        )
    }

    @Test
    fun polishedDockBorderResolutionEnablesFrostedRimWhenGlassOnAndRestoresBorderWhenGlassOff() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        val extra = buildLinkpointExtraColors(palette, polishedPack)
        val look = LookResolver.resolve(polishedPack, scheme, extra)
        val fallbackBorder = requireNotNull(look.panelBorder) {
            "Polished Glass look must provide a non-null 1.dp panelBorder fallback"
        }

        assertNull(
            "resolveChromeSurfaceBorder must return null when glassEnabled is true so DecoratedChromeSurface draws the frosted specular rim",
            resolveChromeSurfaceBorder(
                pack = polishedPack,
                border = fallbackBorder,
                glassEnabled = true,
            ),
        )

        val glassOffBorder = resolveChromeSurfaceBorder(
            pack = polishedPack,
            border = fallbackBorder,
            glassEnabled = false,
        )
        assertNotNull(
            "resolveChromeSurfaceBorder must restore non-null fallback border when glassEnabled is false",
            glassOffBorder,
        )
        assertEquals(fallbackBorder, glassOffBorder)
        assertEquals(1.dp, glassOffBorder?.width)
    }
}
