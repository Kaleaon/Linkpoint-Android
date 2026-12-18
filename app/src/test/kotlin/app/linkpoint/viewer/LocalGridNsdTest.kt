package app.linkpoint.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AddCustomGridDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h900dp")
class LocalGridNsdTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun buildDiscoveredGridValidatesPrivateLanAndParsesTxtAttributes() {
        val grid = LocalGridNsd.buildDiscoveredGrid(
            serviceName = "Linkpoint Local",
            serviceType = "_linkpoint-grid._tcp",
            hostAddress = "192.168.1.42",
            port = 9000,
            attributes = mapOf(
                LocalGridNsd.ATTR_LOGIN_PATH to "/login".toByteArray(StandardCharsets.UTF_8),
                LocalGridNsd.ATTR_REGION to "Meetup Plaza".toByteArray(StandardCharsets.UTF_8),
            ),
        )
        assertNotNull(grid)
        assertEquals("http://192.168.1.42:9000/login", grid!!.loginUrl)
        assertEquals("Meetup Plaza", grid.displayName)
        assertEquals(LocalGridNsd.SERVICE_TYPE_LINKPOINT, grid.serviceType)

        // Loopback and public IP addresses must be rejected.
        assertNull(
            LocalGridNsd.buildDiscoveredGrid(
                serviceName = "Loopback",
                serviceType = LocalGridNsd.SERVICE_TYPE_LINKPOINT,
                hostAddress = "127.0.0.1",
                port = 9000,
            ),
        )
        assertNull(
            LocalGridNsd.buildDiscoveredGrid(
                serviceName = "Public",
                serviceType = LocalGridNsd.SERVICE_TYPE_LINKPOINT,
                hostAddress = "8.8.8.8",
                port = 9000,
            ),
        )
        assertNull(
            LocalGridNsd.buildDiscoveredGrid(
                serviceName = "BadPort",
                serviceType = LocalGridNsd.SERVICE_TYPE_LINKPOINT,
                hostAddress = "10.0.0.5",
                port = 0,
            ),
        )
    }

    @Test
    fun mergeDiscoveredGridDeduplicatesByLoginUrlAndPrefersLinkpointServiceType() {
        val opensim = LocalGridNsd.buildDiscoveredGrid(
            serviceName = "Generic OpenSim",
            serviceType = LocalGridNsd.SERVICE_TYPE_OPENSIM,
            hostAddress = "10.0.0.12",
            port = 9000,
        )!!
        val linkpoint = LocalGridNsd.buildDiscoveredGrid(
            serviceName = "Linkpoint Local",
            serviceType = LocalGridNsd.SERVICE_TYPE_LINKPOINT,
            hostAddress = "10.0.0.12",
            port = 9000,
            attributes = mapOf(LocalGridNsd.ATTR_REGION to "Workshop Sim".toByteArray(StandardCharsets.UTF_8)),
        )!!

        val merged1 = LocalGridNsd.mergeDiscoveredGrid(emptyList(), opensim)
        val merged2 = LocalGridNsd.mergeDiscoveredGrid(merged1, linkpoint)
        assertEquals(1, merged2.size)
        assertEquals("Workshop Sim", merged2.single().displayName)
        assertEquals(LocalGridNsd.SERVICE_TYPE_LINKPOINT, merged2.single().serviceType)

        // Subsequent _opensim._tcp update must not overwrite _linkpoint-grid._tcp entry.
        val merged3 = LocalGridNsd.mergeDiscoveredGrid(merged2, opensim)
        assertEquals(1, merged3.size)
        assertEquals("Workshop Sim", merged3.single().displayName)
    }

    @Test
    fun addCustomGridDialogDisplaysNearbyGridsFillsFormOnTapAndStopsDiscoveryOnDismiss() {
        var showDialog by mutableStateOf(true)
        var startCount = 0
        var stopCount = 0
        val discovered = listOf(
            DiscoveredLanGrid(
                serviceName = "Linkpoint Local",
                host = "192.168.1.42",
                port = 9000,
                loginUrl = "http://192.168.1.42:9000/login",
                regionName = "LAN Meetup Sim",
                serviceType = LocalGridNsd.SERVICE_TYPE_LINKPOINT,
            ),
        )
        val fakeClient = object : LanGridDiscoveryClient {
            override fun start(
                onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
                onScanningChanged: (Boolean) -> Unit,
            ) {
                startCount++
                onScanningChanged(true)
                onGridsChanged(discovered)
            }

            override fun stop() {
                stopCount++
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                if (showDialog) {
                    AddCustomGridDialog(
                        onDismiss = { showDialog = false },
                        onAddGrid = { _, _ -> },
                        discoveryClientFactory = { fakeClient },
                    )
                }
            }
        }

        assertEquals(1, startCount)
        assertEquals(0, stopCount)

        // Nearby section, discovered grid row, QR scan button, and manual fields are all shown.
        val _ = composeRule.onNodeWithTag("custom_grid_nearby_section").assertIsDisplayed()
        val nearbyItem = composeRule.onNodeWithTag("custom_grid_nearby_item_0")
        val _ = nearbyItem.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_scan_qr_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_uri_input").assertIsDisplayed()

        // Nearby grid row enforces >= 48.dp touch targets and accepts keyboard/D-pad focus.
        val nearbyBounds = nearbyItem.getUnclippedBoundsInRoot()
        assertTrue(
            "custom_grid_nearby_item_0 width (${nearbyBounds.width}) must be >= 48.dp",
            nearbyBounds.width >= 48.dp,
        )
        assertTrue(
            "custom_grid_nearby_item_0 height (${nearbyBounds.height}) must be >= 48.dp",
            nearbyBounds.height >= 48.dp,
        )
        val _ = nearbyItem.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = nearbyItem.assertIsFocused()

        // Tapping the nearby grid populates both Login URI and Grid Label fields.
        val _ = nearbyItem.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_uri_input").assertTextContains("http://192.168.1.42:9000/login")
        val _ = composeRule.onNodeWithTag("custom_grid_label_input").assertTextContains("LAN Meetup Sim")

        // Closing the dialog immediately stops discovery to avoid battery drain and listener leaks.
        composeRule.runOnUiThread { showDialog = false }
        composeRule.waitForIdle()
        assertTrue("Expected NSD discovery to stop when AddCustomGridDialog closes", stopCount >= 1)
    }
}
