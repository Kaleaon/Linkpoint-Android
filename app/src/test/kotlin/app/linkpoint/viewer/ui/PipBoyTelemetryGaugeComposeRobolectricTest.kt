package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class PipBoyTelemetryGaugeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun resolvePipBoyLinkGaugeBarsUsesPresenceStatusWhenNoLiveTelemetrySample() {
        val noSample = SimTelemetry(
            simFps = 5f,
            packetLossRatio = 0.5f,
            updatedAtMs = 0L,
        )
        assertEquals(8, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, noSample))
        assertEquals(5, resolvePipBoyLinkGaugeBars(PresenceStatus.AWAY, noSample))
        assertEquals(5, resolvePipBoyLinkGaugeBars(PresenceStatus.BUSY, noSample))
    }

    @Test
    fun resolvePipBoyLinkGaugeBarsLowersBarsOnHighPacketLossAndLowSimFps() {
        val healthy = SimTelemetry(simFps = 45f, packetLossRatio = 0.0f, updatedAtMs = 1_000L)
        assertEquals(8, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, healthy))
        assertEquals(5, resolvePipBoyLinkGaugeBars(PresenceStatus.AWAY, healthy))
        assertEquals(5, resolvePipBoyLinkGaugeBars(PresenceStatus.BUSY, healthy))

        val nullFpsHealthyLoss = SimTelemetry(simFps = null, packetLossRatio = 0.01f, updatedAtMs = 1_000L)
        assertEquals(8, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, nullFpsHealthyLoss))

        val moderateLoss = SimTelemetry(simFps = 45f, packetLossRatio = 0.03f, updatedAtMs = 1_000L)
        assertEquals(7, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, moderateLoss))

        val elevatedLoss = SimTelemetry(simFps = 45f, packetLossRatio = 0.08f, updatedAtMs = 1_000L)
        assertEquals(6, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, elevatedLoss))

        val severeLoss = SimTelemetry(simFps = 45f, packetLossRatio = 0.20f, updatedAtMs = 1_000L)
        assertEquals(4, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, severeLoss))

        val moderateLag = SimTelemetry(simFps = 30f, packetLossRatio = 0.0f, updatedAtMs = 1_000L)
        assertEquals(7, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, moderateLag))

        val severeLag = SimTelemetry(simFps = 15f, packetLossRatio = 0.0f, updatedAtMs = 1_000L)
        assertEquals(5, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, severeLag))

        val combinedSevere = SimTelemetry(simFps = 15f, packetLossRatio = 0.20f, updatedAtMs = 1_000L)
        assertEquals(1, resolvePipBoyLinkGaugeBars(PresenceStatus.ONLINE, combinedSevere))
        assertEquals(1, resolvePipBoyLinkGaugeBars(PresenceStatus.BUSY, combinedSevere))
    }

    @Test
    fun formatPipBoyCoordinatesFormatsRoundedTripletAndEmDashFallback() {
        assertEquals("—", formatPipBoyCoordinates(null))
        assertEquals("—", formatPipBoyCoordinates(Vec3(Float.NaN, 128f, 24f)))
        assertEquals("—", formatPipBoyCoordinates(Vec3(128f, Float.POSITIVE_INFINITY, 24f)))
        assertEquals("128,128,24", formatPipBoyCoordinates(Vec3(128.4f, 127.6f, 23.5f)))
        assertEquals("0,255,4096", formatPipBoyCoordinates(Vec3(0.1f, 254.9f, 4096.0f)))
    }

    @Test
    fun japaneseAndKoreanLinkStringResourcesAreConciseAndAccurate() {
        val jaXml = readResXml("src/main/res/values-ja/strings_shell.xml")
        val koXml = readResXml("src/main/res/values-ko/strings_shell.xml")
        assertTrue(
            "values-ja/strings_shell.xml must translate shell_design_pack_link as リンク",
            jaXml.contains("""<string name="shell_design_pack_link">リンク</string>"""),
        )
        assertTrue(
            "values-ko/strings_shell.xml must translate shell_design_pack_link as 링크",
            koXml.contains("""<string name="shell_design_pack_link">링크</string>"""),
        )
    }

    @Test
    @Config(qualifiers = "+ja")
    fun japaneseLocaleDisplaysConciseLinkLabelShortBusyLabelAndFiveFilledBars() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.JAPANESE)
            app.host.setPresenceStatus(PresenceStatus.BUSY)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.2f, 64.8f, 25.1f))

            assertEquals("リンク", app.getString(R.string.shell_design_pack_link))
            val expectedBusyShort = PresenceStatus.BUSY.localizedShortLabel(app).uppercase(Locale.JAPANESE)
            val verboseBusy = app.getString(R.string.social_presence_status_busy_dnd).uppercase(Locale.JAPANESE)
            assertNotEquals("Short BUSY label must stay more concise than full DND label", verboseBusy, expectedBusyShort)

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "World",
                    subtitle = "Connected",
                    balance = "L$ 1,250",
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    PipBoyConsoleShell(state) { Text("PipBoy body") }
                }
            }

            val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val _ = composeRule.onNode(inTelemetryBar and hasText("リンク")).assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasText(expectedBusyShort)).assertIsDisplayed()
            composeRule.onAllNodes(inTelemetryBar and hasText(verboseBusy)).assertCountEquals(0)

            // Non-English BUSY must light 5 bars (not 8) when no degraded telemetry sample is present.
            for (i in 0 until 5) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_filled_$i")).assertIsDisplayed()
            }
            for (i in 5 until 8) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_empty_$i")).assertIsDisplayed()
            }

            // Live degraded telemetry lowers the gauge further (5 - 2 loss = 3 filled bars).
            setSessionFlow(
                app.host.session,
                "_simTelemetry",
                SimTelemetry(simFps = 45f, packetLossRatio = 0.08f, updatedAtMs = 2_000L),
            )
            composeRule.waitForIdle()
            for (i in 0 until 3) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_filled_$i")).assertIsDisplayed()
            }
            for (i in 3 until 8) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_empty_$i")).assertIsDisplayed()
            }
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
            Locale.setDefault(previous)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compact360dpTelemetryBarRendersLiveCoordinatesAndFallbackWithoutClipping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        try {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "World",
                    subtitle = "Connected",
                    balance = "L$ 42,500",
                    isWide = false,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.INVENTORY,
                    onSelectDestination = {},
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    PipBoyConsoleShell(state) { Text("PipBoy body") }
                }
            }

            val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val barBounds = composeRule.onNode(hasTestTag("shell_pipboy_telemetry_bar")).getUnclippedBoundsInRoot()
            assertTrue("Telemetry bar must fit within 360dp width", barBounds.right <= 360.dp)

            // Before region entry (null position), POS cell shows "—".
            val posLabelNode = composeRule.onNode(inTelemetryBar and hasText("POS"))
            val _ = posLabelNode.assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasText("—")).assertIsDisplayed()

            // Live avatar coordinates update the POS cell and keep label/value non-overlapping.
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.4f, 127.6f, 24.2f))
            composeRule.waitForIdle()
            val posValueNode = composeRule.onNode(inTelemetryBar and hasText("128,128,24"))
            val _ = posValueNode.assertIsDisplayed()

            val posLabelBounds = posLabelNode.getUnclippedBoundsInRoot()
            val posValueBounds = posValueNode.getUnclippedBoundsInRoot()
            assertTrue(
                "POS label and coordinate value must maintain horizontal separation on 360dp phones",
                posLabelBounds.right < posValueBounds.left,
            )
            assertTrue("Coordinate value must remain within telemetry bar bounds", posValueBounds.right <= barBounds.right)

            // ONLINE without degraded sample lights all 8 gauge bars.
            for (i in 0 until 8) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_filled_$i")).assertIsDisplayed()
            }
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    fun wideCompactHeightRailTelemetryDisplaysShortBusyLabelAndUpdatesGaugeBars() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        try {
            app.host.setPresenceStatus(PresenceStatus.BUSY)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)

            val expectedBusyShort = PresenceStatus.BUSY.localizedShortLabel(app).uppercase(Locale.getDefault())
            val verboseBusy = app.getString(R.string.social_presence_status_busy_dnd).uppercase(Locale.getDefault())
            assertNotEquals("Short BUSY label must stay more concise than full DND label", verboseBusy, expectedBusyShort)

            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "World",
                    subtitle = "Connected",
                    balance = "L$ 1,250",
                    isWide = true,
                    isCompactHeight = true,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    PipBoyConsoleShell(state) { Text("PipBoy body") }
                }
            }

            composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").performScrollTo()
            composeRule.waitForIdle()

            val inRailTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_rail_telemetry"))
            val _ = composeRule.onNode(inRailTelemetry and hasText(expectedBusyShort)).assertIsDisplayed()
            composeRule.onAllNodes(inRailTelemetry and hasText(verboseBusy)).assertCountEquals(0)

            // BUSY with no live sample lights 5 bars in the docked rail gauge.
            for (i in 0 until 5) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_filled_$i")).assertIsDisplayed()
            }
            for (i in 5 until 8) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_empty_$i")).assertIsDisplayed()
            }

            // Degraded live telemetry lowers the rail gauge further (5 - 2 loss = 3 filled bars).
            setSessionFlow(
                app.host.session,
                "_simTelemetry",
                SimTelemetry(simFps = 45f, packetLossRatio = 0.08f, updatedAtMs = 2_000L),
            )
            composeRule.waitForIdle()
            for (i in 0 until 3) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_filled_$i")).assertIsDisplayed()
            }
            for (i in 3 until 8) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_empty_$i")).assertIsDisplayed()
            }

            // Switching back to ONLINE with healthy telemetry restores all 8 filled bars.
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(
                app.host.session,
                "_simTelemetry",
                SimTelemetry(simFps = 45f, packetLossRatio = 0.0f, updatedAtMs = 3_000L),
            )
            composeRule.waitForIdle()
            val expectedOnlineShort = PresenceStatus.ONLINE.localizedShortLabel(app).uppercase(Locale.getDefault())
            val _ = composeRule.onNode(inRailTelemetry and hasText(expectedOnlineShort)).assertIsDisplayed()
            for (i in 0 until 8) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_filled_$i")).assertIsDisplayed()
            }
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    private fun readResXml(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }
}
