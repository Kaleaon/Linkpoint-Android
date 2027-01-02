package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwissGridSplashAndLoginAlignmentComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUpResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.shell_login_add_grid
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.leaveWorld()
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    private fun captureNodeBitmap(hostView: View, tag: String): Bitmap {
        val full = Bitmap.createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        hostView.draw(Canvas(full))
        val bounds = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val density = composeRule.density.density
        val left = (bounds.left.value * density).toInt().coerceIn(0, full.width - 1)
        val top = (bounds.top.value * density).toInt().coerceIn(0, full.height - 1)
        val width = ((bounds.right.value - bounds.left.value) * density).toInt().coerceIn(1, full.width - left)
        val height = ((bounds.bottom.value - bounds.top.value) * density).toInt().coerceIn(1, full.height - top)
        return Bitmap.createBitmap(full, left, top, width, height)
    }

    @Test
    fun gridSplashPanelSuppressesTopRuleOnlyWhenNoDestinationBannerIsShown() {
        val host = createHost("swiss_grid_splash_rule_test")
        host.networkMonitor.setOnlineStatus(false)
        var selectedDestination by mutableStateOf<SlurlDestination?>(null)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                ) {
                    GridSplashPanel(
                        host = host,
                        grid = Grid.AGNI,
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        onClearDestination = { selectedDestination = null },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. SPLASH tab with selectedDestination == null: top hairline rule is suppressed
        val splashSuppressedBitmap = captureNodeBitmap(hostView, "grid_splash_card")
        val splashCenterX = splashSuppressedBitmap.width / 2
        assertEquals(
            "Expected SPLASH card top row to match card interior when selectedDestination == null",
            splashSuppressedBitmap.getPixel(splashCenterX, 4),
            splashSuppressedBitmap.getPixel(splashCenterX, 0),
        )

        // 2. DESTINATIONS tab with selectedDestination == null: top hairline rule is suppressed
        val _ = composeRule.onNodeWithTag("grid_splash_tab_destinations").performClick()
        composeRule.waitForIdle()
        val destinationsSuppressedBitmap = captureNodeBitmap(hostView, "grid_destinations_card")
        val destCenterX = destinationsSuppressedBitmap.width / 2
        assertEquals(
            "Expected DESTINATIONS card top row to match card interior when selectedDestination == null",
            destinationsSuppressedBitmap.getPixel(destCenterX, 4),
            destinationsSuppressedBitmap.getPixel(destCenterX, 0),
        )

        // 3. DESTINATIONS tab with selectedDestination != null: top hairline rule is drawn
        composeRule.runOnIdle {
            selectedDestination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
        }
        composeRule.waitForIdle()
        val destinationsWithBannerBitmap = captureNodeBitmap(hostView, "grid_destinations_card")
        val destBannerCenterX = destinationsWithBannerBitmap.width / 2
        assertNotEquals(
            "Expected DESTINATIONS card to draw top hairline rule when destination banner is shown",
            destinationsWithBannerBitmap.getPixel(destBannerCenterX, 4),
            destinationsWithBannerBitmap.getPixel(destBannerCenterX, 0),
        )

        // 4. SPLASH tab with selectedDestination != null: top hairline rule is drawn
        val _ = composeRule.onNodeWithTag("grid_splash_tab_splash").performClick()
        composeRule.waitForIdle()
        val splashWithBannerBitmap = captureNodeBitmap(hostView, "grid_splash_card")
        val splashBannerCenterX = splashWithBannerBitmap.width / 2
        assertNotEquals(
            "Expected SPLASH card to draw top hairline rule when destination banner is shown",
            splashWithBannerBitmap.getPixel(splashBannerCenterX, 4),
            splashWithBannerBitmap.getPixel(splashBannerCenterX, 0),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tabletLoginAlignsSwissHeaderFlushWithGridSplashPanelTop() {
        val host = createHost("swiss_tablet_login_alignment_test")
        host.networkMonitor.setOnlineStatus(false)
        host.prefs.gridKey = Grid.AGNI.key
        host.setLayout(LayoutPacks.SWISS.key)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SWISS,
            ) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val headerBounds = composeRule
            .onNodeWithTag("login_header_swiss")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val splashBounds = composeRule
            .onNodeWithTag("grid_splash_panel")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val topDeltaDp = abs(headerBounds.top.value - splashBounds.top.value)
        assertTrue(
            "Expected login_header_swiss top (${headerBounds.top}) to align within 1dp of grid_splash_panel top (${splashBounds.top}), delta=${topDeltaDp}dp",
            topDeltaDp <= 1f,
        )
    }
}
